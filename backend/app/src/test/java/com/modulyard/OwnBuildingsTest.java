package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Buildings the company uses itself. */
class OwnBuildingsTest extends IntegrationTest {

    private static final String READING = "assets.utility_reading", CHECK = "assets.building_check";

    private static JsonNode record(Browser owner, String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    private static JsonNode open(Browser owner) { return owner.post("/api/records/" + CHECK + "/find", Map.of("filters", List.of(Map.of("field", "state", "operator", "is", "value", "OPEN")))).ok().body().get("rows"); }

    @Test
    void metersGoUpAndWarnWhenTooMuchIsUsed() {
        var owner = signUp("House");
        var today = LocalDate.now();
        var house = Fill.add(owner, "assets.premises", Map.of("name", "Head office", "held", "RENTED", "rentUntil", today.plusDays(20).toString(), "tellDays", 30, "area", 200));
        var room = new HashMap<String, Object>(Map.of("name", "101", "premisesId", house, "area", 60, "seats", 8, "used", 9));
        owner.post("/api/records/assets.room", room).is(422);
        room.put("used", 6);
        Fill.add(owner, "assets.room", room);
        var rooms = owner.get("/api/reports/assets.building_rooms").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(rooms.get(6).asDouble()).isEqualTo(2);
        assertThat(rooms.get(7).asDouble()).isEqualTo(10);

        var power = Fill.add(owner, "assets.utility", Map.of("name", "Main power", "premisesId", house, "kind", "ELECTRICITY", "unit", "kWh", "price", 0.5, "warnAbove", 50));
        Fill.add(owner, READING, Map.of("utilityId", power, "date", today.minusDays(30).toString(), "value", 1000));
        Fill.add(owner, READING, Map.of("utilityId", power, "date", today.minusDays(20).toString(), "value", 1100));
        owner.post("/api/records/" + READING, Map.of("utilityId", power, "date", today.minusDays(10).toString(), "value", 900)).is(422);
        owner.post("/api/records/" + READING, Map.of("utilityId", power, "date", today.minusDays(25).toString(), "value", 1200)).is(422);
        // Ten a day is usual, and now it is twenty.
        assertThat(owner.get("/api/notifications").ok().body().toString()).doesNotContain("Look for a leak");
        Fill.add(owner, READING, Map.of("utilityId", power, "date", today.minusDays(10).toString(), "value", 1300));
        assertThat(owner.get("/api/notifications").ok().body().toString()).contains("Main power used 20").contains("Look for a leak");
        var fresh = Fill.add(owner, READING, Map.of("utilityId", power, "date", today.minusDays(5).toString(), "value", 30, "restarted", true, "beganAt", 10));
        assertThat(record(owner, READING, fresh).get("values").get("used").asDouble()).isEqualTo(20);
        var use = owner.get("/api/reports/assets.building_use?from=" + today.minusDays(40) + "&to=" + today).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(use.get(2).asDouble()).isEqualTo(320);
        assertThat(use.get(4).asDouble()).isEqualTo(160);
        assertThat(use.get(5).asDouble()).isEqualTo(1.6);
        assertThat(use.get(6).asDouble()).isEqualTo(25);
        owner.daily();
        assertThat(owner.get("/api/notifications").ok().body().toString()).contains("The rent of Head office ends");
    }

    @Test
    void checksComeBackAndProblemsBecomeBreakdowns() {
        var owner = signUp("House");
        var today = LocalDate.now();
        var lift = Fill.add(owner, "assets.asset", Map.of("name", "Head office building", "categoryId", Fill.add(owner, "assets.category", Map.of("name", "Buildings", "method", "NONE"))));
        var house = Fill.add(owner, "assets.premises", Map.of("name", "Head office", "held", "OWNED", "assetId", lift));
        var list = Fill.add(owner, "assets.checklist", Map.of("name", "Fire", "lines", List.of(Map.of("text", "Alarm rings", "needed", true), Map.of("text", "Doors are free", "needed", false))));
        var duty = Fill.add(owner, "assets.duty", Map.of("name", "Fire test", "premisesId", house, "checklistId", list, "everyMonths", 3, "nextOn", today.plusDays(3).toString()));
        owner.daily();
        owner.daily();
        assertThat(open(owner)).as("only one, however often the morning runs").hasSize(1);
        assertThat(record(owner, "assets.duty", duty).get("values").get("nextOn").asString()).isEqualTo(today.plusDays(3).plusMonths(3).toString());
        var id = open(owner).get(0).get("id").asString();
        var done = "/api/records/" + CHECK + "/" + id + "/actions/done";
        owner.post(done).is(422);
        var check = record(owner, CHECK, id);
        var lines = check.get("values").get("lines");
        owner.put("/api/records/" + CHECK + "/" + id, Map.of("version", check.get("version").asInt(), "values", Map.of("lines", List.of(
                Map.of("id", lines.get(0).get("id").asString(), "text", "Alarm rings", "needed", true, "result", "PROBLEM", "note", "No sound on floor 2"),
                Map.of("id", lines.get(1).get("id").asString(), "text", "Doors are free", "result", "FINE"))))).ok();
        owner.post(done).ok();
        assertThat(record(owner, CHECK, id).get("values").get("problems").asInt()).isEqualTo(1);
        assertThat(owner.post("/api/records/assets.request/find", Map.of()).ok().body().get("rows").toString()).contains("Alarm rings: No sound on floor 2");
    }
}
