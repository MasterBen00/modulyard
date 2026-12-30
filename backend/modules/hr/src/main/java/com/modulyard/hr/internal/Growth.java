package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.EMPLOYEE;
import static com.modulyard.hr.Hr.FEEDBACK;
import static com.modulyard.hr.Hr.GOAL;
import static com.modulyard.hr.Hr.REVIEW;
import static com.modulyard.hr.Hr.REVIEW_ROUND;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Goals, reviews and what colleagues say. Everybody sees only their own part: their goals and shared reviews, their team, and the reviews they write. */
@RestController
@RequestMapping("/api/hr/growth")
class Growth {

    record Goal(UUID id, UUID employeeId, String person, String name, String about, LocalDate dueOn, int progress, String state) {}
    record Said(String person, String question, String answer, LocalDate answeredOn) {}
    /** @param mine whether it is about the person who looks; then text, rating and plan are left out until it is shared, and feedback always */
    record Review(UUID id, boolean mine, String person, String reviewer, String state, LocalDate startsOn, LocalDate endsOn, LocalDate dueOn, String selfText, String text, Integer rating, String plan, LocalDate planUntil, LocalDate sharedOn, String answer,
            int asked, List<Said> feedback) {}
    record Asked(UUID id, String person, String question) {}
    record Colleague(UUID id, String name) {}
    record Page(boolean employee, List<Goal> goals, List<Review> reviews, List<Asked> asked, List<Goal> teamGoals, List<Review> writing, List<Colleague> team, List<Colleague> colleagues) {}

    record GoalBody(UUID employeeId, String name, String about, LocalDate dueOn, Integer progress, String state) {}
    record Text(String text) {}
    record Written(String text, Integer rating, String plan, LocalDate planUntil) {}
    record Question(UUID person, String question) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final People people;
    private final Company.Current companies;

    Growth(DSLContext db, ObjectProvider<Records> records, People people, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.people = people;
        this.companies = companies;
    }

    private UUID user() {
        Actor.current().require(People.SELF);
        return Actor.current().userId();
    }

    // ---- looking

    @GetMapping
    @Transactional(readOnly = true)
    public Page page() {
        var user = user();
        var me = people.findMe().orElse(null);
        var team = me == null ? Set.<UUID>of() : people.team(me.id());
        var asked = db.fetch("SELECT f.id, e.name, f.question FROM hr.feedback f JOIN hr.review r ON r.id = f.review_id AND r.state = 'WRITING' AND r.archived_at IS NULL JOIN hr.employee e ON e.id = r.employee_id WHERE f.person_id = ?::uuid AND f.answer IS NULL AND f.archived_at IS NULL ORDER BY f.id", user)
                .map(r -> new Asked(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)));
        var writing = reviews("r.reviewer_id = ?::uuid AND (r.state = 'WRITING' OR r.shared_on > ?::date - 90)", false, user, companies.get().today());
        return new Page(me != null, me == null ? List.of() : goals(new UUID[] {me.id()}), me == null ? List.of() : reviews("r.employee_id = ?::uuid", true, me.id()), asked, goals(team.toArray(UUID[]::new)), writing,
                db.fetch("SELECT id, name FROM hr.employee WHERE id = ANY(?::uuid[]) ORDER BY name", (Object) team.toArray(UUID[]::new)).map(r -> new Colleague(r.get(0, UUID.class), r.get(1, String.class))),
                // Names of people with a login, needed only by those who can ask them.
                writing.stream().noneMatch(w -> w.state().equals("WRITING")) ? List.of() : db.fetch("SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND m.active AND u.id <> ?::uuid ORDER BY u.name, u.id", user)
                        .map(r -> new Colleague(r.get(0, UUID.class), r.get(1, String.class))));
    }

    private List<Goal> goals(UUID[] employees) {
        return db.fetch("""
                SELECT g.id, g.employee_id, e.name, g.name, g.about, g.due_on, g.progress, g.state FROM hr.goal g JOIN hr.employee e ON e.id = g.employee_id WHERE g.archived_at IS NULL AND g.employee_id = ANY(?::uuid[]) AND (g.state = 'OPEN' OR g.updated_at > now() - interval '1 year')
                 ORDER BY g.state <> 'OPEN', e.name, g.due_on NULLS LAST, g.id""", (Object) employees)
                .map(r -> new Goal(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, Integer.class), r.get(7, String.class)));
    }

    private List<Review> reviews(String where, boolean mine, Object... values) {
        return db.fetch("SELECT r.id, e.name, u.name, r.state, r.starts_on, r.ends_on, r.due_on, r.self_text, r.text, r.rating, r.plan, r.plan_until, r.shared_on, r.answer, (SELECT count(*)::int FROM hr.feedback f WHERE f.review_id = r.id AND f.archived_at IS NULL) FROM hr.review r"
                + " JOIN hr.employee e ON e.id = r.employee_id JOIN platform.app_user u ON u.id = r.reviewer_id WHERE r.archived_at IS NULL AND " + where + " ORDER BY r.state <> 'WRITING', r.due_on DESC, e.name", values).map(r -> {
            boolean hidden = mine && r.get(3).equals("WRITING");
            var said = mine ? List.<Said>of() : db.fetch("SELECT u.name, f.question, f.answer, f.answered_on FROM hr.feedback f JOIN platform.app_user u ON u.id = f.person_id WHERE f.review_id = ?::uuid AND f.archived_at IS NULL ORDER BY f.id", r.get(0))
                    .map(f -> new Said(f.get(0, String.class), f.get(1, String.class), f.get(2, String.class), f.get(3, LocalDate.class)));
            return new Review(r.get(0, UUID.class), mine, r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, LocalDate.class), r.get(6, LocalDate.class), r.get(7, String.class),
                    hidden ? null : r.get(8, String.class), hidden ? null : r.get(9, Integer.class), hidden ? null : r.get(10, String.class), hidden ? null : r.get(11, LocalDate.class), r.get(12, LocalDate.class), r.get(13, String.class), r.get(14, Integer.class), said);
        });
    }

    // ---- goals

    private void mayPlan(UUID employee) {
        user();
        var me = people.me();
        if (!me.id().equals(employee) && !people.team(me.id()).contains(employee)) throw Problem.notFound();
    }

    @PostMapping("/goals")
    @Transactional
    public void add(@RequestBody GoalBody body) {
        var who = body.employeeId() == null ? people.me().id() : body.employeeId();
        mayPlan(who);
        var id = Actor.withModuleRights(() -> records.getObject().create(GOAL, goal(body, who)));
        var person = people.get(who);
        if (person.userId() != null && !person.userId().equals(Actor.current().userId())) people.tell(List.of(person.userId()), "A new goal for you: " + body.name(), GOAL, id);
    }

    @PutMapping("/goals/{id}")
    @Transactional
    public void change(@PathVariable UUID id, @RequestBody GoalBody body) {
        user();
        Actor.withModuleRights(() -> {
            var now = records.getObject().lock(GOAL, id);
            mayPlan(now.link("employeeId"));
            records.getObject().change(GOAL, id, now.version(), goal(body, now.link("employeeId")));
            return null;
        });
    }

    private static Map<String, Object> goal(GoalBody body, UUID employee) {
        var values = new HashMap<String, Object>();
        values.put("employeeId", employee);
        values.put("name", body.name());
        values.put("about", body.about());
        values.put("dueOn", body.dueOn());
        values.put("progress", body.progress() == null ? 0 : body.progress());
        values.put("state", body.state() == null ? "OPEN" : body.state());
        return values;
    }

    // ---- reviews

    /** The review, locked, when the person who asks writes it or is the one it is about. Nobody else learns that it exists. */
    private Rec review(UUID id, boolean mine, String... states) {
        var user = user();
        var review = Actor.withModuleRights(() -> records.getObject().lock(REVIEW, id));
        if (review.archived() || (mine ? people.findMe().filter(m -> m.id().equals(review.get("employeeId"))).isEmpty() : !user.equals(review.get("reviewerId")))) throw Problem.notFound();
        if (!List.of(states).contains(review.text("state"))) throw Problem.conflict(states[0].equals("SHARED") ? "This is not shared with you now." : "This was shared already, so it stays as it is.");
        return review;
    }

    private static String text(String field, String text, boolean needed) {
        var clean = text == null || text.isBlank() ? null : text.strip();
        if (clean == null && needed) throw Problem.invalidField(field, "Write something first.");
        if (clean != null && clean.length() > 10_000) throw Problem.invalidField(field, "Use at most 10,000 letters.");
        return clean;
    }

    @PutMapping("/reviews/{id}/self")
    @Transactional
    public void self(@PathVariable UUID id, @RequestBody Text body) {
        var review = review(id, true, "WRITING");
        records.getObject().set(REVIEW, id, Map.of("selfText", text("text", body.text(), true)), "own part written");
        if (review.get("selfText") == null) people.tell(List.of(review.link("reviewerId")), review.text("name") + ": the own part is written", REVIEW, id);
    }

    @PutMapping("/reviews/{id}")
    @Transactional
    public void write(@PathVariable UUID id, @RequestBody Written body) {
        review(id, false, "WRITING");
        if (body.rating() != null && (body.rating() < 1 || body.rating() > 5)) throw Problem.invalidField("rating", "Use 1 to 5.");
        if (body.planUntil() != null && text("plan", body.plan(), false) == null) throw Problem.invalidField("plan", "Write what should get better by then.");
        var values = new HashMap<String, Object>();
        values.put("text", text("text", body.text(), false));
        values.put("rating", body.rating());
        values.put("plan", text("plan", body.plan(), false));
        values.put("planUntil", body.planUntil());
        records.getObject().set(REVIEW, id, values, "written");
    }

    @PostMapping("/reviews/{id}/ask")
    @Transactional
    public void ask(@PathVariable UUID id, @RequestBody Question body) {
        var review = review(id, false, "WRITING");
        if (body.person() == null || db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", body.person()) == null) throw Problem.invalidField("person", "Choose a colleague.");
        if (body.person().equals(Actor.current().userId()) || body.person().equals(people.get(review.link("employeeId")).userId())) throw Problem.invalidField("person", "Choose somebody else. You both write your own part.");
        if (db.fetchOne("SELECT 1 FROM hr.feedback WHERE review_id = ?::uuid AND person_id = ?::uuid LIMIT 1", id, body.person()) != null) throw Problem.invalidField("person", "This person was asked already.");
        var feedback = Actor.withModuleRights(() -> records.getObject().make(FEEDBACK, Map.of("name", "Feedback on " + people.get(review.link("employeeId")).name(), "reviewId", id, "personId", body.person(), "question", text("question", body.question(), true))));
        people.tell(List.of(body.person()), "You are asked for feedback on " + people.get(review.link("employeeId")).name(), FEEDBACK, feedback);
    }

    @PutMapping("/feedback/{id}")
    @Transactional
    public void say(@PathVariable UUID id, @RequestBody Text body) {
        var user = user();
        var feedback = Actor.withModuleRights(() -> records.getObject().lock(FEEDBACK, id));
        if (!user.equals(feedback.get("personId")) || feedback.archived()) throw Problem.notFound();
        var review = Actor.withModuleRights(() -> records.getObject().get(REVIEW, feedback.link("reviewId")));
        if (feedback.get("answer") != null || !review.is("state", "WRITING")) throw Problem.conflict("This is answered or not needed any more.");
        records.getObject().set(FEEDBACK, id, Map.of("answer", text("text", body.text(), true), "answeredOn", companies.get().today()), "answered");
        people.tell(List.of(review.link("reviewerId")), "Somebody answered about " + people.get(review.link("employeeId")).name(), REVIEW, review.id());
    }

    @PostMapping("/reviews/{id}/share")
    @Transactional
    public void share(@PathVariable UUID id) {
        var review = review(id, false, "WRITING");
        if (review.get("text") == null) throw Problem.conflict("Write the review first.");
        records.getObject().set(REVIEW, id, Map.of("state", "SHARED", "sharedOn", companies.get().today()), "shared");
        people.tell(java.util.Collections.singletonList(people.get(review.link("employeeId")).userId()), "Your review is ready to read", REVIEW, id);
    }

    @PostMapping("/reviews/{id}/seen")
    @Transactional
    public void seen(@PathVariable UUID id, @RequestBody Text body) {
        var review = review(id, true, "SHARED");
        var values = new HashMap<String, Object>(Map.of("state", "SEEN", "seenOn", companies.get().today()));
        values.put("answer", text("text", body.text(), false));
        records.getObject().set(REVIEW, id, values, "read");
        people.tell(List.of(review.link("reviewerId")), review.text("name") + " was read", REVIEW, id);
    }

    /** One review for everybody who works here, written by the nearest manager with a login. */
    void startRound(Rec round) {
        var today = companies.get().today();
        var all = people.find("WHERE e.archived_at IS NULL AND e.joined_on <= ?::date AND coalesce(e.left_on >= ?::date, true) AND (?::uuid IS NULL OR e.department_id = ?::uuid) ORDER BY e.name", round.date("endsOn"), today, round.get("departmentId"), round.get("departmentId"));
        int made = 0;
        for (var person : all) {
            var managers = people.managersOf(person);
            if (managers.isEmpty()) continue;
            var id = records.getObject().make(REVIEW, Map.of("employeeId", person.id(), "reviewerId", managers.getFirst(), "roundId", round.id(), "startsOn", round.date("startsOn"), "endsOn", round.date("endsOn"), "dueOn", round.date("dueOn")));
            if (person.userId() != null) people.tell(List.of(person.userId()), round.text("name") + ": write your own part by " + companies.get().date(round.date("dueOn")), REVIEW, id);
            made++;
        }
        if (made == 0) throw Problem.conflict("Nobody here has a manager with a login. Set the managers on the employees first.");
        records.getObject().set(REVIEW_ROUND, round.id(), Map.of("state", "RUNNING"), "started for " + made + (made == 1 ? " person" : " people"));
    }

    @Configuration
    static class Types {

        private static final Field STARTS = Field.of("startsOn", "About the time from", Kind.DATE).asRequired().hiddenInList(), ENDS = Field.of("endsOn", "Until", Kind.DATE).asRequired(), DUE = Field.of("dueOn", "Finish by", Kind.DATE).asRequired();

        private static void times(com.modulyard.platform.records.Draft d) {
            if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        }

        @Bean
        RecordType hrGoal(ObjectProvider<People> people) {
            return new RecordType(GOAL, "Goal", "Goals", "hr.goal", "name", Field.text("name", "Goal").asRequired().searchable(), Field.link("employeeId", "Employee", EMPLOYEE).asRequired(), Field.of("about", "How you know it is reached", Kind.LONG_TEXT).hiddenInList(), Field.of("dueOn", "Reach it by", Kind.DATE),
                    Field.of("progress", "Done, %", Kind.WHOLE_NUMBER).startingWith("0").asRequired(), Field.choice("state", "State", "OPEN", "Open", "DONE", "Reached", "DROPPED", "Dropped").startingWith("OPEN").asRequired())
                    .sortedBy("dueOn").beforeSave(d -> {
                        Planning.between(d, "progress", 0, 100);
                        if ("DONE".equals(d.text("state"))) d.set("progress", 100);
                        if (d.get("employeeId") != null) d.set("ownerId", people.getObject().get(d.link("employeeId")).userId());
                    });
        }

        @Bean
        RecordType hrReviewRound(ObjectProvider<Growth> growth) {
            return new RecordType(REVIEW_ROUND, "Review round", "Review rounds", "hr.review_round", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("state", "State", "DRAFT", "Draft", "RUNNING", "Started").asReadOnly(), STARTS, ENDS, DUE,
                    Field.link("departmentId", "Only this department", "organisation.department"), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-dueOn").beforeSave(d -> { d.setIfEmpty("state", "DRAFT"); times(d); }).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This round has started."))
                    .action(new Action("start", "Start: a review for everybody", REVIEW_ROUND + ".edit", true, r -> r.is("state", "DRAFT"), r -> growth.getObject().startRound(r)));
        }

        @Bean
        RecordType hrReview(ObjectProvider<People> people) {
            return new RecordType(REVIEW, "Review", "Reviews", "hr.review", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("employeeId", "Employee", EMPLOYEE).asRequired(), Field.link("reviewerId", "Written by", Field.MEMBER).asRequired(),
                    Field.choice("state", "State", "WRITING", "Being written", "SHARED", "Shared", "SEEN", "Read by the employee").asReadOnly(), Field.link("roundId", "Round", REVIEW_ROUND).asReadOnly().hiddenInList(), STARTS, ENDS, DUE,
                    Field.of("selfText", "What the employee says", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("text", "Review", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("rating", "Rating, 1 to 5", Kind.WHOLE_NUMBER).asReadOnly(),
                    Field.of("plan", "What should get better", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("planUntil", "By when", Kind.DATE).asReadOnly().hiddenInList(), Field.of("sharedOn", "Shared on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("seenOn", "Read on", Kind.DATE).asReadOnly().hiddenInList(),
                    Field.of("answer", "What the employee answered", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                    .sortedBy("-dueOn").beforeSave(d -> {
                        d.setIfEmpty("state", "WRITING");
                        times(d);
                        if (d.get("employeeId") == null) return;
                        var person = people.getObject().get(d.link("employeeId"));
                        if (d.get("reviewerId") != null && d.get("reviewerId").equals(person.userId())) d.problem("reviewerId", "Nobody reviews themselves.");
                        d.set("name", "Review of " + person.name());
                    }).lockedWhen(r -> r.is("state", "WRITING") ? Optional.empty() : Optional.of("This was shared with the employee, so it stays as it is."));
        }

        @Bean
        RecordType hrFeedback() {
            return new RecordType(FEEDBACK, "Feedback", "Feedback from colleagues", "hr.feedback", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("reviewId", "Review", REVIEW).asRequired(), Field.link("personId", "Asked", Field.MEMBER).asRequired(),
                    Field.of("question", "Question", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.of("answer", "Answer", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("answeredOn", "Answered on", Kind.DATE).asReadOnly()).sortedBy("-createdAt").createdBySystem();
        }
    }
}
