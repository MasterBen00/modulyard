package com.modulyard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Buying steps that several tests take. */
class PurchasingDesk {

    static final String ORDER = "purchasing.order", BILL = "accounting.bill";
    final IntegrationTest.Browser owner;
    final String supplier;

    PurchasingDesk(IntegrationTest.Browser owner) {
        this(owner, Fill.add(owner, "contacts.contact", Map.of("name", "Supplier " + System.nanoTime(), "kind", "ORGANISATION", "supplier", true)));
    }

    PurchasingDesk(IntegrationTest.Browser owner, String supplier) {
        this.owner = owner;
        this.supplier = supplier;
    }

    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    @SafeVarargs
    final String draft(Map<String, Object>... lines) { return Fill.add(owner, ORDER, Map.of("contactId", supplier, "lines", List.of(lines))); }

    @SafeVarargs
    final String order(Map<String, Object>... lines) {
        var id = draft(lines);
        act(ORDER, id, "place").ok();
        return id;
    }

    JsonNode get(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    String text(String type, String id, String field) { return get(type, id).get("values").get(field).asString(); }

    JsonNode find(String type, String field, Object value) {
        return owner.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", field, "operator", "is", "value", value)))).ok().body().get("rows");
    }

    /** The only draft bill. */
    String bill() {
        var rows = find(BILL, "state", "DRAFT");
        if (rows.size() != 1) throw new AssertionError(rows.size() + " draft bills");
        return rows.get(0).get("id").asString();
    }

    /** Changes a record the way the form does: the lines as they are, with some values changed. */
    IntegrationTest.Answer edit(String type, String id, Map<String, Object> values, Map<Integer, Map<String, Object>> lines) {
        var record = get(type, id);
        var all = new ArrayList<Map<String, Object>>();
        for (var line : record.get("values").get("lines")) {
            var copy = new HashMap<String, Object>();
            for (var name : List.of("id", "itemId", "description", "unitId", "quantity", "received", "picked", "cost", "price", "discount", "taxGroupId", "accountId")) if (line.hasNonNull(name)) copy.put(name, line.get(name).asString());
            copy.putAll(lines.getOrDefault(all.size(), Map.of()));
            all.add(copy);
        }
        var body = new HashMap<>(values);
        body.put("lines", all);
        return owner.put("/api/records/" + type + "/" + id, Map.of("version", record.get("version").asInt(), "values", body));
    }
}
