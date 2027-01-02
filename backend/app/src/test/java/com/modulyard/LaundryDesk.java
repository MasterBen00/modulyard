package com.modulyard;

import static com.modulyard.Fill.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

class LaundryDesk {

    static final String API = "/api/laundry", ORDER = "/orders", ACCOUNT = "/api/accounting/running/laundry.ticket/";
    final IntegrationTest.Browser owner;
    final String cash;
    final String contact;
    final String email = IntegrationTest.newEmail();
    final String shirt;
    final LocalDate today = com.modulyard.platform.Today.in(ZoneId.of("Asia/Dhaka"));

    LaundryDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        cash = Books.account(owner);
        contact = add(owner, "contacts.contact", with("name", "Ada Stone", "kind", "PERSON", "customer", true, "email", email, "phone", "01700001111"));
        shirt = rate("Shirt", "WASH", "PIECE", today.minusDays(30), 0, 100);
        settings();
    }

    String rate(String name, String service, String unit, LocalDate start, int from, int price) {
        return add(owner, "laundry.rate", with("name", name, "service", service, "unit", unit, "startsOn", start, "minimum", from, "price", price));
    }

    void settings(Object... more) {
        var values = with("days", List.of(1, 2, 3, 4, 5, 6, 7), "closed", List.of(), "piecesADay", 200, "leadDays", 1, "expressPercent", 50, "steps", List.of("Sorted", "Packed"),
                "bookingOpen", true, "reminderDays", 3, "storageText", "Please collect within 14 days.", "texts", false);
        values.putAll(with(more));
        owner.put(API + "/settings", values).ok();
    }

    IntegrationTest.Answer post(String path, Object... values) { return owner.post(API + path, with(values)); }
    JsonNode order(String id) { return owner.get(API + ORDER + "/" + id).ok().body(); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    String sell(int count, LocalDate ends) {
        return id(post("/packages", "requestId", UUID.randomUUID(), "contactId", contact, "rateId", shirt, "pieces", count, "expiresOn", ends, "price", count * 80, "accountId", cash));
    }
    Map<String, Object> line(int count, Object... extra) {
        var body = with("rateId", shirt, "count", count, "colour", "Cream", "brand", "North", "declaredValue", 650);
        body.putAll(with(extra));
        return body;
    }
    Map<String, Object> take(List<Map<String, Object>> lines, Object... extra) {
        var body = with("requestId", UUID.randomUUID(), "contactId", contact, "lines", lines);
        body.putAll(with(extra));
        return body;
    }
    JsonNode take(int pieces, Object... extra) { return owner.post(API + ORDER, take(List.of(line(pieces)), extra)).ok().body(); }
    IntegrationTest.Answer scan(String tag, String action, int progress, Object... extra) {
        var body = with("tag", tag, "action", action, "progress", progress);
        body.putAll(with(extra));
        return owner.post(API + "/scan", body);
    }
    void ready(String tag) { scan(tag, "NEXT", 0).ok(); scan(tag, "NEXT", 1).ok(); }
    String program(boolean tumble, boolean bleach, int heat) {
        return add(owner, "laundry.program", with("name", "Cotton", "machine", "Washer 1", "tumble", tumble, "bleach", bleach, "heat", heat));
    }
    String window(LocalDate day, int places) {
        return add(owner, "laundry.window", with("name", "Afternoon", "weekday", day.getDayOfWeek().getValue(), "startsAt", "13:00", "endsAt", "15:00", "capacity", places));
    }
    String booking() {
        return "/api/open/laundry/" + owner.companyId() + "/book/" + owner.get(API + "/settings").ok().body().get("bookingKey").asString();
    }
    Map<String, Object> visit(String window, LocalDate day, Object... extra) {
        var body = with("requestId", UUID.randomUUID(), "windowId", window, "day", day, "kind", "COLLECT", "name", "River Desk", "address", "7 East Road", "phone", "01700000010", "email", email);
        body.putAll(with(extra));
        return body;
    }
    String contract() {
        return add(owner, "laundry.contract", with("name", "River towels", "contactId", contact, "unit", "PIECE", "rented", true, "price", 30, "rent", 5,
                "lossPrice", 150, "weekday", 4, "startsOn", today.minusMonths(3), "openingStock", 40));
    }
    IntegrationTest.Answer count(String contract, LocalDate date, int dirty, int clean, int loss) {
        return post("/linen", "contractId", contract, "onDate", date, "dirty", dirty, "clean", clean, "shrinkage", loss);
    }
    static String tag(JsonNode order, int i) { return order.get("pieces").get(i).get("tag").asString(); }
    static String id(IntegrationTest.Answer answer) { return answer.ok().body().get("id").asString(); }
}
