package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MachineSignalsTest extends IntegrationTest {

    private static final String STOP = "manufacturing.stop";

    /** With more digits than the database keeps, which some machines and servers send. */
    private static Map<String, Object> signal(int minutesAgo, Object... more) {
        var all = new java.util.HashMap<String, Object>(Map.of("at", OffsetDateTime.now().minusMinutes(minutesAgo).withNano(123_456_123).toString()));
        for (int i = 0; i < more.length; i += 2) all.put((String) more[i], more[i + 1]);
        return all;
    }

    @Test
    void aMachineWritesItsOwnStopsAndCountsPieces() {
        var owner = signUp("Signals");
        var w = new Workshop(owner);
        var wood = w.item("Signal wood", 5);
        var chair = w.item("Signal chair", 20);
        w.receive(Stockroom.line(wood, 20, "cost", 5));
        w.list(chair, List.of(Stockroom.line(wood, 1)), List.of(Workshop.step("Saw", w.saw, 5, 5)));
        var order = w.order(chair, 5);
        var step = owner.get("/api/manufacturing/orders/" + order).ok().body().get("steps").get(0).get("id").asString();
        owner.post("/api/manufacturing/work/" + step + "/start").ok();
        var path = "/api/m/manufacturing/machines/" + w.saw + "/signals";

        // Kept while there was no connection, and not in order.
        var sent = Map.of("signals", List.of(signal(30, "state", "STOPPED", "why", "E-42 belt"), signal(60, "state", "RUNNING", "counter", 1000), signal(20, "state", "running", "counter", 1003), signal(10, "counter", 2)));
        assertThat(owner.post(path, sent).ok().body().get("used").asInt()).isEqualTo(4);
        assertThat(owner.post(path, sent).ok().body().get("late").asInt()).isEqualTo(4);
        // Three pieces, then the counter began again and showed two.
        assertThat(owner.get("/api/manufacturing/work/" + step).ok().body().get("counted").asDouble()).isEqualTo(5);
        var stops = owner.post("/api/records/" + STOP + "/find", Map.of()).ok().body().get("rows");
        assertThat(stops.size()).isEqualTo(1);
        var stop = owner.get("/api/records/" + STOP + "/" + stops.get(0).get("id").asString()).ok().body().get("record").get("values");
        assertThat(stop.get("note").asString()).contains("E-42 belt");
        assertThat(java.time.Duration.between(OffsetDateTime.parse(stop.get("startedAt").asString()), OffsetDateTime.parse(stop.get("endedAt").asString())).toMinutes()).isBetween(9L, 10L);

        owner.post(path, Map.of("signals", List.of(Map.of("state", "STOPPED", "why", "material")))).ok();
        owner.post(path, Map.of("signals", List.of(Map.of("state", "STOPPED")))).ok();
        var machine = owner.get("/api/m/manufacturing/machines").ok().body().get(0);
        assertThat(machine.get("running").asBoolean()).isFalse();
        assertThat(machine.get("why").asString()).isEqualTo("MATERIAL");

        for (var wrong : List.of(Map.of("signals", List.of()), Map.of("signals", List.of(Map.of("state", "HALF"))), Map.of("signals", List.of(Map.of("counter", -1))), Map.of("signals", List.of(Map.of("why", "x"))), Map.of("signals", List.of(signal(-60, "counter", 1)))))
            owner.post(path, wrong).is(422);
        signUp("Other machines").post(path, sent).is(404);
        owner.daily();
    }
}
