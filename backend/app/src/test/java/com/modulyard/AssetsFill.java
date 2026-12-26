package com.modulyard;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class AssetsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        // Another module may have set up the books already, or not yet.
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        var today = LocalDate.now().minusDays(1);
        var place = add(owner, "assets.place", Map.of("name", "Filled room"));
        var category = add(owner, "assets.category", Map.of("name", "Filled", "method", "NONE"));
        var asset = add(owner, "assets.asset", Map.of("name", "Drill", "categoryId", category, "placeId", place));
        var old = add(owner, "assets.asset", Map.of("name", "Old drill", "categoryId", category, "placeId", place));
        var opening = owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", "3900")))).ok().body().get("rows").get(0).get("id").asString();
        owner.post("/api/assets/" + asset + "/value", with("from", "OPENING", "cost", 100, "date", today, "againstId", opening)).ok();
        owner.post("/api/assets/" + old + "/leave", with("kind", "SCRAPPED")).ok();
        var meter = add(owner, "assets.meter", Map.of("name", "Hours", "assetId", asset, "unit", "h"));
        owner.post("/api/assets/meters/" + meter + "/readings", with("value", 5)).ok();
        var checklist = add(owner, "assets.checklist", Map.of("name", "Usual", "lines", List.of(Map.of("text", "Clean", "needed", true))));
        add(owner, "assets.plan", with("name", "Yearly", "assetId", asset, "dueBy", "DATE", "every", 1, "everyUnit", "YEAR", "nextOn", LocalDate.now().plusDays(90)));
        add(owner, "assets.request", Map.of("title", "Makes a noise", "assetId", asset, "priority", "LOW"));
        var item = add(owner, "catalogue.item", Map.of("name", "Drill bit", "unitId", add(owner, "catalogue.unit", Map.of("name", "Filled bit", "symbol", "fb", "decimals", 0)), "kind", "SERVICE", "state", "ACTIVE", "cost", 3));
        add(owner, "assets.plan", with("name", "Oil", "assetId", asset, "dueBy", "DATE", "every", 1, "everyUnit", "YEAR", "nextOn", LocalDate.now().plusDays(300), "parts", List.of(Map.of("itemId", item, "quantity", 1))));
        add(owner, "assets.book", Map.of("name", "Tax", "rules", List.of(Map.of("categoryId", add(owner, "assets.category", Map.of("name", "Taxed", "method", "NONE")), "way", "REDUCING", "rate", 10))));
        // The person who does it is told once, which is written down.
        add(owner, "assets.work_order", with("title", "Repair", "assetId", asset, "checklistId", checklist, "assigneeId", owner.me().get("userId").asString(), "labour", List.of(Map.of("hours", 1)), "parts", List.of(Map.of("itemId", item, "quantity", 1)), "costs", List.of(Map.of("description", "Shop", "amount", 5))));
        add(owner, "assets.audit", Map.of("placeId", place));
        owner.put("/api/assets/settings", with("hourlyRate", 10, "autoDepreciation", true)).ok();
        Fill.add(owner, "assets.permit", with("name", "Weld the gate", "kind", "HOT", "place", "Yard", "supplierId", Fill.add(owner, "contacts.contact", Map.of("name", "Welders", "kind", "ORGANISATION", "supplier", true)), "startsAt", "2026-01-05T08:00:00+06:00", "endsAt", "2026-01-05T17:00:00+06:00", "dangers", "Fire",
                "steps", List.of(with("step", "Fire extinguisher at hand"))));
        var car = Fill.add(owner, "assets.vehicle", with("plate", "DH 12", "papers", List.of(with("kind", "INSURANCE", "untilOn", "2026-01-31"))));
        Fill.add(owner, "assets.trip", with("name", "To the bank", "vehicleId", car, "toKm", 12));
        Fill.add(owner, "assets.fuel", with("vehicleId", car, "km", 12, "amount", 5));
        var warmth = add(owner, "assets.condition", with("name", "Temperature", "assetId", asset, "unit", "°C", "high", "-15"));
        owner.post("/api/m/assets/conditions/" + warmth + "/values", Map.of("value", -18)).ok();
        Fill.add(owner, "assets.incident", with("name", "Parked wrongly", "kind", "FINE", "vehicleId", car));
        var house = add(owner, "assets.premises", with("name", "Head office", "held", "OWNED"));
        add(owner, "assets.room", with("name", "Room 1", "premisesId", house));
        var power = add(owner, "assets.utility", with("name", "Main power", "premisesId", house, "kind", "ELECTRICITY", "unit", "kWh"));
        add(owner, "assets.utility_reading", with("utilityId", power, "value", 5));
        var list = add(owner, "assets.checklist", with("name", "Fire alarm", "lines", java.util.List.of(with("text", "Alarm rings"))));
        add(owner, "assets.duty", with("name", "Fire alarm test", "premisesId", house, "checklistId", list, "everyMonths", 3, "nextOn", java.time.LocalDate.now().toString()));
        owner.daily();
    }

    private static String add(IntegrationTest.Browser owner, String type, Map<String, Object> values) { return Fill.add(owner, type, values); }

    /** Also takes nothing for a value, which Map.of does not. */
    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
}
