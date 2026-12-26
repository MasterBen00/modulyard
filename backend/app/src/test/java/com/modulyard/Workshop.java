package com.modulyard;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Production steps that several tests take. */
class Workshop extends Stockroom {

    static final String LIST = "manufacturing.material_list", ORDER = "manufacturing.order", CHECK = "manufacturing.quality_check", PLAN = "manufacturing.quality_plan";
    final String saw;
    final String reason;

    Workshop(IntegrationTest.Browser owner) {
        super(owner);
        saw = add("manufacturing.work_centre", Map.of("name", "Saw", "labourRate", 30, "machineRate", 12));
        reason = add("manufacturing.scrap_reason", Map.of("name", "Broken"));
    }

    static Map<String, Object> step(String name, String centre, Object setup, Object run) { return Map.of("name", name, "centreId", centre, "setupMinutes", setup, "runMinutes", run); }

    IntegrationTest.Answer draft(String product, List<Map<String, Object>> materials, List<Map<String, Object>> steps) {
        return owner.post("/api/records/" + LIST, Map.of("itemId", product, "lines", materials, "steps", steps));
    }

    String list(String product, List<Map<String, Object>> materials, List<Map<String, Object>> steps) {
        var id = draft(product, materials, steps).ok().body().get("id").asString();
        act(LIST, id, "use").ok();
        return id;
    }

    /** An order that is released. */
    String order(String product, Object quantity, Object... more) {
        var values = new HashMap<String, Object>(Map.of("itemId", product, "quantity", quantity, "warehouseId", main));
        for (int i = 0; i < more.length; i += 2) values.put((String) more[i], more[i + 1]);
        return run(ORDER, values, "release");
    }

    JsonNode view(String order) { return owner.get("/api/manufacturing/orders/" + order).ok().body(); }

    String job(String order, int step) { return view(order).get("steps").get(step - 1).get("id").asString(); }

    IntegrationTest.Answer report(String order, int step, Object good, Object scrap, String... lots) {
        var body = new HashMap<String, Object>(Map.of("good", good, "scrap", scrap, "lots", List.of(lots)));
        if (!scrap.equals(0)) body.put("reason", reason);
        return owner.post(step == 0 ? "/api/manufacturing/orders/" + order + "/report" : "/api/manufacturing/work/" + job(order, step) + "/report", body);
    }

    IntegrationTest.Answer time(String order, int step, Object minutes) { return owner.post("/api/manufacturing/work/" + job(order, step) + "/time", Map.of("minutes", minutes)); }

    IntegrationTest.Answer take(String order, int line, Object quantity, String... lots) {
        return owner.post("/api/manufacturing/orders/" + order + "/take", Map.of("lines", List.of(Map.of("material", view(order).get("materials").get(line).get("id").asString(), "quantity", quantity, "lots", List.of(lots)))));
    }

    JsonNode cost(String order) { return owner.get("/api/manufacturing/orders/" + order + "/cost").ok().body(); }

    static BigDecimal sum(JsonNode of, String... names) {
        var sum = BigDecimal.ZERO;
        for (var name : names) sum = sum.add(new BigDecimal(of.get(name).asString()));
        return sum;
    }

    List<JsonNode> waiting(String item) {
        var found = new ArrayList<JsonNode>();
        for (var c : find(CHECK, "itemId", item)) if (c.get("values").get("state").asString().equals("WAITING")) found.add(c);
        return found;
    }

    IntegrationTest.Answer decide(String check, Map<String, Object> decision) { return owner.post("/api/manufacturing/checks/" + check + "/decide", decision); }
}
