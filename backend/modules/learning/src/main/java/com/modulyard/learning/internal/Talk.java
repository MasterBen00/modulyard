package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.*;

import com.modulyard.learning.internal.Progress.Enrolment;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Questions under a lesson. Learners see only the first name of each other, because some of them are customers. */
@Component
class Talk {

    private static final int A_DAY = 30;

    record Said(UUID id, String who, boolean mine, boolean trainer, String text, OffsetDateTime at, List<Said> answers) {}
    record Wish(String text, UUID answers) {}
    record Waiting(UUID id, UUID course, String courseName, String lesson, String who, String text, OffsetDateTime at, List<Said> answers) {}

    private static final String ROWS = "SELECT t.id, CASE WHEN t.user_id IS NOT NULL THEN u.name ELSE %s END, t.enrolment_id, t.user_id IS NOT NULL, t.text, t.created_at FROM learning.talk t LEFT JOIN learning.enrolment e ON e.id = t.enrolment_id LEFT JOIN platform.app_user u ON u.id = t.user_id WHERE NOT t.hidden AND ";
    private static final String FIRST = "split_part(btrim(e.learner), ' ', 1)";

    private final DSLContext db;
    private final Messages messages;

    Talk(DSLContext db, Messages messages) {
        this.db = db;
        this.messages = messages;
    }

    boolean on(UUID course) { return db.fetchSingle("SELECT talk FROM learning.course WHERE id = ?::uuid", course).get(0, Boolean.class); }

    private static Said said(Record r, UUID me, List<Said> answers) { return new Said(r.get(0, UUID.class), r.get(1, String.class), me != null && me.equals(r.get(2)), r.get(3, Boolean.class), r.get(4, String.class), r.get(5, OffsetDateTime.class), answers); }

    private List<Said> answers(UUID question, UUID me, String name) { return db.fetch(ROWS.formatted(name) + "t.answers_id = ?::uuid ORDER BY t.id LIMIT 100", question).map(r -> said(r, me, List.of())); }

    List<Said> of(Enrolment e, UUID lesson) {
        if (!on(e.course())) throw Problem.notFound();
        return db.fetch(ROWS.formatted(FIRST) + "t.course_id = ?::uuid AND t.lesson = ?::uuid AND t.answers_id IS NULL ORDER BY t.id DESC LIMIT 50", e.course(), lesson).map(r -> said(r, e.id(), answers(r.get(0, UUID.class), e.id(), FIRST)));
    }

    private static String text(String text) {
        var clean = Content.text(text, 2000);
        if (clean == null || clean.isBlank()) throw Problem.invalidField("text", "Write something first.");
        return clean;
    }

    void say(Enrolment e, UUID lesson, String title, Wish wish) {
        if (!on(e.course())) throw Problem.notFound();
        if (!e.active()) throw Problem.conflict("This course is over for you, so you can only read here.");
        var text = text(wish.text());
        if (wish.answers() != null && db.fetchOne("SELECT 1 FROM learning.talk WHERE id = ?::uuid AND course_id = ?::uuid AND lesson = ?::uuid AND answers_id IS NULL AND NOT hidden LIMIT 1", wish.answers(), e.course(), lesson) == null) throw Problem.notFound();
        if (db.fetchSingle("SELECT count(*) FROM learning.talk WHERE enrolment_id = ?::uuid AND created_at > now() - interval '1 day'", e.id()).get(0, Integer.class) >= A_DAY) throw Problem.conflict("That is a lot for one day. Please go on tomorrow.");
        db.execute("INSERT INTO learning.talk (company_id, course_id, lesson, answers_id, enrolment_id, text) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?)", Actor.current().requireCompany(), e.course(), lesson, wish.answers(), e.id(), text);
        if (wish.answers() == null) messages.trainer(e, e.learner() + " asks about \u201c" + title + "\u201d", COURSE, e.course());
    }

    /** For whoever looks after the course. */
    @RestController
    @RequestMapping("/api/m/learning/talk")
    static class Trainer {

        private final DSLContext db;
        private final Access access;
        private final Talk talk;
        private final Courses courses;
        private final Progress progress;
        private final Messages messages;

        Trainer(DSLContext db, Access access, Talk talk, Courses courses, Progress progress, Messages messages) {
            this.db = db;
            this.access = access;
            this.talk = talk;
            this.courses = courses;
            this.progress = progress;
            this.messages = messages;
        }

        @GetMapping
        @Transactional(readOnly = true)
        public List<Waiting> waiting() {
            var limit = access.limit(COURSE + ".edit");
            return db.fetch("SELECT q.id, t.id, t.name, q.lesson, e.learner, q.text, q.created_at, e.version_id FROM learning.talk q JOIN learning.course t ON t.id = q.course_id JOIN learning.enrolment e ON e.id = q.enrolment_id WHERE q.answers_id IS NULL AND NOT q.hidden AND NOT q.settled AND t.archived_at IS NULL"
                    + limit.sql() + " ORDER BY q.id LIMIT 100", limit.values().toArray()).map(r -> new Waiting(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), title(r.get(7, UUID.class), r.get(3, UUID.class)), r.get(4, String.class), r.get(5, String.class), r.get(6, OffsetDateTime.class),
                            talk.answers(r.get(0, UUID.class), null, "e.learner")));
        }

        private String title(UUID version, UUID lesson) { return courses.version(version).content().sections().stream().flatMap(p -> p.lessons().stream()).filter(l -> l.key().equals(lesson)).map(Content.Lesson::title).findFirst().orElse("A lesson that is gone"); }

        /** The question, or an answer to one. */
        private Record mine(UUID id) {
            var row = db.fetchOne("SELECT course_id, lesson, enrolment_id, text, answers_id FROM learning.talk WHERE id = ?::uuid AND NOT hidden FOR UPDATE", id);
            if (row == null) throw Problem.notFound();
            access.edit(COURSE, row.get(0, UUID.class));
            return row;
        }

        @PostMapping("/{id}/answer")
        @Transactional
        public void answer(@PathVariable UUID id, @RequestBody Wish wish) {
            var q = mine(id);
            if (q.get(4) != null) throw Problem.notFound();
            var text = text(wish.text());
            db.execute("INSERT INTO learning.talk (company_id, course_id, lesson, answers_id, user_id, text) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?)", Actor.current().requireCompany(), q.get(0), q.get(1), id, Actor.current().userId(), text);
            db.execute("UPDATE learning.talk SET settled = true WHERE id = ?::uuid", id);
            var e = progress.get(q.get(2, UUID.class));
            messages.tell(e, "Your question: " + e.courseName(), "You asked: " + q.get(3) + "\n\nThe answer: " + text + "\n\nSee it here:");
        }

        @PostMapping("/{id}/settle")
        @Transactional
        public void settle(@PathVariable UUID id) {
            mine(id);
            db.execute("UPDATE learning.talk SET settled = true WHERE id = ?::uuid", id);
        }

        @PostMapping("/{id}/hide")
        @Transactional
        public void hide(@PathVariable UUID id) {
            mine(id);
            db.execute("UPDATE learning.talk SET hidden = true WHERE id = ?::uuid", id);
        }
    }
}
