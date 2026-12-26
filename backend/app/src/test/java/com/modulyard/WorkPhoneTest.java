package com.modulyard;

import static com.modulyard.AssetsDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A technician works without a connection, and the phone sends the work later, sometimes twice. */
class WorkPhoneTest extends IntegrationTest {

    private static final String ORDER = "assets.work_order", PHONE = "/api/assets/phone";

    @Test
    void workFromThePhoneCountsOnce() {
        var a = new AssetsDesk(signUp("Technician"));
        var goes = addMember(a.owner, "Staff");
        var me = goes.me().get("userId").asString();
        var asset = a.asset("Pump");
        var unit = Fill.add(a.owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc", "decimals", 0));
        var seal = Fill.add(a.owner, "catalogue.item", Map.of("kind", "SERVICE", "unitId", unit, "name", "Seal", "state", "ACTIVE", "cost", 5));
        a.add(ORDER, "title", "Before", "assetId", asset, "parts", List.of(Map.of("itemId", seal, "quantity", 1)));
        var order = a.add(ORDER, "title", "Pump leaks", "assetId", asset, "assigneeId", me, "labourRate", 10, "checks", List.of(Map.of("text", "Water off", "needed", true)), "labour", List.of(Map.of("personId", a.owner.me().get("userId").asString(), "date", "2026-01-05", "hours", 1)));

        var phone = goes.get(PHONE).ok().body();
        assertThat(phone.get("orders")).hasSize(1);
        assertThat(phone.get("items").get(0).get("name").asString()).isEqualTo("Seal");
        assertThat(phone.toString()).as("what it costs is not for the phone").doesNotContain("labourRate").doesNotContain("cost");
        var today = phone.get("today").asString();
        var check = phone.get("orders").get(0).get("checks").get(0).get("id").asString();
        a.owner.post(PHONE + "/" + order, Map.of("step", "START")).is(409);
        goes.post(PHONE + "/" + order, Map.of("step", "SAVE")).is(409);
        var left = OffsetDateTime.now().minusHours(3);
        goes.post(PHONE + "/" + order, Map.of("step", "START", "at", left.toString())).ok();
        assertThat(OffsetDateTime.parse(a.text(ORDER, order, "startedAt"))).isBefore(OffsetDateTime.now().minusHours(2));

        var work = with("step", "SAVE", "day", today, "hours", 2, "checks", List.of(Map.of("id", check, "done", false)), "parts", List.of(Map.of("itemId", seal, "quantity", 3)));
        goes.post(PHONE + "/" + order, work).ok();
        goes.post(PHONE + "/" + order, work).ok();
        assertThat(a.get(ORDER, order).get("labour")).as("hours of a day are said once, and those of others stay").hasSize(2);
        assertThat(Books.number(a.get(ORDER, order).get("totalCost"))).as("3 hours at 10 and 3 seals at 5").isEqualByComparingTo("45");
        work.put("step", "FINISH");
        goes.post(PHONE + "/" + order, work).is(422);
        work.put("checks", List.of(Map.of("id", check, "done", true, "note", "Valve is stiff")));
        work.put("result", "New seals");
        work.put("cause", "WEAR");
        goes.post(PHONE + "/" + order, work).ok();
        goes.post(PHONE + "/" + order, work).ok();
        assertThat(a.text(ORDER, order, "state")).isEqualTo("DONE");
        assertThat(a.text(ORDER, order, "result")).isEqualTo("New seals");
        assertThat(goes.get(PHONE).ok().body().get("orders")).isEmpty();
    }
}
