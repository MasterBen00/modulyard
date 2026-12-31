package com.modulyard.platform.internal.together;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.ActorLookup;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Comments, followers, tasks and notifications. Everything here first checks access to the record itself. */
@RestController
class TogetherController {

    record Comment(UUID id, String text, UUID userId, String person, OffsetDateTime at) {}
    record NewComment(String text, List<UUID> mentions) {}
    record Task(UUID id, String title, UUID assigneeId, String assignee, LocalDate dueOn, boolean done, String recordType, UUID recordId) {}
    record NewTask(String title, UUID assigneeId, LocalDate dueOn) {}
    record Done(boolean done) {}
    record Follow(boolean following) {}
    record Note(UUID id, String text, String recordType, UUID recordId, OffsetDateTime at, boolean read) {}
    record Notes(List<Note> latest, int unread) {}

    private final DSLContext db;
    private final Records records;
    private final Notifications notifications;
    private final TogetherWork together;
    private final ActorLookup actors;

    TogetherController(DSLContext db, Records records, Notifications notifications, TogetherWork together, ActorLookup actors) {
        this.together = together;
        this.actors = actors;
        this.db = db;
        this.records = records;
        this.notifications = notifications;
    }

    private static UUID me() {
        return Actor.current().userId();
    }

    @GetMapping("/api/records/{type}/{id}/comments")
    @Transactional(readOnly = true)
    public List<Comment> comments(@PathVariable String type, @PathVariable UUID id) {
        records.get(type, id);
        return db.resultQuery("""
                SELECT c.id, c.text, c.user_id, coalesce(u.name, c.guest || ' (outside the company)'), c.created_at FROM platform.record_comment c LEFT JOIN platform.app_user u ON u.id = c.user_id
                 WHERE c.record_type = ? AND c.record_id = ?::uuid AND c.deleted_at IS NULL ORDER BY c.id DESC LIMIT 200
                """, type, id).fetch(r -> new Comment(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, OffsetDateTime.class)));
    }

    @PostMapping("/api/records/{type}/{id}/comments")
    @Transactional
    public void comment(@PathVariable String type, @PathVariable UUID id, @RequestBody NewComment body) {
        together.comment(type, id, body.text(), body.mentions());
    }

    @DeleteMapping("/api/comments/{id}")
    @Transactional
    public void removeComment(@PathVariable UUID id) {
        if (db.execute("UPDATE platform.record_comment SET deleted_at = now() WHERE id = ?::uuid AND user_id = ?::uuid AND deleted_at IS NULL", id, me()) == 0) throw Problem.notFound();
    }

    @GetMapping("/api/records/{type}/{id}/follow")
    @Transactional(readOnly = true)
    public Follow following(@PathVariable String type, @PathVariable UUID id) {
        records.get(type, id);
        return new Follow(db.fetchOne("SELECT 1 FROM platform.record_follower WHERE record_type = ? AND record_id = ?::uuid AND user_id = ?::uuid LIMIT 1", type, id, me()) != null);
    }

    @PutMapping("/api/records/{type}/{id}/follow")
    @Transactional
    public void follow(@PathVariable String type, @PathVariable UUID id, @RequestBody Follow body) {
        records.get(type, id);
        together.setFollowing(type, id, me(), body.following());
    }

    private static final String TASKS = """
            SELECT t.id, t.title, t.assignee_id, u.name, t.due_on, t.done_at IS NOT NULL, t.record_type, t.record_id
              FROM platform.record_task t JOIN platform.app_user u ON u.id = t.assignee_id WHERE\s""";

    private static Task task(org.jooq.Record r) {
        return new Task(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class),
                r.get(4, LocalDate.class), r.get(5, Boolean.class), r.get(6, String.class), r.get(7, UUID.class));
    }

    @GetMapping("/api/records/{type}/{id}/tasks")
    @Transactional(readOnly = true)
    public List<Task> tasks(@PathVariable String type, @PathVariable UUID id) {
        records.get(type, id);
        return db.resultQuery(TASKS + "t.record_type = ? AND t.record_id = ?::uuid ORDER BY t.done_at IS NOT NULL, t.due_on NULLS LAST, t.id LIMIT 200", type, id).fetch(TogetherController::task);
    }

    @GetMapping("/api/my-tasks")
    @Transactional(readOnly = true)
    public List<Task> myTasks() {
        return db.resultQuery(TASKS + "t.assignee_id = ?::uuid AND t.done_at IS NULL ORDER BY t.due_on NULLS LAST, t.id LIMIT 200", me())
                .fetch(TogetherController::task).stream().filter(this::canSeeTask).toList();
    }

    private boolean canSeeTask(Task task) {
        try {
            records.get(task.recordType(), task.recordId());
            return true;
        } catch (Problem e) {
            if (e.status() == 403 || e.status() == 404) return false;
            throw e;
        }
    }

    @PostMapping("/api/records/{type}/{id}/tasks")
    public void addTask(@PathVariable String type, @PathVariable UUID id, @RequestBody NewTask body) {
        if (body.assigneeId() != null && !body.assigneeId().equals(me())) {
            records.get(type, id);
            actors.checkAssignee(records, type, id, body.assigneeId());
        }
        together.task(type, id, body.title(), body.assigneeId(), body.dueOn());
    }

    @PutMapping("/api/tasks/{id}")
    @Transactional
    public void finishTask(@PathVariable UUID id, @RequestBody Done body) {
        var row = db.fetchOne("SELECT record_type, record_id FROM platform.record_task WHERE id = ?::uuid", id);
        if (row == null) throw Problem.notFound();
        records.get(row.get(0, String.class), row.get(1, UUID.class));
        db.execute("UPDATE platform.record_task SET done_at = CASE WHEN ? THEN now() END WHERE id = ?::uuid", body.done(), id);
    }

    @GetMapping("/api/notifications")
    @Transactional(readOnly = true)
    public Notes notes() {
        var latest = db.resultQuery("""
                SELECT id, text, record_type, record_id, created_at, read_at IS NOT NULL FROM platform.notification
                 WHERE user_id = ?::uuid ORDER BY id DESC LIMIT 50
                """, me()).fetch(r -> new Note(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, OffsetDateTime.class), r.get(5, Boolean.class)));
        return new Notes(latest, db.fetchSingle("SELECT count(*)::int FROM platform.notification WHERE user_id = ?::uuid AND read_at IS NULL", me()).get(0, Integer.class));
    }

    record EmailChoices(java.util.Set<Notifications.Kind> about) {}

    @GetMapping("/api/notifications/emails")
    public List<Notifications.Kind> emailChoices() {
        return notifications.emailChoices();
    }

    @PutMapping("/api/notifications/emails")
    public void chooseEmails(@RequestBody EmailChoices body) {
        notifications.chooseEmails(body.about());
    }

    @GetMapping("/api/notifications/push")
    public List<Notifications.Kind> pushChoices() {
        return notifications.pushChoices();
    }

    @PutMapping("/api/notifications/push")
    public void choosePush(@RequestBody EmailChoices body) {
        notifications.choosePush(body.about());
    }

    @PostMapping("/api/notifications/read")
    @Transactional
    public Map<String, Integer> read() {
        return Map.of("read", db.execute("UPDATE platform.notification SET read_at = now() WHERE user_id = ?::uuid AND read_at IS NULL", me()));
    }
}
