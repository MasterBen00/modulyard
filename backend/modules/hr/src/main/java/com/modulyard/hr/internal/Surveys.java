package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.EMPLOYEE;
import static com.modulyard.hr.Hr.STAFF_CASE;
import static com.modulyard.hr.Hr.SURVEY;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Asks everybody without knowing who said what. The answers have no person and no time, and are shown only after the end, when enough people answered. */
@RestController
@RequestMapping("/api/hr/surveys")
class Surveys {

    record Question(UUID id, String text, boolean score) {}
    record Survey(UUID id, String name, String note, LocalDate closesOn, int least, List<Question> questions) {}
    record Answer(UUID question, Integer score, String text) {}
    record Answers(List<Answer> answers) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final People people;
    private final Company.Current companies;

    Surveys(DSLContext db, ObjectProvider<Records> records, People people, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.people = people;
        this.companies = companies;
    }

    /** What the person who is signed in can still answer. */
    @GetMapping
    @Transactional(readOnly = true)
    public List<Survey> open() {
        Actor.current().require(People.SELF);
        var me = people.findMe().orElse(null);
        return me == null ? List.of() : db.fetch("SELECT s.id, s.name, s.note, s.closes_on, s.least FROM hr.survey s JOIN hr.survey_person p ON p.survey_id = s.id AND p.employee_id = ?::uuid AND NOT p.answered WHERE s.state = 'OPEN' AND s.archived_at IS NULL AND s.closes_on >= ?::date ORDER BY s.closes_on, s.id", me.id(), companies.get().today())
                .map(r -> new Survey(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, Integer.class), questions(r.get(0, UUID.class))));
    }

    private List<Question> questions(UUID survey) {
        return db.fetch("SELECT id, text, kind = 'SCORE' FROM hr.survey_question WHERE parent_id = ?::uuid ORDER BY position", survey).map(q -> new Question(q.get(0, UUID.class), q.get(1, String.class), q.get(2, Boolean.class)));
    }

    @PostMapping("/{id}")
    @Transactional
    public void answer(@PathVariable UUID id, @RequestBody Answers body) {
        var me = people.me();
        var survey = open().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow(() -> Problem.conflict("You answered this already, or it is closed."));
        if (db.execute("UPDATE hr.survey_person SET answered = true WHERE survey_id = ?::uuid AND employee_id = ?::uuid AND NOT answered", id, me.id()) == 0) throw Problem.conflict("You answered this already.");
        int given = 0;
        for (var q : survey.questions()) {
            var a = body.answers() == null ? null : body.answers().stream().filter(x -> q.id().equals(x.question())).findFirst().orElse(null);
            if (a == null) continue;
            if (q.score() && a.score() != null) {
                if (a.score() < 1 || a.score() > 5) throw Problem.invalid("Use 1 to 5.");
                db.execute("INSERT INTO hr.survey_answer (company_id, question_id, score) VALUES (platform.current_company(), ?::uuid, ?)", q.id(), a.score());
                given++;
            } else if (!q.score() && a.text() != null && !a.text().isBlank()) {
                if (a.text().length() > 5000) throw Problem.invalid("Use at most 5,000 letters for each answer.");
                db.execute("INSERT INTO hr.survey_answer (company_id, question_id, text) VALUES (platform.current_company(), ?::uuid, ?)", q.id(), a.text().strip());
                given++;
            }
        }
        if (given == 0) throw Problem.invalid("Answer at least one question.");
    }

    void start(Rec survey) {
        if (survey.date("closesOn").isBefore(companies.get().today())) throw Problem.conflict("The last day has passed. Choose a later one.");
        var asked = people.find("JOIN platform.membership m ON m.user_id = e.user_id AND m.company_id = e.company_id AND m.active WHERE e.archived_at IS NULL AND e.joined_on <= ?::date AND coalesce(e.left_on >= ?::date, true) AND (?::uuid IS NULL OR e.department_id = ?::uuid)",
                companies.get().today(), companies.get().today(), survey.get("departmentId"), survey.get("departmentId"));
        int least = (Integer) survey.get("least");
        if (asked.size() < least) throw Problem.conflict("Only " + asked.size() + (asked.size() == 1 ? " person" : " people") + " with a login would be asked, and nobody sees results before " + least + " answered.");
        for (var p : asked) db.execute("INSERT INTO hr.survey_person (company_id, survey_id, employee_id) VALUES (platform.current_company(), ?::uuid, ?::uuid)", survey.id(), p.id());
        records.getObject().set(SURVEY, survey.id(), Map.of("state", "OPEN"), "sent to " + asked.size() + " people");
        people.tell(asked.stream().map(People.Person::userId).toList(), "Your opinion counts: " + survey.text("name"), SURVEY, survey.id());
    }

    void end(Rec survey) { records.getObject().set(SURVEY, survey.id(), Map.of("state", "CLOSED"), "closed"); }

    private static final Map<String, String> OUTCOMES = Map.of("DISCIPLINE", "NOTHING TALK WARNING FINAL_WARNING DISMISSAL", "GRIEVANCE", "NOTHING TALK SOLVED NOT_AGREED");

    void checkCase(Draft d) {
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("handlerId", Actor.current().userId());
        if (d.get("employeeId") == null) return;
        var person = people.get(d.link("employeeId"));
        // The one it is about does not write the file, and does not decide it.
        if (person.userId() != null && (person.userId().equals(Actor.current().userId()) || person.userId().equals(d.get("handlerId")))) d.problem("employeeId", "Somebody else has to handle a case about this person.");
        if (d.get("outcome") != null && d.get("kind") != null && !List.of(OUTCOMES.get(d.text("kind")).split(" ")).contains(d.text("outcome"))) d.problem("outcome", "This does not fit this kind of case.");
        if (d.get("happenedOn") != null && d.date("happenedOn").isAfter(companies.get().today())) d.problem("happenedOn", "This day has not come yet.");
    }

    void close(Rec r, boolean closed) {
        if (closed && r.get("outcome") == null) throw Problem.conflict("Write the outcome first.");
        var values = new HashMap<String, Object>();
        values.put("state", closed ? "CLOSED" : "OPEN");
        values.put("closedOn", closed ? companies.get().today() : null);
        records.getObject().set(STAFF_CASE, r.id(), values, closed ? "closed" : "opened again");
    }

    @Configuration
    static class Types {

        @Bean
        RecordType hrSurvey(ObjectProvider<Surveys> surveys) {
            return new RecordType(SURVEY, "Staff survey", "Staff surveys", "hr.survey", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("state", "State", "DRAFT", "Draft", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(), Field.of("closesOn", "Last day to answer", Kind.DATE).asRequired(),
                    Field.link("departmentId", "Only this department", "organisation.department"), Field.of("least", "Show results only from this many answers", Kind.WHOLE_NUMBER).startingWith("5").asRequired().hiddenInList(), Field.of("note", "What it is for", Kind.LONG_TEXT).hiddenInList(),
                    Field.lines("questions", "Questions", "hr.survey_question", Field.text("text", "Question").asRequired(), Field.choice("kind", "Answer", "SCORE", "1 to 5", "TEXT", "Own words").startingWith("SCORE").asRequired()))
                    .sortedBy("-closesOn").beforeSave(d -> {
                        d.setIfEmpty("state", "DRAFT");
                        if (d.get("least") instanceof Integer n && n < 3) d.problem("least", "Use at least 3, so nobody can tell who said what.");
                        if ("DRAFT".equals(d.text("state")) && d.lines("questions").isEmpty()) d.problem("questions", "Add a question.");
                    }).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("People are answering this, or have answered it."))
                    .action(new Action("start", "Send to everybody", SURVEY + ".edit", true, r -> r.is("state", "DRAFT"), r -> surveys.getObject().start(r)))
                    .action(new Action("close", "Close", SURVEY + ".edit", true, r -> r.is("state", "OPEN"), r -> surveys.getObject().end(r)));
        }

        @Bean
        RecordType hrStaffCase(ObjectProvider<Surveys> surveys) {
            return new RecordType(STAFF_CASE, "Staff case", "Staff cases", "hr.staff_case", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("kind", "Kind", "DISCIPLINE", "Discipline", "GRIEVANCE", "Complaint by the employee").asRequired(), Field.link("employeeId", "Employee", EMPLOYEE).asRequired(),
                    Field.choice("state", "State", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(), Field.link("handlerId", "Handled by", Field.MEMBER), Field.of("happenedOn", "Happened on", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("answerBy", "Answer by", Kind.DATE),
                    Field.of("about", "What happened", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.of("said", "What the employee says", Kind.LONG_TEXT).hiddenInList(),
                    Field.lines("steps", "Steps", "hr.case_step", Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asRequired(), Field.text("text", "What was done").asRequired(), Field.text("present", "Who was there")),
                    Field.choice("outcome", "Outcome", "NOTHING", "Nothing more to do", "TALK", "Talked it over", "WARNING", "Written warning", "FINAL_WARNING", "Last warning", "DISMISSAL", "Dismissal", "SOLVED", "Solved", "NOT_AGREED", "Not agreed with"),
                    Field.of("countsUntil", "The warning counts until", Kind.DATE).hiddenInList(), Field.of("closedOn", "Closed on", Kind.DATE).asReadOnly().hiddenInList())
                    .sortedBy("-happenedOn").beforeSave(d -> surveys.getObject().checkCase(d)).lockedWhen(r -> r.is("state", "OPEN") ? Optional.empty() : Optional.of("This case is closed. Open it again to change it."))
                    .action(new Action("close", "Close the case", STAFF_CASE + ".edit", true, r -> r.is("state", "OPEN"), r -> surveys.getObject().close(r, true)))
                    .action(new Action("again", "Open again", STAFF_CASE + ".edit", true, r -> r.is("state", "CLOSED"), r -> surveys.getObject().close(r, false)));
        }

        @Bean
        Report hrSurveyResult(DSLContext db, Company.Current companies) {
            return new Report("hr.survey", "Survey results", "What people answered, after the last day and only when enough of them did. Nobody can see who said what.", SURVEY + ".view", List.of(Field.link("survey", "Survey", SURVEY).asRequired()), a -> {
                var sheet = sheet(text("Question"), number("Answers"), number("Average"), number("1"), number("2"), number("3"), number("4"), number("5"));
                var s = db.fetchOne("SELECT state = 'CLOSED' OR (state = 'OPEN' AND closes_on < ?::date), least, (SELECT count(*)::int FROM hr.survey_person p WHERE p.survey_id = s.id), (SELECT count(*)::int FROM hr.survey_person p WHERE p.survey_id = s.id AND p.answered) FROM hr.survey s WHERE id = ?::uuid", companies.get().today(), a.link("survey"));
                if (s == null) return sheet.done();
                int asked = s.get(2, Integer.class), answered = s.get(3, Integer.class);
                sheet.note(answered + " of " + asked + " people answered.");
                if (!s.get(0, Boolean.class)) return sheet.note(answered + " of " + asked + " people answered. The results are shown when the survey is closed.").done();
                if (answered < s.get(1, Integer.class)) return sheet.note(answered + " of " + asked + " people answered. That is too few to show results, as it could be clear who said what.").done();
                for (var q : db.fetch("SELECT q.id, q.text, q.kind, count(x.id), round(avg(x.score), 1), count(*) FILTER (WHERE x.score = 1), count(*) FILTER (WHERE x.score = 2), count(*) FILTER (WHERE x.score = 3), count(*) FILTER (WHERE x.score = 4), count(*) FILTER (WHERE x.score = 5) FROM hr.survey_question q LEFT JOIN hr.survey_answer x ON x.question_id = q.id WHERE q.parent_id = ?::uuid GROUP BY q.id ORDER BY q.position", a.link("survey"))) {
                    boolean score = q.get(2).equals("SCORE");
                    var n = new BigDecimal[7];
                    for (int i = 0; i < 7; i++) n[i] = i > 0 && !score ? null : q.get(i + 3, BigDecimal.class);
                    sheet.row(0, null, q.get(1), n[0], n[1], n[2], n[3], n[4], n[5], n[6]);
                    // Sorted by the words, so the order says nothing about who was first.
                    if (!score) db.fetch("SELECT text FROM hr.survey_answer WHERE question_id = ?::uuid ORDER BY text", q.get(0)).forEach(t -> sheet.row(1, null, t.get(0), null, null, null, null, null, null, null));
                }
                return sheet.done();
            });
        }
    }
}
