package com.modulyard;

import static com.modulyard.RentalDesk.with;
import static com.modulyard.RepairsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RepairsTest extends IntegrationTest {

    private static int mails(String to, String subject) { return everything().sql("SELECT count(*)::int FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE ?").param(to).param(subject + "%").query(Integer.class).single(); }

    @Test
    void theCounterTakesAThingInWithEverythingThatMatters() {
        var r = new RepairsDesk(signUp("Counter"));
        r.tryTake("problem", " ").is(422);
        r.tryTake().is(422);
        var job = r.take("111", "code", "2580", "things", List.of("Charger"), "checks", List.of(look("Touch", "BAD")), "signature", RentalDesk.PNG, "most", 50, "shelf", "A1");
        var v = r.values(JOB, job);
        assertThat(v.get("number").asString()).startsWith("JOB");
        assertThat(v.get("state").asString()).isEqualTo("RECEIVED");
        assertThat(v.get("total").asDecimal()).as("work and screen").isEqualByComparingTo("100");
        assertThat(texts(v.get("checks"), "text")).containsExactly("Touch", "Calls");
        assertThat(v.get("checks").get(0).get("before").asString()).isEqualTo("BAD");
        assertThat(v.toString()).as("the code is on no list and in no history").doesNotContain("2580");
        assertThat(r.owner.get("/api/records/" + JOB + "/" + job + "/history").body().toString()).doesNotContain("2580");
        var about = r.about(job);
        assertThat(about.get("code").asString()).isEqualTo("2580");
        assertThat(about.get("needsYes").asBoolean()).isTrue();
        assertThat(texts(about.get("photos"), "moment")).containsExactly("SIGNED_IN");
        assertThat(mails(r.email, "We have your repair")).isEqualTo(1);

        // The same phone is here once, and its number belongs to one person.
        var device = v.get("deviceId").asString();
        assertThat(r.tryTake("deviceId", device).is(422).body().toString()).contains("This is here already");
        var ben = Fill.add(r.owner, "contacts.contact", with("name", "Ben", "kind", "PERSON", "customer", true));
        assertThat(r.owner.post("/api/records/" + DEVICE, with("contactId", ben, "kindId", r.phone, "serial", "111")).is(422).body().toString()).contains("We know this number already");
        var found = r.owner.get("/api/repairs/find?q=111").ok().body();
        assertThat(found.get(0).get("name").asString()).isEqualTo("Ada");
        assertThat(found.get(0).get("devices").get(0).get("jobNumber").asString()).isEqualTo(v.get("number").asString());
        assertThat(r.owner.get("/api/repairs/find?q=1711223").ok().body()).hasSize(1);

        var other = addMember(r.owner, "Staff");
        other.post("/api/repairs/jobs", with("contactId", r.ada, "deviceId", device, "problem", "x")).is(403);
        assertThat(r.owner.get("/api/repairs/board").ok().body().get("cards")).hasSize(1);
        assertThat(r.owner.get("/api/repairs/start").ok().body().get("faults")).hasSize(2);
    }

    @Test
    void nothingIsRepairedForMoreThanTheCustomerAgreedTo() {
        var r = new RepairsDesk(signUp("Prices"));
        var job = r.take("111");
        assertThat(r.post(job, "move", "to", "WORKING").is(409).body().toString()).contains("not agreed");
        r.post(job, "ready", "outcome", "FIXED").is(409);
        r.post(job, "parts").is(409);
        r.post(job, "faults", "faults", List.of(r.cleaning), "optional", true).ok();
        r.act(JOB, job, "quote").ok();
        assertThat(r.state(job)).isEqualTo("QUOTED");
        assertThat(mails(r.email, "The price for your Nova X12")).isEqualTo(1);

        var phone = new Browser();
        var page = r.page(job);
        var seen = phone.get(page).ok().body();
        assertThat(seen.get("asks").asBoolean()).isTrue();
        assertThat(seen.get("total").asString()).contains("100");
        assertThat(seen.toString()).doesNotContain("userId").doesNotContain(r.email);
        var extra = seen.get("lines").valueStream().filter(l -> l.get("optional").asBoolean()).findFirst().orElseThrow().get("id").asString();
        phone.post(page + "/pay").is(409);
        phone.post(page + "/yes", with("extras", List.of(extra), "name", "", "agreed", true)).is(422);
        phone.post(page + "/yes", with("extras", List.of(extra), "name", "Ada Berg", "agreed", true)).ok();
        phone.post(page + "/yes", with("extras", List.of(), "name", "Ada Berg", "agreed", true)).is(409);
        var v = r.values(JOB, job);
        assertThat(v.get("state").asString()).isEqualTo("AGREED");
        assertThat(v.get("agreed").asDecimal()).isEqualByComparingTo("120");
        assertThat(v.get("answeredBy").asString()).isEqualTo("Ada Berg");
        r.post(job, "move", "to", "WORKING").ok();

        // More work than was agreed to needs another yes.
        r.post(job, "faults", "faults", List.of(r.cleaning), "optional", false).ok();
        r.post(job, "ready", "outcome", "FIXED").is(409);
        assertThat(r.about(job).get("needsYes").asBoolean()).isTrue();
        r.post(job, "yes", "by", "Ada on the phone", "extras", List.of(extra)).ok();
        r.post(job, "ready", "outcome", "FIXED").ok();
        assertThat(r.charged(job)).isEqualByComparingTo("140");
        assertThat(r.values(JOB, job).get("lines").valueStream().filter(l -> !l.get("faultId").isNull())).as("known where each line comes from, for reports and warranty").hasSize(4);

        // Up to a price the customer named, nobody has to ask.
        var small = r.take("222", "most", 100);
        r.post(small, "move", "to", "WORKING").ok();
        r.post(small, "ready", "outcome", "FIXED").ok();
    }

    @Test
    void aNoCostsTheFeeForLooking() {
        var r = new RepairsDesk(signUp("No"));
        var job = r.take("111");
        r.act(JOB, job, "quote").ok();
        new Browser().post(r.page(job) + "/no", with("name", "Ada", "why", "Too much")).ok();
        var v = r.values(JOB, job);
        assertThat(v.get("state").asString()).isEqualTo("READY");
        assertThat(v.get("outcome").asString()).isEqualTo("DECLINED");
        assertThat(r.charged(job)).isEqualByComparingTo("15");
        assertThat(r.about(job).get("unseen").asInt()).isEqualTo(1);
        assertThat(mails(r.email, "Please collect your")).isEqualTo(1);
        r.act(JOB, job, "reopen").ok();
        assertThat(r.charged(job)).isZero();

        // An old price cannot be agreed to.
        r.act(JOB, job, "quote").ok();
        everything().sql("UPDATE repairs.job SET quote_until = current_date - 2 WHERE id = ?::uuid").param(job).update();
        assertThat(new Browser().post(r.page(job) + "/yes", with("name", "Ada", "agreed", true)).is(409).body().toString()).contains("too old");
    }

    @Test
    void partsLeaveTheStockAndComeBack() {
        var r = new RepairsDesk(signUp("Parts"));
        var job = r.take("111");
        r.post(job, "yes", "by", "Ada").ok();
        assertThat(r.post(job, "parts").ok().body().get("complete").asBoolean()).isTrue();
        assertThat(r.onHand()).isEqualByComparingTo("4");
        r.post(job, "parts").ok();
        assertThat(r.onHand()).as("taken once").isEqualByComparingTo("4");
        var part = r.about(job).get("parts").get(0);
        assertThat(part.get("taken").asDecimal()).isEqualByComparingTo("1");

        // The customer gets six, and only four are left.
        var lines = List.of(with("kind", "PART", "text", "Screen", "itemId", r.screen, "quantity", 6, "price", 0));
        r.change(JOB, job, "lines", lines);
        assertThat(r.post(job, "parts").ok().body().get("complete").asBoolean()).isFalse();
        assertThat(r.onHand()).isZero();
        assertThat(r.post(job, "ready", "outcome", "FIXED").is(409).body().toString()).contains("Not enough in stock");
        r.post(job, "move", "to", "PARTS").ok();
        var missing = r.owner.get("/api/repairs/parts").ok().body();
        assertThat(missing.get(0).get("needed").asDecimal()).isEqualByComparingTo("1");
        assertThat(missing.get(0).get("jobs")).hasSize(1);
        r.stock.receive(Stockroom.line(r.screen, 3));
        assertThat(everything().sql("SELECT count(*)::int FROM platform.notification WHERE record_id = ?::uuid AND text LIKE 'The parts for%'").param(job).query(Integer.class).single()).as("nobody has it, so nobody is told").isZero();
        assertThat(r.owner.get("/api/repairs/parts").ok().body()).isEmpty();
        r.post(job, "ready", "outcome", "FIXED").ok();
        assertThat(r.onHand()).isEqualByComparingTo("2");

        // Declined: everything goes back on the shelf.
        r.act(JOB, job, "reopen").ok();
        r.post(job, "no", "by", "Ada", "why", null).ok();
        assertThat(r.onHand()).isEqualByComparingTo("8");
    }

    @Test
    void aPartWithASerialNumberIsTheOneThatLeaves() {
        var r = new RepairsDesk(signUp("Serials"));
        var board = r.stock.item("Main board", 80);
        r.stock.rule(board, "SERIAL");
        r.stock.receive(Stockroom.line(board, 2, "lots", List.of("B1", "B2")));
        var job = r.take("111", "faults", List.of(), "things", List.of("Charger", "Case"));
        r.change(JOB, job, "lines", List.of(with("kind", "PART", "text", "Main board", "itemId", board, "quantity", 1, "price", 120, "lots", List.of("B2"))));
        r.post(job, "yes", "by", "Ada").ok();
        r.post(job, "parts").ok();
        assertThat(everything().sql("SELECT lots::text FROM repairs.taken WHERE job_id = ?::uuid").param(job).query(String.class).single()).isEqualTo("{B2}");
        assertThat(texts(new Browser().get(r.page(job)).ok().body().get("lines"), "text")).containsExactly("Main board");
        assertThat(new Browser().get(r.page(job)).ok().body().get("things")).hasSize(2);
        r.post(job, "no", "by", "Ada").ok();
        assertThat(everything().sql("SELECT sum(quantity) FROM repairs.taken WHERE job_id = ?::uuid").param(job).query(java.math.BigDecimal.class).single()).isZero();
    }

    @Test
    void itIsPaidGivenBackAndUnderWarranty() {
        var r = new RepairsDesk(signUp("Back"));
        var job = r.take("111", "code", "2580");
        r.post(job, "yes", "by", "Ada").ok();
        r.post(job, "ready", "outcome", "FIXED").ok();
        assertThat(mails(r.email, "Your Nova X12 is ready")).isEqualTo(1);
        var waiting = r.owner.get("/api/repairs/waiting").ok().body();
        assertThat(waiting.get(0).get("left").asDecimal()).isEqualByComparingTo("100");
        r.owner.post("/api/repairs/jobs/" + job + "/remind").ok();
        assertThat(mails(r.email, "Please collect your")).isEqualTo(1);
        assertThat(r.post(job, "return", "to", "Ada", "invoice", false).is(409).body().toString()).contains("to pay first");
        r.pay(job, 100).ok();
        var invoice = r.post(job, "return", "to", "Ada", "invoice", true, "serviced", true, "signature", RentalDesk.PNG).ok().body().get("invoice").asString();
        assertThat(r.values("accounting.invoice", invoice).get("total").asDecimal()).isEqualByComparingTo("100");
        var v = r.values(JOB, job);
        assertThat(v.get("state").asString()).isEqualTo("RETURNED");
        assertThat(v.get("warrantyUntil").asString()).as("180 days, from the price list").isEqualTo(day(180).toString());
        assertThat(r.about(job).get("code").isNull()).as("the code is forgotten").isTrue();
        assertThat(r.values(DEVICE, v.get("deviceId").asString()).get("serviceOn").asString()).isEqualTo(day(0).plusMonths(6).toString());

        var phone = new Browser();
        phone.post(r.page(job) + "/stars", with("stars", 6)).is(422);
        phone.post(r.page(job) + "/stars", with("stars", 5, "text", "Quick")).ok();
        assertThat(r.values(JOB, job).get("stars").asInt()).isEqualTo(5);

        // It comes back within the warranty: the customer pays nothing.
        var again = r.post(job, "again", "problem", "Green line").ok().body().get("id").asString();
        assertThat(r.values(JOB, again).get("warranty").asString()).isEqualTo("OURS");
        r.post(again, "faults", "faults", List.of(r.newScreen), "optional", false).ok();
        assertThat(r.values(JOB, again).get("total").asDecimal()).isZero();
        assertThat(r.values(JOB, again).get("worth").asDecimal()).isEqualByComparingTo("100");
        assertThat(r.about(again).get("earlier").get(0).get("id").asString()).isEqualTo(job);
        r.post(again, "ready", "outcome", "FIXED").ok();
        assertThat(r.charged(again)).isZero();
        assertThat(r.owner.get("/api/reports/repairs.back?from=" + day(-1) + "&to=" + day(1)).ok().body().toString()).contains("Green line");
        r.post(again, "keep").ok();
        assertThat(r.values(JOB, again).get("outcome").asString()).isEqualTo("KEPT");
    }

    @Test
    void theClockAndTheTestsBelongToTheBench() {
        var r = new RepairsDesk(signUp("Bench"));
        var one = r.take("111");
        var two = r.take("222", "most", 500);
        r.post(one, "start").ok();
        assertThat(r.state(one)).isEqualTo("CHECKING");
        assertThat(r.values(JOB, one).get("technicianId").asString()).isEqualTo(r.me);
        r.post(two, "start").ok();
        assertThat(r.about(one).get("clocks")).as("one clock for each person").isEmpty();
        assertThat(r.about(two).get("clocks")).hasSize(1);
        assertThat(r.owner.post("/api/records/" + WORK, with("jobId", one)).is(422).body().toString()).contains("Another clock");
        Fill.add(r.owner, WORK, with("jobId", one, "minutes", 30, "text", "Copied the data"));
        assertThat(r.about(one).get("minutes").asInt()).isGreaterThanOrEqualTo(30);
        r.owner.post("/api/repairs/jobs/" + two + "/tests", List.of(with("text", "Calls", "after", "GOOD"))).ok();
        assertThat(r.values(JOB, two).get("checks").get(1).get("after").asString()).isEqualTo("GOOD");
        r.post(two, "ready", "outcome", "FIXED").ok();
        assertThat(r.about(two).get("clocks")).as("ready stops the clock").isEmpty();
        assertThat(r.owner.put("/api/records/" + JOB + "/" + two, with("version", r.owner.get("/api/records/" + JOB + "/" + two).ok().body().get("record").get("version").asInt(), "values", with("problem", "Else"))).is(422).body().toString()).contains("It is ready");
    }

    @Test
    void customersAskFindAndWriteOnThePage() {
        var r = new RepairsDesk(signUp("Page"));
        var url = "/api/open/repairs/" + r.owner.companyId();
        var phone = new Browser();
        var shop = phone.get(url).ok().body();
        assertThat(texts(shop.get("prices"), "name")).containsExactlyInAnyOrder("New screen", "Cleaning");
        assertThat(shop.get("prices").toString()).as("work and parts together").contains("100");
        var to = newEmail();
        var ask = with("kindId", r.phone, "brand", "Nova", "model", "X12", "serial", "777", "faults", List.of(r.newScreen), "problem", "", "name", "Zoe", "email", to, "phone", "0170 5551234", "agreed", true);
        ask.put("agreed", false);
        phone.post(url + "/ask", ask).is(422);
        ask.put("agreed", true);
        var asked = phone.post(url + "/ask", ask).ok().body();
        assertThat(mails(to, "We got your request")).isEqualTo(1);
        ask.put("website", "spam");
        assertThat(phone.post(url + "/ask", ask).ok().body().get("address").isNull()).isTrue();
        var board = r.owner.get("/api/repairs/board").ok().body().get("cards");
        assertThat(board).hasSize(1);
        var job = board.get(0).get("id").asString();
        assertThat(r.state(job)).isEqualTo("BOOKED");

        phone.post(url + "/find", with("number", asked.get("number").asString(), "contact", "wrong@example.com")).is(422);
        assertThat(phone.post(url + "/find", with("number", asked.get("number").asString(), "contact", to)).ok().body().get("address").asString()).isEqualTo(asked.get("address").asString());
        phone.post(url + "/find", with("number", asked.get("number").asString().toLowerCase(), "contact", "+880 170 555 1234")).ok();
        var page = r.page(job);
        phone.post(page + "/say", with("text", "Can I bring it at nine?")).ok();
        phone.upload(page + "/photos", "glass.png", Base64.getDecoder().decode(RentalDesk.PNG)).ok();
        phone.upload(page + "/photos", "notes.txt", "x".getBytes()).is(422);
        assertThat(r.about(job).get("unseen").asInt()).isEqualTo(2);
        r.post(job, "say", "text", "Yes, please", "open", true).ok();
        r.post(job, "say", "text", "Seems in a hurry", "open", false).ok();
        assertThat(r.about(job).get("unseen").asInt()).isZero();
        var seen = phone.get(page).ok().body();
        assertThat(seen.toString()).contains("Yes, please").doesNotContain("Seems in a hurry");
        phone.get(page + "/photo/" + seen.get("photos").get(0).get("id").asString()).ok();
        r.act(JOB, job, "arrive").ok();
        assertThat(r.state(job)).isEqualTo("RECEIVED");

        // A photo of ours is shown only when we say so, and a new address closes the old one.
        var file = r.owner.upload("/api/files/of/" + JOB + "/" + job, "inside.png", Base64.getDecoder().decode(RentalDesk.PNG)).ok().body().get("id").asString();
        r.post(job, "photos", "file", file, "moment", "BEFORE", "open", false).ok();
        assertThat(phone.get(page).ok().body().get("photos")).hasSize(1);
        var hidden = r.about(job).get("photos").valueStream().filter(p -> !p.get("open").asBoolean()).findFirst().orElseThrow().get("id").asString();
        phone.get(page + "/photo/" + hidden).is(404);
        r.owner.put("/api/repairs/jobs/" + job + "/photos/" + hidden, with("open", true)).ok();
        phone.get(page + "/photo/" + hidden).ok();
        r.post(job, "new-page").ok();
        phone.get(page).is(404);
        r.settings("pageOpen", false, "trackOpen", false);
        phone.get(url).is(404);
        phone.get(url.replace(r.owner.companyId().toString(), UUID.randomUUID().toString())).is(404);
    }

    @Test
    void thingsWeLendComeBackFirst() {
        var r = new RepairsDesk(signUp("Loans"));
        var job = r.take("111");
        var loaner = Fill.add(r.owner, LOANER, with("name", "Loan phone", "kindId", r.phone));
        var loan = Fill.add(r.owner, LOAN, with("loanerId", loaner, "jobId", job, "dueOn", day(3)));
        assertThat(r.about(job).get("loan").get("name").asString()).isEqualTo("Loan phone");
        r.owner.post("/api/records/" + LOAN, with("loanerId", loaner, "jobId", job)).is(422);
        r.post(job, "yes", "by", "Ada").ok();
        r.post(job, "ready", "outcome", "FIXED").ok();
        r.pay(job, 100).ok();
        assertThat(r.post(job, "return", "to", "Ada", "invoice", false).is(409).body().toString()).contains("Loan phone");
        r.owner.post("/api/repairs/loans/" + loan + "/back", with("looked", "Broken glass", "damaged", true)).ok();
        assertThat(r.values(LOANER, loaner).get("broken").asBoolean()).isTrue();
        r.post(job, "return", "to", "Ada", "invoice", false).ok();
        assertThat(r.owner.post("/api/records/" + LOAN, with("loanerId", loaner, "jobId", job)).is(422).body().toString()).contains("broken");
    }

    @Test
    void theMorningRemindsAndTheListsWarn() {
        var r = new RepairsDesk(signUp("Morning"));
        var job = r.take("111");
        r.post(job, "yes", "by", "Ada").ok();
        r.post(job, "ready", "outcome", "FIXED").ok();
        everything().sql("UPDATE repairs.job SET ready_at = now() - interval '15 days' WHERE id = ?::uuid").param(job).update();
        var device = r.device("222");
        r.change(DEVICE, device, "serviceOn", day(5));
        r.owner.daily();
        r.owner.daily();
        assertThat(mails(r.email, "Please collect your")).isEqualTo(1);
        assertThat(mails(r.email, "Time for a service")).isEqualTo(1);
        var late = r.take("333", "promisedAt", OffsetDateTime.now().minusHours(1));
        assertThat(r.owner.get("/api/morning").ok().body().toString()).contains("Not collected").contains("Repairs that are late");
        assertThat(r.owner.get("/api/repairs/board").ok().body().get("cards").valueStream().filter(c -> c.get("id").asString().equals(late)).findFirst().orElseThrow().get("late").asBoolean()).isTrue();
        for (var report : List.of("kinds", "faults", "people", "answers", "parts", "back", "shelf", "service")) r.owner.get("/api/reports/repairs." + report + "?from=" + day(-30) + "&to=" + day(30)).ok();
        assertThat(r.owner.get("/api/reports/repairs.kinds?from=" + day(-30) + "&to=" + day(1)).ok().body().toString()).contains("Phone");
        assertThat(r.owner.get("/api/reports/repairs.shelf").ok().body().toString()).contains("Ada");
    }

    @Test
    void theStarterListComesOnce() {
        var owner = signUp("Starter");
        assertThat(owner.post("/api/repairs/starter").ok().body().get("count").asInt()).isGreaterThan(25);
        assertThat(owner.post("/api/repairs/starter").ok().body().get("count").asInt()).isZero();
    }
}
