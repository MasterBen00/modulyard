package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Orders share the hours of a work centre, and customers hear early when something will be late. */
class ScheduleTest extends IntegrationTest {

    private static final String URL = "/api/manufacturing/schedule";

    private static JsonNode row(JsonNode plan, String order) {
        for (var r : plan.get("rows")) if (r.get("id").asString().equals(order)) return r;
        throw new AssertionError("No row for " + order);
    }

    @Test
    void ordersWaitForTheirTurn() {
        var owner = signUp("Schedule");
        var w = new Workshop(owner);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 0, "plannedTime", true, "daysOff", List.of(1, 2, 3, 4, 5, 6, 7))).is(422);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 0, "plannedTime", true, "daysOff", List.of())).ok();
        String wood = w.item("Plank", 5), chair = w.item("Chair", 20);
        w.receive(Stockroom.line(wood, 16, "cost", 5));
        // One chair is an hour on the saw, which works eight hours a day.
        w.list(chair, List.of(Stockroom.line(wood, 1)), List.of(Workshop.step("Saw", w.saw, 0, 60)));
        var today = LocalDate.parse(owner.get(URL).ok().body().get("today").asString());
        var first = w.order(chair, 8, "startsOn", today.toString(), "dueOn", today.toString());
        var second = w.order(chair, 8, "startsOn", today.toString(), "dueOn", today.plusDays(1).toString());

        var plan = owner.get(URL).ok().body();
        assertThat(row(plan, first).get("endsOn").asString()).isEqualTo(today.toString());
        assertThat(row(plan, second).get("endsOn").asString()).isEqualTo(today.plusDays(1).toString());
        assertThat(plan.get("centres").get(0).get("load").get(0).get("minutes").asInt()).isEqualTo(480);

        // Trying another line changes nothing until it is used.
        var tried = owner.post(URL + "/try", Map.of("turn", List.of(second, first))).ok().body();
        assertThat(row(tried, first).get("daysLate").asInt()).isEqualTo(1);
        assertThat(row(owner.get(URL).ok().body(), first).get("daysLate").asInt()).isZero();
        owner.post(URL + "/turn", Map.of("orders", List.of(second, first))).ok();
        assertThat(row(owner.get(URL).ok().body(), first).get("daysLate").asInt()).isEqualTo(1);
        owner.post(URL + "/turn", Map.of("orders", List.of())).ok();

        // Twice the hours, and both are ready today. A third one misses its wood.
        var longer = Map.of("hours", Map.of(w.saw, 16), "extra", List.of(Map.of("item", chair, "quantity", 2)));
        tried = owner.post(URL + "/try", longer).ok().body();
        assertThat(row(tried, second).get("endsOn").asString()).isEqualTo(today.toString());
        assertThat(tried.get("rows").get(2).get("missing").get(0).asString()).isEqualTo("Plank");
        owner.post(URL + "/try", Map.of("hours", Map.of(w.saw, 25))).is(422);
        owner.post(URL + "/try", Map.of("extra", List.of(Map.of("item", wood, "quantity", 2)))).is(422);
        assertThat(row(owner.post(URL + "/try", Map.of("hours", Map.of(w.saw, 0))).ok().body(), first).get("endsOn").isNull()).isTrue();

        // Customers: ten chairs tomorrow come in time, ten more tomorrow do not come at all.
        w.run(Stockroom.DELIVERY, Map.of("contactId", w.contact, "warehouseId", w.main, "expectedOn", today.toString(), "orderNumber", "SO-1", "lines", List.of(Stockroom.line(chair, 10))));
        w.run(Stockroom.DELIVERY, Map.of("contactId", w.contact, "warehouseId", w.main, "expectedOn", today.plusDays(1).toString(), "orderNumber", "SO-2", "lines", List.of(Stockroom.line(chair, 10))));
        plan = owner.get(URL).ok().body();
        assertThat(plan.get("late").size()).isEqualTo(2);
        assertThat(plan.get("late").get(0).get("daysLate").asInt()).isEqualTo(1);
        assertThat(plan.get("late").get(1).get("expectedOn").isNull()).isTrue();

        owner.post(URL + "/copies", Map.of("name", " ", "content", longer)).is(422);
        owner.post(URL + "/copies", Map.of("name", "Long days", "content", longer)).ok();
        var copy = owner.get(URL + "/copies").ok().body().get(0);
        assertThat(copy.get("content").get("extra").size()).isEqualTo(1);
        var staff = addMember(owner, "Staff");
        staff.post(URL + "/turn", Map.of("orders", List.of())).is(403);
        owner.delete(URL + "/copies/" + copy.get("id").asString()).ok();
    }

    @Test
    void aPartIsMadeBeforeWhatNeedsIt() {
        var owner = signUp("Schedule parts");
        var w = new Workshop(owner);
        owner.put("/api/manufacturing/settings", Map.of("overhead", 0, "plannedTime", true, "daysOff", List.of())).ok();
        String ore = w.item("Ore", 1), part = w.item("Part", 5), whole = w.item("Whole", 20);
        w.receive(Stockroom.line(ore, 100, "cost", 1));
        w.list(part, List.of(Stockroom.line(ore, 1)), List.of(Workshop.step("Cast", w.saw, 0, 60)));
        w.list(whole, List.of(Stockroom.line(part, 1)), List.of(Map.of("name", "Coat", "supplierId", w.add("contacts.contact", Map.of("name", "Coater", "kind", "ORGANISATION", "supplier", true)), "price", 1, "days", 5)));
        var today = LocalDate.parse(owner.get(URL).ok().body().get("today").asString());
        // The whole is urgent, so it stands first, but its parts take two days and the coating five.
        var top = w.add(Workshop.ORDER, Map.of("itemId", whole, "quantity", 16, "warehouseId", w.main, "urgent", true, "startsOn", today.toString(), "dueOn", today.toString()));
        w.add(Workshop.ORDER, Map.of("itemId", part, "quantity", 16, "warehouseId", w.main, "startsOn", today.toString(), "dueOn", today.toString()));
        var row = row(owner.get(URL).ok().body(), top);
        assertThat(row.get("waitsFor").asString()).isEqualTo("Part");
        assertThat(row.get("endsOn").asString()).isEqualTo(today.plusDays(6).toString());
        assertThat(row.get("missing").size()).isZero();
    }
}
