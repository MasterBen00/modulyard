package com.modulyard.platform.internal.together;

import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.ActorLookup;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** At nine in the morning on the due date. The task remembers it, so running twice reminds once. */
@Component
class TaskReminder implements Jobs.Handler<TaskReminder.Payload> {

    static final String KIND = "task_reminder";

    record Payload(UUID taskId) {}

    private final DSLContext db;
    private final Notifications notifications;
    private final Records records;
    private final ActorLookup actors;
    private final TransactionTemplate transaction;

    TaskReminder(DSLContext db, Notifications notifications, Records records, ActorLookup actors, TransactionTemplate transaction) {
        this.records = records;
        this.actors = actors;
        this.transaction = transaction;
        this.db = db;
        this.notifications = notifications;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) {
        var task = transaction.execute(s -> db.fetchOne("SELECT assignee_id, title, record_type, record_id FROM platform.record_task WHERE id = ?::uuid AND done_at IS NULL AND reminded_at IS NULL", payload.taskId()));
        if (task == null || !stillSees(task.get(0, UUID.class), task.get(2, String.class), task.get(3, UUID.class))) return;
        transaction.executeWithoutResult(s -> {
            if (db.execute("UPDATE platform.record_task SET reminded_at = now() WHERE id = ?::uuid AND done_at IS NULL AND reminded_at IS NULL", payload.taskId()) == 0) return;
            notifications.remind(Notifications.Kind.REMINDER, List.of(task.get(0, UUID.class)), "Due today: " + task.get(1, String.class),
                task.get(2, String.class), task.get(3, UUID.class));
        });
    }

    /** The person may have lost the right to this record since they got the task. */
    private boolean stillSees(UUID person, String type, UUID record) {
        try {
            actors.checkAssignee(records, type, record, person);
            return true;
        } catch (Problem e) {
            if (e.status() == 422) return false;
            throw e;
        }
    }
}
