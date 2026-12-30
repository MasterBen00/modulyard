package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Checks at a place, answered on a phone, also without a connection. So every answer can be sent twice, and the newest one counts. */
@Component
class Inspections {

    record Question(UUID id, String section, String text, String kind, String unit, BigDecimal lowest, BigDecimal highest, boolean critical, boolean photo, String answer, BigDecimal number, String note, OffsetDateTime at, List<UUID> photos) {}
    record Full(UUID id, String number, String name, String place, LocalDate dueOn, String state, String assignee, String instructions, List<Question> questions) {}
    /** @param at when it was answered on the phone */
    record Given(UUID id, String answer, BigDecimal number, String note, OffsetDateTime at) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final People people;
    private final Settings settings;
    private final Duties duties;
    private final Access access;
    private final CourseGiver courses;

    Inspections(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, People people, Settings settings, Duties duties, Access access, CourseGiver courses) {
        this.courses = courses;
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.people = people;
        this.settings = settings;
        this.duties = duties;
        this.access = access;
    }

    void checkList(Draft d) {
        d.setIfEmpty("actionDays", 7);
        if ((Integer) d.get("actionDays") < 0 || (Integer) d.get("actionDays") > 365) d.problem("actionDays", "Enter a number from 0 to 365.");
        courses.check(d);
        if (courses.of(d) != null && d.get("actionById") == null) d.problem("actionById", "Choose who puts it right and takes the course.");
        var lines = d.lines("lines");
        if (lines.isEmpty()) d.problem("lines", "Add at least one question.");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line.get("kind") == null) line.put("kind", "CHECK");
            BigDecimal low = (BigDecimal) line.get("lowest"), high = (BigDecimal) line.get("highest");
            if (!"NUMBER".equals(line.get("kind"))) for (var f : List.of("unit", "lowest", "highest")) line.put(f, null);
            else if (low == null && high == null) d.problem("lines." + i + ".lowest", "Enter the lowest or the highest number that is right.");
            else if (low != null && high != null && high.compareTo(low) < 0) d.problem("lines." + i + ".highest", "This is below the lowest.");
        }
    }

    void check(Draft d) {
        var today = companies.get().today();
        d.setIfEmpty("dueOn", today);
        d.setIfEmpty("assigneeId", Actor.current().userId());
        if (d.get("assigneeId") != null) d.set("ownerId", d.get("assigneeId"));
        if (!d.isNew()) {
            if (!d.before().link("checklistId").equals(d.get("checklistId"))) d.problem("checklistId", "Its questions are copied already. Make a new inspection for another checklist.");
            return;
        }
        d.set("state", "OPEN");
        if (d.get("name") == null && d.get("checklistId") != null) {
            var list = db.fetchOne("SELECT name FROM risk.checklist WHERE id = ?::uuid", d.link("checklistId"));
            if (list != null) d.set("name", list.get(0, String.class) + (d.get("place") == null ? "" : ", " + d.text("place")));
        }
        if (d.problems().isEmpty() && d.get("checklistId") != null) d.set("number", numbers.next("INS", today));
    }

    void saved(Rec r) {
        db.execute("""
                INSERT INTO risk.inspection_answer (company_id, inspection_id, position, section, text, kind, unit, lowest, highest, critical, photo)
                SELECT l.company_id, ?::uuid, l.position, l.section, l.text, l.kind, l.unit, l.lowest, l.highest, l.critical, l.photo FROM risk.checklist_line l
                 WHERE l.parent_id = ?::uuid AND NOT EXISTS (SELECT 1 FROM risk.inspection_answer a WHERE a.inspection_id = ?::uuid)""", r.id(), r.link("checklistId"), r.id());
        // A task tells its person already.
        if (r.is("state", "OPEN") && r.get("taskId") == null && r.get("assigneeId") != null && people.first(r.id(), "GIVEN " + r.get("assigneeId"), LocalDate.EPOCH))
            people.tell(List.of(r.link("assigneeId")), "Inspection for you: " + r.text("name") + ", on " + companies.get().date(r.date("dueOn")), INSPECTION, r.id());
    }

    void cancel(Rec r) {
        if (r.get("taskId") != null) throw Problem.conflict("This belongs to a duty. Excuse its task instead, with a reason.");
        if (r.get("auditId") != null) throw Problem.conflict("This belongs to an audit, which needs it for its report.");
        records.getObject().set(INSPECTION, r.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    /** What someone has to inspect, with everything a phone needs to go on without a connection. */
    List<Full> mine() {
        return db.fetch("SELECT id FROM risk.inspection WHERE state = 'OPEN' AND archived_at IS NULL AND assignee_id = ?::uuid ORDER BY due_on, id LIMIT 50", Actor.current().userId()).map(r -> full(records.getObject().get(INSPECTION, r.get(0, UUID.class))));
    }

    Full full(Rec r) {
        var questions = db.resultQuery("""
                SELECT a.id, a.section, a.text, a.kind, a.unit, a.lowest, a.highest, a.critical, a.photo, a.answer, a.number, a.note, a.answered_at, coalesce((SELECT array_agg(p.id ORDER BY p.id) FROM risk.proof p WHERE p.answer_id = a.id), '{}')
                  FROM risk.inspection_answer a WHERE a.inspection_id = ?::uuid ORDER BY a.position""", r.id())
                .fetch(q -> new Question(q.get(0, UUID.class), q.get(1, String.class), q.get(2, String.class), q.get(3, String.class), q.get(4, String.class), q.get(5, BigDecimal.class), q.get(6, BigDecimal.class), q.get(7, Boolean.class), q.get(8, Boolean.class),
                        q.get(9, String.class), q.get(10, BigDecimal.class), q.get(11, String.class), q.get(12, OffsetDateTime.class), List.of(q.get(13, UUID[].class))));
        return new Full(r.id(), r.text("number"), r.text("name"), r.text("place"), r.date("dueOn"), r.text("state"), r.labels().get("assigneeId"), r.text("note"), questions);
    }

    private void open(Rec r) {
        access.edit(INSPECTION, r);
        if (r.is("state", "DONE")) throw Problem.conflict("This inspection is finished. It stays as it was.");
        if (r.is("state", "CANCELLED")) throw Problem.conflict("This inspection was cancelled.");
    }

    /** @param r locked */
    void answer(Rec r, List<Given> given) {
        open(r);
        var now = OffsetDateTime.now();
        for (var g : given) {
            var row = g.id() == null ? null : db.fetchOne("SELECT kind, lowest, highest, critical FROM risk.inspection_answer WHERE id = ?::uuid AND inspection_id = ?::uuid", g.id(), r.id());
            if (row == null) throw Problem.notFound();
            if (g.answer() != null && !List.of("GOOD", "BAD", "SKIP").contains(g.answer())) throw Problem.invalidField("answer", "Choose good, not good, or does not apply.");
            if (g.note() != null && g.note().length() > 4000) throw Problem.invalidField("note", "This is too long.");
            var note = g.note() == null || g.note().isBlank() ? null : g.note().strip();
            boolean skip = "SKIP".equals(g.answer());
            var number = skip || !row.get(0).equals("NUMBER") ? null : g.number();
            // Whether a number is right follows from the limits, and is never typed.
            var answer = skip ? "SKIP" : switch (row.get(0, String.class)) { case "NUMBER" -> right(number, row.get(1, BigDecimal.class), row.get(2, BigDecimal.class)); case "TEXT" -> null; default -> g.answer(); };
            var at = g.at() == null || g.at().isAfter(now) ? now : g.at();
            db.execute("UPDATE risk.inspection_answer SET answer = ?, number = ?, note = ?, answered_at = ?::timestamptz, answered_by = ?::uuid WHERE id = ?::uuid AND (answered_at IS NULL OR answered_at <= ?::timestamptz)", answer, number, note, at, Proofs.me(), g.id(), at);
        }
    }

    static String right(BigDecimal number, BigDecimal lowest, BigDecimal highest) {
        if (number == null) return null;
        return (lowest != null && number.compareTo(lowest) < 0) || (highest != null && number.compareTo(highest) > 0) ? "BAD" : "GOOD";
    }

    /** A picture goes with an open inspection only, to one of its questions. @param r locked */
    void pictureFor(Rec r, UUID answer) {
        open(r);
        if (db.fetchOne("SELECT 1 FROM risk.inspection_answer WHERE id = ?::uuid AND inspection_id = ?::uuid LIMIT 1", answer, r.id()) == null) throw Problem.notFound();
    }

    /** Sending it again after it arrived is fine. */
    /** One action for everything that was not good, when the checklist says who does that. */
    private void putRight(Rec r, List<Question> questions) {
        var list = db.fetchSingle("SELECT action_by_id, action_days, course_id FROM risk.checklist WHERE id = ?::uuid", r.link("checklistId"));
        var by = list.get(0, UUID.class);
        // Somebody who left the company since then cannot do it.
        if (by == null || db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", by) == null) return;
        var wrong = questions.stream().filter(q -> "BAD".equals(q.answer())).toList();
        var course = courses.open(list.get(2, UUID.class));
        var values = Duties.with("title", "Put right: " + r.text("name"), "kind", "CORRECT", "priority", wrong.stream().anyMatch(Question::critical) ? "HIGH" : "NORMAL", "assigneeId", by, "dueOn", companies.get().today().plusDays(list.get(1, Integer.class)),
                "inspectionId", r.id(), "proofNeeded", true, "detail", wrong.stream().map(q -> "- " + q.text() + (q.note() == null ? "" : ": " + q.note())).collect(java.util.stream.Collectors.joining("\n")));
        if (course != null) values.put("courseId", course);
        Actor.withModuleRights(() -> records.getObject().make(ACTION, values));
    }

    void finish(UUID id, String note) {
        // The task before its inspection, in the same order as when a task is excused.
        var row = db.fetchOne("SELECT task_id FROM risk.inspection WHERE id = ?::uuid", id);
        var task = row == null || row.get(0) == null ? null : Actor.withModuleRights(() -> records.getObject().lock(TASK, row.get(0, UUID.class)));
        var r = records.getObject().lock(INSPECTION, id);
        if (r.is("state", "DONE") && Proofs.me().equals(r.link("doneById"))) return;
        open(r);
        int good = 0, bad = 0, critical = 0, at = 0;
        for (var q : full(r).questions()) {
            at++;
            var name = "Question " + at + ", " + q.text() + ": ";
            boolean skip = "SKIP".equals(q.answer());
            if (q.kind().equals("TEXT") ? !skip && q.note() == null : q.answer() == null) throw Problem.invalid(name + "answer it first.");
            if (q.photo() && !skip && q.photos().isEmpty()) throw Problem.invalid(name + "add a photo.");
            if (!"BAD".equals(q.answer())) { if ("GOOD".equals(q.answer())) good++; continue; }
            bad++;
            if (q.critical()) critical++;
            if (q.critical() && q.note() == null) throw Problem.invalid(name + "write down what is wrong.");
        }
        var score = good + bad == 0 ? null : BigDecimal.valueOf(100L * good).divide(BigDecimal.valueOf(good + bad), 1, RoundingMode.HALF_UP);
        records.getObject().set(INSPECTION, r.id(), Duties.with("state", "DONE", "doneById", Proofs.me(), "doneAt", OffsetDateTime.now(), "good", good, "bad", bad, "criticalBad", critical, "score", score,
                "note", note == null || note.isBlank() ? r.text("note") : note.strip()), "finished");
        if (task != null && task.is("state", "OPEN")) duties.done(task, r.text("number") + ": " + good + " good, " + bad + " not good");
        if (bad > 0) putRight(r, full(r).questions());
        if (critical == 0) return;
        var alert = settings.get().alertUserId();
        people.tell(alert == null ? people.holders(Cases.HANDLE) : List.of(alert), r.text("name") + ": " + critical + (critical == 1 ? " important check is" : " important checks are") + " not good", INSPECTION, r.id());
    }
}
