package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;
import static com.modulyard.farm.internal.Settings.blank;
import static com.modulyard.farm.internal.Settings.with;

import com.modulyard.farm.internal.Costs.Subject;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the screens of the farm need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/farm")
@Transactional
class FarmController {

    record Id(UUID id) {}
    record Named(UUID id, String name) {}
    record Goods(UUID item, String name, BigDecimal quantity, String unit) {}
    record Task(UUID id, String number, String title, String kind, String state, LocalDate dueOn, OffsetDateTime doneAt, String person, String place, String result, BigDecimal hours, List<Goods> goods, boolean late, UUID planting, UUID field, UUID herd) {}
    record Bar(UUID id, String title, String crop, String field, UUID fieldId, String state, BigDecimal area, LocalDate from, LocalDate to, BigDecimal expected, BigDecimal harvested, String unit, LocalDate harvestFrom, String waitReason) {}
    record Closed(UUID id, String name, OffsetDateTime until) {}
    record Group(UUID id, String name, String species, int heads, Integer most, String place, boolean each, UUID item, String itemName, String unit, BigDecimal today, LocalDate milkFrom, LocalDate meatFrom, String waitReason, List<String> apart) {}
    record Beast(UUID id, String tag, String name, String herd, LocalDate on, String text) {}
    record Today(LocalDate day, List<Task> tasks, List<Bar> ready, List<Closed> closed, List<Group> herds, List<Beast> births, String areaUnit, boolean started, boolean canWork, boolean canReap, boolean canCare) {}
    record Place(UUID id, String name, String kind, BigDecimal area, BigDecimal free, boolean watered, OffsetDateTime closedUntil, List<Bar> plantings, List<String> animals) {}
    record Map(int year, String areaUnit, List<Place> places) {}
    record Cost(LocalDate day, String kind, String text, String item, BigDecimal quantity, String unit, String lot, BigDecimal amount) {}
    record Reaped(UUID id, String number, LocalDate day, BigDecimal quantity, BigDecimal lost, String grade, String page) {}
    /** @param each what one unit of the harvest cost, or null as long as nobody knows */
    record OfPlanting(Bar bar, String areaUnit, String rotation, List<Task> tasks, List<Reaped> harvests, List<Cost> costs, BigDecimal total, BigDecimal each, boolean canWork, boolean canReap, boolean canMoney) {}
    record OfField(String areaUnit, BigDecimal free, OffsetDateTime closedUntil, List<Bar> plantings, List<Task> tasks, List<Group> herds, BigDecimal cost, boolean canWork) {}
    record DayOf(LocalDate day, BigDecimal quantity, BigDecimal thrown) {}
    record Event(LocalDate day, String kind, String animal, BigDecimal number, String text, String person) {}
    record Treated(UUID id, String number, LocalDate day, String product, String dose, String reason, LocalDate milkFrom, LocalDate meatFrom) {}
    record OfHerd(Group group, String weightUnit, List<Beast> animals, List<DayOf> days, List<Event> events, List<Task> tasks, List<Treated> treatments, UUID feed, String feedName, BigDecimal feedDay, String feedUnit, BigDecimal cost, BigDecimal worth, boolean canWork, boolean canCare, boolean canMoney) {}
    record OfAnimal(String state, String sex, UUID herdId, String herd, String species, String weightUnit, BigDecimal weight, BigDecimal gain, LocalDate bredOn, String bredWith, boolean pregnant, LocalDate dueOn, LocalDate milkFrom, LocalDate meatFrom, String waitReason, Named mother, Named father, List<Beast> young, List<Event> events, List<Treated> treatments, List<Named> groups, boolean canCare) {}
    record Day(LocalDate day) {}
    record Finish(String state, LocalDate day, String why) {}
    record Change(String kind, LocalDate day, int number, String text) {}
    record Move(List<UUID> animals, UUID herd, LocalDate day) {}
    record Hint(String text, String unit, BigDecimal most) {}
    record Label(String company, String number, String crop, String field, LocalDate day, LocalDate bestBefore, BigDecimal quantity, String unit, String page) {}
    record Origin(UUID harvest, UUID planting, String number, String crop, String field, LocalDate sownOn, LocalDate day, String page, List<Task> tasks) {}
    record Options(Settings.Values values, List<Named> warehouses, boolean started) {}
    record Count(int count) {}

    private static final String TASKS = """
            SELECT t.id, t.number, t.title, t.kind, t.state, t.due_on, t.done_at, u.name, coalesce(p.title, h.name, f.name), t.result, t.hours, t.planting_id, t.field_id, t.herd_id FROM farm.task t LEFT JOIN platform.app_user u ON u.id = t.person_id
              LEFT JOIN farm.planting p ON p.id = t.planting_id LEFT JOIN farm.herd h ON h.id = t.herd_id LEFT JOIN farm.field f ON f.id = t.field_id WHERE t.archived_at IS NULL\s""";
    private static final String BARS = """
            SELECT p.id, p.title, c.name, f.name, f.id, p.state, p.area, coalesce(p.sown_on, p.sow_on), coalesce(p.finished_on, p.ready_on), p.expected, p.harvested, u.symbol, p.harvest_from, p.wait_reason FROM farm.planting p JOIN farm.crop c ON c.id = p.crop_id JOIN farm.field f ON f.id = p.field_id
              JOIN catalogue.item i ON i.id = c.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE p.archived_at IS NULL AND p.state <> 'CANCELLED'\s""";
    private static final String GROUPS = """
            SELECT h.id, h.name, h.species, h.heads, h.most, f.name, h.each_animal, h.item_id, i.name, u.symbol, (SELECT coalesce(sum(g.quantity), 0) FROM farm.gathered g WHERE g.herd_id = h.id AND g.item_id = h.item_id AND g.day = ?::date), h.milk_from, h.meat_from, h.wait_reason
              FROM farm.herd h LEFT JOIN farm.field f ON f.id = h.field_id LEFT JOIN catalogue.item i ON i.id = h.item_id LEFT JOIN catalogue.unit u ON u.id = i.unit_id WHERE h.archived_at IS NULL\s""";
    private static final String TREATED = "SELECT t.id, t.number, t.given_on, p.name, t.dose, t.reason, t.milk_from, t.meat_from FROM farm.treatment t JOIN farm.product p ON p.id = t.product_id WHERE t.archived_at IS NULL AND ";

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Costs costs;
    private final Fields fields;
    private final Work work;
    private final Herds herds;
    private final Starter starter;
    private final String web;

    FarmController(DSLContext db, Company.Current companies, Records records, Settings settings, Costs costs, Fields fields, Work work, Herds herds, Starter starter, @Value("${modulyard.web-url}") String web) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.costs = costs;
        this.fields = fields;
        this.work = work;
        this.herds = herds;
        this.starter = starter;
        this.web = web;
    }

    private static boolean can(String permission) { return Actor.current().can(permission); }
    private static void need(String permission) { Actor.current().require(permission); }
    private static void any() { if (!can(FarmTypes.WORK) && !can(FarmTypes.REAP)) need(FarmTypes.CARE); }
    /** Who works on the farm sees the whole day. Somebody else, such as an accountant, sees what their role lets them read. */
    private static boolean sees(String type) {
        return can(FarmTypes.WORK) || can(FarmTypes.REAP) || can(FarmTypes.CARE) || Actor.current().scopeOf(type + ".view").filter(s -> s == com.modulyard.platform.Scope.ALL).isPresent();
    }
    private static void look() { if (!sees("farm.field")) any(); }
    /** Stops when the person may not see this record, or it is put away. */
    private Rec get(String type, UUID id) {
        var r = records.get(type, id);
        if (r.archived()) throw Problem.conflict("Restore this record before you change it.");
        return r;
    }
    /** The buttons of the farm write into records that the person may only read. */
    private static <T> T inside(java.util.function.Supplier<T> work) { return Actor.withModuleRights(work); }
    private static void doing(Runnable work) { Actor.withModuleRights(() -> { work.run(); return null; }); }
    String page(UUID key) { return settings.get().pageOpen() ? web + "/from-the-farm/" + Actor.current().requireCompany() + "/" + key : null; }

    List<Task> tasks(String where, Object... values) {
        var today = companies.get().today();
        return db.resultQuery(TASKS + where, values).fetch(r -> new Task(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, OffsetDateTime.class), r.get(7, String.class), r.get(8, String.class), r.get(9, String.class), r.get(10, BigDecimal.class),
                db.fetch("SELECT l.item_id, i.name, l.quantity, u.symbol FROM farm.task_line l JOIN catalogue.item i ON i.id = l.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE l.parent_id = ?::uuid ORDER BY l.position", r.get(0)).map(l -> new Goods(l.get(0, UUID.class), l.get(1, String.class), l.get(2, BigDecimal.class), l.get(3, String.class))),
                r.get(4).equals("PLANNED") && r.get(5, LocalDate.class).isBefore(today), r.get(11, UUID.class), r.get(12, UUID.class), r.get(13, UUID.class)));
    }
    private List<Bar> bars(String where, Object... values) {
        return db.resultQuery(BARS + where, values).fetch(r -> new Bar(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, String.class), r.get(6, BigDecimal.class), r.get(7, LocalDate.class), r.get(8, LocalDate.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), r.get(11, String.class), r.get(12, LocalDate.class), r.get(13, String.class)));
    }
    private List<Group> groups(String where, Object... values) {
        var today = companies.get().today();
        var all = new java.util.ArrayList<Object>(List.of(today));
        all.addAll(List.of(values));
        return db.resultQuery(GROUPS + where, all.toArray()).fetch(r -> new Group(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, Boolean.class), r.get(7, UUID.class), r.get(8, String.class), r.get(9, String.class), r.get(10, BigDecimal.class),
                later(r.get(11, LocalDate.class), today), later(r.get(12, LocalDate.class), today), r.get(13, String.class), herds.waiting(r.get(0, UUID.class), today)));
    }
    private static LocalDate later(LocalDate day, LocalDate today) { return day != null && day.isAfter(today) ? day : null; }
    private List<Treated> treated(String where, UUID id) {
        return db.fetch(TREATED + where + " ORDER BY t.given_on DESC, t.number DESC LIMIT 20", id).map(r -> new Treated(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, LocalDate.class), r.get(7, LocalDate.class)));
    }
    private List<Event> events(String where, UUID id) {
        return db.fetch("SELECT e.day, e.kind, a.tag, e.number, e.text, u.name FROM farm.event e LEFT JOIN farm.animal a ON a.id = e.animal_id LEFT JOIN platform.app_user u ON u.id = e.user_id WHERE " + where + " ORDER BY e.day DESC, e.made_at DESC LIMIT 60", id)
                .map(r -> new Event(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, String.class), r.get(5, String.class)));
    }
    private List<Beast> beasts(String sql, Object... values) { return db.resultQuery(sql, values).fetch(r -> new Beast(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, String.class))); }

    // ---- today and the map

    @GetMapping("/today")
    Today today() {
        look();
        var s = settings.get();
        var today = companies.get().today();
        var started = db.fetchOne("SELECT 1 FROM farm.field LIMIT 1") != null || db.fetchOne("SELECT 1 FROM farm.herd LIMIT 1") != null;
        return new Today(today, !sees("farm.task") ? List.of() : tasks("AND t.state = 'PLANNED' AND t.due_on <= ?::date ORDER BY t.due_on, t.number LIMIT 60", today.plusDays(1)),
                !sees("farm.planting") ? List.of() : bars("AND (p.state = 'HARVEST' OR p.state = 'GROWING' AND p.ready_on <= ?::date) ORDER BY p.ready_on NULLS LAST, p.number", today.plusDays(s.readyDays())),
                db.fetch("SELECT id, name, enter_from FROM farm.field WHERE enter_from > now() AND archived_at IS NULL ORDER BY enter_from").map(r -> new Closed(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class))),
                !sees("farm.herd") ? List.of() : groups("ORDER BY h.name"), !sees("farm.animal") ? List.of() : beasts("SELECT a.id, a.tag, a.name, h.name, a.due_on, a.bred_with FROM farm.animal a JOIN farm.herd h ON h.id = a.herd_id WHERE a.state = 'HERE' AND a.archived_at IS NULL AND a.due_on <= ?::date ORDER BY a.due_on, a.tag", today.plusDays(s.dueDays())),
                Settings.area(s), started, can(FarmTypes.WORK), can(FarmTypes.REAP), can(FarmTypes.CARE));
    }

    @GetMapping("/map")
    Map map(@RequestParam(required = false) Integer year) {
        look();
        var today = companies.get().today();
        int y = year == null ? today.getYear() : Math.clamp(year, 1900, 2900);
        LocalDate from = LocalDate.of(y, 1, 1), to = LocalDate.of(y, 12, 31);
        var all = !sees("farm.planting") ? List.<Bar>of() : bars("AND p.state <> 'FAILED' AND coalesce(p.sown_on, p.sow_on) <= ?::date AND coalesce(p.finished_on, p.ready_on, ?::date) >= ?::date ORDER BY 8, p.number", to, to, from);
        return new Map(y, Settings.area(settings.get()), db.fetch("SELECT f.id, f.name, f.kind, f.area, f.watered, CASE WHEN f.enter_from > now() THEN f.enter_from END, coalesce((SELECT array_agg(h.name || ': ' || h.heads ORDER BY h.name) FROM farm.herd h WHERE h.field_id = f.id AND h.archived_at IS NULL AND h.heads > 0), '{}') FROM farm.field f WHERE f.archived_at IS NULL ORDER BY f.place, f.name")
                .map(r -> new Place(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(3, BigDecimal.class).subtract(fields.busiest(r.get(0, UUID.class), today, today, null)).max(BigDecimal.ZERO), r.get(4, Boolean.class), r.get(5, OffsetDateTime.class),
                        all.stream().filter(b -> b.fieldId().equals(r.get(0, UUID.class))).toList(), sees("farm.herd") ? List.of(r.get(6, String[].class)) : List.of())));
    }

    // ---- plantings

    @GetMapping("/plantings/{id}")
    OfPlanting planting(@PathVariable UUID id) {
        var p = records.get(PLANTING, id);
        var bar = bars("AND p.id = ?::uuid", id);
        boolean money = can(FarmTypes.MONEY);
        var total = !money ? null : db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM farm.cost WHERE planting_id = ?::uuid", id).get(0, BigDecimal.class);
        var harvested = p.number("harvested");
        return new OfPlanting(bar.isEmpty() ? null : bar.getFirst(), Settings.area(settings.get()), p.is("state", "PLANNED") || p.is("state", "GROWING") ? fields.rotation(p.link("fieldId"), p.link("cropId"), p.date("sownOn") != null ? p.date("sownOn") : p.date("sowOn"), id) : null,
                tasks("AND t.planting_id = ?::uuid ORDER BY t.state = 'PLANNED' DESC, CASE WHEN t.state = 'PLANNED' THEN t.due_on END, t.done_at DESC, t.number LIMIT 60", id),
                db.fetch("SELECT id, number, day, quantity, lost, grade, key FROM farm.harvest WHERE planting_id = ?::uuid ORDER BY day DESC, number DESC", id).map(r -> new Reaped(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, String.class), page(r.get(6, UUID.class)))),
                !money ? List.of() : db.fetch("SELECT c.day, c.kind, c.text, i.name, c.quantity, u.symbol, c.lot, c.amount FROM farm.cost c LEFT JOIN catalogue.item i ON i.id = c.item_id LEFT JOIN catalogue.unit u ON u.id = i.unit_id WHERE c.planting_id = ?::uuid AND c.kind <> 'OUT' ORDER BY c.day DESC, c.id DESC", id)
                        .map(r -> new Cost(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, String.class), r.get(6, String.class), r.get(7, BigDecimal.class))),
                total, total == null || harvested == null || harvested.signum() == 0 ? null : total.divide(harvested, 4, RoundingMode.HALF_UP), can(FarmTypes.WORK), can(FarmTypes.REAP), money);
    }
    @PostMapping("/plantings/{id}/sow")
    void sow(@PathVariable UUID id, @RequestBody Day d) {
        need(FarmTypes.REAP);
        get(PLANTING, id);
        db.execute("SELECT 1 FROM farm.planting WHERE id = ?::uuid FOR UPDATE", id);
        fields.sow(records.get(PLANTING, id), d.day());
    }
    @PostMapping("/plantings/{id}/harvest")
    Id harvest(@PathVariable UUID id, @RequestBody Fields.Harvest h) { need(FarmTypes.REAP); get(PLANTING, id); return new Id(fields.harvest(id, h)); }
    @PostMapping("/plantings/{id}/finish")
    void finish(@PathVariable UUID id, @RequestBody Finish f) {
        need(FarmTypes.REAP);
        get(PLANTING, id);
        db.execute("SELECT 1 FROM farm.planting WHERE id = ?::uuid FOR UPDATE", id);
        var p = records.get(PLANTING, id);
        if (!p.is("state", "GROWING") && !p.is("state", "HARVEST")) throw Problem.conflict("This planting does not grow.");
        if (!"DONE".equals(f.state()) && !"FAILED".equals(f.state())) throw Problem.invalidField("state", "Choose one of the list.");
        if (f.day() == null || f.day().isAfter(companies.get().today()) || f.day().isBefore(p.date("sownOn"))) throw Problem.invalidField("day", "Choose a day after sowing, until today.");
        if (f.state().equals("FAILED") && blank(f.why()) == null) throw Problem.invalidField("why", "Write what happened.");
        if (f.state().equals("DONE") && p.number("harvested").signum() == 0) throw Problem.conflict("Nothing was harvested yet. Say that the crop was lost, or bring in a harvest.");
        fields.finish(p, f.day(), f.state(), f.why());
    }

    @GetMapping("/fields/{id}")
    OfField field(@PathVariable UUID id) {
        var f = records.get(FIELD, id);
        var today = companies.get().today();
        var until = db.fetchSingle("SELECT CASE WHEN enter_from > now() THEN enter_from END FROM farm.field WHERE id = ?::uuid", id).get(0, OffsetDateTime.class);
        return new OfField(Settings.area(settings.get()), f.number("area").subtract(fields.busiest(id, today, today, null)).max(BigDecimal.ZERO), until, bars("AND f.id = ?::uuid ORDER BY 8 DESC, p.number LIMIT 30", id),
                tasks("AND t.field_id = ?::uuid AND t.state <> 'CANCELLED' ORDER BY t.state = 'PLANNED' DESC, CASE WHEN t.state = 'PLANNED' THEN t.due_on END, t.done_at DESC, t.number LIMIT 20", id), groups("AND h.field_id = ?::uuid ORDER BY h.name", id),
                can(FarmTypes.MONEY) ? db.fetchSingle("SELECT coalesce(sum(c.amount), 0) FROM farm.cost c LEFT JOIN farm.planting p ON p.id = c.planting_id WHERE (c.field_id = ?::uuid OR p.field_id = ?::uuid) AND c.day > ?::date", id, id, today.minusYears(1)).get(0, BigDecimal.class) : null, can(FarmTypes.WORK));
    }

    // ---- work

    @PostMapping("/work")
    Id write(@RequestBody Work.New n) {
        need(FarmTypes.WORK);
        if (n.planting() != null) get(PLANTING, n.planting());
        if (n.field() != null) get(FIELD, n.field());
        if (n.herd() != null) get(HERD, n.herd());
        return new Id(inside(() -> work.write(n)));
    }
    @GetMapping("/work/{id}")
    Task task(@PathVariable UUID id) { any(); records.get(TASK, id); return tasks("AND t.id = ?::uuid", id).stream().findFirst().orElseThrow(Problem::notFound); }
    @PostMapping("/work/{id}/done")
    void done(@PathVariable UUID id, @RequestBody Work.Done d) { need(FarmTypes.WORK); get(TASK, id); doing(() -> work.done(id, d)); }
    /** What the label says about these goods, for the area in question. */
    @GetMapping("/hints/{item}")
    Hint hint(@PathVariable UUID item, @RequestParam(required = false) UUID planting) {
        any();
        var unit = db.fetchOne("SELECT u.symbol FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", item);
        if (unit == null) throw Problem.notFound();
        var u = unit.get(0, String.class);
        var p = db.fetchOne("SELECT most_per_area, harvest_days, enter_hours, milk_days, meat_days, most_times FROM farm.product WHERE item_id = ?::uuid AND archived_at IS NULL", item);
        if (p == null) return new Hint(null, u, null);
        var area = planting == null ? null : db.fetchOne("SELECT area FROM farm.planting WHERE id = ?::uuid", planting);
        var most = p.get(0) == null || area == null ? null : p.get(0, BigDecimal.class).multiply(area.get(0, BigDecimal.class));
        var said = new java.util.ArrayList<String>();
        if (most != null) said.add("At most " + companies.get().number(most) + " " + u + " here.");
        if (p.get(1, Integer.class) > 0) said.add("No harvest for " + p.get(1) + (p.get(1, Integer.class) == 1 ? " day." : " days."));
        if (p.get(2, Integer.class) > 0) said.add("Nobody goes in for " + p.get(2) + (p.get(2, Integer.class) == 1 ? " hour." : " hours."));
        if (p.get(5) != null) said.add("At most " + (p.get(5, Integer.class) == 1 ? "once" : p.get(5) + " times") + " on one planting.");
        return new Hint(said.isEmpty() ? null : String.join(" ", said), u, most);
    }

    // ---- animals

    @GetMapping("/herds/{id}")
    OfHerd herd(@PathVariable UUID id) {
        var h = records.get(HERD, id);
        var group = groups("AND h.id = ?::uuid", id);
        if (group.isEmpty()) throw Problem.notFound();
        var today = companies.get().today();
        boolean money = can(FarmTypes.MONEY);
        var feed = db.fetchOne("SELECT i.id, i.name, u.symbol FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", h.link("feedId"));
        return new OfHerd(group.getFirst(), Settings.weight(settings.get()),
                beasts("SELECT a.id, a.tag, a.name, a.sex, a.born_on, CASE WHEN a.pregnant THEN 'Birth on ' || a.due_on WHEN a.milk_from > ?::date OR a.meat_from > ?::date THEN 'Was treated' END FROM farm.animal a WHERE a.herd_id = ?::uuid AND a.state = 'HERE' AND a.archived_at IS NULL ORDER BY a.tag LIMIT 500", today, today, id),
                db.fetch("SELECT d::date, coalesce(sum(g.quantity), 0), coalesce(sum(g.thrown), 0) FROM generate_series(?::date, ?::date, interval '1 day') d LEFT JOIN farm.gathered g ON g.day = d::date AND g.herd_id = ?::uuid AND g.item_id = ?::uuid GROUP BY 1 ORDER BY 1", today.minusDays(29), today, id, h.link("itemId"))
                        .map(r -> new DayOf(r.get(0, LocalDate.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class))),
                events("e.herd_id = ?::uuid AND e.kind NOT IN ('WEIGHT', 'NOTE')", id), tasks("AND t.herd_id = ?::uuid AND t.state <> 'CANCELLED' ORDER BY t.state = 'PLANNED' DESC, CASE WHEN t.state = 'PLANNED' THEN t.due_on END, t.done_at DESC, t.number LIMIT 20", id), treated("t.herd_id = ?::uuid", id),
                h.link("feedId"), feed == null ? null : feed.get(1, String.class), h.number("feedDay"), feed == null ? null : feed.get(2, String.class),
                money ? db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM farm.cost WHERE herd_id = ?::uuid AND day > ?::date", id, today.minusDays(30)).get(0, BigDecimal.class) : null,
                money ? db.fetchSingle("SELECT coalesce(sum(value), 0) FROM farm.gathered WHERE herd_id = ?::uuid AND day > ?::date", id, today.minusDays(30)).get(0, BigDecimal.class) : null, can(FarmTypes.WORK), can(FarmTypes.CARE), money);
    }
    @PostMapping("/herds/{id}/gather")
    Id gather(@PathVariable UUID id, @RequestBody Herds.Gather g) { need(FarmTypes.CARE); get(HERD, id); return new Id(herds.gather(id, g)); }
    @PostMapping("/herds/{id}/change")
    void change(@PathVariable UUID id, @RequestBody Change c) {
        need(FarmTypes.CARE);
        get(HERD, id);
        if (!"COUNT".equals(c.kind()) && !"CAME".equals(c.kind())) throw Problem.invalidField("kind", "Choose one of the list.");
        herds.change(id, c.kind(), c.day(), c.number(), c.text());
    }
    @PostMapping("/herds/{id}/leave")
    void leaves(@PathVariable UUID id, @RequestBody Herds.Leave l) { need(FarmTypes.CARE); get(HERD, id); herds.leave(id, null, l); }
    @PostMapping("/move")
    void move(@RequestBody Move m) {
        need(FarmTypes.CARE);
        if (m.herd() == null) throw Problem.invalidField("herd", "Choose a group.");
        get(HERD, m.herd());
        if (m.animals() != null) m.animals().forEach(a -> get(ANIMAL, a));
        herds.move(m.animals(), m.herd(), m.day());
    }

    @GetMapping("/animals/{id}")
    OfAnimal animal(@PathVariable UUID id) {
        var a = records.get(ANIMAL, id);
        var today = companies.get().today();
        var h = db.fetchSingle("SELECT name, species FROM farm.herd WHERE id = ?::uuid", a.link("herdId"));
        // What it gained in a day, between the last two times it was weighed.
        var weights = db.fetch("SELECT day, number FROM farm.event WHERE animal_id = ?::uuid AND kind = 'WEIGHT' ORDER BY day DESC, made_at DESC LIMIT 2", id);
        BigDecimal gain = null;
        if (weights.size() == 2) {
            long days = java.time.temporal.ChronoUnit.DAYS.between(weights.get(1).get(0, LocalDate.class), weights.get(0).get(0, LocalDate.class));
            if (days > 0) gain = weights.get(0).get(1, BigDecimal.class).subtract(weights.get(1).get(1, BigDecimal.class)).divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);
        }
        return new OfAnimal(a.text("state"), a.text("sex"), a.link("herdId"), h.get(0, String.class), h.get(1, String.class), Settings.weight(settings.get()), a.number("weight"), gain, a.date("bredOn"), a.text("bredWith"), a.yes("pregnant"), a.date("dueOn"), later(a.date("milkFrom"), today), later(a.date("meatFrom"), today), a.text("waitReason"),
                parent(a.link("motherId")), parent(a.link("fatherId")), beasts("SELECT a.id, a.tag, a.name, h.name, a.born_on, a.state FROM farm.animal a JOIN farm.herd h ON h.id = a.herd_id WHERE (a.mother_id = ?::uuid OR a.father_id = ?::uuid) AND a.archived_at IS NULL ORDER BY a.born_on DESC, a.tag LIMIT 60", id, id),
                events("e.animal_id = ?::uuid", id), treated("t.animal_id = ?::uuid", id),
                db.fetch("SELECT id, name FROM farm.herd WHERE species = ? AND each_animal AND archived_at IS NULL AND id <> ?::uuid ORDER BY name", h.get(1), a.link("herdId")).map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))), can(FarmTypes.CARE));
    }
    private Named parent(UUID id) { return id == null ? null : db.fetchOne("SELECT id, tag || coalesce(' ' || name, '') FROM farm.animal WHERE id = ?::uuid", id).map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))); }
    @PostMapping("/animals/{id}/events")
    void event(@PathVariable UUID id, @RequestBody Herds.Event e) { need(FarmTypes.CARE); get(ANIMAL, id); herds.event(id, e); }
    @PostMapping("/animals/{id}/birth")
    List<UUID> birth(@PathVariable UUID id, @RequestBody Herds.Birth b) { need(FarmTypes.CARE); get(ANIMAL, id); return inside(() -> herds.birth(id, b)); }
    @PostMapping("/animals/{id}/leave")
    void leave(@PathVariable UUID id, @RequestBody Herds.Leave l) { need(FarmTypes.CARE); get(ANIMAL, id); herds.leave(null, id, l); }

    // ---- where a harvest comes from

    @GetMapping("/harvests/{id}/label")
    Label label(@PathVariable UUID id) {
        records.get(HARVEST, id);
        return db.fetchSingle("SELECT h.number, c.name || coalesce(', ' || c.variety, ''), f.name, h.day, h.best_before, h.quantity, u.symbol, h.key FROM farm.harvest h JOIN farm.planting p ON p.id = h.planting_id JOIN farm.crop c ON c.id = p.crop_id JOIN farm.field f ON f.id = p.field_id JOIN catalogue.item i ON i.id = h.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE h.id = ?::uuid", id)
                .map(r -> new Label(companies.get().name(), r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, BigDecimal.class), r.get(6, String.class), page(r.get(7, UUID.class))));
    }
    /** A batch in the stock, back to the field it grew on. Empty when it did not grow here. */
    @GetMapping("/lots/{lot}")
    List<Origin> lot(@PathVariable UUID lot) {
        records.get("inventory.lot", lot);
        if (!can(FarmTypes.WORK) && !can(FarmTypes.REAP) && !can(FarmTypes.CARE)) return List.of();
        return db.fetch("SELECT h.id, p.id, h.number, c.name || coalesce(', ' || c.variety, ''), f.name, p.sown_on, h.day, h.key FROM inventory.lot l JOIN farm.harvest h ON h.item_id = l.item_id AND lower(h.lot) = lower(l.number) JOIN farm.planting p ON p.id = h.planting_id JOIN farm.crop c ON c.id = p.crop_id JOIN farm.field f ON f.id = p.field_id WHERE l.id = ?::uuid", lot)
                .map(r -> new Origin(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, LocalDate.class), page(r.get(7, UUID.class)), tasks("AND t.planting_id = ?::uuid AND t.state = 'DONE' ORDER BY t.done_at LIMIT 60", r.get(1, UUID.class))));
    }

    // ---- settings

    @GetMapping("/settings")
    Options options() {
        need(FarmTypes.SETTINGS);
        return new Options(settings.get(), db.fetch("SELECT id, name FROM inventory.warehouse WHERE archived_at IS NULL ORDER BY created_at, id").map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))), db.fetchOne("SELECT 1 FROM farm.product LIMIT 1") != null);
    }
    @PutMapping("/settings")
    void save(@RequestBody Settings.Values v) { need(FarmTypes.SETTINGS); settings.save(v); }
    @PostMapping("/start")
    Count start() { need(FarmTypes.SETTINGS); return new Count(starter.add()); }
}
