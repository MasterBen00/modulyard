package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProjectRequestsTest extends IntegrationTest {

    private static final List<Map<String, Object>> STEPS = List.of(Map.of("name", "New", "state", "TODO"), Map.of("name", "Writing", "state", "DOING"), Map.of("name", "Drawing", "state", "DOING"), Map.of("name", "Look over", "state", "CHECKING"), Map.of("name", "Printed", "state", "DONE"));

    @Test
    void aFormMakesATaskAndWhoAskedHearsWhenItIsDone() {
        var owner = signUp("Forms");
        var p = new ProjectsDesk(owner);
        var project = p.project("Repairs", Map.of());
        owner.post("/api/records/projects.request_form", Map.of("name", "Bad", "projectId", project, "priority", "NORMAL", "questions", List.of(Map.of("name", "Which", "kind", "CHOICE", "choices", "one")))).is(422);
        var form = Fill.add(owner, "projects.request_form", Map.of("name", "Something is broken", "projectId", project, "userId", p.me, "priority", "HIGH", "dueDays", 3, "open", true, "checklist", "Look at it\nRepair it",
                "questions", List.of(Map.of("name", "Where", "kind", "CHOICE", "choices", "Hall, Kitchen", "needed", true), Map.of("name", "Since", "kind", "DATE"))));
        var code = owner.get("/api/records/projects.request_form/" + form).ok().body().get("record").get("values").get("code").asString();
        var road = "/api/open/projects/ask/" + code;
        var visitor = new Browser();
        var where = visitor.get(road).ok().body().get("questions").get(0).get("id").asString();
        var email = newEmail();
        visitor.post(road, Map.of("title", "Lamp", "name", "Vera", "email", email, "answers", Map.of(where, "Roof"))).is(422);
        visitor.post(road, Map.of("title", "Lamp", "name", "Vera", "email", email, "answers", Map.of(where, "Kitchen"))).ok();
        var row = everything().sql("SELECT t.id::text AS id, t.description, t.priority, (SELECT count(*) FROM projects.task_check c WHERE c.parent_id = t.id) AS checks FROM projects.task t WHERE t.name = 'Lamp' AND t.project_id = ?::uuid").param(project).query().singleRow();
        assertThat((String) row.get("description")).startsWith("Where: Kitchen").contains("Vera, " + email);
        assertThat(row.get("priority")).isEqualTo("HIGH");
        assertThat(row.get("checks")).isEqualTo(2L);
        owner.put("/api/projects/tasks/" + row.get("id"), Map.of("version", 1, "state", "DONE")).ok();
        assertThat(everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ?").param(email).query(String.class).list()).containsExactly("Done: Lamp");
        // Closed to the outside, still there for the people inside.
        owner.put("/api/records/projects.request_form/" + form, Map.of("version", 1, "values", Map.of("open", false))).ok();
        visitor.get(road).is(404);
        assertThat(addMember(owner, "Staff").get("/api/projects/ask").ok().body().size()).isEqualTo(1);
    }

    @Test
    void ownStepsKeepTheirOrderAndTheirRole() {
        var owner = signUp("Steps");
        var p = new ProjectsDesk(owner);
        owner.post("/api/records/projects.workflow", Map.of("name", "Short", "steps", STEPS.subList(0, 3))).is(422);
        var steps = new java.util.ArrayList<>(STEPS);
        steps.set(3, Map.of("name", "Look over", "state", "CHECKING", "roleId", owner.roleId("Manager")));
        var project = p.project("Book", Map.of());
        var task = p.task(project, "Cover", Map.of());
        var flow = Fill.add(owner, "projects.workflow", Map.of("name", "Book", "inOrder", true, "steps", steps));
        var version = owner.get("/api/records/projects.project/" + project).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/projects.project/" + project, Map.of("version", version, "values", Map.of("workflowId", flow))).ok();
        assertThat(step(owner, task)).isEqualTo("New/TODO");
        move(owner, task, "Drawing").is(422);
        move(owner, task, "Writing").ok();
        assertThat(step(owner, task)).isEqualTo("Writing/DOING");
        move(owner, task, "Drawing").ok();
        move(owner, task, "Look over").is(422);
        var manager = addMember(owner, "Manager");
        move(manager, task, "Look over").ok();
        assertThat(step(owner, task)).isEqualTo("Look over/CHECKING");
        // Back is always allowed, and a plain state finds its first step.
        owner.put("/api/projects/tasks/" + task, Map.of("version", version(owner, task), "state", "DOING")).ok();
        assertThat(step(owner, task)).isEqualTo("Writing/DOING");
        assertThat(owner.get("/api/projects/tasks/" + task + "/steps").ok().body().get(3).get("mine").asBoolean()).isFalse();
    }

    private int version(Browser who, String task) { return who.get("/api/records/projects.task/" + task).ok().body().get("record").get("version").asInt(); }
    private Answer move(Browser who, String task, String step) { return who.put("/api/projects/tasks/" + task + "/steps", Map.of("version", version(who, task), "step", step)); }
    private String step(Browser who, String task) {
        var values = who.get("/api/records/projects.task/" + task).ok().body().get("record").get("values");
        return values.get("step").asString() + "/" + values.get("state").asString();
    }
}
