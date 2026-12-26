package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.TICKET;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.records.Rec;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Runs, pauses and stops the target clocks of tickets, and warns before a target is missed. */
@Component
class Clocks implements Jobs.Handler<Clocks.Look> {

    static final String FIRST_REPLY = "FIRST_REPLY", SOLUTION = "SOLUTION";

    /** A look at one clock at the moment a warning may be due. */
    record Look(UUID company, UUID clock) {}

    private record Row(UUID id, String kind, String plan, UUID queue, String priority, int minutes, WorkClock clock, Instant started, Instant due, Instant stopped, Integer used, Boolean met) {}

    /** @param counted working seconds of this stretch; @param reason a holiday's name or "Waiting for the customer", or null for working time */
    record Part(OffsetDateTime from, OffsetDateTime to, long counted, String reason) {}
    record View(String kind, String plan, String zone, int targetMinutes, long usedMinutes, long leftMinutes, OffsetDateTime startedAt, OffsetDateTime dueAt, boolean paused, OffsetDateTime stoppedAt, Boolean met, List<WorkClock.Open> hours, List<Part> parts) {}

    private final DSLContext db;
    private final Plans plans;
    private final Settings settings;
    private final Jobs jobs;
    private final Notifications notifications;
    private final History history;
    private final Company.Current companies;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    Clocks(DSLContext db, Plans plans, Settings settings, Jobs jobs, Notifications notifications, History history, Company.Current companies, TransactionTemplate transaction, JsonMapper json) {
        this.db = db;
        this.plans = plans;
        this.settings = settings;
        this.jobs = jobs;
        this.notifications = notifications;
        this.history = history;
        this.companies = companies;
        this.transaction = transaction;
        this.json = json;
    }

    private static OffsetDateTime at(Instant moment) { return moment == null ? null : moment.atOffset(ZoneOffset.UTC); }
    private static Instant instant(OffsetDateTime moment) { return moment == null ? null : moment.toInstant(); }

    private List<Row> rows(UUID ticket) {
        return db.resultQuery("SELECT id, kind, plan, queue_id, priority, target_minutes, hours::text, started_at, due_at, stopped_at, used_minutes, met FROM helpdesk.target_clock WHERE ticket_id = ?::uuid ORDER BY started_at, kind", ticket)
                .fetch(r -> new Row(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, Integer.class),
                        json.readValue(r.get(6, String.class), WorkClock.class), instant(r.get(7, OffsetDateTime.class)), instant(r.get(8, OffsetDateTime.class)), instant(r.get(9, OffsetDateTime.class)), r.get(10, Integer.class), r.get(11, Boolean.class)));
    }

    private List<WorkClock.Pause> pauses(UUID ticket) {
        return db.resultQuery("SELECT from_at, to_at FROM helpdesk.target_pause WHERE ticket_id = ?::uuid ORDER BY from_at", ticket)
                .fetch(r -> new WorkClock.Pause(instant(r.get(0, OffsetDateTime.class)), instant(r.get(1, OffsetDateTime.class))));
    }

    private static List<WorkClock.Pause> finished(List<WorkClock.Pause> pauses) { return pauses.stream().filter(p -> p.to() != null).toList(); }

    /** Brings the clocks in line with the ticket. The ticket must be locked. Doing it twice changes nothing. */
    void follow(Rec ticket) {
        var id = ticket.id();
        var state = ticket.text("state");
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var pausedSince = pauses(id).stream().filter(p -> p.to() == null).map(WorkClock.Pause::from).findFirst().orElse(null);
        // While waiting for the customer no time passes, so a ticket solved then was solved when the wait began.
        var end = pausedSince == null ? now : pausedSince;
        var running = rows(id).stream().filter(r -> r.stopped() == null).toList();
        boolean done = List.of("SOLVED", "CLOSED", "MERGED").contains(state);
        if (done) for (var row : running) stop(id, row, end, state.equals("SOLVED"));
        if (!state.equals("WAITING") && pausedSince != null) db.execute("UPDATE helpdesk.target_pause SET to_at = greatest(from_at, ?::timestamptz) WHERE ticket_id = ?::uuid AND to_at IS NULL", at(now), id);
        if (!done) {
            var goal = plans.goal(ticket.link("queueId"), ticket.text("priority"), ticket.link("contactId"));
            for (var kind : List.of(FIRST_REPLY, SOLUTION)) {
                var row = running.stream().filter(r -> r.kind().equals(kind)).findFirst().orElse(null);
                if (kind.equals(FIRST_REPLY) && ticket.get("firstReplyAt") != null) {
                    var replied = instant((OffsetDateTime) ticket.get("firstReplyAt"));
                    if (row != null) stop(id, row, replied.isBefore(end) ? replied : end, true);
                    continue;
                }
                var minutes = goal == null ? null : kind.equals(FIRST_REPLY) ? goal.firstReply() : goal.solution();
                if (row == null) {
                    if (minutes != null) save(id, ticket, new Row(null, kind, goal.plan(), ticket.link("queueId"), ticket.text("priority"), minutes, goal.clock(), ticket.version() == 1 ? instant((OffsetDateTime) ticket.get("createdAt")) : now, null, null, null, null));
                } else if (!row.priority().equals(ticket.text("priority")) || !Objects.equals(row.queue(), ticket.link("queueId"))) {
                    // Another queue or priority is another promise, counted from the same start.
                    if (minutes == null) stop(id, row, end, false);
                    else save(id, ticket, new Row(row.id(), kind, goal.plan(), ticket.link("queueId"), ticket.text("priority"), minutes, goal.clock(), row.started(), null, null, null, null));
                } else if (pausedSince != null && !state.equals("WAITING")) {
                    save(id, ticket, row);
                }
            }
            if (state.equals("WAITING") && pausedSince == null) db.execute("INSERT INTO helpdesk.target_pause (company_id, ticket_id, from_at) VALUES (?::uuid, ?::uuid, ?::timestamptz)", Actor.current().requireCompany(), id, at(now));
        }
        db.execute("""
                UPDATE helpdesk.ticket SET due_at = CASE WHEN state <> 'WAITING' THEN (SELECT min(due_at) FROM helpdesk.target_clock WHERE ticket_id = ?::uuid AND stopped_at IS NULL) END,
                  escalated = EXISTS (SELECT 1 FROM helpdesk.target_clock WHERE ticket_id = ?::uuid AND stopped_at IS NULL AND escalated_at IS NOT NULL) WHERE id = ?::uuid""", id, id, id);
    }

    /** @param counts false when the promise no longer matters, so there is no result to report */
    private void stop(UUID ticket, Row row, Instant end, boolean counts) {
        var last = end.isBefore(row.started()) ? row.started() : end;
        db.execute("UPDATE helpdesk.target_clock SET stopped_at = ?::timestamptz, used_minutes = ?, met = ? WHERE id = ?::uuid", at(last),
                (int) row.clock().between(row.started(), last, pauses(ticket)).toMinutes(), counts ? !last.isAfter(row.due()) : null, row.id());
    }

    private void save(UUID ticket, Rec record, Row row) {
        var pauses = finished(pauses(ticket));
        var chosen = settings.get();
        var due = row.clock().until(row.started(), Duration.ofMinutes(row.minutes()), pauses);
        var warn = row.clock().until(row.started(), Duration.ofSeconds(row.minutes() * 60L * chosen.warnPercent() / 100), pauses);
        var escalate = row.clock().until(row.started(), Duration.ofSeconds(row.minutes() * 60L * chosen.escalatePercent() / 100), pauses);
        var clock = json.writeValueAsString(row.clock());
        var id = row.id() == null
                ? db.fetchSingle("""
                        INSERT INTO helpdesk.target_clock (company_id, ticket_id, kind, plan, queue_id, priority, target_minutes, hours, started_at, due_at, warn_at, escalate_at)
                        VALUES (?::uuid, ?::uuid, ?, ?, ?::uuid, ?, ?, ?::jsonb, ?::timestamptz, ?::timestamptz, ?::timestamptz, ?::timestamptz) RETURNING id
                        """, Actor.current().requireCompany(), ticket, row.kind(), row.plan(), row.queue(), row.priority(), row.minutes(), clock, at(row.started()), at(due), at(warn), at(escalate)).get(0, UUID.class)
                : db.fetchSingle("""
                        UPDATE helpdesk.target_clock SET plan = ?, queue_id = ?::uuid, priority = ?, target_minutes = ?, hours = ?::jsonb, due_at = ?::timestamptz, warn_at = ?::timestamptz, escalate_at = ?::timestamptz
                         WHERE id = ?::uuid RETURNING id""", row.plan(), row.queue(), row.priority(), row.minutes(), clock, at(due), at(warn), at(escalate), row.id()).get(0, UUID.class);
        for (var when : List.of(warn, escalate)) jobs.addAt(kind(), new Look(Actor.current().companyId(), id), at(when));
    }

    @Override public String kind() { return "helpdesk.warning"; }
    @Override public Class<Look> payloadType() { return Look.class; }

    /** The company itself does this, so a warning still comes when the person who started the clock has left. */
    @Override
    public void run(Look look) {
        try (var ignored = Actor.enter(Actor.system(look.company()))) {
            transaction.executeWithoutResult(s -> {
                var ticket = db.fetchOne("SELECT ticket_id FROM helpdesk.target_clock WHERE id = ?::uuid", look.clock());
                if (ticket == null) return;
                // Tickets are always locked before their clocks.
                db.execute("SELECT 1 FROM helpdesk.ticket WHERE id = ?::uuid FOR UPDATE", ticket.get(0));
                warn(look.clock(), "warned_at", "warn_at");
                warn(look.clock(), "escalated_at", "escalate_at");
            });
        }
    }

    private void warn(UUID clock, String mark, String when) {
        var row = db.fetchOne("UPDATE helpdesk.target_clock c SET " + mark + " = now() WHERE id = ?::uuid AND " + mark + " IS NULL AND stopped_at IS NULL AND " + when + " <= now()"
                + " AND NOT EXISTS (SELECT 1 FROM helpdesk.target_pause p WHERE p.ticket_id = c.ticket_id AND p.to_at IS NULL) RETURNING ticket_id, kind, due_at", clock);
        if (row == null) return;
        var id = row.get(0, UUID.class);
        var ticket = db.fetchSingle("SELECT t.number, t.subject, t.assignee_id, q.team_id, m.lead_id FROM helpdesk.ticket t LEFT JOIN helpdesk.queue q ON q.id = t.queue_id LEFT JOIN helpdesk.team m ON m.id = q.team_id WHERE t.id = ?::uuid", id);
        boolean escalate = mark.equals("escalated_at");
        var people = new HashSet<UUID>();
        if (ticket.get(2) != null) people.add(ticket.get(2, UUID.class));
        else people.addAll(db.fetch("SELECT member_id FROM helpdesk.team_member WHERE parent_id = ?::uuid AND NOT away", ticket.get(3, UUID.class)).getValues(0, UUID.class));
        if (escalate && ticket.get(4) != null) people.add(ticket.get(4, UUID.class));
        var due = row.get(2, OffsetDateTime.class);
        var what = row.get(1, String.class).equals(FIRST_REPLY) ? "The first reply" : "The solution";
        notifications.remind(Notifications.Kind.REMINDER, people, (escalate ? "Needs help now. " : "") + what + " for " + ticket.get(0, String.class) + (due.isAfter(OffsetDateTime.now()) ? " is due " : " was due ")
                + companies.get().moment(due) + ": " + ticket.get(1, String.class), TICKET, id);
        if (!escalate) return;
        db.execute("UPDATE helpdesk.ticket SET escalated = true WHERE id = ?::uuid", id);
        history.add(TICKET, id, "escalated, as " + what.toLowerCase(java.util.Locale.ROOT) + " is almost due");
    }

    /** How each due time came about, from the copy that was kept with it. */
    List<View> explain(UUID ticket) {
        var pauses = pauses(ticket);
        var now = Instant.now();
        var waiting = pauses.stream().filter(p -> p.to() == null).findFirst().orElse(null);
        return rows(ticket).stream().map(row -> {
            boolean paused = waiting != null && row.stopped() == null;
            var end = row.stopped() != null ? row.stopped() : paused ? waiting.from() : now;
            var target = Duration.ofMinutes(row.minutes());
            var used = row.clock().between(row.started(), end, pauses);
            // A running clock shows the whole way to the target, the others only what happened.
            var steps = row.stopped() == null && !paused ? row.clock().steps(row.started(), target, finished(pauses)) : row.clock().steps(row.started(), end, pauses);
            var parts = new java.util.ArrayList<>(steps.stream().map(s -> new Part(at(s.from()), at(s.to()), s.seconds(), s.holiday())).toList());
            var last = steps.isEmpty() ? end : steps.getLast().to();
            pauses.stream().filter(p -> (p.to() == null || p.to().isAfter(row.started())) && p.from().isBefore(last) || p == waiting && paused).forEach(p -> parts.add(new Part(at(p.from()), at(p.to()), 0, "Waiting for the customer")));
            parts.sort(java.util.Comparator.comparing(Part::from));
            return new View(row.kind(), row.plan(), row.clock().zone(), row.minutes(), used.toMinutes(), target.minus(used).toMinutes(), at(row.started()), at(row.due()), paused, at(row.stopped()), row.met(), row.clock().open(), parts);
        }).toList();
    }
}
