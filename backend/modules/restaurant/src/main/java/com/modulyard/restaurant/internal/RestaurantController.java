package com.modulyard.restaurant.internal;

import static com.modulyard.restaurant.Restaurant.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the screens of the restaurant need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/restaurant")
class RestaurantController {

    /** @param order whether the till has an open bill for one of the tables */
    record Party(UUID id, String number, String guest, boolean important, String phone, int people, String state, String channel, String occasion, String allergies, String wishes, String note, OffsetDateTime from, OffsetDateTime to, OffsetDateTime seatedAt, List<UUID> tables, int visits, int missed, boolean late, BigDecimal deposit, BigDecimal paid, UUID event) {}
    record Waiting(UUID id, String name, String phone, int people, Integer quoted, String area, String note, String state, OffsetDateTime cameAt, OffsetDateTime calledAt) {}
    record Spot(UUID id, String name, String area, int seats, boolean walkIns, String about, boolean order) {}
    record ServiceDay(UUID id, String name, OffsetDateTime from, OffsetDateTime to, Integer goal, int booked, int came) {}
    record Night(UUID id, String name, OffsetDateTime from, int people, String kind) {}
    record Day(LocalDate date, String timeZone, OffsetDateTime starts, OffsetDateTime ends, List<ServiceDay> services, List<Spot> tables, List<Party> parties, List<Waiting> waiting, List<Night> events, boolean canEdit, boolean canAdd) {}
    record WalkIn(int people, String name, String phone, List<UUID> tables) {}
    record Seat(List<UUID> tables) {}
    record Id(UUID id) {}
    record Prepared(BigDecimal have, BigDecimal made) {}
    record Check(UUID point, BigDecimal reading, Boolean fine, String action) {}
    record Board(LocalDate date, List<Kitchen.Task> tasks, List<Kitchen.Off> useNow, List<Kitchen.Point> points, List<EventSheet> events, List<Avoid> avoid, BigDecimal wasted) {}
    record EventSheet(UUID id, String name, String time, int people, String kind, String place, String allergies, List<Events.Portion> dishes) {}
    /** Allergies of guests who come on this day. */
    record Avoid(String time, String table, int people, String allergies) {}
    record Visit(UUID id, LocalDate date, String time, int people, String state, Integer food) {}
    record About(int visits, int missed, int cancelled, LocalDate last, BigDecimal averageStars, UUID profile, String likes, String diet, String note, boolean important, List<Visit> latest, List<Free> others) {}
    record Free(String name, List<UUID> tables, int seats, String area) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Tables tables;
    private final Reservations reservations;
    private final Events events;
    private final Kitchen kitchen;
    private final Settings settings;
    private final Access access;

    RestaurantController(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Tables tables, Reservations reservations, Events events, Kitchen kitchen, Settings settings, Access access) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.tables = tables;
        this.reservations = reservations;
        this.events = events;
        this.kitchen = kitchen;
        this.settings = settings;
        this.access = access;
    }

    // ---- the day

    @GetMapping("/day")
    Day day(@RequestParam(required = false) LocalDate date) {
        var limit = access.limit(RESERVATION + ".view");
        return transaction.execute(t -> {
            var day = date == null ? companies.get().today() : date;
            var zone = companies.get().timeZone();
            var late = settings.get().lateMinutes();
            Map<UUID, List<UUID>> at = db.resultQuery("SELECT l.parent_id, l.table_id FROM restaurant.reservation_table l JOIN restaurant.reservation r ON r.id = l.parent_id WHERE r.date = ?::date ORDER BY l.position", day).fetchGroups(r -> r.get(0, UUID.class), r -> r.get(1, UUID.class));
            var values = new ArrayList<Object>(List.of(day));
            values.addAll(limit.values());
            var parties = db.resultQuery("""
                    SELECT t.id, t.number, coalesce(t.booked_as, c.name), coalesce(g.important, false), c.phone, t.people, t.state, t.channel, t.occasion, t.allergies, t.wishes, t.note, t.starts_at, t.ends_at, t.seated_at,
                           (SELECT count(*) FROM restaurant.reservation o WHERE o.contact_id = t.contact_id AND o.state = 'DONE' AND o.channel <> 'WALK_IN'), (SELECT count(*) FROM restaurant.reservation o WHERE o.contact_id = t.contact_id AND o.state = 'NO_SHOW'), t.deposit, t.event_id,
                           (SELECT coalesce(sum(CASE x.kind WHEN 'REFUND' THEN -x.amount ELSE x.amount END), 0) FROM accounting.running_bill b JOIN accounting.running_payment p ON p.bill_id = b.id JOIN accounting.receipt x ON x.id = p.receipt_id AND x.state = 'POSTED' WHERE b.record_type = 'restaurant.reservation' AND b.record_id = t.id)
                      FROM restaurant.reservation t JOIN contacts.contact c ON c.id = t.contact_id LEFT JOIN restaurant.guest g ON g.contact_id = c.id AND g.archived_at IS NULL WHERE t.date = ?::date AND t.archived_at IS NULL""" + limit.sql() + " ORDER BY t.starts_at, t.id", values.toArray())
                    .fetch(r -> new Party(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), r.get(9, String.class), r.get(10, String.class), r.get(11, String.class),
                            r.get(12, OffsetDateTime.class), r.get(13, OffsetDateTime.class), r.get(14, OffsetDateTime.class), at.getOrDefault(r.get(0, UUID.class), List.of()), r.get(15, Integer.class), r.get(16, Integer.class),
                            Reservations.COMING.contains(r.get(6, String.class)) && r.get(12, OffsetDateTime.class).plusMinutes(late).isBefore(Reservations.now()), r.get(17, BigDecimal.class), r.get(19, BigDecimal.class), r.get(18, UUID.class)));
            var open = db.fetch("SELECT table_id FROM pos.guest_order WHERE state = 'OPEN' AND table_id IS NOT NULL").getValues(0, UUID.class);
            var spots = tables.tables().stream().map(x -> new Spot(x.id(), x.name(), x.area(), x.seats(), x.walkIns(), x.about(), day.equals(companies.get().today()) && open.contains(x.id()))).toList();
            var services = tables.services(day).stream().map(s -> {
                var mine = parties.stream().filter(p -> { var time = p.from().atZoneSameInstant(zone).toLocalTime(); return !time.isBefore(s.opens()) && !time.isAfter(s.last()); }).toList();
                return new ServiceDay(s.id(), s.name(), Tables.utc(day.atTime(s.opens()).atZone(zone)), Tables.utc(day.atTime(s.last()).atZone(zone).plusMinutes(s.stay(2))), s.goal(),
                        mine.stream().filter(p -> !List.of("CANCELLED", "NO_SHOW").contains(p.state())).mapToInt(Party::people).sum(), mine.stream().filter(p -> List.of("SEATED", "DONE").contains(p.state())).mapToInt(Party::people).sum());
            }).toList();
            var waiting = db.resultQuery("SELECT id, name, phone, people, quoted, area, note, state, came_at, called_at FROM restaurant.waiting WHERE date = ?::date AND state IN ('WAITING', 'CALLED') AND archived_at IS NULL ORDER BY came_at, id", day)
                    .fetch(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, OffsetDateTime.class), r.get(9, OffsetDateTime.class)));
            var nights = db.resultQuery("SELECT id, name, date, time, people, kind FROM restaurant.event WHERE date = ?::date AND state = 'AGREED' AND archived_at IS NULL ORDER BY time, id", day)
                    .fetch(r -> new Night(r.get(0, UUID.class), r.get(1, String.class), tables.at(r.get(2, LocalDate.class), r.get(3, String.class)), r.get(4, Integer.class), r.get(5, String.class)));
            // The picture runs from an hour before the first party until everybody has left.
            var from = java.util.stream.Stream.concat(services.stream().map(ServiceDay::from), parties.stream().map(Party::from)).min(OffsetDateTime::compareTo).orElse(Tables.utc(day.atTime(11, 0).atZone(zone)));
            var to = java.util.stream.Stream.concat(services.stream().map(ServiceDay::to), parties.stream().map(Party::to)).max(OffsetDateTime::compareTo).orElse(Tables.utc(day.atTime(23, 0).atZone(zone)));
            var me = Actor.current();
            return new Day(day, zone.getId(), from.withMinute(0), to.withMinute(0).plusHours(1), services, spots, parties, waiting, nights, me.can(RESERVATION + ".edit"), me.can(RESERVATION + ".create"));
        });
    }

    @GetMapping("/free")
    List<Tables.Slot> free(@RequestParam LocalDate date, @RequestParam int people, @RequestParam(required = false) String area) {
        Actor.current().require(RESERVATION + ".view");
        if (people < 1 || people > 1000) throw Problem.invalidField("people", "Use 1 to 1,000.");
        return transaction.execute(t -> tables.day(date, null).slots(people, area, false, Reservations.now()));
    }
    @GetMapping("/wait")
    Map<String, Integer> quote(@RequestParam int people) {
        Actor.current().require(WAITING + ".view");
        return transaction.execute(t -> { var all = new HashMap<String, Integer>(); all.put("minutes", reservations.quote(Math.clamp(people, 1, 1000))); return all; });
    }
    @PostMapping("/walk-ins")
    Id walkIn(@RequestBody WalkIn w) {
        Actor.current().require(RESERVATION + ".create");
        if (w.people() < 1 || w.people() > 1000) throw Problem.invalidField("people", "Use 1 to 1,000.");
        return transaction.execute(t -> new Id(reservations.walkIn(w.people(), blank(w.name()), blank(w.phone()), null, w.tables(), null)));
    }
    private static String blank(String text) { return text == null || text.isBlank() ? null : com.modulyard.contacts.Visitors.text(text, 200); }
    @PostMapping("/waiting/{id}/seat")
    Id seat(@PathVariable UUID id, @RequestBody Seat seat) {
        Actor.current().require(RESERVATION + ".create");
        return transaction.execute(t -> { var w = records.lock(WAITING, id); access.edit(WAITING, w); return new Id(reservations.seatWaiting(w, seat.tables())); });
    }

    /** Beside a reservation: who the guest is, and which other tables are free. */
    @GetMapping("/reservations/{id}")
    About about(@PathVariable UUID id) {
        return transaction.execute(t -> {
            var r = records.get(RESERVATION, id);
            var contact = r.link("contactId");
            var n = db.fetchSingle("SELECT count(*) FILTER (WHERE state = 'DONE'), count(*) FILTER (WHERE state = 'NO_SHOW'), count(*) FILTER (WHERE state = 'CANCELLED'), max(date) FILTER (WHERE state = 'DONE') FROM restaurant.reservation WHERE contact_id = ?::uuid AND id <> ?::uuid", contact, id);
            var g = db.fetchOne("SELECT id, likes, diet, note, important FROM restaurant.guest WHERE contact_id = ?::uuid AND archived_at IS NULL", contact);
            var latest = db.resultQuery("SELECT v.id, v.date, v.time, v.people, v.state, f.food FROM restaurant.reservation v LEFT JOIN restaurant.feedback f ON f.reservation_id = v.id WHERE v.contact_id = ?::uuid AND v.id <> ?::uuid ORDER BY v.starts_at DESC LIMIT 5", contact, id)
                    .fetch(v -> new Visit(v.get(0, UUID.class), v.get(1, LocalDate.class), v.get(2, String.class), v.get(3, Integer.class), v.get(4, String.class), v.get(5, Integer.class)));
            var stars = db.fetchSingle("SELECT round(avg((food + service + coalesce(place, service)) / 3.0), 1) FROM restaurant.feedback WHERE contact_id = ?::uuid", contact).get(0, BigDecimal.class);
            var others = !Reservations.OPEN.contains(r.text("state")) ? List.<Free>of() : tables.day(r.date("date"), id).free((OffsetDateTime) r.get("startsAt"), (OffsetDateTime) r.get("endsAt"), (Integer) r.get("people"), r.text("area"), false, true).stream()
                    .filter(o -> !java.util.Set.copyOf(o.tables()).equals(java.util.Set.copyOf(r.lines("tables").stream().map(l -> (UUID) l.get("tableId")).toList()))).limit(12).map(o -> new Free(o.name(), o.tables(), o.seats(), o.area())).toList();
            return new About(n.get(0, Integer.class), n.get(1, Integer.class), n.get(2, Integer.class), n.get(3, LocalDate.class), stars, g == null ? null : g.get(0, UUID.class), g == null ? null : g.get(1, String.class), g == null ? null : g.get(2, String.class), g == null ? null : g.get(3, String.class), g != null && g.get(4, Boolean.class), latest, others);
        });
    }
    /** Moves a party to other tables, also while they eat. */
    @PostMapping("/reservations/{id}/tables")
    void move(@PathVariable UUID id, @RequestBody Seat seat) {
        if (seat.tables() == null || seat.tables().isEmpty() || seat.tables().size() > 50) throw Problem.invalidField("tables", "Choose at least one table.");
        transaction.executeWithoutResult(t -> {
            var r = records.lock(RESERVATION, id);
            access.edit(RESERVATION, r);
            var values = new HashMap<String, Object>(Map.of("tables", seat.tables().stream().map(x -> new HashMap<String, Object>(Map.of("tableId", x))).toList()));
            records.change(RESERVATION, id, r.version(), values);
        });
    }

    // ---- the kitchen

    @GetMapping("/kitchen")
    Board kitchen(@RequestParam(required = false) LocalDate date) {
        Actor.current().require(RestaurantTypes.KITCHEN);
        return transaction.execute(t -> {
            var today = companies.get().today();
            var day = date == null ? today : date;
            var sheets = db.resultQuery("SELECT id, name, time, people, kind, place, allergies FROM restaurant.event WHERE date = ?::date AND state = 'AGREED' AND archived_at IS NULL ORDER BY time, id", day)
                    .fetch(r -> new EventSheet(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), events.sheet(r.get(0, UUID.class))));
            var avoid = db.resultQuery("SELECT r.time, (SELECT string_agg(d.name, ', ' ORDER BY l.position) FROM restaurant.reservation_table l JOIN pos.dining_table d ON d.id = l.table_id WHERE l.parent_id = r.id), r.people, r.allergies FROM restaurant.reservation r WHERE r.date = ?::date AND r.allergies IS NOT NULL AND r.state IN ('BOOKED', 'CONFIRMED', 'SEATED') AND r.archived_at IS NULL ORDER BY r.time", day)
                    .fetch(r -> new Avoid(r.get(0, String.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, String.class)));
            var wasted = db.fetchSingle("SELECT coalesce(sum(cost), 0) FROM restaurant.waste WHERE date = ?::date AND archived_at IS NULL", day).get(0, BigDecimal.class);
            return new Board(day, kitchen.tasks(day, !day.isBefore(today)), kitchen.useNow(day), kitchen.points(day), sheets, avoid, wasted);
        });
    }
    @PostMapping("/kitchen/tasks/{id}")
    void prepared(@PathVariable UUID id, @RequestBody Prepared p) { Actor.current().require(RestaurantTypes.KITCHEN); transaction.executeWithoutResult(t -> kitchen.prepared(id, p.have(), p.made())); }
    @PostMapping("/kitchen/checks")
    Id check(@RequestBody Check c) {
        Actor.current().require(RestaurantTypes.KITCHEN);
        if (c.point() == null) throw Problem.notFound();
        return transaction.execute(t -> {
            var values = new HashMap<String, Object>();
            values.put("pointId", c.point());
            values.put("reading", c.reading());
            values.put("fine", Boolean.TRUE.equals(c.fine()));
            values.put("action", blank(c.action()));
            return new Id(Actor.withModuleRights(() -> records.make(SAFETY_CHECK, values)));
        });
    }
    @GetMapping("/events/{id}/sheet")
    List<Events.Portion> sheet(@PathVariable UUID id) { return transaction.execute(t -> events.sheet(records.get(EVENT, id).id())); }

    // ---- settings

    @GetMapping("/settings")
    Settings.Values settings() { Actor.current().require(RestaurantTypes.SETTINGS); return transaction.execute(t -> settings.get()); }
    @PutMapping("/settings")
    void save(@RequestBody Settings.Values v) { Actor.current().require(RestaurantTypes.SETTINGS); transaction.executeWithoutResult(t -> settings.save(v)); }
}
