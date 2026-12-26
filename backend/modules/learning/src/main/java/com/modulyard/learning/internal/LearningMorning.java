package com.modulyard.learning.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Each morning: reminders of due dates, attempts that ran out of time, and cleaning up. */
@Component
class LearningMorning implements Daily {

    private final DSLContext db;
    private final Settings settings;
    private final Progress progress;
    private final Messages messages;
    private final Quizzes quizzes;
    private final Files files;
    private final Rules rules;

    LearningMorning(DSLContext db, Settings settings, Progress progress, Messages messages, Quizzes quizzes, Files files, Rules rules) {
        this.db = db;
        this.settings = settings;
        this.progress = progress;
        this.messages = messages;
        this.quizzes = quizzes;
        this.files = files;
        this.rules = rules;
    }

    @Override
    public void run(LocalDate today) {
        quizzes.overdue().forEach(quizzes::close);
        rules.morning();
        var s = settings.get();
        if (s.remindBefore() > 0) for (var id : due("e.due_on BETWEEN ?::date AND ?::date + ?::int", today, today, s.remindBefore())) remind(id, true);
        if (s.remindAfter() > 0) for (var id : due("e.due_on <= ?::date - ?::int", today, s.remindAfter())) remind(id, false);
        // Only courses that ended lately: switching this on writes to nobody about old ones.
        for (var id : db.fetch("""
                INSERT INTO learning.later_answer (company_id, enrolment_id) SELECT e.company_id, e.id FROM learning.enrolment e JOIN learning.course c ON c.id = e.course_id
                 WHERE e.state = 'DONE' AND e.archived_at IS NULL AND e.completed_on BETWEEN ?::date - c.later_weeks * 7 - 7 AND ?::date - c.later_weeks * 7 ON CONFLICT DO NOTHING RETURNING enrolment_id""", today, today).getValues(0, UUID.class)) messages.later(progress.get(id));
        db.execute("DELETE FROM learning.link WHERE ends_at < now()");
        db.execute("DELETE FROM learning.registration WHERE confirmed_at IS NULL AND ends_at < now() - interval '30 days'");
        files.clean();
    }

    private List<UUID> due(String when, Object... values) { return db.fetch("SELECT e.id FROM learning.enrolment e WHERE e.state = 'ACTIVE' AND e.archived_at IS NULL AND " + when + " ORDER BY e.id", values).getValues(0, UUID.class); }

    /** The row says it was told, so running twice sends nothing twice. */
    private void remind(UUID id, boolean before) {
        if (db.execute("INSERT INTO learning.reminder (company_id, enrolment_id, kind, due_on) SELECT ?::uuid, id, ?, due_on FROM learning.enrolment WHERE id = ?::uuid ON CONFLICT DO NOTHING", Actor.current().requireCompany(), before ? "BEFORE" : "AFTER", id) == 0) return;
        var e = progress.get(id);
        messages.due(e, before, progress.standing(e).missing());
    }
}
