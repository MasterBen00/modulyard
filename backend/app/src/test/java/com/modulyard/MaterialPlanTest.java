package com.modulyard;

import static com.modulyard.Stockroom.line;
import static com.modulyard.Workshop.step;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class MaterialPlanTest extends IntegrationTest {

    private static JsonNode row(JsonNode plan, String item) {
        return StreamSupport.stream(plan.get("rows").spliterator(), false).filter(r -> r.get("item").asString().equals(item)).findFirst().orElseThrow();
    }

    private static void says(JsonNode row, boolean make, String quantity, LocalDate needed, LocalDate start) {
        assertThat(row.get("make").asBoolean()).isEqualTo(make);
        assertThat(Books.number(row.get("quantity"))).isEqualByComparingTo(quantity);
        assertThat(row.get("neededOn").asString()).isEqualTo(needed.toString());
        assertThat(row.get("startOn").asString()).isEqualTo(start.toString());
    }

    @Test
    void ordersBecomeAPlanForEveryLevelAndTheSamePlanIsNotMadeTwice() {
        var owner = signUp("Tables");
        new Books(owner);
        var w = new Workshop(owner);
        var p = new PurchasingDesk(owner);
        var table = w.item("Table", 50);
        var frame = w.item("Frame", 20);
        var wood = w.item("Wood", 5);
        var screw = w.item("Screw", 1);
        w.list(frame, List.of(line(wood, 3)), List.of());
        w.list(table, List.of(line(frame, 1), line(screw, 8)), List.of(step("Build", w.add("manufacturing.work_centre", Map.of("name", "Bench")), 0, 100)));
        w.receive(line(table, 2, "cost", 50), line(wood, 10, "cost", 5));
        w.add("purchasing.supplier_price", Map.of("contactId", p.supplier, "itemId", wood, "price", 5, "days", 5));
        var today = LocalDate.parse(owner.get("/api/manufacturing/plan?warehouse=" + w.main).ok().body().get("today").asString());
        // Screws are on their way, but only after they are needed.
        w.add(Stockroom.RECEIPT, Map.of("contactId", w.contact, "warehouseId", w.main, "date", today.plusDays(30).toString(), "lines", List.of(line(screw, 48))));
        for (var ask : List.of(List.of(20, 5), List.of(23, 3), List.of(100, 50)))
            w.add(Stockroom.DELIVERY, Map.of("contactId", w.contact, "warehouseId", w.main, "date", today.plusDays(ask.get(0)).toString(), "lines", List.of(line(table, ask.get(1)))));

        var plan = owner.get("/api/manufacturing/plan?warehouse=" + w.main).ok().body();
        assertThat(plan.get("rows")).hasSize(3);
        // Two orders within a week are made at once. 600 minutes take two days.
        says(row(plan, table), true, "6", today.plusDays(20), today.plusDays(18));
        assertThat(row(plan, table).get("reasons")).hasSize(1);
        says(row(plan, frame), true, "6", today.plusDays(18), today.plusDays(18));
        says(row(plan, wood), false, "8", today.plusDays(18), today.plusDays(13));
        assertThat(row(plan, wood).get("supplier").asString()).isEqualTo(p.supplier);
        assertThat(plan.get("hurry")).hasSize(1);
        assertThat(plan.get("hurry").get(0).get("neededOn").asString()).isEqualTo(today.plusDays(18).toString());

        // Met one by one, the second order needs its own run.
        var single = owner.get("/api/manufacturing/plan?together=1&warehouse=" + w.main).ok().body();
        assertThat(StreamSupport.stream(single.get("rows").spliterator(), false).filter(r -> r.get("item").asString().equals(table))).hasSize(2);

        var chosen = new ArrayList<Map<String, Object>>();
        for (var r : plan.get("rows")) {
            var c = new java.util.HashMap<String, Object>(Map.of("item", r.get("item").asString(), "make", r.get("make").asBoolean(), "quantity", r.get("quantity").asString(), "neededOn", r.get("neededOn").asString(), "startOn", r.get("startOn").asString()));
            if (!r.get("supplier").isNull()) c.put("supplier", r.get("supplier").asString());
            chosen.add(c);
        }
        addMember(owner, "Staff").post("/api/manufacturing/plan", Map.of("warehouse", w.main, "rows", chosen)).is(403);
        owner.post("/api/roles", Map.of("name", "Material buyer", "permissions", Map.of(
                "manufacturing.material_plan.view", "ALL", "purchasing.order.create", "ALL", "purchasing.order.view", "ALL",
                "contacts.contact.view", "ALL", "inventory.warehouse.view", "ALL", "catalogue.item.view", "ALL"))).ok();
        var buyer = addMember(owner, "Material buyer");
        assertThat(buyer.get("/api/manufacturing/plan?warehouse=" + w.main).ok().body().get("rows")).hasSize(3);
        var make = chosen.stream().filter(c -> (Boolean) c.get("make")).toList();
        var buy = chosen.stream().filter(c -> !(Boolean) c.get("make")).toList();
        buyer.post("/api/manufacturing/plan", Map.of("warehouse", w.main, "rows", make)).is(403);
        var made = owner.post("/api/manufacturing/plan", Map.of("warehouse", w.main, "rows", make)).ok().body();
        assertThat(made.get("make").asInt()).isEqualTo(2);
        assertThat(buyer.post("/api/manufacturing/plan", Map.of("warehouse", w.main, "rows", buy)).ok().body().get("buy").asInt()).isEqualTo(1);
        var order = p.find(PurchasingDesk.ORDER, "contactId", p.supplier).get(0);
        assertThat(order.get("values").get("state").asString()).isEqualTo("DRAFT");
        assertThat(order.get("values").get("expectedOn").asString()).isEqualTo(today.plusDays(18).toString());
        assertThat(owner.get("/api/manufacturing/plan?warehouse=" + w.main).ok().body().get("rows")).isEmpty();
    }

    @Test
    void whatIsTooLateOrBelowTheLowestAmountStartsToday() {
        var owner = signUp("Low");
        new Books(owner);
        var w = new Workshop(owner);
        var soap = w.item("Soap", 2);
        var oil = w.item("Oil", 1);
        w.list(soap, List.of(line(oil, 2)), List.of(step("Cook", w.add("manufacturing.work_centre", Map.of("name", "Pot")), 1000, 0)));
        w.add("inventory.reorder_rule", Map.of("itemId", soap, "warehouseId", w.main, "atLeast", 10, "fillTo", 40));
        var plan = owner.get("/api/manufacturing/plan?warehouse=" + w.main).ok().body();
        var today = LocalDate.parse(plan.get("today").asString());
        says(row(plan, soap), true, "40", today, today);
        assertThat(row(plan, soap).get("late").asBoolean()).isTrue();
        says(row(plan, oil), false, "80", today, today);
        assertThat(row(plan, oil).get("unknown").asBoolean()).isTrue();
        owner.get("/api/manufacturing/plan?days=0&warehouse=" + w.main).is(422);
    }
}
