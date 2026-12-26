package com.modulyard;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Stock steps that several tests take. */
class Stockroom {

    static final String RECEIPT = "inventory.receipt", DELIVERY = "inventory.delivery", COUNT = "inventory.stock_count";
    final IntegrationTest.Browser owner;
    final String main;
    final String contact;
    final String unit;

    Stockroom(IntegrationTest.Browser owner) {
        this.owner = owner;
        main = add("inventory.warehouse", Map.of("name", "Store " + System.nanoTime()));
        contact = add("contacts.contact", Map.of("name", "Trader " + System.nanoTime(), "kind", "ORGANISATION", "customer", true, "supplier", true));
        unit = add("catalogue.unit", Map.of("name", "Item " + System.nanoTime(), "symbol", "it", "decimals", 0));
    }

    String add(String type, Map<String, Object> values) { return Fill.add(owner, type, values); }

    String item(String name, Object cost) {
        return add("catalogue.item", Map.of("name", name, "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "cost", cost));
    }

    void rule(String item, String tracking) { add("inventory.item_rule", Map.of("itemId", item, "tracking", tracking, "issueFirst", "EXPIRING")); }

    static Map<String, Object> line(String item, Object quantity, Object... more) {
        var line = new HashMap<String, Object>(Map.of("itemId", item, "quantity", quantity));
        for (int i = 0; i < more.length; i += 2) line.put((String) more[i], more[i + 1]);
        return line;
    }

    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    String run(String type, Map<String, Object> values, String... actions) {
        var id = add(type, values);
        for (var action : actions) act(type, id, action).ok();
        return id;
    }

    @SafeVarargs
    final String receive(Map<String, Object>... lines) { return run(RECEIPT, Map.of("contactId", contact, "warehouseId", main, "lines", List.of(lines)), "receive"); }

    @SafeVarargs
    final String delivery(Map<String, Object>... lines) { return add(DELIVERY, Map.of("contactId", contact, "warehouseId", main, "lines", List.of(lines))); }

    JsonNode get(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }

    JsonNode find(String type, String field, Object value) {
        return owner.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", field, "operator", "is", "value", value)))).ok().body().get("rows");
    }

    /** The main place of a warehouse. */
    String place(String warehouse) {
        for (var p : find("inventory.location", "warehouseId", warehouse)) if (p.get("values").get("name").asString().endsWith("/ Main")) return p.get("id").asString();
        throw new AssertionError("No main place");
    }

    JsonNode stock(String item) { return owner.get("/api/inventory/items/" + item).ok().body(); }

    JsonNode report(String name, String questions) { return owner.get("/api/reports/inventory." + name + "?" + questions).ok().body().get("result"); }

    BigDecimal value() {
        var report = report("value", "");
        if (!report.get("problem").isNull()) throw new AssertionError(report.get("problem"));
        return new BigDecimal(report.get("rows").get(report.get("rows").size() - 1).get("values").get(5).asString());
    }
}
