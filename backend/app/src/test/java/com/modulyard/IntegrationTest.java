package com.modulyard;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the real app against the same PostgreSQL version and first-run script as compose.yaml. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    // Tests make roles of their own, which could have the same names as those of a kit.
    "modulyard.kit-file=none", "modulyard.jobs.delay=1d", "modulyard.public-requests-per-10-minutes=100000", "modulyard.company-sign-in-requests-per-10-minutes=100000",
    "modulyard.fake-connectors=true", "modulyard.developer=true", "modulyard.operators=operator@example.com", "modulyard.local-addresses=true", "modulyard.api-requests-per-minute=20"})
abstract class IntegrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withUsername("postgres").withPassword("test-only")
            .withEnv("MODULYARD_OWNER_PASSWORD", "test-owner").withEnv("MODULYARD_APP_PASSWORD", "test-app")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("../../docker/db/init.sh").toAbsolutePath().normalize(), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");
    static final GenericContainer<?> FILES = new GenericContainer<>("rustfs/rustfs:1.1.0")
            .withEnv("RUSTFS_ACCESS_KEY", "test-access").withEnv("RUSTFS_SECRET_KEY", "test-secret-key")
            .withExposedPorts(9000).waitingFor(Wait.forHttp("/health").forPort(9000));
    private static final AtomicInteger COUNTER = new AtomicInteger();
    static final String PASSWORD = "a long test phrase";

    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @Autowired org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.Daily> dailyWork;
    @Autowired org.springframework.transaction.support.TransactionTemplate dailyTransaction;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        Startables.deepStart(POSTGRES, FILES).join();
        Map.of("MODULYARD_DB_URL", databaseUrl(), "MODULYARD_OWNER_PASSWORD", "test-owner", "MODULYARD_APP_PASSWORD", "test-app",
                "MODULYARD_SECRET_KEY", "ab".repeat(32), "MODULYARD_WEB_URL", "http://web.test",
                "MODULYARD_SMTP_HOST", "127.0.0.1", "MODULYARD_SMTP_PORT", "1")
                .forEach((key, value) -> registry.add(key, () -> value));
        registry.add("MODULYARD_FILES_URL", () -> "http://" + FILES.getHost() + ":" + FILES.getMappedPort(9000));
        registry.add("MODULYARD_FILES_ACCESS_KEY", () -> "test-access");
        registry.add("MODULYARD_FILES_SECRET_KEY", () -> "test-secret-key");
        // Nothing listens here, so pages must cope with services that are down.
        for (var service : List.of("MAIL", "PDF")) registry.add("MODULYARD_" + service + "_URL", () -> "http://127.0.0.1:1");
    }

    static String databaseUrl() {
        return "jdbc:postgresql://%s:%d/modulyard".formatted(POSTGRES.getHost(), POSTGRES.getMappedPort(5432));
    }

    private static JdbcClient everything;

    /** Sees every company, to check what is really stored. One connection for all, as Windows runs out of ports when each question opens its own. */
    static synchronized JdbcClient everything() {
        if (everything == null) everything = JdbcClient.create(new SingleConnectionDataSource(databaseUrl(), "postgres", "test-only", true));
        return everything;
    }

    /** An answer without ids and times. Their digits are random, so a number that must not be there could stand in them by chance. */
    static String said(Object answer) { return answer.toString().replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|\\d{4}-\\d\\d-\\d\\dT[0-9:.]+", ""); }

    static String newEmail() {
        return "person" + COUNTER.incrementAndGet() + "@example.test";
    }

    /** The private part of the newest link emailed to this address. */
    static String emailedToken(String email) {
        var text = everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1")
                .param(email).query(String.class).single();
        return text.replaceAll("(?s).*(?:#|/open/)(\\S+).*", "$1");
    }

    Browser signUp(String company) {
        var browser = new Browser();
        browser.email = newEmail();
        browser.post("/api/auth/sign-up", Map.of("name", "Owner of " + company, "email", browser.email, "password", PASSWORD,
                "companyName", company, "countryCode", "BD", "currencyCode", "BDT", "timeZone", "Asia/Dhaka")).ok();
        return browser;
    }

    /** Whoever runs the server for many companies. */
    Browser operator() {
        // The address counts once it is confirmed. Tests share one database, so this account is made once.
        if (everything().sql("SELECT count(*)::int FROM platform.app_user WHERE email = 'operator@example.com'").query(Integer.class).single() == 0) {
            var made = signUp("Operator");
            made.get("/api/operator").is(404);
            everything().sql("UPDATE platform.app_user SET email = 'operator@example.com', email_confirmed_at = NULL WHERE email = ?").param(made.email).update();
            made.get("/api/operator").is(404);
            everything().sql("UPDATE platform.app_user SET email_confirmed_at = now() WHERE email = 'operator@example.com'").update();
        }
        return signIn("operator@example.com");
    }

    Browser signIn(String email) {
        var browser = new Browser();
        browser.email = email;
        browser.post("/api/auth/sign-in", Map.of("email", email, "password", PASSWORD)).ok();
        return browser;
    }

    /** Adds a person to the owner's company with the named role. */
    Browser addMember(Browser owner, String role) {
        var email = newEmail();
        owner.post("/api/invitations", Map.of("email", email, "roleId", owner.roleId(role))).ok();
        var browser = new Browser();
        browser.email = email;
        browser.post("/api/auth/invitation/accept", Map.of("token", emailedToken(email), "name", role + " person", "password", PASSWORD)).ok();
        return browser;
    }

    record Answer(int status, JsonNode body) {
        Answer ok() {
            return is(200);
        }
        Answer is(int expected) {
            if (status != expected) throw new AssertionError("Expected " + expected + " but got " + status + ": " + body);
            return this;
        }
    }

    record Upload(String name, byte[] content) {}

    /** One browser with its own cookies. */
    class Browser {
        final CookieManager cookies = new CookieManager();
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
        String email;

        Browser() {
            get("/api/auth/start").ok();
        }

        Answer get(String path) { return send("GET", path, null); }
        Answer post(String path, Object body) { return send("POST", path, body); }
        Answer post(String path) { return send("POST", path, Map.of()); }
        Answer put(String path, Object body) { return send("PUT", path, body); }
        Answer delete(String path) { return send("DELETE", path, null); }

        /** Does what happens each morning for this company. */
        void daily() {
            try (var ignored = com.modulyard.platform.Actor.enter(com.modulyard.platform.Actor.system(companyId()))) {
                dailyTransaction.executeWithoutResult(s -> dailyWork.forEach(d -> d.run(com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()))));
            }
        }

        JsonNode me() { return get("/api/auth/me").ok().body(); }
        UUID companyId() { return UUID.fromString(me().get("companyId").asString()); }

        String roleId(String name) {
            for (var role : get("/api/roles").ok().body().get("roles")) {
                if (role.get("name").asString().equals(name)) return role.get("id").asString();
            }
            throw new AssertionError("No role " + name);
        }

        JsonNode member(String email) {
            for (var member : get("/api/members").ok().body().get("members")) {
                if (member.get("email").asString().equals(email)) return member;
            }
            throw new AssertionError("No member " + email);
        }

        Answer upload(String path, String name, byte[] content) {
            return upload(path, Map.of("file", new Upload(name, content)));
        }

        Answer upload(String path, Map<String, Upload> files) {
            try {
                var edge = "edge" + UUID.randomUUID();
                var out = new java.io.ByteArrayOutputStream();
                files.forEach((field, file) -> {
                    out.writeBytes(("--" + edge + "\r\nContent-Disposition: form-data; name=\"" + field + "\"; filename=\"" + file.name() + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes());
                    out.writeBytes(file.content());
                    out.writeBytes("\r\n".getBytes());
                });
                out.writeBytes(("--" + edge + "--\r\n").getBytes());
                var response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "multipart/form-data; boundary=" + edge).header("X-XSRF-TOKEN", token())
                        .POST(BodyPublishers.ofByteArray(out.toByteArray())).build(), BodyHandlers.ofString());
                return new Answer(response.statusCode(), json.readTree(response.body().isEmpty() ? "null" : response.body()));
            } catch (Exception e) {
                throw new AssertionError(path, e);
            }
        }

        java.net.http.HttpResponse<byte[]> download(String method, String path, Object body) {
            try {
                return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("X-XSRF-TOKEN", token())
                        .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json.writeValueAsString(body))).build(), BodyHandlers.ofByteArray());
            } catch (Exception e) {
                throw new AssertionError(path, e);
            }
        }

        String token() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(c -> c.getName().equals("XSRF-TOKEN")).map(c -> c.getValue()).findFirst().orElse("");
        }

        Answer send(String method, String path, Object body) {
            return send(method, path, body, this::token);
        }

        Answer send(String method, String path, Object body, Supplier<String> crossSiteToken) {
            try {
                var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "application/json").header("X-XSRF-TOKEN", crossSiteToken.get())
                        .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json.writeValueAsString(body)))
                        .build();
                var response = http.send(request, BodyHandlers.ofString());
                var text = response.body();
                return new Answer(response.statusCode(), text.startsWith("{") || text.startsWith("[") ? json.readTree(text) : json.nullNode());
            } catch (Exception e) {
                throw new AssertionError(method + " " + path, e);
            }
        }
    }
}
