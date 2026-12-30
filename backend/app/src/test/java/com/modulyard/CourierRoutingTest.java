package com.modulyard;

import static com.modulyard.DeliveryDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class CourierRoutingTest extends IntegrationTest {
    private static final AtomicBoolean DOWN = new AtomicBoolean();
    private static final AtomicReference<String> PATH = new AtomicReference<>();
    private static HttpServer server;

    @DynamicPropertySource
    static void routing(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/route/v1/driving/", exchange -> {
            PATH.set(exchange.getRequestURI().getPath());
            if (DOWN.get()) {
                exchange.sendResponseHeaders(503, -1);
            } else {
                var legs = """
                        {"code":"Ok","routes":[{"legs":[{"duration":2100,"distance":5000},{"duration":900,"distance":2500},{"duration":600,"distance":1000}]}]}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, legs.length);
                exchange.getResponseBody().write(legs);
            }
            exchange.close();
        });
        server.start();
        registry.add("modulyard.delivery.routing-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterAll
    static void stop() { if (server != null) server.stop(0); }

    @Test
    void routeEtasUseOrderedRoadLegsAndFallBackWhenRoutingIsDown() {
        var desk = new DeliveryDesk(signUp("Road ETAs"));
        var one = desk.job("recipient", "First", "windowTo", "09:30", "lat", "23.79", "lng", "90.41");
        var two = desk.job("recipient", "Second", "lat", "23.78", "lng", "90.43");
        var driver = desk.driver("Road driver", null);
        var route = desk.route(driver, one, two);
        var path = "/api/delivery/routes/" + route;
        var plan = desk.owner.get(path).ok().body();
        assertThat(plan.get("road").asBoolean()).isTrue();
        assertThat(plan.get("stops").get(0).get("job").asString()).isEqualTo(one);
        assertThat(plan.get("stops").get(0).get("warnings").toString()).contains("09:35");
        assertThat(Duration.between(Instant.parse(plan.get("start").asString()), Instant.parse(plan.get("end").asString()))).isEqualTo(Duration.ofMinutes(70));
        assertThat(plan.get("km").asDouble()).isEqualTo(8.5);
        assertThat(PATH.get()).contains("90.4,23.8;90.41,23.79;90.43,23.78;90.4,23.8");
        DOWN.set(true);
        desk.settings("depotLat", "23.81").ok();
        var fallback = desk.owner.get(path).ok().body();
        assertThat(fallback.get("road").asBoolean()).isFalse();
        assertThat(fallback.get("km").asDouble()).isNotEqualTo(8.5);
    }
}
