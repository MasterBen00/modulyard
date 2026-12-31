package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.json.JsonMapper;

/** What Zapier, n8n and other programs use to hear about records. */
class HooksTest extends IntegrationTest {

    @LocalServerPort private int port;
    @Autowired private JsonMapper json;
    @Autowired private com.modulyard.platform.internal.jobs.JobWorker worker;

    private HttpResponse<String> ask(String key, String method, String path, Object body) throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                    .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json.writeValueAsString(body))).build(), BodyHandlers.ofString());
        }
    }

    @Test
    void aProgramHearsAboutRecordsWithoutTheirValues() throws Exception {
        var owner = signUp("Hooks");
        var key = owner.post("/api/api-keys", Map.of("name", "Zapier", "roleId", owner.roleId("Manager"))).ok().body().get("key").asString();
        var wish = Map.of("name", "Zapier 7", "type", "organisation.department", "when", "CREATED", "address", "http://127.0.0.1:1/in");
        owner.post("/api/hooks", wish).is(403);
        assertThat(ask(key, "POST", "/api/hooks", Map.of("name", "x", "type", "organisation.department", "when", "DAILY", "address", "http://127.0.0.1:1/in")).statusCode()).isEqualTo(422);
        assertThat(ask(key, "POST", "/api/hooks", Map.of("name", "x", "type", "platform.nothing", "when", "CREATED", "address", "http://127.0.0.1:1/in")).statusCode()).isIn(403, 404);
        var made = json.readTree(ask(key, "POST", "/api/hooks", wish).body());
        assertThat(made.get("secret").asString()).startsWith("mys_");
        var id = Fill.add(owner, "organisation.department", Map.of("name", "Secret plans"));
        worker.runWaiting();
        var message = everything().sql("SELECT message::text FROM platform.automation_run WHERE company_id = ?").param(owner.companyId()).query(String.class).single();
        assertThat(message).contains(id).doesNotContain("Secret plans");
        // The owner sees it among the automations, and a rule made there is not one a key may stop.
        assertThat(owner.get("/api/automations").ok().body().get(0).get("name").asString()).isEqualTo("Zapier 7");
        assertThat(ask(key, "DELETE", "/api/hooks/" + made.get("id").asString(), null).statusCode()).isEqualTo(200);
        assertThat(ask(key, "DELETE", "/api/hooks/" + made.get("id").asString(), null).statusCode()).isEqualTo(404);
        assertThat(ask(key, "GET", "/api/automations", null).statusCode()).isEqualTo(401);
    }

    @Test
    void aHookEndsWithItsKeyAndWithTheRightsOfTheKey() throws Exception {
        var owner = signUp("Hooks end");
        for (var how : java.util.List.of("removed", "expired", "narrowed", "removed while waiting")) {
            var role = Map.of("name", "Program " + how, "permissions", Map.of("organisation.department.view", "ALL"));
            owner.post("/api/roles", role).ok();
            var key = owner.post("/api/api-keys", Map.of("name", how, "roleId", owner.roleId("Program " + how))).ok().body().get("key").asString();
            assertThat(ask(key, "POST", "/api/hooks", Map.of("name", how, "type", "organisation.department", "when", "CREATED", "address", "http://127.0.0.1:1/in")).statusCode()).isEqualTo(200);
            var keyId = everything().sql("SELECT id::text FROM platform.api_key WHERE company_id = ? AND name = ?").params(owner.companyId(), how).query(String.class).single();
            if (how.equals("removed while waiting")) {
                Fill.add(owner, "organisation.department", Map.of("name", "Before " + how));
                worker.runWaiting();
                assertThat(messages(owner)).isEqualTo(1);
            }
            switch (how) {
                case "expired" -> everything().sql("UPDATE platform.api_key SET expires_at = now() - interval '1 minute' WHERE id = ?::uuid").param(keyId).update();
                case "narrowed" -> owner.put("/api/roles/" + owner.roleId("Program " + how), Map.of("name", "Program " + how, "permissions", Map.of("organisation.branch.view", "ALL"))).ok();
                default -> owner.delete("/api/api-keys/" + keyId).ok();
            }
            Fill.add(owner, "organisation.department", Map.of("name", "After " + how));
            worker.runWaiting();
            assertThat(messages(owner)).as(how).isZero();
        }
    }

    private static int messages(Browser owner) {
        return everything().sql("SELECT count(*)::int FROM platform.automation_run WHERE company_id = ? AND message IS NOT NULL").param(owner.companyId()).query(Integer.class).single();
    }
}
