package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.ORDER;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.records.RecordScope;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Puts all open production orders one after another on the hours that the work centres have, and says when each is ready.
 * From that it also says which customer orders will be late. Nothing here is stored: it is worked out again each time.
 */
@Component
class Schedule {

    /** No plan is looked at further than this. */
    private static final int FAR = 400;
    private static final int MOST = 500;
    private static final BigDecimal HOUR = BigDecimal.valueOf(60);

    /** An order that does not exist yet, to see what it would do. */
    record Extra(UUID item, String name, BigDecimal quantity, UUID warehouse, LocalDate dueOn) {}
    /** @param turn orders in the wished line, first one first; @param hours other hours a day for some work centres; @param early start planned orders before their start day */
    record Try(List<UUID> turn, Map<UUID, BigDecimal> hours, List<Extra> extra, boolean early) {}
    record Load(LocalDate day, BigDecimal minutes) {}
    record Maintenance(UUID id, String name, LocalDate from, LocalDate to, BigDecimal hoursPerDay) {}
    record Centre(UUID id, String name, BigDecimal hours, List<Load> load, List<Maintenance> maintenance) {}
    record Block(String step, UUID centre, String centreName, LocalDate from, LocalDate to, BigDecimal minutes) {}
    /** @param endsOn null when materials or capacity are unavailable within the horizon */
    record Row(UUID id, String number, UUID item, String product, BigDecimal quantity, String unit, String state, boolean urgent, String forWhom, LocalDate dueOn, LocalDate startsOn, LocalDate endsOn, int daysLate, String waitsFor, List<String> missing, List<Block> blocks, LocalDate scheduledOn) {}
    /** @param expectedOn null when nothing is planned that would bring it */
    record Promise(String order, UUID item, String name, String unit, BigDecimal quantity, LocalDate neededOn, LocalDate expectedOn, int daysLate) {}
    record Plan(LocalDate today, List<Integer> daysOff, List<Centre> centres, List<Row> rows, List<Promise> late, int inTime, boolean byHand) {}

    private final DSLContext db;
    private final MaterialLists lists;
    private final Company.Current companies;
    private final FactoryMaterials recovery;

    Schedule(DSLContext db, MaterialLists lists, Company.Current companies, FactoryMaterials recovery) {
        this.db = db;
        this.lists = lists;
        this.companies = companies;
        this.recovery = recovery;
    }

    Plan now() { return look(new Try(List.of(), Map.of(), List.of(), false)); }

    Plan look(Try with) { return new Run(with).plan(); }

    private record Supply(LocalDate day, BigDecimal[] left) {}
    private record Piece(String name, UUID centre, String centreName, BigDecimal minutes, LocalDate sentBack, int daysAway, boolean outside) {}
    private record Need(UUID item, BigDecimal quantity, int step) {}
    private record Open(UUID id, String number, UUID item, String product, BigDecimal quantity, BigDecimal left, String unit, String state, String kind, UUID list, UUID warehouse, boolean urgent, String forWhom, LocalDate startsOn, LocalDate dueOn, LocalDate scheduledOn) {}

    /** One look at everything. */
    private class Run {
        final Try with;
        final LocalDate today = companies.get().today();
        final LocalDate end = today.plusDays(FAR);
        final Set<Integer> off;
        final Map<UUID, BigDecimal> hours = new HashMap<>();
        final Map<UUID, String> centres = new LinkedHashMap<>();
        final Map<UUID, List<Maintenance>> maintenance;
        final Map<UUID, TreeMap<LocalDate, BigDecimal>> used = new HashMap<>();
        /** What can be taken, for each warehouse and item, the earliest first. */
        final Map<String, List<Supply>> supply = new HashMap<>();
        final Map<UUID, Open> open = new LinkedHashMap<>();
        final Map<UUID, Row> done = new LinkedHashMap<>();
        final Set<UUID> busy = new HashSet<>();
        final Map<UUID, String> names = new HashMap<>();

        Run(Try with) {
            this.with = with;
            off = new HashSet<>(lists.settings().daysOff());
            for (var r : db.fetch("SELECT id, name, day_hours FROM manufacturing.work_centre WHERE archived_at IS NULL OR id IN (SELECT centre_id FROM manufacturing.work_order WHERE state IN ('WAITING', 'READY', 'DOING', 'PAUSED')) ORDER BY name")) {
                var id = r.get(0, UUID.class);
                centres.put(id, r.get(1, String.class));
                var other = with.hours() == null ? null : with.hours().get(id);
                if (other != null && (other.signum() < 0 || other.compareTo(BigDecimal.valueOf(24)) > 0)) throw Problem.invalid("A day has between 0 and 24 hours.");
                hours.put(id, other == null ? r.get(2, BigDecimal.class) : other);
            }
            maintenance = db.fetch("""
                    SELECT centre_id, id, name, starts_on, ends_on, hours_per_day FROM manufacturing.maintenance_window
                     WHERE archived_at IS NULL AND starts_on <= ?::date AND ends_on >= ?::date ORDER BY starts_on, id
                    """, end, today).intoGroups(r -> r.get(0, UUID.class),
                    r -> new Maintenance(r.get(1, UUID.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, BigDecimal.class)));
        }

        Plan plan() {
            for (var o : orders()) open.put(o.id(), o);
            for (var stock : recovery.balances(null, today))
                if (stock.free().signum() > 0) bring(stock.warehouse(), stock.item(), today, stock.free());
            for (var r : db.fetch("""
                    SELECT r.warehouse_id, l.item_id, coalesce(r.expected_on, r.date), inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)
                      FROM inventory.receipt r JOIN inventory.receipt_line l ON l.parent_id = r.id WHERE r.state = 'WAITING' AND r.archived_at IS NULL"""))
                bring(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class));
            for (var incoming : recovery.incoming(null, today, false)) bring(incoming.warehouse(), incoming.item(), incoming.arrivesOn(), incoming.quantity());
            for (var o : List.copyOf(open.values())) put(o);
            var late = new ArrayList<Promise>();
            int fine = 0;
            for (var r : db.fetch("""
                    SELECT coalesce(d.order_number, nullif(d.number, 'Draft'), c.name, 'Draft'), l.item_id, i.name, u.symbol, inventory.in_own_unit(l.item_id, l.unit_id, l.quantity), coalesce(d.expected_on, d.date), d.warehouse_id, (%s)
                      FROM inventory.delivery d JOIN inventory.delivery_line l ON l.parent_id = d.id JOIN catalogue.item i ON i.id = l.item_id JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN contacts.contact c ON c.id = d.contact_id
                     WHERE d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL ORDER BY 6, d.id, l.position LIMIT 5000
                    """.formatted(FactoryMaterials.RESERVED.formatted("l.id")), today)) {
                var asked = r.get(5, LocalDate.class);
                var needed = asked.isBefore(today) ? today : asked;
                var quantity = r.get(4, BigDecimal.class).subtract(r.get(7, BigDecimal.class));
                var when = take(r.get(6, UUID.class), r.get(1, UUID.class), quantity);
                if (when != null && !when.isAfter(needed)) fine++;
                else late.add(new Promise(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), asked, when, when == null ? 0 : (int) (when.toEpochDay() - needed.toEpochDay())));
            }
            var load = centres.entrySet().stream().map(c -> new Centre(c.getKey(), c.getValue(), hours.get(c.getKey()),
                    used.getOrDefault(c.getKey(), new TreeMap<>()).entrySet().stream().map(d -> new Load(d.getKey(), d.getValue().setScale(0, RoundingMode.HALF_UP))).toList(),
                    maintenance.getOrDefault(c.getKey(), List.of()))).toList();
            boolean byHand = db.fetchOne("SELECT 1 FROM manufacturing.production_order WHERE turn IS NOT NULL AND state IN ('PLANNED', 'RELEASED', 'DOING') LIMIT 1") != null;
            return new Plan(today, off.stream().sorted().toList(), load, open.keySet().stream().map(done::get).toList(), late, fine, byHand);
        }

        private List<Open> orders() {
            var all = new ArrayList<Open>(db.fetch("""
                    SELECT o.id, o.number, o.item_id, i.name, o.quantity, o.quantity - o.made - o.scrapped, u.symbol, o.state, o.kind, o.list_id, o.warehouse_id, o.urgent, o.order_number, o.starts_on, o.due_on, o.scheduled_on
                      FROM manufacturing.production_order o JOIN catalogue.item i ON i.id = o.item_id JOIN catalogue.unit u ON u.id = i.unit_id
                     WHERE o.state IN ('PLANNED', 'RELEASED', 'DOING') AND o.archived_at IS NULL AND o.quantity > o.made + o.scrapped ORDER BY o.turn NULLS LAST, o.urgent DESC, o.due_on, o.number LIMIT ?""", MOST + 1)
                    .map(r -> new Open(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), r.get(9, UUID.class), r.get(10, UUID.class),
                            r.get(11, Boolean.class), r.get(12, String.class), r.get(13, LocalDate.class), r.get(14, LocalDate.class), r.get(15, LocalDate.class))));
            if (all.size() > MOST) throw Problem.conflict("There are more than " + MOST + " open production orders. Finish or cancel old ones first.");
            int number = 1;
            for (var x : with.extra() == null ? List.<Extra>of() : with.extra()) {
                if (number > 20) throw Problem.invalid("Try at most 20 new orders at once.");
                if (x.item() == null || x.quantity() == null || x.quantity().signum() <= 0) throw Problem.invalidField("quantity", "Choose a product and enter an amount above zero.");
                lists.wrongAmount(x.item(), x.quantity()).ifPresent(p -> { throw Problem.invalidField("quantity", p); });
                var due = x.dueOn() == null || x.dueOn().isBefore(today) ? today : x.dueOn();
                var list = lists.listFor(x.item(), today).orElseThrow(() -> Problem.invalidField("item", "This product has no material list in use."));
                var i = db.fetchSingle("SELECT i.name, u.symbol FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", x.item());
                var warehouse = x.warehouse() != null ? x.warehouse() : db.fetchSingle("SELECT id FROM inventory.warehouse WHERE archived_at IS NULL ORDER BY id LIMIT 1").get(0, UUID.class);
                // The same id each time, so that it keeps its place in the line while somebody tries things.
                all.add(new Open(new UUID(0, number), "New " + number++, x.item(), i.get(0, String.class), x.quantity(), x.quantity(), i.get(1, String.class), "PLANNED", "MAKE", list, warehouse, false, null, today, due, null));
            }
            var turn = with.turn() == null ? List.<UUID>of() : with.turn();
            if (!turn.isEmpty()) {
                var place = new HashMap<UUID, Integer>();
                for (int i = 0; i < turn.size(); i++) place.putIfAbsent(turn.get(i), i);
                all.sort(Comparator.comparing(o -> place.getOrDefault(o.id(), Integer.MAX_VALUE)));
            }
            return all;
        }

        private void put(Open o) {
            if (done.containsKey(o.id()) || !busy.add(o.id())) return;
            boolean planned = o.state().equals("PLANNED");
            var needs = new ArrayList<Need>();
            var pieces = new ArrayList<Piece>();
            if (planned && o.list() != null) {
                for (var n : lists.needs(o.list(), o.quantity())) needs.add(new Need(n.item(), n.quantity(), n.step()));
                for (var s : lists.steps(o.list())) pieces.add(new Piece(s.name(), s.centre(), s.supplier() == null ? s.centreName() : s.supplierName(), s.minutes(o.quantity()), null, s.days(), s.supplier() != null));
            } else {
                for (var r : db.fetch("""
                        SELECT m.item_id, m.quantity - m.used - (%s), m.step FROM manufacturing.order_material m
                         WHERE m.parent_id = ?::uuid AND m.quantity > m.used ORDER BY m.position
                        """.formatted(FactoryMaterials.RESERVED.formatted("m.id")), today, o.id())) {
                    if (r.get(1, BigDecimal.class).signum() > 0) needs.add(new Need(r.get(0, UUID.class), r.get(1, BigDecimal.class), r.get(2, Integer.class)));
                }
                for (var r : db.fetch("""
                        SELECT w.name, w.centre_id, coalesce(p.name, c.name), greatest(?::numeric - (SELECT coalesce(sum(b.scrapped), 0) FROM manufacturing.work_order b WHERE b.order_id = w.order_id AND b.step <= w.step) - w.good, 0) AS left, w.good + w.scrapped, w.setup_minutes, w.run_minutes, coalesce(w.days, 0), w.supplier_id IS NOT NULL,
                               (SELECT max(x.due_on) FROM manufacturing.outside x WHERE x.work_id = w.id AND x.state = 'SENT'), (SELECT coalesce(sum(x.quantity - x.good - x.lost), 0) FROM manufacturing.outside x WHERE x.work_id = w.id AND x.state = 'SENT')
                          FROM manufacturing.work_order w LEFT JOIN contacts.contact p ON p.id = w.supplier_id LEFT JOIN manufacturing.work_centre c ON c.id = w.centre_id WHERE w.order_id = ?::uuid AND w.state NOT IN ('DONE', 'CANCELLED') ORDER BY w.step""", o.quantity(), o.id())) {
                    var left = r.get(3, BigDecimal.class);
                    if (left.signum() == 0) continue;
                    var minutes = r.get(6, BigDecimal.class).multiply(left).add(r.get(4, BigDecimal.class).signum() == 0 ? r.get(5, BigDecimal.class) : BigDecimal.ZERO);
                    boolean allThere = r.get(10, BigDecimal.class).compareTo(left) >= 0;
                    pieces.add(new Piece(r.get(0, String.class).replaceFirst("^[^,]*, ", ""), r.get(1, UUID.class), r.get(2, String.class), minutes, r.get(9, LocalDate.class), allThere ? 0 : r.get(7, Integer.class), r.get(8, Boolean.class)));
                }
            }
            var at = planned && !with.early() && o.startsOn().isAfter(today) ? o.startsOn() : today;
            if (!o.state().equals("DOING") && o.scheduledOn() != null && o.scheduledOn().isAfter(at)) at = o.scheduledOn();
            var first = at;
            LocalDate began = null;
            var missing = new LinkedHashSet<String>();
            String waits = null;
            var mine = new HashMap<LocalDate, BigDecimal>();
            var blocks = new ArrayList<Block>();
            int steps = Math.max(pieces.size(), 1);
            // Steps that are done already make the numbers of the others higher than the list is long. Those materials are needed at once.
            var ready = new HashMap<Integer, LocalDate>();
            var why = new HashMap<Integer, String>();
            for (var n : needs) {
                for (var other : List.copyOf(open.values())) if (short_(o.warehouse(), n.item(), n.quantity()) && other.item().equals(n.item()) && other.warehouse().equals(o.warehouse()) && other.kind().equals("MAKE")) put(other);
                int step = planned ? Math.min(Math.max(n.step(), 1), steps) : 1;
                var when = take(o.warehouse(), n.item(), n.quantity());
                if (when == null) missing.add(name(n.item()));
                else if (when.isAfter(ready.getOrDefault(step, today))) {
                    ready.put(step, when);
                    why.put(step, name(n.item()));
                }
            }
            if (!missing.isEmpty()) at = null;
            for (int i = 0; i < steps && at != null; i++) {
                var free = ready.get(i + 1);
                if (free != null && free.isAfter(at)) {
                    at = free;
                    waits = why.get(i + 1);
                }
                if (pieces.isEmpty()) break;
                var p = pieces.get(i);
                var block = p.outside() ? away(p, at) : work(p, at, mine);
                if (block.to() == null) { at = null; break; }
                blocks.add(block);
                if (began == null) began = block.from();
                at = block.to();
            }
            if (at != null && at.isAfter(end)) at = null;
            if (at != null && o.kind().equals("MAKE")) bring(o.warehouse(), o.item(), at, o.left());
            var due = o.dueOn().isBefore(today) ? today : o.dueOn();
            int late = at == null ? 0 : (int) Math.max(at.toEpochDay() - o.dueOn().toEpochDay(), 0);
            done.put(o.id(), new Row(o.id(), o.number(), o.item(), o.product(), o.quantity(), o.unit(), o.state(), o.urgent(), o.forWhom(), o.dueOn(), began == null ? first : began, at, at == null && due.isBefore(end) ? (int) (end.toEpochDay() - o.dueOn().toEpochDay()) : late, waits, List.copyOf(missing), blocks, o.scheduledOn()));
            busy.remove(o.id());
        }

        private Block away(Piece p, LocalDate from) {
            var back = from.plusDays(p.daysAway());
            if (p.sentBack() != null && p.sentBack().isAfter(back)) back = p.sentBack();
            return new Block(p.name(), null, p.centreName(), from, back, BigDecimal.ZERO);
        }

        /** Fills the hours that are left, day after day. One order is never on two places at the same time. */
        private Block work(Piece p, LocalDate from, Map<LocalDate, BigDecimal> mine) {
            if (p.minutes().signum() <= 0) return new Block(p.name(), p.centre(), p.centreName(), from, from, BigDecimal.ZERO);
            var a = p.centre() == null ? BigDecimal.valueOf(480) : hours.getOrDefault(p.centre(), BigDecimal.valueOf(8)).multiply(HOUR);
            var taken = p.centre() == null ? new TreeMap<LocalDate, BigDecimal>() : used.computeIfAbsent(p.centre(), k -> new TreeMap<>());
            var left = p.minutes();
            LocalDate start = null;
            for (var day = from; a.signum() > 0 && !day.isAfter(end); day = day.plusDays(1)) {
                if (off.contains(day.getDayOfWeek().getValue())) continue;
                var capacity = a.subtract(unavailable(p.centre(), day, a));
                var free = capacity.subtract(taken.getOrDefault(day, BigDecimal.ZERO)).min(capacity.subtract(mine.getOrDefault(day, BigDecimal.ZERO))).min(left);
                if (free.signum() <= 0) continue;
                if (start == null) start = day;
                taken.merge(day, free, BigDecimal::add);
                mine.merge(day, free, BigDecimal::add);
                left = left.subtract(free);
                if (left.signum() == 0) return new Block(p.name(), p.centre(), p.centreName(), start, day, p.minutes().setScale(0, RoundingMode.CEILING));
            }
            return new Block(p.name(), p.centre(), p.centreName(), start, null, p.minutes());
        }

        private BigDecimal unavailable(UUID centre, LocalDate day, BigDecimal capacity) {
            var blocked = BigDecimal.ZERO;
            for (var window : maintenance.getOrDefault(centre, List.of())) {
                if (day.isBefore(window.from()) || day.isAfter(window.to())) continue;
                if (window.hoursPerDay() == null) return capacity;
                blocked = blocked.add(window.hoursPerDay().multiply(HOUR));
            }
            return blocked.min(capacity);
        }

        private static String key(UUID warehouse, UUID item) { return warehouse + " " + item; }

        private void bring(UUID warehouse, UUID item, LocalDate day, BigDecimal quantity) {
            var all = supply.computeIfAbsent(key(warehouse, item), k -> new ArrayList<>());
            all.add(new Supply(day == null || day.isBefore(today) ? today : day, new BigDecimal[] {quantity}));
            all.sort(Comparator.comparing(Supply::day));
        }

        private boolean short_(UUID warehouse, UUID item, BigDecimal quantity) {
            return supply.getOrDefault(key(warehouse, item), List.of()).stream().map(s -> s.left()[0]).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(quantity) < 0;
        }

        /** @return the day when all of it is there, null when it never is */
        private LocalDate take(UUID warehouse, UUID item, BigDecimal quantity) {
            if (quantity.signum() <= 0) return today;
            var left = quantity;
            for (var s : supply.getOrDefault(key(warehouse, item), List.of())) {
                var some = s.left()[0].min(left);
                s.left()[0] = s.left()[0].subtract(some);
                left = left.subtract(some);
                if (left.signum() <= 0) return s.day();
            }
            return null;
        }

        private String name(UUID item) { return names.computeIfAbsent(item, i -> db.fetchSingle("SELECT name FROM catalogue.item WHERE id = ?::uuid", i).get(0, String.class)); }
    }

    @RestController
    @RequestMapping("/api/manufacturing/schedule")
    static class Web {
        record Turn(List<UUID> orders) {}
        record Copy(UUID id, String name, Try content, String by) {}
        record Keep(String name, Try content) {}
        record Apply(LocalDate startsOn) {}

        private final Schedule schedule;
        private final DSLContext db;
        private final JsonMapper json;
        private final Records records;

        Web(Schedule schedule, DSLContext db, JsonMapper json, Records records) {
            this.schedule = schedule;
            this.db = db;
            this.json = json;
            this.records = records;
        }

        private static void mayLook() { Actor.current().require(ORDER + ".view"); }

        @GetMapping
        @Transactional(readOnly = true)
        public Plan now() {
            mayLook();
            return schedule.now();
        }

        @PostMapping("/try")
        @Transactional(readOnly = true)
        public Plan look(@RequestBody Try with) {
            mayLook();
            return schedule.look(with);
        }

        @PostMapping("/orders/{id}/apply")
        @Transactional
        public void apply(@PathVariable UUID id, @RequestBody Apply ask) {
            Actor.current().require(ManufacturingTypes.RUN);
            var scope = RecordScope.forOwner("o", Actor.current().require(ORDER + ".edit"), Actor.current().userId());
            var args = new ArrayList<Object>(List.of(id));
            args.addAll(scope.parameters());
            if (db.fetchOne("SELECT 1 FROM manufacturing.production_order o WHERE o.id = ?::uuid" + scope.sql() + " LIMIT 1", args.toArray()) == null)
                throw Problem.notAllowed("You do not have permission to schedule this order.");
            var order = records.lock(ORDER, id);
            if (order.archived() || !List.of("PLANNED", "RELEASED").contains(order.text("state")))
                throw Problem.conflict("Choose an open order whose production has not started.");
            var forecast = schedule.now().rows().stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow(Problem::notFound);
            if (forecast.endsOn() == null || !forecast.missing().isEmpty() || !forecast.startsOn().equals(ask.startsOn()))
                throw Problem.conflict("The forecast changed or materials are missing. Refresh the schedule before applying it.");
            if (!forecast.startsOn().equals(order.date("scheduledOn")))
                records.set(ORDER, id, Map.of("scheduledOn", forecast.startsOn()), "scheduled using available materials and capacity");
        }

        /** Keeps the line for everybody. An empty one goes back to urgent and early orders first. */
        @PostMapping("/turn")
        @Transactional
        public void turn(@RequestBody Turn next) {
            Actor.current().require(ManufacturingTypes.RUN);
            var orders = next.orders() == null ? List.<UUID>of() : next.orders();
            if (orders.size() > MOST + 20) throw Problem.invalid("This line is too long.");
            db.execute("UPDATE manufacturing.production_order SET turn = NULL WHERE turn IS NOT NULL");
            db.execute("UPDATE manufacturing.production_order o SET turn = x.place FROM unnest(?::uuid[]) WITH ORDINALITY AS x(id, place) WHERE o.id = x.id", (Object) orders.toArray(UUID[]::new));
        }

        @GetMapping("/copies")
        @Transactional(readOnly = true)
        public List<Copy> copies() {
            mayLook();
            return db.fetch("SELECT c.id, c.name, c.content::text, u.name FROM manufacturing.plan_copy c LEFT JOIN platform.app_user u ON u.id = c.made_by ORDER BY c.name").map(r -> new Copy(r.get(0, UUID.class), r.get(1, String.class), json.readValue(r.get(2, String.class), Try.class), r.get(3, String.class)));
        }

        @PostMapping("/copies")
        @Transactional
        public void keep(@RequestBody Keep copy) {
            Actor.current().require(ManufacturingTypes.RUN);
            if (copy.name() == null || copy.name().isBlank()) throw Problem.invalidField("name", "Give it a name.");
            if (copy.name().strip().length() > 100) throw Problem.invalidField("name", "Use at most 100 letters.");
            if (copy.content() == null) throw Problem.invalid("There is nothing to keep.");
            schedule.look(copy.content());
            if (db.fetchSingle("SELECT count(*) FROM manufacturing.plan_copy WHERE name <> ?", copy.name().strip()).get(0, Integer.class) >= 50) throw Problem.conflict("Delete an old copy first. There can be 50.");
            db.execute("INSERT INTO manufacturing.plan_copy (company_id, name, content, made_by) VALUES (?::uuid, ?, ?::jsonb, ?::uuid) ON CONFLICT (company_id, name) DO UPDATE SET content = excluded.content, made_by = excluded.made_by, made_at = now()",
                    Actor.current().requireCompany(), copy.name().strip(), json.writeValueAsString(copy.content()), Actor.current().userId());
        }

        @DeleteMapping("/copies/{id}")
        @Transactional
        public void forget(@PathVariable UUID id) {
            Actor.current().require(ManufacturingTypes.RUN);
            if (db.execute("DELETE FROM manufacturing.plan_copy WHERE id = ?::uuid", id) == 0) throw Problem.notFound();
        }
    }
}
