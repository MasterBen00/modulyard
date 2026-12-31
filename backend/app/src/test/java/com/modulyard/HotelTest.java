package com.modulyard;

import static com.modulyard.HotelDesk.*;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class HotelTest extends IntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired com.modulyard.platform.internal.jobs.JobWorker worker;

    private static BigDecimal amount(JsonNode node, String field) { return new BigDecimal(node.get(field).asString()); }
    private String company(Browser b) { return b.me().get("companyId").asString(); }

    @Test
    void theLastRoomIsSoldOnce() throws Exception {
        var h = new HotelDesk(signUp("Rooms"));
        var first = h.book(5, 3);
        h.book(8, 2, "roomId", h.one);
        assertThat(h.tryBook(5, 2, "adults", 4).is(422).body().toString()).contains("at most 3 people");
        assertThat(h.tryBook(5, 0).is(422).body().toString()).contains("after the arrival");
        // One of two rooms is taken on these nights, so of six people who ask at once only one gets the other.
        var start = new CyclicBarrier(6);
        var statuses = new ArrayList<Integer>();
        try (var pool = Executors.newFixedThreadPool(6)) {
            var all = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < 6; i++) all.add(() -> { start.await(); return h.tryBook(6, 1).status(); });
            for (var f : pool.invokeAll(all)) statuses.add(f.get());
        }
        assertThat(statuses.stream().filter(s -> s == 200)).hasSize(1);
        assertThat(statuses).allMatch(s -> s == 200 || s == 422);
        assertThat(h.tryBook(6, 1).is(422).body().toString()).contains("No room of this kind is free");
        // Whoever may go around the rules can still sell it.
        h.book(6, 1, "outside", true);
        h.act(STAY, first, "cancel").ok();
        assertThat(h.values(STAY, first).get("state").asString()).isEqualTo("CANCELLED");

        // A room that is out of order is not sold, and a room with a guest cannot be closed.
        Fill.add(h.owner, "hotel.block", with("name", "Paint", "roomId", h.top, "firstDay", day(20), "lastDay", day(22)));
        assertThat(h.tryBook(22, 1, "typeId", h.suite).is(422).body().toString()).contains("No room of this kind");
        h.book(23, 1, "typeId", h.suite);
        assertThat(h.owner.post("/api/records/hotel.block", with("name", "Paint", "roomId", h.one, "firstDay", day(9))).is(409).body().toString()).contains("Room 1 is taken by STAY");
        // Rooms are given out for all arrivals at once.
        assertThat(h.owner.post("/api/hotel/assign", Map.of("from", day(0), "to", day(30))).ok().body().get("count").asInt()).isGreaterThanOrEqualTo(2);
        var board = h.owner.get("/api/hotel/board?from=" + day(5) + "&days=20").ok().body();
        assertThat(board.get("rooms")).hasSize(3);
        assertThat(board.get("blocks")).hasSize(1);
        assertThat(board.get("left").get(0).get("left").get(1).asInt()).as("one more sold than there is").isEqualTo(0);
    }

    @Test
    void pricesFollowTheirRules() {
        var h = new HotelDesk(signUp("Prices"));
        h.settings();
        // Two nights: 2 x 100, breakfast 2 x 2 x 5, tax 2 x 2 x 2.
        var plain = h.values(STAY, h.book(10, 2));
        assertThat(amount(plain, "roomTotal")).isEqualByComparingTo("200");
        assertThat(amount(plain, "extraTotal")).isEqualByComparingTo("20");
        assertThat(amount(plain, "taxTotal")).isEqualByComparingTo("8");
        assertThat(amount(plain, "deposit")).isEqualByComparingTo("114");
        assertThat(plain.get("freeUntil").asString()).isEqualTo(day(8).toString());
        // A third adult costs 20 a night.
        assertThat(amount(h.values(STAY, h.book(13, 1, "adults", 3)), "roomTotal")).isEqualByComparingTo("120");
        // Seven nights are 10% cheaper, and the tax stops after three nights.
        var week = h.values(STAY, h.book(20, 7));
        assertThat(amount(week, "roomTotal")).isEqualByComparingTo("630");
        assertThat(amount(week, "taxTotal")).isEqualByComparingTo("12");

        var sure = Fill.add(h.owner, "hotel.plan", with("name", "Sure", "baseId", h.plan, "changePercent", -20, "leastAhead", 14, "fee", "ALL", "online", true, "place", 2, "code", "SPRING"));
        assertThat(h.tryBook(3, 1, "planId", sure).is(422).body().toString()).contains("14 days before");
        assertThat(amount(h.values(STAY, h.book(40, 1, "planId", sure)), "roomTotal")).isEqualByComparingTo("80");
        // The shorter season goes before the longer one.
        Fill.add(h.owner, "hotel.season", with("name", "Summer", "firstDay", day(50), "lastDay", day(80), "percent", 50));
        var fair = Fill.add(h.owner, "hotel.season", with("name", "Fair", "firstDay", day(60), "lastDay", day(61), "price", 400, "typeId", h.twin, "leastNights", 2));
        assertThat(amount(h.values(STAY, h.book(59, 3)), "roomTotal")).as("one night of summer, two of the fair").isEqualByComparingTo("950");
        assertThat(h.tryBook(60, 1).is(422).body().toString()).contains("at least 2 nights: Fair");
        Fill.add(h.owner, "hotel.season", with("name", "Closed week", "firstDay", day(90), "lastDay", day(96), "closed", true));
        assertThat(h.tryBook(89, 3).is(422).body().toString()).contains("Closed week");
        h.owner.post("/api/records/hotel.season", with("name", "Nothing", "firstDay", day(1), "lastDay", day(2))).is(422);

        // What was agreed stays when prices change; only new nights cost the new price.
        var agreed = h.book(100, 1);
        Fill.add(h.owner, "hotel.season", with("name", "Later", "firstDay", day(100), "lastDay", day(101), "percent", 100));
        h.edit(STAY, agreed, "departure", day(102)).ok();
        assertThat(amount(h.values(STAY, agreed), "roomTotal")).isEqualByComparingTo("300");
        h.owner.post("/api/records/hotel.season/" + fair + "/archive").ok();
        var offers = h.owner.get("/api/hotel/offers?arrival=" + day(60) + "&departure=" + day(61)).ok().body();
        assertThat(offers).hasSize(2);
        assertThat(amount(offers.get(0).get("plans").get(0), "total")).isEqualByComparingTo("160");
        var calendar = h.owner.get("/api/hotel/prices?from=" + day(89) + "&days=2").ok().body();
        assertThat(calendar.get("rows").get(0).get("days").get(1).get("why").asString()).contains("Closed");
    }

    @Test
    void aStayFromTheDoorToTheInvoice() {
        var owner = signUp("Stay");
        var h = new HotelDesk(owner);
        h.settings();
        var parking = Fill.add(owner, "hotel.extra", with("name", "Parking", "price", 7, "per", "NIGHT"));
        var id = h.book(0, 3, "extras", List.of(Map.of("extraId", parking)));
        assertThat(h.arrive(id, null).is(422).body().toString()).contains("Choose a room");
        owner.post("/api/hotel/cleaning/" + h.one, Map.of("state", "OPEN")).ok();
        assertThat(h.arrive(id, h.one).is(409).body().toString()).contains("has to be cleaned");
        owner.post("/api/hotel/cleaning/" + h.one, Map.of("state", "DONE")).ok();
        h.arrive(id, h.one).ok();
        assertThat(h.charged(STAY, id)).as("nothing is charged before the first night").isEqualByComparingTo("0");
        assertThat(amount(h.bill(STAY, id), "worth")).as("3 x (100 + 10 + 4 + 7)").isEqualByComparingTo("363");

        // Closing the day charges the night, once.
        for (int i = 0; i < 2; i++) owner.post("/api/hotel/closing", with("noShows", false)).ok();
        assertThat(h.charged(STAY, id)).isEqualByComparingTo("121");
        owner.post("/api/accounting/running/" + STAY + "/" + id + "/charges", with("text", "Minibar", "quantity", 2, "price", 3)).ok();
        assertThat(amount(h.bill(STAY, id), "worth")).isEqualByComparingTo("369");
        var day = owner.get("/api/hotel/day").ok().body();
        assertThat(day.get("arrivals")).hasSize(1);
        assertThat(amount(day.get("arrivals").get(0), "owes")).as("the list says the same as the bill").isEqualByComparingTo("369");

        // To another room, and one night less. The board and the bill follow.
        owner.post("/api/hotel/stays/" + id + "/move", Map.of("room", h.two)).ok();
        h.edit(STAY, id, "departure", day(2)).ok();
        assertThat(amount(h.bill(STAY, id), "worth")).isEqualByComparingTo("248");
        h.pay(id, 100);
        // They leave today: only the night that was used is paid, unless the hotel wants all.
        assertThat(h.leave(id, false, false).is(409).body().toString()).contains("is not paid yet");
        h.pay(id, 27);
        h.leave(id, false, false).ok();
        assertThat(h.charged(STAY, id)).isEqualByComparingTo("127");
        assertThat(h.values(STAY, id).get("state").asString()).isEqualTo("OUT");
        var room = h.values("hotel.room", h.two);
        assertThat(room.get("clean").asString()).isEqualTo("DIRTY");
        owner.post("/api/accounting/running/" + STAY + "/" + id + "/invoice").ok();
        assertThat(amount(h.bill(STAY, id).get("invoices").get(0), "total")).isEqualByComparingTo("127");
        h.act(STAY, id, "undo_leave").ok();
        assertThat(h.act(STAY, id, "undo_arrive").is(409).body().toString()).contains("There is an invoice already");
        for (var report : List.of("nights", "channels", "room_types", "plans", "pace", "tax", "nationalities", "commission", "cleaning")) owner.get("/api/reports/hotel." + report + "?from=" + day(-3) + "&to=" + day(3)).ok();
        owner.get("/api/reports/hotel.here").ok();
        assertThat(owner.get("/api/reports/hotel.tax?from=" + day(0) + "&to=" + day(0)).ok().body().toString()).contains("4");
    }

    @Test
    void whoDoesNotComePaysByTheRules() {
        var owner = signUp("Fees");
        var h = new HotelDesk(owner);
        var early = h.book(10, 2);
        h.act(STAY, early, "cancel").ok();
        assertThat(amount(h.values(STAY, early), "cancelFee")).isEqualByComparingTo("0");
        assertThat(h.act(STAY, early, "charge_fee").status()).isIn(409, 422);
        var late = h.book(1, 2);
        h.act(STAY, late, "cancel").ok();
        assertThat(amount(h.values(STAY, late), "cancelFee")).as("the first night with breakfast").isEqualByComparingTo("110");
        h.act(STAY, late, "charge_fee").ok();
        assertThat(h.charged(STAY, late)).isEqualByComparingTo("110");
        h.act(STAY, late, "back").ok();
        assertThat(h.charged(STAY, late)).isEqualByComparingTo("0");
        // Closing the day can say of everybody who is missing that they did not come.
        var missing = h.book(0, 1);
        var closing = owner.get("/api/hotel/closing").ok().body();
        assertThat(closing.get("coming")).hasSize(1);
        owner.post("/api/hotel/closing", with("noShows", true)).ok();
        assertThat(h.values(STAY, missing).get("state").asString()).isEqualTo("NO_SHOW");
        assertThat(h.values(STAY, late).get("state").asString()).isEqualTo("BOOKED");
        // An offer that nobody accepted costs nothing.
        var offer = h.book(1, 1, "offerUntil", day(1), "typeId", h.suite);
        assertThat(h.values(STAY, offer).get("state").asString()).isEqualTo("OFFER");
        h.act(STAY, offer, "cancel").ok();
        assertThat(amount(h.values(STAY, offer), "cancelFee")).isEqualByComparingTo("0");
    }

    @Test
    void aGroupKeepsItsRoomsAndCanPayForThem() {
        var owner = signUp("Group");
        var h = new HotelDesk(owner);
        assertThat(owner.post("/api/records/" + GROUP, with("name", "Tour", "contactId", h.guest, "arrival", day(5), "departure", day(7), "rooms", List.of(with("typeId", h.twin, "rooms", 3)))).is(422).body().toString()).contains("Only 2 rooms of Double");
        var group = Fill.add(owner, GROUP, with("name", "Tour", "contactId", h.guest, "arrival", day(0), "departure", day(2), "pays", "ROOM", "rooms", List.of(with("typeId", h.twin, "rooms", 2, "price", 80))));
        assertThat(h.tryBook(0, 1).is(422).body().toString()).as("kept for the group").contains("No room of this kind");
        h.act(GROUP, group, "make").ok();
        h.act(GROUP, group, "make").is(409);
        var members = owner.post("/api/records/" + STAY + "/find", Map.of("filters", List.of(Map.of("field", "groupId", "operator", "is", "value", group)))).ok().body().get("rows");
        assertThat(members).hasSize(2);
        var first = members.get(0).get("id").asString();
        h.settings();
        h.arrive(first, h.one).ok();
        h.arrive(members.get(1).get("id").asString(), h.two).ok();
        owner.post("/api/hotel/closing", with("noShows", false)).ok();
        assertThat(h.charged(GROUP, group)).as("two rooms at the agreed price").isEqualByComparingTo("160");
        assertThat(h.charged(STAY, first)).as("the guest pays the tax").isEqualByComparingTo("4");
        assertThat(amount(h.bill(GROUP, group), "worth")).isEqualByComparingTo("320");
        h.act(GROUP, group, "over").status();
        assertThat(h.values(GROUP, group).get("state").asString()).isNotEqualTo("OVER");
    }

    @Test
    void guestsBookAndCheckInFromHome() {
        var owner = signUp("Online");
        var h = new HotelDesk(owner);
        var open = "/api/open/hotel/" + company(owner);
        var visitor = new Browser();
        visitor.get(open).is(404);
        h.settings("terms", "Be kind.");
        var extra = Fill.add(owner, "hotel.extra", with("name", "Flowers", "price", 9, "online", true));
        Fill.add(owner, "hotel.plan", with("name", "Secret", "baseId", h.plan, "changePercent", -50, "online", true, "code", "VIP", "place", 3));
        var search = open + "?arrival=" + day(10) + "&departure=" + day(12) + "&adults=2";
        var page = visitor.get(search).ok().body();
        assertThat(page.get("rooms")).hasSize(2);
        assertThat(page.get("rooms").get(0).get("choices")).hasSize(1);
        assertThat(visitor.get(search + "&code=vip").ok().body().get("rooms").get(0).get("choices")).hasSize(2);
        visitor.get(open + "?arrival=" + day(-1) + "&departure=" + day(1)).is(422);
        var address = newEmail();
        var wish = with("arrival", day(10), "departure", day(12), "rooms", List.of(with("type", h.twin, "plan", h.plan, "adults", 2, "children", 1)), "extras", List.of(with("id", extra, "quantity", 1)), "name", "Bo Guest", "email", address, "comesAt", "18:00");
        assertThat(visitor.post(open, wish).is(422).body().toString()).contains("terms");
        wish.put("agreed", true);
        var booked = visitor.post(open, wish).ok().body();
        // 2 x (100 + 10 child) + meals 2 x 12 + tax 2 x 4 + flowers.
        assertThat(booked.get("total").asString()).contains("261");
        var two = with("arrival", day(10), "departure", day(12), "rooms", List.of(with("type", h.twin, "plan", h.plan, "adults", 1), with("type", h.suite, "plan", h.plan, "adults", 2)), "name", "Cy Guest", "email", newEmail(), "agreed", true);
        assertThat(visitor.post(open, two).ok().body().get("stays")).hasSize(2);
        assertThat(visitor.post(open, wish).status()).as("both double rooms are gone").isIn(409, 422);

        // Somebody else types the address of the first guest.
        var stranger = with("arrival", day(20), "departure", day(21), "rooms", List.of(with("type", h.twin, "plan", h.plan, "adults", 1)), "name", "Some Stranger", "email", address, "agreed", true);
        var other = visitor.post(open, stranger).ok().body().get("stays").get(0).asString().replaceAll(".*/", "");
        assertThat(visitor.get(open + "/stay/" + other).ok().body().toString()).contains("Some Stranger").doesNotContain("Bo Guest");

        var key = booked.get("stays").get(0).asString().replaceAll(".*/", "");
        var stay = open + "/stay/" + key;
        visitor.get(open + "/stay/" + UUID.randomUUID()).is(404);
        assertThat(visitor.get(stay).ok().body().get("canCancel").asBoolean()).isTrue();
        var card = with("name", "Bo Guest", "nationality", "Norway", "document", "PASSPORT", "documentNumber", "N123");
        visitor.post(stay + "/check-in", with("guests", List.of(card, card, card, card), "agreed", true)).is(422);
        var after = visitor.post(stay + "/check-in", with("guests", List.of(card), "agreed", true, "car", "AB 12")).ok().body();
        assertThat(after.get("registered").asBoolean()).isTrue();
        assertThat(after.toString()).as("the number of the document is not shown to whoever has the address").doesNotContain("N123");
        visitor.post(stay + "/requests", with("kind", "TAXI", "date", day(12))).is(422);
        visitor.post(stay + "/requests", with("kind", "TAXI", "date", day(12), "time", "08:00")).ok();
        assertThat(owner.get("/api/hotel/day?date=" + day(12)).ok().body().get("requests")).hasSize(1);
        visitor.post(stay + "/quiet", Map.of("on", true)).is(409);
        assertThat(visitor.post(stay + "/cancel", Map.of()).ok().body().get("state").asString()).isEqualTo("CANCELLED");
    }

    @Test
    void roomsAreCleanedAndCheckedAndSharedOut() {
        var owner = signUp("Clean");
        var h = new HotelDesk(owner);
        h.settings("inspect", true);
        var id = h.book(0, 1);
        var me = owner.me().get("userId").asString();
        for (var r : List.of(h.one, h.two, h.top)) owner.post("/api/hotel/cleaning/" + r, Map.of("state", "OPEN")).ok();
        assertThat(owner.get("/api/hotel/cleaning").ok().body()).hasSize(3);
        assertThat(owner.post("/api/hotel/cleaning/share", Map.of("members", List.of(me))).ok().body().get("count").asInt()).isEqualTo(3);
        owner.post("/api/hotel/cleaning/" + h.one, Map.of("state", "STARTED")).ok();
        owner.post("/api/hotel/cleaning/" + h.one, Map.of("state", "DONE")).ok();
        assertThat(h.arrive(id, h.one).is(409).body().toString()).contains("somebody has to check it");
        owner.post("/api/hotel/cleaning/" + h.one, Map.of("state", "CHECKED")).ok();
        h.arrive(id, h.one).ok();
        assertThat(owner.get("/api/reports/hotel.cleaning?from=" + day(0) + "&to=" + day(0)).ok().body().get("result").get("rows")).hasSize(1);
        owner.post("/api/hotel/cleaning/" + UUID.randomUUID(), Map.of("state", "DONE")).is(404);
    }

    @Test
    void theMorningChargesYesterdayAndTheCalendarOfARoomIsShared() {
        var owner = signUp("Morning");
        var h = new HotelDesk(owner);
        var id = h.book(0, 4);
        h.arrive(id, h.one).ok();
        h.past(id, 2);
        owner.post("/api/hotel/closing", with("date", day(-1), "noShows", false)).ok();
        assertThat(h.charged(STAY, id)).as("two nights are over").isEqualByComparingTo("220");
        assertThat(h.values("hotel.room", h.one).get("clean").asString()).isEqualTo("DIRTY");
        assertThat(h.edit(STAY, id, "departure", day(-1)).is(422).body().toString()).contains("still here");
        // They pay for all nights although they leave today.
        h.leave(id, true, true).ok();
        assertThat(h.charged(STAY, id)).isEqualByComparingTo("440");

    }

    @Test
    void anotherBookingSiteAndTheHotelKnowOfEachOther() throws Exception {
        var owner = signUp("Calendars");
        var h = new HotelDesk(owner);
        var there = new java.util.concurrent.atomic.AtomicReference<>(event("a", 40, 43) + event("b", 30, 31));
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/room.ics", x -> {
            var body = ("BEGIN:VCALENDAR\r\n" + there.get() + "END:VCALENDAR\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
        try {
            h.book(30, 2, "roomId", h.two);
            var calendar = Fill.add(owner, "hotel.calendar", with("name", "Other site", "roomId", h.two, "address", "http://127.0.0.1:" + server.getAddress().getPort() + "/room.ics"));
            worker.runWaiting();
            assertThat(h.values("hotel.calendar", calendar).get("trouble").asString("")).contains("is taken twice: here by STAY");
            assertThat(blocks(h)).containsExactly("Other site: Long name " + day(40) + " " + day(42));
            assertThat(h.tryBook(41, 1, "roomId", h.two).is(409).body().toString()).contains("Room 2 is taken by Other site");
            // They moved the one and cancelled the other.
            there.set(event("a", 50, 51));
            owner.post("/api/hotel/calendars/" + calendar + "/read").ok();
            worker.runWaiting();
            assertThat(h.values("hotel.calendar", calendar).get("trouble").isNull()).isTrue();
            assertThat(blocks(h)).containsExactly("Other site: Long name " + day(50) + " " + day(50));

            var address = owner.get("/api/hotel/calendars/" + calendar).ok().body().get("address").asString();
            var file = new String(new Browser().download("GET", address.substring(address.indexOf("/api/")), null).body(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(file).contains("DTSTART;VALUE=DATE:" + plain(30)).contains("DTEND;VALUE=DATE:" + plain(32)).as("what came from them does not go back").doesNotContain(plain(50));
            new Browser().get(address.substring(address.indexOf("/api/")).replaceAll("/[^/]*$", "/" + UUID.randomUUID() + ".ics")).is(404);
        } finally {
            server.stop(0);
        }
    }
    private static String plain(int ahead) { return day(ahead).format(DateTimeFormatter.BASIC_ISO_DATE); }
    private static String event(String key, int from, int to) { return "BEGIN:VEVENT\r\nUID:" + key + "\r\nSUMMARY:Long na\r\n me\r\nDTSTART;VALUE=DATE:" + plain(from) + "\r\nDTEND;VALUE=DATE:" + plain(to) + "\r\nEND:VEVENT\r\n"; }
    private static List<String> blocks(HotelDesk h) {
        var all = new ArrayList<String>();
        for (var b : h.owner.get("/api/hotel/board?from=" + day(25) + "&days=60").ok().body().get("blocks")) all.add(b.get("name").asString() + " " + b.get("firstDay").asString() + " " + b.get("lastDay").asString());
        return all;
    }
}
