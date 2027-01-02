package com.modulyard;

import static com.modulyard.Fill.with;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps in a car workshop that several tests take: two lifts, a price list, a sheet to check with, and one customer with a car. */
class GarageDesk {

    static final String BAY = "garage.bay", VEHICLE = "garage.vehicle", SHEET = "garage.sheet", CHECK = "garage.check_up", LATER = "garage.later", TYRES = "garage.tyres", COURTESY = "garage.courtesy", DRIVE = "garage.drive", CAR_JOB = "repairs.job", CAR = "repairs.device";
    static final ZoneId ZONE = ZoneId.of("Asia/Dhaka");
    final IntegrationTest.Browser owner;
    final String account, kind, service, pads, one, two, ada, email = IntegrationTest.newEmail();

    GarageDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        account = Books.account(owner);
        settings();
        kind = Fill.add(owner, "repairs.kind", with("name", "Car", "plate", true, "meter", "DISTANCE", "open", true));
        service = Fill.add(owner, "repairs.fault", with("name", "Service", "kindId", kind, "price", 100, "minutes", 120, "open", true));
        pads = Fill.add(owner, "repairs.fault", with("name", "New brake pads", "kindId", kind, "price", 80, "minutes", 60, "open", true));
        one = Fill.add(owner, BAY, with("name", "Lift 1", "kind", "LIFT", "online", true, "place", 1));
        two = Fill.add(owner, BAY, with("name", "Lift 2", "kind", "LIFT", "online", false, "place", 2));
        Fill.add(owner, SHEET, with("name", "Usual", "lines", List.of(with("area", "Tyres", "text", "Front left", "unit", "mm", "amber", 3, "red", 1.6), with("area", "Brakes", "text", "Pads", "unit", "mm", "amber", 4, "red", 2, "faultId", pads), with("area", "Brakes", "text", "Play", "unit", "mm", "amber", 1, "red", 2), with("area", "Around", "text", "Wipers"))));
        ada = person("Ada", email);
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(ZONE).plusDays(ahead); }
    static String at(int ahead, int hour, int minute) { return day(ahead).atTime(hour, minute).atZone(ZONE).toOffsetDateTime().toString(); }
    static String at(int ahead, int hour) { return at(ahead, hour, 0); }

    void settings(Object... more) {
        var v = with("pageOpen", true, "opens", "08:00", "closes", "16:00", "days", List.of(1, 2, 3, 4, 5, 6, 7), "closed", List.of(), "leadHours", 0, "aheadDays", 60, "leastMinutes", 60, "offerCar", true, "dueMail", true, "dueDays", 30, "laterMonths", 3, "tyreRed", 1.6, "tyreAmber", 3);
        v.putAll(with(more));
        owner.put("/api/garage/settings", v).ok();
    }
    String person(String name, String email) { return Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", email)); }
    String car(String plate) { return Fill.add(owner, CAR, with("reminders", true, "contactId", ada, "kindId", kind, "brand", "Nova", "model", "Estate", "plate", plate, "meter", 1000)); }
    /** A car of Ada is here for a service she agreed to. */
    String take(String car) {
        var job = owner.post("/api/repairs/jobs", with("contactId", ada, "deviceId", car, "problem", "Service", "faults", List.of(service))).ok().body().get("id").asString();
        owner.post("/api/repairs/jobs/" + job + "/yes", with("by", "Ada")).ok();
        return job;
    }
    IntegrationTest.Answer plan(String job, String bay, String from, String to, Object... more) {
        var v = with("job", job, "bay", bay, "startsAt", from, "endsAt", to, "waits", false);
        v.putAll(with(more));
        return owner.post("/api/garage/slots", v);
    }
    String check(String job) { return owner.post("/api/garage/checks", with("job", job)).ok().body().get("id").asString(); }
    JsonNode sheet(String check) { return owner.get("/api/garage/checks/" + check).ok().body(); }
    JsonNode line(String check, String text) {
        for (var l : sheet(check).get("lines")) if (l.get("text").asString().equals(text)) return l;
        throw new AssertionError("No line " + text);
    }
    void look(String check, String text, Object... values) {
        var v = with("id", line(check, text).get("id").asString());
        v.putAll(with(values));
        owner.put("/api/garage/checks/" + check, with("lines", List.of(v), "meter", 1100)).ok();
    }
    /** Front left is worn, the pads must go, play is fine, and nobody looked at the wipers. */
    String found(String job) {
        var check = check(job);
        look(check, "Front left", "value", 2.5, "price", 90);
        look(check, "Pads", "value", 1.5, "faultId", pads);
        look(check, "Play", "value", 0.5);
        return check;
    }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    JsonNode rows(String type) { return owner.post("/api/records/" + type + "/find", Map.of()).ok().body().get("rows"); }
    String open() { return "/api/open/garage/" + owner.companyId(); }
    /** The page of this car, as its address in the interface. */
    String page(String job) {
        var address = owner.get("/api/garage/jobs/" + job).ok().body().get("page").asString();
        return open() + "/car/" + address.substring(address.lastIndexOf('/') + 1);
    }
    String courtesy(String plate, Object... more) {
        var v = with("name", "Loan car", "plate", plate, "meter", 500, "fuelNow", 8, "dayPrice", 10, "freeDistance", 100, "distancePrice", 0.5, "fuelPrice", 7);
        v.putAll(with(more));
        return Fill.add(owner, COURTESY, v);
    }
    IntegrationTest.Answer out(String drive, Object... more) {
        var v = with("driver", "Ada", "licence", "L-77", "seen", true, "meter", 500, "fuel", 8, "signature", Fill.PNG);
        v.putAll(with(more));
        return owner.post("/api/garage/drives/" + drive + "/out", v);
    }
}
