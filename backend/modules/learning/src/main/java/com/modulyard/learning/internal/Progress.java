package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.ENROLMENT;

import com.modulyard.learning.internal.Content.Lesson;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** How far somebody is, what is still missing, and the moment a course is finished. Everything that counts goes through {@link #recount}. */
@Component
class Progress {

    /** Whose learning it is: somebody who signs in, or a contact with a private link. Exactly one is filled in. */
    record Who(UUID user, UUID contact) {}
    record Enrolment(UUID id, UUID course, String courseName, UUID version, Who who, String learner, String state, LocalDate due, UUID last, UUID owner, int progress, BigDecimal score, LocalDate completedOn, Map<UUID, Integer> extra) {
        boolean active() { return state.equals("ACTIVE"); }
    }
    /** @param state DONE, OPEN or LOCKED; @param note what is still needed, or null when it is done or not required */
    record Step(UUID key, String kind, String title, boolean required, Integer minutes, String state, String note, String locked) {}
    record Part(String title, List<Step> lessons) {}
    /** @param missing exactly what is still needed to finish, in the order of the course */
    record Standing(List<Part> parts, List<String> missing, List<String> needs) {
        Step step(UUID lesson) { return parts.stream().flatMap(p -> p.lessons().stream()).filter(s -> s.key().equals(lesson)).findFirst().orElseThrow(Problem::notFound); }
    }

    private static final TypeReference<Map<UUID, Integer>> EXTRA = new TypeReference<>() {};
    private static final String SELECT = """
            SELECT e.id, e.course_id, c.name, e.version_id, e.user_id, e.contact_id, e.learner, e.state, e.due_on, e.last_lesson, e.owner_id, e.progress, e.score, e.completed_on, e.extra
              FROM learning.enrolment e JOIN learning.course c ON c.id = e.course_id WHERE e.archived_at IS NULL AND\s""";

    private final DSLContext db;
    private final JsonMapper json;
    private final Courses courses;
    private final Company.Current companies;
    private final Certificates certificates;
    private final Messages messages;
    private final ObjectProvider<Records> records;

    private final Badges badges;

    private final SkillGaps skills;

    Progress(DSLContext db, JsonMapper json, Courses courses, Company.Current companies, Certificates certificates, Messages messages, ObjectProvider<Records> records, Badges badges, SkillGaps skills) {
        this.skills = skills;
        this.badges = badges;
        this.db = db;
        this.json = json;
        this.courses = courses;
        this.companies = companies;
        this.certificates = certificates;
        this.messages = messages;
        this.records = records;
    }

    // ---- finding

    private Enrolment read(org.jooq.Record r) {
        return new Enrolment(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, UUID.class), new Who(r.get(4, UUID.class), r.get(5, UUID.class)), r.get(6, String.class), r.get(7, String.class), r.get(8, LocalDate.class),
                r.get(9, UUID.class), r.get(10, UUID.class), r.get(11, Integer.class), r.get(12, BigDecimal.class), r.get(13, LocalDate.class), json.readValue(r.get(14, JSONB.class).data(), EXTRA));
    }

    private Enrolment one(String where, String lock, Object... values) {
        var row = db.fetchOne(SELECT + where + lock, values);
        if (row == null) throw Problem.notFound();
        return read(row);
    }

    Enrolment get(UUID id) { return one("e.id = ?::uuid", "", id); }
    /** Everything that changes somebody's learning locks the enrolment first, so two clicks never work at the same time. */
    Enrolment lock(UUID id) { return one("e.id = ?::uuid", " FOR UPDATE OF e", id); }

    private static final String MINE = "e.user_id IS NOT DISTINCT FROM ?::uuid AND e.contact_id IS NOT DISTINCT FROM ?::uuid";
    List<Enrolment> of(Who who) {
        return db.fetch(SELECT + MINE + """
                 AND (e.how <> 'REQUIRED' OR e.state <> 'ACTIVE' OR EXISTS (
                     SELECT 1 FROM learning.requirement_person p WHERE p.enrolment_id = e.id AND p.exempt_on IS NULL))
                 ORDER BY (e.state = 'ACTIVE') DESC, e.due_on NULLS LAST, e.created_at DESC, e.id
                """, who.user(), who.contact()).map(this::read);
    }
    /** Stops with "not found" when it is somebody else's. */
    Enrolment mine(Who who, UUID id) { return one("e.id = ?::uuid AND " + MINE, "", id, who.user(), who.contact()); }
    Enrolment lockMine(Who who, UUID id) { return one("e.id = ?::uuid AND " + MINE, " FOR UPDATE OF e", id, who.user(), who.contact()); }

    // ---- where somebody stands

    private Set<UUID> done(UUID enrolment) { return new HashSet<>(db.fetch("SELECT lesson FROM learning.lesson_done WHERE enrolment_id = ?::uuid", enrolment).getValues(0, UUID.class)); }

    /** The courses that have to be finished first and are not. Finishing any version of them counts, also long ago. */
    private List<String> needs(Enrolment e, List<UUID> needs) {
        if (needs.isEmpty()) return List.of();
        return db.fetch("SELECT c.name FROM learning.course c WHERE c.id = ANY(?::uuid[]) AND NOT EXISTS (SELECT 1 FROM learning.enrolment e WHERE e.course_id = c.id AND e.state = 'DONE' AND " + MINE + ") ORDER BY c.name",
                needs.toArray(UUID[]::new), e.who().user(), e.who().contact()).getValues(0, String.class);
    }

    Standing standing(Enrolment e) { return standing(e, courses.version(e.version())); }

    Standing standing(Enrolment e, Courses.Version version) {
        var done = done(e.id());
        var needs = needs(e, version.needs());
        var notes = new Notes(e);
        var missing = new ArrayList<String>();
        for (var need : needs) missing.add("Finish the course “" + need + "” first");
        var parts = new ArrayList<Part>();
        String before = null;
        for (var s : version.content().sections()) {
            var steps = new ArrayList<Step>();
            for (var l : s.lessons()) {
                boolean finished = done.contains(l.key());
                var locked = finished ? null : !needs.isEmpty() ? "Finish “" + needs.getFirst() + "” first." : before != null ? "Finish “" + before + "” first." : null;
                var note = finished ? null : notes.of(l);
                if (l.required() && !finished) missing.add(note);
                steps.add(new Step(l.key(), l.kind(), l.title(), l.required(), l.minutes(), finished ? "DONE" : locked == null ? "OPEN" : "LOCKED", note, locked));
                if (version.content().inOrder() && l.required() && !finished && before == null) before = l.title();
            }
            parts.add(new Part(s.title(), steps));
        }
        return new Standing(parts, e.state().equals("DONE") ? List.of() : missing, needs);
    }

    /** Says exactly what one lesson still needs. */
    private final class Notes {
        private final Enrolment e;
        private final Map<UUID, org.jooq.Record> quizzes = new HashMap<>(), tasks = new HashMap<>(), dates = new HashMap<>(), practice = new HashMap<>();

        Notes(Enrolment e) {
            this.e = e;
            db.fetch("SELECT lesson, count(*)::int, max(score), bool_or(state = 'OPEN'), bool_or(state = 'WAITING') FROM learning.attempt WHERE enrolment_id = ?::uuid GROUP BY lesson", e.id()).forEach(r -> quizzes.put(r.get(0, UUID.class), r));
            db.fetch("SELECT DISTINCT ON (lesson) lesson, state, points, pass FROM learning.assignment WHERE enrolment_id = ?::uuid ORDER BY lesson, number DESC", e.id()).forEach(r -> tasks.put(r.get(0, UUID.class), r));
            db.fetch("SELECT DISTINCT ON (lesson) lesson, note FROM learning.practice WHERE enrolment_id = ?::uuid ORDER BY lesson, id DESC", e.id()).forEach(r -> practice.put(r.get(0, UUID.class), r));
            // The next date somebody has a place on, or else the last one they missed.
            db.fetch("""
                    SELECT DISTINCT ON (s.lesson) s.lesson, p.state, s.date, s.starts FROM learning.session_place p JOIN learning.session s ON s.id = p.session_id
                     WHERE p.enrolment_id = ?::uuid AND s.state = 'PLANNED' AND p.state <> 'CAME' ORDER BY s.lesson, (p.state = 'BOOKED') DESC, s.starts_at DESC""", e.id()).forEach(r -> dates.put(r.get(0, UUID.class), r));
        }

        String of(Lesson l) {
            var title = "“" + l.title() + "”";
            return switch (l.kind()) {
                case "QUIZ" -> quiz(l, title);
                case "ASSIGNMENT" -> {
                    var t = tasks.get(l.key());
                    yield t == null ? "Hand in the assignment " + title : t.get(1).equals("WAITING") ? "The assignment " + title + " waits for marking"
                            : "Hand in the assignment " + title + " again: it got " + plain(t.get(2, BigDecimal.class)) + " points, and " + plain(t.get(3, BigDecimal.class)) + " are needed";
                }
                case "PRACTICE" -> {
                    var p = practice.get(l.key());
                    yield p == null ? "Show your supervisor " + title + ", and ask them to sign" : "Show your supervisor " + title + " again: " + p.get(1);
                }
                case "PACKAGE" -> "Finish " + title;
                case "SESSION" -> {
                    var d = dates.get(l.key());
                    yield d == null ? "Attend the session " + title + ": choose a date" : d.get(1).equals("BOOKED") ? "Attend the session " + title + " on " + companies.get().date(d.get(2, LocalDate.class)) + ", " + d.get(3)
                            : "Attend the session " + title + ": you missed it on " + companies.get().date(d.get(2, LocalDate.class)) + ", so choose another date";
                }
                default -> "Read the lesson " + title;
            };
        }

        private String quiz(Lesson l, String title) {
            var q = quizzes.get(l.key());
            var needed = plain(l.quiz().pass()) + "% is needed";
            if (q == null) return "Pass the quiz " + title + ": " + needed;
            if (q.get(3, Boolean.class)) return "Finish the quiz " + title + " that you started";
            if (q.get(4, Boolean.class)) return "The quiz " + title + " waits for marking";
            var most = most(e, l);
            int left = most == null ? 1 : most - q.get(1, Integer.class);
            return "Pass the quiz " + title + ": your best score is " + plain(q.get(2, BigDecimal.class)) + "%, and " + needed + (most == null ? "" : left <= 0 ? ". No attempts are left, so ask your trainer" : left == 1 ? ". 1 attempt is left" : ". " + left + " attempts are left");
        }
    }

    Content content(Enrolment e) { return courses.version(e.version()).content(); }

    static String plain(BigDecimal n) { return n == null ? "0" : n.signum() == 0 ? "0" : n.stripTrailingZeros().toPlainString(); }

    /** The attempts somebody may use, with those a trainer gave them on top, or null for as many as they like. */
    static Integer most(Enrolment e, Lesson l) { return l.quiz().attempts() == null ? null : l.quiz().attempts() + e.extra().getOrDefault(l.key(), 0); }

    /** The lesson, when it may be opened now. */
    Lesson open(Enrolment e, UUID key) {
        var version = courses.version(e.version());
        var lesson = version.content().lesson(key);
        if (e.state().equals("STOPPED")) throw Problem.conflict("You no longer take this course. Ask your trainer if that is a mistake.");
        if (e.active()) {
            var locked = standing(e, version).step(key).locked();
            if (locked != null) throw Problem.conflict(locked);
        }
        return lesson;
    }

    // ---- moving on

    /** Needs the lock of the enrolment. */
    void done(Enrolment e, UUID lesson) {
        db.execute("INSERT INTO learning.lesson_done (company_id, enrolment_id, lesson) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), e.id(), lesson);
        recount(e.id());
    }

    void notDone(Enrolment e, UUID lesson) {
        db.execute("DELETE FROM learning.lesson_done WHERE enrolment_id = ?::uuid AND lesson = ?::uuid", e.id(), lesson);
        recount(e.id());
    }

    /** The only place where a course becomes finished, and so the only one that leads to a certificate. */
    void recount(UUID enrolment) {
        var e = lock(enrolment);
        if (!e.active()) return;
        var version = courses.version(e.version());
        var done = done(e.id());
        var required = version.content().lessons().stream().filter(Lesson::required).toList();
        long ready = required.stream().filter(l -> done.contains(l.key())).count();
        var score = db.fetchSingle("SELECT trim_scale(round(avg(best), 2)) FROM (SELECT max(score) AS best FROM learning.attempt WHERE enrolment_id = ?::uuid AND state = 'MARKED' AND lesson = ANY(?::uuid[]) GROUP BY lesson) q", e.id(),
                version.content().lessons().stream().map(Lesson::key).toArray(UUID[]::new)).get(0, BigDecimal.class);
        db.execute("UPDATE learning.enrolment SET progress = ?, score = ? WHERE id = ?::uuid", required.isEmpty() ? 0 : (int) (100 * ready / required.size()), score, e.id());
        if (required.isEmpty() || ready < required.size() || !needs(e, version.needs()).isEmpty()) return;

        var today = companies.get().today();
        records.getObject().set(ENROLMENT, e.id(), new LinkedHashMap<>(Map.of("state", "DONE", "completedOn", today)), "finished the course");
        db.execute("UPDATE learning.enrolment SET completed_at = now() WHERE id = ?::uuid", e.id());
        if (version.content().certificate()) certificates.issue(get(e.id()), version.content().validMonths(), today);
        badges.give(e.who(), today);
        skills.finished(e.course(), e.courseName(), e.who().user(), today);
        messages.finished(get(e.id()), version.content().certificate());
        // Another course may have waited only for this one.
        for (var other : db.fetch("SELECT e.id FROM learning.enrolment e JOIN learning.course_version v ON v.id = e.version_id WHERE e.state = 'ACTIVE' AND e.archived_at IS NULL AND ?::uuid = ANY(v.needs) AND " + MINE + " ORDER BY e.id", e.course(), e.who().user(), e.who().contact()).getValues(0, UUID.class)) recount(other);
    }

    OffsetDateTime now() { return db.fetchSingle("SELECT now()").get(0, OffsetDateTime.class); }
}
