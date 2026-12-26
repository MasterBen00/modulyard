package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PickRoundsTest extends IntegrationTest {

    @Test
    void oneWalkFillsABasketForEachDelivery() {
        var owner = signUp("Round picker");
        var s = new Stockroom(owner);
        String cup = s.item("Cup", 2), plate = s.item("Plate", 3);
        s.receive(Stockroom.line(cup, 10, "cost", 2), Stockroom.line(plate, 5, "cost", 3));
        String first = s.run("inventory.delivery", Map.of("contactId", s.contact, "warehouseId", s.main, "urgent", true, "lines", List.of(Stockroom.line(cup, 3), Stockroom.line(plate, 1))), "reserve");
        String second = s.run("inventory.delivery", Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(Stockroom.line(cup, 4))), "reserve");
        var base = "/api/inventory/rounds";
        assertThat(owner.get(base + "?warehouse=" + s.main).ok().body().get("waiting").size()).isEqualTo(2);
        owner.post(base, Map.of("warehouse", s.main, "deliveries", List.of())).is(422);
        String round = owner.post(base, Map.of("warehouse", s.main, "deliveries", List.of(first, second))).ok().body().get("id").asString();
        // What one person fetches is not offered to another.
        assertThat(owner.get(base + "?warehouse=" + s.main).ok().body().get("waiting").size()).isZero();
        owner.post(base, Map.of("warehouse", s.main, "deliveries", List.of(first))).is(409);

        var steps = owner.get(base + "/" + round).ok().body().get("steps");
        assertThat(steps.size()).isEqualTo(2);
        assertThat(steps.get(0).get("name").asString()).isEqualTo("Cup");
        assertThat(Books.number(steps.get(0).get("quantity"))).isEqualByComparingTo("7");
        owner.post(base + "/" + round + "/finish").is(409);
        for (int i = 0; i < 2; i++) {
            var step = new HashMap<String, Object>(Map.of("location", steps.get(i).get("location").asString(), "item", steps.get(i).get("item").asString()));
            step.put("quantity", 99);
            owner.post(base + "/" + round + "/got", step).is(422);
            // One cup is missing on the shelf, so the second basket gets less.
            step.put("quantity", i == 0 ? 6 : 1);
            owner.post(base + "/" + round + "/got", step).ok();
        }
        var ended = owner.post(base + "/" + round + "/finish").ok().body();
        assertThat(ended.get("ready").asInt()).isEqualTo(1);
        assertThat(ended.get("missing").asInt()).isEqualTo(1);
        assertThat(Books.number(s.get("inventory.delivery", first).get("values").get("lines").get(0).get("picked"))).isEqualByComparingTo("3");
        assertThat(Books.number(s.get("inventory.delivery", second).get("values").get("lines").get(0).get("picked"))).isEqualByComparingTo("3");
        s.act("inventory.delivery", first, "deliver").ok();
        s.act("inventory.delivery", second, "deliver").ok();
        assertThat(Books.number(s.stock(cup).findValue("onHand"))).isEqualByComparingTo("4");
        owner.post(base + "/" + round + "/cancel").is(409);
        new Browser().get(base).is(401);
    }

    @Test
    void whatCostMoreThanItShouldStandsInAReport() {
        var owner = signUp("Standard coster");
        var s = new Stockroom(owner);
        String cup = s.item("Cup", 2);
        s.receive(Stockroom.line(cup, 10, "cost", 2));
        assertThat(owner.post("/api/inventory/standard-costs/from-today", Map.of()).ok().body().get("made").asInt()).isEqualTo(1);
        assertThat(owner.post("/api/inventory/standard-costs/from-today", Map.of()).ok().body().get("made").asInt()).isZero();
        s.receive(Stockroom.line(cup, 10, "cost", 3));
        var row = s.report("cost_differences", "").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(2))).isEqualByComparingTo("20");
        assertThat(Books.number(row.get(5))).isEqualByComparingTo("10");
        assertThat(Books.number(row.get(6))).isEqualByComparingTo("25");
        assertThat(Books.number(s.report("standard_value", "").get("rows").get(0).get("values").get(7))).isEqualByComparingTo("10");
        addMember(owner, "Staff").post("/api/inventory/standard-costs/from-today", Map.of()).is(403);
    }

    @Test
    void twoPeopleShareADeliveryByZone() {
        var owner = signUp("Zone picker");
        var s = new Stockroom(owner);
        String cup = s.item("Cup", 2), plate = s.item("Plate", 3);
        String left = s.add("inventory.location", Map.of("warehouseId", s.main, "label", "Left")), right = s.add("inventory.location", Map.of("warehouseId", s.main, "label", "Right"));
        s.receive(Stockroom.line(cup, 5, "cost", 2), Stockroom.line(plate, 5, "cost", 3));
        s.run("inventory.transfer", Map.of("fromId", s.place(s.main), "toId", left, "lines", List.of(Stockroom.line(cup, 5))), "send");
        s.run("inventory.transfer", Map.of("fromId", s.place(s.main), "toId", right, "lines", List.of(Stockroom.line(plate, 5))), "send");
        String delivery = s.run("inventory.delivery", Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(Stockroom.line(cup, 2), Stockroom.line(plate, 2))), "reserve");
        for (var zone : List.of(left, right)) {
            String round = owner.post("/api/inventory/rounds", Map.of("warehouse", s.main, "zone", zone, "deliveries", List.of(delivery))).ok().body().get("id").asString();
            var steps = owner.get("/api/inventory/rounds/" + round).ok().body().get("steps");
            assertThat(steps.size()).isEqualTo(1);
            owner.post("/api/inventory/rounds/" + round + "/got", Map.of("location", zone, "item", steps.get(0).get("item").asString(), "quantity", 2)).ok();
            owner.post("/api/inventory/rounds/" + round + "/finish").ok();
            var lines = s.get("inventory.delivery", delivery).get("values").get("lines");
            assertThat(Books.number(lines.get(0).get("picked"))).isEqualByComparingTo("2");
            assertThat(Books.number(lines.get(1).get("picked"))).isEqualByComparingTo(zone.equals(left) ? "0" : "2");
        }
    }
}
