package com.modulyard.projects.internal;

import static com.modulyard.platform.reports.Report.*;
import static com.modulyard.projects.Projects.LOG;
import static com.modulyard.projects.Projects.PROJECT;
import static com.modulyard.projects.Projects.TASK;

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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What may go wrong, what did, what was decided and what the client wants changed. Also how the plan moves. */
@Configuration
class ProjectLog {

    private static final List<String> HOW_MUCH = List.of("LOW", "MEDIUM", "HIGH");
    private static final String[] LEVELS = {"LOW", "Low", "MEDIUM", "Medium", "HIGH", "High"};

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    ProjectLog(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    @Bean
    RecordType projectLogEntry() {
        return new RecordType(LOG, "Risk, issue, decision or change", "Risks, issues and changes", "projects.log", "name", Field.text("name", "What").asRequired().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(),
                Field.choice("kind", "Kind", "RISK", "Risk, may happen", "ISSUE", "Issue, happened", "DECISION", "Decision", "CHANGE", "Change of the plan").startingWith("RISK").asRequired(),
                Field.choice("state", "State", "OPEN", "Open", "DONE", "Closed", "ACCEPTED", "Accepted", "REFUSED", "Refused").asReadOnly(), Field.choice("likelihood", "How likely", LEVELS).hiddenInList(), Field.choice("impact", "How bad", LEVELS).hiddenInList(),
                Field.of("weight", "Weight, 1 to 9", Kind.WHOLE_NUMBER).asReadOnly(), Field.link("personId", "Who deals with it", Field.MEMBER), Field.of("dueOn", "By", Kind.DATE), Field.of("about", "Details", Kind.LONG_TEXT).hiddenInList(),
                Field.of("answer", "What we do about it, or what was decided", Kind.LONG_TEXT).hiddenInList(), Field.of("price", "Change: added to the fixed price", Kind.MONEY).hiddenInList().sensitive(ProjectsTypes.MONEY),
                Field.of("hours", "Change: added hours", Kind.DECIMAL).hiddenInList(), Field.of("newEnd", "Change: new end of the project", Kind.DATE).hiddenInList(), Field.of("closedOn", "Closed on", Kind.DATE).asReadOnly().hiddenInList())
                .sortedBy("-weight").beforeSave(this::check).lockedWhen(r -> r.is("state", "ACCEPTED") || r.is("state", "REFUSED") ? Optional.of("This was answered. Make a new change instead.") : Optional.empty())
                .printed(r -> "Project log", r -> null, "price", "hours", "likelihood", "impact", "weight", "ownerId")
                .action(new Action("close", "Close", LOG + ".edit", false, r -> r.is("state", "OPEN") && !r.is("kind", "CHANGE"), r -> state(r, "DONE", "closed")))
                .action(new Action("again", "Open again", LOG + ".edit", false, r -> r.is("state", "DONE"), r -> state(r, "OPEN", "opened again")))
                .action(new Action("accept", "Accept, and change the project", PROJECT + ".edit", true, ProjectLog::asked, this::accept))
                .action(new Action("refuse", "Refuse", PROJECT + ".edit", true, ProjectLog::asked, r -> state(r, "REFUSED", "refused")));
    }

    private static boolean asked(Rec r) { return r.is("state", "OPEN") && r.is("kind", "CHANGE"); }

    private void check(Draft d) {
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("kind", "RISK");
        boolean change = "CHANGE".equals(d.text("kind"));
        if (!change) for (var name : List.of("price", "hours", "newEnd")) if (d.get(name) != null) d.problem(name, "Only a change has this.");
        if (change && "DONE".equals(d.text("state"))) d.problem("kind", "This is closed. Open it again first.");
        if ("RISK".equals(d.text("kind"))) {
            d.setIfEmpty("likelihood", "MEDIUM");
            d.setIfEmpty("impact", "MEDIUM");
        }
        d.set("weight", d.get("impact") == null ? null : (Object) ((HOW_MUCH.indexOf(d.text("impact")) + 1) * (d.get("likelihood") == null ? 3 : HOW_MUCH.indexOf(d.text("likelihood")) + 1)));
        if (d.get("projectId") != null && !d.isNew() && !d.get("projectId").equals(d.before().get("projectId"))) d.problem("projectId", "This stays with its project.");
    }

    private void state(Rec r, String state, String word) {
        var values = new HashMap<String, Object>();
        values.put("state", state);
        values.put("closedOn", state.equals("OPEN") ? null : companies.get().today());
        records.getObject().set(LOG, r.id(), values, word);
    }

    private void accept(Rec r) {
        var project = records.getObject().lock(PROJECT, r.link("projectId"));
        if (project.is("state", "DONE") || project.is("state", "CANCELLED")) throw Problem.conflict("The project is closed. Open it again first.");
        var values = new HashMap<String, Object>();
        if (r.get("price") != null) {
            if (!project.is("billing", "FIXED")) throw Problem.conflict("Only a project with a fixed price can get another price. Leave the price of this change empty.");
            values.put("price", sum(project.number("price"), r.number("price")));
        }
        if (r.get("hours") != null) values.put("budgetHours", sum(project.number("budgetHours"), r.number("hours")));
        if (r.get("newEnd") != null) values.put("endsOn", r.get("newEnd"));
        for (var name : List.of("price", "budgetHours")) if (values.get(name) instanceof BigDecimal n && n.signum() < 0) throw Problem.conflict("This takes off more than the project has.");
        if (r.get("newEnd") != null && r.date("newEnd").isBefore(project.date("startsOn"))) throw Problem.conflict("The new end is before the project starts.");
        if (!values.isEmpty()) records.getObject().set(PROJECT, project.id(), values, "changed: " + r.text("name"));
        state(r, "ACCEPTED", "accepted");
    }

    /** Keeps the ends the tasks have now, to compare with later. */
    void savePlan(Rec project) {
        int kept = db.execute("UPDATE projects.task SET saved_due_on = due_on WHERE project_id = ?::uuid AND archived_at IS NULL AND due_on IS NOT NULL", project.id());
        if (kept == 0) throw Problem.conflict("No task has a due date yet.");
        records.getObject().set(PROJECT, project.id(), Map.of("planSavedOn", companies.get().today()), "plan saved");
    }

    // ---- reports

    @Bean
    Report projectPortfolio() {
        return new Report("projects.portfolio", "All projects at a glance", "How far each open project is, and what stands in its way. Weight is how likely times how bad, up to 9.", ProjectsTypes.REPORTS, List.of(Field.link("manager", "Manager", Field.MEMBER)), a -> {
            var sheet = sheet(text("Project"), text("Manager"), text("State"), date("Ends"), number("Tasks done %"), number("Late tasks"), number("Hours used %"), number("Open risks and issues"), number("Highest weight"), number("Changes waiting"));
            var today = companies.get().today();
            db.fetch("""
                    SELECT p.id, p.name, u.name, CASE p.state WHEN 'PLANNED' THEN 'Planned' WHEN 'PAUSED' THEN 'On hold' ELSE 'Active' END, p.ends_on, t.done, t.late,
                           CASE WHEN p.budget_hours > 0 THEN round(100 * coalesce((SELECT sum(e.hours) FROM projects.time_entry e WHERE e.project_id = p.id AND e.archived_at IS NULL AND e.state <> 'CORRECTED' AND (e.state = 'APPROVED' OR e.corrects_id IS NULL)), 0) / p.budget_hours) END,
                           l.open, l.weight, l.changes
                      FROM projects.project p JOIN platform.app_user u ON u.id = p.manager_id
                      CROSS JOIN LATERAL (SELECT round(100.0 * count(*) FILTER (WHERE k.state = 'DONE') / nullif(count(*), 0)) AS done, count(*) FILTER (WHERE k.state <> 'DONE' AND k.due_on < ?::date) AS late FROM projects.task k WHERE k.project_id = p.id AND k.archived_at IS NULL) t
                      CROSS JOIN LATERAL (SELECT count(*) FILTER (WHERE g.kind IN ('RISK', 'ISSUE')) AS open, max(g.weight) FILTER (WHERE g.kind IN ('RISK', 'ISSUE')) AS weight, count(*) FILTER (WHERE g.kind = 'CHANGE') AS changes FROM projects.log g WHERE g.project_id = p.id AND g.state = 'OPEN' AND g.archived_at IS NULL) l
                     WHERE p.archived_at IS NULL AND p.state NOT IN ('DONE', 'CANCELLED') AND (?::uuid IS NULL OR p.manager_id = ?::uuid) ORDER BY t.late DESC, p.ends_on NULLS LAST, p.name""", today, a.link("manager"), a.link("manager"))
                    .forEach(r -> sheet.row(0, "/r/" + PROJECT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4, LocalDate.class), figure(r.get(5)), figure(r.get(6)), figure(r.get(7)), figure(r.get(8)), figure(r.get(9)), figure(r.get(10))));
            return sheet.done();
        });
    }

    private static BigDecimal figure(Object value) { return value == null ? null : new BigDecimal(value.toString()); }

    /** One task, with when it will be done as things stand. A task starts after all it waits for, and an open one is not done before today. */
    private static final class Step {
        UUID id;
        String name;
        boolean done;
        LocalDate starts, due, saved, end;
        long days;
        final List<Step> waits = new ArrayList<>(), next = new ArrayList<>();
        LocalDate latest;

        LocalDate end(LocalDate today) {
            if (end != null) return end;
            if (done) return end = due;
            var start = starts;
            for (var w : waits) if (!w.end(today).isBefore(start)) start = w.end(today).plusDays(1);
            end = start.plusDays(days - 1);
            return end = end.isBefore(today) ? today : end;
        }

        LocalDate latest(LocalDate last) {
            if (latest != null) return latest;
            latest = last;
            for (var n : next) if (!n.done && n.latest(last).minusDays(n.days).isBefore(latest)) latest = n.latest(last).minusDays(n.days);
            return latest;
        }
    }

    @Bean
    Report projectPath() {
        return new Report("projects.path", "Longest chain and delays", "When each task will be done as things stand, and how many days it can slip before the whole project ends later. Tasks with no spare days decide the end. Days are calendar days.", TASK + ".view",
                List.of(Field.link("project", "Project", PROJECT).asRequired()), a -> {
            var today = companies.get().today();
            var steps = new LinkedHashMap<UUID, Step>();
            for (var r : db.fetch("SELECT id, name, state = 'DONE', coalesce(starts_on, due_on, ?::date), coalesce(CASE WHEN state = 'DONE' THEN done_on END, due_on), saved_due_on, CASE WHEN starts_on IS NULL OR due_on IS NULL THEN 1 ELSE due_on - starts_on + 1 END FROM projects.task WHERE project_id = ?::uuid AND archived_at IS NULL ORDER BY due_on NULLS LAST, id",
                    today, a.link("project"))) {
                var step = new Step();
                step.id = r.get(0, UUID.class);
                step.name = r.get(1, String.class);
                step.done = r.get(2, Boolean.class);
                step.starts = r.get(3, LocalDate.class);
                step.due = r.get(4, LocalDate.class);
                step.saved = r.get(5, LocalDate.class);
                step.days = r.get(6, Long.class);
                if (step.done && step.due == null) step.due = step.starts;
                steps.put(step.id, step);
            }
            for (var r : db.fetch("SELECT w.parent_id, w.task_id FROM projects.task_wait w JOIN projects.task t ON t.id = w.parent_id WHERE t.project_id = ?::uuid", a.link("project"))) {
                var step = steps.get(r.get(0, UUID.class));
                var first = steps.get(r.get(1, UUID.class));
                if (step == null || first == null) continue;
                step.waits.add(first);
                first.next.add(step);
            }
            var sheet = sheet(text("Task"), date("Planned end"), date("Expected end"), number("Days later than planned"), number("Spare days"), date("End in the saved plan"), number("Days moved since then"));
            var last = steps.values().stream().filter(s -> !s.done).map(s -> s.end(today)).max(LocalDate::compareTo).orElse(null);
            var planned = steps.values().stream().filter(s -> !s.done && s.due != null).map(s -> s.due).max(LocalDate::compareTo).orElse(null);
            for (var s : steps.values()) {
                var end = s.end(today);
                sheet.row(0, "/r/" + TASK + "/" + s.id, s.name + (s.done ? ", done" : ""), s.due, end, s.due == null ? null : ChronoUnit.DAYS.between(s.due, end), s.done ? null : ChronoUnit.DAYS.between(end, s.latest(last)), s.saved, s.saved == null ? null : ChronoUnit.DAYS.between(s.saved, end));
            }
            if (last != null) sheet.note("As things stand, the project is done on " + companies.get().date(last) + (planned != null && last.isAfter(planned) ? ", " + ChronoUnit.DAYS.between(planned, last) + " days later than planned." : "."));
            return sheet.done();
        });
    }
}
