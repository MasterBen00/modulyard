package com.modulyard.fieldservice.internal;

import com.modulyard.platform.Busy;
import com.modulyard.platform.Company;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Who can go when. Knows working hours, other visits, leave and how far it is. */
@Component
class Planner {

    record Worker(UUID id, UUID person, String name, List<String> skills, String area, LocalTime starts, LocalTime ends, List<String> days) {
        boolean works(DayOfWeek day) { return days.isEmpty() ? day.getValue() <= 5 : days.contains(day.name().substring(0, 3)); }
    }
    record Span(OffsetDateTime from, OffsetDateTime to) { boolean meets(OffsetDateTime a, OffsetDateTime b) { return from.isBefore(b) && a.isBefore(to); } }
    /** @param km from the place before, or null when a place is not on the map; @param skilled has every skill that is needed */
    record Free(UUID worker, String name, OffsetDateTime at, Integer km, boolean skilled) {}
    private record Stop(OffsetDateTime from, OffsetDateTime to, BigDecimal lat, BigDecimal lng) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final ObjectProvider<Busy> busy;

    Planner(DSLContext db, Company.Current companies, ObjectProvider<Busy> busy) {
        this.db = db;
        this.companies = companies;
        this.busy = busy;
    }

    List<Worker> workers() {
        return db.fetch("SELECT id, person_id, name, coalesce(skills, '{}'), area, starts, ends, coalesce(days, '{}') FROM fieldservice.worker WHERE archived_at IS NULL ORDER BY name")
                .map(r -> new Worker(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), List.of(r.get(3, String[].class)), r.get(4, String.class), LocalTime.parse(r.get(5, String.class)), LocalTime.parse(r.get(6, String.class)), List.of(r.get(7, String[].class))));
    }
    OffsetDateTime at(LocalDate day, LocalTime time) { return day.atTime(time).atZone(companies.get().timeZone()).toOffsetDateTime(); }
    /** Leave and holidays, without saying why. */
    List<Busy.Span> away(List<UUID> people, OffsetDateTime from, OffsetDateTime to) { return people.isEmpty() ? List.of() : busy.orderedStream().flatMap(b -> b.between(people, from, to).stream()).toList(); }

    /** @return what is in the way, or null */
    String clash(UUID visit, UUID worker, OffsetDateTime from, int minutes) {
        var to = from.plusMinutes(minutes);
        var other = db.fetchOne("SELECT number FROM fieldservice.visit WHERE worker_id = ?::uuid AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL AND state IN ('PLANNED', 'ON_WAY', 'WORKING') AND starts_at < ?::timestamptz AND starts_at + make_interval(mins => minutes) > ?::timestamptz ORDER BY starts_at LIMIT 1", worker, visit, to, from);
        var w = db.fetchSingle("SELECT name, person_id FROM fieldservice.worker WHERE id = ?::uuid", worker);
        if (other != null) return w.get(0) + " is at " + other.get(0) + " at that time.";
        return away(List.of(w.get(1, UUID.class)), from, to).stream().anyMatch(s -> s.from().isBefore(to) && from.isBefore(s.to())) ? w.get(0) + " is away at that time." : null;
    }

    /** The nearest free times, the best first: with the skills, close to other visits, and soon. */
    List<Free> free(UUID visit, UUID site, UUID kind, int minutes, LocalDate first, int days, String part) {
        var needs = List.of(db.fetchSingle("SELECT coalesce(skills, '{}') FROM fieldservice.kind WHERE id = ?::uuid", kind).get(0, String[].class));
        var goal = db.fetchSingle("SELECT lat, lng FROM fieldservice.site WHERE id = ?::uuid", site);
        var workers = workers();
        var now = OffsetDateTime.now();
        OffsetDateTime from = at(first, LocalTime.MIN), to = at(first.plusDays(days), LocalTime.MIN);
        var away = away(workers.stream().map(Worker::person).toList(), from, to);
        var found = new ArrayList<Free>();
        for (var w : workers) {
            var skilled = w.skills().stream().map(String::toLowerCase).toList().containsAll(needs.stream().map(String::toLowerCase).toList());
            var stops = db.fetch("SELECT v.starts_at, v.starts_at + make_interval(mins => v.minutes), s.lat, s.lng FROM fieldservice.visit v JOIN fieldservice.site s ON s.id = v.site_id WHERE v.worker_id = ?::uuid AND v.id IS DISTINCT FROM ?::uuid AND v.archived_at IS NULL AND v.state IN ('PLANNED', 'ON_WAY', 'WORKING') AND v.starts_at BETWEEN ?::timestamptz - interval '1 day' AND ?::timestamptz ORDER BY v.starts_at", w.id(), visit, from, to)
                    .map(r -> new Stop(r.get(0, OffsetDateTime.class), r.get(1, OffsetDateTime.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class)));
            for (int i = 0; i < days; i++) {
                var day = first.plusDays(i);
                if (!w.works(day.getDayOfWeek())) continue;
                int inDay = 0;
                var end = at(day, w.ends());
                for (var t = at(day, w.starts()); !t.plusMinutes(minutes).isAfter(end) && inDay < 2; t = t.plusMinutes(30)) {
                    var a = t;
                    var b = t.plusMinutes(minutes);
                    if (a.isBefore(now)) continue;
                    int hour = a.atZoneSameInstant(companies.get().timeZone()).getHour();
                    if ("MORNING".equals(part) && hour >= 12 || "AFTERNOON".equals(part) && hour < 12) continue;
                    // Half an hour to get there, when somebody comes from another place.
                    if (stops.stream().anyMatch(s -> s.from().minusMinutes(30).isBefore(b) && a.isBefore(s.to().plusMinutes(30)))) continue;
                    if (away.stream().anyMatch(s -> s.person().equals(w.person()) && s.from().isBefore(b) && a.isBefore(s.to()))) continue;
                    var near = stops.stream().filter(s -> s.from().atZoneSameInstant(companies.get().timeZone()).toLocalDate().equals(day)).map(s -> km(s.lat(), s.lng(), goal.get(0, BigDecimal.class), goal.get(1, BigDecimal.class))).filter(java.util.Objects::nonNull).min(Integer::compare).orElse(null);
                    found.add(new Free(w.id(), w.name(), a, near, skilled));
                    inDay++;
                    t = t.plusMinutes(90);
                }
            }
        }
        // A day later weighs as much as ten kilometres.
        found.sort(Comparator.comparing((Free f) -> !f.skilled()).thenComparingLong(f -> java.time.Duration.between(from, f.at()).toHours() * 10 / 24 + (f.km() == null ? 15 : f.km())).thenComparing(Free::at));
        return found.stream().limit(12).toList();
    }

    /** As the crow flies. */
    static Integer km(BigDecimal lat1, BigDecimal lng1, BigDecimal lat2, BigDecimal lng2) {
        if (lat1 == null || lng1 == null || lat2 == null || lng2 == null) return null;
        double a = Math.toRadians(lat1.doubleValue()), b = Math.toRadians(lat2.doubleValue()), dLat = b - a, dLng = Math.toRadians(lng2.subtract(lng1).doubleValue());
        double h = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(a) * Math.cos(b) * Math.pow(Math.sin(dLng / 2), 2);
        return (int) Math.round(12742 * Math.asin(Math.min(1, Math.sqrt(h))));
    }
}
