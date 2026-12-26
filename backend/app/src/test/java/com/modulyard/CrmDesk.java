package com.modulyard;

import static com.modulyard.Fill.add;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** CRM steps that several tests take. */
class CrmDesk {

    static final String LEAD = "crm.lead", DEAL = "crm.deal", STAGE = "crm.stage", CONTACT = "contacts.contact";
    final IntegrationTest.Browser owner;

    CrmDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        owner.post("/api/m/crm/start").ok();
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    JsonNode get(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    JsonNode values(String type, String id) { return get(type, id).get("values"); }
    String text(String type, String id, String field) { return values(type, id).get(field).asString(); }

    IntegrationTest.Answer edit(IntegrationTest.Browser who, String type, String id, Object... pairs) {
        return who.put("/api/records/" + type + "/" + id, Map.of("version", get(type, id).get("version").asInt(), "values", with(pairs)));
    }
    IntegrationTest.Answer edit(String type, String id, Object... pairs) { return edit(owner, type, id, pairs); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    JsonNode find(String type, String field, Object value) {
        return owner.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", field, "operator", "is", "value", value)))).ok().body().get("rows");
    }
    String id(String type, String name) { return find(type, "name", name).get(0).get("id").asString(); }
    String stage(String label) { return id(STAGE, "Sales / " + label); }

    String lead(Object... pairs) { return add(owner, LEAD, with(pairs)); }
    String customer(String name, String email) { return add(owner, CONTACT, Map.of("name", name, "kind", "PERSON", "email", email)); }
    String deal(String name, Object... pairs) {
        var values = with(pairs);
        values.put("name", name);
        values.computeIfAbsent("contactId", k -> customer("Buyer of " + name, "buyer" + System.nanoTime() + "@example.test"));
        return add(owner, DEAL, values);
    }
    IntegrationTest.Answer move(String deal, String stage) { return edit(DEAL, deal, "stageId", stage(stage)); }
    IntegrationTest.Answer close(String deal, boolean won, String reason) { return owner.post("/api/m/crm/deals/" + deal + "/close", with("won", won, "reasonId", reason == null ? null : id("crm.reason", reason))); }
    IntegrationTest.Answer convert(String lead) { return owner.post("/api/m/crm/leads/" + lead + "/convert"); }

    JsonNode report(String key, String questions) { return owner.get("/api/reports/crm." + key + "?" + questions).ok().body().get("result"); }

    /** Seconds in each stage, oldest first. */
    JsonNode visits(String deal) { return owner.get("/api/m/crm/deals/" + deal + "/stages").ok().body().get("visits"); }

    int count(String sql, UUID company) { return IntegrationTest.everything().sql(sql).param(company).query(Integer.class).single(); }
    static BigDecimal number(JsonNode value) { return Books.number(value); }
}
