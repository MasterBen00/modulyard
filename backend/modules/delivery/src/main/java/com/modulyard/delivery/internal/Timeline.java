package com.modulyard.delivery.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Rec;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Says what happened to a job, and which stop or change made it late. */
@Component
class Timeline {

    /** @param late when it was sent more than ten minutes after it happened */
    record Event(String kind, String text, Instant at, Instant savedAt, String person, boolean late) {}
    /** @param minutes how much later it became by this */
    record Cause(long minutes, String text) {}
    /** @param minutes how late it is, or will be; @param finished false when it is still on the way */
    record Delay(long minutes, boolean finished, Instant due, Instant at, String summary, List<Cause> causes) {}

    private final DSLContext db;
    private final Planning planning;
    private final Settings settings;
    private final Company.Current companies;

    Timeline(DSLContext db, Planning planning, Settings settings, Company.Current companies) {
        this.db = db;
        this.planning = planning;
        this.settings = settings;
        this.companies = companies;
    }

    List<Event> events(UUID job) {
        return db.resultQuery("SELECT e.kind, e.text, e.at, e.saved_at, u.name FROM delivery.event e LEFT JOIN platform.app_user u ON u.id = e.user_id WHERE e.job_id = ?::uuid ORDER BY e.at, e.id", job).fetch(r -> {
            Instant at = Clock.instant(r.get(2, OffsetDateTime.class)), saved = Clock.instant(r.get(3, OffsetDateTime.class));
            return new Event(r.get(0, String.class), r.get(1, String.class), at, saved, r.get(4, String.class), Clock.minutes(at, saved) > 10);
        });
    }

    /** Null when it is on time, or nothing can be said yet. */
    Delay delay(Rec job) {
        var zone = companies.get().timeZone();
        var due = Clock.due(job.date("date"), job.text("windowTo"), zone);
        boolean finished = job.is("state", "DONE");
        var now = Instant.now();
        if (!finished && !List.of("NEW", "PLANNED", "OUT", "FAILED").contains(job.text("state"))) return null;
        var causes = new ArrayList<Cause>();
        for (var r : db.fetch("SELECT a.at, s.name FROM delivery.attempt a JOIN delivery.reason s ON s.id = a.reason_id WHERE a.job_id = ?::uuid ORDER BY a.at", job.id())) {
            var at = Clock.instant(r.get(0, OffsetDateTime.class));
            // A try after it was due already did not make it late.
            if (at.isBefore(due)) causes.add(new Cause(0, "The try on " + companies.get().moment(Clock.utc(at)) + " did not work: " + r.get(1) + "."));
        }
        if (finished && job.get("routeId") == null) {
            var at = Clock.instant((OffsetDateTime) job.get("doneAt"));
            if (!at.isAfter(due)) return null;
            var text = (job.get("courierId") == null ? "It" : job.labels().get("courierId")) + " came too late.";
            return new Delay(Clock.minutes(due, at), true, due, at, text, List.of(new Cause(Clock.minutes(due, at), text)));
        }
        if (job.get("routeId") == null || job.is("state", "FAILED")) {
            if (!now.isAfter(due)) return null;
            if (causes.isEmpty()) causes.add(new Cause(Clock.minutes(due, now), job.get("courierId") == null ? "It is not on a route yet." : "It is still with " + job.labels().get("courierId") + "."));
            return new Delay(Clock.minutes(due, now), false, due, null, causes.getFirst().text(), causes);
        }
        var plan = planning.plan(planning.route(job.link("routeId")));
        var step = plan.steps().stream().filter(s -> s.stop().job().equals(job.id())).findFirst().orElse(null);
        var at = finished ? Clock.instant((OffsetDateTime) job.get("doneAt")) : step == null ? null : step.eta();
        if (at == null || !at.isAfter(due)) return null;
        long minutes = Clock.minutes(due, at);
        if (step == null || step.stop().plannedAt() == null) {
            if (causes.isEmpty()) causes.add(new Cause(minutes, plan.route().date().isAfter(job.date("date")) ? "It was planned for " + companies.get().date(plan.route().date()) + ", after the promised day." : "The plan has it too late. Move it forward, or give it to another driver."));
            return new Delay(minutes, finished, due, at, causes.getFirst().text(), causes);
        }
        explain(plan, step, due, job.date("date"), causes);
        causes.sort(Comparator.comparingLong(Cause::minutes).reversed());
        if (causes.isEmpty()) causes.add(new Cause(minutes, "The driver stood there from " + Clock.time(step.eta(), zone) + ", and it took until " + Clock.time(at, zone) + "."));
        return new Delay(minutes, finished, due, at, causes.getFirst().text(), causes);
    }

    private void explain(Planning.Plan plan, Planning.Step mine, Instant due, LocalDate promised, List<Cause> causes) {
        var zone = companies.get().timeZone();
        var s = settings.get();
        var route = plan.route();
        var me = mine.stop();
        if (me.plannedAt().isAfter(due)) {
            causes.add(new Cause(Clock.minutes(due, me.plannedAt()), route.date().isAfter(promised) ? "It was planned for " + companies.get().date(route.date()) + ", after the promised day."
                    : "The plan was too late from the start: it had this stop at " + Clock.time(me.plannedAt(), zone) + ", and it was promised before " + Clock.time(due, zone) + "."));
        }
        var planned = Clock.at(route.date(), route.startTime(), zone);
        if (route.startedAt() != null && Clock.minutes(planned, route.startedAt()) > 0 && !me.addedLate()) {
            causes.add(new Cause(Clock.minutes(planned, route.startedAt()), route.driverName() + " left at " + Clock.time(route.startedAt(), zone) + " instead of " + route.startTime() + "."));
        }
        Instant left = route.startedAt();
        long road = 0;
        for (var x : plan.steps()) {
            var stop = x.stop();
            if (left == null) break;
            long way = Math.round(s.seconds(left, x.km(), zone) / 60.0), took = Clock.minutes(left, x.eta());
            if (stop.job().equals(me.job())) {
                road += Math.max(0, took - way);
                break;
            }
            var out = stop.finishedAt() != null ? stop.finishedAt() : x.eta().plusSeconds(s.stopMinutes() * 60L);
            long stood = Clock.minutes(x.eta(), out);
            if (stop.addedLate()) causes.add(new Cause(Math.max(1, took + stood), "Stop " + stop.number() + " (" + stop.recipient() + ") was added after the route had started, and came first."));
            else if (!me.addedLate() && stop.plannedAt() != null && stop.plannedAt().isAfter(me.plannedAt())) causes.add(new Cause(Math.max(1, took + stood), "Stop " + stop.number() + " (" + stop.recipient() + ") was planned after this one, but was done first."));
            else {
                road += Math.max(0, took - way);
                if (stood > s.stopMinutes()) causes.add(new Cause(stood - s.stopMinutes(), "Stop " + stop.number() + " (" + stop.recipient() + ") took " + stood + " minutes instead of " + s.stopMinutes() + "."));
            }
            left = out;
        }
        if (road > 2) causes.add(new Cause(road, "The way between the stops took " + road + " minutes longer than planned."));
    }
}
