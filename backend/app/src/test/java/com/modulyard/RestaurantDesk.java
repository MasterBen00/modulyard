package com.modulyard;

import static com.modulyard.RentalDesk.with;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps in a restaurant that several tests take: three tables, two of which go together, and one long service. */
class RestaurantDesk {

    static final String RESERVATION = "restaurant.reservation", EVENT = "restaurant.event", TABLE = "pos.table";
    final IntegrationTest.Browser owner;
    final String two, four, five, guest, service, email = IntegrationTest.newEmail();

    RestaurantDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        two = table("Two", 2);
        four = table("Four", 4);
        five = table("Five", 4);
        Fill.add(owner, "restaurant.table_group", with("name", "Four + Five", "tables", List.of(Map.of("tableId", four), Map.of("tableId", five)), "least", 5, "seats", 8, "online", true));
        service = Fill.add(owner, "restaurant.service", with("name", "Dinner", "opens", "18:00", "lastSeating", "21:00", "stepMinutes", 30, "minutes", 120, "pace", 12, "online", true, "turns", List.of(Map.of("people", 2, "minutes", 90))));
        guest = guest("Ada");
    }

    static LocalDate day(int ahead) { return LocalDate.now().plusDays(ahead); }
    String table(String name, int seats) { return Fill.add(owner, TABLE, with("name", name, "seats", seats)); }
    String guest(String name) { return Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", email)); }
    void settings(Object... more) {
        var values = with("online", true, "menuOnline", true, "note", "Welcome", "mostOnline", 8, "noticeMinutes", 60, "windowDays", 60, "lateMinutes", 15, "cancelHours", 24, "remind", true, "askFeedback", true);
        values.putAll(with(more));
        owner.put("/api/restaurant/settings", values).ok();
    }
    IntegrationTest.Answer tryBook(int ahead, String time, int people, Object... more) {
        var values = with("contactId", guest, "date", day(ahead), "time", time, "people", people);
        values.putAll(with(more));
        return owner.post("/api/records/" + RESERVATION, values);
    }
    String book(int ahead, String time, int people, Object... more) { return tryBook(ahead, time, people, more).ok().body().get("id").asString(); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    List<String> tables(String reservation) {
        var all = new java.util.ArrayList<String>();
        for (var t : values(RESERVATION, reservation).get("tables")) all.add(t.get("tableId").asString());
        return all;
    }
    static String account(IntegrationTest.Browser owner) {
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        return owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", "1000")))).ok().body().get("rows").get(0).get("id").asString();
    }
}
