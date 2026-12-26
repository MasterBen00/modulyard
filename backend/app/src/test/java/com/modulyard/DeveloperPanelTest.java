package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class DeveloperPanelTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static JsonNode find(JsonNode view, String name) {
        for (var w : view.get("works")) if (w.get("name").asString().equals(name)) return w;
        throw new AssertionError(name + " is not among the works");
    }

    @Test
    void anOwnerSeesWhatTheLastRequestsAndJobsOfTheirCompanyDid() {
        var owner = signUp("Owner");
        var other = signUp("Other");
        var id = owner.post("/api/records/organisation.department", Map.of("name", "Secret words")).ok();
        assertThat(id).isNotNull();
        owner.get("/api/records/organisation.department/00000000-0000-0000-0000-000000000000");
        addMember(owner, "Staff");
        worker.runWaiting();

        var view = owner.get("/api/developer/work").ok().body();
        assertThat(view.get("on").asBoolean()).isTrue();
        var saved = find(view, "POST /api/records/organisation.department");
        assertThat(saved.get("good").asBoolean()).isTrue();
        assertThat(saved.get("ms").asDouble()).isPositive();
        assertThat(saved.get("queryCount").asInt()).isPositive();
        assertThat(saved.get("queries").toString()).containsIgnoringCase("insert into platform.record_history");
        assertThat(saved.get("checks").toString()).contains("organisation.department.create");
        assertThat(find(view, "GET /api/records/organisation.department/00000000-0000-0000-0000-000000000000").get("result").asString()).isEqualTo("404");
        assertThat(find(view, "email").get("kind").asString()).isEqualTo("JOB");
        // No values, and nothing of itself.
        assertThat(view.toString()).doesNotContain("Secret words").doesNotContain("/api/developer");

        assertThat(other.get("/api/developer/work").ok().body().toString()).doesNotContain("organisation.department");
        addMember(owner, "Manager").get("/api/developer/work").is(403);
    }
}
