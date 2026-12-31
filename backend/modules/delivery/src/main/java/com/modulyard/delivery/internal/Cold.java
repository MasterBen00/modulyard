package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;
import static com.modulyard.delivery.Delivery.ROUTE;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** How warm the goods were on the way. The driver types it in, or a sensor in the vehicle sends it. */
@Component
class Cold {

    private static final int MOST = 1000;

    private final DSLContext db;
    private final Company.Current companies;
    private final Notifications notifications;

    Cold(DSLContext db, Company.Current companies, Notifications notifications) {
        this.db = db;
        this.companies = companies;
        this.notifications = notifications;
    }

    static boolean outside(BigDecimal celsius, BigDecimal from, BigDecimal to) { return (from != null && celsius.compareTo(from) < 0) || (to != null && celsius.compareTo(to) > 0); }

    private String range(BigDecimal from, BigDecimal to) {
        var c = companies.get();
        return (from == null ? "at most " + c.number(to) : to == null ? "at least " + c.number(from) : "from " + c.number(from) + " to " + c.number(to)) + " °C";
    }

    /** Keeps one reading. Whoever planned the route hears of it once each time the goods get too warm or too cold. Answers what the driver should know, or null. */
    String keep(UUID route, Instant at, BigDecimal celsius) {
        if (celsius == null || celsius.abs().compareTo(BigDecimal.valueOf(200)) > 0) throw Problem.invalidField("celsius", "Enter the temperature in °C.");
        var time = Clock.utc(at);
        if (db.execute("INSERT INTO delivery.temperature (company_id, route_id, at, celsius, user_id) VALUES (platform.current_company(), ?::uuid, ?::timestamptz, ?, ?::uuid) ON CONFLICT DO NOTHING", route, time, celsius.stripTrailingZeros(), Actor.current().userId()) == 0) return null;
        var before = db.fetchOne("SELECT celsius FROM delivery.temperature WHERE route_id = ?::uuid AND at < ?::timestamptz ORDER BY at DESC LIMIT 1", route, time);
        var wrong = new ArrayList<String>();
        boolean fresh = false;
        for (var j : db.fetch("SELECT j.number, j.keep_from, j.keep_to FROM delivery.stop s JOIN delivery.job j ON j.id = s.job_id WHERE s.route_id = ?::uuid AND s.state <> 'REMOVED' AND j.state = 'OUT' AND (j.keep_from IS NOT NULL OR j.keep_to IS NOT NULL) ORDER BY s.position", route)) {
            BigDecimal from = j.get(1, BigDecimal.class), to = j.get(2, BigDecimal.class);
            if (!outside(celsius, from, to)) continue;
            wrong.add(j.get(0) + " must stay " + range(from, to));
            if (before == null || !outside(before.get(0, BigDecimal.class), from, to)) fresh = true;
        }
        if (wrong.isEmpty()) return null;
        var text = "It is " + companies.get().number(celsius) + " °C in the vehicle, but " + String.join(", ", wrong.size() > 5 ? wrong.subList(0, 5) : wrong) + (wrong.size() > 5 ? " and more" : "") + ".";
        var planner = db.fetchSingle("SELECT created_by FROM delivery.route WHERE id = ?::uuid", route).get(0, UUID.class);
        if (fresh && planner != null) notifications.send(Notifications.Kind.ALERT, List.of(planner), text, ROUTE, route);
        return text;
    }

    record Reading(OffsetDateTime at, BigDecimal celsius, boolean outside) {}
    /** @param range what was asked for, or null */
    record Ride(String range, BigDecimal lowest, BigDecimal highest, long outside, List<Reading> readings) {}
    record Value(OffsetDateTime at, BigDecimal celsius) {}
    record Values(List<Value> values) {}
    record Kept(int kept) {}

    @RestController
    static class Web {

        private final DSLContext db;
        private final Records records;
        private final Cold cold;

        Web(DSLContext db, Records records, Cold cold) {
            this.db = db;
            this.records = records;
            this.cold = cold;
        }

        /** From the start of the route until this job was finished. */
        @GetMapping("/api/delivery/jobs/{id}/temperatures")
        @Transactional(readOnly = true)
        public Ride ride(@PathVariable UUID id) {
            var job = records.get(JOB, id);
            BigDecimal from = job.number("keepFrom"), to = job.number("keepTo");
            var readings = db.resultQuery("""
                    SELECT t.at, t.celsius FROM delivery.temperature t JOIN delivery.stop s ON s.route_id = t.route_id JOIN delivery.job j ON j.id = s.job_id
                     WHERE s.job_id = ?::uuid AND s.state <> 'REMOVED' AND t.at <= coalesce(s.finished_at, now() + interval '1 day') ORDER BY t.at DESC LIMIT ?""", id, MOST)
                    .fetch(r -> new Reading(r.get(0, OffsetDateTime.class), r.get(1, BigDecimal.class), outside(r.get(1, BigDecimal.class), from, to)));
            var warmth = readings.stream().map(Reading::celsius).toList();
            return new Ride(from == null && to == null ? null : cold.range(from, to), warmth.stream().min(BigDecimal::compareTo).orElse(null), warmth.stream().max(BigDecimal::compareTo).orElse(null), readings.stream().filter(Reading::outside).count(), readings);
        }

        /** For a sensor with an API key. Values for a vehicle that is not on the way are not kept. */
        @PostMapping("/api/m/delivery/vehicles/{vehicle}/temperatures")
        @Transactional
        public Kept sensor(@PathVariable UUID vehicle, @RequestBody Values sent) {
            Actor.current().require(DeliveryTypes.PLAN);
            if (sent.values() == null || sent.values().isEmpty() || sent.values().size() > MOST) throw Problem.invalid("Send between 1 and " + MOST + " values.");
            if (db.fetchOne("SELECT 1 FROM delivery.vehicle WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", vehicle) == null) throw Problem.notFound();
            var route = db.fetchOne("SELECT id, started_at FROM delivery.route WHERE vehicle_id = ?::uuid AND state = 'RUNNING' ORDER BY started_at DESC LIMIT 1", vehicle);
            int kept = 0;
            if (route != null) for (var v : sent.values().stream().sorted(java.util.Comparator.comparing((Value v) -> v.at() == null ? OffsetDateTime.MAX : v.at())).toList()) {
                var now = OffsetDateTime.now();
                var at = v.at() == null || v.at().isAfter(now) ? now : v.at();
                if (at.isBefore(route.get(1, OffsetDateTime.class))) continue;
                cold.keep(route.get(0, UUID.class), at.toInstant(), v.celsius());
                kept++;
            }
            return new Kept(kept);
        }
    }
}
