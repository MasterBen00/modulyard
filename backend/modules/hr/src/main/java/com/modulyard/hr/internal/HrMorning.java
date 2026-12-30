package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Each morning: planned job changes begin, leave is earned and expires, and people hear about dates that come near. */
@Component
class HrMorning implements Daily {

    private final DSLContext db;
    private final People people;
    private final Earning earning;
    private final Notifications notifications;
    private final Company.Current companies;

    HrMorning(DSLContext db, People people, Earning earning, Notifications notifications, Company.Current companies) {
        this.db = db;
        this.people = people;
        this.earning = earning;
        this.notifications = notifications;
        this.companies = companies;
    }

    @Override
    public void run(LocalDate today) {
        people.refreshAll(today);
        people.endSignIns();
        earning.run(today);
        for (var r : db.fetch("SELECT d.id, d.name, e.name, d.expires_on, e.user_id FROM hr.document d JOIN hr.employee e ON e.id = d.employee_id WHERE d.archived_at IS NULL AND e.archived_at IS NULL AND e.state <> 'LEFT' AND d.expires_on - d.remind_days <= ?::date", today))
            remind(r.get(0, UUID.class), "DOCUMENT", r.get(3, LocalDate.class), today, r.get(1) + " of " + r.get(2) + (r.get(3, LocalDate.class).isBefore(today) ? " expired on " : " expires on "), DOCUMENT, r.get(4, UUID.class));
        for (var r : db.fetch("SELECT s.id, s.name, s.expires_on, e.user_id FROM hr.skill_held s JOIN hr.employee e ON e.id = s.employee_id WHERE s.archived_at IS NULL AND e.archived_at IS NULL AND e.state <> 'LEFT' AND s.expires_on - s.remind_days <= ?::date", today))
            remind(r.get(0, UUID.class), "SKILL", r.get(2, LocalDate.class), today, r.get(1) + (r.get(2, LocalDate.class).isBefore(today) ? " ran out on " : " runs out on "), com.modulyard.hr.Hr.SKILL_HELD, r.get(3, UUID.class));
        for (var r : db.fetch("""
                SELECT c.id, e.name, c.ends_on FROM hr.contract c JOIN hr.employee e ON e.id = c.employee_id WHERE c.archived_at IS NULL AND e.archived_at IS NULL AND e.left_on IS NULL AND c.ends_on - 30 <= ?::date
                   AND NOT EXISTS (SELECT 1 FROM hr.contract n WHERE n.employee_id = c.employee_id AND n.archived_at IS NULL AND n.starts_on > c.ends_on)""", today))
            remind(r.get(0, UUID.class), "CONTRACT", r.get(2, LocalDate.class), today, "The contract of " + r.get(1) + (r.get(2, LocalDate.class).isBefore(today) ? " ended on " : " ends on "), CONTRACT, null);
        for (var r : db.fetch("SELECT c.id, e.name, c.probation_ends_on FROM hr.contract c JOIN hr.employee e ON e.id = c.employee_id WHERE c.archived_at IS NULL AND e.archived_at IS NULL AND e.left_on IS NULL AND c.confirmed_on IS NULL AND c.probation_ends_on - 14 <= ?::date AND (c.ends_on IS NULL OR c.ends_on >= ?::date)", today, today))
            remind(r.get(0, UUID.class), "PROBATION", r.get(2, LocalDate.class), today, "The probation of " + r.get(1) + (r.get(2, LocalDate.class).isBefore(today) ? " ended on " : " ends on "), CONTRACT, null);
        for (var r : db.fetch("SELECT id, name, due_on, assignee_id FROM hr.step WHERE archived_at IS NULL AND NOT done AND assignee_id IS NOT NULL AND due_on <= ?::date", today))
            if (first(r.get(0, UUID.class), "STEP", r.get(2, LocalDate.class))) notifications.remind(Notifications.Kind.REMINDER, List.of(r.get(3, UUID.class)), "Due now: " + r.get(1), STEP, r.get(0, UUID.class));
    }

    private void remind(UUID id, String kind, LocalDate due, LocalDate today, String text, String type, UUID person) {
        if (!first(id, kind, due)) return;
        var to = new ArrayList<>(people.holders(type + ".edit"));
        if (person != null && !to.contains(person)) to.add(person);
        notifications.remind(Notifications.Kind.REMINDER, to, text + companies.get().date(due), type, id);
    }

    /** Each date is told once. A changed date is a new one. */
    private boolean first(UUID id, String kind, LocalDate due) {
        return db.fetchOne("INSERT INTO hr.reminder (company_id, record_id, kind, due_on) VALUES (?::uuid, ?::uuid, ?, ?::date) ON CONFLICT DO NOTHING RETURNING id", Actor.current().requireCompany(), id, kind, due) != null;
    }
}
