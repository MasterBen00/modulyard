package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.WORK_ORDER;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Work orders on the phone of whoever does them, also in a cellar without a connection. */
@RestController
@RequestMapping("/api/assets/phone")
class WorkPhone {

    record Check(UUID id, String text, boolean needed, boolean done, String note) {}
    record Part(UUID itemId, String name, BigDecimal quantity) {}
    /** @param askPayer the asset is under warranty until this day, so somebody has to say who pays before the work starts */
    record Order(UUID id, String number, String title, String kind, String priority, LocalDate dueOn, String state, String asset, String assetNumber, String serial, String place, String instructions, LocalDate askPayer, boolean needsPermit, List<Check> checks, List<Part> parts, BigDecimal hoursToday, String result, String cause) {}
    record Item(UUID id, String name) {}
    record Phone(String company, LocalDate today, List<Order> orders, List<Item> items) {}
    /** Everything the phone knows, so the newest one is always right. @param step SAVE, START or FINISH; @param day the day the hours belong to */
    record Work(String step, OffsetDateTime at, String payer, List<Check> checks, List<Part> parts, LocalDate day, BigDecimal hours, String result, String cause) {}

    private final DSLContext db;
    private final Records records;
    private final Orders orders;
    private final Company.Current companies;

    WorkPhone(DSLContext db, Records records, Orders orders, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.orders = orders;
        this.companies = companies;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Phone mine() {
        Actor.current().require(WORK_ORDER + ".view");
        var me = Actor.current().userId();
        var c = companies.get();
        return Actor.withModuleRights(() -> {
            var mine = db.fetch("SELECT id FROM assets.work_order WHERE assignee_id = ?::uuid AND state IN ('OPEN', 'STARTED') AND archived_at IS NULL ORDER BY state = 'STARTED' DESC, due_on NULLS LAST, array_position(ARRAY['URGENT', 'HIGH', 'NORMAL', 'LOW'], priority), number LIMIT 200", me).getValues(0, UUID.class);
            // Parts that were used or planned before. A phone cannot hold the whole catalogue.
            var items = db.resultQuery("""
                    SELECT i.id, i.name FROM catalogue.item i WHERE i.archived_at IS NULL AND i.state = 'ACTIVE' AND (EXISTS (SELECT 1 FROM assets.work_part p WHERE p.item_id = i.id) OR EXISTS (SELECT 1 FROM assets.plan_part p WHERE p.item_id = i.id))
                     ORDER BY lower(i.name), i.id LIMIT 1000""").fetch(r -> new Item(r.get(0, UUID.class), r.get(1, String.class)));
            return new Phone(c.name(), c.today(), mine.stream().map(id -> order(records.get(WORK_ORDER, id), me, c.today())).toList(), items);
        });
    }

    private Order order(Rec r, UUID me, LocalDate today) {
        var asset = db.fetchSingle("SELECT a.name, a.number, a.serial, p.name FROM assets.asset a LEFT JOIN assets.place p ON p.id = a.place_id WHERE a.id = ?::uuid", r.link("assetId"));
        var view = orders.view(r);
        return new Order(r.id(), r.text("number"), r.text("title"), r.text("kind"), r.text("priority"), r.date("dueOn"), r.text("state"), asset.get(0, String.class), asset.get(1, String.class), asset.get(2, String.class), asset.get(3, String.class), r.text("instructions"),
                view.ask() ? view.warrantyUntil() : null, r.yes("needsPermit"),
                r.lines("checks").stream().map(l -> new Check(UUID.fromString(l.get("id").toString()), (String) l.get("text"), Boolean.TRUE.equals(l.get("needed")), Boolean.TRUE.equals(l.get("done")), (String) l.get("note"))).toList(),
                r.lines("parts").stream().map(l -> new Part((UUID) l.get("itemId"), db.fetchSingle("SELECT name FROM catalogue.item WHERE id = ?::uuid", l.get("itemId")).get(0, String.class), (BigDecimal) l.get("quantity"))).toList(),
                r.lines("labour").stream().filter(l -> me.equals(l.get("personId")) && today.equals(l.get("date"))).map(l -> (BigDecimal) l.get("hours")).reduce(BigDecimal.ZERO, BigDecimal::add), r.text("result"), r.text("cause"));
    }

    @PostMapping("/{id}")
    @Transactional
    public void work(@PathVariable UUID id, @RequestBody Work w) {
        Actor.current().require(WORK_ORDER + ".edit");
        var me = Actor.current().userId();
        var r = Actor.withModuleRights(() -> records.lock(WORK_ORDER, id));
        if (!me.equals(r.link("assigneeId"))) throw Problem.conflict("This work was given to somebody else.");
        if (w.step() == null || !Set.of("SAVE", "START", "FINISH").contains(w.step())) throw Problem.invalid("Choose what happens next.");
        // The answer to the last step got lost, so the phone sends it again.
        if (r.is("state", "DONE")) return;
        if (r.archived() || r.is("state", "CANCELLED")) throw Problem.conflict("This work was cancelled.");
        var now = OffsetDateTime.now();
        var at = w.at() == null || w.at().isAfter(now) ? now : w.at();
        if (r.is("state", "OPEN")) {
            if (!w.step().equals("START")) throw Problem.conflict("Start this work first.");
            orders.start(r, new Orders.Begin(w.payer(), null), at);
            r = Actor.withModuleRights(() -> records.lock(WORK_ORDER, id));
        }
        if (!w.step().equals("START")) save(r, w, me, at);
        if (w.step().equals("FINISH")) orders.finish(Actor.withModuleRights(() -> records.lock(WORK_ORDER, id)), new Orders.Finish(null, w.result(), w.cause()));
    }

    private void save(Rec r, Work w, UUID me, OffsetDateTime at) {
        var values = new HashMap<String, Object>();
        var given = new HashMap<UUID, Check>();
        if (w.checks() != null) w.checks().forEach(c -> { if (c.id() != null) given.put(c.id(), c); });
        var checks = new ArrayList<Map<String, Object>>();
        for (var line : r.lines("checks")) {
            var next = new HashMap<>(line);
            var c = given.get(UUID.fromString(line.get("id").toString()));
            if (c != null) {
                next.put("done", c.done());
                next.put("note", c.note() == null || c.note().isBlank() ? null : c.note().strip());
            }
            checks.add(next);
        }
        values.put("checks", checks);
        if (w.parts() != null) {
            if (w.parts().size() > 100) throw Problem.invalid("Use at most 100 parts.");
            var parts = new ArrayList<Map<String, Object>>();
            var before = new ArrayList<>(r.lines("parts"));
            for (var p : w.parts()) {
                if (p.itemId() == null || p.quantity() == null || p.quantity().signum() <= 0) throw Problem.invalid("Each part needs a quantity above 0.");
                // The same line stays the same line, with the note it has.
                var old = before.stream().filter(l -> p.itemId().equals(l.get("itemId"))).findFirst();
                old.ifPresent(before::remove);
                var line = new HashMap<>(old.orElse(Map.of()));
                line.put("itemId", p.itemId());
                line.put("quantity", p.quantity());
                parts.add(line);
            }
            values.put("parts", parts);
        }
        if (w.hours() != null) {
            var today = at.atZoneSameInstant(companies.get().timeZone()).toLocalDate();
            var day = w.day() == null || w.day().isAfter(today) ? today : w.day();
            if (w.hours().signum() < 0 || w.hours().compareTo(BigDecimal.valueOf(24)) > 0) throw Problem.invalidField("hours", "Enter 0 to 24 hours for one day.");
            var labour = new ArrayList<>(r.lines("labour"));
            labour.removeIf(l -> me.equals(l.get("personId")) && day.equals(l.get("date")));
            if (w.hours().signum() > 0) labour.add(Map.of("personId", me, "date", day, "hours", w.hours()));
            values.put("labour", labour);
        }
        if (w.result() != null) values.put("result", w.result().strip());
        if (w.cause() != null) values.put("cause", w.cause());
        Actor.withModuleRights(() -> {
            records.change(WORK_ORDER, r.id(), r.version(), values);
            return null;
        });
    }
}
