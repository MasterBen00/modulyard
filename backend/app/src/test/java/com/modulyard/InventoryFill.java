package com.modulyard;

import static com.modulyard.Fill.add;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class InventoryFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var s = new Stockroom(owner);
        var item = s.item("Tray", 5);
        var second = add(owner, "inventory.warehouse", Map.of("name", "Second"));
        owner.put("/api/inventory/settings", Map.of("costMethod", "AVERAGE", "allowNegative", false)).ok();
        s.rule(item, "BATCH");
        add(owner, "inventory.reorder_rule", Map.of("itemId", item, "warehouseId", s.main, "atLeast", 5, "fillTo", 50));
        var came = s.receive(Stockroom.line(item, 20, "cost", 5, "lots", List.of("T1")));
        add(owner, "inventory.landed_cost", Map.of("splitBy", "VALUE", "receipts", List.of(Map.of("receiptId", came)), "costs", List.of(Map.of("description", "Ship", "amount", 5))));
        s.run("inventory.delivery", Map.of("contactId", s.contact, "warehouseId", s.main, "lines", List.of(Stockroom.line(item, 3))), "reserve");
        add(owner, "inventory.standard_cost", Map.of("itemId", item, "cost", 4, "fromDate", "2026-01-01"));
        var round = owner.post("/api/inventory/rounds", Map.of("warehouse", s.main, "deliveries", List.of(s.find("inventory.delivery", "state", "READY").get(0).get("id").asString()))).ok();
        owner.get("/api/inventory/rounds/" + round.body().get("id").asString()).ok();
        var door = add(owner, "inventory.dock", Map.of("name", "Door 1", "warehouseId", s.main));
        add(owner, "inventory.dock_visit", Map.of("dockId", door, "purpose", "IN", "startsAt", "2026-03-02T09:00:00Z", "receipts", List.of(Map.of("receiptId", came))));
        add(owner, "inventory.dock_visit", Map.of("dockId", door, "purpose", "OUT", "startsAt", "2026-03-02T12:00:00Z", "loads", List.of(Map.of("deliveryId", s.find("inventory.delivery", "state", "READY").get(0).get("id").asString()))));
        s.run("inventory.transfer", Map.of("fromId", s.place(s.main), "toId", s.place(second), "lines", List.of(Stockroom.line(item, 2))), "send");
        s.run("inventory.adjustment", Map.of("reason", "LOST", "locationId", s.place(s.main), "lines", List.of(Stockroom.line(item, 1))), "post");
        s.run("inventory.stock_count", Map.of("warehouseId", s.main), "start");
        var shelf = add(owner, "inventory.location", Map.of("warehouseId", s.main, "label", "Shelf"));
        add(owner, "inventory.put_rule", Map.of("itemId", item, "locationId", shelf));
        var cake = s.item("Cake", 5);
        s.rule(cake, "BATCH");
        s.receive(Stockroom.line(cake, 5, "cost", 5, "lots", List.of("C1")));
        var buyer = add(owner, "contacts.contact", Map.of("name", "Cake buyer", "kind", "ORGANISATION", "customer", true, "email", IntegrationTest.newEmail()));
        s.run("inventory.delivery", Map.of("contactId", buyer, "warehouseId", s.main, "lines", List.of(Stockroom.line(cake, 1))), "deliver");
        var lot = s.find("inventory.lot", "number", "C1").get(0).get("id").asString();
        owner.put("/api/records/inventory.lot/" + lot, Map.of("version", s.get("inventory.lot", lot).get("version").asInt(), "values", Map.of("state", "RECALLED", "holdReason", "Nuts"))).ok();
        owner.post("/api/inventory/lots/" + lot + "/tell", Map.of("message", "Bring it back.")).ok();
        var sent = s.delivery(Stockroom.line(cake, 1));
        var pallet = add(owner, "inventory.package", Map.of("deliveryId", sent, "kind", "PALLET"));
        add(owner, "inventory.package", Map.of("deliveryId", sent, "insideId", pallet, "kind", "BOX", "lines", List.of(Map.of("itemId", cake, "quantity", 1))));
    }
}
