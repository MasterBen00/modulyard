package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Signing in through the company's own service, and its directory. A practice service stands in for it. */
class CompanySignInTest extends IntegrationTest {

    @LocalServerPort private int port;
    @org.springframework.beans.factory.annotation.Autowired private JsonMapper json;
    private HttpServer service;
    private String issuer;
    private RSAKey key;
    private RSAKey signsWith;
    private volatile Map<String, Object> says = new HashMap<>();
    private volatile String asked = "";

    @BeforeEach
    void start() throws Exception {
        key = signsWith = new RSAKeyGenerator(2048).keyID("one").generate();
        service = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        issuer = "http://127.0.0.1:" + service.getAddress().getPort();
        service.createContext("/", e -> {
            asked = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var path = e.getRequestURI().getPath();
            var body = (path.contains("openid-configuration") ? json.writeValueAsString(Map.of("issuer", issuer, "authorization_endpoint", issuer + "/go", "token_endpoint", issuer + "/token", "jwks_uri", issuer + "/keys"))
                    : path.equals("/keys") ? "{\"keys\":[" + key.toPublicJWK().toJSONString() + "]}" : json.writeValueAsString(Map.of("id_token", token()))).getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(200, body.length);
            e.getResponseBody().write(body);
            e.close();
        });
        service.start();
    }
    @AfterEach void stop() { service.stop(0); }

    private String token() {
        try {
            var claims = new JWTClaimsSet.Builder().issuer(issuer).audience("our-client").issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300)));
            says.forEach(claims::claim);
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("one").build(), claims.build());
            jwt.sign(new RSASSASigner(signsWith));
            return jwt.serialize();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A browser window that keeps cookies and does not follow by itself. */
    private final class Window {
        final Map<String, String> cookies = new HashMap<>();

        HttpResponse<String> get(String path) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Cookie", cookies.entrySet().stream().map(c -> c.getKey() + "=" + c.getValue()).collect(Collectors.joining("; "))).build();
            try (var client = HttpClient.newHttpClient()) {
                var answer = client.send(request, HttpResponse.BodyHandlers.ofString());
                answer.headers().allValues("Set-Cookie").forEach(c -> { var one = c.split(";")[0].split("=", 2); cookies.put(one[0], one[1]); });
                return answer;
            }
        }
        /** @return where it ends */
        String signIn(UUID company, Map<String, Object> person) throws Exception {
            var there = get("/api/open/sso/" + company + "?next=/settings/account").headers().firstValue("Location").orElseThrow();
            assertThat(there).startsWith(issuer + "/go?");
            var asks = Arrays.stream(there.substring(there.indexOf('?') + 1).split("&")).map(p -> p.split("=", 2)).collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
            assertThat(asks).containsEntry("code_challenge_method", "S256").containsEntry("redirect_uri", "http://web.test/api/open/sso/back");
            says = new HashMap<>(person);
            says.putIfAbsent("nonce", asks.get("nonce"));
            return get("/api/open/sso/back?code=abc&state=" + asks.get("state")).headers().firstValue("Location").orElseThrow();
        }
        JsonNode start() throws Exception { return json.readTree(get("/api/auth/start").body()); }
    }

    private Map<String, Object> settings(Browser owner, Map<String, Object> more) {
        var all = new HashMap<String, Object>(Map.of("active", true, "issuer", issuer, "clientId", "our-client", "secret", "hidden words", "domains", List.of("ours.test"), "roleId", owner.roleId("Staff")));
        all.putAll(more);
        return all;
    }
    private static String ours() { return "p" + UUID.randomUUID().toString().substring(0, 12) + "@ours.test"; }

    @Test
    void peopleComeInThroughTheCompanyAndOnlyThere() throws Exception {
        var owner = signUp("Own sign-in");
        owner.put("/api/company/sign-in", settings(owner, Map.of("issuer", "http://127.0.0.1:1"))).is(422);
        owner.put("/api/company/sign-in", settings(owner, Map.of("domains", List.of()))).is(422);
        owner.put("/api/company/sign-in", settings(owner, Map.of("roleId", owner.roleId("Owner")))).is(422);
        var set = owner.put("/api/company/sign-in", settings(owner, Map.of())).ok().body();
        assertThat(set.toString()).doesNotContain("hidden words");
        assertThat(everything().sql("SELECT count(*) FROM platform.sso WHERE position('hidden words'::bytea IN sealed) > 0").query(Integer.class).single()).isZero();
        addMember(owner, "Manager").get("/api/company/sign-in").is(403);

        var email = ours();
        var window = new Window();
        assertThat(window.signIn(owner.companyId(), Map.of("sub", "ann-1", "email", email, "name", "Ann New"))).isEqualTo("http://web.test/settings/account");
        assertThat(asked).isNotNull();
        var me = window.start().get("me");
        assertThat(me.get("name").asString()).isEqualTo("Ann New");
        assertThat(me.get("companyId").asString()).isEqualTo(owner.companyId().toString());
        assertThat(me.get("throughCompany").asBoolean()).isTrue();
        assertThat(window.get("/api/account/devices").statusCode()).isEqualTo(403);
        // The same person again, also when the email changed there.
        var again = new Window();
        again.signIn(owner.companyId(), Map.of("sub", "ann-1", "email", ours(), "name", "Ann"));
        assertThat(again.start().get("me").get("userId")).isEqualTo(me.get("userId"));

        // Somebody who owns another company is, through this service, only somebody here.
        var other = signUp("Rich company");
        var theirs = other.me().get("email").asString();
        assertThat(new Window().signIn(owner.companyId(), Map.of("sub", "x", "email", theirs))).contains("stopped=stranger");
        owner.put("/api/company/sign-in", settings(owner, Map.of("domains", List.of("ours.test", theirs.split("@")[1])))).ok();
        var fake = new Window();
        assertThat(fake.signIn(owner.companyId(), Map.of("sub", "x", "email", theirs))).doesNotContain("stopped");
        assertThat(fake.start().get("me").get("companies").size()).isEqualTo(1);
        var session = everything().sql("SELECT count(*) FROM platform.user_session WHERE only_company = ?::uuid AND user_id = ?::uuid").param(owner.companyId()).param(other.me().get("userId").asString()).query(Integer.class).single();
        assertThat(session).isEqualTo(1);

        // Switched off, everybody who came this way is out.
        owner.put("/api/company/sign-in", settings(owner, Map.of("active", false))).ok();
        assertThat(window.start().get("signedIn").asBoolean()).isFalse();
        assertThat(new Window().get("/api/open/sso/" + owner.companyId()).headers().firstValue("Location").orElseThrow()).contains("stopped=off");
    }

    @Test
    void anAnswerThatIsNotRightDoesNotCount() throws Exception {
        var owner = signUp("Careful sign-in");
        owner.put("/api/company/sign-in", settings(owner, Map.of())).ok();
        var ann = Map.<String, Object>of("sub", "ann", "email", ours());
        for (var wrong : List.of(Map.of("nonce", "another"), Map.of("aud", "another-client"), Map.of("iss", "http://evil.test"), Map.of("exp", new Date(System.currentTimeMillis() - 600_000)))) {
            var said = new HashMap<String, Object>(ann);
            said.putAll(wrong);
            assertThat(new Window().signIn(owner.companyId(), said)).contains("stopped=service");
        }
        var unsure = new HashMap<String, Object>(ann);
        unsure.put("email_verified", false);
        assertThat(new Window().signIn(owner.companyId(), unsure)).contains("stopped=email");
        assertThat(new Window().signIn(owner.companyId(), Map.of("sub", "z", "email", newEmail()))).contains("stopped=stranger");
        signsWith = new RSAKeyGenerator(2048).keyID("one").generate();
        assertThat(new Window().signIn(owner.companyId(), ann)).contains("stopped=service");
        signsWith = key;

        // Another browser cannot finish what this one began.
        var state = new Window().get("/api/open/sso/" + owner.companyId()).headers().firstValue("Location").orElseThrow().replaceAll(".*[?&]state=([^&]+).*", "$1");
        assertThat(new Window().get("/api/open/sso/back?code=abc&state=" + state).headers().firstValue("Location").orElseThrow()).contains("stopped=late");
        assertThat(new Window().get("/api/open/sso/" + owner.companyId() + "?next=//evil.test").statusCode()).isEqualTo(303);
        assertThat(everything().sql("SELECT count(*) FROM platform.sso_try WHERE next LIKE '%evil%'").query(Integer.class).single()).isZero();
    }

    @Test
    void whereItIsAMustAPasswordOpensOnlyForOwners() throws Exception {
        var owner = signUp("Must sign in there");
        var staff = addMember(owner, "Staff");
        var email = staff.me().get("email").asString();
        owner.put("/api/company/sign-in", settings(owner, Map.of("required", true))).ok();
        assertThat(owner.me().get("companyId").isNull()).isFalse();
        var me = staff.me();
        assertThat(me.get("companyId").isNull()).isTrue();
        assertThat(me.get("companies").get(0).get("signIn").asBoolean()).isTrue();
        staff.post("/api/companies/choose", Map.of("companyId", owner.companyId())).is(403);
        assertThat(signIn(email).me().get("companyId").isNull()).isTrue();
        var window = new Window();
        assertThat(window.signIn(owner.companyId(), Map.of("sub", "s", "email", email))).doesNotContain("stopped");
        assertThat(window.start().get("me").get("companyId").asString()).isEqualTo(owner.companyId().toString());
    }

    // ---- the directory

    private JsonNode ask(String key, String method, String path, Object body, int status) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/scim/v2" + path)).header("Authorization", "Bearer " + key).header("Content-Type", "application/scim+json");
            var answer = client.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(answer.statusCode()).as(method + " " + path + " " + answer.body()).isEqualTo(status);
            return answer.body().isEmpty() ? null : json.readTree(answer.body());
        }
    }
    private static Map<String, Object> patch(Object... ops) { return Map.of("schemas", List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"), "Operations", List.of(ops)); }

    @Test
    void theDirectoryAddsSuspendsAndGivesRoles() throws Exception {
        var owner = signUp("Has a directory");
        owner.put("/api/company/sign-in", settings(owner, Map.of("active", false))).ok();
        var key = owner.post("/api/company/sign-in/directory").ok().body().get("token").asString();
        ask("sc_wrong", "GET", "/Users", null, 401);
        ask("sc_" + owner.companyId() + ".guess", "GET", "/Users", null, 401);

        var email = ours();
        ask(key, "POST", "/Users", Map.of("userName", newEmail(), "displayName", "Stranger"), 400);
        var bea = ask(key, "POST", "/Users", Map.of("userName", email, "externalId", "b-1", "name", Map.of("givenName", "Bea", "familyName", "Hall"), "active", true), 201);
        var id = bea.get("id").asString();
        assertThat(bea.get("displayName").asString()).isEqualTo("Bea Hall");
        ask(key, "POST", "/Users", Map.of("userName", email), 409);
        assertThat(ask(key, "GET", "/Users?filter=" + java.net.URLEncoder.encode("userName eq \"" + email + "\"", StandardCharsets.UTF_8), null, 200).get("totalResults").asInt()).isEqualTo(1);
        assertThat(ask(key, "GET", "/Users?startIndex=2&count=1", null, 200).get("Resources").size()).isEqualTo(1);
        ask(key, "GET", "/Users?filter=" + java.net.URLEncoder.encode("title pr", StandardCharsets.UTF_8), null, 400);
        // The word instead of the value, as one large directory sends it.
        assertThat(ask(key, "PATCH", "/Users/" + id, patch(Map.of("op", "Replace", "path", "active", "value", "False")), 200).get("active").asBoolean()).isFalse();
        assertThat(ask(key, "PATCH", "/Users/" + id, patch(Map.of("op", "replace", "value", Map.of("active", true))), 200).get("active").asBoolean()).isTrue();
        ask(key, "PATCH", "/Users/" + id, patch(Map.of("op", "replace", "path", "userName", "value", ours())), 400);

        var group = ask(key, "POST", "/Groups", Map.of("displayName", "Night shift"), 201).get("id").asString();
        ask(key, "PATCH", "/Groups/" + group, patch(Map.of("op", "add", "path", "members", "value", List.of(Map.of("value", id)))), 204);
        assertThat(ask(key, "GET", "/Groups/" + group, null, 200).get("members").get(0).get("value").asString()).isEqualTo(id);
        ask(key, "PATCH", "/Groups/" + group, patch(Map.of("op", "remove", "path", "members[value eq \"" + id + "\"]")), 204);
        assertThat(ask(key, "GET", "/Groups/" + group, null, 200).get("members").size()).isZero();
        assertThat(ask(key, "GET", "/Groups", null, 200).toString()).doesNotContain("\"Owner\"");
        ask(key, "GET", "/Groups/" + owner.roleId("Owner"), null, 404);

        // The last owner stays, and another company's people are not there.
        var self = owner.get("/api/members").ok().body().get("members").valueStream().filter(m -> m.get("userId").equals(owner.me().get("userId"))).findFirst().orElseThrow().get("id").asString();
        ask(key, "DELETE", "/Users/" + self, null, 400);
        var stranger = signUp("Not ours").get("/api/members").ok().body().get("members").get(0).get("id").asString();
        ask(key, "GET", "/Users/" + stranger, null, 404);
        ask(key, "DELETE", "/Users/" + id, null, 204);
        ask(key, "GET", "/Users/" + id, null, 404);
        owner.delete("/api/company/sign-in/directory").ok();
        ask(key, "GET", "/Users", null, 401);
    }
}
