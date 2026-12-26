package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.ASSIGNMENT;

import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Work that learners hand in, and what the trainer says about it. */
@Component
class Assignments {

    record FileLine(UUID id, String name, long size) {}
    record Work(UUID id, UUID enrolment, UUID lesson, String task, int number, String state, String answer, List<FileLine> files, BigDecimal most, BigDecimal pass, BigDecimal points, String feedback, OffsetDateTime handedInAt, OffsetDateTime markedAt) {}
    record Marking(UUID course, String learner, String courseName, List<Content.Block> blocks, List<Work> works) {}

    private static final int MOST_FILES = 5;

    private final DSLContext db;
    private final Progress progress;
    private final Courses courses;
    private final Messages messages;
    private final History history;
    private final Access access;
    private final ObjectProvider<Records> records;

    Assignments(DSLContext db, Progress progress, Courses courses, Messages messages, History history, Access access, ObjectProvider<Records> records) {
        this.db = db;
        this.progress = progress;
        this.courses = courses;
        this.messages = messages;
        this.history = history;
        this.access = access;
        this.records = records;
    }

    List<Work> of(UUID enrolment, UUID lesson) {
        var files = new HashMap<UUID, FileLine>();
        db.fetch("SELECT id, name, size FROM learning.file WHERE enrolment_id = ?::uuid AND ready", enrolment).forEach(r -> files.put(r.get(0, UUID.class), new FileLine(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Long.class))));
        return db.fetch("SELECT id, enrolment_id, lesson, task, number, state, answer, files, most, pass, points, feedback, handed_in_at, marked_at FROM learning.assignment WHERE enrolment_id = ?::uuid AND lesson = ?::uuid ORDER BY number DESC", enrolment, lesson)
                .map(r -> new Work(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, String.class), java.util.Arrays.stream(r.get(7, UUID[].class)).map(files::get).filter(java.util.Objects::nonNull).toList(),
                        r.get(8, BigDecimal.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), r.get(11, String.class), r.get(12, OffsetDateTime.class), r.get(13, OffsetDateTime.class)));
    }

    /** A second click finds the first one waiting, and changes nothing. */
    void handIn(Who who, UUID enrolment, UUID key, String text, List<UUID> files) {
        var e = progress.lockMine(who, enrolment);
        var lesson = progress.open(e, key);
        if (lesson.task() == null) throw Problem.notFound();
        var before = of(enrolment, key);
        if (!before.isEmpty() && before.getFirst().state().equals("WAITING")) return;
        if (!e.active() || before.stream().anyMatch(w -> w.state().equals("PASSED"))) throw Problem.conflict("This is finished, so you cannot hand in more.");
        var chosen = files == null ? List.<UUID>of() : files.stream().distinct().toList();
        if (text != null && text.length() > 50_000) throw Problem.invalidField("text", "Use at most 50,000 characters, or hand in a file.");
        var answer = Content.text(text, 50_000);
        if (!lesson.task().files() && !chosen.isEmpty()) throw Problem.invalid("This assignment takes no files.");
        if (answer == null && chosen.isEmpty()) throw Problem.invalidField("text", lesson.task().files() ? "Write something or add a file." : "Write your answer.");
        if (chosen.size() > MOST_FILES) throw Problem.invalidField("files", "Hand in at most " + MOST_FILES + " files.");
        if (db.fetch("SELECT id FROM learning.file WHERE enrolment_id = ?::uuid AND ready AND id = ANY(?::uuid[])", enrolment, chosen.toArray(UUID[]::new)).size() != chosen.size()) throw Problem.invalidField("files", "A file did not arrive. Add it again.");
        var id = db.fetchSingle("""
                INSERT INTO learning.assignment (company_id, name, enrolment_id, course_id, lesson, task, number, answer, files, most, pass, owner_id)
                VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?::uuid[], ?, ?, ?::uuid) RETURNING id""", Actor.current().requireCompany(), e.learner() + ", " + lesson.title(), e.id(), e.course(), key, lesson.title(), before.size() + 1, answer, chosen.toArray(UUID[]::new),
                lesson.task().most(), lesson.task().pass(), e.owner()).get(0, UUID.class);
        history.add(ASSIGNMENT, id, "handed in");
        messages.trainer(e, e.learner() + " handed in: " + lesson.title(), ASSIGNMENT, id);
    }

    private UUID[] place(UUID id) {
        var row = db.fetchSingle("SELECT enrolment_id, lesson FROM learning.assignment WHERE id = ?::uuid", id);
        return new UUID[] {row.get(0, UUID.class), row.get(1, UUID.class)};
    }

    Marking marking(UUID id) {
        access.see(ASSIGNMENT, id);
        var place = place(id);
        var e = progress.get(place[0]);
        var blocks = courses.version(e.version()).content().lessons().stream().filter(l -> l.key().equals(place[1])).findFirst().map(Content.Lesson::blocks).orElse(List.of());
        return new Marking(e.course(), e.learner(), e.courseName(), blocks, of(e.id(), place[1]));
    }

    void mark(UUID id, BigDecimal points, String feedback) {
        access.edit(ASSIGNMENT, id);
        var place = place(id);
        var e = progress.lock(place[0]);
        var work = of(e.id(), place[1]).stream().filter(w -> w.id().equals(id)).findFirst().orElseThrow(Problem::notFound);
        if (!work.state().equals("WAITING")) throw Problem.conflict("This is marked already.");
        if (points == null || points.signum() < 0 || points.compareTo(work.most()) > 0 || points.stripTrailingZeros().scale() > 2) throw Problem.invalidField("points", "Enter between 0 and " + Progress.plain(work.most()) + ", with at most 2 digits after the point.");
        boolean passed = points.compareTo(work.pass()) >= 0;
        var said = Content.text(feedback, 20_000);
        if (!passed && said == null) throw Problem.invalidField("feedback", "Say what should be better, as this does not pass.");
        var values = new HashMap<String, Object>(java.util.Map.of("state", passed ? "PASSED" : "AGAIN", "points", points, "markedAt", OffsetDateTime.now()));
        values.put("feedback", said);
        values.put("markedById", Actor.current().userId());
        records.getObject().set(ASSIGNMENT, id, values, "marked");
        if (passed && e.active() && new HashSet<>(courses.version(e.version()).content().lessons().stream().map(Content.Lesson::key).toList()).contains(place[1])) progress.done(e, place[1]);
        messages.marked(e, work.task(), passed, said);
    }
}
