package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InventoryDocksTest extends IntegrationTest {

    private static final String VISIT = "inventory.dock_visit";

    @Test
    void aDoorTakesOneVehicleAtATimeAndGoodsLeaveOnlyWhenTheyAreLoaded() {
        var owner = signUp("Owner");
        var room = new Stockroom(owner);
        var item = room.item("Box", 5);
        room.receive(Stockroom.line(item, 10, "cost", 1));
        var door = Fill.add(owner, "inventory.dock", Map.of("name", "Door 1", "warehouseId", room.main, "minutes", 45));
        var only = Fill.add(owner, "inventory.dock", Map.of("name", "Door 2", "warehouseId", room.main, "use", "IN"));
        String one = room.delivery(Stockroom.line(item, 1)), two = room.delivery(Stockroom.line(item, 2));
        var start = OffsetDateTime.now().minusMinutes(20).withNano(0);
        var visit = Fill.add(owner, VISIT, Map.of("dockId", door, "purpose", "OUT", "startsAt", start.toString(), "vehicle", "AB 12", "loads", List.of(Map.of("deliveryId", one), Map.of("deliveryId", two))));
        assertThat(room.get(VISIT, visit).get("values").get("minutes").asInt()).isEqualTo(45);

        // The door is taken until 25 minutes from now, and free after that.
        var late = Map.of("dockId", door, "purpose", "IN", "startsAt", start.plusMinutes(44).toString());
        assertThat(owner.post("/api/records/" + VISIT, late).is(422).body().toString()).contains("Door 1 is taken then by DCK");
        Fill.add(owner, VISIT, Map.of("dockId", door, "purpose", "IN", "startsAt", start.plusMinutes(45).toString()));
        assertThat(owner.post("/api/records/" + VISIT, Map.of("dockId", only, "purpose", "OUT", "startsAt", start.toString())).is(422).body().toString()).contains("only for goods that come");
        assertThat(owner.post("/api/records/" + VISIT, Map.of("dockId", door, "purpose", "OUT", "startsAt", start.plusDays(1).toString(), "loads", List.of(Map.of("deliveryId", one)))).is(422).body().toString()).contains("already goes with");

        var load = "/api/inventory/docks/" + visit + "/load";
        owner.post(load, Map.of("delivery", one, "loaded", true)).is(409);
        act(owner, visit, "arrive", 200);
        act(owner, visit, "start", 200);
        act(owner, visit, "finish", 422);
        owner.post(load, Map.of("delivery", one, "loaded", true)).ok();
        owner.post(load, Map.of("delivery", two, "loaded", true)).ok();
        var day = owner.get("/api/inventory/docks?warehouse=" + room.main + "&date=" + start.atZoneSameInstant(java.time.ZoneId.of("Asia/Dhaka")).toLocalDate()).ok().body();
        assertThat(day.get("doors")).hasSize(2);
        assertThat(day.get("visits").get(0).get("loaded").asInt()).isEqualTo(2);
        var stops = owner.get("/api/inventory/docks/" + visit).ok().body().get("stops");
        assertThat(stops.get(0).get("delivery").asString()).isEqualTo(two);
        assertThat(stops.get(0).get("goods").asString()).contains("2 Box");
        act(owner, visit, "finish", 200);
        var rows = owner.get("/api/reports/inventory.dock_times").ok().body().get("result").get("rows");
        assertThat(rows.get(0).get("values").get(1).asInt()).isEqualTo(1);
    }

    @Test
    void whoDoesNotComeFreesTheDoorTheNextMorning() {
        var owner = signUp("Owner");
        var room = new Stockroom(owner);
        var door = Fill.add(owner, "inventory.dock", Map.of("name", "Door", "warehouseId", room.main));
        var visit = Fill.add(owner, VISIT, Map.of("dockId", door, "purpose", "IN", "startsAt", LocalDate.now().minusDays(2) + "T09:00:00Z"));
        owner.daily();
        assertThat(room.get(VISIT, visit).get("values").get("state").asString()).isEqualTo("MISSED");
        // It came after all.
        act(owner, visit, "arrive", 200);
        addMember(owner, "Staff").get("/api/inventory/docks?warehouse=" + room.main + "&date=" + LocalDate.now()).is(200);
    }

    private static void act(Browser who, String visit, String action, int status) {
        who.post("/api/records/" + VISIT + "/" + visit + "/actions/" + action).is(status);
    }
}
