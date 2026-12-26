package com.modulyard.platform;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Asks the people named in the company's rules to approve something. Everybody who is asked must say yes. */
@Component
public class Approvals {

    /** Lets someone decide for any approver, for example when that person is away. */
    public static final String ANY = "organisation.approvals.decide_any";

    /** What the rules look at. Leave out what does not apply. */
    public record Facts(BigDecimal amount, BigDecimal percent, UUID department, Collection<UUID> categories) {}

    private final DSLContext db;
    private final Notifications notifications;
    private final ApplicationEventPublisher events;

    Approvals(DSLContext db, Notifications notifications, ApplicationEventPublisher events) {
        this.db = db;
        this.notifications = notifications;
        this.events = events;
    }

    /**
     * Earlier questions about the same record are dropped.
     * @param title what the approver reads, such as "Purchase order for Meghna Stores, 12,000.00"
     * @return true when nobody has to approve this, so the caller can go on at once
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean ask(String type, UUID id, String title, Facts facts) {
        drop(type, id);
        var actor = Actor.current();
        var categories = facts.categories() == null ? new UUID[0] : facts.categories().toArray(UUID[]::new);
        // Somebody who is asked by more than one rule answers once, at the earliest step.
        db.execute("""
                INSERT INTO platform.approval (company_id, record_type, record_id, title, approver_id, role_id, requester_id, own_ok, state, step, days, late_approver_id)
                SELECT ?::uuid, ?, ?::uuid, ?, r.approver_id, r.role_id, ?::uuid, bool_and(r.own_ok), 'LATER', min(r.step), min(r.days), (array_agg(r.late_approver_id ORDER BY r.days) FILTER (WHERE r.late_approver_id IS NOT NULL))[1]
                  FROM platform.approval_rule r
                 WHERE r.applies_to = ? AND r.archived_at IS NULL AND (r.above_amount IS NULL OR ?::numeric > r.above_amount) AND (r.above_percent IS NULL OR ?::numeric > r.above_percent)
                   AND (r.department_id IS NULL OR r.department_id = ?::uuid) AND (r.category_id IS NULL OR r.category_id = ANY(?::uuid[]))
                   AND NOT (r.own_ok AND (r.approver_id IS NOT DISTINCT FROM ?::uuid OR EXISTS (
                       SELECT 1 FROM platform.membership_role x JOIN platform.membership m ON m.company_id = x.company_id AND m.id = x.membership_id WHERE x.role_id = r.role_id AND m.user_id = ?::uuid)))
                 GROUP BY r.approver_id, r.role_id
                """, actor.requireCompany(), type, id, title, actor.userId(), type, facts.amount(), facts.percent(), facts.department(), categories, actor.userId(), actor.userId());
        return !next(type, id);
    }

    /** Asks the people of the next step. Gives false when nobody is left to ask. */
    private boolean next(String type, UUID id) {
        var asked = db.fetch("""
                UPDATE platform.approval SET state = 'WAITING', asked_at = now()
                 WHERE record_type = ? AND record_id = ?::uuid AND state = 'LATER'
                   AND step = (SELECT min(step) FROM platform.approval WHERE record_type = ? AND record_id = ?::uuid AND state = 'LATER')
                RETURNING id, title""", type, id, type, id);
        asked.forEach(r -> notifications.remind(Notifications.Kind.ALERT, askedFor(r.get(0, UUID.class)), "Please approve: " + r.get(1, String.class), type, id));
        return !asked.isEmpty();
    }

    /** Everybody who may answer this question today, without the person who asked it. */
    private List<UUID> askedFor(UUID approval) {
        return db.fetch("""
                SELECT m.user_id FROM platform.approval a JOIN platform.membership m ON m.company_id = a.company_id AND m.active
                 WHERE a.id = ?::uuid AND platform.asks(a, m.user_id) AND (a.own_ok OR m.user_id IS DISTINCT FROM a.requester_id)""", approval).getValues(0, UUID.class);
    }

    /** Questions that wait longer than their rule allows: the next person may decide too, and everybody who was asked hears it once more. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void remindLate() {
        db.fetch("""
                UPDATE platform.approval SET late_at = now()
                 WHERE state = 'WAITING' AND late_at IS NULL AND days IS NOT NULL AND asked_at < now() - make_interval(days => days)
                RETURNING id, title, record_type, record_id""")
                .forEach(r -> notifications.remind(Notifications.Kind.ALERT, askedFor(r.get(0, UUID.class)), "Still waiting for approval: " + r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class)));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void drop(String type, UUID id) {
        db.execute("UPDATE platform.approval SET state = 'DROPPED' WHERE record_type = ? AND record_id = ?::uuid AND state IN ('WAITING', 'LATER')", type, id);
    }

    /** What this person can answer about a record now. */
    @Transactional(readOnly = true)
    public java.util.Optional<UUID> mine(String type, UUID id) {
        var actor = Actor.current();
        return db.fetchOptional("SELECT id FROM platform.approval a WHERE record_type = ? AND record_id = ?::uuid AND state = 'WAITING' AND (platform.asks(a, ?::uuid) OR ?) AND (own_ok OR requester_id IS DISTINCT FROM ?::uuid) ORDER BY id LIMIT 1", type, id, actor.userId(), actor.can(ANY), actor.userId()).map(r -> r.get(0, UUID.class));
    }

    @Transactional
    public void decide(UUID approval, boolean yes, String note) {
        var actor = Actor.current();
        var asked = db.fetchOne("SELECT record_type, record_id FROM platform.approval WHERE id = ?::uuid", approval);
        if (asked == null) throw Problem.notFound();
        var type = asked.get(0, String.class);
        var id = asked.get(1, UUID.class);
        // All of them, so of two people who answer at the same moment one is surely the last.
        var all = db.fetch("SELECT id, platform.asks(a, ?::uuid), requester_id, own_ok, state, title FROM platform.approval a WHERE record_type = ? AND record_id = ?::uuid ORDER BY id FOR UPDATE", actor.userId(), type, id);
        var mine = all.stream().filter(r -> approval.equals(r.get(0))).findFirst().orElseThrow(Problem::notFound);
        if (!mine.get(1, Boolean.class) && !actor.can(ANY)) throw Problem.notAllowed("Someone else was asked to approve this.");
        if (actor.userId().equals(mine.get(2)) && !mine.get(3, Boolean.class)) throw Problem.notAllowed("You asked for this yourself, so somebody else must approve it.");
        if (!mine.get(4).equals("WAITING")) throw Problem.conflict("This was already decided.");
        if (!yes && (note == null || note.isBlank())) throw Problem.invalidField("note", "Say why, so the other person knows what to change.");
        db.execute("UPDATE platform.approval SET state = ?, decided_by = ?::uuid, decided_at = now(), note = ? WHERE id = ?::uuid", yes ? "APPROVED" : "REFUSED", actor.userId(), note == null || note.isBlank() ? null : note.strip(), approval);
        boolean last = all.stream().noneMatch(r -> r.get(4).equals("WAITING") && !approval.equals(r.get(0)));
        if (!yes) drop(type, id);
        // The next step starts when everybody in this one said yes.
        if (yes && (!last || next(type, id))) return;
        if (mine.get(2) != null) notifications.send(Notifications.Kind.ALERT, List.of(mine.get(2, UUID.class)), (yes ? "Approved: " : "Not approved: ") + mine.get(5) + (yes ? "" : ". " + note.strip()), type, id);
        Actor.withModuleRights(() -> {
            events.publishEvent(new ApprovalDecided(type, id, yes, note));
            return null;
        });
    }
}
