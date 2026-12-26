package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What has to be done when somebody joins or leaves. */
@Component
class Checklists {

    record Step(UUID id, String name, UUID employeeId, String employee, String kind, UUID assigneeId, String assignee, LocalDate dueOn, boolean done, boolean mine) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final People people;
    private final Notifications notifications;

    Checklists(DSLContext db, ObjectProvider<Records> records, Company.Current companies, People people, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
        this.notifications = notifications;
    }

    /** Copies the lines of each list that fits, once. @return how many steps were added */
    int start(Person person, String kind, LocalDate day) {
        var managers = people.managersOf(person);
        var me = Actor.current().userId();
        int added = 0;
        for (var line : db.fetch("""
                SELECT c.id, l.task, l.who, l.person_id, l.days FROM hr.checklist c JOIN hr.checklist_line l ON l.parent_id = c.id
                 WHERE c.kind = ? AND c.archived_at IS NULL AND (c.department_id IS NULL OR c.department_id = ?::uuid)
                   AND NOT EXISTS (SELECT 1 FROM hr.step s WHERE s.checklist_id = c.id AND s.employee_id = ?::uuid AND s.archived_at IS NULL AND NOT s.done) ORDER BY c.name, l.position""", kind, person.departmentId(), person.id())) {
            var values = new HashMap<String, Object>();
            values.put("name", line.get(1));
            values.put("employeeId", person.id());
            values.put("kind", kind);
            values.put("dueOn", day.plusDays(line.get(4, Integer.class)));
            values.put("checklistId", line.get(0));
            var who = switch (line.get(2, String.class)) {
                case "MANAGER" -> managers.isEmpty() ? me : managers.getFirst();
                case "EMPLOYEE" -> person.userId() == null ? me : person.userId();
                case "PERSON" -> line.get(3, UUID.class) == null ? me : line.get(3, UUID.class);
                default -> me;
            };
            values.put("assigneeId", who);
            Actor.withModuleRights(() -> records.getObject().make(STEP, values));
            added++;
        }
        return added;
    }

    void checkStep(Draft draft) {
        var person = people.get(java.util.Objects.requireNonNull(draft.link("employeeId"), "employee"));
        draft.setIfEmpty("dueOn", companies.get().today());
        draft.setIfEmpty("ownerId", draft.get("assigneeId"));
        draft.set("doneOn", !draft.yes("done") ? null : draft.isNew() || draft.before().get("doneOn") == null ? companies.get().today() : draft.before().get("doneOn"));
        if (!draft.isNew() && !draft.before().get("employeeId").equals(person.id())) draft.problem("employeeId", "A step stays with its person.");
    }

    void stepSaved(Rec step) {
        if (step.version() == 1 && !step.yes("done") && step.get("assigneeId") != null) notifications.send(Notifications.Kind.TASK, List.of(step.link("assigneeId")), step.text("name") + ", for " + people.get(step.link("employeeId")).name(), STEP, step.id());
    }

    /** Whoever it is for may tick it, also without access to the list. */
    void done(UUID id, boolean done) {
        var step = Actor.withModuleRights(() -> records.getObject().lock(STEP, id));
        if (!Actor.current().userId().equals(step.get("assigneeId"))) Actor.current().require(STEP + ".edit");
        if (step.archived()) throw Problem.notFound();
        var values = new HashMap<String, Object>();
        values.put("done", done);
        values.put("doneOn", done ? companies.get().today() : null);
        records.getObject().set(STEP, id, values, done ? "done" : "opened again");
    }

    List<Step> of(UUID employee, UUID assignee) {
        var me = Actor.current().userId();
        return db.resultQuery("""
                SELECT s.id, s.name, e.id, e.name, s.kind, s.assignee_id, u.name, s.due_on, s.done FROM hr.step s JOIN hr.employee e ON e.id = s.employee_id LEFT JOIN platform.app_user u ON u.id = s.assignee_id
                 WHERE s.archived_at IS NULL AND (?::uuid IS NULL OR s.employee_id = ?::uuid) AND (?::uuid IS NULL OR s.assignee_id = ?::uuid AND NOT s.done) ORDER BY s.done, s.due_on, s.id LIMIT 500""", employee, employee, assignee, assignee)
                .fetch(r -> new Step(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, String.class), r.get(7, LocalDate.class), r.get(8, Boolean.class), me != null && me.equals(r.get(5))));
    }
}
