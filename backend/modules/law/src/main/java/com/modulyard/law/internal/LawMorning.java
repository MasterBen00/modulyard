package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;

import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class LawMorning implements Daily {
    private final DSLContext db;
    private final ObjectProvider<Notifications> notifications;

    LawMorning(DSLContext db, ObjectProvider<Notifications> notifications) { this.db = db; this.notifications = notifications; }

    @Override public void run(LocalDate today) {
        db.fetch("SELECT set_config('modulyard.law_morning', 'on', true)");
        var warnings = db.fetch("""
                UPDATE law.diary d SET warned = true FROM law.matter m WHERE m.id = d.matter_id AND m.archived_at IS NULL
                AND d.state = 'OPEN' AND NOT d.warned AND d.warning_on <= ?::date
                RETURNING m.id, m.lawyer_id, m.team, d.due_on
                """, today);
        warnings.forEach(r -> tell(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID[].class), "Check a date on a matter you work on."));
        db.fetch("""
                UPDATE law.matter SET retention_warned = true WHERE state = 'CLOSED' AND NOT retention_warned AND kept_until <= ?::date
                RETURNING id, lawyer_id, team
                """, today).forEach(r -> tell(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID[].class), "Review the file retention date on a matter you work on."));
        db.fetch("SELECT set_config('modulyard.law_morning', '', true)");
    }

    private void tell(UUID id, UUID responsible, UUID[] team, String message) {
        var people = new HashSet<>(List.of(team));
        people.add(responsible);
        notifications.getObject().remind(Notifications.Kind.REMINDER, people, message, MATTER, id);
    }
}
