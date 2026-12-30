package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SecurityTaskScopeTest extends IntegrationTest {

    @Autowired private com.modulyard.platform.internal.jobs.JobWorker worker;

    private static final String BRANCHES = "/api/records/organisation.branch";

    @Test
    void myTasksOnlyShowsTasksForRecordsTheAssigneeCanRead() {
        var owner = signUp("Task scopes");
        owner.post("/api/roles", branchRole("ALL")).ok();
        var staff = addMember(owner, "Branch tasks");
        var ownRecord = branch(staff, "Staff branch");
        var otherRecord = branch(owner, "Owner branch");

        staff.post(BRANCHES + "/" + ownRecord + "/tasks", Map.of("title", "Count the chairs")).ok();
        owner.post(BRANCHES + "/" + otherRecord + "/tasks", Map.of(
                "title", "Check the owner's figures", "assigneeId", staff.me().get("userId").asString())).ok();

        owner.put("/api/roles/" + owner.roleId("Branch tasks"), branchRole("OWN")).ok();

        staff.get(BRANCHES + "/" + otherRecord).is(404);
        var tasks = staff.get("/api/my-tasks").ok().body();
        assertThat(tasks.size()).isEqualTo(1);
        assertThat(tasks.get(0).get("recordId").asString()).isEqualTo(ownRecord);
    }

    @Test
    void aTaskCanOnlyBeAssignedToSomeoneWhoCanOpenItsRecord() {
        var owner = signUp("Assign task scopes");
        owner.post("/api/roles", branchRole("OWN")).ok();
        var staff = addMember(owner, "Branch tasks");
        var otherRecord = branch(owner, "Owner branch");

        owner.post(BRANCHES + "/" + otherRecord + "/tasks", Map.of(
                "title", "Review the figures", "assigneeId", staff.me().get("userId").asString())).is(422);
        assertThat(staff.get("/api/notifications").ok().body().get("unread").asInt()).isZero();
    }

    @Test
    void someoneWhoLostTheRecordIsNotRemindedOfItsTask() {
        var owner = signUp("Remind task scopes");
        owner.post("/api/roles", branchRole("ALL")).ok();
        var staff = addMember(owner, "Branch tasks");
        var record = branch(owner, "Owner branch");
        owner.post(BRANCHES + "/" + record + "/tasks", Map.of("title", "Close the deal", "assigneeId", staff.me().get("userId").asString(), "dueOn", "2099-01-01")).ok();
        owner.put("/api/roles/" + owner.roleId("Branch tasks"), branchRole("OWN")).ok();

        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'task_reminder' AND payload ->> 'taskId' = (SELECT id::text FROM platform.record_task WHERE company_id = ?)").param(owner.companyId()).update();
        worker.runWaiting();

        assertThat(staff.get("/api/notifications").ok().body().toString()).doesNotContain("Due today");
        assertThat(everything().sql("SELECT count(*)::int FROM platform.job WHERE kind = 'task_reminder' AND status = 'failed'").query(Integer.class).single()).isZero();
    }

    private static Map<String, Object> branchRole(String view) {
        return Map.of("name", "Branch tasks", "permissions", Map.of(
                "organisation.branch.view", view, "organisation.branch.create", "ALL"));
    }

    private static String branch(Browser browser, String name) {
        return browser.post(BRANCHES, Map.of("name", name)).ok().body().get("id").asString();
    }
}
