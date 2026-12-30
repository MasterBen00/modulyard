package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.LaundryDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Today;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class LaundryTest extends IntegrationTest {

    @Test void pricesUseTheDayQuantityAndExactWeight() {
        var l = new LaundryDesk(signUp("Price bands"));
        l.rate("Shirt", "WASH", "PIECE", l.today, 0, 120);
        l.rate("Shirt", "WASH", "PIECE", l.today, 3, 90);
        l.rate("Shirt", "WASH", "PIECE", l.today.plusDays(1), 0, 200);
        var bag = l.rate("Bag", "WASH", "KG", l.today, 0, 73);
        var form = l.take(List.of(l.line(2), l.line(1), l.line(1, "rateId", bag, "kg", "2.125")), "express", true);
        var a = l.owner.post(API + ORDER, form).ok().body();
        var b = l.owner.post(API + ORDER, form).ok().body();
        assertThat(a.get("id").asString()).isEqualTo(b.get("id").asString());
        assertThat(a.get("pieces")).hasSize(4);
        assertThat(a.get("total").asDecimal()).isEqualByComparingTo("637.69");
        assertThat(a.get("pieces").get(3).get("quantity").asDecimal()).isEqualByComparingTo("2.125");
        assertThat(l.owner.get(ACCOUNT + a.get("id").asString()).ok().body().get("charged").asDecimal()).isEqualByComparingTo("637.69");
    }

    @Test void aPackageIsUsedOnceAndExpires() throws Exception {
        var l = new LaundryDesk(signUp("Prepaid shirts"));
        var pack = l.sell(2, l.today);
        var other = signIn(l.owner.email);
        assertThat(race(() -> l.owner.post(API + ORDER, l.take(List.of(l.line(2, "prepaidId", pack)))), () -> other.post(API + ORDER, l.take(List.of(l.line(2, "prepaidId", pack)))))).containsExactlyInAnyOrder(200, 422);
        assertThat(l.values("laundry.prepaid", pack).get("remaining").asInt()).isZero();
        var expired = l.sell(1, l.today);
        try (var ignored = Today.pretend(l.today.plusDays(1))) {
            l.owner.post(API + ORDER, l.take(List.of(l.line(1, "prepaidId", expired)))).is(422);
        }
        assertThat(l.values("laundry.prepaid", expired).get("remaining").asInt()).isEqualTo(1);
        var p = l.values("laundry.prepaid", pack);
        assertThat(l.values("accounting.invoice", p.get("invoiceId").asString()).get("total").asDecimal()).isEqualByComparingTo("160");
        assertThat(l.values("accounting.receipt", p.get("paymentId").asString()).get("unused").asDecimal()).isZero();
    }

    @Test void openDaysCarryAcrossTheMonthAndCapacityHasOneWinner() throws Exception {
        var l = new LaundryDesk(signUp("Promises"));
        var fri = LocalDate.of(2031, 1, 31);
        l.settings("days", List.of(1, 2, 3, 4, 5), "closed", List.of("2031-02-03"), "piecesADay", 2);
        try (var ignored = Today.pretend(fri)) {
            var other = signIn(l.owner.email);
            var a = l.take(List.of(l.line(2)), "promisedOn", "2031-02-04");
            var b = l.take(List.of(l.line(2)), "promisedOn", "2031-02-04");
            assertThat(race(() -> l.owner.post(API + ORDER, a), () -> other.post(API + ORDER, b))).containsExactlyInAnyOrder(200, 422);
            assertThat(l.take(1).get("promisedOn").asString()).isEqualTo("2031-02-05");
        }
    }

    @Test void aMissingPieceStopsReadinessAndScansCannotSkipAStep() {
        var l = new LaundryDesk(signUp("Tags"));
        var order = l.take(2);
        var id = order.get("id").asString();
        String a = tag(order, 0), b = tag(order, 1);
        var other = signIn(l.owner.email);
        assertThat(race(() -> l.scan(a, "NEXT", 0), () -> other.post(API + "/scan", with("tag", a, "action", "NEXT", "progress", 0)))).containsExactlyInAnyOrder(200, 409);
        l.scan(a, "NEXT", 1).ok();
        l.scan(b, "MISSING", 0, "reason", "Bag opened").ok();
        assertThat(l.order(id).get("missing").get(0).asString()).isEqualTo(b);
        assertThat(l.order(id).get("state").asString()).isEqualTo("WORK");
        l.scan(b, "NEXT", 0).is(409);
        l.scan(b, "FOUND", 0, "reason", "On sorting table").ok();
        l.ready(b);
        assertThat(l.order(id).get("state").asString()).isEqualTo("READY");
        l.scan(a, "REWASH", 2, "reason", "Mark at cuff").ok();
        assertThat(l.order(id).get("state").asString()).isEqualTo("WORK");
        assertThat(l.order(id).get("pieces").get(0).get("progress").asInt()).isZero();
    }

    @Test void handoutNeedsPaymentAndFreesOnlyTheScannedPlace() {
        var l = new LaundryDesk(signUp("Collection"));
        var o = l.take(2);
        var id = o.get("id").asString();
        String a = tag(o, 0), b = tag(o, 1);
        l.ready(a); l.ready(b);
        l.scan(a, "PLACE", 2, "place", "Rail 1").ok();
        l.scan(b, "PLACE", 2, "place", "rail 1").is(422);
        var path = ORDER + "/" + id + "/hand-out";
        l.post(path, "tags", List.of(a)).is(409);
        var payment = with("requestId", UUID.randomUUID(), "accountId", l.cash, "amount", 200, "method", "CASH");
        l.owner.post(ACCOUNT + id + "/payments", payment).ok();
        l.owner.post(ACCOUNT + id + "/payments", payment).ok();
        assertThat(l.order(id).get("paid").asDecimal()).isEqualByComparingTo("200");
        l.post(path, "tags", List.of(a)).ok();
        l.post(path, "tags", List.of(a)).is(409);
        assertThat(l.order(id).get("state").asString()).isEqualTo("PART");
        l.scan(b, "PLACE", 2, "place", "rail 1").ok();
        l.post(path, "all", true).ok();
        assertThat(l.order(id).get("state").asString()).isEqualTo("OUT");
        var invoice = id(l.owner.post(ACCOUNT + id + "/invoice"));
        assertThat(l.values("accounting.invoice", invoice).get("total").asDecimal()).isEqualByComparingTo("200");
    }

    @Test void anOrderTakenByMistakeIsCancelledUntilWorkBegins() {
        var l = new LaundryDesk(signUp("Mistakes"));
        l.settings("piecesADay", 2);
        var pack = l.sell(2, l.today);
        var o = l.owner.post(API + ORDER, l.take(List.of(l.line(1, "prepaidId", pack), l.line(1)))).ok().body();
        var path = API + ORDER + "/" + o.get("id").asString();
        var day = o.get("promisedOn").asString();
        l.owner.post(path + "/cancel", with("reason", " ")).is(422);
        l.owner.post(path + "/cancel", with("reason", "Wrong customer")).ok();
        l.owner.post(path + "/cancel", with("reason", "Again")).is(409);
        assertThat(l.values("laundry.prepaid", pack).get("remaining").asInt()).isEqualTo(2);
        assertThat(l.order(o.get("id").asString()).get("state").asString()).isEqualTo("CANCELLED");
        l.scan(tag(o, 0), "NEXT", 0).is(409);
        // Its place in that day is free again.
        var next = l.take(2);
        assertThat(next.get("promisedOn").asString()).isEqualTo(day);
        l.scan(tag(next, 0), "NEXT", 0).ok();
        l.owner.post(API + ORDER + "/" + next.get("id").asString() + "/cancel", with("reason", "Too late")).is(409);
    }

    @Test void machineChecksRespectTheCareLabelAndRecordActualHeat() {
        var l = new LaundryDesk(signUp("Care labels"));
        var o = l.owner.post(API + ORDER, l.take(List.of(l.line(1, "noTumble", true, "noBleach", true, "noChemicals", List.of("Solvent"), "maxHeat", 40)))).ok().body();
        var tag = tag(o, 0);
        for (var program : List.of(l.program(true, false, 40), l.program(false, true, 40), l.program(false, false, 60)))
            l.post("/loads", "requestId", UUID.randomUUID(), "programId", program, "tags", List.of(tag)).is(422);
        var chemical = Fill.add(l.owner, "laundry.program", with("name", "Solvent wash", "machine", "Washer 2", "heat", 30, "chemical", "solvent"));
        l.post("/loads", "requestId", UUID.randomUUID(), "programId", chemical, "tags", List.of(tag)).is(422);
        var safe = l.program(false, false, 40);
        var load = id(l.post("/loads", "requestId", UUID.randomUUID(), "programId", safe, "tags", List.of(tag)));
        l.scan(tag, "NEXT", 0).is(409);
        l.post("/loads/" + load + "/finish").is(422);
        var actual = l.post("/loads/" + load + "/finish", "checkedHeat", 42).ok().body();
        assertThat(actual.get("alerts").get(0).asString()).isEqualTo(tag);
        assertThat(l.values("laundry.load", load).get("checkedHeat").asInt()).isEqualTo(42);
        assertThat(l.order(o.get("id").asString()).get("pieces").get(0).get("step").asString()).isEqualTo("Check care label");
    }

    @Test void approvedLossPaysOnlyOnce() {
        var l = new LaundryDesk(signUp("Claim payment"));
        var o = l.take(1);
        var tag = tag(o, 0);
        l.scan(tag, "MISSING", 0, "reason", "Bag lost").ok();
        var claim = id(l.post("/claims", "tag", tag, "kind", "LOSS", "reason", "Could not locate bag"));
        l.post("/claims/" + claim + "/decide", "decision", "PAID", "amount", 651, "accountId", l.cash, "reason", "Agreed").is(422);
        var form = with("decision", "PAID", "amount", 650, "accountId", l.cash, "reason", "Agreed");
        var other = signIn(l.owner.email);
        assertThat(race(() -> l.owner.post(API + "/claims/" + claim + "/decide", form), () -> other.post(API + "/claims/" + claim + "/decide", form))).containsExactlyInAnyOrder(200, 409);
        assertThat(everything().sql("SELECT count(*)::int FROM accounting.entry WHERE source_id = ?::uuid").param(claim).query(Integer.class).single()).isEqualTo(1);
        assertThat(l.values("laundry.claim", claim).get("award").asDecimal()).isEqualByComparingTo("650");
        assertThat(l.order(o.get("id").asString()).get("state").asString()).isEqualTo("OUT");
    }

    @Test void theDriverCannotDecideClaimsAndOrdersBelongToOneCompany() {
        var l = new LaundryDesk(signUp("First laundry"));
        var o = l.take(1);
        var tag = tag(o, 0);
        var claim = id(l.post("/claims", "tag", tag, "kind", "DAMAGE", "reason", "Split seam"));
        l.owner.post("/api/roles", with("name", "Laundry driver", "permissions", Map.of("laundry.round.drive", "ALL", "laundry.round.view", "ALL", "laundry.stop.view", "ALL"))).ok();
        var driver = addMember(l.owner, "Laundry driver");
        driver.post(API + "/claims/" + claim + "/decide", with("decision", "DECLINED", "reason", "No")).is(403);
        driver.post(API + ORDER, l.take(List.of(l.line(1)))).is(403);
        var other = signUp("Second laundry");
        other.get(API + ORDER + "/" + o.get("id").asString()).is(404);
        other.post(API + "/scan", with("tag", tag, "action", "NEXT", "progress", 0)).is(422);
    }

    @Test void publicLinksKeepDetailsPrivateAndLastWindowCannotBeDoubleBooked() {
        var l = new LaundryDesk(signUp("Public laundry"));
        var guest = new Browser();
        var order = l.take(1, "note", "Private note");
        var page = order.get("address").asString().replaceFirst("^https?://[^/]+/laundry-order/([^/]+)/", "/api/open/laundry/$1/order/");
        var seen = guest.get(page).ok().body();
        assertThat(seen.get("pieces").asInt()).isEqualTo(1);
        assertThat(seen.toString()).doesNotContain("Private note", l.email, "Ada Stone", tag(order, 0));
        guest.get(page.substring(0, page.lastIndexOf('/') + 1) + UUID.randomUUID()).is(404);
        guest.post(page + "/pay").is(409);
        var day = l.today.plusDays(1);
        var w = l.window(day, 1);
        var open = l.booking();
        assertThat(guest.get(open + "?from=" + day).ok().body().get("windows").get(0).get("free").asInt()).isEqualTo(1);
        var another = new Browser();
        assertThat(race(() -> guest.post(open, l.visit(w, day)), () -> another.post(open, l.visit(w, day)))).containsExactlyInAnyOrder(200, 422);
        assertThat(guest.get(open + "?from=" + day).ok().body().get("windows")).isEmpty();
        l.settings("bookingOpen", false);
        guest.get(open).is(404);
    }

    @Test void monthlyLinenBillUsesSnapshotsAndDoesNotIncludeNextMonth() {
        var l = new LaundryDesk(signUp("Hotel linen"));
        var c = l.contract();
        var first = l.today.withDayOfMonth(1);
        var last = first.minusDays(1);
        l.count(c, last, 10, 12, 2).ok();
        l.count(c, first, 8, 9, 1).ok();
        l.count(c, first, 1, 1, 0).is(422);
        var path = "/linen/" + c + "/bill";
        var bill = id(l.post(path, "month", last.withDayOfMonth(1)));
        assertThat(id(l.post(path, "month", last.withDayOfMonth(1)))).isEqualTo(bill);
        assertThat(l.values("accounting.invoice", bill).get("total").asDecimal()).isEqualByComparingTo("720");
        l.post(path, "month", first).is(422);
        JsonNode summary = l.owner.get(API + "/linen/" + c).ok().body();
        assertThat(summary.get("stock").asDecimal()).isEqualByComparingTo("40");
        assertThat(summary.get("bills")).hasSize(1);
    }

    @Test void readyAndCollectionReminderEachSendOneMessage() throws Exception {
        var l = new LaundryDesk(signUp("Laundry letters"));
        var order = l.take(1);
        var tag = tag(order, 0);
        l.ready(tag);
        l.scan(tag, "REWASH", 2, "reason", "Missed stain").ok();
        l.ready(tag);
        assertThat(letters(l.email, "Your laundry is ready")).isEqualTo(1);
        try (var ignored = Today.pretend(l.today.plusDays(4))) {
            l.owner.daily();
            l.owner.daily();
        }
        assertThat(letters(l.email, "Laundry collection reminder")).isEqualTo(1);
    }

    @Test void roundsRequireProofAndCopyWeeklyVisitsOnce() throws Exception {
        var l = new LaundryDesk(signUp("Round stops"));
        var ticket = l.take(1, "accountSale", true);
        l.ready(tag(ticket, 0));
        var round = id(l.post("/rounds", "requestId", UUID.randomUUID(), "day", l.today, "driver", "Nadia"));
        var window = l.window(l.today, 2);
        var pickup = id(l.owner.post(API + "/stops", l.visit(window, l.today, "weekly", true)));
        l.post("/stops/" + pickup + "/assign", "roundId", round).ok();
        l.post("/stops/" + pickup + "/finish", "state", "DONE", "bags", 3).ok();
        assertThat(l.values("laundry.stop", pickup).get("bags").asInt()).isEqualTo(3);

        var drop = id(l.owner.post(API + "/stops", l.visit(null, l.today, "kind", "DELIVER", "ticketId", ticket.get("id").asString())));
        l.post("/stops/" + drop + "/assign", "roundId", round).ok();
        l.post("/stops/" + drop + "/finish", "state", "DONE", "bags", 1).is(422);
        l.post("/stops/" + drop + "/finish", "state", "DONE", "bags", 1, "signature", "Ada Stone").ok();
        assertThat(l.order(ticket.get("id").asString()).get("state").asString()).isEqualTo("OUT");
        assertThat(l.values("laundry.stop", drop).get("signature").asString()).isEqualTo("Ada Stone");
        try (var ignored = Today.pretend(l.today.plusDays(1))) {
            l.owner.daily();
            l.owner.daily();
        }
        assertThat(everything().sql("SELECT on_date FROM laundry.stop WHERE repeat_of = ?::uuid").param(pickup).query(LocalDate.class).list())
                .containsExactly(l.today.plusWeeks(1));
    }

    private static int letters(String to, String subject) {
        return everything().sql("SELECT count(*)::int FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' = ?").param(to).param(subject).query(Integer.class).single();
    }

    private static List<Integer> race(Callable<Answer> one, Callable<Answer> two) {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Answer> a = () -> { start.await(); return one.call(); };
            Callable<Answer> b = () -> { start.await(); return two.call(); };
            var result = pool.invokeAll(List.of(a, b));
            return List.of(result.get(0).get().status(), result.get(1).get().status());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
