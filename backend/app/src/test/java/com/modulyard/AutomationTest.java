package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.connections.Signatures;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AutomationTest extends IntegrationTest {

    private static final String BRANCH = "organisation.branch", DEPARTMENT = "organisation.department";

    @Autowired com.modulyard.platform.internal.jobs.JobWorker worker;

    private static Map<String, Object> rule(String type, String when, String action, Map<String, Object> settings, boolean once, Object... conditions) {
        return new HashMap<>(Map.of("name", "Test rule", "type", type, "startsWhen", when, "conditions", List.of(conditions), "action", action, "settings", settings, "once", once, "active", true));
    }

    private static Map<String, Object> is(String field, Object value) { return Map.of("field", field, "operator", "is", "value", value); }

    @Test
    void trialsAndEarlierVersionsCanBePublishedWithoutRunningStaleWork() {
        var owner = signUp("Versioned rollout");
        var target = Fill.add(owner, DEPARTMENT, Map.of("name", "Sales"));
        var sector = Map.of("field", "name", "operator", "contains", "value", "Sales");
        var first = rule(DEPARTMENT, "SAVED", "TASK", Map.of("title", "First rollout"), false, sector);
        var second = rule(DEPARTMENT, "SAVED", "TASK", Map.of("title", "Second rollout"), false, sector);
        var id = owner.post("/api/automations", first).ok().body().get("id").asString();
        var path = "/api/automations/" + id;
        owner.post("/api/automations/preview", second).ok();
        assertThat(owner.get(path + "/revisions").ok().body()).hasSize(1);
        owner.put(path + "?revision=1", second).ok();
        owner.put(path + "?revision=1", first).is(409);
        everything().sql("""
                INSERT INTO platform.job (company_id, kind, payload) VALUES (?, 'automation', jsonb_build_object(
                    'automation', ?::uuid, 'record', ?::uuid, 'key', uuidv7(), 'revision', 1))
                """).params(owner.companyId(), id, target).update();
        worker.runWaiting();
        var tasks = "/api/records/" + DEPARTMENT + "/" + target + "/tasks";
        assertThat(owner.get(tasks).ok().body()).isEmpty();
        var revisions = owner.get(path + "/revisions").ok().body();
        assertThat(revisions).hasSize(2);
        assertThat(revisions.get(1).get("config").get("settings").get("title").asString()).isEqualTo("First rollout");
        owner.put(path + "?revision=2", revisions.get(1).get("config")).ok();
        Fill.add(owner, DEPARTMENT, Map.of("name", "Support"));
        owner.put("/api/records/" + DEPARTMENT + "/" + target, Map.of("version", 1, "values", Map.of("name", "Sales West"))).ok();
        worker.runWaiting();
        assertThat(owner.get(tasks).ok().body().toString()).contains("First rollout").doesNotContain("Second rollout");
        assertThat(owner.get(path + "/revisions").ok().body()).hasSize(3);
    }

    @Test
    void addsATaskOnlyForRecordsThatFitAndOnlyOnce() {
        var owner = signUp("Rules");
        var id = owner.post("/api/automations", rule(DEPARTMENT, "SAVED", "TASK", Map.of("title", "Welcome {name}", "days", 2), true, is("name", "Sales"))).ok().body().get("id").asString();
        Fill.add(owner, DEPARTMENT, Map.of("name", "Other"));
        var sales = Fill.add(owner, DEPARTMENT, Map.of("name", "Sales"));
        worker.runWaiting();
        assertThat(owner.get("/api/records/" + DEPARTMENT + "/" + sales + "/tasks").ok().body().toString()).contains("Welcome Sales");
        owner.put("/api/records/" + DEPARTMENT + "/" + sales, Map.of("version", 1, "values", Map.of("name", "Sales 2"))).ok();
        owner.put("/api/records/" + DEPARTMENT + "/" + sales, Map.of("version", 2, "values", Map.of("name", "Sales"))).ok();
        worker.runWaiting();
        var runs = owner.get("/api/automations/" + id + "/runs").ok().body();
        assertThat(runs).hasSize(1);
        assertThat(runs.get(0).get("status").asString()).isEqualTo("done");
        assertThat(runs.get(0).get("recordName").asString()).isEqualTo("Sales");
    }

    @Test
    void aRuleThatChangesARecordStartsNoOtherRule() {
        var owner = signUp("Loops");
        owner.post("/api/automations", rule(DEPARTMENT, "SAVED", "FIELD", Map.of("field", "name", "value", "A"), false, is("name", "B"))).ok();
        owner.post("/api/automations", rule(DEPARTMENT, "SAVED", "FIELD", Map.of("field", "name", "value", "B"), false, is("name", "A"))).ok();
        var id = Fill.add(owner, DEPARTMENT, Map.of("name", "A"));
        worker.runWaiting();
        assertThat(owner.get("/api/records/" + DEPARTMENT + "/" + id).ok().body().get("record").get("values").get("name").asString()).isEqualTo("B");
    }

    @Test
    void runsEachMorningForTheRecordsThatFit() {
        var owner = signUp("Mornings");
        Fill.add(owner, DEPARTMENT, Map.of("name", "Sales"));
        Fill.add(owner, DEPARTMENT, Map.of("name", "Stock"));
        owner.post("/api/automations", rule(DEPARTMENT, "DAILY", "NOTICE", Map.of("text", "Look at {name}"), false)).is(422);
        var id = owner.post("/api/automations", rule(DEPARTMENT, "DAILY", "NOTICE", Map.of("text", "Look at {name}"), false, is("name", "Sales"))).ok().body().get("id").asString();
        owner.daily();
        worker.runWaiting();
        owner.daily();
        worker.runWaiting();
        assertThat(owner.get("/api/automations/" + id + "/runs").ok().body()).hasSize(1);
        assertThat(owner.get("/api/notifications").ok().body().toString()).contains("Look at Sales").doesNotContain("Look at Stock");
    }

    @Test
    void sendsASignedMessageToAnotherProgramAndCanRepeatIt() throws Exception {
        record Got(String id, String time, String signature, byte[] body) {}
        var got = Collections.synchronizedList(new ArrayList<Got>());
        var answer = new int[] {500};
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            var h = x.getRequestHeaders();
            got.add(new Got(h.getFirst("X-Modulyard-Id"), h.getFirst("X-Modulyard-Time"), h.getFirst("X-Modulyard-Signature"), x.getRequestBody().readAllBytes()));
            x.sendResponseHeaders(answer[0], -1);
            x.close();
        });
        server.start();
        try {
            var owner = signUp("Hooks");
            var made = owner.post("/api/automations", rule(DEPARTMENT, "CREATED", "WEBHOOK", Map.of("address", "http://127.0.0.1:" + server.getAddress().getPort() + "/in"), false)).ok().body();
            var id = made.get("id").asString();
            var secret = made.get("secret").asString();
            Fill.add(owner, DEPARTMENT, Map.of("name", "Sales"));
            worker.runWaiting();
            var run = owner.get("/api/automations/" + id + "/runs").ok().body().get(0);
            assertThat(run.get("status").asString()).isEqualTo("waiting");
            assertThat(run.get("result").asString()).contains("500");
            assertThat(owner.get("/api/automations").ok().body().toString()).doesNotContain(secret);
            answer[0] = 204;
            // The next try of the job waits ten seconds.
            everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'automation_call' AND company_id = ?::uuid").param(owner.companyId()).update();
            worker.runWaiting();
            assertThat(owner.get("/api/automations/" + id + "/runs").ok().body().get(0).get("status").asString()).isEqualTo("done");
            owner.post("/api/automations/runs/" + run.get("id").asString() + "/repeat").ok();
            worker.runWaiting();
            assertThat(got).hasSize(3);
            assertThat(got.stream().map(Got::id).distinct()).hasSize(1);
            var last = got.getLast();
            assertThat(Signatures.same(Signatures.hmacSha256(secret, (last.time() + ".").getBytes(StandardCharsets.UTF_8), last.body()), last.signature())).isTrue();
            assertThat(new String(last.body(), StandardCharsets.UTF_8)).contains("Sales");
            owner.post("/api/automations/" + id + "/test-call").ok();
            assertThat(got).hasSize(4);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void worksWithTheRightsOfItsMakerAndOnlyManagersMakeRules() {
        var owner = signUp("Rights");
        addMember(owner, "Staff").get("/api/automations").is(403);
        owner.post("/api/automations", rule(DEPARTMENT, "SAVED", "TASK", Map.of("title", "Hi {nothing}"), true)).is(422);
        owner.post("/api/automations", rule(DEPARTMENT, "SAVED", "WEBHOOK", Map.of("address", "ftp://x"), true)).is(422);
        owner.post("/api/automations", rule(DEPARTMENT, "SAVED", "EMAIL", Map.of("title", "a", "text", "b", "to", "no address"), true)).is(422);
        var preview = owner.post("/api/automations/preview", rule(DEPARTMENT, "SAVED", "TASK", Map.of("title", "Hi {name}"), true)).ok().body();
        assertThat(preview.get("matching").asInt()).isZero();
        Fill.add(owner, DEPARTMENT, Map.of("name", "Sales"));
        assertThat(owner.post("/api/automations/preview", rule(DEPARTMENT, "SAVED", "TASK", Map.of("title", "Hi {name}"), true)).ok().body().get("title").asString()).isEqualTo("Hi Sales");
        var id = owner.post("/api/automations", rule(DEPARTMENT, "SAVED", "TASK", Map.of("title", "Hi"), true)).ok().body().get("id").asString();
        var other = signUp("Stranger");
        other.get("/api/automations/" + id + "/runs").is(404);
        other.delete("/api/automations/" + id).is(404);
        owner.delete("/api/automations/" + id).ok();
        assertThat(owner.get("/api/automations").ok().body()).isEmpty();
    }

    @Test
    void emailsDoNotWaitForOtherWork() {
        var company = signUp("Lines").companyId();
        everything().sql("INSERT INTO platform.job (company_id, kind, payload, run_at) SELECT ?::uuid, k, '{}', now() - interval '1 day' FROM unnest(ARRAY['daily', 'not-known', 'email']) k").param(company).update();
        java.util.function.Supplier<List<String>> tried = () -> everything().sql("SELECT kind FROM platform.job WHERE company_id = ?::uuid AND run_at < now() + interval '1 hour' AND created_at >= now() - interval '1 minute' AND kind IN ('daily', 'not-known', 'email') AND attempts > 0 AND payload = '{}' ORDER BY kind").param(company).query(String.class).list();
        worker.runEmails();
        assertThat(tried.get()).contains("email").doesNotContain("daily", "not-known");
        worker.runMorning();
        assertThat(tried.get()).contains("daily").doesNotContain("not-known");
        worker.runOthers();
        assertThat(tried.get()).contains("not-known");
    }
}
