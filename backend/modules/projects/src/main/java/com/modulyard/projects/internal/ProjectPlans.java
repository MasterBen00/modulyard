package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The rules of projects, templates and tasks. */
@Component
class ProjectPlans {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Notifications notifications;

    // The record store needs every record type first, so these rules can only ask for it later.
    ProjectPlans(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.notifications = notifications;
    }

    /** The whole record, whatever this person may see. For rules, never for answers. */
    Rec recordOf(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().get(type, id)); }
    Rec project(UUID id) { return recordOf(PROJECT, id); }
    Rec task(UUID id) { return recordOf(TASK, id); }

    // ---- projects

    void checkProject(Draft draft) {
        draft.setIfEmpty("state", "ACTIVE");
        draft.setIfEmpty("managerId", Actor.current().userId());
        draft.setIfEmpty("startsOn", companies.get().today());
        var template = draft.isNew() && draft.get("templateId") != null ? recordOf(TEMPLATE, draft.link("templateId")) : null;
        if (template != null) for (var name : List.of("billing", "budgetHours", "description")) draft.setIfEmpty(name, template.get(name));
        draft.setIfEmpty("billing", "TIME");
        if (draft.get("endsOn") != null && draft.date("endsOn").isBefore(draft.date("startsOn"))) draft.problem("endsOn", "This is before the start.");
        for (var name : List.of("price", "budget", "budgetHours")) notBelowZero(draft, name);
        twice(draft, "members", "userId", "This person is listed twice.");
        if (!draft.isNew() && !Objects.equals(draft.get("templateId"), draft.before().get("templateId"))) draft.problem("templateId", "A template is only used when the project is made.");
        if (draft.get("name") == null || draft.get("managerId") == null || !draft.problems().isEmpty()) return;
        if (draft.isNew()) {
            draft.set("number", numbers.next("PRJ", companies.get().today()));
            draft.set("costCentreId", Actor.withModuleRights(() -> records.getObject().make(Accounting.COST_CENTRE, Map.of("name", label(draft)))));
        } else if (!draft.get("name").equals(draft.before().get("name"))) {
            records.getObject().set(Accounting.COST_CENTRE, draft.link("costCentreId"), Map.of("name", label(draft)), "renamed with its project");
        }
    }

    private static String label(Draft project) { return project.text("number") + " " + project.text("name"); }

    void afterProject(Rec project) {
        if (project.version() == 1 && project.get("templateId") != null) fromTemplate(project);
    }

    private void fromTemplate(Rec project) {
        var lines = recordOf(TEMPLATE, project.link("templateId")).lines("lines");
        var made = new ArrayList<UUID>();
        for (var line : lines) {
            var start = project.date("startsOn").plusDays((Integer) line.get("startDay"));
            var values = new HashMap<String, Object>(Map.of("name", line.get("name"), "projectId", project.id(), "startsOn", start, "dueOn", start.plusDays((Integer) line.get("days") - 1L)));
            values.put("plannedHours", line.get("plannedHours"));
            values.put("milestone", line.get("milestone"));
            if (line.get("partOf") != null) values.put("partOfId", made.get((Integer) line.get("partOf") - 1));
            if (line.get("waitsFor") != null) values.put("waits", List.of(Map.of("taskId", made.get((Integer) line.get("waitsFor") - 1))));
            made.add(Actor.withModuleRights(() -> records.getObject().make(TASK, values)));
        }
    }

    void checkTemplate(Draft draft) {
        draft.setIfEmpty("billing", "TIME");
        notBelowZero(draft, "budgetHours");
        var lines = draft.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var place = "lines." + i + ".";
            line.putIfAbsent("startDay", 0);
            line.putIfAbsent("days", 1);
            if ((Integer) line.get("startDay") < 0) draft.problem(place + "startDay", "Use 0 for the first day.");
            if ((Integer) line.get("days") < 1) draft.problem(place + "days", "Use at least 1.");
            if (line.get("plannedHours") != null && ((java.math.BigDecimal) line.get("plannedHours")).signum() < 0) draft.problem(place + "plannedHours", "This cannot be below zero.");
            for (var name : List.of("waitsFor", "partOf")) {
                if (line.get(name) != null && ((Integer) line.get(name) < 1 || (Integer) line.get(name) > i)) draft.problem(place + name, "Use the number of a line above this one.");
            }
        }
    }

    /** Keeps the shape of a project that went well: its open and finished tasks, without people or dates. */
    void saveAsTemplate(Rec project) {
        var tasks = db.fetch("SELECT id FROM projects.task WHERE project_id = ?::uuid AND archived_at IS NULL ORDER BY coalesce(starts_on, due_on) NULLS LAST, id LIMIT 501", project.id()).getValues(0, UUID.class).stream().map(this::task).toList();
        if (tasks.size() > 500) throw Problem.invalid("A template can hold at most 500 tasks.");
        // A line can only point at one above it, so what others need comes first.
        var sorted = new LinkedHashMap<UUID, Rec>();
        var left = new ArrayList<>(tasks);
        while (!left.isEmpty()) {
            var ids = left.stream().map(Rec::id).toList();
            var next = left.stream().filter(t -> !ids.contains(t.link("partOfId")) && t.lines("waits").stream().noneMatch(w -> ids.contains(w.get("taskId")))).findFirst().orElse(left.getFirst());
            sorted.put(next.id(), next);
            left.remove(next);
        }
        var order = new ArrayList<>(sorted.keySet());
        var lines = new ArrayList<Map<String, Object>>();
        for (var task : sorted.values()) {
            var start = task.date("startsOn") != null ? task.date("startsOn") : task.date("dueOn");
            var line = new HashMap<String, Object>(Map.of("name", task.get("name"), "startDay", start == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(project.date("startsOn"), start)),
                    "days", start == null || task.get("dueOn") == null ? 1 : ChronoUnit.DAYS.between(start, task.date("dueOn")) + 1, "milestone", task.yes("milestone")));
            line.put("plannedHours", task.get("plannedHours"));
            if (order.indexOf(task.link("partOfId")) >= 0) line.put("partOf", order.indexOf(task.link("partOfId")) + 1);
            task.lines("waits").stream().map(w -> order.indexOf(w.get("taskId"))).filter(i -> i >= 0 && i < lines.size()).max(Integer::compare).ifPresent(i -> line.put("waitsFor", i + 1));
            lines.add(line);
        }
        var values = new HashMap<String, Object>(Map.of("name", project.get("name"), "billing", project.get("billing"), "lines", lines));
        values.put("budgetHours", project.get("budgetHours"));
        values.put("description", project.get("description"));
        records.getObject().create(TEMPLATE, values);
    }

    // ---- tasks

    void checkTask(Draft draft) {
        draft.setIfEmpty("state", "TODO");
        draft.setIfEmpty("priority", "NORMAL");
        var before = draft.before();
        var project = draft.link("projectId");
        if (project == null) return;
        if (before != null && !project.equals(before.get("projectId"))) draft.problem("projectId", "A task stays in its project. Make a new one there instead.");
        if (draft.get("startsOn") != null && draft.get("dueOn") != null && draft.date("dueOn").isBefore(draft.date("startsOn"))) draft.problem("dueOn", "This is before the start.");
        notBelowZero(draft, "plannedHours");
        if (draft.get("amount") != null) {
            if (draft.number("amount").signum() <= 0) draft.problem("amount", "This must be more than zero.");
            else if (!draft.yes("milestone")) draft.problem("amount", "Only a milestone has an amount to bill.");
        }
        if (before != null && (!same(before, draft, "amount") || !same(before, draft, "milestone"))) {
            ProjectBilling.invoiceOfMilestone(db, before.id()).ifPresent(invoice -> draft.problem("amount", "This milestone is on " + invoice + "."));
        }
        if (draft.get("repeats") != null) {
            draft.setIfEmpty("every", 1);
            if (draft.get("dueOn") == null) draft.problem("dueOn", "Set a due date, so it is clear when the next one is due.");
            if ((Integer) draft.get("every") < 1 || (Integer) draft.get("every") > 366) draft.problem("every", "Use between 1 and 366.");
        }
        twice(draft, "people", "userId", "This person is listed twice.");
        twice(draft, "waits", "taskId", "This task is listed twice.");
        checkPlace(draft, project);
        Sprints.checkTask(db, draft);
        if (!draft.yes("clientSees") && "ASKED".equals(draft.get("clientAnswer"))) draft.set("clientAnswer", null);
        if (!draft.problems().isEmpty()) return;
        boolean done = draft.get("state").equals("DONE");
        if (done && (before == null || !before.get("state").equals("DONE"))) {
            var ids = draft.lines("waits").stream().map(w -> (UUID) w.get("taskId")).toArray(UUID[]::new);
            var open = db.fetchOne("SELECT name FROM projects.task WHERE id = ANY(?::uuid[]) AND state <> 'DONE' AND archived_at IS NULL ORDER BY id LIMIT 1", (Object) ids);
            if (open != null) draft.problem("state", "Finish \"" + open.get(0, String.class) + "\" first. This task waits for it.");
            draft.set("doneOn", companies.get().today());
        } else if (!done) draft.set("doneOn", null);
        if (before != null) tell(before.id(), draft.text("name"), people(draft.lines("people")), people(before.lines("people")));
    }

    /** The parent and the tasks this one waits for are in the same project, and no path leads back here. */
    private void checkPlace(Draft draft, UUID project) {
        var before = draft.before();
        var part = draft.link("partOfId");
        var waits = draft.lines("waits").stream().map(w -> (UUID) w.get("taskId")).toList();
        if (part != null && !project.equals(projectOf(part))) draft.problem("partOfId", "Choose a task of the same project.");
        for (int i = 0; i < waits.size(); i++) if (waits.get(i) != null && !project.equals(projectOf(waits.get(i)))) draft.problem("waits." + i + ".taskId", "Choose a task of the same project.");
        // Nothing points at a new task yet, so only a change can close a circle.
        if (before == null || !draft.problems().isEmpty()) return;
        boolean moved = part != null && !part.equals(before.get("partOfId"));
        var old = before.lines("waits").stream().map(w -> w.get("taskId")).toList();
        if (!moved && old.containsAll(waits)) return;
        oneAtATime(project);
        if (moved && leadsTo("SELECT id AS here, part_of_id AS there FROM projects.task", part, before.id())) draft.problem("partOfId", "This would make a circle: that task is part of this one.");
        for (int i = 0; i < waits.size(); i++) {
            if (leadsTo("SELECT parent_id AS here, task_id AS there FROM projects.task_wait", waits.get(i), before.id())) draft.problem("waits." + i + ".taskId", "This would make a circle: that task already waits for this one.");
        }
    }

    private UUID projectOf(UUID task) {
        var row = db.fetchOne("SELECT project_id FROM projects.task WHERE id = ?::uuid", task);
        return row == null ? null : row.get(0, UUID.class);
    }

    private boolean leadsTo(String steps, UUID from, UUID to) {
        return db.fetchSingle("WITH RECURSIVE step AS (" + steps + "), path AS (SELECT ?::uuid AS id UNION SELECT s.there FROM path p JOIN step s ON s.here = p.id WHERE s.there IS NOT NULL) SELECT EXISTS (SELECT 1 FROM path WHERE id = ?::uuid)", from, to).get(0, Boolean.class);
    }

    /**
     * Two people linking tasks at the same moment could each make half of a circle. This task is already locked, so waiting
     * for long could make both wait for each other. The second one gives up instead.
     */
    private void oneAtATime(UUID project) {
        for (int i = 0; i < 10; i++) {
            if (db.fetchSingle("SELECT pg_try_advisory_xact_lock(hashtextextended(?, 0))", "projects.waits " + project).get(0, Boolean.class)) return;
            db.fetch("SELECT pg_sleep(0.05)");
        }
        throw Problem.conflict("Someone else is linking tasks of this project right now. Try again.");
    }

    void afterTask(Rec task) {
        if (task.version() == 1) tell(task.id(), task.text("name"), people(task.lines("people")), List.of());
        if (!"DONE".equals(task.get("state")) || task.get("repeats") == null || task.get("nextId") != null) return;
        var today = companies.get().today();
        var due = task.date("dueOn");
        var next = due;
        for (int i = 1; next.equals(due) || next.isBefore(today); i++) next = later(due, task.text("repeats"), (Integer) task.get("every") * i);
        if (task.get("repeatUntil") != null && next.isAfter(task.date("repeatUntil"))) return;
        var values = new HashMap<String, Object>();
        for (var name : List.of("name", "projectId", "partOfId", "priority", "labels", "plannedHours", "points", "notBillable", "repeats", "every", "repeatUntil", "description", "ownerId")) values.put(name, task.get(name));
        values.put("dueOn", next);
        if (task.get("startsOn") != null) values.put("startsOn", next.minusDays(ChronoUnit.DAYS.between(task.date("startsOn"), due)));
        values.put("people", task.lines("people").stream().map(p -> Map.of("userId", p.get("userId"))).toList());
        values.put("checklist", task.lines("checklist").stream().map(c -> Map.of("text", c.get("text"))).toList());
        var id = Actor.withModuleRights(() -> records.getObject().make(TASK, values));
        records.getObject().set(TASK, task.id(), Map.of("nextId", id), "made the next one");
    }

    private static LocalDate later(LocalDate day, String repeats, int times) {
        return switch (repeats) { case "DAILY" -> day.plusDays(times); case "WEEKLY" -> day.plusWeeks(times); default -> day.plusMonths(times); };
    }

    private static List<UUID> people(List<Map<String, Object>> lines) { return lines.stream().map(l -> (UUID) l.get("userId")).filter(Objects::nonNull).toList(); }

    private void tell(UUID task, String name, List<UUID> now, List<UUID> before) {
        var added = new ArrayList<>(now);
        added.removeAll(before);
        if (!added.isEmpty()) notifications.send(Notifications.Kind.TASK, added, "You are on the task \"" + name + "\"", TASK, task);
    }

    void archiveTask(Rec task) {
        ProjectBilling.invoiceOfMilestone(db, task.id()).ifPresent(invoice -> { throw Problem.conflict("This milestone is on " + invoice + "."); });
        if (db.fetchOne("SELECT 1 FROM projects.task WHERE part_of_id = ?::uuid AND archived_at IS NULL LIMIT 1", task.id()) != null) throw Problem.conflict("Archive its subtasks first.");
    }

    // ---- shared

    private static boolean same(Rec before, Draft draft, String field) {
        var a = before.get(field);
        var b = draft.get(field);
        return a instanceof java.math.BigDecimal x && b instanceof java.math.BigDecimal y ? x.compareTo(y) == 0 : Objects.equals(a, b);
    }

    static void notBelowZero(Draft draft, String field) {
        if (draft.number(field) != null && draft.number(field).signum() < 0) draft.problem(field, "This cannot be below zero.");
    }

    private static void twice(Draft draft, String lines, String field, String message) {
        var seen = new HashSet<Object>();
        for (int i = 0; i < draft.lines(lines).size(); i++) {
            var value = draft.lines(lines).get(i).get(field);
            if (value != null && !seen.add(value)) draft.problem(lines + "." + i + "." + field, message);
        }
    }
}
