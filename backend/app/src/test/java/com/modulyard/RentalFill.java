package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.RentalDesk.day;
import static com.modulyard.RentalDesk.line;
import static com.modulyard.RentalDesk.with;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class RentalFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var r = new RentalDesk(owner);
        owner.put("/api/rental/settings", with("terms", "Bring it back.", "early", "RECALCULATE", "quoteDays", 7, "opens", "09:00", "online", true, "onlineNote", "Welcome")).ok();
        add(owner, "rental.season", Map.of("name", "Summer", "startsOn", day(30), "endsOn", day(60), "everyYear", true));
        var kind = add(owner, RentalDesk.KIND, Map.of("name", "Passport"));
        r.act(RentalDesk.PAPER, add(owner, RentalDesk.PAPER, Map.of("contactId", r.customer, "kindId", kind)), "accept").ok();
        var tent = add(owner, RentalDesk.ITEM, with("name", "Tent", "kind", "UNIT", "rateId", r.rate, "deposit", 50, "documents", List.of(Map.of("kindId", kind)), "checks", List.of(Map.of("text", "Dry", "moment", "BOTH")), "parts", List.of(Map.of("partId", r.chair, "quantity", 2, "included", true))));
        r.unit(tent, "T-1");
        add(owner, "rental.route", Map.of("fromId", add(owner, "organisation.branch", Map.of("name", "Harbour")), "toId", add(owner, "organisation.branch", Map.of("name", "Airport")), "price", 20));
        add(owner, "rental.cover", Map.of("name", "Full cover", "percent", 10, "most", 50));
        add(owner, "rental.upkeep", Map.of("name", "New sensor", "itemId", r.camera, "unitId", r.two, "amount", 40));
        add(owner, RentalDesk.BLOCK, Map.of("name", "Service", "itemId", r.camera, "unitId", r.two, "startsOn", day(20), "endsOn", day(22)));
        var id = r.reserved(1, 3, List.of(line(tent, 1)));
        var checks = List.of(Map.of("about", "Tent, T-1", "text", "Dry", "good", true));
        // Another module may have set up the books already, or not yet.
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        var account = owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", "1000")))).ok().body().get("rows").get(0).get("id").asString();
        r.out(id, "checks", checks, "photos", List.of(Map.of("content", RentalDesk.PNG))).ok();
        r.post(id, "deposit/receive", "amount", 50, "accountId", account).ok();
        r.post(id, "payments", "amount", 10, "accountId", account, "method", "CASH").ok();
        var pieces = r.pieces(id);
        pieces.getFirst().putAll(Map.of("damaged", 1, "note", "Torn"));
        r.back(id, pieces, "checks", checks).ok();
        r.post(id, "invoice").ok();
        var van = add(owner, RentalDesk.ITEM, with("name", "Van", "kind", "UNIT", "rateId", r.rate, "meter", "KM", "meterFree", 100, "meterPrice", 0.5, "fuelPrice", 10));
        r.unit(van, "VAN-1");
        var trip = r.reserved(1, 2, List.of(line(van, 1)));
        r.out(trip, "readings", List.of(Map.of("hire", r.pieces(trip).getFirst().get("hire"), "meter", 1000, "fuel", 8))).ok();
        add(owner, "rental.hired_in", with("supplierId", add(owner, "contacts.contact", with("name", "Zed Hire", "kind", "ORGANISATION", "supplier", true)), "itemId", r.chair, "quantity", 1, "startsOn", RentalDesk.day(1), "endsOn", RentalDesk.day(2)));
        add(owner, "rental.operator_job", with("contractId", trip, "personId", owner.me().get("userId").asString(), "startsOn", RentalDesk.day(1), "endsOn", RentalDesk.day(1), "hourPrice", 10));
        var depot = add(owner, "organisation.branch", Map.of("name", "Rental depot"));
        var pickup = add(owner, "organisation.branch", Map.of("name", "Rental pickup"));
        var kit = add(owner, RentalDesk.ITEM, with("name", "Lighting kit", "rateId", r.rate));
        var unit = add(owner, RentalDesk.UNIT, with("name", "Lighting kit 1", "itemId", kit, "branchId", depot));
        var recovery = "/api/rental/contracts/" + r.quote(2, 3, List.of(line(kit, 1)), "branchId", pickup) + "/recovery";
        var version = owner.get(recovery).ok().body().get("version").asInt();
        owner.post(recovery, with("kind", "TRANSFER", "unit", unit, "version", version)).ok();
    }
}
