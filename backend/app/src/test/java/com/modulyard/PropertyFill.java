package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.PropertyDesk.*;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class PropertyFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var p = new PropertyDesk(owner);
        var tenant = p.person("Tina Tenant");
        var lease = p.lease(p.a, tenant, "deposit", 500, "fees", List.of(Map.of("text", "Service", "amount", 20)));
        // Another module may have set up the books already, or not yet.
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        var account = owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", "1000")))).ok().body().get("rows").get(0).get("id").asString();
        p.post(lease, "deposit/receive", "amount", 500, "accountId", account).ok();
        p.post(lease, "payments", "amount", 10, "accountId", account, "method", "CASH").ok();
        p.post(lease, "invoice").ok();
        var rule = p.rule("SIZE", "weights", List.of(Map.of("unitId", p.c, "weight", 0)));
        var cost = p.cost(rule);
        owner.post("/api/property/cost/" + cost + "/pictures", Map.of("content", PNG)).ok();
        p.act(COST, cost, "approve").ok();
        p.act(COST, cost, "share").ok();
        var meeting = add(owner, MEETING, with("name", "Yearly meeting", "propertyId", p.house, "meetsAt", java.time.OffsetDateTime.now().plusDays(9).toString(), "topics", List.of(Map.of("name", "Paint the house", "needs", "HALF"))));
        p.act(MEETING, meeting, "call").ok();
        var seen = owner.get("/api/property/meetings/" + meeting).ok().body();
        var voter = seen.get("voters").get(0);
        owner.put("/api/property/meetings/" + meeting + "/votes", Map.of("unitId", voter.get("unitId").asString(), "contactId", voter.get("contactId").asString(), "votes", Map.of(seen.get("topics").get(0).get("id").asString(), "YES"))).ok();
        var tariff = add(owner, TARIFF, with("name", "Power", "kind", "ELECTRICITY", "measure", "kWh", "steps", List.of(with("price", 2))));
        var meter = add(owner, METER, with("name", "E1", "propertyId", p.house, "unitId", p.a, "tariffId", tariff, "startDate", MONTH.minusMonths(1)));
        p.act(READING, add(owner, READING, Map.of("meterId", meter, "date", MONTH, "value", 40)), "charge").ok();
        var shop = p.lease(p.b, p.person("Shop"), "salesPercent", 5);
        p.act("property.shop_sales", add(owner, "property.shop_sales", Map.of("leaseId", shop, "fromDate", MONTH, "toDate", MONTH.plusMonths(1).minusDays(1), "sales", 900)), "charge").ok();
        add(owner, "property.committee", Map.of("name", "First committee", "propertyId", p.house, "startsOn", TODAY, "people", List.of(Map.of("contactId", tenant, "role", "CHAIR"))));
        add(owner, "property.agent_fee", Map.of("contactId", tenant, "leaseId", lease, "basis", "MONTHS", "value", 1));
        var list = add(owner, CHECKLIST, Map.of("name", "Home", "points", List.of(Map.of("room", "Hall", "text", "Keys"))));
        add(owner, INSPECTION, Map.of("leaseId", lease, "kind", "IN", "date", TODAY, "checklistId", list));
        add(owner, REPAIR, Map.of("name", "Tap", "unitId", p.a, "contactId", tenant));
        add(owner, ENQUIRY, Map.of("name", "Ed", "phone", "+8801700000000", "unitId", p.b));
        add(owner, VISITOR, Map.of("name", "Vic", "unitId", p.a));
        add(owner, PARCEL, Map.of("name", "Courier", "unitId", p.a));
        add(owner, PASS, Map.of("name", "AB 12", "unitId", p.a));
        add(owner, FOUND, Map.of("name", "Key", "propertyId", p.house));
        add(owner, HALL_BOOKING, Map.of("hallId", add(owner, HALL, Map.of("name", "Room", "propertyId", p.house)), "unitId", p.a, "contactId", tenant, "date", TODAY.plusDays(3), "starts", "10:00", "ends", "12:00"));
        add(owner, "property.big_work", Map.of("name", "Roof", "propertyId", p.house, "year", 2035, "cost", 1000));
        add(owner, DUTY, Map.of("name", "Lift", "propertyId", p.house));
        p.act(NOTICE, add(owner, NOTICE, Map.of("name", "Water", "propertyId", p.house, "audience", "ALL", "body", "No water today.")), "send").ok();
        p.act("property.sale", add(owner, "property.sale", with("unitId", p.c, "contactId", p.person("Bea Buyer"), "price", 500, "soldOn", java.time.LocalDate.now().toString())), "book").ok();
        owner.post("/api/property/buildings/" + p.block + "/close", with("month", MONTH.minusMonths(1), "feePercent", 5)).ok();
    }
}
