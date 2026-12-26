package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the screens of assets need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/assets")
class AssetsController {

    record Found(UUID id) {}
    record MeterView(UUID id, String name, String unit, BigDecimal reading, BigDecimal total, LocalDate readOn) {}
    record PlanView(UUID id, String name, LocalDate nextOn, BigDecimal nextAt, String unit, String order, UUID orderId, boolean late) {}
    record WorkView(String type, UUID id, String number, String title, String state, String priority, LocalDate dueOn, LocalDate finishedOn, OffsetDateTime reportedAt, BigDecimal cost) {}
    record Care(LocalDate warrantyUntil, boolean underWarranty, List<MeterView> meters, List<PlanView> plans, List<WorkView> open, List<WorkView> done, boolean canRead, boolean canPlan) {}
    record Due(List<String> orders) {}
    record Seen(UUID assetId, String code, Boolean found) {}
    /** @param marked the asset on the list, which for a part is the whole it belongs to */
    record Marked(UUID marked, Audits.View audit) {}
    record Corrected(int changed) {}
    record Months(String month, LocalDate postOn) {}
    record Preview(String month, int months, BigDecimal amount, String problem, boolean automatic) {}

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Holding holding;
    private final Values values;
    private final Meters meters;
    private final Orders orders;
    private final Audits audits;
    private final Settings settings;
    private final Access access;

    AssetsController(Records records, DSLContext db, Company.Current companies, Holding holding, Values values, Meters meters, Orders orders, Audits audits, Settings settings, Access access) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.holding = holding;
        this.values = values;
        this.meters = meters;
        this.orders = orders;
        this.audits = audits;
        this.settings = settings;
        this.access = access;
    }

    /** The asset with all its fields, also those the person may not see. Asks first whether they may see the asset. */
    private Rec locked(UUID asset, String permission) {
        Actor.current().require(permission);
        return records.lock(ASSET, asset);
    }

    @GetMapping("/find")
    @Transactional(readOnly = true)
    Found find(@RequestParam String code) {
        Actor.current().require(ASSET + ".view");
        return new Found(records.get(ASSET, holding.find(code)).id());
    }

    // ---- who has it

    @GetMapping("/{id}/holding")
    @Transactional(readOnly = true)
    Holding.View holding(@PathVariable UUID id) { return holding.view(records.get(ASSET, id)); }

    @PostMapping("/{id}/hand-over")
    @Transactional
    Holding.View handOver(@PathVariable UUID id, @RequestBody Holding.HandOver body) {
        holding.handOver(locked(id, Holding.GIVE), body);
        return holding.view(records.get(ASSET, id));
    }

    @GetMapping("/assignments/{id}/signature")
    @Transactional(readOnly = true)
    ResponseEntity<byte[]> signature(@PathVariable UUID id) {
        records.get(ASSIGNMENT, id);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).header("Cache-Control", "private, max-age=3600").header("X-Content-Type-Options", "nosniff").body(holding.signatureOf(id));
    }

    // ---- value

    @GetMapping("/{id}/value")
    @Transactional
    Values.View value(@PathVariable UUID id) { return values.view(locked(id, Values.SEE)); }

    @PostMapping("/{id}/value")
    @Transactional
    void start(@PathVariable UUID id, @RequestBody Values.Start body) { values.start(locked(id, Values.POST), body); }

    @PutMapping("/{id}/value")
    @Transactional
    void change(@PathVariable UUID id, @RequestBody Values.Terms body) { values.change(locked(id, Values.POST), body); }

    @PostMapping("/{id}/value/adjust")
    @Transactional
    void adjust(@PathVariable UUID id, @RequestBody Values.Adjust body) { values.adjust(locked(id, Values.POST), body); }

    @PostMapping("/{id}/value/undo")
    @Transactional
    void undo(@PathVariable UUID id) { values.undo(locked(id, Values.POST)); }

    @PostMapping("/{id}/leave")
    @Transactional
    Found leave(@PathVariable UUID id, @RequestBody Values.Leave body) { return new Found(values.leave(locked(id, Values.POST), body)); }

    @GetMapping("/bill-lines")
    @Transactional(readOnly = true)
    List<Values.BillLine> billLines(@RequestParam(required = false) String search) {
        Actor.current().require(Values.POST);
        return values.billLines(search);
    }

    private YearMonth month(String text) {
        if (text == null || text.isBlank()) return YearMonth.from(companies.get().today()).minusMonths(1);
        try {
            return YearMonth.parse(text);
        } catch (DateTimeParseException e) {
            throw Problem.invalidField("month", "Choose a month.");
        }
    }

    @GetMapping("/depreciation")
    @Transactional
    Preview preview(@RequestParam(required = false) String month) {
        Actor.current().require(Values.POST);
        var until = month(month);
        var run = values.preview(until);
        return new Preview(until.toString(), run.posted(), run.amount(), run.problem(), settings.get().autoDepreciation());
    }

    @PostMapping("/depreciation")
    @Transactional
    Values.Run depreciate(@RequestBody Months body) {
        Actor.current().require(Values.POST);
        var run = values.run(month(body.month()), body.postOn());
        if (run.problem() != null) throw Problem.invalidField("month", run.problem());
        return run;
    }

    // ---- care

    @GetMapping("/{id}/care")
    @Transactional(readOnly = true)
    Care care(@PathVariable UUID id) {
        var asset = records.get(ASSET, id);
        var actor = Actor.current();
        var today = companies.get().today();
        var meters = !actor.can(METER + ".view") ? List.<MeterView>of() : db.resultQuery("SELECT id, name, unit, reading, total, read_on FROM assets.meter WHERE asset_id = ?::uuid AND archived_at IS NULL ORDER BY name", id)
                .fetch(r -> new MeterView(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, LocalDate.class)));
        var plans = !actor.can(PLAN + ".view") ? List.<PlanView>of() : db.resultQuery("""
                SELECT p.id, p.name, p.next_on, p.next_at, m.unit, w.number, w.id, coalesce(p.next_on < ?::date, false) OR coalesce(m.total >= p.next_at, false)
                  FROM assets.plan p LEFT JOIN assets.meter m ON m.id = p.meter_id LEFT JOIN assets.work_order w ON w.plan_id = p.id AND w.state IN ('OPEN', 'STARTED') AND w.archived_at IS NULL
                 WHERE p.asset_id = ?::uuid AND p.archived_at IS NULL ORDER BY p.next_on NULLS LAST, p.name""", today, id)
                .fetch(r -> new PlanView(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class), r.get(4, String.class), r.get(5, String.class), r.get(6, UUID.class), r.get(7, Boolean.class)));
        var open = new java.util.ArrayList<WorkView>();
        var done = new java.util.ArrayList<WorkView>();
        if (actor.can(REQUEST + ".view")) {
            var limit = access.limit(REQUEST + ".view");
            open.addAll(work("SELECT '" + REQUEST + "', t.id, t.number, t.title, t.state, t.priority, NULL::date, NULL::date, t.reported_at, NULL::numeric FROM assets.request t WHERE t.asset_id = ?::uuid AND t.archived_at IS NULL AND t.state IN ('NEW', 'TAKEN')" + limit.sql() + " ORDER BY t.reported_at DESC LIMIT 20", id, limit));
        }
        if (actor.can(WORK_ORDER + ".view")) {
            var limit = access.limit(WORK_ORDER + ".view");
            var sql = "SELECT '" + WORK_ORDER + "', t.id, t.number, t.title, t.state, t.priority, t.due_on, t.finished_on, NULL::timestamptz, " + (actor.can(Values.SEE) ? "t.total_cost" : "NULL::numeric") + " FROM assets.work_order t WHERE t.asset_id = ?::uuid AND t.archived_at IS NULL AND t.state ";
            open.addAll(work(sql + "IN ('OPEN', 'STARTED')" + limit.sql() + " ORDER BY t.due_on NULLS LAST, t.id LIMIT 20", id, limit));
            done.addAll(work(sql + "= 'DONE'" + limit.sql() + " ORDER BY t.finished_on DESC, t.id DESC LIMIT 5", id, limit));
        }
        var until = asset.date("warrantyUntil");
        return new Care(until, until != null && !until.isBefore(today), meters, plans, open, done, actor.can(Meters.READ) && !asset.is("state", "DISPOSED") && !asset.archived(), actor.can(PLAN + ".create"));
    }

    private List<WorkView> work(String sql, UUID asset, Access.Limit limit) {
        var bound = new java.util.ArrayList<Object>(List.of(asset));
        bound.addAll(limit.values());
        return db.resultQuery(sql, bound.toArray()).fetch(r -> new WorkView(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, LocalDate.class), r.get(7, LocalDate.class), r.get(8, OffsetDateTime.class), r.get(9, BigDecimal.class)));
    }

    @GetMapping("/meters/{id}/readings")
    @Transactional(readOnly = true)
    List<Meters.Line> readings(@PathVariable UUID id) { return meters.readings(records.get(METER, id).id()); }

    @PostMapping("/meters/{id}/readings")
    @Transactional
    Due read(@PathVariable UUID id, @RequestBody Meters.Read body) {
        Actor.current().require(Meters.READ);
        return new Due(meters.read(records.get(METER, id).id(), body));
    }

    // ---- work orders

    @GetMapping("/orders/{id}")
    @Transactional(readOnly = true)
    Orders.View order(@PathVariable UUID id) { return orders.view(records.get(WORK_ORDER, id)); }

    @PostMapping("/orders/{id}/start")
    @Transactional
    void startOrder(@PathVariable UUID id, @RequestBody Orders.Begin body) { orders.start(records.lock(WORK_ORDER, id), body); }

    @PostMapping("/orders/{id}/payer")
    @Transactional
    void payer(@PathVariable UUID id, @RequestBody Orders.Begin body) { orders.payer(records.lock(WORK_ORDER, id), body); }

    @PostMapping("/orders/{id}/finish")
    @Transactional
    void finishOrder(@PathVariable UUID id, @RequestBody Orders.Finish body) { orders.finish(records.lock(WORK_ORDER, id), body); }

    // ---- audits

    private Rec counting(UUID id) {
        Actor.current().require(AUDIT + ".edit");
        var audit = records.lock(AUDIT, id);
        access.edit(AUDIT, audit);
        return audit;
    }

    @GetMapping("/audits/{id}")
    @Transactional(readOnly = true)
    Audits.View audit(@PathVariable UUID id) { return audits.view(records.get(AUDIT, id)); }

    /** Marks by asset, or by what was scanned or typed. */
    @PostMapping("/audits/{id}/found")
    @Transactional
    Marked found(@PathVariable UUID id, @RequestBody Seen body) {
        var audit = counting(id);
        var asset = body.assetId() != null ? body.assetId() : holding.find(body.code());
        return new Marked(audits.found(audit, asset, !Boolean.FALSE.equals(body.found())), audits.view(audit));
    }

    @PostMapping("/audits/{id}/finish")
    @Transactional
    void finishAudit(@PathVariable UUID id) { audits.finish(counting(id)); }

    @PostMapping("/audits/{id}/correct")
    @Transactional
    Corrected correct(@PathVariable UUID id) {
        Actor.current().require(Holding.GIVE);
        return new Corrected(audits.correct(counting(id)));
    }

    // ---- settings

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    Settings.View settings() {
        Actor.current().require(AssetsTypes.SETTINGS);
        return settings.view();
    }

    @PutMapping("/settings")
    @Transactional
    void settings(@RequestBody Settings.Values body) {
        Actor.current().require(AssetsTypes.SETTINGS);
        settings.save(body);
    }
}
