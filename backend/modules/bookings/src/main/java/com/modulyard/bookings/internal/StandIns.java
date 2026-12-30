package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.BOOKING;
import static com.modulyard.bookings.Bookings.DAY_OFF;
import static com.modulyard.bookings.Bookings.SESSION;

import com.modulyard.bookings.internal.Places.Except;
import com.modulyard.bookings.internal.Places.Slot;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Two things for the front desk: others take over when somebody is away, and people who may like a time that is still free. */
@RestController
@RequestMapping("/api/bookings")
class StandIns {

    record Person(UUID id, String name) {}
    /** @param type booking or session; @param suggested one of the options, or null when nobody can */
    record Job(String type, UUID id, int version, String title, String about, LocalDate date, String time, int minutes, String branch, List<Person> options, UUID suggested) {}
    record Jobs(String name, List<Job> jobs) {}
    record Change(String type, UUID id, int version, UUID to) {}
    /** @param away also blocks these days, with this reason */
    record Ask(UUID resource, LocalDate from, LocalDate to, List<Change> changes, String away) {}
    record Done(int moved, int left) {}
    /** @param why WAITING for the list, or DUE for someone who usually comes about now */
    record Guest(UUID contact, String name, String phone, String email, String why, LocalDate last, Integer everyDays) {}
    record Empty(List<Places.FreeDay> days, List<Guest> guests) {}

    private static final int MOST_DAYS = 31;

    private final DSLContext db;
    private final Records records;
    private final Places places;
    private final Company.Current companies;
    private final Notifications notifications;

    StandIns(DSLContext db, Records records, Places places, Company.Current companies, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.places = places;
        this.companies = companies;
        this.notifications = notifications;
    }

    /** It shows and changes the bookings of others. */
    private static void allowed() {
        Actor.current().require(BOOKING + ".edit");
        if (Actor.current().scopeOf(BOOKING + ".edit").orElse(null) != Scope.ALL) throw Problem.notAllowed("This needs the right to change all bookings.");
    }

    private void days(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) throw Problem.invalidField("to", "Choose a day on or after the first.");
        if (to.isAfter(from.plusDays(MOST_DAYS))) throw Problem.invalidField("to", "Choose at most one month.");
    }

    private record Row(String type, UUID id, int version, String title, String about, UUID service, LocalDate date, String time, int minutes, ZoneId zone, OffsetDateTime from, OffsetDateTime until, List<UUID> resources, String branch) {
        boolean overlaps(Row other) { return from.isBefore(other.until) && other.from.isBefore(until); }
    }

    private List<Row> of(UUID resource, LocalDate from, LocalDate to) {
        return db.resultQuery("""
                SELECT 'booking', b.id, b.version, c.name, s.name, b.service_id, b.date, b.time, b.minutes, b.time_zone, b.starts_at, b.ends_at, ARRAY(SELECT x.resource_id FROM bookings.booking_resource x WHERE x.parent_id = b.id ORDER BY x.position), (SELECT name FROM platform.branch WHERE id = b.branch_id)
                  FROM bookings.booking b JOIN contacts.contact c ON c.id = b.contact_id JOIN bookings.service s ON s.id = b.service_id
                 WHERE b.state = 'BOOKED' AND b.session_id IS NULL AND b.archived_at IS NULL AND b.starts_at > now() AND b.date BETWEEN ?::date AND ?::date AND b.id IN (SELECT parent_id FROM bookings.booking_resource WHERE resource_id = ?::uuid)
                UNION ALL SELECT 'session', e.id, e.version, s.name, e.booked || ' of ' || e.capacity || ' places booked', e.service_id, e.date, e.time, e.minutes, e.time_zone, e.starts_at, e.ends_at, ARRAY(SELECT x.resource_id FROM bookings.session_resource x WHERE x.parent_id = e.id ORDER BY x.position), (SELECT name FROM platform.branch WHERE id = e.branch_id)
                  FROM bookings.session e JOIN bookings.service s ON s.id = e.service_id
                 WHERE e.state = 'PLANNED' AND e.archived_at IS NULL AND e.starts_at > now() AND e.date BETWEEN ?::date AND ?::date AND e.id IN (SELECT parent_id FROM bookings.session_resource WHERE resource_id = ?::uuid)
                ORDER BY 11, 2 LIMIT 200""", from, to, resource, from, to, resource)
                .fetch(r -> new Row(r.get(0, String.class), r.get(1, UUID.class), r.get(2, Integer.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, LocalDate.class), r.get(7, String.class), r.get(8, Integer.class), ZoneId.of(r.get(9, String.class)),
                        r.get(10, OffsetDateTime.class), r.get(11, OffsetDateTime.class), List.of(r.get(12, UUID[].class)), r.get(13, String.class)));
    }

    @GetMapping("/stand-ins")
    @Transactional(readOnly = true)
    public Jobs jobs(@RequestParam UUID resource, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        allowed();
        days(from, to);
        var name = db.fetchOne("SELECT name FROM bookings.resource WHERE id = ?::uuid", resource);
        if (name == null) throw Problem.notFound();
        var rows = of(resource, from, to);
        var services = new HashMap<UUID, Places.Service>();
        for (var row : rows) services.computeIfAbsent(row.service(), places::service);
        var all = new LinkedHashSet<UUID>();
        services.values().forEach(s -> all.addAll(s.all()));
        // One day more on both sides, for times that go over midnight.
        var plan = all.isEmpty() ? null : places.plan(all, from.minusDays(1), to.plusDays(1), Except.NOTHING, false);
        var given = new HashMap<UUID, List<Row>>();
        var jobs = new ArrayList<Job>();
        for (var row : rows) {
            var service = services.get(row.service());
            var slot = new Slot(row.date(), row.time(), row.minutes(), row.zone(), row.from().toInstant(), row.until().toInstant());
            var able = new LinkedHashSet<UUID>();
            for (var need : service.needs().values()) if (need.contains(resource)) able.addAll(need);
            able.removeAll(row.resources());
            able.removeIf(id -> plan.problem(id, slot, service.prepare(), service.clean(), false) != null);
            // Whoever took over least so far, and not two things at once.
            var suggested = able.stream().filter(id -> given.getOrDefault(id, List.of()).stream().noneMatch(row::overlaps)).min(java.util.Comparator.comparingInt(id -> given.getOrDefault(id, List.of()).size())).orElse(null);
            if (suggested != null) given.computeIfAbsent(suggested, k -> new ArrayList<>()).add(row);
            jobs.add(new Job(row.type(), row.id(), row.version(), row.title(), row.about(), row.date(), row.time(), row.minutes(), row.branch(), able.stream().map(id -> new Person(id, plan.resources.get(id).name())).toList(), suggested));
        }
        return new Jobs(name.get(0, String.class), jobs);
    }

    /** All or nothing, so nobody has to find out which ones went over. */
    @PostMapping("/stand-ins")
    @Transactional
    public Done take(@RequestBody Ask ask) {
        allowed();
        if (ask.resource() == null || ask.from() == null || ask.to() == null) throw Problem.invalid("Choose who is away, and when.");
        days(ask.from(), ask.to());
        var told = new HashMap<UUID, Integer>();
        var changes = ask.changes() == null ? List.<Change>of() : ask.changes();
        var affected = of(ask.resource(), ask.from(), ask.to()).stream().collect(java.util.stream.Collectors.toMap(Row::id, row -> row));
        for (var c : changes) {
            var affectedRow = affected.get(c.id());
            if (affectedRow == null || !affectedRow.type().equals(c.type()))
                throw Problem.conflict("Choose an appointment affected by these days away.");
            var key = switch (String.valueOf(c.type())) { case "booking" -> BOOKING; case "session" -> SESSION; default -> throw Problem.notFound(); };
            var r = records.lock(key, c.id());
            var now = BookingRules.resources(r.lines("resources"));
            if (!now.contains(ask.resource()) || c.to() == null || now.contains(c.to())) throw Problem.conflict("Something changed in the meantime. Load the page again.");
            records.change(key, c.id(), c.version(), Map.of("resources", BookingRules.lines(now.stream().map(x -> x.equals(ask.resource()) ? c.to() : x).toList())));
            told.merge(c.to(), 1, Integer::sum);
        }
        if (ask.away() != null && !ask.away().isBlank()) places.lock(List.of(ask.resource()));
        int left = of(ask.resource(), ask.from(), ask.to()).size();
        if (ask.away() != null && !ask.away().isBlank()) {
            if (left > 0) throw Problem.conflict(left == 1 ? "One booking still needs somebody else before the days can be blocked." : left + " bookings still need somebody else before the days can be blocked.");
            records.create(DAY_OFF, Map.of("name", ask.away().strip(), "resourceId", ask.resource(), "startsOn", ask.from(), "endsOn", ask.to()));
        }
        told.forEach((id, count) -> {
            var user = db.fetchSingle("SELECT user_id FROM bookings.resource WHERE id = ?::uuid", id).get(0, UUID.class);
            var first = changes.stream().filter(c -> c.to().equals(id)).findFirst().orElseThrow();
            if (user != null) notifications.send(Notifications.Kind.ALERT, List.of(user), count == 1 ? "You take over a booking of a colleague." : "You take over " + count + " bookings of a colleague.", first.type().equals("booking") ? BOOKING : SESSION, first.id());
        });
        return new Done(changes.size(), left);
    }

    /** Free times of a service in the next days, and who may want one. Nobody is written to from here. */
    @GetMapping("/free-times")
    @Transactional(readOnly = true)
    public Empty free(@RequestParam UUID service, @RequestParam(defaultValue = "3") int days) {
        allowed();
        Actor.current().require("contacts.contact.view");
        if (days < 1 || days > 14) throw Problem.invalid("Show between 1 and 14 days.");
        var s = places.service(service);
        var today = companies.get().today();
        var free = s.isClass() || s.needs().isEmpty() ? List.<Places.FreeDay>of() : places.free(s, today, days, s.minutes(), List.of(), true, Except.NOTHING).stream().filter(d -> !d.times().isEmpty()).toList();
        var guests = new ArrayList<Guest>(db.resultQuery("""
                SELECT DISTINCT ON (c.id) c.id, c.name, c.phone, c.email FROM bookings.waiting w JOIN contacts.contact c ON c.id = w.contact_id
                 WHERE w.service_id = ?::uuid AND w.state = 'WAITING' AND w.archived_at IS NULL AND c.archived_at IS NULL AND w.from_date <= ?::date + ?::int AND w.to_date >= ?::date ORDER BY c.id LIMIT 50""", service, today, days - 1, today)
                .fetch(r -> new Guest(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), "WAITING", null, null)));
        Set<UUID> known = new java.util.HashSet<>(guests.stream().map(Guest::contact).toList());
        // Somebody who came three times or more has a rhythm. They are due when that time has passed, and not when they stopped long ago.
        db.resultQuery("""
                WITH visit AS (SELECT contact_id, min(date) AS first, max(date) AS last, count(DISTINCT date)::int AS n FROM bookings.booking WHERE service_id = ?::uuid AND state = 'DONE' AND archived_at IS NULL AND date > ?::date - 730 GROUP BY contact_id)
                SELECT c.id, c.name, c.phone, c.email, v.last, round((v.last - v.first)::numeric / (v.n - 1))::int AS gap FROM visit v JOIN contacts.contact c ON c.id = v.contact_id
                 WHERE v.n >= 3 AND c.archived_at IS NULL AND v.last + round((v.last - v.first)::numeric / (v.n - 1))::int <= ?::date + ?::int AND v.last + 3 * round((v.last - v.first)::numeric / (v.n - 1))::int >= ?::date
                   AND NOT EXISTS (SELECT 1 FROM bookings.booking b WHERE b.contact_id = c.id AND b.service_id = ?::uuid AND b.state IN ('BOOKED', 'ARRIVED') AND b.archived_at IS NULL)
                 ORDER BY v.n DESC, v.last LIMIT 50""", service, today, today, days - 1, today, service)
                .fetch(r -> new Guest(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), "DUE", r.get(4, LocalDate.class), r.get(5, Integer.class))).stream().filter(g -> known.add(g.contact())).forEach(guests::add);
        return new Empty(free, guests);
    }
}
