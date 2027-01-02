package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.RestaurantDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RestaurantTest extends IntegrationTest {

    private static BigDecimal amount(JsonNode node, String field) { return new BigDecimal(node.get(field).asString()); }
    private String company(Browser b) { return b.me().get("companyId").asString(); }

    private static String edit(RestaurantDesk r, String event, Map<String, Object> values) {
        var version = r.owner.get("/api/records/" + EVENT + "/" + event).ok().body().get("record").get("version").asInt();
        r.owner.put("/api/records/" + EVENT + "/" + event, Map.of("version", version, "values", values)).ok();
        return r.values(EVENT, event).get("state").asString();
    }

    @Test
    void theBestTableIsChosenAndNoneIsPromisedTwice() throws Exception {
        var r = new RestaurantDesk(signUp("Tables"));
        assertThat(r.tables(r.book(2, "19:00", 2))).containsExactly(r.two);
        // Two people stay 90 minutes, so the table is free again at 20:30 and not at 20:00.
        assertThat(r.tables(r.book(2, "20:30", 2))).containsExactly(r.two);
        assertThat(r.tables(r.book(2, "18:00", 6))).containsExactlyInAnyOrder(r.four, r.five);
        assertThat(r.tryBook(2, "19:00", 3).is(422).body().toString()).contains("No table for 3 is free");
        assertThat(r.tryBook(2, "18:30", 4, "tables", List.of(Map.of("tableId", r.four))).is(409).body().toString()).contains("Four is taken by reservation");
        assertThat(r.tryBook(2, "15:00", 2).is(422).body().toString()).contains("Nobody can sit down at this time");
        assertThat(r.tryBook(2, "19:10", 9).is(422).body().toString()).contains("No table for 9");

        var start = new CyclicBarrier(6);
        var statuses = new ArrayList<Integer>();
        try (var pool = Executors.newFixedThreadPool(6)) {
            var all = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < 6; i++) all.add(() -> { start.await(); return r.tryBook(3, "19:00", 4, "outside", true, "tables", List.of(Map.of("tableId", r.four))).status(); });
            for (var f : pool.invokeAll(all)) statuses.add(f.get());
        }
        assertThat(statuses.stream().filter(s -> s == 200)).hasSize(1);
        assertThat(statuses).allMatch(s -> s == 200 || s == 409);
    }

    @Test
    void theKitchenIsNotFloodedAndClosedDaysAreClosed() {
        var r = new RestaurantDesk(signUp("Pace"));
        for (int i = 0; i < 4; i++) r.table("More " + i, 4);
        for (int i = 0; i < 3; i++) r.book(2, "19:00", 4);
        assertThat(r.tryBook(2, "19:15", 2).is(422).body().toString()).as("another start within the same half hour").contains("No more people can start at this time");
        assertThat(r.tryBook(2, "19:00", 2).is(422).body().toString()).contains("No more people can start at this time");
        r.book(2, "19:00", 2, "outside", true);
        Fill.add(r.owner, "restaurant.closed_day", with("name", "Holiday", "startsOn", day(5)));
        assertThat(r.tryBook(5, "19:00", 2).is(422).body().toString()).contains("closed on this day");
        assertThat(r.owner.get("/api/restaurant/free?date=" + day(5) + "&people=2").ok().body()).isEmpty();
        var slots = r.owner.get("/api/restaurant/free?date=" + day(2) + "&people=2").ok().body();
        for (var s : slots) if (s.get("time").asString().equals("19:00")) assertThat(s.get("why").asString()).contains("No more people");
    }

    @Test
    void anEveningFromTheWaitingListToTheOpinion() {
        var owner = signUp("Evening");
        var r = new RestaurantDesk(owner);
        r.settings();
        assertThat(owner.get("/api/restaurant/wait?people=2").ok().body().get("minutes").asInt()).isZero();
        var waiting = Fill.add(owner, "restaurant.waiting", with("name", "Bo", "people", 2));
        assertThat(r.values("restaurant.waiting", waiting).get("quoted").asInt()).isZero();
        r.act("restaurant.waiting", waiting, "call").ok();
        var id = owner.post("/api/restaurant/waiting/" + waiting + "/seat", Map.of()).ok().body().get("id").asString();
        assertThat(r.values(RESERVATION, id).get("state").asString()).isEqualTo("SEATED");
        assertThat(r.tables(id)).containsExactly(r.two);
        owner.post("/api/restaurant/waiting/" + waiting + "/seat", Map.of()).is(409);
        // They want a larger table while they sit. They keep the time they came.
        var before = r.values(RESERVATION, id).get("startsAt").asString();
        owner.post("/api/restaurant/reservations/" + id + "/tables", Map.of("tables", List.of(r.four))).ok();
        assertThat(r.tables(id)).containsExactly(r.four);
        assertThat(r.values(RESERVATION, id).get("startsAt").asString()).isEqualTo(before);
        var day = owner.get("/api/restaurant/day").ok().body();
        assertThat(day.get("parties")).hasSize(1);
        assertThat(day.get("waiting")).isEmpty();
        r.act(RESERVATION, id, "finish").ok();
        // The table is free the moment they leave.
        assertThat(everything().sql("SELECT count(*) FROM restaurant.taken WHERE reservation_id = ?::uuid").param(id).query(Integer.class).single()).isZero();
        r.act(RESERVATION, id, "seat").is(409);

        var visit = r.book(3, "19:00", 2);
        everything().sql("UPDATE restaurant.reservation SET starts_at = now(), ends_at = now() + interval '1 hour' WHERE id = ?::uuid").param(visit).update();
        r.act(RESERVATION, visit, "seat").ok();
        r.act(RESERVATION, visit, "finish").ok();
        var key = everything().sql("SELECT feedback_key::text FROM restaurant.reservation WHERE id = ?::uuid AND feedback_asked_at IS NOT NULL").param(visit).query(String.class).single();
        var page = "/api/open/restaurant/" + company(owner) + "/feedback/";
        new Browser().get(page + UUID.randomUUID()).is(404);
        new Browser().post(page + key, with("food", 6, "service", 1)).is(422);
        new Browser().post(page + key, with("food", 2, "service", 1, "comment", "Cold soup")).ok();
        new Browser().post(page + key, with("food", 5, "service", 5)).is(409);
        assertThat(owner.get("/api/restaurant/reservations/" + r.book(9, "19:00", 2)).ok().body().get("visits").asInt()).isEqualTo(1);
    }

    @Test
    void guestsBookOnlineWithinTheRules() {
        var owner = signUp("Online table");
        var r = new RestaurantDesk(owner);
        var page = "/api/open/restaurant/" + company(owner);
        new Browser().get(page).is(404);
        r.settings("depositFrom", 5, "depositEach", 10);
        var slots = new Browser().get(page + "?date=" + day(2) + "&people=2").ok().body().get("slots");
        assertThat(slots).hasSize(7);
        new Browser().get(page + "?date=" + day(90) + "&people=2").is(422);
        new Browser().get(page + "?date=" + day(2) + "&people=9").is(422);
        var email = newEmail();
        var wish = with("date", day(2), "time", "19:00", "people", 6, "name", "Omar Guest", "email", email, "allergies", "Nuts", "wishes", "A window");
        var booked = new Browser().post(page, wish).ok().body();
        assertThat(booked.get("deposit").asString()).contains("60");
        new Browser().post(page, wish).is(409);
        // Programs that fill in every field are told it worked, and nothing happens.
        new Browser().post(page, with("date", day(2), "time", "18:00", "people", 2, "name", "Robot", "email", newEmail(), "website", "x")).ok();
        assertThat(everything().sql("SELECT count(*) FROM restaurant.reservation WHERE company_id = ?::uuid").param(company(owner)).query(Integer.class).single()).isEqualTo(1);
        var id = everything().sql("SELECT id::text FROM restaurant.reservation WHERE company_id = ?::uuid").param(company(owner)).query(String.class).single();
        var bill = "/api/accounting/running/restaurant.reservation/" + id;
        assertThat(amount(owner.get(bill).ok().body(), "left")).isEqualByComparingTo("60");
        var account = Books.account(owner);
        owner.post(bill + "/payments", with("amount", 60, "accountId", account, "method", "CASH")).ok();
        // They do not come. The deposit becomes income, and the paid money pays its invoice.
        everything().sql("UPDATE restaurant.reservation SET starts_at = now() - interval '1 hour' WHERE id = ?::uuid").param(id).update();
        r.act(RESERVATION, id, "no_show").ok();
        r.act(RESERVATION, id, "keep_deposit").ok();
        var invoice = owner.post(bill + "/invoice").ok().body().get("id").asString();
        r.act("accounting.invoice", invoice, "post").ok();
        assertThat(r.values("accounting.invoice", invoice).get("state").asString()).isEqualTo("PAID");
        assertThat(amount(owner.get(bill).ok().body(), "left")).isZero();
    }

    @Test
    void aPartyFromTheQuoteToThePaidInvoice() {
        var owner = signUp("Party");
        var r = new RestaurantDesk(owner);
        var account = Books.account(owner);
        var menu = Fill.add(owner, "restaurant.set_menu", with("name", "Family menu", "price", 40, "least", 10, "dishes", List.of(with("course", "MAIN", "dish", "Rice", "eachMakes", 2), with("course", "DESSERT", "dish", "Cake"))));
        owner.post("/api/records/" + EVENT, with("name", "Small", "contactId", r.guest, "kind", "HERE", "date", day(20), "time", "18:00", "people", 5, "menus", List.of(Map.of("menuId", menu)))).is(422);
        var id = Fill.add(owner, EVENT, with("name", "Birthday", "contactId", r.guest, "kind", "HERE", "date", day(20), "time", "18:00", "people", 12, "closes", true, "depositPercent", 25, "menus", List.of(Map.of("menuId", menu)), "extras", List.of(with("text", "Music", "quantity", 1, "price", 100), with("text", "Regular guest", "quantity", 1, "price", -20))));
        assertThat(amount(r.values(EVENT, id), "total")).isEqualByComparingTo("560");
        assertThat(amount(r.values(EVENT, id), "deposit")).isEqualByComparingTo("140");
        // A later price does not change what was offered.
        owner.get("/api/accounting/running/restaurant.event/" + id).ok();
        r.act(EVENT, id, "send").ok();
        // A note for ourselves leaves the quote as it was sent, and another number of people takes it back.
        assertThat(edit(r, id, Map.of("note", "Knows the owner"))).isEqualTo("SENT");
        var old = emailedToken(r.email);
        assertThat(edit(r, id, Map.of("people", 13))).isEqualTo("QUOTE");
        new Browser().get("/api/open/" + old).is(404);
        edit(r, id, Map.of("people", 12));
        r.act(EVENT, id, "send").ok();
        var customer = new Browser();
        var link = emailedToken(r.email);
        customer.get("/api/open/" + link).ok();
        customer.post("/api/open/" + link + "/answers/accept", with("name", "Ada", "chosen", List.of())).ok();
        assertThat(r.values(EVENT, id).get("state").asString()).isEqualTo("AGREED");
        assertThat(r.tryBook(20, "19:00", 2).is(422).body().toString()).contains("private event");
        var bill = "/api/accounting/running/restaurant.event/" + id;
        assertThat(amount(owner.get(bill).ok().body(), "charged")).isEqualByComparingTo("560");
        var key = UUID.randomUUID();
        for (int i = 0; i < 2; i++) owner.post(bill + "/payments", with("amount", 140, "accountId", account, "method", "CASH", "requestId", key)).ok();
        assertThat(amount(owner.get(bill).ok().body(), "paid")).as("the same click twice is one payment").isEqualByComparingTo("140");
        // Two more guests come. Only the difference is new.
        var version = owner.get("/api/records/" + EVENT + "/" + id).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/" + EVENT + "/" + id, Map.of("version", version, "values", Map.of("people", 14))).ok();
        assertThat(amount(owner.get(bill).ok().body(), "charged")).isEqualByComparingTo("640");
        var sheet = owner.get("/api/restaurant/events/" + id + "/sheet").ok().body();
        assertThat(sheet.get(0).get("makes").asInt()).isEqualTo(28);
        var invoice = owner.post(bill + "/invoice").ok().body().get("id").asString();
        owner.post(bill + "/invoice").is(409);
        r.act("accounting.invoice", invoice, "post").ok();
        assertThat(amount(r.values("accounting.invoice", invoice), "balance")).isEqualByComparingTo("500");
        // Something went wrong, so a part goes back with a credit note.
        owner.post(bill + "/charges", with("text", "Cold food", "price", -100, "reason", "Complaint")).ok();
        var credit = owner.post(bill + "/invoice").ok().body().get("id").asString();
        assertThat(r.values("accounting.invoice", credit).get("kind").asString()).isEqualTo("CREDIT");
        owner.post(bill + "/payments", with("amount", 1000, "accountId", account, "method", "CASH")).is(422);
    }

    @Test
    void theKitchenListTipsAndFoodSafety() {
        var owner = signUp("Kitchen");
        var r = new RestaurantDesk(owner);
        var week = with("name", "Rolls", "unit", "pieces", "eachGuest", 2, "keepsDays", 1);
        for (var d : List.of("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")) week.put(d, 10);
        Fill.add(owner, "restaurant.prep_item", week);
        var tomorrow = "/api/restaurant/kitchen?date=" + day(1);
        assertThat(amount(owner.get(tomorrow).ok().body().get("tasks").get(0), "need")).isEqualByComparingTo("10");
        r.book(1, "19:00", 4, "allergies", "Nuts");
        var board = owner.get(tomorrow).ok().body();
        assertThat(amount(board.get("tasks").get(0), "need")).as("two more for each guest").isEqualByComparingTo("18");
        assertThat(board.get("avoid").get(0).get("allergies").asString()).isEqualTo("Nuts");
        var task = board.get("tasks").get(0).get("id").asString();
        owner.post("/api/restaurant/kitchen/tasks/" + task, with("have", 3, "made", 15)).ok();
        assertThat(owner.get(tomorrow).ok().body().get("tasks").get(0).get("useBy").asString()).isEqualTo(day(1).toString());

        var fridge = Fill.add(owner, "restaurant.safety_point", with("name", "Fridge", "kind", "TEMPERATURE", "low", 0, "high", 5, "times", 2));
        assertThat(owner.post("/api/restaurant/kitchen/checks", with("point", fridge, "reading", 9)).is(422).body().toString()).contains("what you did about it");
        owner.post("/api/restaurant/kitchen/checks", with("point", fridge, "reading", 9, "action", "Moved the food")).ok();
        var point = owner.get("/api/restaurant/kitchen").ok().body().get("points").get(0);
        assertThat(point.get("left").asInt()).isEqualTo(1);
        assertThat(point.get("lastFine").asBoolean()).isFalse();

        var share = Fill.add(owner, "restaurant.tip_share", with("startsOn", day(-7), "endsOn", day(-1), "extra", 100, "parts", List.of(with("person", "A", "hours", 10), with("person", "B", "hours", 10), with("person", "C", "hours", 5, "points", 2))));
        var parts = r.values("restaurant.tip_share", share).get("parts");
        var sum = BigDecimal.ZERO;
        for (var p : parts) sum = sum.add(amount(p, "amount"));
        assertThat(sum).as("no cent is lost").isEqualByComparingTo("100");
        r.act("restaurant.tip_share", share, "final").ok();
        var again = Fill.add(owner, "restaurant.tip_share", with("startsOn", day(-3), "endsOn", day(-1), "extra", 5, "parts", List.of(with("person", "A", "hours", 1))));
        r.act("restaurant.tip_share", again, "final").is(409);
    }

    @Test
    void everyReportAndTheSampleWork() {
        var owner = signUp("Restaurant reports");
        new RestaurantFill().fill(owner);
        for (var key : List.of("guests", "channels", "menu", "waste", "safety", "production", "opinions")) owner.get("/api/reports/restaurant." + key + "?from=" + day(-30) + "&to=" + day(30)).ok();
        assertThat(new Browser().get("/api/open/restaurant/" + company(owner) + "/menu").ok().body().get("dishes")).hasSize(1);
    }
}
