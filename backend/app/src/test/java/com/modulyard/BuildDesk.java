package com.modulyard;

import static com.modulyard.RentalDesk.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps in construction that several tests take: a rate for a wall, a client, an architect, and a project that was won. */
class BuildDesk {

    static final String RESOURCE = "construction.resource", RATE = "construction.rate", ESTIMATE = "construction.estimate", MACHINE = "construction.machine", SHEET = "construction.sheet", DRAWING = "construction.drawing", QUESTION = "construction.question", VARIATION = "construction.variation",
            DEFECT = "construction.defect", CHECKLIST = "construction.checklist", INSPECTION = "construction.inspection", INCIDENT = "construction.incident", PROJECT = "projects.project", WORK = "projects.work_item";
    static final byte[] PNG = Base64.getDecoder().decode(RentalDesk.PNG);
    final IntegrationTest.Browser owner;
    final String mason, bricks, wall, client, other;

    BuildDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        RestaurantDesk.account(owner);
        owner.put("/api/construction/settings", with("overhead", 10, "risk", 5, "profit", 5, "validDays", 30, "holdPercent", 5, "terms", "Pay each month")).ok();
        mason = Fill.add(owner, RESOURCE, with("name", "Mason", "kind", "LABOUR", "unit", "hour", "cost", 20));
        bricks = Fill.add(owner, RESOURCE, with("name", "Bricks", "kind", "MATERIAL", "unit", "piece", "cost", "0.5", "waste", 10));
        wall = Fill.add(owner, RATE, with("code", "BR1", "name", "Brick wall", "section", "Walls", "unit", "m²", "lines", List.of(with("resourceId", mason, "quantity", 1), with("resourceId", bricks, "quantity", 60))));
        client = Fill.add(owner, "contacts.contact", with("name", "Client", "kind", "ORGANISATION", "customer", true, "email", IntegrationTest.newEmail()));
        other = Fill.add(owner, "contacts.contact", with("name", "Architect", "kind", "ORGANISATION", "supplier", true, "email", IntegrationTest.newEmail()));
    }

    static LocalDate day(int ahead) { return LocalDate.now(ZoneId.of("Asia/Dhaka")).plusDays(ahead); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    BigDecimal number(String type, String id, String field) { return new BigDecimal(values(type, id).get(field).asString()); }
    String text(String type, String id, String field) { return values(type, id).get(field).asString(); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    IntegrationTest.Answer change(String type, String id, Map<String, Object> values) { return owner.put("/api/records/" + type + "/" + id, with("version", owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", values)); }
    JsonNode project(String id) { return owner.get("/api/construction/projects/" + id).ok().body(); }
    /** 100 m² of wall, and 10 m² that the client may add. */
    String estimate() { return Fill.add(owner, ESTIMATE, with("name", "House", "contactId", client, "lines", List.of(with("rateId", wall, "quantity", 100), with("rateId", wall, "name", "Garden wall", "quantity", 10, "optional", true)))); }
    String open(String type, String id) {
        var parts = owner.get("/api/construction/pages/" + type + "/" + id).ok().body().get("address").asString().split("/");
        return "/api/open/construction/" + parts[parts.length - 2] + "/" + parts[parts.length - 1];
    }
    String start(String estimate, String billing) { return owner.post("/api/construction/estimates/" + estimate + "/start", with("billing", billing, "startsOn", day(-20), "endsOn", day(40))).ok().body().get("id").asString(); }
    String won(String billing) {
        var estimate = estimate();
        owner.post("/api/construction/estimates/" + estimate + "/yes", with("by", "Client")).ok();
        return start(estimate, billing);
    }
    String item(String project, String code) { return owner.post("/api/records/" + WORK + "/find", with("filters", List.of(with("field", "projectId", "operator", "is", "value", project), with("field", "code", "operator", "is", "value", code)), "size", 5)).ok().body().get("rows").get(0).get("id").asString(); }
    String sheet(String project, int ago, Object... more) {
        var item = item(project, "1.1");
        var v = with("projectId", project, "date", day(-ago), "labour", List.of(with("name", "Masons", "resourceId", mason, "workItemId", item, "people", 2, "hours", 8)), "done", List.of(with("workItemId", item, "quantity", 12)));
        v.putAll(with(more));
        return Fill.add(owner, SHEET, v);
    }
}
