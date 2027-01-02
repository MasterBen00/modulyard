package com.modulyard;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Property steps that several tests take: a building with three flats, one owner, and leases that began two months ago. */
class PropertyDesk {

    static final String PROPERTY = "property.property", BUILDING = "property.building", UNIT = "property.unit", RESIDENT = "property.resident", ENQUIRY = "property.enquiry", LEASE = "property.lease", RULE = "property.rule", TARIFF = "property.tariff", METER = "property.meter",
            READING = "property.reading", COST = "property.cost", CHECKLIST = "property.checklist", INSPECTION = "property.inspection", REPAIR = "property.repair", NOTICE = "property.notice", VISITOR = "property.visitor", PARCEL = "property.parcel", PASS = "property.vehicle_pass", FOUND = "property.found_thing", HALL = "property.hall", HALL_BOOKING = "property.hall_booking", DUTY = "property.duty", MEETING = "property.meeting";
    /** The smallest PNG there is. */
    static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";
    /** Taken again for each desk, since the tests may run past midnight. */
    static LocalDate TODAY = com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()), MONTH = TODAY.withDayOfMonth(1);

    final IntegrationTest.Browser owner;
    final String house, block, landlord, a, b, c;

    PropertyDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        TODAY = com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault());
        MONTH = TODAY.withDayOfMonth(1);
        // Nothing is charged ahead, so the tests give the same sums on every day of the month.
        settings(false);
        house = Fill.add(owner, PROPERTY, Map.of("name", "Court", "kind", "HOMES"));
        block = Fill.add(owner, BUILDING, Map.of("name", "Block 1", "propertyId", house));
        landlord = person("Lora Lord");
        a = unit("A", 50);
        b = unit("B", 30);
        c = unit("C", 20);
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static BigDecimal amount(JsonNode node, String field) { return new BigDecimal(node.get(field).asString()); }

    void settings(boolean automatic) { owner.put("/api/property/settings", Map.of("dueDays", 5, "daysAhead", 0, "automatic", automatic, "emailBills", true)).ok(); }
    String person(String name) { return Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", IntegrationTest.newEmail())); }
    String email(String contact) { return owner.get("/api/records/contacts.contact/" + contact).ok().body().get("record").get("values").get("email").asString(); }
    String unit(String name, int size) { return Fill.add(owner, UNIT, with("name", name, "propertyId", house, "buildingId", block, "kind", "HOME", "size", size, "rent", 1000, "owners", List.of(Map.of("contactId", landlord, "share", 100)))); }

    String draft(String unit, String tenant, Object... more) {
        var values = with("unitId", unit, "contactId", tenant, "startsOn", MONTH.minusMonths(2), "rent", 1000, "firstOfMonth", true, "paysShared", true);
        values.putAll(with(more));
        return Fill.add(owner, LEASE, values);
    }
    String lease(String unit, String tenant, Object... more) {
        var id = draft(unit, tenant, more);
        act(LEASE, id, "start").ok();
        return id;
    }

    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String state(String type, String id) { return values(type, id).get("state").asString(); }
    JsonNode money(String lease) { return owner.get("/api/property/leases/" + lease).ok().body().get("money"); }
    IntegrationTest.Answer post(String lease, String path, Object... values) { return owner.post("/api/property/leases/" + lease + "/" + path, with(values)); }

    /** What is charged on a lease, all together. */
    BigDecimal charged(String lease) {
        var sum = BigDecimal.ZERO;
        for (var l : money(lease).get("charges")) sum = sum.add(amount(l, "amount"));
        return sum;
    }
    String cost(String rule, Object... more) {
        var values = with("name", "Lift", "propertyId", house, "fromDate", MONTH.minusMonths(1), "toDate", MONTH.minusDays(1), "amount", 100, "ruleId", rule, "receipt", "R-1");
        values.putAll(with(more));
        return Fill.add(owner, COST, values);
    }
    String rule(String by, Object... more) {
        var values = with("name", "By " + by, "by", by, "emptyPays", true);
        values.putAll(with(more));
        return Fill.add(owner, RULE, values);
    }
    JsonNode division(String cost) { return owner.get("/api/property/costs/" + cost).ok().body(); }
}
