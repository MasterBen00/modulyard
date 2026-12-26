package com.modulyard.platform.internal.together;

import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** At nine in the morning on the due date. The task remembers it, so running twice reminds once. */
@Component
class TaskReminder implements Jobs.Handler<TaskReminder.Payload> {

    static final String KIND = "task_reminder";

    record Payload(UUID taskId) {}

    private final DSLContext db;
    private final Notifications notifications;

    TaskReminder(DSLContext db, Notifications notifications) {
        this.db = db;
        this.notifications = notifications;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    @Transactional
    public void run(Payload payload) {
        var task = db.fetchOne("""
                UPDATE platform.record_task SET reminded_at = now() WHERE id = ?::uuid AND done_at IS NULL AND reminded_at IS NULL
                RETURNING assignee_id, title, record_type, record_id
                """, payload.taskId());
        if (task == null) return;
        notifications.remind(Notifications.Kind.REMINDER, List.of(task.get(0, UUID.class)), "Due today: " + task.get(1, String.class),
                task.get(2, String.class), task.get(3, UUID.class));
    }
}
