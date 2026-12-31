package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.StoreroomsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Today;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class StoreroomsTest extends IntegrationTest {

    @Autowired List<Daily> mornings;
    @Autowired TransactionTemplate transaction;
    @Autowired JobWorker worker;

    private void morning(Browser owner) {
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { transaction.executeWithoutResult(s -> mornings.stream().filter(m -> m.getClass().getName().contains("StoreroomsMorning")).forEach(m -> m.run(day(0)))); }
        worker.runWaiting();
    }
    private static List<String> mails(String to) { return everything().sql("SELECT payload->>'subject' FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? ORDER BY id").param(to).query(String.class).list(); }
    private static String words(String to, String subject) { return everything().sql("SELECT payload->>'text' FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? AND payload->>'subject' LIKE ? ORDER BY id DESC LIMIT 1").param(to).param(subject + "%").query(String.class).single(); }
    /** As if the bills of this contract had been due this many days ago. */
    private static void late(String contract, int days) {
        everything().sql("UPDATE accounting.invoice SET due_on = ?::date WHERE id IN (SELECT l.invoice_id FROM accounting.running_charge l JOIN accounting.running_bill b ON b.id = l.bill_id WHERE b.record_id = ?::uuid AND l.charge_key NOT LIKE 'late:%')").param(day(-days).toString()).param(contract).update();
    }
    private static void same(BigDecimal is, Object wanted) { assertThat(is).isEqualByComparingTo(new BigDecimal(wanted.toString())); }
    private static List<String> keys(JsonNode bill) { return bill.get("charges").valueStream().map(c -> c.get("text").asString()).toList(); }

    @Test
    void aRentalPaysForItsDaysAndIsBilledOnce() {
        var s = new StoreroomsDesk(signUp("Rooms"));
        var from = month(-2).plusDays(9);
        var c = s.rented(s.a, from, "insurance", "BASIC", "goodsValue", 3100, "discount", 50, "discountMonths", 1);
        // The first month by days and at half price, then two whole months, and one percent of the goods for each month.
        var half = part("310", from).divide(new BigDecimal("2"), 2, java.math.RoundingMode.HALF_UP);
        var all = half.add(new BigDecimal("620")).add(part("31", from)).add(new BigDecimal("62"));
        same(s.charged(c), all);
        var one = s.bill(c);
        s.owner.post("/api/storerooms/run").ok();
        worker.runWaiting();
        morning(s.owner);
        same(s.charged(c), all);
        assertThat(keys(s.bill(c))).hasSameSizeAs(keys(one));
        assertThat(everything().sql("SELECT count(*) FROM accounting.invoice WHERE company_id = ?").param(s.owner.companyId()).query(Integer.class).single()).isEqualTo(1);
        s.rent(s.a, day(3)).is(422);
        new Books(s.owner).check();
    }

    @Test
    void everyQuarterIsPaidInAdvance() {
        var s = new StoreroomsDesk(signUp("Quarter"));
        var c = s.rented(s.a, month(0), "months", 3);
        same(s.charged(c), 930);
        // They leave after one month, so two of the three months come back.
        s.act(c, "notice", "until", month(1)).ok();
        same(s.charged(c), 310);
        assertThat(everything().sql("SELECT string_agg(kind, ',' ORDER BY id) FROM accounting.invoice WHERE company_id = ?").param(s.owner.companyId()).query(String.class).single()).contains("CREDIT");
        new Books(s.owner).check();
    }

    @Test
    void theDepositIsKeptApartAndPaysTheLastBill() throws Exception {
        var s = new StoreroomsDesk(signUp("Deposit"));
        var c = s.rented(s.a, month(-1));
        same(number(s.bill(c), "left"), 720);
        s.pay(c, 700).ok();
        // The bill of 620 is paid first, and what is over fills the deposit.
        same(number(s.info(c), "held"), 80);
        same(number(s.bill(c), "left"), 20);
        s.pay(c, 20).ok();
        same(number(s.info(c), "held"), 100);
        s.act(c, "deposit", "accountId", s.account).is(409);
        s.act(c, "finish", "inspection", "Clean").is(409);
        s.act(c, "notice", "until", month(1)).ok();
        var books = new Books(s.owner);
        try (var ignored = Today.pretend(month(1))) {
            morning(s.owner);
            s.act(c, "finish", "inspection", "One dent", "deductions", List.of(with("text", "Dent in the door", "amount", 30))).ok();
            assertThat(s.info(c).get("state").asString()).isEqualTo("ENDED");
            same(number(s.info(c), "held"), 70);
            same(number(s.bill(c), "left"), 0);
            assertThat(s.info(c).get("deposits")).hasSize(3);
            s.act(c, "deposit", "accountId", s.account).ok();
            same(number(s.info(c), "held"), 0);
            s.act(c, "deposit", "accountId", s.account).is(409);
            // The room is free for the next.
            s.rented(s.a, month(1));
        }
        books.check();
        assertThat(keys(s.bill(c))).contains("Dent in the door");
    }

    @Test
    void eachNewMonthIsBilledOnce() throws Exception {
        var s = new StoreroomsDesk(signUp("Months"));
        var c = s.rented(s.a, month(0));
        var goods = s.act(c, "goods", "description", "Files", "quantity", 10, "place", "Rack 1", "monthly", 2, "movement", 0).ok().body().get("id").asString();
        same(s.charged(c), new BigDecimal("310").add(part("20", day(0))));
        var before = s.charged(c);
        try (var ignored = Today.pretend(month(1))) {
            morning(s.owner);
            morning(s.owner);
            same(s.charged(c).subtract(before), 330);
            s.owner.post("/api/storerooms/run").ok();
            worker.runWaiting();
            same(s.charged(c).subtract(before), 330);
        }
        assertThat(goods).isNotEmpty();
        new Books(s.owner).check();
    }

    @Test
    void whoPaysLateIsRemindedAndThenStaysOutside() {
        var s = new StoreroomsDesk(signUp("Late"));
        var c = s.rented(s.a, month(-1));
        var code = s.code(c);
        assertThat(s.knock(code)).isEqualTo("OPEN");
        late(c, 4);
        morning(s.owner);
        morning(s.owner);
        assertThat(mails(s.email)).filteredOn(m -> m.equals("Your storage bill is late")).hasSize(1);
        assertThat(s.knock(code)).isEqualTo("OPEN");
        s.act(c, "debt", "step", "LIEN", "on", day(0), "proof", "Letter").is(409);
        late(c, 29);
        morning(s.owner);
        assertThat(s.knock(code)).isEqualTo("BLOCKED");
        assertThat(mails(s.email)).contains("Your storage access is blocked", "Last warning about your storage");
        assertThat(keys(s.bill(c))).filteredOn(t -> t.startsWith("Late fee")).hasSize(1);
        morning(s.owner);
        assertThat(keys(s.bill(c))).filteredOn(t -> t.startsWith("Late fee")).hasSize(1);
        assertThat(s.owner.get("/api/storerooms/desk").ok().body().get("late").get(0).get("step").asString()).isEqualTo("WARNING");
        // Paying opens the gate, and nobody has to do anything.
        s.pay(c, number(s.bill(c), "left")).ok();
        assertThat(s.knock(code)).isEqualTo("OPEN");
    }

    @Test
    void clearingARoomNeedsEveryStepAndAProof() {
        var s = new StoreroomsDesk(signUp("Clear"));
        var c = s.rented(s.a, month(-1));
        late(c, 40);
        morning(s.owner);
        s.act(c, "debt", "step", "CLEAR", "on", day(0), "proof", "Letter").is(409);
        s.act(c, "debt", "step", "LIEN", "on", day(0), "proof", " ").is(422);
        s.act(c, "debt", "step", "LIEN", "on", day(0), "proof", "Registered letter 12").ok();
        s.act(c, "debt", "step", "CLEAR", "on", day(0), "proof", "Notice in the paper").ok();
        assertThat(s.info(c).get("stays").get(0).get("until").asString()).isEqualTo(day(0).toString());
        assertThat(s.info(c).get("steps")).hasSize(5);
    }

    @Test
    void theGateBelievesOnlySignedAndFreshQuestions() {
        var s = new StoreroomsDesk(signUp("Gate"));
        var c = s.rented(s.a, day(0), "secondName", "Sam", "secondEmail", newEmail());
        var code = s.code(c);
        var asked = s.question(code, 0);
        s.gate(asked).ok();
        s.gate(asked).is(409);
        s.gate(s.question(code, 900)).is(403);
        var changed = s.question(code, 0);
        changed.put("code", "00000000");
        s.gate(changed).is(403);
        assertThat(s.knock("123")).isEqualTo("UNKNOWN");
        s.act(c, "code", "person", "RENTER").ok();
        assertThat(s.knock(code)).isEqualTo("ENDED");
        assertThat(s.info(c).get("passes")).hasSize(2);
        assertThat(s.info(c).get("visits").size()).isGreaterThanOrEqualTo(2);
        var before = s.question(code, 0);
        s.owner.post("/api/storerooms/houses/" + s.house + "/gate").ok();
        s.gate(before).is(403);
        // Another company's gate does not know this house.
        var other = signUp("Other gate");
        new Browser().post("/api/open/storerooms/" + other.companyId() + "/gate/" + s.house, s.question(code, 0)).is(403);
        var later = s.rented(s.b, day(5));
        assertThat(s.knock(s.code(later))).isEqualTo("ENDED");
    }

    @Test
    void aVisitorRentsAndConfirmsByMail() {
        var s = new StoreroomsDesk(signUp("Online"));
        var guest = new Browser();
        assertThat(guest.get(s.open()).ok().body().get("houses")).hasSize(1);
        assertThat(guest.get(s.open() + "/rooms?house=" + s.house + "&from=" + day(0)).ok().body().get(0).get("free").asInt()).isEqualTo(2);
        var bea = newEmail();
        var asks = s.asks(s.a, bea);
        guest.post(s.open() + "/rent", with("roomId", s.a, "email", bea, "name", "Bea", "startsOn", day(0), "terms", "Old terms", "signature", "Bea", "agreed", true, "requestKey", UUID.randomUUID())).is(409);
        assertThat(guest.post(s.open() + "/rent", asks).ok().body().get("state").asString()).isEqualTo("HELD");
        // The same form sent twice is one reservation, and the room is gone for others.
        assertThat(guest.post(s.open() + "/rent", asks).ok().body().get("state").asString()).isEqualTo("HELD");
        new Browser().post(s.open() + "/rent", s.asks(s.a, newEmail())).is(422);
        var key = words(bea, "Your storage reservation").replaceAll("(?s).*confirm=([0-9a-f-]{36}).*", "$1");
        assertThat(asks.get("requestKey").toString()).isNotEqualTo(key);
        guest.post(s.open() + "/confirm/" + asks.get("requestKey")).is(404);
        var page = guest.post(s.open() + "/confirm/" + key).ok().body().get("page").asString();
        guest.post(s.open() + "/confirm/" + key).ok();
        var mine = guest.get(s.open() + "/mine/" + page.replaceAll(".*/", "")).ok().body();
        assertThat(mine.get("code").asString()).hasSize(8);
        same(number(mine, "toPay"), part("310", day(0)).add(new BigDecimal("100")));
        assertThat(mine.get("bills")).hasSize(1);
        new Browser().get(s.open() + "/mine/" + UUID.randomUUID()).is(404);
    }

    @Test
    void aReservationThatNobodyConfirmsEndsByItself() {
        var s = new StoreroomsDesk(signUp("Expired"));
        var bea = newEmail();
        new Browser().post(s.open() + "/rent", s.asks(s.a, bea)).ok();
        var key = words(bea, "Your storage reservation").replaceAll("(?s).*confirm=([0-9a-f-]{36}).*", "$1");
        everything().sql("UPDATE storerooms.contract SET expires_at = now() - interval '1 minute' WHERE company_id = ?").param(s.owner.companyId()).update();
        new Browser().post(s.open() + "/confirm/" + key).is(409);
        morning(s.owner);
        s.rented(s.a, day(0));
    }

    @Test
    void payingOnlineTakesTheRoomAndTheDeposit() {
        var s = new StoreroomsDesk(signUp("Paid online"), "payOnline", true);
        s.owner.post("/api/connections", Map.of("connector", "fake-payment", "settings", Map.of("account", "a", "key", "k"))).ok();
        var guest = new Browser();
        var asks = s.asks(s.a, newEmail());
        var made = guest.post(s.open() + "/rent", asks).ok().body();
        same(number(made, "first"), part("310", day(0)).add(new BigDecimal("100")));
        var url = guest.post(s.open() + made.get("pay").asString()).ok().body().get("url").asString();
        assertThat(guest.download("GET", java.net.URI.create(url).getPath(), null).headers().firstValue("Location").orElseThrow()).contains("rented=");
        var rented = guest.get(s.open() + "/rent/" + asks.get("requestKey")).ok().body();
        assertThat(rented.get("state").asString()).isEqualTo("ACTIVE");
        var mine = guest.get(s.open() + "/mine/" + rented.get("page").asString().replaceAll(".*/", "")).ok().body();
        same(number(mine, "toPay"), 0);
        same(number(mine, "held"), 100);
        same(number(mine.get("bills").get(0), "open"), 0);
        new Books(s.owner).check();
    }

    @Test
    void aRenterLooksAfterTheirOwnRental() {
        var s = new StoreroomsDesk(signUp("Own page"), "noticeDays", 14);
        var c = s.rented(s.a, day(0));
        var mine = s.open() + "/mine/" + s.info(c).get("page").asString().replaceAll(".*/", "");
        var ada = new Browser();
        ada.post(mine + "/notice", with("until", day(13))).is(422);
        ada.post(mine + "/notice", with("until", day(14))).ok();
        assertThat(ada.get(mine).ok().body().get("end").asString()).isEqualTo(day(14).toString());
        ada.post(mine + "/second", with("name", "Sam", "email", "not an address")).is(422);
        ada.post(mine + "/second", with("name", "Sam", "email", newEmail())).ok();
        assertThat(s.info(c).get("passes")).hasSize(2);
        ada.post(mine + "/second", with("name", "", "email", "")).ok();
        assertThat(s.info(c).get("passes")).hasSize(1);
        var goods = s.act(c, "goods", "description", "Files", "quantity", 5, "place", "Rack 1", "monthly", 0, "movement", 2).ok().body().get("id").asString();
        ada.post(mine + "/goods/" + goods, with("quantity", 6, "kind", "RETURN")).is(422);
        ada.post(mine + "/goods/" + goods, with("quantity", 4, "kind", "DESTROY")).ok();
        ada.post(mine + "/goods/" + goods, with("quantity", 2, "kind", "RETURN")).is(422);
        var before = s.charged(c);
        var order = ada.get(mine).ok().body().get("orders").get(0).get("id").asString();
        s.owner.post("/api/storerooms/orders/" + order + "/done").ok();
        s.owner.post("/api/storerooms/orders/" + order + "/done").is(409);
        same(s.charged(c).subtract(before), 8);
        assertThat(ada.get(mine).ok().body().get("orders").get(0).get("certificate").asString()).contains("4 boxes").contains("destroyed");
        // Somebody else's boxes are not theirs to order.
        var other = s.rented(s.b, day(0), "contactId", s.person("Eve", newEmail()));
        var eve = s.open() + "/mine/" + s.info(other).get("page").asString().replaceAll(".*/", "");
        ada.post(eve + "/goods/" + goods, with("quantity", 1, "kind", "RETURN")).is(404);
    }

    @Test
    void aMoveAndANewPriceCountFromTheirDay() {
        var s = new StoreroomsDesk(signUp("Moves"));
        var big = s.room("C", 620, 3);
        var c = s.rented(s.a, month(-1));
        s.act(c, "move", "roomId", big, "day", month(0)).ok();
        same(s.charged(c), 930);
        s.act(c, "rise", "day", day(9), "price", 700).is(422);
        s.act(c, "rise", "day", day(10), "price", 700).ok();
        s.act(c, "rise", "day", day(10), "price", 800).is(409);
        assertThat(words(s.email, "A change to your storage price")).contains("700");
        var plan = s.owner.get("/api/storerooms/plan").ok().body().get("rooms");
        assertThat(plan.get(0).get("state").asString()).isEqualTo("FREE");
        assertThat(plan.get(2).get("customer").asString()).isEqualTo("Ada");
        // A caretaker sees that the room is taken, and not by whom.
        s.owner.post("/api/roles", with("name", "Keeper", "permissions", with("storerooms.room.view", "ALL"))).ok();
        var seen = addMember(s.owner, "Keeper").get("/api/storerooms/plan").ok().body().get("rooms").get(2);
        assertThat(seen.get("state")).isEqualTo(plan.get(2).get("state"));
        assertThat(seen.get("customer").isNull()).isTrue();
        assertThat(seen.get("contract").isNull()).isTrue();
    }

    @Test
    void theFirstWhoWaitsHearsAboutAFreeRoom() {
        var s = new StoreroomsDesk(signUp("Waiting rooms"));
        String one = newEmail(), two = newEmail(), three = newEmail();
        for (var email : List.of(one, two, three)) new Browser().post(s.open() + "/waiting", with("houseId", s.house, "size", "SMALL", "name", "Waits", "email", email)).is(204);
        s.rented(s.a, day(0));
        morning(s.owner);
        morning(s.owner);
        assertThat(mails(one)).containsExactly("A room is free");
        assertThat(mails(two)).isEmpty();
        everything().sql("UPDATE storerooms.waiting SET offered_at = now() - interval '3 days' WHERE email = ?").param(one).update();
        morning(s.owner);
        assertThat(mails(two)).containsExactly("A room is free");
        assertThat(mails(three)).isEmpty();
    }

    @Test
    void roundsOwnContractsAndOtherCompanies() {
        var s = new StoreroomsDesk(signUp("Rounds"));
        var c = s.rented(s.a, day(0));
        assertThat(s.owner.post("/api/storerooms/rounds", with("floorId", s.floor, "name", "Locks", "dueOn", day(0))).ok().body().get("rooms").asInt()).isEqualTo(2);
        var task = s.owner.get("/api/storerooms/desk").ok().body().get("tasks").get(0).get("id").asString();
        s.owner.post("/api/storerooms/rounds/" + task + "/done", with("note", "All closed")).ok();
        s.owner.post("/api/storerooms/rounds/" + task + "/done", with("note", "")).is(409);
        assertThat(s.owner.get("/api/storerooms/desk").ok().body().get("tasks")).hasSize(1);
        var other = signUp("Next door");
        other.get("/api/storerooms/contracts/" + c).is(404);
        other.post("/api/storerooms/contracts/" + c + "/notice", with("until", day(30))).is(404);
        for (var report : List.of("occupied?on=" + day(0), "rent_roll?on=" + day(0), "late", "moves?from=" + day(-9) + "&to=" + day(0), "stays?from=" + day(-9) + "&to=" + day(0), "kept"))
            assertThat(s.owner.get("/api/reports/storerooms." + report).ok().body().get("result").get("problem").isNull()).as(report).isTrue();
    }
}
