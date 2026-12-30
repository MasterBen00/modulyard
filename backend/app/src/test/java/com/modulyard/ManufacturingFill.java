package com.modulyard;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class ManufacturingFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var w = new Workshop(owner);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 10, "plannedTime", true)).ok();
        var wood = w.item("Fill wood", 5);
        var chair = w.item("Fill chair", 20);
        w.receive(Stockroom.line(wood, 20, "cost", 5));
        w.list(chair, List.of(Stockroom.line(wood, 2)), List.of(Workshop.step("Saw", w.saw, 5, 5)));
        w.add(Workshop.PLAN, Map.of("name", "Chair", "itemId", chair, "moment", "END", "questions", List.of(Map.of("question", "Straight?"))));
        var tool = w.add("manufacturing.gauge", Map.of("name", "Caliper", "everyMonths", 12));
        w.add("manufacturing.calibration", Map.of("gaugeId", tool, "date", java.time.LocalDate.now().toString(), "doneBy", "Lab", "result", "GOOD", "lines", List.of(Map.of("real", 10, "shown", 10, "allowed", 0))));
        var order = w.order(chair, 5);
        w.time(order, 1, 10).ok();
        w.report(order, 1, 2, 1).ok();
        w.add("manufacturing.work_centre", Map.of("name", "Fill oven", "operators", List.of(Map.of("personId", owner.me().get("userId").asString()))));
        w.add("manufacturing.stop", Map.of("centreId", w.saw, "why", "BROKEN"));
        var tomorrow = java.time.LocalDate.now().plusDays(2);
        w.add("manufacturing.maintenance_window", Map.of("name", "Saw calibration", "centreId", w.saw, "startsOn", tomorrow, "endsOn", tomorrow));
        var supply = w.add("inventory.warehouse", Map.of("name", "Material store"));
        var transfer = w.add("inventory.transfer", Map.of("fromId", w.place(supply), "toId", w.place(w.main),
                "lines", List.of(Stockroom.line(wood, 1))));
        IntegrationTest.everything().sql("""
                INSERT INTO manufacturing.transfer_request
                    (company_id, request_id, transfer_id, warehouse_id, item_id, from_id, quantity, needed_on, expected_on)
                VALUES (?, uuidv7(), ?::uuid, ?::uuid, ?::uuid, ?::uuid, 1, ?, ?)
                """).params(owner.companyId(), transfer, w.main, wood, supply, tomorrow, tomorrow).update();
        owner.post("/api/m/manufacturing/machines/" + w.saw + "/signals", Map.of("signals", List.of(Map.of("counter", 5)))).ok();
        w.add("manufacturing.problem", Map.of("title", "Loose legs", "actions", List.of(Map.of("what", "New glue"))));
        var dust = w.item("Fill dust", 1);
        w.add("manufacturing.material_list", Map.of("itemId", w.item("Zinc board", 5), "lines", List.of(Map.of("itemId", dust, "quantity", 1)), "byProducts", List.of(Map.of("itemId", w.item("Fill chips", 1), "quantity", 1))));
        owner.post("/api/manufacturing/orders/" + order + "/by-products", Map.of("item", dust, "quantity", 1)).ok();
        var next = owner.post("/api/manufacturing/lists/" + w.list(w.item("Zinc lid", 5), List.of(Map.of("itemId", dust, "quantity", 1)), List.of()) + "/version").ok().body().get("id").asString();
        var painter = w.add("contacts.contact", Map.of("name", "Fill painter", "kind", "ORGANISATION", "supplier", true));
        var painted = w.item("Zinc tray", 5);
        w.list(painted, List.of(Stockroom.line(wood, 1)), List.of(Map.of("name", "Paint", "supplierId", painter, "price", 3)));
        var tray = w.order(painted, 2);
        var step = owner.get("/api/manufacturing/orders/" + tray).ok().body().get("steps").get(0).get("id").asString();
        owner.post("/api/manufacturing/work/" + step + "/send", Map.of("quantity", 1)).ok();
        owner.post("/api/manufacturing/schedule/copies", Map.of("name", "Fill copy", "content", Map.of("early", true))).ok();
        w.add("manufacturing.ingredient", Map.of("itemId", dust, "label", "Dust", "grams", 1));
        var plank = w.item("Zinc plank", 5);
        w.list(plank, List.of(Stockroom.line(wood, 1)), List.of(Workshop.step("Plane", w.saw, 0, 1)));
        var planks = w.order(plank, 2);
        owner.post("/api/manufacturing/orders/" + planks + "/bundles", Map.of("size", 2)).ok();
        owner.post("/api/manufacturing/bundles/" + owner.get("/api/manufacturing/orders/" + planks + "/bundles").ok().body().get(0).get("id").asString() + "/done", Map.of()).ok();
        w.add("manufacturing.engineering_change", Map.of("name", "Fill change", "listId", next, "reason", "COST", "why", "Cheaper"));
    }
}
