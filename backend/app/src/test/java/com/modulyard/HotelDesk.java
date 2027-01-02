package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps in a hotel that several tests take: two double rooms and one suite, and a plan with breakfast. */
class HotelDesk {

    static final String STAY = "hotel.reservation", GROUP = "hotel.stay_group";
    final IntegrationTest.Browser owner;
    final String twin, suite, one, two, top, plan, guest, email = IntegrationTest.newEmail();

    HotelDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        twin = Fill.add(owner, "hotel.room_type", with("name", "Double", "people", 2, "most", 3, "adultPrice", 20, "childPrice", 10, "online", true, "place", 1));
        suite = Fill.add(owner, "hotel.room_type", with("name", "Suite", "people", 2, "most", 4, "online", true, "place", 2));
        one = room("1", twin);
        two = room("2", twin);
        top = room("9", suite);
        // Every day costs the same unless a test says otherwise.
        plan = Fill.add(owner, "hotel.plan", with("name", "Flexible", "board", "BREAKFAST", "boardAdult", 5, "boardChild", 2, "freeDays", 2, "depositPercent", 50, "online", true, "place", 1,
                "prices", List.of(with("typeId", twin, "price", 100), with("typeId", suite, "price", 300)), "longer", List.of(Map.of("nights", 7, "percent", 10))));
        guest = guest("Ada");
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()).plusDays(ahead); }
    String room(String name, String type) { return Fill.add(owner, "hotel.room", with("name", name, "typeId", type, "floor", "1")); }
    String guest(String name) { return Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", email)); }
    void settings(Object... more) {
        var values = with("online", true, "note", "Welcome", "comes", "15:00", "leaves", "11:00", "windowDays", 365, "mostRooms", 3, "weekend", List.of(), "taxName", "City tax", "taxEach", 2, "taxNights", 3, "taxChildren", false, "inspect", false, "autoClose", true, "register", true, "keepCards", 30, "remindDays", 2);
        values.putAll(with(more));
        owner.put("/api/hotel/settings", values).ok();
    }
    IntegrationTest.Answer tryBook(int from, int nights, Object... more) {
        var values = with("contactId", guest, "arrival", day(from), "departure", day(from + nights), "typeId", twin, "adults", 2);
        values.putAll(with(more));
        return owner.post("/api/records/" + STAY, values);
    }
    String book(int from, int nights, Object... more) { return tryBook(from, nights, more).ok().body().get("id").asString(); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    IntegrationTest.Answer arrive(String id, String room) { return owner.post("/api/hotel/stays/" + id + "/arrive", with("room", room, "anyway", false)); }
    IntegrationTest.Answer leave(String id, boolean whole, boolean anyway) { return owner.post("/api/hotel/stays/" + id + "/leave", with("whole", whole, "anyway", anyway)); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    IntegrationTest.Answer edit(String type, String id, Object... values) {
        return owner.put("/api/records/" + type + "/" + id, Map.of("version", owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", with(values)));
    }
    JsonNode bill(String type, String id) { return owner.get("/api/accounting/running/" + type + "/" + id).ok().body(); }
    BigDecimal charged(String type, String id) { return new BigDecimal(bill(type, id).get("charged").asString()); }
    void pay(String id, Object amount) { owner.post("/api/accounting/running/" + STAY + "/" + id + "/payments", with("amount", amount, "accountId", Books.account(owner), "method", "CASH")).ok(); }
    /** Moves a stay into the past, as if some nights had gone by. */
    void past(String id, int days) {
        IntegrationTest.everything().sql("UPDATE hotel.taken SET during = daterange(lower(during) - " + days + ", upper(during) - " + days + ") WHERE reservation_id = ?::uuid").param(id).update();
        for (int i = 0; i < 40; i++) IntegrationTest.everything().sql("UPDATE hotel.night n SET date = date - " + days + " WHERE reservation_id = ?::uuid AND date = (SELECT arrival FROM hotel.reservation WHERE id = n.reservation_id) + " + i).param(id).update();
        IntegrationTest.everything().sql("UPDATE hotel.reservation SET arrival = arrival - " + days + ", departure = departure - " + days + " WHERE id = ?::uuid").param(id).update();
    }
}
