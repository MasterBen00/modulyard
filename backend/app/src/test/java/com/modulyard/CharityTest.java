package com.modulyard;

import static com.modulyard.CharityDesk.*;
import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class CharityTest extends IntegrationTest {

    @Autowired List<Daily> mornings;
    @Autowired TransactionTemplate transaction;
    @Autowired DSLContext db;
    @Autowired JobWorker worker;

    private void in(Browser owner, Runnable work) { try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { transaction.executeWithoutResult(s -> work.run()); } }
    private void morning(Browser owner, LocalDate day) { in(owner, () -> mornings.stream().filter(m -> m.getClass().getPackageName().contains("charity")).forEach(m -> m.run(day))); }
    private static int mails(String email) { return everything().sql("SELECT count(*) FROM platform.job WHERE kind = 'email' AND payload->>'to' = ?").param(email).query(Integer.class).single(); }
    private static String mail(String email) { return everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(email).query(String.class).single(); }
    private static int atOnce(int people, Callable<Answer> work) throws Exception {
        var start = new CyclicBarrier(people);
        try (var pool = Executors.newFixedThreadPool(people)) {
            var all = new ArrayList<Callable<Answer>>();
            for (int i = 0; i < people; i++) all.add(() -> { start.await(); return work.call(); });
            int good = 0;
            for (var f : pool.invokeAll(all)) if (f.get().status() < 300) good++;
            return good;
        }
    }

    @Test
    void aGiftIsIncomeOfItsFundAndCanGoBack() {
        var d = new CharityDesk(signUp("Gifts"));
        d.settings();
        var roof = d.fund("Roof", true);
        var appeal = d.appeal("fundId", roof);
        var ada = d.person("Ada");
        var row = d.row(120.50, "contactId", ada, "appealId", appeal);
        var id = d.take(List.of(row)).ok().body().get("ids").get(0).asString();
        assertThat(d.take(List.of(row)).ok().body().get("ids").get(0).asString()).as("the same table twice").isEqualTo(id);
        assertThat(d.left(roof)).isEqualByComparingTo("120.5");
        assertThat(d.balance("DONATIONS")).isEqualByComparingTo("-120.5");
        assertThat(d.balance("RECEIVABLE")).isEqualByComparingTo("0");
        assertThat(d.text(GIFT, id, "thankedOn")).isEqualTo(day(0).toString());
        assertThat(d.owner.get("/api/charity/appeals/" + appeal).ok().body().get("raised").asString()).isEqualTo("120.5");
        var giver = d.rows(GIVER).get(0).get("id").asString();
        assertThat(d.number(GIVER, giver, "total")).isEqualByComparingTo("120.5");

        d.owner.post("/api/charity/gifts/" + id + "/back", with("accountId", d.bank)).is(422);
        d.owner.post("/api/charity/gifts/" + id + "/back", with("accountId", d.bank, "why", "By mistake")).ok();
        d.owner.post("/api/charity/gifts/" + id + "/back", with("accountId", d.bank, "why", "Again")).is(409);
        assertThat(d.left(roof)).isEqualByComparingTo("0");
        assertThat(d.balance("RECEIVABLE")).isEqualByComparingTo("0");
        assertThat(d.number(GIVER, giver, "total")).isEqualByComparingTo("0");
        assertThat(everything().sql("SELECT count(*) FROM accounting.receipt WHERE company_id = ? AND unused > 0").param(d.owner.companyId()).query(Integer.class).single()).isZero();
    }

    @Test
    void aTableOfGiftsIsSavedTogetherOrNotAtAll() {
        var d = new CharityDesk(signUp("Table"));
        d.settings("callFrom", 200);
        var no = d.take(List.of(d.row(10), d.row(0, "name", "Bo")));
        no.is(422);
        assertThat(no.body().toString()).contains("Line 2");
        assertThat(d.rows(GIFT)).isEmpty();
        var got = d.take(List.of(d.row(10), d.row(300, "name", "Bo", "email", newEmail()), d.row(null, "kind", "GOODS", "what", "Ten chairs", "name", "Cy"), d.row(40, "name", "Di", "email", newEmail(), "expected", true))).ok().body();
        assertThat(got.get("count").asInt()).isEqualTo(4);
        var ids = got.get("ids");
        assertThat(d.text(GIFT, ids.get(0).asString(), "name")).isEqualTo("Gifts without a name");
        assertThat(d.text(GIFT, ids.get(1).asString(), "thankedOn")).as("a large gift gets a call").isNull();
        assertThat(d.text(GIFT, ids.get(2).asString(), "state")).isEqualTo("RECEIVED");
        assertThat(d.text(GIFT, ids.get(3).asString(), "state")).isEqualTo("EXPECTED");
        assertThat(d.balance("DONATIONS")).as("things are not money").isEqualByComparingTo("-310");
        d.act(GIFT, ids.get(1).asString(), "thanked").ok();
        d.owner.post("/api/charity/gifts/" + ids.get(3).asString() + "/receive", with("accountId", d.bank, "method", "BANK")).ok();
        assertThat(d.balance("DONATIONS")).isEqualByComparingTo("-350");
        assertThat(d.owner.get("/api/charity/today").ok().body().get("month").asString()).isEqualTo("350");
    }

    @Test
    void aFundNeverSpendsMoreThanItHas() throws Exception {
        var d = new CharityDesk(signUp("Funds"));
        d.settings("twoPeople", true);
        var winter = d.fund("Winter", true);
        d.gift(100, "fundId", winter);
        var help = add(d.owner, HELP, with("name", "Maria", "email", newEmail(), "needs", "Heating", "asked", 500, "fundId", winter));
        var path = "/api/charity/help/" + help;
        d.owner.post(path + "/give", with("kind", "MONEY", "what", "Gas", "amount", 10, "accountId", d.bank)).is(409);
        d.owner.post(path + "/decide", with("yes", true, "amount", 500, "tell", true)).is(409);
        d.settings();
        d.owner.post(path + "/decide", with("yes", true, "amount", 500, "tell", true, "reason", "Welcome")).ok();
        d.owner.post(path + "/give", with("kind", "MONEY", "what", "Gas", "amount", 101, "accountId", d.bank)).is(422);
        assertThat(atOnce(4, () -> d.owner.post(path + "/give", with("kind", "MONEY", "what", "Gas", "amount", 60, "accountId", d.bank)))).isEqualTo(1);
        assertThat(d.left(winter)).isEqualByComparingTo("40");
        assertThat(d.balance("HELP_GIVEN")).isEqualByComparingTo("60");
        d.owner.post("/api/charity/funds/" + winter + "/move", with("to", d.fund("Other", false), "amount", 41, "why", "Spring")).is(422);
        var given = d.rows(GIVEN).get(0).get("id").asString();
        d.act(GIVEN, given, "undo").ok();
        d.act(GIVEN, given, "undo").is(409);
        assertThat(d.left(winter)).isEqualByComparingTo("100");
        var other = d.fund("Spring", false);
        d.owner.post("/api/charity/funds/" + winter + "/move", with("to", other, "amount", 30, "why", "The giver agreed")).ok();
        assertThat(d.left(other)).isEqualByComparingTo("30");
        assertThat(d.owner.post("/api/records/" + FUND + "/" + winter + "/archive").status()).isGreaterThanOrEqualTo(400);
        assertThat(everything().sql("SELECT string_agg(description, ' ') FROM accounting.entry WHERE company_id = ?").param(d.owner.companyId()).query(String.class).single()).as("the books do not name who needed help").doesNotContain("Maria");
    }

    @Test
    void peopleGiveOnThePageAndSeeOnlyTheirOwn() {
        var d = new CharityDesk(signUp("Open page"));
        var guest = new Browser();
        guest.get(d.open()).is(404);
        d.settings("taxPercent", 25, "taxText", "I agree");
        var appeal = d.appeal("matchedBy", "Bank", "matchPercent", 100, "matchMost", 30, "peoplePages", true);
        assertThat(guest.get(d.open()).ok().body().get("appeals")).hasSize(1);
        var email = newEmail();
        guest.post(d.open() + "/give", d.give(20, "appeal", appeal, "agreed", false)).is(422);
        guest.post(d.open() + "/give", d.give(20, "appeal", appeal, "tax", true)).is(422);
        guest.post(d.open() + "/give", d.give(-5)).is(422);
        guest.post(d.open() + "/give", d.give(20, "website", "x")).ok();
        assertThat(d.rows(GIFT)).as("a program got nothing").isEmpty();
        var key = guest.post(d.open() + "/give", d.give(40, "appeal", appeal, "email", email, "tax", true, "address", "1 Mill Lane", "anonymous", true, "message", "Go on")).ok().body().get("key").asString();
        assertThat(mail(email)).contains("Our bank", "GIFT-");
        var gift = guest.get(d.open() + "/gift/" + key).ok().body();
        assertThat(gift.get("state").asString()).isEqualTo("EXPECTED");
        assertThat(gift.get("canPay").asBoolean()).isFalse();
        d.owner.post("/api/charity/gifts/" + d.idOf("gift", key) + "/receive", with("accountId", d.bank, "method", "BANK")).ok();
        var page = guest.get(d.open() + "/appeal/" + appeal).ok().body();
        assertThat(page.get("raised").asString()).isEqualTo("40");
        assertThat(page.get("matched").asString()).isEqualTo("30");
        assertThat(page.get("matching").asBoolean()).isFalse();
        assertThat(page.toString()).contains("Go on").doesNotContain("Ada Giver", email);
        var giver = mail(email).replaceAll("(?s).*/giving/[^/]+/([0-9a-f-]{36}).*", "$1");
        var mine = guest.get(d.open() + "/giver/" + giver).ok().body();
        assertThat(mine.get("gifts")).hasSize(1);
        assertThat(mine.get("declared").asBoolean()).isTrue();
        guest.get(d.open() + "/giver/" + key).is(404);
        guest.get(d.open() + "/giver/nothing").is(404);

        guest.post(d.open() + "/appeal/" + appeal + "/collect", with("title", "Mia runs", "person", "Mia", "email", newEmail(), "goal", 100, "agreed", true)).ok();
        var runner = d.rows(FUNDRAISER).get(0).get("id").asString();
        assertThat(guest.get(d.open() + "/appeal/" + appeal + "?for=" + runner).ok().body().get("page").isNull()).isTrue();
        d.act(FUNDRAISER, runner, "open").ok();
        guest.post(d.open() + "/give", d.give(15, "appeal", appeal, "page", runner)).ok();
        assertThat(guest.get(d.open() + "/appeal/" + appeal + "?for=" + runner).ok().body().get("page").get("person").asString()).isEqualTo("Mia");
        d.act(APPEAL, appeal, "close").ok();
        guest.post(d.open() + "/give", d.give(15, "appeal", appeal)).is(409);
        var other = new CharityDesk(signUp("Other charity"));
        other.settings();
        guest.get(other.open() + "/gift/" + key).is(404);
        guest.get(other.open() + "/appeal/" + appeal).is(404);
    }

    @Test
    void whoTypesTheEmailAddressOfAGiverLearnsNothingAboutThem() {
        var d = new CharityDesk(signUp("Quiet"));
        d.settings("taxPercent", 25, "taxText", "I agree");
        var email = newEmail();
        var guest = new Browser();
        guest.post(d.open() + "/give", d.give(40, "email", email, "tax", true, "address", "1 Mill Lane")).ok();
        var theirs = mail(email).replaceAll("(?s).*/gift/[^/]+/([0-9a-f-]{36}).*", "$1");
        assertThat(guest.get(d.open() + "/gift/" + theirs).ok().body().toString()).as("the link in the mail is the receipt").contains("Ada Giver", "1 Mill Lane");

        var stranger = new Browser();
        var ask = d.give(1, "email", email, "tax", true, "address", "9 Other Road");
        ask.put("name", "Some Stranger");
        var key = stranger.post(d.open() + "/give", ask).ok().body().get("key").asString();
        assertThat(stranger.get(d.open() + "/gift/" + key).ok().body().toString()).contains("EXPECTED").doesNotContain("Ada", "Mill Lane", email, theirs);
        var giver = d.rows(GIVER).valueStream().filter(g -> "Ada Giver".equals(g.get("values").get("name").asString())).findFirst().orElseThrow().get("id").asString();
        assertThat(d.text(GIVER, giver, "address")).as("a form on the web does not move somebody").isEqualTo("1 Mill Lane");
        assertThat(d.text(GIFT, d.idOf("gift", key), "note")).contains("9 Other Road");
    }

    @Test
    void aRegularGiftByBankComesEachMonthOnce() {
        var d = new CharityDesk(signUp("Regular"));
        d.settings();
        var ada = d.person("Ada");
        var id = d.owner.post("/api/charity/promises", with("contactId", ada, "amount", 20, "every", "MONTH", "startsOn", "2026-01-31", "tax", false)).ok().body().get("id").asString();
        in(d.owner, () -> db.execute("UPDATE charity.promise SET next_on = '2027-01-31' WHERE id = ?::uuid", id));
        morning(d.owner, LocalDate.of(2027, 1, 30));
        assertThat(d.rows(GIFT)).isEmpty();
        for (int i = 0; i < 2; i++) morning(d.owner, LocalDate.of(2027, 3, 1));
        assertThat(d.rows(GIFT)).hasSize(2);
        assertThat(d.text(PROMISE, id, "nextOn")).as("the last day of a short month, then the 31st again").isEqualTo("2027-03-31");
        var giver = d.key("giver", d.rows(GIVER).get(0).get("id").asString());
        var guest = new Browser();
        var change = d.open() + "/giver/" + giver + "/promise/" + id;
        guest.post(change, with("action", "amount", "amount", 0)).is(422);
        guest.post(change, with("action", "amount", "amount", 35)).ok();
        guest.post(change, with("action", "pause")).ok();
        assertThat(everything().sql("SELECT count(*) FROM charity.gift WHERE company_id = ? AND state = 'CANCELLED'").param(d.owner.companyId()).query(Integer.class).single()).isEqualTo(2);
        morning(d.owner, LocalDate.of(2027, 5, 1));
        assertThat(d.rows(GIFT)).hasSize(2);
        guest.post(change, with("action", "resume")).ok();
        guest.post(change, with("action", "end")).ok();
        guest.post(change, with("action", "resume")).is(404);
        assertThat(d.number(PROMISE, id, "amount")).isEqualByComparingTo("35");
    }

    @Test
    void taxIsClaimedOnceForGiftsWithADeclaration() throws Exception {
        var d = new CharityDesk(signUp("Tax back"));
        d.owner.get("/api/charity/claims/open?from=" + day(-1) + "&to=" + day(0)).is(409);
        d.settings("taxPercent", 25, "taxText", "I agree");
        var ada = d.person("Ada");
        add(d.owner, GIVER, with("contactId", ada, "thankBy", "EMAIL", "statement", true, "taxFrom", day(-5)));
        var roof = d.fund("Roof", true);
        var one = d.gift(100, "contactId", ada, "fundId", roof);
        d.gift("0.10", "contactId", ada);
        d.gift(50, "contactId", d.person("Bo"), "tax", true);
        var span = with("from", day(-1), "to", day(0));
        assertThat(atOnce(3, () -> d.owner.post("/api/charity/claims", span))).isEqualTo(1);
        var claim = d.rows(CLAIM).get(0).get("id").asString();
        assertThat(d.number(CLAIM, claim, "amount")).isEqualByComparingTo("25.03");
        d.owner.post("/api/charity/gifts/" + one + "/back", with("accountId", d.bank, "why", "Asked for it")).is(409);
        d.owner.post("/api/charity/claims/" + claim + "/paid", with("accountId", d.bank)).ok();
        d.owner.post("/api/charity/claims/" + claim + "/paid", with("accountId", d.bank)).is(409);
        assertThat(d.left(roof)).as("each fund gets its part").isBetween(new java.math.BigDecimal("125"), new java.math.BigDecimal("125.03"));
        assertThat(d.balance("DONATIONS")).isEqualByComparingTo("-175.13");
        assertThat(d.owner.post("/api/charity/statements", with("year", day(0).getYear())).ok().body().get("count").asInt()).isEqualTo(2);
    }

    @Test
    void twoPeopleCountABoxAndAGrantIsReceivedInParts() {
        var d = new CharityDesk(signUp("Boxes"));
        d.settings();
        var box = add(d.owner, BOX, with("name", "Box 1", "days", 10));
        d.act(BOX, box, "out").ok();
        var path = "/api/charity/boxes/" + box + "/count";
        d.owner.post(path, with("amount", 12.35, "accountId", d.bank, "by", "Ada", "with", "ada")).is(422);
        var request = UUID.randomUUID();
        for (int i = 0; i < 2; i++) d.owner.post(path, with("amount", 12.35, "accountId", d.bank, "by", "Ada", "with", "Bo", "requestId", request)).ok();
        assertThat(d.owner.get("/api/charity/boxes/" + box).ok().body()).hasSize(1);
        assertThat(d.balance("DONATIONS")).isEqualByComparingTo("-12.35");

        var trust = add(d.owner, "contacts.contact", with("name", "Trust", "kind", "ORGANISATION", "customer", true, "email", newEmail()));
        var fund = d.fund("Oven", true);
        var grant = add(d.owner, GRANT, with("name", "Oven", "contactId", trust, "fundId", fund, "tasks", List.of(with("text", "Report", "dueOn", day(5)))));
        d.act(GRANT, grant, "won").is(409);
        d.owner.put("/api/records/" + GRANT + "/" + grant, Map.of("version", d.owner.get("/api/records/" + GRANT + "/" + grant).ok().body().get("record").get("version").asInt(), "values", with("asked", 900))).ok();
        d.act(GRANT, grant, "won").ok();
        d.gift(400, "contactId", trust, "grantId", grant);
        assertThat(d.owner.get("/api/charity/grants/" + grant).ok().body().get("received").asString()).isEqualTo("400");
        assertThat(d.left(fund)).isEqualByComparingTo("400");
        d.act(GRANT, grant, "done").is(409);
    }

    @Test
    void theLastPlaceOfAShiftGoesToOnePerson() throws Exception {
        var d = new CharityDesk(signUp("Volunteers"));
        d.settings();
        var guest = new Browser();
        var email = newEmail();
        var shift = d.shift(3, 10, 1);
        var join = with("name", "Zoe", "email", email, "agreed", true, "skills", "Cooking, Driving", "shift", shift);
        guest.post(d.open() + "/volunteers", join).ok();
        guest.post(d.open() + "/volunteers", join).ok();
        assertThat(d.rows(VOLUNTEER)).as("one person, however often they ask").hasSize(1);
        var zoe = d.rows(VOLUNTEER).get(0).get("id").asString();
        var page = d.open() + "/volunteer/" + d.key("volunteer", zoe);
        guest.post(page + "/join/" + shift).is(409);
        d.act(VOLUNTEER, zoe, "accept").ok();
        var leo = d.volunteer("Leo");
        var pages = List.of(page, d.open() + "/volunteer/" + d.key("volunteer", leo));
        var turn = new java.util.concurrent.atomic.AtomicInteger();
        assertThat(atOnce(2, () -> new Browser().post(pages.get(turn.getAndIncrement()) + "/join/" + shift))).isEqualTo(1);
        assertThat(d.number(SHIFT, shift, "coming")).isEqualByComparingTo("1");
        assertThat(guest.get(page).ok().body().toString()).as("nobody sees who else comes").doesNotContain("Leo");

        var children = d.shift(3, 10, 2, "onlyChecked", true);
        d.owner.post("/api/charity/shifts/" + children + "/people/" + leo).is(409);
        var busy = d.shift(4, 9, 2);
        d.owner.post("/api/charity/shifts/" + busy + "/people/" + leo).ok();
        d.owner.post("/api/charity/shifts/" + d.shift(4, 11, 2) + "/people/" + leo).is(409);
        assertThat(d.owner.post("/api/charity/shifts/" + busy + "/signups/" + d.owner.get("/api/charity/shifts/" + busy).ok().body().get("people").get(0).get("id").asString(), with("came", true)).status()).isEqualTo(409);
        in(d.owner, () -> db.execute("UPDATE charity.shift SET starts_at = now() - interval '5 hours', ends_at = now() - interval '2 hours' WHERE id = ?::uuid", busy));
        d.owner.post("/api/charity/shifts/" + busy + "/signups/" + d.owner.get("/api/charity/shifts/" + busy).ok().body().get("people").get(0).get("id").asString(), with("came", true)).ok();
        assertThat(d.number(VOLUNTEER, leo, "hours")).isEqualByComparingTo("3");
        int before = mails(email);
        morning(d.owner, day(2));
        morning(d.owner, day(2));
        var holder = d.owner.get("/api/charity/shifts/" + shift).ok().body().get("people").get(0).get("name").asString();
        assertThat(mails(email) - before).isEqualTo(holder.equals("Zoe") ? 1 : 0);
        d.act(SHIFT, shift, "callOff").ok();
        assertThat(d.number(SHIFT, shift, "coming")).isEqualByComparingTo("0");
    }

    @Test
    void whoAsksForHelpIsHeardAndTheRestIsForFewEyes() {
        var d = new CharityDesk(signUp("Help"));
        d.settings();
        var guest = new Browser();
        var email = newEmail();
        guest.post(d.open() + "/help", with("name", "Maria", "email", email, "needs", "Food", "agreed", true)).is(422);
        var number = guest.post(d.open() + "/help", with("name", "Maria", "email", email, "needs", "Food for three people until June", "people", 3, "agreed", true)).ok().body().get("key").asString();
        assertThat(mail(email)).contains(number);
        var staff = addMember(d.owner, "Staff");
        staff.post("/api/records/" + HELP + "/find", with()).is(403);
        staff.get("/api/charity/desk").is(403);
        staff.get("/api/charity/settings").is(403);
        staff.post("/api/charity/gifts", with("rows", List.of(d.row(5)))).is(403);
        var id = d.rows(HELP).get(0).get("id").asString();
        d.owner.post("/api/charity/help/" + id + "/decide", with("yes", false, "reason", "Please ask the town", "tell", true)).ok();
        assertThat(mail(email)).contains("Please ask the town");
        d.settings("helpOpen", false, "volunteersOpen", false);
        guest.get(d.open() + "/help").is(404);
        guest.get(d.open() + "/shifts").is(404);
        for (var report : List.of("funds", "appeals", "months", "givers", "help", "hours")) d.owner.get("/api/reports/charity." + report + "?from=" + day(-400) + "&to=" + day(1)).ok();
    }
}
