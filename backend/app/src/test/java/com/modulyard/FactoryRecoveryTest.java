package com.modulyard;

import static com.modulyard.Stockroom.line;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class FactoryRecoveryTest extends IntegrationTest {
    private static final String PLAN = "/api/manufacturing/plan";
    private static final String TRANSFER = "inventory.transfer";
    private static final String SCHEDULE = "/api/manufacturing/schedule";

    @Test
    void transferAdviceProtectsSourceDemandAndARequestOnlyMakesOneDraft() throws Exception {
        var owner = signUp("Factory transfers");
        var factory = new Workshop(owner);
        var source = factory.add("inventory.warehouse", Map.of("name", "Parts depot"));
        var material = factory.item("Plate", 5);
        factory.rule(material, "BATCH");
        factory.run(Stockroom.RECEIPT, Map.of("warehouseId", source, "contactId", factory.contact,
                "lines", List.of(line(material, 12, "cost", 5, "lots", List.of("GOOD")), line(material, 8, "cost", 5, "lots", List.of("HOLD")))), "receive");
        var lot = factory.find("inventory.lot", "number", "HOLD").get(0);
        owner.put("/api/records/inventory.lot/" + lot.get("id").asString(), Map.of("version", lot.get("version").asInt(),
                "values", Map.of("state", "HELD", "holdReason", "Awaiting inspection"))).ok();
        var url = PLAN + "?warehouse=" + factory.main;
        var today = LocalDate.parse(owner.get(url).ok().body().get("today").asString());
        factory.add("inventory.reorder_rule", Map.of("itemId", material, "warehouseId", source, "atLeast", 2, "fillTo", 2));
        factory.add(Stockroom.DELIVERY, Map.of("warehouseId", source, "contactId", factory.contact, "lines", List.of(line(material, 5))));
        var product = factory.item("Panel", 30);
        factory.list(product, List.of(line(material, 1)), List.of(Workshop.step("Cut", factory.saw, 0, 30)));
        factory.order(product, 6, "startsOn", today.plusDays(2).toString(), "dueOn", today.plusDays(4).toString());
        factory.order(product, 6, "startsOn", today.plusDays(10).toString(), "dueOn", today.plusDays(11).toString());
        var options = owner.get(url).ok().body().get("transfers");
        assertThat(options).hasSize(1);
        var first = options.get(0);
        var choice = first.get("choices").get(0);
        assertThat(first.get("item").asString()).isEqualTo(material);
        assertThat(Books.number(choice.get("quantity"))).isEqualByComparingTo("5");
        var ask = Map.of("warehouse", factory.main, "item", material, "requestId", UUID.randomUUID(), "from", choice.get("from").asString(),
                "neededOn", first.get("neededOn").asString(), "quantity", 5, "expectedOn", today.plusDays(1), "days", 60, "together", 7);
        String transfer;
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var requests = pool.invokeAll(List.<java.util.concurrent.Callable<String>>of(
                    () -> owner.post(PLAN + "/transfers", ask).ok().body().get("id").asString(),
                    () -> owner.post(PLAN + "/transfers", ask).ok().body().get("id").asString()));
            transfer = requests.get(0).get();
            assertThat(requests.get(1).get()).isEqualTo(transfer);
        }
        var after = owner.get(url).ok().body();
        assertThat(after.get("transfers")).isEmpty();
        assertThat(after.get("incoming").get(0).get("state").asString()).isEqualTo("WAITING");
        var another = new java.util.HashMap<String, Object>(ask);
        another.put("requestId", UUID.randomUUID());
        owner.post(PLAN + "/transfers", another).is(409);
        factory.act(TRANSFER, transfer, "send").ok();
        assertThat(owner.get(url).ok().body().get("incoming").get(0).get("state").asString()).isEqualTo("SENT");
        var eta = "/api/inventory/transfers/" + transfer + "/expected";
        var version = factory.get(TRANSFER, transfer).get("version").asInt();
        owner.post(eta, Map.of("version", version, "expectedOn", today.plusDays(3))).ok();
        owner.post(eta, Map.of("version", version, "expectedOn", today.plusDays(4))).is(409);
        assertThat(owner.get(url).ok().body().get("incoming").get(0).get("arrivesOn").asString()).isEqualTo(today.plusDays(3).toString());
        factory.act(TRANSFER, transfer, "arrive").ok();
        assertThat(owner.get(url).ok().body().get("incoming")).isEmpty();

        factory.run(Stockroom.RECEIPT, Map.of("warehouseId", source, "contactId", factory.contact,
                "lines", List.of(line(product, 2, "cost", 30))), "receive");
        factory.add(Stockroom.DELIVERY, Map.of("warehouseId", factory.main, "contactId", factory.contact,
                "date", today.plusDays(6), "lines", List.of(line(product, 20))));
        var productPlan = owner.get(url).ok().body();
        assertThat(productPlan.get("rows").valueStream().anyMatch(r -> r.get("item").asString().equals(product) && r.get("make").asBoolean())).isTrue();
        assertThat(productPlan.get("transfers").valueStream().filter(t -> t.get("item").asString().equals(product))
                .findFirst().orElseThrow().get("choices").get(0).get("quantity").asDouble()).isEqualTo(2);
    }

    @Test
    void maintenanceAndEarlierWorkDetermineTheStartPublishedToTheFloor() {
        var owner = signUp("Factory capacity");
        var f = new Workshop(owner);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 0, "plannedTime", true, "daysOff", List.of())).ok();
        var today = LocalDate.parse(owner.get(SCHEDULE).ok().body().get("today").asString());
        var item = f.item("Bracket", 4);
        var component = f.item("Steel", 1);
        f.receive(line(component, 10, "cost", 1));
        f.list(item, List.of(line(component, 1)), List.of(Workshop.step("Press", f.saw, 0, 60)));
        var first = f.order(item, 4, "urgent", true, "startsOn", today, "dueOn", today);
        var next = f.order(item, 4, "startsOn", today, "dueOn", today.plusDays(1));
        var path = SCHEDULE + "/orders/" + next + "/apply";
        var before = order(owner, next);
        assertThat(before.get("startsOn").asString()).isEqualTo(today.toString());
        f.add("manufacturing.maintenance_window", Map.of("name", "Overhaul", "centreId", f.saw, "startsOn", today, "endsOn", today));
        f.add("manufacturing.maintenance_window", Map.of("name", "Calibration", "centreId", f.saw, "startsOn", today.plusDays(1),
                "endsOn", today.plusDays(1), "hoursPerDay", 4));
        owner.post(path, Map.of("startsOn", today)).is(409);
        assertThat(order(owner, first).get("endsOn").asString()).isEqualTo(today.plusDays(1).toString());
        assertThat(order(owner, next).get("startsOn").asString()).isEqualTo(today.plusDays(2).toString());
        owner.post(path, Map.of("startsOn", today.plusDays(2))).ok();
        addMember(owner, "Staff").post(path, Map.of("startsOn", today.plusDays(2))).is(403);
        var floor = owner.get("/api/manufacturing/floor").ok().body().get("work").valueStream()
                .filter(r -> r.get("order").asString().equals(next)).findFirst().orElseThrow();
        assertThat(floor.get("scheduledOn").asString()).isEqualTo(today.plusDays(2).toString());
        assertThat(floor.get("dueOn").asString()).isEqualTo(today.plusDays(1).toString());
    }

    @Test
    void thePlanAndFloorDistinguishQualityHoldFromOpenSupply() {
        var owner = signUp("Factory quality");
        var f = new Workshop(owner);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 0, "plannedTime", true, "daysOff", List.of())).ok();
        var material = f.item("Copper", 2);
        var product = f.item("Winding", 10);
        var today = LocalDate.parse(owner.get(SCHEDULE).ok().body().get("today").asString());
        f.rule(material, "BATCH");
        f.add(Workshop.PLAN, Map.of("name", "Check copper", "itemId", material, "moment", "RECEIPT", "questions", List.of(Map.of("question", "Good?"))));
        f.list(product, List.of(line(material, 1)), List.of(Workshop.step("Wind", f.saw, 0, 30)));
        var order = f.order(product, 4, "startsOn", today, "dueOn", today);
        f.receive(line(material, 4, "cost", 2, "lots", List.of("WAITING")));
        f.add(Stockroom.RECEIPT, Map.of("contactId", f.contact, "warehouseId", f.main,
                "date", today.plusDays(2), "lines", List.of(line(material, 1, "lots", List.of("NEXT")))));
        var status = f.view(order).get("materials").get(0);
        assertThat(Books.number(status.get("held"))).isEqualByComparingTo("4");
        assertThat(Books.number(status.get("incoming"))).isEqualByComparingTo("1");
        assertThat(Books.number(status.get("missing"))).isEqualByComparingTo("4");
        var plan = owner.get(PLAN + "?warehouse=" + f.main).ok().body();
        assertThat(plan.get("unavailable").get(0).get("name").asString()).isEqualTo("Copper");
        assertThat(order(owner, order).get("endsOn").isNull()).isTrue();
        f.take(order, 0, 1, "WAITING").is(409);
        var check = f.waiting(material).getFirst();
        var checkId = check.get("id").asString();
        var answer = f.get(Workshop.CHECK, checkId).get("values").get("answers").get(0).get("id").asString();
        f.decide(checkId, Map.of("accept", 4, "answers", List.of(Map.of("id", answer, "ok", true)))).ok();
        assertThat(Books.number(f.view(order).get("materials").get(0).get("missing"))).isZero();
        assertThat(order(owner, order).get("endsOn").asString()).isEqualTo(today.toString());
    }

    private static JsonNode order(Browser owner, String id) {
        return owner.get(SCHEDULE).ok().body().get("rows").valueStream().filter(r -> r.get("id").asString().equals(id)).findFirst().orElseThrow();
    }
}
