package com.modulyard.platform.internal.together;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Together;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Adds comments and tasks, and tells the people they are for. */
@Component
class TogetherWork implements Together {

    private final DSLContext db;
    private final Records records;
    private final Notifications notifications;
    private final Jobs jobs;
    private final Company.Current company;

    TogetherWork(DSLContext db, Records records, Notifications notifications, Jobs jobs, Company.Current company) {
        this.db = db;
        this.records = records;
        this.notifications = notifications;
        this.jobs = jobs;
        this.company = company;
    }

    private static UUID me() {
        return Actor.current().userId();
    }

    private static UUID company() {
        return Actor.current().companyId();
    }

    @Override
    @Transactional
    public void comment(String type, UUID id, String text, Collection<UUID> mentioned) {
        records.get(type, id);
        if (text == null || text.isBlank()) throw Problem.invalidField("text", "Write a comment first.");
        if (text.length() > 10_000) throw Problem.invalidField("text", "Use at most 10,000 characters.");
        db.execute("INSERT INTO platform.record_comment (company_id, record_type, record_id, user_id, text) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?)",
                company(), type, id, me(), text.strip());
        setFollowing(type, id, me(), true);
        var name = personName();
        var mentions = mentioned == null ? List.<UUID>of() : mentioned;
        notifications.send(Notifications.Kind.MENTION, mentions, name + " mentioned you in a comment", type, id);
        var others = new ArrayList<>(db.fetch("SELECT user_id FROM platform.record_follower WHERE record_type = ? AND record_id = ?::uuid", type, id).getValues(0, UUID.class));
        others.removeAll(mentions);
        notifications.send(Notifications.Kind.COMMENT, others, name + " commented on something you follow", type, id);
    }

    @Override
    @Transactional
    public void task(String type, UUID id, String title, UUID assigneeId, LocalDate dueOn) {
        addTask(type, id, null, title, assigneeId, dueOn);
    }

    @Override
    @Transactional
    public void followUp(String type, UUID id, String key, String title, UUID assigneeId, LocalDate dueOn) {
        addTask(type, id, key, title, assigneeId, dueOn);
    }

    private void addTask(String type, UUID id, String key, String title, UUID assigneeId, LocalDate dueOn) {
        records.get(type, id);
        if (title == null || title.isBlank() || title.length() > 500) throw Problem.invalidField("title", "Enter up to 500 characters.");
        var assignee = assigneeId == null ? me() : assigneeId;
        if (db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = ?::uuid AND user_id = ?::uuid AND active LIMIT 1", company(), assignee) == null) {
            throw Problem.invalidField("assigneeId", "Choose someone from the list.");
        }
        var inserted = db.fetchOne("""
                INSERT INTO platform.record_task (company_id, record_type, record_id, title, assignee_id, due_on, created_by, followup_key)
                VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid, ?::date, ?::uuid, ?)
                ON CONFLICT (company_id, record_type, record_id, followup_key) WHERE done_at IS NULL AND followup_key IS NOT NULL
                DO NOTHING RETURNING id
                """, company(), type, id, title.strip(), assignee, dueOn, me(), key);
        if (inserted == null) return;
        var task = inserted.get(0, UUID.class);
        notifications.send(Notifications.Kind.TASK, List.of(assignee), personName() + " gave you a task: " + title.strip(), type, id);
        if (dueOn != null) {
            var when = dueOn.atTime(9, 0).atZone(company.get().timeZone()).toOffsetDateTime();
            if (when.isAfter(OffsetDateTime.now())) jobs.addAt(TaskReminder.KIND, new TaskReminder.Payload(task), when);
        }
    }

    private String personName() {
        return db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", me()).get(0, String.class);
    }

    @Transactional
    public void setFollowing(String type, UUID id, UUID user, boolean on) {
        if (on) db.execute("INSERT INTO platform.record_follower VALUES (?::uuid, ?, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", company(), type, id, user);
        else db.execute("DELETE FROM platform.record_follower WHERE record_type = ? AND record_id = ?::uuid AND user_id = ?::uuid", type, id, user);
    }
}
