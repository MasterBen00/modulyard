package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.connections.Signatures;
import com.modulyard.platform.internal.jobs.JobWorker;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ConnectionsTest extends IntegrationTest {

    @Autowired JobWorker worker;
    @Autowired Connections connections;

    @TestConfiguration
    static class PagedList {
        @Bean Connector testPagedList(OutsideWeb web, JsonMapper json) {
            return new Connector() {
                public String key() { return "test-paged-list"; }
                public String title() { return "Paged test list"; }
                public Kind kind() { return Kind.LIST; }
                public List<Setting> settings() { return List.of(new Setting("address", "Address", false)); }
                public Map<String, Object> call(Call call) { return Map.of(); }
                public List<Feed> feeds() { return List.of(new Feed("rows", "Rows", null)); }
                public Page pull(Call call, String feed, String cursor) throws Exception {
                    var response = web.get(call.settings().get("address") + (cursor == null ? "" : "?page=" + cursor), Map.of(), 1000);
                    var item = json.readTree(response.body());
                    return new Page(List.of(new Item(item.get("id").asString(), Map.of("name", item.get("name").asString()))),
                            cursor == null ? "2" : null, cursor == null);
                }
            };
        }
    }

    private static String connect(Browser owner, String connector, Map<String, String> settings) {
        return owner.post("/api/connections", Map.of("connector", connector, "settings", settings)).ok().body().get("id").asString();
    }

    private static JsonNode only(Browser owner) { return owner.get("/api/connections").ok().body().get("connections").get(0); }

    static int send(int port, String address, String key, String body, long secondsAgo) {
        var time = String.valueOf(System.currentTimeMillis() / 1000 - secondsAgo);
        var signature = HexFormat.of().formatHex(Signatures.hmacSha256(key, (time + ".").getBytes(), body.getBytes(StandardCharsets.UTF_8)));
        try (var http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + URI.create(address).getPath())).header("X-Practice-Time", time).header("X-Practice-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** A web address with a list that the test can change. */
    private static HttpServer list(AtomicReference<String> content) throws Exception {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/list", e -> {
            var body = content.get() == null ? new byte[0] : content.get().getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(content.get() == null ? 503 : 200, body.length == 0 ? -1 : body.length);
            if (body.length > 0) e.getResponseBody().write(body);
            e.close();
        });
        server.start();
        return server;
    }

    private static Map<String, Object> rule(String field, String from) { return Map.of("field", field, "from", from); }

    @Test
    void aRateLimitedListResumesAtItsCheckpoint() throws Exception {
        var owner = signUp("Rate-limited list");
        var requested = new CopyOnWriteArrayList<String>();
        var limited = new AtomicBoolean(true);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/pages", exchange -> {
            try (exchange) {
                boolean second = "page=2".equals(exchange.getRequestURI().getQuery());
                requested.add(second ? "2" : "1");
                if (second && limited.get()) {
                    exchange.getResponseHeaders().set("Retry-After", "120");
                    exchange.sendResponseHeaders(429, -1);
                    return;
                }
                var bytes = (second ? "{\"id\":\"2\",\"name\":\"Second page\"}" : "{\"id\":\"1\",\"name\":\"First page\"}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var id = connect(owner, "test-paged-list", Map.of("address", "http://127.0.0.1:" + server.getAddress().getPort() + "/pages"));
            var sync = "/api/connections/syncs/" + owner.post("/api/connections/" + id + "/syncs", Map.of(
                    "feed", "rows", "recordType", "organisation.department", "mapping", List.of(rule("name", "name")))).ok().body().get("id").asString();
            var run = owner.post(sync + "/run").ok().body();
            everything().sql("UPDATE platform.job SET payload = payload - 'rateRetries' - 'completedPages' WHERE company_id = ? AND kind = 'connection.sync'")
                    .param(owner.companyId()).update();
            worker.runWaiting();
            var pending = owner.get(sync).ok().body();
            assertThat(pending.get("health").get("work").asString()).isEqualTo("retrying");
            assertThat(owner.post(sync + "/run").ok().body()).isEqualTo(run);
            assertThat(names(owner)).contains("First page").doesNotContain("Second page");
            worker.runWaiting();
            assertThat(requested).containsExactly("1", "2");
            assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE company_id = ? AND kind = 'connection.sync' AND status = 'waiting' AND run_at > now() + interval '100 seconds'")
                    .param(owner.companyId()).query(Integer.class).single()).isEqualTo(1);

            limited.set(false);
            dueSync(owner);
            var done = owner.get(sync).ok().body();
            assertThat(done.get("runs")).hasSize(1);
            assertThat(done.get("runs").get(0).get("status").asString()).isEqualTo("done");
            assertThat(done.get("runs").get(0).get("added").asInt()).isEqualTo(2);
            assertThat(requested).containsExactly("1", "2", "2");
            assertThat(names(owner).stream().filter(n -> n.endsWith("page"))).containsExactlyInAnyOrder("First page", "Second page");

            limited.set(true);
            owner.post(sync + "/run").ok();
            worker.runWaiting();
            for (int i = 0; i < 3; i++) dueSync(owner);
            var exhausted = owner.get(sync).ok().body();
            assertThat(exhausted.get("runs").get(0).get("status").asString()).isEqualTo("failed");
            assertThat(exhausted.get("runs").get(0).get("error").asString()).contains("rate limit");
            assertThat(exhausted.get("health").get("work").asString()).isEqualTo("idle");
        } finally {
            server.stop(0);
        }
    }

    private void dueSync(Browser owner) {
        everything().sql("UPDATE platform.job SET run_at = now() WHERE company_id = ? AND kind = 'connection.sync' AND status = 'waiting'")
                .param(owner.companyId()).update();
        worker.runWaiting();
    }

    @Test
    void signingInIsNeededOnceAndRenewedByItself() {
        var owner = signUp("Sign in");
        owner.post("/api/connections", Map.of("connector", "fake-marketplace", "settings", Map.of("account", "a", "key", "live-1"))).is(422);
        var id = connect(owner, "fake-marketplace", Map.of("account", "a", "key", "k"));
        assertThat(only(owner).get("signIn").asBoolean()).isFalse();
        assertThat(owner.post("/api/connections/" + id + "/test").is(422).body().toString()).contains("Sign in to this service first");
        assertThat(only(owner).get("stoppedAt").isNull()).isFalse();

        var url = owner.post("/api/connections/" + id + "/sign-in").ok().body().get("url").asString();
        var state = url.replaceAll(".*state=([^&]+).*", "$1");
        signUp("Stranger").post("/api/connections/signed-in", Map.of("state", state, "code", "practice")).is(422);
        owner.post("/api/connections/signed-in", Map.of("state", state, "code", "practice")).ok();
        owner.post("/api/connections/signed-in", Map.of("state", state, "code", "practice")).is(422);
        assertThat(only(owner).get("signIn").asBoolean()).isTrue();
        assertThat(only(owner).get("stoppedAt").isNull()).isTrue();
        assertThat(only(owner).toString()).doesNotContain("practice-renewal");
        everything().sql("UPDATE platform.connection SET tokens_until = now() - interval '1 hour' WHERE id = ?::uuid").param(id).update();
        owner.post("/api/connections/" + id + "/test").ok();
        assertThat(everything().sql("SELECT tokens_until > now() FROM platform.connection WHERE id = ?::uuid").param(id).query(Boolean.class).single()).isTrue();
        owner.delete("/api/connections/" + id).ok();
        assertThat(everything().sql("SELECT tokens IS NULL FROM platform.connection WHERE id = ?::uuid").param(id).query(Boolean.class).single()).isTrue();
    }

    @Test
    void aMessageNeedsTheRightSignatureAndCountsOnce() {
        var owner = signUp("Messages");
        var id = connect(owner, "fake-marketplace", Map.of("account", "a", "key", "secret-key"));
        var address = only(owner).get("incoming").asString();
        var body = "{\"id\":\"m1\",\"operation\":\"order\",\"buyer\":\"Private Person\",\"total\":5}";
        assertThat(send(port, address, "wrong", body, 0)).isEqualTo(403);
        assertThat(send(port, address, "secret-key", body, 3600)).isEqualTo(403);
        assertThat(send(port, address.replace(id, java.util.UUID.randomUUID().toString()), "secret-key", body, 0)).isEqualTo(403);
        assertThat(send(port, address.replace(owner.companyId().toString(), signUp("Other").companyId().toString()), "secret-key", body, 0)).isEqualTo(403);
        assertThat(only(owner).get("lastRejectedAt").isNull()).isFalse();
        assertThat(owner.get("/api/connections/messages").ok().body()).isEmpty();
        for (int i = 0; i < 3; i++) assertThat(send(port, address, "secret-key", body, 0)).isEqualTo(200);
        worker.runWaiting();
        var messages = owner.get("/api/connections/messages").ok().body();
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).get("status").asString()).isEqualTo("done");
        assertThat(messages.toString()).doesNotContain("Private Person");
        assertThat(everything().sql("SELECT content IS NULL FROM platform.connection_message").query(Boolean.class).list()).containsOnly(true);
        addMember(owner, "Staff").get("/api/connections/messages").is(403);
        owner.delete("/api/connections/" + id).ok();
        assertThat(send(port, address, "secret-key", body.replace("m1", "m2"), 0)).isEqualTo(403);
    }

    @Test
    void aListIsMatchedTriedAndKeptTheSame() throws Exception {
        var owner = signUp("Lists");
        var content = new AtomicReference<>("Code,Title,Where\nD1,North,Leeds\nD2,,York\n");
        var server = list(content);
        try {
            var id = connect(owner, "web-list", Map.of("address", "http://127.0.0.1:" + server.getAddress().getPort() + "/list", "number", "Code"));
            var columns = owner.get("/api/connections/" + id + "/lists/rows").ok().body();
            assertThat(columns.findValuesAsString("name")).containsExactly("Code", "Title", "Where");
            var setup = Map.of("feed", "rows", "recordType", "organisation.department", "mapping", List.of(rule("name", "Title")), "matchField", "name", "everyMinutes", 60);
            addMember(owner, "Staff").post("/api/connections/" + id + "/preview", setup).is(403);
            var preview = owner.post("/api/connections/" + id + "/preview", setup).ok().body();
            assertThat(preview.get(0).get("result").asString()).isEqualTo("new");
            assertThat(preview.get(1).get("problem").asString()).isNotEmpty();
            assertThat(names(owner)).doesNotContain("North");

            var sync = "/api/connections/syncs/" + owner.post("/api/connections/" + id + "/syncs", setup).ok().body().get("id").asString();
            owner.post(sync + "/run").ok();
            worker.runWaiting();
            var detail = owner.get(sync).ok().body();
            assertThat(detail.get("runs").get(0).get("added").asInt()).isEqualTo(1);
            assertThat(detail.get("runs").get(0).get("failed").asInt()).isEqualTo(1);
            assertThat(detail.get("items").get(0).get("outsideId").asString()).isEqualTo("D2");
            assertThat(names(owner)).contains("North");

            // The source is repaired, and only what changed is written.
            content.set("Code,Title,Where\nD1,North,Leeds\nD2,South,York\n");
            owner.post(sync + "/run").ok();
            worker.runWaiting();
            var run = owner.get(sync).ok().body().get("runs").get(0);
            assertThat(List.of(run.get("added").asInt(), run.get("same").asInt(), run.get("failed").asInt())).containsExactly(1, 1, 0);

            // Changed on both sides: ours stays and the page says so. Changed only there: theirs comes.
            var north = department(owner, "North");
            owner.put("/api/records/organisation.department/" + north.get("id").asString(), Map.of("version", north.get("version").asInt(), "values", Map.of("name", "Our north"))).ok();
            content.set("Code,Title,Where\nD1,Their north,Leeds\nD2,Deep south,York\n");
            owner.post(sync + "/run").ok();
            worker.runWaiting();
            assertThat(names(owner)).contains("Our north", "Deep south").doesNotContain("Their north", "South");
            assertThat(owner.get(sync).ok().body().get("items").get(0).get("kept").toString()).contains("name");
            var origin = owner.get("/api/connections/origin/organisation.department/" + north.get("id").asString()).ok().body().get(0);
            assertThat(origin.get("service").asString()).isEqualTo("List at a web address");
            assertThat(origin.get("ours").asBoolean()).isTrue();

            // The planned time starts it, once.
            everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'connection.sync' AND status = 'waiting'").update();
            worker.runWaiting();
            assertThat(owner.get(sync).ok().body().get("runs")).hasSize(4);

            owner.delete(sync).ok();
            owner.post(sync + "/run").is(404);
            assertThat(names(owner)).contains("Our north");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void conditionsLeaveItemsOutAndTheirsCanWin() throws Exception {
        var owner = signUp("Conditions");
        var content = new AtomicReference<>("Code,Title,Size\nD1,North,5\nD2,South,50\nD3,,70\n");
        var server = list(content);
        try {
            var id = connect(owner, "web-list", Map.of("address", "http://127.0.0.1:" + server.getAddress().getPort() + "/list", "number", "Code"));
            var setup = new java.util.HashMap<String, Object>(Map.of("feed", "rows", "recordType", "organisation.department", "mapping", List.of(rule("name", "Title"))));
            setup.put("conditions", List.of(Map.of("from", "Size", "way", "more", "value", "many")));
            owner.post("/api/connections/" + id + "/preview", setup).is(422);
            setup.put("conditions", List.of(Map.of("from", "Size", "way", "more", "value", "10"), Map.of("from", "Title", "way", "filled")));
            assertThat(owner.post("/api/connections/" + id + "/preview", setup).ok().body().findValuesAsString("result")).containsExactly("left out", "new", "left out");
            var sync = "/api/connections/syncs/" + owner.post("/api/connections/" + id + "/syncs", setup).ok().body().get("id").asString();
            owner.post(sync + "/run").ok();
            worker.runWaiting();
            var run = owner.get(sync).ok().body().get("runs").get(0);
            assertThat(List.of(run.get("added").asInt(), run.get("leftOut").asInt(), run.get("failed").asInt())).containsExactly(1, 2, 0);

            // Ours stays until somebody takes theirs for this one item.
            rename(owner, "South", "Our south");
            content.set("Code,Title,Size\nD2,Their south,50\n");
            owner.post(sync + "/run").ok();
            worker.runWaiting();
            var item = owner.get(sync).ok().body().get("items").get(0).get("id").asString();
            owner.post(sync + "/items/" + item + "/theirs").ok();
            owner.post(sync + "/items/" + item + "/theirs").is(409);
            assertThat(names(owner)).contains("Their south");
            assertThat(owner.get(sync).ok().body().get("items")).isEmpty();

            setup.put("theirsWin", true);
            setup.put("version", owner.get(sync).ok().body().get("sync").get("version").asInt());
            owner.put(sync, setup).ok();
            rename(owner, "Their south", "Ours again");
            content.set("Code,Title,Size\nD2,Theirs again,50\n");
            owner.post(sync + "/run").ok();
            worker.runWaiting();
            assertThat(names(owner)).contains("Theirs again").doesNotContain("Ours again");
        } finally {
            server.stop(0);
        }
    }

    private static void rename(Browser owner, String from, String to) {
        var it = department(owner, from);
        owner.put("/api/records/organisation.department/" + it.get("id").asString(), Map.of("version", it.get("version").asInt(), "values", Map.of("name", to))).ok();
    }

    @Test
    void aFailedItemIsTriedAgainAloneAndASilentServiceIsReported() throws Exception {
        var owner = signUp("Again");
        var content = new AtomicReference<>("[{\"id\":7,\"unit\":{\"name\":\"East\"}},{\"id\":8,\"unit\":{\"name\":\"Taken\"}}]");
        var taken = owner.post("/api/records/organisation.department", Map.of("name", "Taken")).ok().body().get("id").asString();
        var server = list(content);
        try {
            var id = connect(owner, "web-list", Map.of("address", "http://127.0.0.1:" + server.getAddress().getPort() + "/list", "number", "id"));
            var sync = "/api/connections/syncs/" + owner.post("/api/connections/" + id + "/syncs", Map.of("feed", "rows", "recordType", "organisation.department",
                    "everyMinutes", 15,
                    "mapping", List.of(Map.of("field", "name", "from", "unit.name", "words", Map.of("East", "Eastern"))))).ok().body().get("id").asString();
            var syncId = sync.substring(sync.lastIndexOf('/') + 1);
            var queued = owner.post(sync + "/run").ok().body();
            assertThat(owner.post(sync + "/run").ok().body()).isEqualTo(queued);
            var health = owner.get(sync).ok().body().get("health");
            assertThat(health.get("work").asString()).isEqualTo("queued");
            assertThat(health.get("scheduleOverdue").asBoolean()).isFalse();
            assertThat(health.get("nextAttemptAt").isNull()).isFalse();
            everything().sql("UPDATE platform.connection_sync SET next_at = now() - interval '1 minute' WHERE id = ?::uuid")
                    .param(syncId).update();
            assertThat(owner.get(sync).ok().body().get("health").get("scheduleOverdue").asBoolean()).isTrue();
            worker.runWaiting();
            assertThat(names(owner)).contains("Eastern");
            var failedRun = owner.get(sync).ok().body();
            assertThat(failedRun.get("items")).hasSize(1);
            assertThat(failedRun.get("health").get("lastCleanAt").isNull()).isTrue();
            var reconciliation = sync + "/runs/" + failedRun.get("runs").get(0).get("id").asString() + "/reconciliation";
            assertThat(owner.get(reconciliation).ok().body().get("total").asInt()).isEqualTo(2);
            var problem = owner.get(reconciliation + "?outcome=failed").ok().body().get("rows");
            assertThat(problem).hasSize(1);
            assertThat(problem.get(0).get("outsideId").asString()).isEqualTo("8");
            owner.put("/api/records/organisation.department/" + taken, Map.of("version", 1, "values", Map.of("name", "Free again"))).ok();
            content.set(null);
            var replay = owner.post(sync + "/again", Map.of()).ok().body().get("run").asString();
            worker.runWaiting();
            var repaired = owner.get(sync).ok().body();
            assertThat(repaired.get("items")).isEmpty();
            assertThat(repaired.get("health").get("work").asString()).isEqualTo("idle");
            assertThat(repaired.get("health").get("lastCleanAt").isNull()).isFalse();
            assertThat(repaired.get("runs").get(0).get("replayCount").asInt()).isEqualTo(1);
            var reconciled = owner.get(sync + "/runs/" + replay + "/reconciliation").ok().body().get("rows");
            assertThat(reconciled).hasSize(1);
            assertThat(reconciled.get(0).get("outcome").asString()).isEqualTo("added");
            assertThat(reconciled.get(0).get("recordId").isNull()).isFalse();
            assertThat(owner.get(reconciliation + "?outcome=failed").ok().body().get("rows")).isEqualTo(problem);
            owner.post(sync + "/again", Map.of()).is(422);
            assertThat(names(owner)).contains("Taken");

            for (int i = 0; i < 4; i++) {
                owner.post(sync + "/run").ok();
                worker.runWaiting();
            }
            assertThat(owner.get(sync).ok().body().get("runs").get(0).get("error").asString()).contains("503");
            assertThat(only(owner).get("stoppedAt").isNull()).isFalse();
            assertThat(everything().sql("SELECT count(*) FROM platform.notification WHERE company_id = ?::uuid AND record_type = 'platform.connection'").param(owner.companyId()).query(Integer.class).single()).isEqualTo(1);
            content.set("[]");
            owner.post("/api/connections/" + id + "/test").ok();
            assertThat(only(owner).get("stoppedAt").isNull()).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void failedCallsStartAgainTogether() {
        var owner = signUp("Calls");
        connect(owner, "fake-sms", Map.of("account", "a", "key", "k"));
        for (int i = 0; i < 2; i++) try (var ignored = Actor.enter(Actor.system(owner.companyId()))) {
            connections.queue(Connector.Kind.SMS, "send", Map.of("to", "999"), "call " + i);
        }
        worker.runWaiting();
        assertThat(owner.post("/api/connections/again", Map.of("all", true)).ok().body().get("started").asInt()).isEqualTo(2);
        addMember(owner, "Staff").post("/api/connections/again", Map.of("all", true)).is(403);
        assertThat(signUp("Stranger").post("/api/connections/again", Map.of("all", true)).ok().body().get("started").asInt()).isZero();
        worker.runWaiting();
        assertThat(owner.get("/api/connections/calls").ok().body().get(0).get("attempts").asInt()).isEqualTo(2);
    }

    @Test
    void aMessageAboutAListReadsItAtOnce() {
        var owner = signUp("At once");
        var id = connect(owner, "fake-marketplace", Map.of("account", "a", "key", "k"));
        var url = owner.post("/api/connections/" + id + "/sign-in").ok().body().get("url").asString();
        owner.post("/api/connections/signed-in", Map.of("state", url.replaceAll(".*state=([^&]+).*", "$1"), "code", "practice")).ok();
        var sync = "/api/connections/syncs/" + owner.post("/api/connections/" + id + "/syncs", Map.of("feed", "customers", "recordType", "organisation.department", "mapping", List.of(rule("name", "name")))).ok().body().get("id").asString();
        assertThat(send(port, only(owner).get("incoming").asString(), "k", "{\"id\":\"1\",\"operation\":\"changed\",\"list\":\"customers\"}", 0)).isEqualTo(200);
        worker.runWaiting();
        // Three pages of the practice service.
        assertThat(owner.get(sync).ok().body().get("runs").get(0).get("added").asInt()).isEqualTo(25);
    }

    private static List<String> names(Browser who) { return who.post("/api/records/organisation.department/find", Map.of("size", 100)).ok().body().get("rows").valueStream().map(r -> r.get("values").get("name").asString()).toList(); }

    private static JsonNode department(Browser who, String name) {
        return who.post("/api/records/organisation.department/find", Map.of("size", 100)).ok().body().get("rows").valueStream().filter(r -> r.get("values").get("name").asString().equals(name)).findFirst().orElseThrow();
    }
}
