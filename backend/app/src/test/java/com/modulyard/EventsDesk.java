package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Steps with events that several tests take: a hall, an event on sale, and people who buy. */
class EventsDesk {

    static final String EVENT = "events.event", HALL = "events.hall", CODE = "events.code", BOOKING = "events.booking", TICKET = "events.ticket", WAITING = "events.waiting";

    final IntegrationTest.Browser owner;
    final String bank;

    EventsDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        bank = Books.account(owner);
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(ZoneId.of("Asia/Dhaka")).plusDays(ahead); }
    static String at(int ahead, int hour) { return day(ahead).atTime(hour, 0).atZone(ZoneId.of("Asia/Dhaka")).toOffsetDateTime().toString(); }
    static Map<String, Object> kind(String name, Object price, Object... more) {
        var v = with("name", name, "price", price);
        v.putAll(with(more));
        return v;
    }
    /** Ten seats in two rows, without A1, and room for five who stand. */
    String hall() {
        return Fill.add(owner, HALL, with("name", "Mill", "address", "4 Mill Lane", "areas", List.of(with("name", "Stalls", "kind", "SEATS", "seatRows", 2, "seats", 5, "letters", true, "missing", "a1", "wheelchair", "B5"), with("name", "Standing", "kind", "FREE", "places", 5))));
    }
    Map<String, Object> plan(int ahead, List<Map<String, Object>> kinds, Object... more) {
        var v = with("name", "Evening " + UUID.randomUUID().toString().substring(0, 6), "startsAt", at(ahead, 19), "endsAt", at(ahead, 22), "listed", true, "mostPerBooking", 6, "payDays", 5, "fee", 0, "payLater", true, "kinds", kinds);
        v.putAll(with(more));
        return v;
    }
    String event(int ahead, List<Map<String, Object>> kinds, Object... more) {
        var id = Fill.add(owner, EVENT, plan(ahead, kinds, more));
        act(EVENT, id, "open").ok();
        return id;
    }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode view(String event) { return owner.get("/api/events/events/" + event).ok().body(); }
    JsonNode kindOf(String event, String name) { return view(event).get("kinds").valueStream().filter(k -> k.get("name").asString().equals(name)).findFirst().orElseThrow(); }
    String kind(String event, String name) { return kindOf(event, name).get("id").asString(); }
    JsonNode booking(String id) { return owner.get("/api/events/bookings/" + id).ok().body(); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    BigDecimal number(String type, String id, String field) { return new BigDecimal(values(type, id).get(field).asString()); }

    Map<String, Object> pick(String event, String kind, int places, String... seats) { return with("kind", kind(event, kind), "places", places, "seats", List.of(seats)); }
    Map<String, Object> pay() { return with("accountId", bank, "method", "CASH", "requestId", UUID.randomUUID()); }
    IntegrationTest.Answer sell(String event, Map<String, Object> pick, Object... more) {
        var v = with("picks", List.of(pick), "later", false);
        v.putAll(with(more));
        return owner.post("/api/events/desk/" + event + "/sell", v);
    }
    String sold(String event, Map<String, Object> pick, Object... more) {
        var all = new ArrayList<Object>(List.of("pay", pay()));
        all.addAll(List.of(more));
        return sell(event, pick, all.toArray()).ok().body().get("id").asString();
    }
    List<String> codes(String booking) { return booking(booking).get("tickets").valueStream().map(t -> t.get("code").asString()).toList(); }

    String open() { return "/api/open/events/" + owner.companyId(); }
    Map<String, Object> buyer(List<Map<String, Object>> picks, Object... more) {
        var v = with("picks", picks, "name", "Ada Buyer", "email", IntegrationTest.newEmail(), "agreed", true, "later", true, "website", "");
        v.putAll(with(more));
        return v;
    }
    IntegrationTest.Answer buy(String event, Map<String, Object> buyer) { return owner.post(open() + "/show/" + event + "/buy", buyer); }
    IntegrationTest.Answer scan(String event, String code, Object... more) {
        var v = with("code", code);
        v.putAll(with(more));
        return owner.post("/api/events/door/" + event + "/scan", v);
    }
    String result(String event, String code, Object... more) { return scan(event, code, more).ok().body().get("result").asString(); }
}
