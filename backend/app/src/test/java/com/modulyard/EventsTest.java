package com.modulyard;

import static com.modulyard.EventsDesk.*;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** From the plan of an event to the door: seats, prices, holds, the waiting list, giving places back, and the books. */
class EventsTest extends IntegrationTest {

    @Autowired List<Daily> mornings;
    @Autowired TransactionTemplate transaction;
    @Autowired DSLContext db;
    @Autowired JobWorker worker;

    private void in(Browser owner, Runnable work) { try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { transaction.executeWithoutResult(s -> work.run()); } }
    private void morning(Browser owner, LocalDate day) { in(owner, () -> mornings.stream().filter(m -> m.getClass().getName().contains("modulyard.events")).forEach(m -> m.run(day))); }
    private int mails(Browser owner, String words) {
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { return transaction.execute(s -> db.fetchSingle("SELECT count(*)::int FROM platform.job WHERE payload::text LIKE ? AND payload::text LIKE ?", "%" + words + "%", "%" + owner.companyId() + "%").get(0, Integer.class)); }
    }
    /** Mails that went out already keep no text, so they are only counted. */
    private int sent(Browser owner) {
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { return transaction.execute(s -> db.fetchSingle("SELECT count(*)::int FROM platform.job WHERE kind = 'email' AND company_id = ?::uuid", owner.companyId()).get(0, Integer.class)); }
    }
    private static void same(BigDecimal value, String expected) { assertThat(value).isEqualByComparingTo(expected); }
    private static List<String> seats(EventsDesk d, String booking) { return d.booking(booking).get("tickets").valueStream().map(t -> t.get("seat").asString()).toList(); }

    @Test
    void seatsAreGivenOnceAndTheBestOnesFirst() {
        var d = new EventsDesk(signUp("Mill"));
        var e = d.event(10, List.of(kind("Adult", 20, "area", "stalls"), kind("Child", 10, "area", "Stalls"), kind("Stand", 5, "area", "Standing")), "hallId", d.hall());
        // A1 does not exist, so there are nine seats, and both kinds share them.
        assertThat(d.kindOf(e, "Adult").get("left").asInt()).isEqualTo(9);
        assertThat(seats(d, d.sold(e, d.pick(e, "Adult", 3)))).containsExactly("A2", "A3", "A4");
        // Only A5 is left in the front row, so two people sit side by side in the next one.
        assertThat(seats(d, d.sold(e, d.pick(e, "Child", 2)))).containsExactly("B1", "B2");
        var chosen = d.sold(e, d.pick(e, "Adult", 1, "b5"));
        assertThat(seats(d, chosen)).containsExactly("B5");
        d.sell(e, d.pick(e, "Child", 1, "B5"), "pay", d.pay()).is(409);
        d.sell(e, d.pick(e, "Child", 1, "A1"), "pay", d.pay()).is(422);
        d.sell(e, d.pick(e, "Child", 2, "B3"), "pay", d.pay()).is(422);
        d.sell(e, d.pick(e, "Adult", 4), "pay", d.pay()).is(409);
        assertThat(d.kindOf(e, "Child").get("left").asInt()).isEqualTo(3);
        var ticket = d.booking(chosen).get("tickets").get(0).get("id").asString();
        d.owner.post("/api/events/tickets/" + ticket + "/seat", Map.of("seat", "A2")).is(422);
        d.owner.post("/api/events/tickets/" + ticket + "/seat", Map.of("seat", "a5")).ok();
        assertThat(seats(d, chosen)).containsExactly("A5");
        // The hall and the kinds stay as long as somebody has a ticket for them.
        var hall = d.values(EVENT, e).get("hallId").asString();
        var record = d.owner.get("/api/records/" + HALL + "/" + hall).ok().body().get("record");
        d.owner.put("/api/records/" + HALL + "/" + hall, with("version", record.get("version").asInt(), "values", with("areas", List.of(with("name", "Stalls", "kind", "SEATS", "seatRows", 1, "seats", 5, "letters", true), with("name", "Standing", "kind", "FREE", "places", 5))))).is(422);
        var event = d.owner.get("/api/records/" + EVENT + "/" + e).ok().body().get("record");
        d.owner.put("/api/records/" + EVENT + "/" + e, with("version", event.get("version").asInt(), "values", with("kinds", List.of(kind("Stand", 5, "area", "Standing"))))).is(422);
    }

    @Test
    void theLastPlaceGoesToOnePerson() throws Exception {
        var d = new EventsDesk(signUp("Last place"));
        var e = d.event(10, List.of(kind("Place", 0, "places", 3)));
        var kind = d.kind(e, "Place");
        var start = new CyclicBarrier(6);
        try (var pool = Executors.newFixedThreadPool(6)) {
            var tries = java.util.stream.IntStream.range(0, 6).mapToObj(i -> (Callable<Integer>) () -> { start.await(); return new Browser().post(d.open() + "/show/" + e + "/buy", d.buyer(List.of(with("kind", kind, "places", 1)))).status(); }).toList();
            int went = 0;
            for (var f : pool.invokeAll(tries)) { assertThat(f.get()).isIn(200, 409); if (f.get() == 200) went++; }
            assertThat(went).isEqualTo(3);
        }
        assertThat(d.view(e).get("card").get("sold").asInt()).isEqualTo(3);
    }

    @Test
    void codesTakeOffOpenAndRunOut() {
        var d = new EventsDesk(signUp("Codes"));
        var e = d.event(10, List.of(kind("Place", 20), kind("Friends", 5, "hidden", true), kind("Later", 9, "fromOn", day(3)), kind("Early", 9, "untilOn", day(-1))), "fee", 2);
        Fill.add(d.owner, CODE, with("name", "friend-1", "eventId", e, "percent", 25, "amount", 1, "most", 1, "opens", true));
        Fill.add(d.owner, CODE, with("name", "OLD", "percent", 50, "amount", 0, "untilOn", day(-1)));
        d.owner.post("/api/records/" + CODE, with("name", "Friend-1", "percent", 5, "amount", 0)).is(422);
        var guest = new Browser();
        var show = d.open() + "/show/" + e;
        assertThat(guest.get(show).ok().body().get("kinds")).hasSize(3);
        var with = guest.get(show + "?code=friend-1").ok().body();
        assertThat(with.get("kinds")).hasSize(4);
        same(new BigDecimal(with.get("kinds").get(0).get("price").asString()), "14");
        assertThat(guest.get(show + "?code=OLD").ok().body().get("codeProblem").isNull()).isFalse();
        var place = List.of(d.pick(e, "Place", 2));
        d.buy(e, d.buyer(List.of(d.pick(e, "Friends", 1)))).is(422);
        d.buy(e, d.buyer(List.of(d.pick(e, "Later", 1)))).is(422);
        d.buy(e, d.buyer(List.of(d.pick(e, "Early", 1)))).is(422);
        d.buy(e, d.buyer(List.of(d.pick(e, "Place", 7)))).is(422);
        d.buy(e, d.buyer(place, "code", "OLD")).is(422);
        d.buy(e, d.buyer(place, "agreed", false)).is(422);
        var key = d.buy(e, d.buyer(place, "code", "friend-1")).ok().body().get("key").asString();
        var page = guest.get(d.open() + "/booking/" + key).ok().body();
        assertThat(page.get("state").asString()).isEqualTo("RESERVED");
        assertThat(page.get("total").asString()).contains("30");
        // The codes of the tickets are worth something only once they are sold.
        assertThat(page.get("tickets").get(0).get("code").isNull()).isTrue();
        d.buy(e, d.buyer(place, "code", "FRIEND-1")).is(422);
        guest.post(d.open() + "/booking/" + key + "/cancel").ok();
        d.buy(e, d.buyer(place, "code", "FRIEND-1")).ok();
    }

    @Test
    void whoDoesNotPayInTimeMakesRoomForTheWaitingList() {
        var d = new EventsDesk(signUp("Waiting"));
        var e = d.event(10, List.of(kind("Place", 20, "places", 2)));
        var guest = new Browser();
        var show = d.open() + "/show/" + e;
        var wait = with("kind", d.kind(e, "Place"), "places", 1, "name", "Cleo", "email", newEmail(), "agreed", true);
        guest.post(show + "/wait", wait).is(409);
        var key = d.buy(e, d.buyer(List.of(d.pick(e, "Place", 2)))).ok().body().get("key").asString();
        d.buy(e, d.buyer(List.of(d.pick(e, "Place", 1)))).is(409);
        guest.post(show + "/wait", wait).ok();
        guest.post(show + "/wait", wait).ok();
        assertThat(d.view(e).get("card").get("waiting").asInt()).isEqualTo(1);
        in(d.owner, () -> db.execute("UPDATE events.booking SET hold_until = now() - interval '1 minute' WHERE key = ?::uuid", key));
        morning(d.owner, day(0));
        assertThat(guest.get(d.open() + "/booking/" + key).ok().body().get("state").asString()).isEqualTo("CANCELLED");
        var card = d.view(e).get("card");
        assertThat(card.get("waiting").asInt()).isZero();
        assertThat(card.get("held").asInt()).isEqualTo(1);
        assertThat(mails(d.owner, "Places are free")).isEqualTo(1);
        // The other place is anybody's again.
        assertThat(d.kindOf(e, "Place").get("left").asInt()).isEqualTo(1);
    }

    @Test
    void theDoorLetsEachTicketInOnce() {
        var d = new EventsDesk(signUp("Door"));
        var e = d.event(1, List.of(kind("Place", 20)));
        var other = d.event(2, List.of(kind("Place", 20)), "daily", true);
        var codes = d.codes(d.sold(e, d.pick(e, "Place", 2)));
        assertThat(d.result(e, "https://app.test/pass/x/" + codes.getFirst().toLowerCase())).isEqualTo("IN");
        assertThat(d.result(e, codes.getFirst())).isEqualTo("AGAIN");
        assertThat(d.result(other, codes.getLast())).isEqualTo("OTHER");
        assertThat(d.result(e, "AAAA-BBBB-CCCC")).isEqualTo("UNKNOWN");
        // The same scan sent twice from a phone that lost its connection is one person.
        var at = OffsetDateTime.now().minusMinutes(3).toString();
        assertThat(d.result(e, codes.getLast(), "at", at)).isEqualTo("IN");
        assertThat(d.result(e, codes.getLast(), "at", at)).isEqualTo("IN");
        assertThat(d.result(e, codes.getLast(), "at", OffsetDateTime.now().toString())).isEqualTo("AGAIN");
        assertThat(d.owner.get("/api/events/door/" + e).ok().body().get("came").asInt()).isEqualTo(2);
        d.owner.post("/api/events/door/" + e + "/back", Map.of("code", codes.getFirst())).ok();
        assertThat(d.result(e, codes.getFirst())).isEqualTo("IN");
        // Sold without a payment: the door says what is left to pay.
        var later = d.codes(d.sell(e, d.pick(e, "Place", 1), "later", true).ok().body().get("id").asString()).getFirst();
        assertThat(d.result(e, later)).isEqualTo("PAY");
        assertThat(d.result(e, later, "anyway", true)).isEqualTo("IN");
        // A ticket that works each day.
        var pass = d.codes(d.sold(other, d.pick(other, "Place", 1))).getFirst();
        assertThat(d.result(other, pass, "at", OffsetDateTime.now().minusDays(1).toString())).isEqualTo("IN");
        assertThat(d.result(other, pass)).isEqualTo("IN");
        assertThat(d.result(other, pass)).isEqualTo("AGAIN");
    }

    @Test
    void placesComeBackAndTheBooksFollow() {
        var d = new EventsDesk(signUp("Back"));
        var e = d.event(10, List.of(kind("Place", 50)), "fee", 5, "cancelDays", 2);
        var b = d.sold(e, d.pick(e, "Place", 3), "name", "Ada", "email", newEmail());
        same(d.number(BOOKING, b, "total"), "155");
        var tickets = d.booking(b).get("tickets");
        var first = tickets.get(0).get("id").asString();
        var old = tickets.get(1).get("code").asString();
        d.owner.post("/api/events/tickets/" + tickets.get(1).get("id").asString() + "/name", with("name", "Bo", "email", newEmail())).ok();
        assertThat(d.result(e, old)).isEqualTo("UNKNOWN");
        assertThat(new Browser().get(d.open() + "/pass/" + d.codes(b).get(1)).ok().body().get("ticket").get("name").asString()).isEqualTo("Bo");
        new Browser().get(d.open() + "/pass/" + old).is(404);
        d.act(TICKET, first, "cancel").ok();
        same(d.number(BOOKING, b, "total"), "105");
        same(new BigDecimal(d.booking(b).get("toPay").asString()), "-50");
        d.owner.post("/api/events/bookings/" + b + "/cancel", with("keep", 200, "tell", true)).is(422);
        same(new BigDecimal(d.owner.post("/api/events/bookings/" + b + "/cancel", with("keep", 20, "tell", true)).ok().body().get("byHand").asString()), "135");
        d.owner.post("/api/events/bookings/" + b + "/cancel", with("keep", 0, "tell", true)).is(409);
        d.sold(e, d.pick(e, "Place", 2));
        assertThat(d.view(e).get("money").get("unbilled").asInt()).isEqualTo(2);
        assertThat(d.owner.post("/api/events/events/" + e + "/settle").ok().body().get("count").asInt()).isZero();
        var invoices = d.owner.post("/api/records/accounting.invoice/find", Map.of()).ok().body().get("rows").valueStream().map(r -> new BigDecimal(r.get("values").get("total").asString()).stripTrailingZeros().toPlainString()).sorted().toList();
        assertThat(invoices).containsExactly("105", "20");
        same(new BigDecimal(d.view(e).get("money").get("tickets").asString()), "125");
    }

    @Test
    void anEventMovesRepeatsAndIsCalledOff() {
        var d = new EventsDesk(signUp("Moves"));
        d.owner.post("/api/records/" + EVENT, d.plan(5, List.of(kind("A", 1), kind("a", 2)))).is(422);
        d.owner.post("/api/records/" + EVENT, d.plan(5, List.of(kind("A", 1, "area", "Roof")))).is(422);
        d.owner.post("/api/records/" + EVENT, d.plan(5, List.of(kind("A", 1)), "endsAt", at(5, 18))).is(422);
        var empty = Fill.add(d.owner, EVENT, d.plan(5, List.of()));
        d.act(EVENT, empty, "open").is(409);
        var e = d.event(5, List.of(kind("Place", 10)), "place", "Park");
        var hidden = Fill.add(d.owner, EVENT, d.plan(6, List.of(kind("Place", 10))));
        new Browser().get(d.open() + "/show/" + hidden).is(404);
        new Browser().get(d.open()).is(404);
        d.owner.put("/api/events/settings", with("pageOpen", true, "holdMinutes", 15, "offerHours", 24, "remind", true, "thanks", true)).ok();
        assertThat(new Browser().get(d.open()).ok().body().get("events")).hasSize(1);
        var b = d.sold(e, d.pick(e, "Place", 1), "name", "Ada", "email", newEmail());
        var record = d.owner.get("/api/records/" + EVENT + "/" + e).ok().body().get("record");
        d.owner.put("/api/records/" + EVENT + "/" + e, with("version", record.get("version").asInt(), "values", with("place", "Garden"))).ok();
        assertThat(mails(d.owner, "New time or place")).isEqualTo(1);
        var ids = d.owner.post("/api/events/events/" + e + "/repeat", Map.of("days", List.of(day(12), day(19)))).ok().body().get("ids");
        assertThat(OffsetDateTime.parse(d.values(EVENT, ids.get(1).asString()).get("startsAt").asString()).toInstant()).isEqualTo(OffsetDateTime.parse(at(19, 19)).toInstant());
        assertThat(d.values(EVENT, ids.get(0).asString()).get("state").asString()).isEqualTo("DRAFT");
        morning(d.owner, day(4));
        morning(d.owner, day(4));
        assertThat(mails(d.owner, "Tomorrow: ")).isEqualTo(1);
        assertThat(d.owner.post("/api/events/events/" + e + "/letter", Map.of("subject", "Rain", "text", "Bring a coat")).ok().body().get("count").asInt()).isEqualTo(1);
        int before = sent(d.owner);
        d.act(EVENT, e, "callOff").ok();
        worker.runWaiting();
        assertThat(d.booking(b).get("state").asString()).isEqualTo("CANCELLED");
        assertThat(sent(d.owner)).isEqualTo(before + 1);
        d.buy(e, d.buyer(List.of(d.pick(e, "Place", 1)))).is(409);
    }

    @Test
    void answersAreAskedForAndRolesHaveLimits() {
        var owner = signUp("Roles");
        var d = new EventsDesk(owner);
        var e = d.event(3, List.of(kind("Place", 0)), "questions", List.of(with("text", "Food", "kind", "CHOICE", "choices", "Fish, Rice", "each", true, "needed", true)), "costs", List.of(with("text", "Hall", "planned", 10)));
        var q = owner.get("/api/events/desk/" + e).ok().body().get("questions").get(0).get("id").asString();
        var two = List.of(d.pick(e, "Place", 2));
        d.buy(e, d.buyer(two, "answers", List.of(with("question", q, "ticket", 0, "text", "Fish")))).is(422);
        d.buy(e, d.buyer(two, "answers", List.of(with("question", q, "ticket", 0, "text", "Fish"), with("question", q, "ticket", 1, "text", "Stone")))).is(422);
        d.buy(e, d.buyer(two, "answers", List.of(with("question", q, "ticket", 0, "text", "Fish"), with("question", q, "ticket", 1, "text", "Rice")))).ok();
        owner.post("/api/roles", Map.of("name", "Doorkeeper", "permissions", Map.of("events.door.work", "ALL", "events.event.view", "ALL"))).ok();
        var door = addMember(owner, "Doorkeeper");
        var guests = door.get("/api/events/door/" + e).ok().body().get("guests");
        assertThat(guests).hasSize(2);
        door.post("/api/events/door/" + e + "/scan", Map.of("code", guests.get(0).get("code").asString())).ok();
        door.get("/api/events/desk/" + e).is(403);
        door.post("/api/events/events/" + e + "/settle").is(403);
        door.post("/api/records/" + BOOKING + "/find", Map.of()).is(403);
        door.get("/api/events/settings").is(403);
        assertThat(door.get("/api/events/events/" + e).ok().body().get("money").isNull()).isTrue();
        assertThat(door.get("/api/records/" + EVENT + "/" + e).ok().body().get("record").get("values").has("costs")).isFalse();
    }
}
