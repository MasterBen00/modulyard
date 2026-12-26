package com.modulyard;

import static com.modulyard.RentalDesk.day;
import static com.modulyard.RentalDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Customers who do not sign in see what is free and ask for a quote. Only accepting it in their email keeps the place. */
class RentOnlineTest extends IntegrationTest {

    @Test
    void aCustomerAsksAndKeepsThePlaceByEmail() {
        var owner = signUp("Rent online");
        var desk = new RentalDesk(owner);
        var outside = new Browser();
        var path = "/api/open/rental/" + owner.companyId();
        outside.get(path).is(404);
        owner.put("/api/rental/settings", with("terms", "Bring it back.", "early", "RECALCULATE", "quoteDays", 7, "opens", "09:00", "online", true, "onlineNote", "Welcome")).ok();
        assertThat(outside.get(path).ok().body().get("things").size()).isZero();
        var camera = owner.get("/api/records/rental.item/" + desk.camera).ok().body().get("record");
        owner.put("/api/records/rental.item/" + desk.camera, Map.of("version", camera.get("version").asInt(), "values", Map.of("online", true))).ok();

        var days = "?startDate=" + day(3) + "&endDate=" + day(5);
        var thing = outside.get(path + days).ok().body().get("things").get(0);
        assertThat(thing.get("amount").asDouble()).isEqualTo(200);
        assertThat(thing.get("free").asInt()).isEqualTo(2);
        assertThat(thing.toString()).doesNotContain("CAM-1");
        outside.get(path + "?startDate=" + day(-3) + "&endDate=" + day(5)).is(422);
        outside.get(path + "?startDate=" + day(5) + "&endDate=" + day(3)).is(422);

        var email = newEmail();
        var wish = with("startDate", day(3), "endDate", day(5), "items", List.of(Map.of("item", desk.camera, "quantity", 2)), "name", "Rolf", "email", email);
        outside.post(path, with("startDate", day(3), "endDate", day(5), "items", List.of(Map.of("item", desk.chair, "quantity", 1)), "name", "Rolf", "email", email)).is(404);
        outside.post(path, with("startDate", day(3), "endDate", day(5), "items", List.of(Map.of("item", desk.camera, "quantity", 3)), "name", "Rolf", "email", email)).is(409);
        outside.post(path, with("startDate", day(3), "endDate", day(5), "items", List.of(Map.of("item", desk.camera, "quantity", 1)), "name", "", "email", "x")).is(422);
        assertThat(outside.post(path, wish).ok().body().get("number").asString()).startsWith("RENT");

        // Asking alone keeps nothing.
        assertThat(outside.get(path + days).ok().body().get("things").get(0).get("free").asInt()).isEqualTo(2);
        var quotes = owner.post("/api/records/rental.contract/find", Map.of("filters", List.of(Map.of("field", "state", "operator", "is", "value", "QUOTE")))).ok().body().get("rows");
        assertThat(quotes.size()).isEqualTo(1);
        var id = quotes.get(0).get("id").asString();
        assertThat(desk.values("rental.contract", id).get("rent").asDouble()).isEqualTo(400);
        desk.act("rental.contract", id, "reserve").ok();
        assertThat(outside.get(path + days).ok().body().get("things").get(0).get("free").asInt()).isZero();
        outside.post(path, wish).is(409);
    }
}
