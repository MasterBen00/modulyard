package com.modulyard.assets.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Notifications;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Who has to know about something, and that they hear it once. */
@Component
class People {

    private final DSLContext db;
    private final Notifications notifications;

    People(DSLContext db, Notifications notifications) {
        this.db = db;
        this.notifications = notifications;
    }

    List<UUID> holders(String permission) {
        return db.fetch("""
                SELECT DISTINCT m.user_id FROM platform.membership m JOIN platform.membership_role x ON x.membership_id = m.id JOIN platform.role r ON r.id = x.role_id
                 WHERE m.company_id = platform.current_company() AND m.active AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = ?))""", permission).getValues(0, UUID.class);
    }

    /** Each thing is told once for each date. */
    boolean first(UUID record, String kind, LocalDate date) {
        return db.fetchOne("INSERT INTO assets.reminder (company_id, record_id, kind, due_on) VALUES (?::uuid, ?::uuid, ?, ?::date) ON CONFLICT DO NOTHING RETURNING id", Actor.current().requireCompany(), record, kind, date) != null;
    }

    void tell(Collection<UUID> people, String text, String type, UUID id) {
        notifications.send(Notifications.Kind.ALERT, people.stream().filter(java.util.Objects::nonNull).toList(), text, type, id);
    }

    void remind(Collection<UUID> people, String text, String type, UUID id) { notifications.remind(Notifications.Kind.REMINDER, people, text, type, id); }

    String name(UUID user) { return user == null ? null : db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", user).get(0, String.class); }
}
