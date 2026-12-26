package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A team's own steps for its tasks, who may move a task into a step, and whether a step may be left out. */
@Configuration
class Workflows {

    private record Step(int position, String name, String state, UUID role, String roleName, boolean inOrder) {}

    private static List<Step> steps(DSLContext db, UUID project) {
        return db.resultQuery("SELECT s.position, s.name, s.state, s.role_id, r.name, w.in_order FROM projects.project p JOIN projects.workflow w ON w.id = p.workflow_id JOIN projects.workflow_step s ON s.parent_id = w.id LEFT JOIN platform.role r ON r.id = s.role_id WHERE p.id = ?::uuid ORDER BY s.position", project)
                .fetch(r -> new Step(r.get(0, Integer.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, Boolean.class)));
    }

    private static boolean holds(DSLContext db, UUID role) {
        return db.fetchOne("SELECT 1 FROM platform.membership_role mr JOIN platform.membership m ON m.id = mr.membership_id WHERE m.user_id = ?::uuid AND m.company_id = platform.current_company() AND mr.role_id = ?::uuid LIMIT 1", Actor.current().userId(), role) != null;
    }

    @Bean
    RecordType projectWorkflow(DSLContext db) {
        return RecordType.forSetUp(WORKFLOW, "Workflow", "Workflows", "projects.workflow", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("inOrder", "No step may be left out", Kind.YES_NO),
                Field.lines("steps", "Steps, in order", "projects.workflow_step", Field.text("name", "Step").asRequired(), Field.choice("state", "It means", "TODO", "To do", "DOING", "Doing", "CHECKING", "Checking", "DONE", "Done").asRequired(), Field.link("roleId", "Only this role may move tasks here", Field.ROLE)))
                .beforeSave(d -> {
                    var states = d.lines("steps").stream().map(l -> (String) l.get("state")).toList();
                    if (states.size() > 20) d.problem("steps", "Use at most 20 steps.");
                    // Every state needs a step, as a task can get any state from elsewhere, such as the answer of a client.
                    else if (!states.containsAll(List.of("TODO", "DOING", "CHECKING", "DONE"))) d.problem("steps", "Use at least one step for each of To do, Doing, Checking and Done.");
                    else if (!states.equals(states.stream().sorted(java.util.Comparator.comparing(List.of("TODO", "DOING", "CHECKING", "DONE")::indexOf)).toList())) d.problem("steps", "Put the steps in this order: To do, Doing, Checking, Done.");
                    else if (d.lines("steps").stream().map(l -> String.valueOf(l.get("name")).strip().toLowerCase()).distinct().count() < states.size()) d.problem("steps", "Two steps have the same name.");
                }).afterSave(w -> place(db, "p.workflow_id = ?::uuid", w.id()));
    }

    /** Gives every task of these projects a step that fits its state, when it has none. */
    private static void place(DSLContext db, String which, UUID id) {
        db.execute("""
                UPDATE projects.task t SET step = (SELECT s.name FROM projects.workflow_step s WHERE s.parent_id = p.workflow_id AND s.state = t.state ORDER BY s.position LIMIT 1) FROM projects.project p
                 WHERE p.id = t.project_id AND %s AND NOT EXISTS (SELECT 1 FROM projects.workflow_step s WHERE s.name = t.step AND s.parent_id = p.workflow_id AND s.state = t.state) AND (t.step IS NOT NULL OR p.workflow_id IS NOT NULL)""".formatted(which), id);
    }

    static void project(DSLContext db, Rec project) { place(db, "p.id = ?::uuid", project.id()); }

    /** Runs before the other checks of a task, as it may change the state. */
    static void task(DSLContext db, Draft d) {
        if (d.link("projectId") == null) return;
        var steps = steps(db, d.link("projectId"));
        if (steps.isEmpty()) {
            d.set("step", null);
            return;
        }
        var before = d.before();
        var was = before == null ? null : steps.stream().filter(s -> s.name().equals(before.get("step"))).findFirst().orElse(null);
        var chosen = steps.stream().filter(s -> s.name().equalsIgnoreCase(d.text("step"))).findFirst().orElse(null);
        if (chosen == null && d.get("step") != null && (before == null || !d.get("step").equals(before.get("step")))) d.problem("step", "The steps of this project are: " + String.join(", ", steps.stream().map(Step::name).toList()) + ".");
        var now = chosen != null && (was == null || !chosen.equals(was)) ? chosen
                : was != null && was.state().equals(d.text("state")) ? was
                : steps.stream().filter(s -> s.state().equals(Objects.requireNonNullElse(d.text("state"), "TODO"))).findFirst().orElse(steps.getFirst());
        d.set("step", now.name());
        d.set("state", now.state());
        // What the app does by itself, and the first step of a task, are not held to the rules.
        if (was == null || now.equals(was) || Actor.current().userId() == null) return;
        if (now.role() != null && !holds(db, now.role())) d.problem("state", "Only the role " + now.roleName() + " may move a task to \"" + now.name() + "\".");
        else if (now.inOrder() && now.position() > was.position() + 1) d.problem("state", "The next step is \"" + steps.get(steps.indexOf(was) + 1).name() + "\". No step may be left out.");
    }

    record Shown(String name, String state, boolean mine) {}
    record Move(int version, String step) {}

    @RestController
    @RequestMapping("/api/projects/tasks/{id}/steps")
    static class Web {

        private final DSLContext db;
        private final Records records;

        Web(DSLContext db, Records records) {
            this.db = db;
            this.records = records;
        }

        /** Empty when the project has no workflow. */
        @GetMapping
        @Transactional(readOnly = true)
        public List<Shown> steps(@PathVariable UUID id) {
            return Workflows.steps(db, records.get(TASK, id).link("projectId")).stream().map(s -> new Shown(s.name(), s.state(), s.role() == null || holds(db, s.role()))).toList();
        }

        @PutMapping
        @Transactional
        public void move(@PathVariable UUID id, @RequestBody Move move) {
            var task = records.get(TASK, id);
            if (Workflows.steps(db, task.link("projectId")).stream().noneMatch(s -> s.name().equals(move.step()))) throw Problem.notFound();
            var values = Map.<String, Object>of("step", move.step());
            if (task.lines("people").stream().anyMatch(p -> Actor.current().userId().equals(p.get("userId")))) Actor.withModuleRights(() -> { records.change(TASK, id, move.version(), values); return null; });
            else records.change(TASK, id, move.version(), values);
        }
    }
}
