package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class SprintTest extends IntegrationTest {

    private static final LocalDate TODAY = LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
    private static final String SPRINT = "projects.sprint", BOOKING = "projects.booking";

    @Test
    void openTasksMoveOnWhenASprintEndsAndItsSpeedIsKept() {
        var p = new ProjectsDesk(signUp("Sprints"));
        var project = p.project("App", Map.of());
        var other = p.project("Site", Map.of());
        var one = Fill.add(p.owner, SPRINT, Map.of("name", "One", "projectId", project, "startsOn", TODAY.minusDays(1)));
        assertThat(p.get(SPRINT, one).get("endsOn").asString()).isEqualTo(TODAY.plusDays(12).toString());
        var two = Fill.add(p.owner, SPRINT, Map.of("name", "Two", "projectId", project, "startsOn", TODAY.plusDays(13)));
        var big = p.task(project, "Big", Map.of("points", 5, "sprintId", one));
        var small = p.task(project, "Small", Map.of("points", 3, "sprintId", one));
        p.task(project, "No points", Map.of("sprintId", one));
        p.task(project, "Later", Map.of("points", 8));
        p.owner.post("/api/records/projects.task", Map.of("name", "Wrong", "projectId", other, "sprintId", one)).is(422);
        p.act(SPRINT, one, "start").ok();
        p.act(SPRINT, two, "start").is(409);
        ProjectsDesk.change(p.owner, "projects.task", big, Map.of("state", "DONE")).ok();
        var board = p.owner.get("/api/projects/" + project + "/sprints").ok().body();
        assertThat(board.get("sprints").get(0).get("points").asInt()).isEqualTo(9);
        assertThat(board.get("sprints").get(0).get("done").asInt()).isEqualTo(5);
        assertThat(board.get("backlog")).hasSize(1);
        assertThat(board.get("speed").isNull()).isTrue();
        var days = board.get("burn").get("days");
        assertThat(days).hasSize(14);
        assertThat(List.of(days.get(0).get("left").asInt(), days.get(1).get("left").asInt())).containsExactly(9, 4);
        assertThat(days.get(2).get("left").isNull()).isTrue();

        p.act(SPRINT, one, "finish").ok();
        assertThat(p.get("projects.task", small).get("sprintId").asString()).isEqualTo(two);
        assertThat(p.get("projects.task", big).get("sprintId").asString()).isEqualTo(one);
        assertThat(p.get(SPRINT, one).get("leftPoints").asInt()).isEqualTo(4);
        p.owner.post("/api/records/projects.task", Map.of("name", "Too late", "projectId", project, "sprintId", one)).is(422);
        // A task that is opened again waits in the backlog.
        ProjectsDesk.change(p.owner, "projects.task", big, Map.of("state", "DOING")).ok();
        board = p.owner.get("/api/projects/" + project + "/sprints").ok().body();
        assertThat(board.get("backlog")).hasSize(2);
        assertThat(board.get("speed").asInt()).isEqualTo(5);
        assertThat(board.get("past").get(0).get("planned").asInt()).isEqualTo(9);
    }

    @Test
    void theTeamPlanCountsBookingsAndDaysAway() {
        var p = new ProjectsDesk(signUp("Team plan"));
        p.owner.put("/api/projects/settings", Map.of("rate", 100, "costRate", 40, "weekHours", 40, "approveOwn", false)).ok();
        var eve = addMember(p.owner, "Staff");
        var her = eve.me().get("userId").asString();
        var monday = TODAY.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        var project = p.project("Move", Map.of());
        p.owner.post("/api/records/" + BOOKING, Map.of("userId", her, "projectId", project, "startsOn", monday, "endsOn", monday.minusDays(1), "hours", 10)).is(422);
        Fill.add(p.owner, BOOKING, Map.of("userId", her, "projectId", project, "startsOn", monday, "endsOn", monday.plusDays(8), "hours", 30));
        Fill.add(p.owner, BOOKING, Map.of("userId", her, "projectId", p.project("Second", Map.of()), "startsOn", monday, "endsOn", monday.plusDays(4), "hours", 15));
        assertThat(everything().sql("SELECT count(*) FROM platform.notification WHERE user_id = ?::uuid AND text LIKE 'You are booked: %'").param(her).query(Long.class).single()).isEqualTo(2);

        // Approved leave of the module "hr.leave_request" leaves less room. Nobody sees why.
        var hr = new HrDesk(p.owner);
        var type = hr.leaveType("Sick leave", "mayOverdraw", true);
        var employee = hr.person("Eve", eve);
        var leave = Fill.add(p.owner, "hr.leave_request", Map.of("employeeId", employee, "leaveTypeId", type, "startsOn", monday, "endsOn", monday));
        everything().sql("UPDATE hr.leave_request SET state = 'APPROVED' WHERE id = ?::uuid").param(leave).update();
        var plan = p.owner.get("/api/projects/team?from=" + monday.plusDays(2)).ok().body();
        assertThat(plan.get("from").asString()).isEqualTo(monday.toString());
        assertThat(plan.toString()).doesNotContain("Sick");
        var weeks = of(plan, her).get("weeks");
        assertThat(weeks.get(0).get("room").asDouble()).isEqualTo(32);
        assertThat(weeks.get(0).get("booked").asDouble()).isEqualTo(36);
        assertThat(weeks.get(0).get("away").asInt()).isEqualTo(1);
        // Two of five days of the second week.
        assertThat(weeks.get(1).get("booked").asDouble()).isEqualTo(12);
        assertThat(of(plan, p.me).get("weeks").get(0).get("room").asDouble()).isEqualTo(40);
        eve.get("/api/projects/team").is(403);
    }
    private static JsonNode of(JsonNode plan, String user) {
        for (var person : plan.get("people")) if (person.get("id").asString().equals(user)) return person;
        throw new AssertionError("Not in the plan");
    }
}
