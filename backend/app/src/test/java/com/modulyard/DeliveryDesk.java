package com.modulyard;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Steps that several delivery tests take. It is early afternoon in this company, so hours before and after now are today. */
class DeliveryDesk {

    static final String JOB = "delivery.job", ROUTE = "delivery.route", DRIVER = "delivery.driver", VEHICLE = "delivery.vehicle", AREA = "delivery.area", REASON = "delivery.reason", HANDOVER = "delivery.handover";
    /** The smallest picture there is, and the start of a JPEG. */
    static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";
    static final String JPEG = Base64.getEncoder().encodeToString(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 1, 2, 3, 4, 5, 6});

    final IntegrationTest.Browser owner;
    final String reason;
    final ZoneId zone;

    DeliveryDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        int ahead = 14 - Instant.now().atOffset(ZoneOffset.UTC).getHour();
        zone = ZoneId.of("Etc/GMT" + (ahead > 0 ? "-" + ahead : "+" + -ahead));
        IntegrationTest.everything().sql("UPDATE platform.company SET time_zone = ? WHERE id = ?").params(zone.getId(), owner.companyId()).update();
        reason = Fill.add(owner, REASON, Map.of("name", "Nobody at home"));
        settings("proof", "NONE").ok();
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    LocalDate today() { return com.modulyard.platform.Today.in(zone); }

    IntegrationTest.Answer settings(Object... more) {
        var values = with("depotName", "Depot", "depotLat", "23.80", "depotLng", "90.40", "startTime", "09:00", "speed", 20, "stopMinutes", 5, "proof", "NONE", "mostTries", 3, "locationDays", 14, "trackDays", 30, "tellPlanned", true, "tellOnWay", true, "tellResult", true, "sms", false, "autoJobs", false);
        values.putAll(with(more));
        return owner.put("/api/delivery/settings", values);
    }

    String driver(String name, IntegrationTest.Browser person, Object... more) {
        var values = with("name", name, "userId", person == null ? null : person.me().get("userId").asString());
        values.putAll(with(more));
        return Fill.add(owner, DRIVER, values);
    }

    String job(Object... more) {
        var values = with("recipient", "Rima Das", "address", "House 1, Road 2, Banani", "lat", "23.79", "lng", "90.41", "date", today());
        values.putAll(with(more));
        return Fill.add(owner, JOB, values);
    }

    IntegrationTest.Answer assign(String driver, String... jobs) { return owner.post("/api/delivery/assign", with("driver", driver, "date", today(), "jobs", List.of(jobs), "handed", false)); }
    String route(String driver, String... jobs) { return assign(driver, jobs).ok().body().get("id").asString(); }

    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String text(String job, String field) { return values(JOB, job).get(field).asString(); }
    JsonNode view(String job) { return owner.get("/api/delivery/jobs/" + job).ok().body(); }
    IntegrationTest.Answer step(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode board() { return owner.get("/api/delivery/board").ok().body(); }

    /** The open or finished stop of a job on this route. */
    String stop(String route, String job) {
        for (var s : owner.get("/api/delivery/routes/" + route).ok().body().get("stops")) if (s.get("job").asString().equals(job)) return s.get("id").asString();
        throw new AssertionError("Not on this route");
    }

    static String ago(int minutes) { return Instant.now().minus(Duration.ofMinutes(minutes)).toString(); }

    static Map<String, Object> act(String kind, Object... more) {
        var values = with("key", UUID.randomUUID(), "kind", kind, "at", Instant.now().toString());
        values.putAll(with(more));
        return values;
    }
    static IntegrationTest.Answer send(IntegrationTest.Browser driver, Map<String, Object> act) { return driver.post("/api/delivery/drive/act", act); }
    static IntegrationTest.Answer send(IntegrationTest.Browser driver, String kind, Object... more) { return send(driver, act(kind, more)); }

    long count(String table, String where, Object... values) {
        return IntegrationTest.everything().sql("SELECT count(*) FROM delivery." + table + " WHERE company_id = '" + owner.companyId() + "' AND " + where).params(values).query(Long.class).single();
    }

    JsonNode purse(String driver) { return owner.get("/api/delivery/cash/" + driver).ok().body().get("purse"); }
}
