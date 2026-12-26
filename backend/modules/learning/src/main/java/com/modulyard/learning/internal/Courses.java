package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.BANK;
import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.internal.Content.line;
import static com.modulyard.learning.internal.Content.text;

import com.modulyard.learning.internal.Content.Choice;
import com.modulyard.learning.internal.Content.Issue;
import com.modulyard.learning.internal.Content.Pool;
import com.modulyard.learning.internal.Content.Question;
import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Courses and question banks: the rules for their records, the draft that trainers work on, and the versions that learners follow. */
@Component
class Courses {

    record Version(UUID id, UUID course, int number, Content content, List<UUID> needs) {}
    record VersionLine(int number, OffsetDateTime publishedAt, String person, String note, int learning, int done) {}
    record Editor(UUID id, String name, String state, int saved, boolean changed, boolean canEdit, Content content, List<Issue> issues, List<VersionLine> versions, Map<UUID, String> banks, Map<UUID, String> files) {}
    record Saved(int saved, boolean changed, Content content, List<Issue> issues) {}

    private static final TypeReference<Map<UUID, List<Pool>>> POOLS = new TypeReference<>() {};

    private final DSLContext db;
    private final JsonMapper json;
    private final History history;
    private final Access access;
    private final ObjectProvider<Records> records;

    Courses(DSLContext db, JsonMapper json, History history, Access access, ObjectProvider<Records> records) {
        this.db = db;
        this.json = json;
        this.history = history;
        this.access = access;
        this.records = records;
    }

    // ---- rules of the records

    void check(Draft d) {
        if (d.get("laterWeeks") instanceof Integer weeks && (weeks < 1 || weeks > 52)) d.problem("laterWeeks", "Enter 1 to 52 weeks.");
        if (d.get("daysToFinish") instanceof Integer n && (n < 1 || n > 3650)) d.problem("daysToFinish", "Enter between 1 and 3650 days.");
        var seen = new HashSet<Object>();
        var needs = d.lines("needs");
        for (int i = 0; i < needs.size(); i++) {
            if (!(needs.get(i).get("courseId") instanceof UUID other)) continue;
            if (!seen.add(other)) d.problem("needs." + i + ".courseId", "This is here twice.");
            else if (!d.isNew() && leadsTo(other, d.before().id())) d.problem("needs." + i + ".courseId", other.equals(d.before().id()) ? "A course cannot need itself." : "That course needs this one first, so nobody could start either.");
        }
    }

    private boolean leadsTo(UUID from, UUID to) {
        return db.fetchOne("""
                WITH RECURSIVE before (id) AS (SELECT ?::uuid UNION SELECT n.course_id FROM learning.course_need n JOIN before b ON b.id = n.parent_id)
                SELECT 1 FROM before WHERE id = ?::uuid""", from, to) != null;
    }

    /** What belongs to a course has the course's trainer, so "only my own" means the same everywhere. */
    void saved(Rec course) {
        db.execute("INSERT INTO learning.course_draft (company_id, course_id, content) VALUES (?::uuid, ?::uuid, ?::jsonb) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), course.id(), json.writeValueAsString(Content.EMPTY));
        for (var table : List.of("enrolment", "attempt", "assignment", "session", "certificate"))
            db.execute("UPDATE learning." + table + " SET owner_id = ?::uuid WHERE course_id = ?::uuid AND owner_id IS DISTINCT FROM ?::uuid", course.link("ownerId"), course.id(), course.link("ownerId"));
    }

    void archive(Rec course) {
        int learning = db.fetchSingle("SELECT count(*)::int FROM learning.enrolment WHERE course_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", course.id()).get(0, Integer.class);
        if (learning > 0) throw Problem.conflict((learning == 1 ? "Somebody is" : learning + " people are") + " still learning in this course. Stop them first, or close the course for new learners and let them finish.");
    }

    void close(Rec course) { records.getObject().set(COURSE, course.id(), Map.of("state", "CLOSED"), "closed for new learners"); }
    void open(Rec course) { records.getObject().set(COURSE, course.id(), Map.of("state", "LIVE"), "opened for new learners"); }

    void checkQuestion(Draft d) {
        if (d.get("bankId") != null) {
            // Checked with the person's own rights, so a trainer cannot add to somebody else's bank.
            try {
                d.set("ownerId", records.getObject().get(BANK, d.link("bankId")).link("ownerId"));
            } catch (Problem no) {
                d.problem("bankId", "Choose a question bank that you can use.");
            }
        }
        d.setIfEmpty("points", BigDecimal.ONE);
        var points = d.number("points");
        if (points.signum() <= 0 || points.compareTo(BigDecimal.valueOf(1000)) > 0 || points.stripTrailingZeros().scale() > 2) d.problem("points", "Enter more than 0 and at most 1000, with at most 2 digits after the point.");
        var kind = String.valueOf(d.text("kind"));
        var choices = d.lines("choices");
        long right = choices.stream().filter(c -> Boolean.TRUE.equals(c.get("correct"))).count();
        if (kind.equals("ONE") || kind.equals("MANY")) {
            if (choices.size() < 2) d.problem("choices", "Add at least two choices.");
            else if (kind.equals("ONE") && right != 1) d.problem("choices", "Mark exactly one choice as right.");
            else if (right == 0) d.problem("choices", "Mark every choice that is right.");
            if (choices.size() > 20) d.problem("choices", "Use at most 20 choices.");
            d.set("accepted", null);
        } else {
            if (!choices.isEmpty()) d.problem("choices", "Only questions with choices have these. Remove them, or choose another kind.");
            if (kind.equals("SHORT") && accepted(d.text("accepted")).isEmpty()) d.problem("accepted", "Write at least one answer that is right, each on its own line.");
            if (kind.equals("OPEN")) d.set("accepted", null);
        }
    }

    void bankSaved(Rec bank) { db.execute("UPDATE learning.question SET owner_id = ?::uuid WHERE bank_id = ?::uuid AND owner_id IS DISTINCT FROM ?::uuid", bank.link("ownerId"), bank.id(), bank.link("ownerId")); }

    private static List<String> accepted(String typed) { return typed == null ? List.of() : typed.lines().map(String::strip).filter(l -> !l.isEmpty()).toList(); }

    // ---- the draft

    Editor editor(UUID course) {
        var c = records.getObject().get(COURSE, course);
        var draft = db.fetchSingle("SELECT content, saved FROM learning.course_draft WHERE course_id = ?::uuid", course);
        var content = content(draft.get(0, JSONB.class));
        var banks = new HashMap<UUID, String>();
        db.fetch("SELECT id, name FROM learning.bank WHERE id = ANY(?::uuid[])", (Object) banksOf(content)).forEach(r -> banks.put(r.get(0, UUID.class), r.get(1, String.class)));
        var files = new HashMap<UUID, String>();
        db.fetch("SELECT id, name FROM learning.file WHERE course_id = ?::uuid AND ready", course).forEach(r -> files.put(r.get(0, UUID.class), r.get(1, String.class)));
        return new Editor(course, c.text("name"), c.text("state"), draft.get(1, Integer.class), changed(course, content), !c.archived() && access.may(COURSE, course, ".edit"), content, issues(content), versions(course), banks, files);
    }

    private static UUID[] banksOf(Content content) { return content.lessons().stream().filter(l -> l.quiz() != null).flatMap(l -> l.quiz().draws().stream()).map(Content.Draw::bank).filter(java.util.Objects::nonNull).toArray(UUID[]::new); }

    List<VersionLine> versions(UUID course) {
        return db.fetch("""
                SELECT v.number, v.published_at, u.name, v.note, count(e.id) FILTER (WHERE e.state = 'ACTIVE')::int, count(e.id) FILTER (WHERE e.state = 'DONE')::int
                  FROM learning.course_version v LEFT JOIN platform.app_user u ON u.id = v.published_by LEFT JOIN learning.enrolment e ON e.version_id = v.id AND e.archived_at IS NULL
                 WHERE v.course_id = ?::uuid GROUP BY v.id, u.name ORDER BY v.number DESC""", course)
                .map(r -> new VersionLine(r.get(0, Integer.class), r.get(1, OffsetDateTime.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, Integer.class)));
    }

    private Content content(JSONB data) { return json.readValue(data.data(), Content.class); }

    /** Whether learners do not see something yet. New questions in a bank count only when the course is published again too. */
    private boolean changed(UUID course, Content draft) {
        var live = newest(course);
        return live == null || !json.valueToTree(live.content()).equals(json.valueToTree(draft)) || !live.needs().equals(needs(course));
    }

    private List<UUID> needs(UUID course) { return db.fetch("SELECT course_id FROM learning.course_need WHERE parent_id = ?::uuid ORDER BY position", course).getValues(0, UUID.class); }

    /** @param saved what the person started from, so two trainers never overwrite each other */
    Saved save(UUID course, int saved, Content sent) {
        access.edit(COURSE, course);
        var now = db.fetchSingle("SELECT saved FROM learning.course_draft WHERE course_id = ?::uuid FOR UPDATE", course).get(0, Integer.class);
        if (now != saved) throw Problem.conflict("Somebody else changed this course meanwhile. Open it again to see their changes.");
        var content = Content.clean(sent);
        var known = new HashSet<>(db.fetch("SELECT id FROM learning.file WHERE course_id = ?::uuid AND ready", course).getValues(0, UUID.class));
        if (!known.containsAll(content.files())) throw Problem.invalid("A file in this course is not there any more. Choose it again.");
        db.execute("UPDATE learning.course_draft SET content = ?::jsonb, saved = saved + 1, saved_at = now() WHERE course_id = ?::uuid", json.writeValueAsString(content), course);
        history.add(COURSE, course, "content changed");
        return new Saved(now + 1, changed(course, content), content, issues(content));
    }

    /** What is wrong with a draft, in the order of the lessons. */
    List<Issue> issues(Content c) {
        var found = new ArrayList<Issue>();
        if (c.lessons().isEmpty()) return List.of(new Issue(true, "Add at least one lesson.", null));
        if (c.lessons().stream().noneMatch(Content.Lesson::required)) found.add(new Issue(true, "Make at least one lesson required, or nobody could finish the course.", null));
        for (int i = 0; i < c.sections().size(); i++) {
            var s = c.sections().get(i);
            if (s.title() == null) found.add(new Issue(true, "Section " + (i + 1) + " has no title.", null));
            if (s.lessons().isEmpty()) found.add(new Issue(false, "Section " + (s.title() == null ? i + 1 : "“" + s.title() + "”") + " has no lessons.", null));
            for (var l : s.lessons()) lesson(l, found);
        }
        return found;
    }

    private void lesson(Content.Lesson l, List<Issue> found) {
        var name = l.title() == null ? "A lesson without a title" : "“" + l.title() + "”";
        if (l.title() == null) found.add(new Issue(true, "A lesson has no title.", l.key()));
        if (l.kind().equals("PAGE") && l.blocks().isEmpty()) found.add(new Issue(true, name + " is empty.", l.key()));
        if (l.kind().equals("PRACTICE") && l.blocks().isEmpty()) found.add(new Issue(true, name + " does not say what to show.", l.key()));
        if (l.kind().equals("ASSIGNMENT") && l.blocks().isEmpty()) found.add(new Issue(true, name + " does not say what to do.", l.key()));
        if (l.kind().equals("PACKAGE") && l.blocks().stream().noneMatch(b -> b.type().equals("PACKAGE") && b.file() != null)) found.add(new Issue(true, name + " has no course package yet.", l.key()));
        for (var b : l.blocks()) {
            var wrong = switch (b.type()) {
                case "TEXT" -> b.text() == null ? "has an empty text" : null;
                case "LINK" -> !Content.isLink(b.url()) ? "has a link without a complete address, such as https://example.com" : null;
                default -> b.file() == null ? "has a " + b.type().toLowerCase(java.util.Locale.ROOT) + " block without a file" : null;
            };
            if (wrong != null) found.add(new Issue(true, name + " " + wrong + ".", l.key()));
            else if (b.type().equals("VIDEO") && b.captions() == null) found.add(new Issue(false, name + " has a video without captions, for people who cannot hear it.", l.key()));
            else if (b.type().equals("PICTURE") && b.text() == null) found.add(new Issue(false, name + " has a picture without a description, for people who cannot see it.", l.key()));
        }
        if (l.quiz() == null) return;
        if (l.quiz().draws().isEmpty()) found.add(new Issue(true, name + " has no questions. Choose a question bank.", l.key()));
        var banks = new HashSet<UUID>();
        for (var d : l.quiz().draws()) {
            if (d.bank() == null) found.add(new Issue(true, name + " has a place for a question bank that is not chosen yet.", l.key()));
            else if (!banks.add(d.bank())) found.add(new Issue(true, name + " uses the same question bank twice.", l.key()));
            else {
                int size = db.fetchSingle("SELECT count(*)::int FROM learning.question q JOIN learning.bank b ON b.id = q.bank_id WHERE q.bank_id = ?::uuid AND q.archived_at IS NULL AND b.archived_at IS NULL", d.bank()).get(0, Integer.class);
                if (size == 0 || (d.count() != null && d.count() > size)) found.add(new Issue(true, name + " asks " + (d.count() == null ? "all questions" : d.count() + (d.count() == 1 ? " question" : " questions")) + " from a bank that has " + (size == 0 ? "none" : "only " + size) + ".", l.key()));
            }
        }
    }

    // ---- versions

    /** Copies the draft and today's questions into a new version. Nobody who is already learning is moved by this. */
    int publish(UUID course, int saved, String note) {
        access.edit(COURSE, course);
        var c = records.getObject().lock(COURSE, course);
        var draft = db.fetchSingle("SELECT content, saved FROM learning.course_draft WHERE course_id = ?::uuid FOR UPDATE", course);
        if (draft.get(1, Integer.class) != saved) throw Problem.conflict("Somebody else changed this course meanwhile. Open it again to see their changes.");
        var content = content(draft.get(0, JSONB.class));
        var stop = issues(content).stream().filter(Issue::stop).toList();
        if (!stop.isEmpty()) throw Problem.invalid(stop.getFirst().text() + (stop.size() > 1 ? " There " + (stop.size() == 2 ? "is 1 more thing" : "are " + (stop.size() - 1) + " more things") + " to fix." : ""));
        var pools = new LinkedHashMap<UUID, List<Pool>>();
        for (var l : content.lessons()) if (l.quiz() != null) pools.put(l.key(), l.quiz().draws().stream().map(d -> new Pool(d.count(), questions(d.bank()))).toList());
        int number = c.get("liveNumber") == null ? 1 : (Integer) c.get("liveNumber") + 1;
        db.execute("INSERT INTO learning.course_version (company_id, course_id, number, content, questions, needs, note, published_by) VALUES (?::uuid, ?::uuid, ?, ?::jsonb, ?::jsonb, ?::uuid[], ?, ?::uuid)",
                Actor.current().requireCompany(), course, number, json.writeValueAsString(content), json.writeValueAsString(pools), needs(course).toArray(UUID[]::new), text(note, 1000), Actor.current().userId());
        records.getObject().set(COURSE, course, Map.of("liveNumber", number, "state", c.is("state", "CLOSED") ? "CLOSED" : "LIVE"), "published version " + number);
        return number;
    }

    private List<Question> questions(UUID bank) {
        var choices = new HashMap<UUID, List<Choice>>();
        db.fetch("SELECT c.parent_id, c.id, c.choice, c.correct FROM learning.question_choice c JOIN learning.question q ON q.id = c.parent_id WHERE q.bank_id = ?::uuid ORDER BY c.parent_id, c.position", bank)
                .forEach(r -> choices.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(new Choice(r.get(1, UUID.class), r.get(2, String.class), r.get(3, Boolean.class))));
        return db.fetch("SELECT id, kind, name, points, accepted, explanation FROM learning.question WHERE bank_id = ?::uuid AND archived_at IS NULL ORDER BY created_at, id", bank)
                .map(r -> new Question(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class).stripTrailingZeros(), choices.getOrDefault(r.get(0, UUID.class), List.of()), accepted(r.get(4, String.class)), r.get(5, String.class)));
    }

    private Version version(org.jooq.Record r) { return r == null ? null : new Version(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, Integer.class), content(r.get(3, JSONB.class)), List.of(r.get(4, UUID[].class))); }
    Version version(UUID id) { return version(db.fetchSingle("SELECT id, course_id, number, content, needs FROM learning.course_version WHERE id = ?::uuid", id)); }
    /** Null when the course was never published. */
    Version newest(UUID course) { return version(db.fetchOne("SELECT id, course_id, number, content, needs FROM learning.course_version WHERE course_id = ?::uuid ORDER BY number DESC LIMIT 1", course)); }

    /** For starting an attempt and nothing else, as the right answers are in it. */
    List<Pool> pools(UUID version, UUID lesson) {
        return json.readValue(db.fetchSingle("SELECT questions FROM learning.course_version WHERE id = ?::uuid", version).get(0, JSONB.class).data(), POOLS).getOrDefault(lesson, List.of());
    }

    String title(String text) { return line(text, 200); }
}
