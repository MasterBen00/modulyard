package com.modulyard.delivery.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.DeliveryPromise;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** How much the drivers can do on a day: their hours, how long a stop really took before, and what their vehicles carry. */
@Component
class Room implements DeliveryPromise {

    static final int AHEAD = 30, ENOUGH = 20;
    /** Without working hours, a driver counts for eight hours. */
    private static final int USUAL_DAY = 480;

    /** @param most stops the drivers have time for, null without drivers; @param kg and mostKg null when a vehicle has no limit */
    record Day(LocalDate date, int drivers, int jobs, int most, BigDecimal kg, BigDecimal mostKg) {
        boolean fits(BigDecimal weight) { return jobs < most && (mostKg == null || weight == null || kg.add(weight).compareTo(mostKg) <= 0); }
    }

    private final DSLContext db;
    private final Settings settings;
    private final Areas areas;
    private final Company.Current companies;

    Room(DSLContext db, Settings settings, Areas areas, Company.Current companies) {
        this.db = db;
        this.settings = settings;
        this.areas = areas;
        this.companies = companies;
    }

    /** From routes of the last 60 days, driving included. Until there are enough stops, the minutes in the settings and ten for the way. */
    double minutesAStop() {
        var r = db.fetchSingle("""
                SELECT sum(extract(epoch FROM r.ended_at - r.started_at) / 60)::float8, sum(x.stops)::integer
                  FROM delivery.route r CROSS JOIN LATERAL (SELECT count(*) AS stops FROM delivery.stop s WHERE s.route_id = r.id AND s.finished_at IS NOT NULL) x
                 WHERE r.state = 'DONE' AND r.date >= ?::date AND r.ended_at > r.started_at AND x.stops > 0""", companies.get().today().minusDays(60));
        if (r.get(1) == null || r.get(1, Integer.class) < ENOUGH) return settings.get().stopMinutes() + 10;
        return Math.max(1, r.get(0, Double.class) / r.get(1, Integer.class));
    }

    /** Empty when nobody drives, because then there is nothing to say. */
    List<Day> days(LocalDate from, int count) {
        if (db.fetchOne("SELECT 1 FROM delivery.driver WHERE archived_at IS NULL LIMIT 1") == null) return List.of();
        var today = companies.get().today();
        double stop = minutesAStop();
        int gone = Instant.now().atZone(companies.get().timeZone()).toLocalTime().toSecondOfDay() / 60;
        return db.resultQuery("""
                WITH days AS (SELECT d::date AS day FROM generate_series(?::date, ?::date, interval '1 day') d),
                hours AS (SELECT parent_id, weekday, extract(epoch FROM starts::time) / 60 AS starts, extract(epoch FROM ends::time) / 60 AS ends FROM delivery.driver_hours),
                work AS (SELECT days.day, v.most_kg, CASE WHEN EXISTS (SELECT 1 FROM hours h WHERE h.parent_id = d.id)
                                THEN (SELECT sum(greatest(h.ends - CASE WHEN days.day = ?::date THEN greatest(h.starts, ?::integer) ELSE h.starts END, 0)) FROM hours h WHERE h.parent_id = d.id AND h.weekday = to_char(days.day, 'FMDAY'))
                                ELSE CASE WHEN days.day = ?::date THEN least(?::integer, greatest(1080 - ?::integer, 0)) ELSE ?::integer END END AS minutes
                           FROM days CROSS JOIN delivery.driver d LEFT JOIN delivery.vehicle v ON v.id = d.vehicle_id
                          WHERE d.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM delivery.driver_off o WHERE o.parent_id = d.id AND days.day BETWEEN o.from_date AND o.to_date)),
                jobs AS (SELECT greatest(j.date, ?::date) AS day, count(*) AS jobs, coalesce(sum(j.weight) FILTER (WHERE j.kind <> 'COLLECT'), 0) AS kg FROM delivery.job j
                          WHERE j.archived_at IS NULL AND j.state IN ('NEW', 'PLANNED', 'OUT', 'FAILED') AND j.courier_id IS NULL GROUP BY 1)
                SELECT days.day, count(w.minutes) FILTER (WHERE w.minutes > 0), coalesce(max(j.jobs), 0), coalesce(sum(w.minutes), 0)::float8, coalesce(max(j.kg), 0), sum(w.most_kg) FILTER (WHERE w.minutes > 0), count(*) FILTER (WHERE w.minutes > 0 AND w.most_kg IS NULL)
                  FROM days LEFT JOIN work w ON w.day = days.day LEFT JOIN jobs j ON j.day = days.day GROUP BY days.day ORDER BY days.day""",
                from, from.plusDays(count - 1L), today, gone, today, USUAL_DAY, gone, USUAL_DAY, today)
                .fetch(r -> new Day(r.get(0, LocalDate.class), r.get(1, Integer.class), r.get(2, Integer.class), (int) (r.get(3, Double.class) / stop), r.get(4, BigDecimal.class), r.get(6, Integer.class) > 0 ? null : r.get(5, BigDecimal.class)));
    }

    /** How many of the last jobs were in time there, in percent, or null when there were too few. */
    private Integer onTime(UUID area) {
        var r = db.fetchSingle("SELECT count(*)::integer, (count(*) FILTER (WHERE late_minutes = 0))::integer FROM delivery.job WHERE state = 'DONE' AND late_minutes IS NOT NULL AND date >= ?::date AND area_id IS NOT DISTINCT FROM ?::uuid", companies.get().today().minusDays(90), area);
        return r.get(0, Integer.class) < ENOUGH ? null : r.get(1, Integer.class) * 100 / r.get(0, Integer.class);
    }

    LocalDate first(UUID area, BigDecimal weight, LocalDate earliest) {
        for (var day : days(earliest, AHEAD)) if (day.fits(weight) && areas.free(area, day.date(), null) != null) return day.date();
        return null;
    }

    @Override
    @Transactional(readOnly = true)
    public LocalDate first(String address, BigDecimal weight, LocalDate earliest) {
        return Actor.withModuleRights(() -> {
            var area = address == null ? null : areas.match(address);
            var share = onTime(area);
            // Where one in five came too late, nobody should hear the best day.
            return first(area, weight, share != null && share < 80 ? earliest.plusDays(1) : earliest);
        });
    }

    /** What a person should know about the day of a job, or null. */
    String warning(UUID area, LocalDate date, BigDecimal weight) {
        var today = companies.get().today();
        if (date.isBefore(today)) return null;
        var found = days(date, 1);
        if (found.isEmpty()) return null;
        var day = found.getFirst();
        String why;
        if (day.drivers() == 0) why = "No driver works on this day" + (date.equals(today) ? " any more" : "") + ".";
        else if (day.jobs() > day.most()) why = "The drivers of this day have time for about " + day.most() + (day.most() == 1 ? " stop" : " stops") + ", and there are " + day.jobs() + " jobs.";
        else if (day.mostKg() != null && day.kg().compareTo(day.mostKg()) > 0) why = "The vehicles of this day carry " + companies.get().number(day.mostKg()) + " kg, and the jobs weigh " + companies.get().number(day.kg()) + " kg.";
        else return null;
        var next = first(area, weight, date.plusDays(1));
        return why + (next == null ? "" : " The next day with room is " + companies.get().date(next) + ".");
    }
}
