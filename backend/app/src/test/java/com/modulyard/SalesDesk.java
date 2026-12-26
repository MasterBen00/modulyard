package com.modulyard;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Selling steps that several tests take. */
class SalesDesk {

    static final String QUOTE = "sales.quote", ORDER = "sales.order", RETURN = "sales.return", INVOICE = "accounting.invoice", RECEIPT = "accounting.receipt";
    final IntegrationTest.Browser owner;
    final String email = IntegrationTest.newEmail();
    final String customer;

    SalesDesk(IntegrationTest.Browser owner) {
        this(owner, Map.of());
    }

    SalesDesk(IntegrationTest.Browser owner, Map<String, Object> more) {
        this.owner = owner;
        var values = new HashMap<String, Object>(Map.of("name", "Customer " + System.nanoTime(), "kind", "ORGANISATION", "customer", true, "email", email));
        values.putAll(more);
        customer = Fill.add(owner, "contacts.contact", values);
    }

    static Map<String, Object> work(String what, Object price, Object... more) {
        var line = new HashMap<String, Object>(Map.of("description", what, "price", price));
        for (int i = 0; i < more.length; i += 2) line.put((String) more[i], more[i + 1]);
        return line;
    }

    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    String draft(String type, Map<String, Object> values, List<Map<String, Object>> lines) {
        var all = new HashMap<>(values);
        all.put("contactId", customer);
        all.put("lines", lines);
        return Fill.add(owner, type, all);
    }

    @SafeVarargs
    final String order(Map<String, Object> values, Map<String, Object>... lines) {
        var id = draft(ORDER, values, List.of(lines));
        act(ORDER, id, "confirm").ok();
        return id;
    }

    JsonNode get(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String text(String type, String id, String field) { return get(type, id).get(field).asString(); }
    BigDecimal number(String type, String id, String field) { return Books.number(get(type, id).get(field)); }
    BigDecimal line(String order, String field) { return Books.number(get(ORDER, order).get("lines").get(0).get(field)); }

    List<String> find(String type, String field, Object value) {
        return owner.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", field, "operator", "is", "value", value)))).ok().body().get("rows").valueStream().map(r -> r.get("id").asString()).toList();
    }

    String only(String type, String state) {
        var rows = find(type, "state", state);
        if (rows.size() != 1) throw new AssertionError(rows.size() + " of " + type + " are " + state);
        return rows.getFirst();
    }

    /** Changes a record the way the form does: the lines as they are, with some values changed. */
    IntegrationTest.Answer edit(String type, String id, Map<String, Object> values, Map<Integer, Map<String, Object>> lines) {
        var record = owner.get("/api/records/" + type + "/" + id).ok().body().get("record");
        var all = new ArrayList<Map<String, Object>>();
        for (var line : record.get("values").get("lines")) {
            var copy = new HashMap<String, Object>();
            for (var name : List.of("id", "section", "itemId", "description", "unitId", "quantity", "picked", "cost", "price", "discount", "taxGroupId", "accountId", "optional", "chosen", "reason", "condition")) if (line.hasNonNull(name)) copy.put(name, line.get(name).asString());
            copy.putAll(lines.getOrDefault(all.size(), Map.of()));
            all.add(copy);
        }
        var body = new HashMap<>(values);
        body.put("lines", all);
        return owner.put("/api/records/" + type + "/" + id, Map.of("version", record.get("version").asInt(), "values", body));
    }

    /** Starts and posts the next invoice of an order. */
    String bill(String order) {
        act(ORDER, order, "bill").ok();
        var invoice = only(INVOICE, "DRAFT");
        act(INVOICE, invoice, "post").ok();
        return invoice;
    }

    void pay(String bank, String invoice, Object amount) {
        var id = Fill.add(owner, RECEIPT, Map.of("contactId", customer, "accountId", bank, "amount", amount, "lines", List.of(Map.of("documentId", invoice, "amount", amount))));
        act(RECEIPT, id, "post").ok();
    }

    /** Starts a return, sets what came back, and finishes it. */
    String giveBack(String order, Object quantity, Map<String, Object> values, String condition) {
        act(ORDER, order, "return").ok();
        var id = only(RETURN, "WAITING");
        edit(RETURN, id, values, Map.of(0, Map.of("quantity", quantity, "condition", condition))).ok();
        act(RETURN, id, "finish").ok();
        return id;
    }
}
