package com.modulyard;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps with assets that several tests take. */
class AssetsDesk {

    static final String ASSET = "assets.asset", CATEGORY = "assets.category", PLACE = "assets.place", METER = "assets.meter", PLAN = "assets.plan", REQUEST = "assets.request", ORDER = "assets.work_order",
            DISPOSAL = "assets.disposal", AUDIT = "assets.audit", CHECKLIST = "assets.checklist", BILL = "accounting.bill";
    /** The smallest PNG picture there is. */
    static final String SIGNATURE = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

    final IntegrationTest.Browser owner;
    final Books books;
    final String office, store, tools;

    AssetsDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        books = new Books(owner);
        office = add(PLACE, "name", "Office");
        store = add(PLACE, "name", "Store room");
        tools = add(CATEGORY, "name", "Tools", "method", "STRAIGHT", "lifeMonths", 12);
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    String add(String type, Object... pairs) { return Fill.add(owner, type, with(pairs)); }
    String asset(String name, Object... more) {
        var values = with("name", name, "categoryId", tools, "placeId", office);
        values.putAll(with(more));
        return Fill.add(owner, ASSET, values);
    }

    JsonNode record(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    JsonNode get(String type, String id) { return record(type, id).get("values"); }
    String text(String type, String id, String field) { return get(type, id).get(field).asString(); }
    BigDecimal money(String asset, String field) { return Books.number(get(ASSET, asset).get(field)); }
    IntegrationTest.Answer edit(IntegrationTest.Browser who, String type, String id, Object... pairs) { return who.put("/api/records/" + type + "/" + id, Map.of("version", record(type, id).get("version").asInt(), "values", with(pairs))); }
    IntegrationTest.Answer edit(String type, String id, Object... pairs) { return edit(owner, type, id, pairs); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode find(String type, String field, Object value) { return owner.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", field, "operator", "is", "value", value)))).ok().body().get("rows"); }

    IntegrationTest.Answer handOver(IntegrationTest.Browser who, String asset, Object... pairs) { return who.post("/api/assets/" + asset + "/hand-over", with(pairs)); }
    IntegrationTest.Answer handOver(String asset, Object... pairs) { return handOver(owner, asset, pairs); }
    JsonNode holding(String asset) { return owner.get("/api/assets/" + asset + "/holding").ok().body(); }

    /** An opening value from the account Opening balances. The rest are the terms. */
    IntegrationTest.Answer value(String asset, Object cost, LocalDate date, Object... terms) {
        return owner.post("/api/assets/" + asset + "/value", with("from", "OPENING", "cost", cost, "date", date, "againstId", books.account("3900"), "terms", with(terms)));
    }
    JsonNode value(String asset) { return owner.get("/api/assets/" + asset + "/value").ok().body(); }
    IntegrationTest.Answer depreciate(String month, Object... more) {
        var values = with("month", month);
        values.putAll(with(more));
        return owner.post("/api/assets/depreciation", values);
    }
    /** The amounts still to come, each as plain text. */
    List<String> plan(String asset) { return value(asset).get("plan").valueStream().map(p -> new BigDecimal(p.get("amount").asString()).stripTrailingZeros().toPlainString()).toList(); }

    IntegrationTest.Answer read(String meter, Object value, LocalDate date, Object... more) {
        var values = with("value", value, "date", date);
        values.putAll(with(more));
        return owner.post("/api/assets/meters/" + meter + "/readings", values);
    }
    IntegrationTest.Answer start(String order, Object... pairs) { return owner.post("/api/assets/orders/" + order + "/start", with(pairs)); }
    IntegrationTest.Answer finish(String order, Object... pairs) { return owner.post("/api/assets/orders/" + order + "/finish", with(pairs)); }

    JsonNode report(String key, String questions) { return owner.get("/api/reports/assets." + key + "?" + questions).ok().body().get("result"); }

    /** The register is worth exactly what the books say, and the books are right. */
    void check() {
        var result = report("books", "on=2099-12-31");
        if (!result.get("problem").isNull()) throw new AssertionError(result);
        books.check();
    }
}
