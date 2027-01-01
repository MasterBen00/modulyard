package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.*;

import com.modulyard.inventory.Stock;
import com.modulyard.inventory.Workshop;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/manufacturing")
class ManufacturingController {

    record Made(UUID id) {}
    record Named(UUID id, String name) {}

    /** @param missing what is neither kept for this order nor free in the warehouse */
    record MaterialView(UUID id, UUID item, String name, String unit, String tracking, BigDecimal quantity, BigDecimal used, BigDecimal reserved, BigDecimal free, BigDecimal missing, int step, String taken, List<String> lots,
                        BigDecimal held, BigDecimal expired, BigDecimal incoming) {}
    record StepView(UUID id, int step, String name, String centre, String state, BigDecimal good, BigDecimal scrapped, BigDecimal left, List<String> people, String supplier, List<Named> outside) {}
    record OrderView(BigDecimal left, String unit, String tracking, List<MaterialView> materials, List<StepView> steps, List<OutputView> output, List<Named> checks, boolean mayFinish) {}
    record OutputView(LocalDate date, BigDecimal quantity, List<String> lots, String person) {}

    record CostLine(String what, String detail, LocalDate date, BigDecimal quantity, String unit, BigDecimal rate, BigDecimal amount) {}
    record CostView(BigDecimal plannedMaterials, BigDecimal plannedWork, BigDecimal plannedOverhead, BigDecimal materials, BigDecimal labour, BigDecimal machine, BigDecimal overhead, BigDecimal finished, BigDecimal scrap, BigDecimal unfinished, BigDecimal outside,
            BigDecimal made, BigDecimal each, BigDecimal plannedEach, List<CostLine> lines) {}

    record Row(UUID id, UUID order, String number, String product, String step, String centre, String state, BigDecimal left, String unit, LocalDate dueOn, boolean late, boolean urgent, List<String> people, boolean mine, LocalDate scheduledOn) {}
    record Floor(List<Named> centres, List<Row> work, Named running) {}
    record Job(UUID id, UUID order, String number, UUID product, String productName, String unit, String tracking, int step, int steps, String name, String centre, String state, BigDecimal left, BigDecimal good, BigDecimal scrapped, BigDecimal quantity, LocalDate dueOn, boolean urgent,
            String instructions, String note, UUID list, BigDecimal plannedMinutes, BigDecimal workedMinutes, OffsetDateTime since, List<String> others, List<MaterialView> materials, List<Named> reasons, String lot, boolean last, boolean mayFinish, BigDecimal counted) {}

    record Taking(List<Production.Take> lines) {}
    record Back(UUID material, BigDecimal quantity, List<String> lots) {}
    record Time(BigDecimal minutes) {}
    record Wanted(UUID item, UUID warehouse, BigDecimal quantity, LocalDate dueOn, String orderNumber) {}
    record Plan(List<Wanted> rows) {}
    /** @param waiting the customer orders and production orders that ask for it */
    record ToMake(UUID item, String name, String unit, UUID warehouse, String warehouseName, BigDecimal onHand, BigDecimal incoming, BigDecimal outgoing, BigDecimal atLeast, BigDecimal quantity, LocalDate neededOn, List<String> waiting) {}

    private final DSLContext db;
    private final Records records;
    private final MaterialLists lists;
    private final Production production;
    private final Quality quality;
    private final Workshop workshop;
    private final Stock stock;
    private final History history;
    private final Company.Current companies;
    private final MaterialPlan planning;
    private final FactoryMaterials recovery;

    ManufacturingController(DSLContext db, Records records, MaterialLists lists, Production production, Quality quality, Workshop workshop, Stock stock, History history, Company.Current companies, MaterialPlan planning, FactoryMaterials recovery) {
        this.planning = planning;
        this.recovery = recovery;
        this.db = db;
        this.records = records;
        this.lists = lists;
        this.production = production;
        this.quality = quality;
        this.workshop = workshop;
        this.stock = stock;
        this.history = history;
        this.companies = companies;
    }

    // ---- settings

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public MaterialLists.Settings settings() {
        Actor.current().require(ManufacturingTypes.SETTINGS);
        return lists.settings();
    }

    @PutMapping("/settings")
    @Transactional
    public void change(@RequestBody MaterialLists.Settings next) {
        var actor = Actor.current();
        actor.require(ManufacturingTypes.SETTINGS);
        if (next.overhead() == null || next.overhead().signum() < 0 || next.overhead().compareTo(BigDecimal.valueOf(1000)) > 0) throw Problem.invalidField("overhead", "Use between 0 and 1000.");
        var off = next.daysOff() == null ? lists.settings().daysOff() : next.daysOff().stream().distinct().sorted().toList();
        if (off.size() > 6 || off.stream().anyMatch(d -> d < 1 || d > 7)) throw Problem.invalidField("daysOff", "Leave at least one working day.");
        db.execute("INSERT INTO manufacturing.settings (company_id, overhead, planned_time, changes_needed, days_off) VALUES (?::uuid, ?, ?, ?, ?::smallint[]) ON CONFLICT (company_id) DO UPDATE SET overhead = excluded.overhead, planned_time = excluded.planned_time, changes_needed = excluded.changes_needed, days_off = excluded.days_off", actor.requireCompany(), next.overhead(), next.plannedTime(), next.changesNeeded(), (Object) off.toArray(Integer[]::new));
        history.add("company", actor.companyId(), "changed production settings");
    }

    // ---- lists

    @GetMapping("/lists/{id}/cost")
    @Transactional
    public MaterialLists.Cost cost(@PathVariable UUID id, @RequestParam(required = false) BigDecimal quantity) {
        var list = records.get(LIST, id);
        Actor.current().require(ManufacturingTypes.COSTS);
        var many = quantity == null ? list.number("makes") : quantity;
        lists.wrongAmount(list.link("itemId"), many).ifPresent(p -> { throw Problem.invalidField("quantity", p); });
        return lists.cost(id, many);
    }

    @PostMapping("/lists/{id}/version")
    @Transactional
    public Made version(@PathVariable UUID id) { return new Made(lists.nextEdition(records.get(LIST, id))); }

    // ---- orders

    private Rec run(UUID id) {
        records.get(ORDER, id);
        Actor.current().require(ManufacturingTypes.RUN);
        return production.working(id);
    }

    private List<MaterialView> materials(UUID order, UUID warehouse, Integer step, int steps) {
        var today = companies.get().today();
        var materials = db.fetch("""
                SELECT m.id, m.item_id, i.name, u.symbol, coalesce(k.tracking, 'NONE'), m.quantity, m.used, (%s),
                       least(m.step, ?), m.taken,
                       (SELECT array_agg(x.n ORDER BY x.n) FROM (SELECT g.lot_number || CASE WHEN sum(g.quantity) = 1 THEN '' ELSE ': ' || trim_scale(sum(g.quantity)) END AS n FROM manufacturing.issue g WHERE g.material_id = m.id AND g.lot_number IS NOT NULL GROUP BY g.lot_number HAVING sum(g.quantity) > 0) x)
                  FROM manufacturing.order_material m JOIN catalogue.item i ON i.id = m.item_id JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN inventory.item_rule k ON k.item_id = m.item_id WHERE m.parent_id = ?::uuid AND (?::int IS NULL OR least(m.step, ?) = ?::int) ORDER BY m.position
                """.formatted(FactoryMaterials.RESERVED.formatted("m.id")),
                today, Math.max(steps, 1), order, step, Math.max(steps, 1), step);
        if (materials.isEmpty()) return List.of();
        var balances = recovery.balances(warehouse, today).stream().collect(java.util.stream.Collectors.toMap(FactoryMaterials.Balance::item, b -> b));
        var incoming = new HashMap<UUID, BigDecimal>();
        db.fetch("""
                SELECT l.item_id, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)) FROM inventory.receipt r
                  JOIN inventory.receipt_line l ON l.parent_id = r.id WHERE r.warehouse_id = ?::uuid AND r.state = 'WAITING' AND r.archived_at IS NULL
                 GROUP BY l.item_id
                """, warehouse).forEach(r -> incoming.put(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
        for (var t : recovery.incoming(warehouse, today, false)) incoming.merge(t.item(), t.quantity(), BigDecimal::add);
        var allocated = new HashMap<UUID, BigDecimal>();
        return materials.map(r -> {
            var item = r.get(1, UUID.class);
            var balance = balances.get(item);
            var reserved = r.get(7, BigDecimal.class);
            var need = r.get(5, BigDecimal.class).subtract(r.get(6, BigDecimal.class)).subtract(reserved).max(BigDecimal.ZERO);
            var free = balance == null ? BigDecimal.ZERO : balance.free().subtract(allocated.getOrDefault(item, BigDecimal.ZERO)).max(BigDecimal.ZERO);
            allocated.merge(item, free.min(need), BigDecimal::add);
            var missing = need.subtract(free).max(BigDecimal.ZERO);
            var lots = r.get(10, String[].class);
            return new MaterialView(r.get(0, UUID.class), item, r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), reserved, free, missing, r.get(8, Integer.class), r.get(9, String.class), lots == null ? List.of() : List.of(lots),
                    balance == null ? BigDecimal.ZERO : balance.held(), balance == null ? BigDecimal.ZERO : balance.expired(), incoming.getOrDefault(item, BigDecimal.ZERO));
        });
    }

    private String unitOf(UUID item) { return db.fetchSingle("SELECT u.symbol FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", item).get(0, String.class); }

    private static List<String> list(String[] all) { return all == null ? List.of() : List.of(all); }

    private static final String PEOPLE = "(SELECT array_agg(u.name ORDER BY t.started_at) FROM manufacturing.work_time t JOIN platform.app_user u ON u.id = t.user_id WHERE t.work_order_id = w.id AND t.ended_at IS NULL)";

    @GetMapping("/orders/{id}")
    @Transactional(readOnly = true)
    public OrderView order(@PathVariable UUID id) {
        var order = records.get(ORDER, id);
        var jobs = production.jobs(id);
        var names = db.fetch("SELECT w.id, c.name, " + PEOPLE + ", p.name FROM manufacturing.work_order w LEFT JOIN manufacturing.work_centre c ON c.id = w.centre_id LEFT JOIN contacts.contact p ON p.id = w.supplier_id WHERE w.order_id = ?::uuid", id).intoMap(r -> r.get(0, UUID.class));
        var outside = db.fetch("SELECT work_id, id, number || CASE state WHEN 'BACK' THEN ', back' ELSE ', ' || trim_scale(quantity - good - lost) || ' there' END FROM manufacturing.outside WHERE order_id = ?::uuid ORDER BY id", id).intoGroups(r -> r.get(0, UUID.class), r -> new Named(r.get(1, UUID.class), r.get(2, String.class)));
        var prefix = order.text("number").length() + 2;
        var steps = jobs.isEmpty() && order.is("state", "PLANNED") && order.get("listId") != null
                ? lists.steps(order.link("listId")).stream().map(s -> new StepView(null, s.step(), s.name(), s.centreName(), "WAITING", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, List.of(), s.supplierName(), List.of())).toList()
                : jobs.stream().map(j -> new StepView(j.id(), j.step(), j.name().substring(prefix), names.get(j.id()).get(1, String.class), j.state(), j.good(), j.scrapped(), production.left(order, jobs, j).max(BigDecimal.ZERO), list(names.get(j.id()).get(2, String[].class)), names.get(j.id()).get(3, String.class), outside.getOrDefault(j.id(), List.of()))).toList();
        var output = db.fetch("SELECT o.date, o.quantity, o.lots, u.name FROM manufacturing.output o LEFT JOIN platform.app_user u ON u.id = o.user_id WHERE o.order_id = ?::uuid AND o.quantity > 0 ORDER BY o.id DESC LIMIT 50", id)
                .map(r -> new OutputView(r.get(0, LocalDate.class), r.get(1, BigDecimal.class), list(r.get(2, String[].class)), r.get(3, String.class)));
        var checks = db.fetch("SELECT id, number FROM manufacturing.quality_check WHERE order_id = ?::uuid AND state = 'WAITING' ORDER BY id", id).map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class)));
        var left = order.number("quantity").subtract(order.number("made")).subtract(order.number("scrapped"));
        return new OrderView(left, unitOf(order.link("itemId")), workshop.tracking(order.link("itemId")), materials(id, order.link("warehouseId"), null, steps.size()), steps, output, checks, order.is("state", "DOING") && left.signum() == 0 && checks.isEmpty());
    }

    @GetMapping("/orders/{id}/cost")
    @Transactional(readOnly = true)
    public CostView orderCost(@PathVariable UUID id) {
        records.get(ORDER, id);
        Actor.current().require(ManufacturingTypes.COSTS);
        var lines = new ArrayList<CostLine>();
        for (var r : db.fetch("SELECT i.name, g.lot_number, g.date, g.quantity, u.symbol, g.value, g.owner_contact_id IS NOT NULL FROM manufacturing.issue g JOIN catalogue.item i ON i.id = g.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE g.order_id = ?::uuid ORDER BY g.id LIMIT 1000", id)) {
            var quantity = r.get(3, BigDecimal.class);
            var detail = r.get(6, Boolean.class) ? "belongs to someone else" : r.get(1, String.class);
            lines.add(new CostLine(r.get(0, String.class), quantity.signum() < 0 ? "put back" + (detail == null ? "" : ", " + detail) : detail, r.get(2, LocalDate.class), quantity, r.get(4, String.class), r.get(5, BigDecimal.class).divide(quantity, 4, java.math.RoundingMode.HALF_UP), r.get(5, BigDecimal.class)));
        }
        for (var r : db.fetch("SELECT i.name, b.date, b.quantity, u.symbol, b.value FROM manufacturing.by_product b JOIN catalogue.item i ON i.id = b.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE b.order_id = ?::uuid ORDER BY b.id LIMIT 1000", id))
            lines.add(new CostLine(r.get(0, String.class), "by-product, taken off", r.get(1, LocalDate.class), r.get(2, BigDecimal.class).negate(), r.get(3, String.class), r.get(4, BigDecimal.class).divide(r.get(2, BigDecimal.class), 4, java.math.RoundingMode.HALF_UP), r.get(4, BigDecimal.class).negate()));
        for (var r : db.fetch("SELECT c.kind, w.name, u.name, c.date, c.minutes, c.rate, c.amount, c.planned FROM manufacturing.work_cost c JOIN manufacturing.work_order w ON w.id = c.work_order_id LEFT JOIN platform.app_user u ON u.id = c.user_id WHERE c.order_id = ?::uuid ORDER BY c.id LIMIT 1000", id)) {
            var kind = r.get(0, String.class);
            var step = r.get(1, String.class).replaceFirst("^[^,]*, ", "");
            lines.add(new CostLine((switch (kind) { case "LABOUR" -> "Labour"; case "MACHINE" -> "Machine"; case "OUTSIDE" -> "Outside work"; default -> "Overhead"; }) + ", " + step, r.get(7, Boolean.class) ? "planned time, nobody recorded it" : kind.equals("LABOUR") ? r.get(2, String.class) : null, r.get(3, LocalDate.class),
                    r.get(4, BigDecimal.class), r.get(4) == null ? null : "min", r.get(5, BigDecimal.class), r.get(6, BigDecimal.class)));
        }
        return db.fetchSingle("""
                SELECT o.planned_materials, o.planned_work, o.planned_overhead, c.materials, c.labour, c.machine, c.overhead, c.finished, c.scrap, c.unfinished, o.made, o.quantity, c.outside FROM manufacturing.production_order o JOIN manufacturing.order_cost c ON c.order_id = o.id WHERE o.id = ?::uuid""", id)
                .map(r -> {
                    var made = r.get(10, BigDecimal.class);
                    var planned = r.get(0, BigDecimal.class).add(r.get(1, BigDecimal.class)).add(r.get(2, BigDecimal.class));
                    return new CostView(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class), r.get(12, BigDecimal.class), made,
                            made.signum() == 0 ? null : r.get(7, BigDecimal.class).divide(made, 4, java.math.RoundingMode.HALF_UP), planned.divide(r.get(11, BigDecimal.class), 4, java.math.RoundingMode.HALF_UP), lines);
                });
    }

    record Size(BigDecimal quantity) {}

    @PostMapping("/orders/{id}/quantity")
    @Transactional
    public void resize(@PathVariable UUID id, @RequestBody Size size) { production.resize(run(id), size.quantity()); }

    @PostMapping("/orders/{id}/reserve")
    @Transactional
    public void reserve(@PathVariable UUID id) { production.reserve(run(id)); }

    @PostMapping("/orders/{id}/take")
    @Transactional
    public void take(@PathVariable UUID id, @RequestBody Taking what) { production.take(run(id), what.lines() == null ? List.of() : what.lines()); }

    @PostMapping("/orders/{id}/back")
    @Transactional
    public void back(@PathVariable UUID id, @RequestBody Back what) { production.giveBack(run(id), what.material(), what.quantity(), what.lots()); }

    /** For orders without steps. Orders with steps report on the floor. */
    @PostMapping("/orders/{id}/report")
    @Transactional
    public void reportOrder(@PathVariable UUID id, @RequestBody Production.Report what) { production.report(run(id), null, what); }

    // ---- floor

    @GetMapping("/floor")
    @Transactional(readOnly = true)
    public Floor floor(@RequestParam(required = false) UUID centre) {
        var actor = Actor.current();
        actor.require(ManufacturingTypes.FLOOR);
        var today = companies.get().today();
        var centres = db.fetch("SELECT id, name FROM manufacturing.work_centre WHERE archived_at IS NULL ORDER BY name").map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class)));
        var work = db.fetch("SELECT w.id, o.id, o.number, i.name, w.name, c.name, w.state, u.symbol, o.due_on, o.urgent, " + PEOPLE + """
                , EXISTS (SELECT 1 FROM manufacturing.work_time t WHERE t.work_order_id = w.id AND t.ended_at IS NULL AND t.user_id = ?::uuid),
                       CASE WHEN w.step = 1 THEN o.quantity ELSE b.good - (SELECT coalesce(sum(q.quantity), 0) FROM manufacturing.quality_check q WHERE q.work_order_id = b.id AND q.state = 'WAITING') END - w.good - w.scrapped, o.scheduled_on
                  FROM manufacturing.work_order w JOIN manufacturing.production_order o ON o.id = w.order_id JOIN catalogue.item i ON i.id = o.item_id JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN manufacturing.work_centre c ON c.id = w.centre_id
                  LEFT JOIN manufacturing.work_order b ON b.order_id = w.order_id AND b.step = w.step - 1
                 WHERE w.supplier_id IS NULL AND w.state IN ('READY', 'DOING', 'PAUSED') AND o.state IN ('RELEASED', 'DOING') AND (?::uuid IS NULL OR w.centre_id = ?::uuid) ORDER BY w.state <> 'DOING', o.urgent DESC, o.due_on, o.number, w.step LIMIT 200""", actor.userId(), centre, centre)
                .map(r -> new Row(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class).substring(r.get(2, String.class).length() + 2), r.get(5, String.class), r.get(6, String.class), r.get(12, BigDecimal.class), r.get(7, String.class),
                        r.get(8, LocalDate.class), r.get(8, LocalDate.class).isBefore(today), r.get(9, Boolean.class), list(r.get(10, String[].class)), r.get(11, Boolean.class), r.get(13, LocalDate.class)));
        var running = db.fetchOne("SELECT w.id, w.name FROM manufacturing.work_time t JOIN manufacturing.work_order w ON w.id = t.work_order_id WHERE t.user_id = ?::uuid AND t.ended_at IS NULL", actor.userId());
        return new Floor(centres, work, running == null ? null : new Named(running.get(0, UUID.class), running.get(1, String.class)));
    }

    private Rec orderOf(UUID work) {
        Actor.current().require(ManufacturingTypes.FLOOR);
        var row = db.fetchOne("SELECT order_id FROM manufacturing.work_order WHERE id = ?::uuid", work);
        if (row == null) throw Problem.notFound();
        production.here(work);
        return production.working(row.get(0, UUID.class));
    }

    @GetMapping("/work/{id}")
    @Transactional(readOnly = true)
    public Job job(@PathVariable UUID id) {
        var actor = Actor.current();
        actor.require(ManufacturingTypes.FLOOR);
        var r = db.fetchOne("SELECT w.order_id, c.name, w.instructions, " + PEOPLE + ", (SELECT t.started_at FROM manufacturing.work_time t WHERE t.work_order_id = w.id AND t.ended_at IS NULL AND t.user_id = ?::uuid), (SELECT coalesce(sum(minutes), 0) FROM manufacturing.work_cost k WHERE k.work_order_id = w.id AND k.kind = 'LABOUR') FROM manufacturing.work_order w LEFT JOIN manufacturing.work_centre c ON c.id = w.centre_id WHERE w.id = ?::uuid", actor.userId(), id);
        if (r == null) throw Problem.notFound();
        var order = Actor.withModuleRights(() -> records.get(ORDER, r.get(0, UUID.class)));
        var jobs = production.jobs(order.id());
        var job = jobs.stream().filter(j -> j.id().equals(id)).findFirst().orElseThrow();
        var item = order.link("itemId");
        var reasons = db.fetch("SELECT id, name FROM manufacturing.scrap_reason WHERE archived_at IS NULL ORDER BY name").map(x -> new Named(x.get(0, UUID.class), x.get(1, String.class)));
        var allDone = order.is("state", "DOING") && jobs.stream().allMatch(j -> j.state().equals("DONE"));
        return new Job(id, order.id(), order.text("number"), item, order.labels().get("itemId"), unitOf(item), workshop.tracking(item), job.step(), jobs.size(), job.name().substring(order.text("number").length() + 2), r.get(1, String.class), job.state(), production.left(order, jobs, job).max(BigDecimal.ZERO), job.good(), job.scrapped(),
                order.number("quantity"), order.date("dueOn"), order.yes("urgent"), r.get(2, String.class), order.text("note"), order.link("listId"), job.setupMinutes().add(job.runMinutes().multiply(order.number("quantity"))), r.get(5, BigDecimal.class), r.get(4, OffsetDateTime.class), list(r.get(3, String[].class)),
                materials(order.id(), order.link("warehouseId"), job.step(), jobs.size()), reasons, order.text("lot"), job.step() == jobs.size(), allDone && actor.can(ManufacturingTypes.RUN),
                db.fetchSingle("SELECT sum(made) FROM manufacturing.machine_signal WHERE work_order_id = ?::uuid", id).get(0, BigDecimal.class));
    }

    @PostMapping("/work/{id}/start")
    @Transactional
    public void start(@PathVariable UUID id) { production.start(orderOf(id), id); }

    /** @param everyone also stops the others. For whoever may run orders */
    @PostMapping("/work/{id}/pause")
    @Transactional
    public void pause(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean everyone) {
        var order = orderOf(id);
        if (everyone) Actor.current().require(ManufacturingTypes.RUN);
        production.pause(order, id, everyone ? null : Actor.current().userId());
    }

    @PostMapping("/work/{id}/time")
    @Transactional
    public void time(@PathVariable UUID id, @RequestBody Time time) { production.addTime(orderOf(id), id, time.minutes()); }

    @PostMapping("/work/{id}/report")
    @Transactional
    public void report(@PathVariable UUID id, @RequestBody Production.Report what) { production.report(orderOf(id), id, what); }

    // ---- quality

    @PostMapping("/checks/{id}/decide")
    @Transactional
    public Made decide(@PathVariable UUID id, @RequestBody Quality.Decision decision) {
        records.get(CHECK, id);
        Actor.current().require(ManufacturingTypes.DECIDE);
        return new Made(quality.decide(Actor.withModuleRights(() -> records.lock(CHECK, id)), decision));
    }

    // ---- what to make

    /** Products with a list that will run short, because of orders or of their lowest amount. */
    @GetMapping("/to-make")
    @Transactional(readOnly = true)
    public List<ToMake> toMake() {
        Actor.current().require(ORDER + ".create");
        var found = new ArrayList<ToMake>();
        for (var r : db.fetch("""
                WITH made AS (SELECT DISTINCT item_id FROM manufacturing.material_list WHERE state = 'ACTIVE' AND archived_at IS NULL),
                     asked AS (SELECT item_id, warehouse_id FROM inventory.reorder_rule WHERE archived_at IS NULL
                         UNION SELECT l.item_id, d.warehouse_id FROM inventory.delivery_line l JOIN inventory.delivery d ON d.id = l.parent_id WHERE d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL
                         UNION SELECT m.item_id, o.warehouse_id FROM manufacturing.order_material m JOIN manufacturing.production_order o ON o.id = m.parent_id WHERE o.state IN ('PLANNED', 'RELEASED', 'DOING') AND o.archived_at IS NULL)
                SELECT a.item_id, i.name, u.symbol, a.warehouse_id, w.name, coalesce(r.at_least, 0), coalesce(r.fill_to, 0) FROM asked a JOIN made ON made.item_id = a.item_id JOIN catalogue.item i ON i.id = a.item_id JOIN catalogue.unit u ON u.id = i.unit_id JOIN inventory.warehouse w ON w.id = a.warehouse_id
                  LEFT JOIN inventory.reorder_rule r ON r.item_id = a.item_id AND r.warehouse_id = a.warehouse_id AND r.archived_at IS NULL WHERE i.archived_at IS NULL ORDER BY i.name, w.name LIMIT 500""")) {
            var item = r.get(0, UUID.class);
            var warehouse = r.get(3, UUID.class);
            var level = stock.level(item, warehouse);
            var then = level.onHand().add(level.incoming()).subtract(level.outgoing());
            if (then.compareTo(r.get(5, BigDecimal.class)) >= 0) continue;
            var waiting = db.fetch("""
                    SELECT number, min(day) FROM (SELECT coalesce(d.order_number, nullif(d.number, 'Draft'), (SELECT c.name FROM contacts.contact c WHERE c.id = d.contact_id), 'Draft') AS number, coalesce(d.expected_on, d.date) AS day FROM inventory.delivery d JOIN inventory.delivery_line l ON l.parent_id = d.id WHERE l.item_id = ?::uuid AND d.warehouse_id = ?::uuid AND d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL
                      UNION ALL SELECT o.number, o.starts_on FROM manufacturing.production_order o JOIN manufacturing.order_material m ON m.parent_id = o.id WHERE m.item_id = ?::uuid AND o.warehouse_id = ?::uuid AND m.quantity > m.used AND o.state IN ('PLANNED', 'RELEASED', 'DOING') AND o.archived_at IS NULL) x
                     GROUP BY number ORDER BY 2, 1 LIMIT 20""", item, warehouse, item, warehouse);
            var today = companies.get().today();
            var day = waiting.isEmpty() ? null : waiting.getFirst().get(1, LocalDate.class);
            found.add(new ToMake(item, r.get(1, String.class), r.get(2, String.class), warehouse, r.get(4, String.class), level.onHand(), level.incoming(), level.outgoing(), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class).max(r.get(5, BigDecimal.class)).subtract(then),
                    day == null ? null : day.isBefore(today) ? today : day, waiting.getValues(0, String.class)));
        }
        return found;
    }

    @PostMapping("/to-make")
    @Transactional
    public List<UUID> make(@RequestBody Plan plan) {
        if (plan.rows() == null || plan.rows().isEmpty()) throw Problem.invalid("Choose at least one product.");
        if (plan.rows().size() > 200) throw Problem.invalid("Choose at most 200 products at once.");
        if (plan.rows().stream().anyMatch(w -> w.item() == null || w.warehouse() == null || w.quantity() == null || w.quantity().signum() <= 0)) throw Problem.invalid("Each row needs a product, a warehouse and an amount above zero.");
        var today = companies.get().today();
        return plan.rows().stream().flatMap(w -> lists.batches(w.item(), w.quantity(), today).stream().map(part -> {
            var due = w.dueOn() == null || w.dueOn().isBefore(today) ? today : w.dueOn();
            var values = new HashMap<String, Object>();
            values.put("itemId", w.item());
            values.put("warehouseId", w.warehouse());
            values.put("quantity", part);
            values.put("startsOn", today);
            values.put("dueOn", due);
            values.put("orderNumber", w.orderNumber() != null && w.orderNumber().length() > 200 ? w.orderNumber().substring(0, 200) : w.orderNumber());
            return records.create(ORDER, values);
        })).toList();
    }

    // ---- material planning

    record Planned(UUID warehouse, List<MaterialPlan.Chosen> rows) {}

    @GetMapping("/plan")
    @Transactional(readOnly = true)
    public MaterialPlan.Plan plan(@RequestParam UUID warehouse, @RequestParam(defaultValue = "60") int days, @RequestParam(defaultValue = "7") int together) {
        mayPlanMaterials();
        return planning.plan(warehouse, days, together);
    }

    @PostMapping("/plan")
    @Transactional
    public MaterialPlan.Made carryOut(@RequestBody Planned plan) {
        mayPlanMaterials();
        return planning.carryOut(plan.warehouse(), plan.rows());
    }

    private static void mayPlanMaterials() {
        if (!Actor.current().can(ORDER + ".create")) Actor.current().require(ManufacturingTypes.PLAN_VIEW);
    }
}
