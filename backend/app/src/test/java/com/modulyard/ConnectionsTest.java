package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ConnectionsTest extends IntegrationTest {

    @Autowired JobWorker worker;
    @Autowired Connections connections;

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
                    "mapping", List.of(Map.of("field", "name", "from", "unit.name", "words", Map.of("East", "Eastern"))))).ok().body().get("id").asString();
            owner.post(sync + "/run").ok();
            worker.runWaiting();
            assertThat(names(owner)).contains("Eastern");
            assertThat(owner.get(sync).ok().body().get("items")).hasSize(1);
            owner.put("/api/records/organisation.department/" + taken, Map.of("version", 1, "values", Map.of("name", "Free again"))).ok();
            content.set(null);
            owner.post(sync + "/again", Map.of()).ok();
            worker.runWaiting();
            assertThat(owner.get(sync).ok().body().get("items")).isEmpty();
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
