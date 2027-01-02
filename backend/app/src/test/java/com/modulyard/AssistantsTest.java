package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** An AI assistant of the person's own: how it is let in, what it may see, and that it changes nothing without a yes. */
class AssistantsTest extends IntegrationTest {

    private static final String DEPARTMENT = "organisation.department", BACK = "https://assistant.example/back", VERIFIER = "a-long-secret-that-only-the-assistant-knows-0123456789";
    private static final JsonMapper JSON = new JsonMapper();
    private final HttpClient plain = HttpClient.newHttpClient();
    @org.springframework.beans.factory.annotation.Autowired org.jooq.DSLContext db;

    private HttpResponse<String> send(String path, String type, String body, String... headers) {
        try {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", type).POST(HttpRequest.BodyPublishers.ofString(body));
            if (headers.length > 0) request.headers(headers);
            return plain.send(request.build(), BodyHandlers.ofString());
        } catch (java.io.IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String form(Map<String, String> values) {
        return values.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }

    private HttpResponse<String> token(Map<String, String> values) { return send("/api/open/assistants/token", "application/x-www-form-urlencoded", form(values)); }

    private String register(String... to) {
        var answer = send("/api/open/assistants/register", "application/json", JSON.writeValueAsString(Map.of("client_name", "Test\n assistant", "redirect_uris", List.of(to))));
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(201);
        return JSON.readTree(answer.body()).get("client_id").asString();
    }

    private static Map<String, String> asked(String client, String back) {
        try {
            var challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.UTF_8)));
            return new HashMap<>(Map.of("client_id", client, "redirect_uri", back, "response_type", "code", "code_challenge", challenge, "code_challenge_method", "S256", "state", "a b"));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String code(Browser person, Map<String, String> asked) {
        var to = person.post("/api/assistants/allow", asked).ok().body().get("to").asString();
        assertThat(to).startsWith(asked.get("redirect_uri")).contains("iss=", "state=a+b");
        return to.replaceAll(".*[?&]code=([^&]+).*", "$1");
    }

    private static Map<String, String> exchange(String client, String code) {
        return new HashMap<>(Map.of("grant_type", "authorization_code", "client_id", client, "redirect_uri", BACK, "code", code, "code_verifier", VERIFIER));
    }

    /** @return the access token and the refresh token */
    private JsonNode connect(Browser person) {
        var client = register(BACK);
        var answer = token(exchange(client, code(person, asked(client, BACK))));
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        return JSON.readTree(answer.body());
    }

    private HttpResponse<String> mcp(String token, Object message, String... headers) {
        var all = new java.util.ArrayList<>(List.of(headers));
        if (token != null) all.addAll(List.of("Authorization", "Bearer " + token));
        return send("/mcp", "application/json", JSON.writeValueAsString(message), all.toArray(String[]::new));
    }

    private JsonNode use(String token, String tool, Map<String, Object> in) {
        var answer = mcp(token, Map.of("jsonrpc", "2.0", "id", 7, "method", "tools/call", "params", Map.of("name", tool, "arguments", in)));
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        return JSON.readTree(answer.body()).get("result");
    }

    private String text(String token, String tool, Map<String, Object> in) { return use(token, tool, in).get("content").get(0).get("text").asString(); }

    @Test
    void itActsAsThePersonWhoLetItIn() {
        var owner = signUp("Own assistant");
        var sales = Fill.add(owner, DEPARTMENT, Map.of("name", "Sales"));
        // It first asks without anything and learns where to go.
        var closed = mcp(null, Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list"));
        assertThat(closed.statusCode()).isEqualTo(401);
        assertThat(closed.headers().firstValue("WWW-Authenticate").orElse("")).contains("resource_metadata=");
        assertThat(owner.get("/.well-known/oauth-authorization-server").ok().body().get("code_challenge_methods_supported").get(0).asString()).isEqualTo("S256");

        var client = register(BACK);
        var question = owner.post("/api/assistants/question", asked(client, BACK)).ok().body();
        assertThat(question.get("name").asString()).isEqualTo("Test assistant");
        assertThat(question.get("place").asString()).isEqualTo("assistant.example");
        assertThat(question.get("refused").asString()).contains("error=access_denied");
        assertThat(owner.get("/api/assistants").ok().body().get("assistants")).isEmpty();

        var token = connect(owner).get("access_token").asString();
        assertThat(owner.get("/api/assistants").ok().body().get("assistants")).hasSize(1);
        var hello = JSON.readTree(mcp(token, Map.of("jsonrpc", "2.0", "id", "x", "method", "initialize", "params", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of()))).body());
        assertThat(hello.get("id").asString()).isEqualTo("x");
        assertThat(hello.get("result").get("protocolVersion").asString()).isEqualTo("2025-06-18");
        assertThat(hello.get("result").get("instructions").asString()).contains("Own assistant");
        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "method", "notifications/initialized")).statusCode()).isEqualTo(202);
        assertThat(JSON.readTree(mcp(token, Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/list")).body()).get("result").get("tools").valueStream().map(x -> x.get("name").asString())).contains("find", "report", "suggest_change", "suggestion_status");
        assertThat(text(token, "list_types", Map.of())).contains(DEPARTMENT);
        assertThat(text(token, "find", Map.of("type", DEPARTMENT))).contains(sales);
        assertThat(use(token, "find", Map.of("type", DEPARTMENT, "filters", List.of(Map.of("field", "salary", "operator", "filled")))).get("isError").asBoolean()).isTrue();
        assertThat(text(token, "find", Map.of("type", "payroll.payslip"))).contains("private");

        // It reaches nothing else, and a browser's own sign-in does not count here.
        assertThat(send("/api/records/" + DEPARTMENT + "/find", "application/json", "{}", "Authorization", "Bearer " + token).statusCode()).isEqualTo(401);
        owner.post("/mcp", Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list")).is(401);
        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list"), "Origin", "https://elsewhere.example").statusCode()).isEqualTo(403);

        // Somebody else's assistant sees what that person sees.
        addMember(owner, "Staff").post("/api/assistants/question", asked(client, BACK)).is(403);
        owner.post("/api/roles", Map.of("name", "Connector", "permissions", Map.of("platform.assistants.use", "ALL"))).ok();
        var few = connect(addMember(owner, "Connector")).get("access_token").asString();
        assertThat(text(few, "find", Map.of("type", DEPARTMENT))).contains("permission").doesNotContain(sales);
        assertThat(text(few, "list_types", Map.of())).doesNotContain(DEPARTMENT);

        owner.delete("/api/assistants/" + owner.get("/api/assistants").ok().body().get("assistants").get(0).get("id").asString()).ok();
        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list")).statusCode()).isEqualTo(401);
        assertThat(mcp(few, Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list")).statusCode()).isEqualTo(200);
    }

    @Test
    void nothingChangesBeforeThePersonAccepts() {
        var owner = signUp("Own careful assistant");
        var token = connect(owner).get("access_token").asString();
        var made = JSON.readTree(text(token, "suggest_change", Map.of("kind", "CREATE", "type", DEPARTMENT, "title", "Add Repairs", "values", Map.of("name", "Repairs"))));
        var id = made.get("suggestion").asString();
        assertThat(made.get("link").asString()).endsWith("/assistants?open=" + id);
        assertThat(text(token, "find", Map.of("type", DEPARTMENT))).contains("\"total\":0");
        assertThat(text(token, "suggestion_status", Map.of("suggestion", id))).contains("WAITING");
        var shown = owner.get("/api/assistants/suggestions").ok().body().get(0);
        assertThat(shown.get("assistant").asString()).isEqualTo("Test assistant");
        assertThat(shown.get("lines").get(0).get("after").asString()).isEqualTo("Repairs");

        addMember(owner, "Owner").post("/api/assistants/suggestions/" + id + "/accept").is(404);
        owner.post("/api/assistants/suggestions/" + id + "/accept").ok();
        owner.post("/api/assistants/suggestions/" + id + "/accept").is(409);
        assertThat(text(token, "suggestion_status", Map.of("suggestion", id))).contains("DONE");
        assertThat(text(token, "find", Map.of("type", DEPARTMENT))).contains("\"total\":1", "Repairs");

        var no = JSON.readTree(text(token, "suggest_change", Map.of("kind", "CREATE", "type", DEPARTMENT, "title", "Add Stores", "values", Map.of("name", "Stores")))).get("suggestion").asString();
        owner.post("/api/assistants/suggestions/" + no + "/refuse").ok();
        assertThat(text(token, "suggestion_status", Map.of("suggestion", no))).contains("REFUSED");
        // A copy to try things in knows nothing of it, and a download holds no token.
        owner.post("/api/trials", Map.of("name", "Without assistants")).ok();
        owner.daily();
        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping")).statusCode()).isEqualTo(200);
    }

    @Test
    void aStolenCodeOrTokenIsOfNoUse() {
        var owner = signUp("Watchful");
        var client = register(BACK);
        // Another address, an unsafe way of asking, or an assistant that made itself up.
        owner.post("/api/assistants/allow", asked(client, "https://thief.example/back")).is(422);
        owner.post("/api/assistants/allow", asked("mr_made-up", BACK)).is(422);
        owner.post("/api/assistants/allow", asked("https://localhost/who.json", BACK)).is(422);
        for (var change : Map.of("code_challenge_method", "plain", "response_type", "token", "resource", "https://elsewhere.example/mcp", "code_challenge", "short").entrySet()) {
            var asked = asked(client, BACK);
            asked.put(change.getKey(), change.getValue());
            owner.post("/api/assistants/allow", asked).is(422);
        }
        for (var bad : List.of("http://assistant.example/back", "javascript:alert(1)", "https://a@b.example/", "https://assistant.example/#x"))
            assertThat(send("/api/open/assistants/register", "application/json", JSON.writeValueAsString(Map.of("redirect_uris", List.of(bad)))).statusCode()).as(bad).isEqualTo(400);
        // A program on the person's computer listens at another port each time.
        owner.post("/api/assistants/question", asked(register("http://127.0.0.1:5000/back"), "http://127.0.0.1:6000/back")).ok();
        owner.post("/api/assistants/question", asked(register("http://127.0.0.1:5000/back"), "http://127.0.0.1:6000/other")).is(422);

        // Without the secret that belongs to it a code opens nothing. Used twice, it closes what it opened.
        var code = code(owner, asked(client, BACK));
        var wrong = exchange(client, code);
        wrong.put("code_verifier", VERIFIER + "x");
        assertThat(token(wrong).body()).contains("invalid_grant");
        var first = JSON.readTree(token(exchange(client, code)).body());
        var access = first.get("access_token").asString();
        assertThat(mcp(access, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping")).statusCode()).isEqualTo(200);
        assertThat(token(exchange(client, code)).statusCode()).isEqualTo(400);
        assertThat(mcp(access, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping")).statusCode()).isEqualTo(401);

        // A new token each hour. An old one that comes back later means that somebody copied it.
        var tokens = connect(owner);
        var old = tokens.get("refresh_token").asString();
        var renewed = JSON.readTree(token(Map.of("grant_type", "refresh_token", "refresh_token", old)).body()).get("access_token").asString();
        assertThat(token(Map.of("grant_type", "refresh_token", "refresh_token", old)).statusCode()).isEqualTo(200);
        assertThat(token(Map.of("grant_type", "refresh_token", "refresh_token", tokens.get("access_token").asString().substring(3))).statusCode()).isEqualTo(400);
        var company = owner.companyId();
        try (var ignored = com.modulyard.platform.Actor.enter(com.modulyard.platform.Actor.system(company))) {
            dailyTransaction.executeWithoutResult(s -> db.execute("UPDATE platform.assistant_token SET used_at = now() - interval '2 minutes' WHERE used_at IS NOT NULL"));
        }
        assertThat(mcp(renewed, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping")).statusCode()).isEqualTo(200);
        assertThat(token(Map.of("grant_type", "refresh_token", "refresh_token", old)).statusCode()).isEqualTo(400);
        assertThat(mcp(renewed, Map.of("jsonrpc", "2.0", "id", 1, "method", "ping")).statusCode()).isEqualTo(401);
        assertThat(token(Map.of("grant_type", "password")).body()).contains("unsupported_grant_type");
        assertThat(token(Map.of()).statusCode()).isEqualTo(400);
    }

    @Test
    void newerAssistantsSendTheirVersionEachTime() {
        var owner = signUp("Modern");
        var token = connect(owner).get("access_token").asString();
        var meta = Map.of("io.modelcontextprotocol/protocolVersion", "2026-07-28", "io.modelcontextprotocol/clientCapabilities", Map.of());
        var about = JSON.readTree(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "server/discover", "params", Map.of("_meta", meta)), "MCP-Protocol-Version", "2026-07-28", "Mcp-Method", "server/discover").body()).get("result");
        assertThat(about.get("resultType").asString()).isEqualTo("complete");
        assertThat(about.get("supportedVersions").get(0).asString()).isEqualTo("2026-07-28");
        var call = Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call", "params", Map.of("name", "list_types", "_meta", meta));
        var name = "=?base64?" + Base64.getEncoder().encodeToString("list_types".getBytes(StandardCharsets.UTF_8)) + "?=";
        assertThat(mcp(token, call, "MCP-Protocol-Version", "2026-07-28", "Mcp-Method", "tools/call", "Mcp-Name", name).statusCode()).isEqualTo(200);
        assertThat(mcp(token, call, "MCP-Protocol-Version", "2026-07-28", "Mcp-Method", "tools/call", "Mcp-Name", "find").body()).contains("-32020");
        assertThat(mcp(token, call).body()).contains("-32020");
        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list"), "MCP-Protocol-Version", "1900-01-01").body()).contains("-32022", "supported");
        var none = mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "resources/list", "params", Map.of("_meta", meta)), "MCP-Protocol-Version", "2026-07-28", "Mcp-Method", "resources/list");
        assertThat(none.statusCode()).isEqualTo(404);
        assertThat(none.body()).contains("-32601");
        for (var odd : List.of("x", "[]", "[1]", "{}", "{\"method\":1}", "{\"method\":\"ping\",\"id\":{}}", "null")) assertThat(send("/mcp", "application/json", odd, "Authorization", "Bearer " + token).statusCode()).as(odd).isEqualTo(400);

        // A key works too, with what its role may do.
        owner.post("/api/roles", Map.of("name", "Looker", "permissions", Map.of("platform.assistants.use", "ALL", DEPARTMENT + ".view", "ALL"))).ok();
        var key = owner.post("/api/api-keys", Map.of("name", "Desk assistant", "roleId", owner.roleId("Looker"))).ok().body().get("key").asString();
        assertThat(text(key, "find", Map.of("type", DEPARTMENT))).contains("total");
        assertThat(text(key, "suggest_change", Map.of("kind", "CREATE", "type", DEPARTMENT, "title", "Add", "values", Map.of("name", "A")))).contains("permission");
    }
}
