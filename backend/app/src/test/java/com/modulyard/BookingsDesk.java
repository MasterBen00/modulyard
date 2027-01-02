package com.modulyard;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Booking steps that several tests take: one teacher, one helper and a room, open 09:00 to 17:00 every day with a lunch break. */
class BookingsDesk {

    static final String BOOKING = "bookings.booking", SESSION = "bookings.session", SERVICE = "bookings.service", RESOURCE = "bookings.resource", SCHEDULE = "bookings.schedule", WAITING = "bookings.waiting", CONTACT = "contacts.contact";

    final IntegrationTest.Browser owner;
    final String schedule, ada, ben, room;

    BookingsDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        var hours = new ArrayList<Map<String, Object>>();
        for (var day : java.time.DayOfWeek.values()) hours.add(Map.of("weekday", day.name(), "opens", "09:00", "closes", "17:00"));
        schedule = Fill.add(owner, SCHEDULE, Map.of("name", "Every day", "hours", hours, "breaks", List.of(Map.of("name", "Lunch", "starts", "13:00", "ends", "14:00"))));
        ada = resource("Ada", "PERSON");
        ben = resource("Ben", "PERSON");
        room = resource("Blue room", "ROOM");
    }

    /** Far enough ahead that it is still to come in every time zone. */
    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()).plusDays(ahead); }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    static Map<String, Object> need(String need, String resource) { return Map.of("need", need, "resourceId", resource); }

    String resource(String name, String kind) { return Fill.add(owner, RESOURCE, Map.of("name", name, "kind", kind, "scheduleId", schedule)); }

    /** One hour with Ada, for 100, that can be booked online. */
    String service(Object... more) {
        var values = with("name", "Lesson", "kind", "ONE", "minutes", 60, "price", 100, "online", true, "needs", List.of(need("Teacher", ada)));
        values.putAll(with(more));
        return Fill.add(owner, SERVICE, values);
    }
    String yoga(int places) { return service("name", "Yoga", "kind", "CLASS", "capacity", places, "needs", List.of(need("Teacher", ada), need("Place", room))); }

    String customer(String name, String email) { return Fill.add(owner, CONTACT, with("name", name, "kind", "PERSON", "customer", true, "email", email)); }

    IntegrationTest.Answer tryBook(IntegrationTest.Browser who, String service, LocalDate date, String time, Object... more) {
        var values = with("serviceId", service, "date", date, "time", time);
        values.putAll(with(more));
        values.computeIfAbsent("contactId", k -> customer("Customer " + System.nanoTime(), null));
        return who.post("/api/records/" + BOOKING, values);
    }
    IntegrationTest.Answer tryBook(String service, LocalDate date, String time, Object... more) { return tryBook(owner, service, date, time, more); }
    String book(String service, LocalDate date, String time, Object... more) { return tryBook(service, date, time, more).ok().body().get("id").asString(); }
    String session(String service, LocalDate date, String time, Object... more) {
        var values = with("serviceId", service, "date", date, "time", time);
        values.putAll(with(more));
        return Fill.add(owner, SESSION, values);
    }
    IntegrationTest.Answer join(String service, String session, int people) {
        return owner.post("/api/records/" + BOOKING, with("serviceId", service, "sessionId", session, "people", people, "contactId", customer("Customer " + System.nanoTime(), null)));
    }

    JsonNode get(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    JsonNode values(String id) { return get(BOOKING, id).get("values"); }
    String text(String id, String field) { return values(id).get(field).asString(); }
    IntegrationTest.Answer edit(IntegrationTest.Browser who, String type, String id, Object... pairs) {
        return who.put("/api/records/" + type + "/" + id, Map.of("version", get(type, id).get("version").asInt(), "values", with(pairs)));
    }
    IntegrationTest.Answer edit(String type, String id, Object... pairs) { return edit(owner, type, id, pairs); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    List<String> reasons(String service, LocalDate date, String time) {
        var found = new ArrayList<String>();
        for (var r : owner.get("/api/bookings/why?service=" + service + "&date=" + date + "&time=" + time).ok().body()) found.add(r.get("code").asString() + " " + r.get("text").asString());
        return found;
    }
    static List<String> times(JsonNode free, LocalDate date) {
        var found = new ArrayList<String>();
        for (var d : free.get("days")) if (d.get("date").asString().equals(date.toString())) d.get("times").forEach(t -> found.add(t.asString()));
        return found;
    }
    List<String> free(String service, LocalDate date) { return times(owner.get("/api/bookings/free?service=" + service + "&from=" + date + "&days=1").ok().body(), date); }

    IntegrationTest.Answer settings(int holdMinutes, Object... zones) {
        var values = with("pageOn", true, "title", "Book with us", "holdMinutes", holdMinutes, "remindHours", 24, "offerHours", 12);
        var branches = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < zones.length; i += 2) branches.add(with("id", zones[i], "timeZone", zones[i + 1]));
        return owner.put("/api/bookings/settings", Map.of("values", values, "branches", branches));
    }
    /** Switches the public page on and gives its address in the API. */
    String page() {
        settings(10).ok();
        return "/api/open/bookings/page/" + owner.get("/api/bookings/settings").ok().body().get("values").get("code").asString();
    }
}
