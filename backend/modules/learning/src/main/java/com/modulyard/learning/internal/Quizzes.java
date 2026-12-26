package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.ATTEMPT;

import com.modulyard.learning.internal.Content.Question;
import com.modulyard.learning.internal.Progress.Enrolment;
import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Quiz attempts. The database keeps the time and the number of attempts, never the browser. An attempt holds a copy of its questions,
 * and what the learner gets before submitting is built from {@link Asked}, which has no place for a right answer.
 */
@Component
class Quizzes {

    /** The rules of the moment somebody started. */
    record Rules(BigDecimal pass, String show, Integer minutes, Integer attempts) {}
    record Answer(List<UUID> choices, String text) {}
    record Mark(BigDecimal points, String note) {}

    record AskedChoice(UUID key, String text) {}
    record Asked(UUID key, String kind, String text, BigDecimal points, List<AskedChoice> choices) {}
    /** An open attempt. @param secondsLeft by the server's clock, or null without a limit */
    record Sheet(UUID id, UUID enrolment, UUID lesson, String quiz, int number, String state, List<Asked> questions, Map<UUID, Answer> answers, long seq, Long secondsLeft, BigDecimal pass) {}
    /** @param points what it got, or null while it waits or is not shown; @param right the right choices, or null when they are not shown */
    record Answered(UUID key, String kind, String text, BigDecimal most, List<AskedChoice> choices, Answer mine, BigDecimal points, String note, List<UUID> right, List<String> accepted, String explanation) {}
    record Result(UUID id, UUID enrolment, UUID lesson, String quiz, int number, String state, boolean passed, boolean late, BigDecimal points, BigDecimal most, BigDecimal score, BigDecimal pass, OffsetDateTime submittedAt, List<Answered> questions) {}
    /** @param open false when the time was over or the attempt was submitted already; the page then shows the result */
    record Kept(boolean open, long seq, Long secondsLeft) {}
    record Line(UUID id, int number, String state, BigDecimal score, boolean passed, OffsetDateTime submittedAt) {}

    static final String CLOSE = "learning_close";
    record Close(UUID attempt) {}

    /** For answers that were on their way when the time ended. */
    private static final int GRACE_SECONDS = 5;
    private static final int LONGEST = 10_000;
    private static final TypeReference<List<Question>> QUESTIONS = new TypeReference<>() {};
    private static final TypeReference<LinkedHashMap<UUID, Answer>> ANSWERS = new TypeReference<>() {};
    private static final TypeReference<LinkedHashMap<UUID, Mark>> MARKS = new TypeReference<>() {};

    private record Attempt(UUID id, UUID enrolment, UUID lesson, String quiz, int number, String state, Rules rules, List<Question> questions, Map<UUID, Answer> answers, long seq, Map<UUID, Mark> marks, BigDecimal most, BigDecimal points, BigDecimal score,
            boolean passed, boolean late, OffsetDateTime endsAt, OffsetDateTime submittedAt) {}

    private final DSLContext db;
    private final JsonMapper json;
    private final Courses courses;
    private final Progress progress;
    private final Messages messages;
    private final History history;
    private final Access access;
    private final Jobs jobs;

    Quizzes(DSLContext db, JsonMapper json, Courses courses, Progress progress, Messages messages, History history, Access access, Jobs jobs) {
        this.db = db;
        this.json = json;
        this.courses = courses;
        this.progress = progress;
        this.messages = messages;
        this.history = history;
        this.access = access;
        this.jobs = jobs;
    }

    private Attempt read(UUID id, boolean lock) {
        var r = db.fetchOne("SELECT id, enrolment_id, lesson, quiz, number, state, rules, questions, answers, answers_seq, marks, most, points, score, passed, late, ends_at, submitted_at FROM learning.attempt WHERE id = ?::uuid" + (lock ? " FOR UPDATE" : ""), id);
        if (r == null) throw Problem.notFound();
        return new Attempt(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, String.class), json.readValue(r.get(6, JSONB.class).data(), Rules.class), json.readValue(r.get(7, JSONB.class).data(), QUESTIONS),
                json.readValue(r.get(8, JSONB.class).data(), ANSWERS), r.get(9, Long.class), json.readValue(r.get(10, JSONB.class).data(), MARKS), r.get(11, BigDecimal.class), r.get(12, BigDecimal.class), r.get(13, BigDecimal.class), r.get(14, Boolean.class), r.get(15, Boolean.class),
                r.get(16, OffsetDateTime.class), r.get(17, OffsetDateTime.class));
    }

    /** Finds out whose attempt it is, locks their enrolment, and then the attempt. */
    private Attempt lockMine(Who who, UUID id) {
        progress.lockMine(who, read(id, false).enrolment());
        return read(id, true);
    }

    List<Line> lines(UUID enrolment, UUID lesson) {
        return db.fetch("SELECT id, number, state, score, passed, submitted_at FROM learning.attempt WHERE enrolment_id = ?::uuid AND lesson = ?::uuid ORDER BY number DESC", enrolment, lesson)
                .map(r -> new Line(r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, Boolean.class), r.get(5, OffsetDateTime.class)));
    }

    /** With the right answers, for the sample data. */
    List<Question> asked(UUID attempt) { return read(attempt, false).questions(); }

    // ---- taking a quiz

    /** Gives the open attempt back when there is one, so a second click or a reload never uses up another. */
    UUID start(Who who, UUID enrolment, UUID key) {
        var e = progress.lockMine(who, enrolment);
        if (!e.active()) throw Problem.conflict("You no longer take this course, so you cannot start a quiz.");
        var lesson = progress.open(e, key);
        if (lesson.quiz() == null) throw Problem.notFound();
        for (var id : db.fetch("SELECT id FROM learning.attempt WHERE enrolment_id = ?::uuid AND lesson = ?::uuid AND state = 'OPEN'", e.id(), key).getValues(0, UUID.class)) {
            var open = read(id, true);
            if (!over(open, 0)) return id;
            finish(open, true);
            // That may have finished the course.
            e = progress.lockMine(who, enrolment);
        }
        var before = lines(e.id(), key);
        if (before.stream().anyMatch(Line::passed)) throw Problem.conflict("You have passed this quiz already.");
        if (before.stream().anyMatch(l -> l.state().equals("WAITING"))) throw Problem.conflict("Your last answers wait for marking. You can try again if you did not pass.");
        var most = Progress.most(e, lesson);
        if (most != null && before.size() >= most) throw Problem.conflict("You have used all " + most + " attempts. Ask your trainer for another one.");

        var questions = new ArrayList<Question>();
        for (var pool : courses.pools(e.version(), key)) {
            var all = new ArrayList<>(pool.questions());
            if (pool.count() != null && pool.count() < all.size()) {
                var picked = new ArrayList<>(all);
                Collections.shuffle(picked, Tokens.RANDOM);
                all.retainAll(new HashSet<>(picked.subList(0, pool.count())));
            }
            questions.addAll(all);
        }
        if (lesson.quiz().shuffle()) {
            Collections.shuffle(questions, Tokens.RANDOM);
            questions.replaceAll(q -> {
                var choices = new ArrayList<>(q.choices());
                Collections.shuffle(choices, Tokens.RANDOM);
                return new Question(q.key(), q.kind(), q.text(), q.points(), choices, q.accepted(), q.explanation());
            });
        }
        var total = questions.stream().map(Question::points).reduce(BigDecimal.ZERO, BigDecimal::add);
        var minutes = lesson.quiz().minutes();
        var made = db.fetchSingle("""
                INSERT INTO learning.attempt (company_id, name, enrolment_id, course_id, lesson, quiz, number, rules, questions, most, ends_at, owner_id)
                VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?::jsonb, ?::jsonb, ?, now() + make_interval(mins => ?::int), ?::uuid) RETURNING id, ends_at""", Actor.current().requireCompany(), e.learner() + ", " + lesson.title(), e.id(), e.course(), key, lesson.title(), before.size() + 1,
                json.writeValueAsString(new Rules(lesson.quiz().pass(), lesson.quiz().show(), minutes, most)), json.writeValueAsString(questions), total, minutes, e.owner());
        var id = made.get(0, UUID.class);
        history.add(ATTEMPT, id, "started");
        // Also ends when nobody comes back to the page.
        if (minutes != null) jobs.addAt(CLOSE, new Close(id), made.get(1, OffsetDateTime.class).plusSeconds(GRACE_SECONDS + 1));
        return id;
    }

    private boolean over(Attempt a, int grace) { return a.endsAt() != null && progress.now().isAfter(a.endsAt().plusSeconds(grace)); }
    private Long secondsLeft(Attempt a) { return a.endsAt() == null ? null : Math.max(0, java.time.Duration.between(progress.now(), a.endsAt()).toSeconds()); }

    /** A {@link Sheet} while it is open, a {@link Result} afterwards. */
    Object show(Who who, UUID id) {
        var a = read(id, false);
        progress.mine(who, a.enrolment());
        if (a.state().equals("OPEN") && over(a, GRACE_SECONDS)) {
            a = lockMine(who, id);
            if (a.state().equals("OPEN")) finish(a, true);
            a = read(id, false);
        }
        if (!a.state().equals("OPEN")) return result(a, showing(a, progress.mine(who, a.enrolment())));
        return new Sheet(a.id(), a.enrolment(), a.lesson(), a.quiz(), a.number(), a.state(), a.questions().stream().map(q -> new Asked(q.key(), q.kind(), q.text(), q.points(), choices(q))).toList(), a.answers(), a.seq(), secondsLeft(a), a.rules().pass());
    }

    private static List<AskedChoice> choices(Question q) { return q.choices().stream().map(c -> new AskedChoice(c.key(), c.text())).toList(); }

    /** Leaves out what was not asked, so nothing strange is ever stored. */
    private static Map<UUID, Answer> clean(Attempt a, Map<UUID, Answer> sent) {
        var kept = new LinkedHashMap<UUID, Answer>();
        if (sent != null) for (var q : a.questions()) {
            var given = sent.get(q.key());
            if (given == null) continue;
            if (q.choices().isEmpty()) {
                var text = given.text() == null ? null : given.text().replace("\u0000", "");
                if (text != null && text.length() > LONGEST) throw Problem.invalid("Use at most 10,000 characters for one answer.");
                if (text != null && !text.isBlank()) kept.put(q.key(), new Answer(null, text));
            } else {
                var chosen = given.choices() == null ? List.<UUID>of() : q.choices().stream().map(Content.Choice::key).filter(given.choices()::contains).toList();
                if (q.kind().equals("ONE") && chosen.size() > 1) throw Problem.invalid("Choose one answer for “" + q.text() + "”.");
                if (!chosen.isEmpty()) kept.put(q.key(), new Answer(chosen, null));
            }
        }
        return kept;
    }

    /** @param seq grows with each save in the browser, so an older save that arrives late does not undo a newer one */
    Kept keep(Who who, UUID id, Map<UUID, Answer> answers, long seq) {
        var a = lockMine(who, id);
        if (!a.state().equals("OPEN")) return new Kept(false, a.seq(), 0L);
        if (over(a, GRACE_SECONDS)) {
            finish(a, true);
            return new Kept(false, a.seq(), 0L);
        }
        if (seq > a.seq()) db.execute("UPDATE learning.attempt SET answers = ?::jsonb, answers_seq = ? WHERE id = ?::uuid", json.writeValueAsString(clean(a, answers)), seq, id);
        return new Kept(true, Math.max(seq, a.seq()), secondsLeft(a));
    }

    /** Safe to repeat: only the first one counts, and every later one gets the same result. After the time, what was saved in time counts. */
    Result submit(Who who, UUID id, Map<UUID, Answer> answers, long seq) {
        var a = lockMine(who, id);
        if (a.state().equals("OPEN")) {
            boolean late = over(a, GRACE_SECONDS);
            if (!late && seq >= a.seq() && answers != null) {
                db.execute("UPDATE learning.attempt SET answers = ?::jsonb, answers_seq = ? WHERE id = ?::uuid", json.writeValueAsString(clean(a, answers)), seq, id);
                a = read(id, true);
            }
            finish(a, late);
            a = read(id, false);
        }
        return result(a, showing(a, progress.mine(who, a.enrolment())));
    }

    // ---- marking

    private static String plain(String text) { return text.strip().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT); }

    /** All the points or none: for several choices exactly the right ones have to be chosen. */
    private static boolean right(Question q, Answer mine) {
        if (mine == null) return false;
        if (q.kind().equals("SHORT")) return mine.text() != null && q.accepted().stream().anyMatch(a -> plain(a).equals(plain(mine.text())));
        var right = q.choices().stream().filter(Content.Choice::correct).map(Content.Choice::key).collect(java.util.stream.Collectors.toSet());
        return mine.choices() != null && right.equals(new HashSet<>(mine.choices()));
    }

    /** Needs the locks of the enrolment and the attempt. */
    private void finish(Attempt a, boolean late) {
        var marks = new LinkedHashMap<UUID, Mark>();
        boolean waits = false;
        for (var q : a.questions()) {
            var mine = a.answers().get(q.key());
            if (q.kind().equals("OPEN") && mine != null) waits = true;
            else marks.put(q.key(), new Mark(right(q, mine) ? q.points() : BigDecimal.ZERO, null));
        }
        if (waits) {
            db.execute("UPDATE learning.attempt SET state = 'WAITING', submitted_at = CASE WHEN ? THEN ends_at ELSE now() END, late = ?, marks = ?::jsonb WHERE id = ?::uuid", late, late, json.writeValueAsString(marks), a.id());
            history.add(ATTEMPT, a.id(), late ? "ended by the time limit" : "submitted");
            var e = progress.get(a.enrolment());
            messages.trainer(e, e.learner() + " waits for marking: " + a.quiz(), ATTEMPT, a.id());
        } else settle(a, marks, late, true);
    }

    private void settle(Attempt a, Map<UUID, Mark> marks, boolean late, boolean submitting) {
        var points = marks.values().stream().map(Mark::points).reduce(BigDecimal.ZERO, BigDecimal::add);
        // Compared without dividing, so rounding never makes somebody pass or fail.
        boolean passed = points.multiply(Content.HUNDRED).compareTo(a.rules().pass().multiply(a.most())) >= 0;
        var score = points.multiply(Content.HUNDRED).divide(a.most(), 2, RoundingMode.DOWN);
        db.execute("UPDATE learning.attempt SET state = 'MARKED', submitted_at = coalesce(submitted_at, CASE WHEN ? THEN ends_at ELSE now() END), late = ?, marks = ?::jsonb, points = trim_scale(?::numeric), score = trim_scale(?::numeric), passed = ?, updated_at = now() WHERE id = ?::uuid",
                late, late, json.writeValueAsString(marks), points, score, passed, a.id());
        history.add(ATTEMPT, a.id(), (submitting ? late ? "ended by the time limit" : "submitted" : "marked") + ", " + Progress.plain(score) + "%");
        var e = progress.get(a.enrolment());
        // Somebody who was stopped or has finished keeps the result, and nothing else changes.
        if (!e.active()) return;
        if (passed && courses.version(e.version()).content().lessons().stream().anyMatch(l -> l.key().equals(a.lesson()))) progress.done(e, a.lesson());
        else progress.recount(e.id());
    }

    /** Full details for the trainer. */
    record Marking(UUID id, UUID enrolment, UUID course, String learner, String courseName, Result result) {}

    Marking marking(UUID id) {
        access.see(ATTEMPT, id);
        var a = read(id, false);
        // The right answers of a quiz somebody is taking are nobody's business yet.
        if (a.state().equals("OPEN")) throw Problem.conflict("This attempt is not submitted yet.");
        var e = progress.get(a.enrolment());
        return new Marking(id, e.id(), e.course(), e.learner(), e.courseName(), result(a, "ANSWERS"));
    }

    void mark(UUID id, Map<UUID, Mark> given) {
        access.edit(ATTEMPT, id);
        progress.lock(read(id, false).enrolment());
        var a = read(id, true);
        if (!a.state().equals("WAITING")) throw Problem.conflict("This attempt is marked already.");
        var marks = new HashMap<>(a.marks());
        var problems = new LinkedHashMap<String, String>();
        for (var q : a.questions()) {
            if (marks.containsKey(q.key())) continue;
            var mark = given == null ? null : given.get(q.key());
            if (mark == null || mark.points() == null) problems.put(q.key().toString(), "Give points for this answer.");
            else if (mark.points().signum() < 0 || mark.points().compareTo(q.points()) > 0 || mark.points().stripTrailingZeros().scale() > 2) problems.put(q.key().toString(), "Enter between 0 and " + Progress.plain(q.points()) + ", with at most 2 digits after the point.");
            else marks.put(q.key(), new Mark(mark.points(), Content.text(mark.note(), 5000)));
        }
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        settle(a, marks, a.late(), false);
        messages.marked(progress.get(a.enrolment()), a.quiz(), read(id, false).passed(), null);
    }

    // ---- what a learner sees afterwards

    /** Right answers wait until they can no longer help with another attempt. */
    private String showing(Attempt a, Enrolment e) {
        if (!a.rules().show().equals("ANSWERS")) return a.rules().show();
        if (!e.active()) return "ANSWERS";
        var all = lines(e.id(), a.lesson());
        var lesson = courses.version(e.version()).content().lessons().stream().filter(l -> l.key().equals(a.lesson()) && l.quiz() != null).findFirst();
        var most = lesson.isEmpty() ? a.rules().attempts() : Progress.most(e, lesson.get());
        boolean over = all.stream().anyMatch(Line::passed) || (most != null && all.size() >= most && all.stream().allMatch(l -> l.state().equals("MARKED")));
        return over ? "ANSWERS" : "MARKS";
    }

    private static Result result(Attempt a, String show) {
        boolean answers = show.equals("ANSWERS");
        var questions = show.equals("SCORE") ? List.<Answered>of() : a.questions().stream().map(q -> {
            var mark = a.marks().get(q.key());
            return new Answered(q.key(), q.kind(), q.text(), q.points(), choices(q), a.answers().get(q.key()), mark == null ? null : mark.points(), mark == null ? null : mark.note(),
                    answers && !q.choices().isEmpty() ? q.choices().stream().filter(Content.Choice::correct).map(Content.Choice::key).toList() : null, answers && q.kind().equals("SHORT") ? q.accepted() : null, answers ? q.explanation() : null);
        }).toList();
        return new Result(a.id(), a.enrolment(), a.lesson(), a.quiz(), a.number(), a.state(), a.passed(), a.late(), a.points(), a.most(), a.score(), a.rules().pass(), a.submittedAt(), questions);
    }

    // ---- time

    void close(UUID id) {
        var found = db.fetchOne("SELECT enrolment_id FROM learning.attempt WHERE id = ?::uuid AND state = 'OPEN'", id);
        if (found == null) return;
        progress.lock(found.get(0, UUID.class));
        var a = read(id, true);
        if (a.state().equals("OPEN") && over(a, GRACE_SECONDS)) finish(a, true);
    }

    List<UUID> overdue() { return db.fetch("SELECT id FROM learning.attempt WHERE state = 'OPEN' AND ends_at < now() - make_interval(secs => ?) ORDER BY ends_at", GRACE_SECONDS).getValues(0, UUID.class); }

    @Component
    static class CloseJob implements Jobs.Handler<Close> {
        private final Quizzes quizzes;
        private final TransactionTemplate transaction;
        CloseJob(Quizzes quizzes, TransactionTemplate transaction) { this.quizzes = quizzes; this.transaction = transaction; }
        @Override public String kind() { return CLOSE; }
        @Override public Class<Close> payloadType() { return Close.class; }
        @Override public void run(Close ask) { transaction.executeWithoutResult(s -> quizzes.close(ask.attempt())); }
    }
}
