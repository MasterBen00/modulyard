package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class MapTest extends IntegrationTest {

    private static final AtomicReference<String> ASKED = new AtomicReference<>();
    private static final AtomicInteger TILES = new AtomicInteger();
    private static HttpServer server;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/tiles/", exchange -> {
            TILES.incrementAndGet();
            var bad = exchange.getRequestURI().getPath().equals("/tiles/3/0/0.png");
            exchange.getResponseHeaders().add("Content-Type", bad ? "text/html" : "image/png");
            exchange.sendResponseHeaders(200, 4);
            exchange.getResponseBody().write(new byte[] {1, 2, 3, 4});
            exchange.close();
        });
        server.createContext("/search", exchange -> {
            ASKED.set(exchange.getRequestURI().getQuery());
            var body = """
                    [{"display_name":"12 Lake Road, Dhaka","lat":"23.81031234","lon":"90.4125"},{"display_name":"Nowhere","lat":"abc","lon":"1"},{"display_name":"Too far","lat":"123.0","lon":"1"}]""".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        var at = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("modulyard.map.tiles-url", () -> at + "/tiles/{z}/{x}/{y}.png");
        registry.add("modulyard.map.find-url", () -> at + "/search");
    }

    @AfterAll
    static void stop() { server.stop(0); }

    @Test
    void streetsComeThroughOurServerOnce() {
        var owner = signUp("Streets");
        new Browser().get("/api/map/streets/2/1/1").is(401);
        int before = TILES.get();
        owner.get("/api/map/streets/2/1/1").ok();
        owner.get("/api/map/streets/2/1/1").ok();
        assertThat(TILES.get() - before).isEqualTo(1);
        owner.get("/api/map/streets/2/4/1").is(404);
        owner.get("/api/map/streets/25/1/1").is(404);
        // A page instead of a picture is never handed on.
        assertThat(owner.get("/api/map/streets/3/0/0").status()).isEqualTo(503);
    }

    @Test
    void anAddressIsFoundAndShownToThoseWhoMaySeeTheContact() {
        var owner = signUp("Places");
        var found = owner.post("/api/map/find", Map.of("text", "12 Lake Road, Dhaka & more")).ok().body();
        assertThat(ASKED.get()).contains("q=12+Lake+Road,+Dhaka+&+more");
        assertThat(found).hasSize(1);
        assertThat(found.get(0).get("lat").asString()).isEqualTo("23.810312");
        owner.post("/api/map/find", Map.of("text", " ")).is(422);

        var address = Map.of("purpose", "OFFICE", "line1", "12 Lake Road", "city", "Dhaka", "lat", "23.810312", "lng", "90.4125");
        var rima = Fill.add(owner, "contacts.contact", Map.of("name", "Rima", "kind", "PERSON", "customer", true, "addresses", List.of(address)));
        Fill.add(owner, "contacts.contact", Map.of("name", "No place", "kind", "PERSON", "customer", true));
        owner.post("/api/records/contacts.contact", Map.of("name", "Half", "kind", "PERSON", "addresses", List.of(Map.of("purpose", "HOME", "line1", "x", "lat", 1)))).is(422);
        owner.post("/api/records/contacts.contact", Map.of("name", "Far", "kind", "PERSON", "addresses", List.of(Map.of("purpose", "HOME", "line1", "x", "lat", 91, "lng", 1)))).is(422);

        var map = owner.post("/api/contacts/map", Map.of()).ok().body();
        assertThat(map.get("spots")).hasSize(1);
        assertThat(map.get("spots").get(0).get("contact").asString()).isEqualTo(rima);
        assertThat(map.get("missing").asInt()).isPositive();
        assertThat(owner.post("/api/contacts/map", Map.of("search", "Nobody like this")).ok().body().get("spots")).isEmpty();
        assertThat(owner.post("/api/contacts/map", Map.of("filters", List.of(Map.of("field", "supplier", "operator", "is", "value", true)))).ok().body().get("spots")).isEmpty();

        // Another company sees none of it.
        assertThat(signUp("Elsewhere").post("/api/contacts/map", Map.of()).ok().body().get("spots")).isEmpty();
    }
}
