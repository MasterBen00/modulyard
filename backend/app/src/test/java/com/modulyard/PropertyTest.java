package com.modulyard;

import static com.modulyard.PropertyDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PropertyTest extends IntegrationTest {

    private static int mails(String address, String subject) {
        return everything().sql("SELECT count(*) FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE ?").params(address, "%" + subject + "%").query(Integer.class).single();
    }
    private static String mail(String address) { return everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(address).query(String.class).single(); }
    private static BigDecimal n(String text) { return new BigDecimal(text); }
    private static JsonNode part(JsonNode division, String unit) {
        for (var p : division.get("parts")) if (p.get("name").asString().equals(unit)) return p;
        throw new AssertionError(unit + " is not in " + division);
    }

    // ---- leases

    @Test
    void aUnitHasOneLeaseAtATimeEvenWithSimultaneousClicks() throws Exception {
        var p = new PropertyDesk(signUp("Clicks"));
        var ids = new ArrayList<String>();
        for (int i = 0; i < 5; i++) ids.add(p.draft(p.a, p.person("Person " + i)));
        var start = new CyclicBarrier(5);
        var statuses = new ArrayList<Integer>();
        try (var pool = Executors.newFixedThreadPool(5)) {
            var all = new ArrayList<Callable<Integer>>();
            for (var id : ids) all.add(() -> {
                start.await();
                return p.act(LEASE, id, "start").status();
            });
            for (var f : pool.invokeAll(all)) statuses.add(f.get());
        }
        assertThat(statuses).containsOnlyOnce(200).allMatch(s -> s == 200 || s == 409);
    }

    @Test
    void theNextTenantStartsTheDayAfter() {
        var p = new PropertyDesk(signUp("Next"));
        var first = p.lease(p.a, p.person("One"), "endsOn", MONTH.plusMonths(1));
        assertThat(p.act(LEASE, p.draft(p.a, p.person("Two"), "startsOn", MONTH.plusMonths(1)), "start").is(409).body().toString()).contains("One");
        var second = p.lease(p.a, p.person("Three"), "startsOn", MONTH.plusMonths(1).plusDays(1));
        assertThat(p.post(first, "change", "open", true, "reason", "Stays").status()).isEqualTo(409);
        assertThat(p.act(LEASE, second, "withdraw").status()).isEqualTo(409);
        // A running lease is not changed like a form.
        var record = p.owner.get("/api/records/" + LEASE + "/" + first).ok().body().get("record");
        assertThat(p.owner.put("/api/records/" + LEASE + "/" + first, with("version", record.get("version").asInt(), "values", with("rent", 1))).is(422).body().toString()).contains("This lease is running");
    }

    @Test
    void rentIsChargedOnceForEachPeriod() {
        var p = new PropertyDesk(signUp("Once"));
        var id = p.lease(p.a, p.person("Ten Ant"), "fees", List.of(Map.of("text", "Service", "amount", 50)));
        assertThat(p.charged(id)).isEqualByComparingTo("3150");
        p.owner.daily();
        p.owner.post("/api/property/bills/charge").ok();
        assertThat(p.charged(id)).isEqualByComparingTo("3150");
        assertThat(p.money(id).get("charges")).hasSize(6);
        assertThat(p.owner.get("/api/property/units/" + p.a).ok().body().get("people").toString()).contains("Ten Ant");
    }

    @Test
    void endingTakesBackTheDaysAfterIt() {
        var p = new PropertyDesk(signUp("Ending"));
        var id = p.lease(p.a, p.person("Leaver"));
        assertThat(p.charged(id)).isEqualByComparingTo("3000");
        var last = MONTH.minusMonths(1).plusDays(9);
        p.post(id, "end", "last", last, "reason", "").is(422);
        p.post(id, "end", "last", TODAY.plusDays(1), "reason", "Early").is(422);
        p.post(id, "end", "last", last, "reason", "Moved to another town").ok();
        var tenDays = n("10000").divide(BigDecimal.valueOf(MONTH.minusMonths(1).lengthOfMonth()), 2, java.math.RoundingMode.HALF_UP);
        assertThat(p.charged(id)).isEqualByComparingTo(n("1000").add(tenDays));
        assertThat(p.state(LEASE, id)).isEqualTo("ENDED");
        // The unit can be let from the next day.
        p.lease(p.a, p.person("Follower"), "startsOn", last.plusDays(1));
    }

    @Test
    void noticeHasTheAgreedDaysAndCanBeWithdrawn() {
        var p = new PropertyDesk(signUp("Notice"));
        var id = p.lease(p.a, p.person("Going"), "noticeDays", 45);
        p.post(id, "notice").ok();
        assertThat(p.values(LEASE, id).get("lastOn").asString()).isEqualTo(TODAY.plusDays(45).toString());
        assertThat(p.owner.get("/api/property/vacant?days=50").ok().body().toString()).contains("\"name\":\"A\"");
        assertThat(p.owner.get("/api/property/vacant?days=40").ok().body().toString()).doesNotContain("\"name\":\"A\"");
        p.act(LEASE, id, "withdraw").ok();
        assertThat(p.values(LEASE, id).get("lastOn").isNull()).isTrue();
        assertThat(p.charged(id)).isEqualByComparingTo("3000");
    }

    @Test
    void aNewRentCountsFromItsDayAndCorrectsWhatWasCharged() {
        var p = new PropertyDesk(signUp("Rent"));
        var id = p.lease(p.a, p.person("Payer"));
        p.post(id, "change", "rent", 1200, "from", MONTH.minusMonths(1), "reason", "").is(422);
        p.post(id, "change", "rent", 1200, "from", MONTH.minusMonths(1), "reason", "New kitchen").ok();
        assertThat(p.charged(id)).isEqualByComparingTo("3400");
        assertThat(p.money(id).get("charges").toString()).contains("New kitchen");
        // An earlier change would make the history unclear.
        p.post(id, "change", "rent", 900, "from", MONTH.minusMonths(1), "reason", "Again").is(422);
    }

    @Test
    void theYearlyIncreaseIsAddedByItself() {
        var p = new PropertyDesk(signUp("Yearly"));
        var id = p.lease(p.a, p.person("Long"), "startsOn", MONTH.minusMonths(13), "billFrom", MONTH.minusMonths(2), "increase", 5);
        var rents = p.owner.get("/api/property/leases/" + id).ok().body().get("rents");
        // The rent in the lease is what is paid from the first bill on, so an older increase is in it already.
        assertThat(rents).hasSize(2);
        assertThat(amount(rents.get(1), "rent")).isEqualByComparingTo("1050");
        assertThat(p.charged(id)).isEqualByComparingTo("3100");
    }

    @Test
    void feesOfARunningLeaseChangeFromADay() {
        var p = new PropertyDesk(signUp("Fees"));
        var id = p.draft(p.a, p.person("Payer"), "fees", List.of(Map.of("text", "Service", "amount", 100), Map.of("text", "Parking", "amount", 50)));
        p.owner.post("/api/records/" + LEASE, with("unitId", p.b, "contactId", p.person("Twice"), "startsOn", MONTH, "rent", 10, "fees", List.of(Map.of("text", "Lift", "amount", 1), Map.of("text", "Lift", "amount", 2)))).is(422);
        p.act(LEASE, id, "start").ok();
        // Three months of 1150.
        assertThat(p.charged(id)).isEqualByComparingTo("3450");
        p.post(id, "change", "from", MONTH, "reason", "x", "fees", List.of(Map.of("text", "Garden", "amount", 0))).is(422);
        p.post(id, "change", "reason", "x", "fees", List.of(Map.of("text", "Service", "amount", 120))).is(422);
        p.post(id, "change", "from", MONTH.minusMonths(1), "reason", "New prices", "fees", List.of(Map.of("text", "Service", "amount", 120), Map.of("text", "Parking", "amount", 0), Map.of("text", "Garden", "amount", 10))).ok();
        // Two months with 20 more, without parking, and with the garden.
        assertThat(p.charged(id)).isEqualByComparingTo("3410");
        assertThat(p.values(LEASE, id).get("fees").valueStream().map(f -> f.get("text").asString()).toList()).containsExactly("Service", "Garden");
        assertThat(p.owner.get("/api/property/leases/" + id).ok().body().get("fees")).hasSize(5);
        p.post(id, "change", "from", MONTH.minusMonths(1), "reason", "Again", "fees", List.of(Map.of("text", "Service", "amount", 90))).is(422);
        // Charging again changes nothing.
        p.owner.daily();
        assertThat(p.charged(id)).isEqualByComparingTo("3410");
    }

    // ---- shared costs and meters

    @Test
    void whoMovesInHalfwayPaysForTheirOwnDays() {
        var p = new PropertyDesk(signUp("Halfway"));
        // Ten days of a cost: the first tenant had three of them, the next four, and between them three were empty.
        var first = MONTH.minusMonths(1);
        var left = p.lease(p.a, p.person("Leaver"), "startsOn", first.minusMonths(1));
        p.post(left, "end", "last", first.plusDays(2), "reason", "Moved").ok();
        var came = p.lease(p.a, p.person("Comer"), "startsOn", first.plusDays(6));
        BigDecimal before = p.charged(left), beforeCame = p.charged(came);
        var cost = p.cost(p.rule("UNIT"), "fromDate", first, "toDate", first.plusDays(9), "amount", 300);
        var parts = p.division(cost).get("parts");
        // Each unit pays 100. In A that is 30, 40 and 30 for the owner, who also pays for B and C.
        assertThat(parts.valueStream().filter(x -> x.get("name").asString().equals("A")).map(x -> x.get("person").asString() + " " + amount(x, "amount").stripTrailingZeros().toPlainString() + " " + x.get("days").asInt()).toList())
                .containsExactlyInAnyOrder("Leaver 30 3", "Comer 40 4", "Lora Lord 30 3");
        p.act(COST, cost, "approve").ok();
        p.act(COST, cost, "share").ok();
        assertThat(p.charged(left).subtract(before)).isEqualByComparingTo("30");
        assertThat(p.charged(came).subtract(beforeCame)).isEqualByComparingTo("40");
        assertThat(p.division(cost).get("parts").toString()).contains("\"days\":4");

        // Empty units do not pay: 300 for the seven days somebody was there.
        assertThat(p.division(p.cost(p.rule("UNIT", "name", "Only let", "emptyPays", false), "fromDate", first, "toDate", first.plusDays(9), "amount", 70)).get("parts").valueStream().map(x -> amount(x, "amount").stripTrailingZeros().toPlainString()).toList()).containsExactlyInAnyOrder("30", "40");
        // People, day by day: starting a lease puts one person there, and ending it takes them out.
        assertThat(p.division(p.cost(p.rule("PERSON"), "fromDate", first, "toDate", first.plusDays(9), "amount", 70)).get("parts").valueStream().map(x -> x.get("person").asString() + " " + amount(x, "amount").stripTrailingZeros().toPlainString()).toList())
                .containsExactlyInAnyOrder("Leaver 30", "Comer 40");
    }

    @Test
    void aSharedCostIsDividedExactlyAndCanBeTakenBack() {
        var p = new PropertyDesk(signUp("Shared"));
        var tenant = p.person("Sharer");
        var lease = p.lease(p.a, tenant);
        var cost = p.cost(p.rule("SIZE"), "amount", "100.01");
        p.act(COST, cost, "share").is(409);
        var before = p.division(cost);
        assertThat(amount(part(before, "A"), "amount")).isEqualByComparingTo("50.01");
        assertThat(part(before, "B").get("person").asString()).isEqualTo("Lora Lord");
        p.act(COST, cost, "approve").ok();
        p.act(COST, cost, "share").ok();
        assertThat(p.charged(lease)).isEqualByComparingTo("3050.01");
        assertThat(everything().sql("SELECT sum(amount) FROM property.charge WHERE cost_id = ?::uuid").param(cost).query(BigDecimal.class).single()).isEqualByComparingTo("100.01");
        // Taken back, and shared again in another way.
        p.act(COST, cost, "again").ok();
        assertThat(p.charged(lease)).isEqualByComparingTo("3000");
        p.act(COST, cost, "approve").ok();
        p.act(COST, cost, "share").ok();
        assertThat(p.charged(lease)).isEqualByComparingTo("3050.01");
        assertThat(p.division(cost).get("parts")).hasSize(3);
    }

    @Test
    void costsNeedAReceiptAndSomeoneWhoPays() {
        var p = new PropertyDesk(signUp("Receipts"));
        var rule = p.rule("UNIT", "weights", List.of(Map.of("unitId", p.b, "weight", 2), Map.of("unitId", p.c, "weight", 0)));
        var cost = p.cost(rule, "receipt", null, "amount", 90);
        assertThat(p.act(COST, cost, "approve").is(409).body().toString()).contains("receipt");
        p.owner.post("/api/property/cost/" + cost + "/pictures", Map.of("content", PNG)).ok();
        p.act(COST, cost, "approve").ok();
        assertThat(amount(part(p.division(cost), "A"), "amount")).isEqualByComparingTo("30");
        assertThat(amount(part(p.division(cost), "B"), "amount")).isEqualByComparingTo("60");
        assertThat(p.division(cost).get("parts")).hasSize(2);
        // Without a tenant or an owner nobody can pay.
        Fill.add(p.owner, UNIT, Map.of("name", "D", "propertyId", p.house, "kind", "HOME"));
        assertThat(p.owner.get("/api/property/costs/" + cost).is(409).body().toString()).contains("D has no tenant");
    }

    @Test
    void peopleAndTwoOwnersShare() {
        var p = new PropertyDesk(signUp("People"));
        var one = p.person("Half One");
        var two = p.person("Half Two");
        Fill.add(p.owner, RESIDENT, Map.of("unitId", p.a, "contactId", one, "role", "OWNER", "people", 3, "startsOn", MONTH.minusMonths(3)));
        Fill.add(p.owner, RESIDENT, Map.of("unitId", p.b, "contactId", two, "role", "OWNER", "people", 1, "startsOn", MONTH.minusMonths(3)));
        var division = p.division(p.cost(p.rule("PERSON")));
        assertThat(amount(part(division, "A"), "amount")).isEqualByComparingTo("75");
        assertThat(division.get("parts")).hasSize(2);

        var bad = with("name", "E", "propertyId", p.house, "kind", "HOME", "owners", List.of(Map.of("contactId", one, "share", 50), Map.of("contactId", two, "share", 49)));
        assertThat(p.owner.post("/api/records/" + UNIT, bad).is(422).body().toString()).contains("add up to 99");
        bad.put("owners", List.of(Map.of("contactId", one, "share", "33.3"), Map.of("contactId", two, "share", "66.7")));
        bad.put("size", 10);
        Fill.add(p.owner, UNIT, bad);
        var sum = BigDecimal.ZERO;
        for (var part : p.division(p.cost(p.rule("SIZE"))).get("parts")) sum = sum.add(amount(part, "amount"));
        assertThat(sum).isEqualByComparingTo("100");
    }

    @Test
    void metersCountStepsAndNeverRunBack() {
        var p = new PropertyDesk(signUp("Meters"));
        var lease = p.lease(p.a, p.person("User"));
        var tariff = Fill.add(p.owner, TARIFF, with("name", "Power", "kind", "ELECTRICITY", "measure", "kWh", "fixed", 5, "steps", List.of(with("upTo", 100, "price", "1.5"), with("price", 2))));
        var meter = Fill.add(p.owner, METER, with("name", "E1", "propertyId", p.house, "unitId", p.a, "tariffId", tariff, "startValue", 1000, "startDate", MONTH.minusMonths(1)));
        var first = Fill.add(p.owner, READING, Map.of("meterId", meter, "date", MONTH.minusDays(1), "value", 1120));
        p.act(READING, first, "charge").ok();
        // 100 at 1.5, 20 at 2, and 5 fixed.
        assertThat(p.charged(lease)).isEqualByComparingTo("3195");
        assertThat(p.owner.post("/api/records/" + READING, Map.of("meterId", meter, "date", MONTH, "value", 1100)).is(422).body().toString()).contains("1120");
        Fill.add(p.owner, READING, Map.of("meterId", meter, "date", MONTH, "value", 30, "restartValue", 10));
        p.act(READING, first, "back").ok();
        assertThat(p.charged(lease)).isEqualByComparingTo("3000");
        // By meter: only what this unit used counts.
        var division = p.division(p.cost(p.rule("METER", "meterKind", "ELECTRICITY")));
        assertThat(division.get("parts")).hasSize(1);
        assertThat(p.owner.post("/api/records/" + TARIFF, with("name", "Bad", "kind", "GAS", "measure", "m³", "steps", List.of(with("upTo", 10, "price", 1)))).status()).isEqualTo(422);
    }

    // ---- money

    @Test
    void invoicesPaymentsAndTheDepositAddUpInTheBooks() {
        var owner = signUp("Books");
        var p = new PropertyDesk(owner);
        var books = new Books(owner);
        var cash = books.account("1000");
        var tenant = p.person("Bill Payer");
        var id = p.lease(p.a, tenant, "deposit", 2000);
        p.post(id, "deposit/receive", "amount", 2000, "accountId", cash).ok();
        // Paid before there is an invoice, so the invoice uses it.
        p.post(id, "payments", "amount", 500, "accountId", cash).ok();
        assertThat(amount(p.money(id), "unused")).isEqualByComparingTo("500");

        var bills = owner.get("/api/property/bills").ok().body();
        assertThat(bills.get("ready")).hasSize(1);
        assertThat(amount(bills.get("ready").get(0), "amount")).isEqualByComparingTo("3000");
        var made = owner.post("/api/property/bills", Map.of("post", true, "picks", List.of(with("contact", tenant, "lease", id, "unit", p.a)))).ok().body();
        assertThat(made.get("count").asInt()).isEqualTo(1);
        // Pressed twice, nothing happens.
        assertThat(owner.post("/api/property/bills", Map.of("post", true, "picks", List.of(with("contact", tenant, "lease", id, "unit", p.a)))).ok().body().get("count").asInt()).isZero();
        var money = p.money(id);
        assertThat(amount(money, "waiting")).isZero();
        assertThat(amount(money, "owed")).isEqualByComparingTo("2500");
        assertThat(mail(p.email(tenant))).contains("Rent", "Please pay by");

        p.post(id, "payments", "amount", 1500, "accountId", cash).ok();
        assertThat(p.post(id, "deposit/keep", "amount", 1200, "reason", "Rent").is(422).body().toString()).contains("1,000");
        p.post(id, "deposit/keep", "amount", 1000).is(422);
        p.post(id, "deposit/keep", "amount", 1000, "reason", "Rent that was not paid").ok();
        assertThat(amount(p.money(id), "owed")).isZero();
        p.post(id, "deposit/return", "amount", 1001, "accountId", cash).is(422);
        p.post(id, "deposit/return", "amount", 1000, "accountId", cash).ok();
        assertThat(amount(p.money(id), "held")).isZero();
        // 2000 and 500 and 1500 came in, 1000 went out.
        assertThat(books.figure(books.report("trial_balance", "on=2099-12-31"), "Cash", 1)).isEqualByComparingTo("3000");
        books.check();
    }

    @Test
    void whatIsTakenBackAfterTheInvoiceBecomesACreditNote() {
        var owner = signUp("Credit");
        var p = new PropertyDesk(owner);
        var books = new Books(owner);
        var id = p.lease(p.a, p.person("Early"));
        p.post(id, "payments", "amount", 3000, "accountId", books.account("1000")).ok();
        var invoice = p.post(id, "invoice").ok().body().get("id").asString();
        books.act("accounting.invoice", invoice, "post").ok();
        p.post(id, "end", "last", MONTH.minusDays(1), "reason", "Left early").ok();
        assertThat(amount(p.money(id), "waiting")).isEqualByComparingTo("-1000");
        var credit = p.post(id, "invoice").ok().body().get("id").asString();
        assertThat(books.get("accounting.invoice", credit).get("kind").asString()).isEqualTo("CREDIT");
        books.act("accounting.invoice", credit, "post").ok();
        assertThat(p.post(id, "refunds", "amount", 1001, "accountId", books.account("1000")).is(422).body().toString()).contains("1,000");
        p.post(id, "refunds", "amount", 1000, "accountId", books.account("1000")).ok();
        assertThat(amount(p.money(id), "owed")).isZero();
        books.check();
    }

    @Test
    void theMorningMakesInvoicesOnlyWhenAsked() {
        var owner = signUp("Morning");
        var p = new PropertyDesk(owner);
        new Books(owner);
        var tenant = p.person("Early Bird");
        var id = p.lease(p.a, tenant);
        owner.daily();
        assertThat(p.money(id).get("invoices")).isEmpty();
        p.settings(true);
        owner.daily();
        owner.daily();
        assertThat(p.money(id).get("invoices")).hasSize(1);
        assertThat(mails(p.email(tenant), "Invoice")).isEqualTo(1);
    }

    @Test
    void chargesByHandNeedAReason() {
        var p = new PropertyDesk(signUp("Hand"));
        var id = p.lease(p.a, p.person("Extra"));
        p.post(id, "charges", "text", "New key", "amount", 15).is(422);
        p.post(id, "charges", "text", "New key", "amount", 15, "reason", "Lost one").ok();
        assertThat(p.charged(id)).isEqualByComparingTo("3015");
        var key = p.money(id).get("charges").get(0);
        for (var l : p.money(id).get("charges")) if (l.get("kind").asString().equals("OTHER")) key = l;
        p.post(id, "charges/" + key.get("id").asString() + "/undo", "reason", "Found it").ok();
        assertThat(p.post(id, "charges/" + key.get("id").asString() + "/undo", "reason", "Again").status()).isEqualTo(409);
        assertThat(p.charged(id)).isEqualByComparingTo("3000");
    }

    // ---- daily life

    @Test
    void movingOutComparesWithMovingIn() {
        var p = new PropertyDesk(signUp("Checks"));
        var lease = p.lease(p.a, p.person("Mover"));
        var in = Fill.add(p.owner, INSPECTION, Map.of("leaseId", lease, "kind", "IN", "date", TODAY, "person", "Mover", "points", List.of(Map.of("room", "Kitchen", "text", "Stove", "condition", "GOOD"))));
        p.act(INSPECTION, in, "finish").ok();
        p.owner.post("/api/property/inspection/" + in + "/pictures", Map.of("content", PNG)).is(409);
        var out = Fill.add(p.owner, INSPECTION, Map.of("leaseId", lease, "kind", "OUT", "date", TODAY));
        assertThat(p.values(INSPECTION, out).get("points").toString()).contains("Stove", "At move-in: good");
        assertThat(p.act(INSPECTION, out, "finish").is(409).body().toString()).contains("Stove");
    }

    @Test
    void visitorsComeInOnlyWhenAResidentSaysYes() {
        var p = new PropertyDesk(signUp("Gate"));
        var tenant = p.person("Host");
        p.lease(p.a, tenant);
        var visitor = Fill.add(p.owner, VISITOR, Map.of("name", "Guest", "unitId", p.a));
        assertThat(p.act(VISITOR, visitor, "in").status()).isEqualTo(409);
        p.act(VISITOR, visitor, "ask").ok();
        var token = mail(p.email(tenant)).replaceAll("(?s).*/open/(\\S+).*", "$1");
        var phone = new Browser();
        phone.post("/api/open/" + token + "/answers/in", Map.of("name", "Host")).ok();
        assertThat(p.values(VISITOR, visitor).get("approvedBy").asString()).isEqualTo("Host");
        p.act(VISITOR, visitor, "in").ok();
        p.act(VISITOR, visitor, "out").ok();
        assertThat(p.state(VISITOR, visitor)).isEqualTo("LEFT");
        assertThat(phone.post("/api/open/" + token + "/answers/no", Map.of("name", "Host")).status()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void repairsNoticesAndEnquiries() {
        var p = new PropertyDesk(signUp("Life"));
        var tenant = p.person("Reporter");
        p.lease(p.a, tenant);
        var repair = Fill.add(p.owner, REPAIR, Map.of("name", "Tap drips", "unitId", p.a, "contactId", tenant, "plannedOn", TODAY.plusDays(2)));
        assertThat(p.state(REPAIR, repair)).isEqualTo("PLANNED");
        p.act(REPAIR, repair, "done").ok();
        assertThat(mails(p.email(tenant), "Tap drips")).isEqualTo(2);

        var notice = Fill.add(p.owner, NOTICE, Map.of("name", "Water off", "propertyId", p.house, "audience", "TENANTS", "body", "On Monday."));
        p.act(NOTICE, notice, "send").ok();
        assertThat(mails(p.email(tenant), "Water off")).isEqualTo(1);
        assertThat(mails(p.email(p.landlord), "Water off")).isZero();
        p.act(NOTICE, notice, "send").is(409);

        var enquiry = Fill.add(p.owner, ENQUIRY, Map.of("name", "Newcomer", "phone", "+8801700000001", "unitId", p.b));
        var lease = p.owner.post("/api/property/enquiries/" + enquiry + "/lease").ok().body().get("id").asString();
        assertThat(amount(p.values(LEASE, lease), "rent")).isEqualByComparingTo("1000");
        assertThat(p.owner.post("/api/property/enquiries/" + enquiry + "/lease").status()).isEqualTo(409);
    }

    @Test
    void reportsAndWhatNeedsAttention() {
        var owner = signUp("Reports");
        var p = new PropertyDesk(owner);
        new Books(owner);
        var id = p.lease(p.a, p.person("Reported"), "endsOn", TODAY.plusDays(20));
        p.post(id, "invoice").ok();
        for (var report : List.of("occupancy", "income?from=" + MONTH.minusMonths(3) + "&to=" + TODAY, "income?by=UNIT&from=" + MONTH.minusMonths(3) + "&to=" + TODAY, "income?by=PAYER&from=" + MONTH.minusMonths(3) + "&to=" + TODAY, "expenses?from=" + MONTH + "&to=" + TODAY, "overdue", "expiry")) {
            var result = owner.get("/api/reports/property." + report).ok().body().get("result");
            assertThat(result.get("problem").isNull()).as(report).isTrue();
        }
        assertThat(owner.get("/api/reports/property.expiry").ok().body().toString()).contains("Reported");
        var let = owner.get("/api/property/properties/" + p.house).ok().body();
        assertThat(let.get("units").asInt()).isEqualTo(3);
        assertThat(let.get("let").asInt()).isEqualTo(1);
    }

    @Test
    void onlyThoseWhoMay() {
        var owner = signUp("May");
        var p = new PropertyDesk(owner);
        var id = p.lease(p.a, p.person("Secret"));
        var staff = addMember(owner, "Staff");
        for (var path : List.of("payments", "refunds", "deposit/receive", "deposit/return", "deposit/keep", "charges", "invoice")) assertThat(staff.post("/api/property/leases/" + id + "/" + path, with("amount", 1)).status()).isIn(403, 404);
        for (var path : List.of("settings", "bills")) staff.get("/api/property/" + path).is(403);
        staff.get("/api/reports/property.income?from=" + MONTH + "&to=" + TODAY).is(403);
        staff.post("/api/property/bills", Map.of("post", true, "picks", List.of())).is(403);
        var stranger = signUp("Other");
        stranger.get("/api/property/leases/" + id).is(404);
        stranger.get("/api/property/units/" + p.a).is(404);
    }

    @Test
    void ownersVoteByTheirShareOfTheUnits() {
        var owner = signUp("Owners meet");
        var p = new PropertyDesk(owner);
        String half = p.person("Hanna Half"), other = p.person("Otto Other");
        // A and B belong to Lora, C to two people.
        int version = owner.get("/api/records/" + UNIT + "/" + p.c).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/" + UNIT + "/" + p.c, Map.of("version", version, "values", Map.of("owners", List.of(Map.of("contactId", half, "share", 50), Map.of("contactId", other, "share", 50))))).ok();
        var id = Fill.add(owner, MEETING, with("name", "Yearly meeting", "propertyId", p.house, "meetsAt", java.time.OffsetDateTime.now().plusDays(1).toString(), "quorum", 80,
                "topics", List.of(Map.of("name", "Paint", "needs", "HALF"), Map.of("name", "Lift", "needs", "TWO_THIRDS"), Map.of("name", "Sell the garden", "needs", "ALL"))));
        var road = "/api/property/meetings/" + id;
        p.act(MEETING, id, "call").ok();
        var view = owner.get(road).ok().body();
        assertThat(view.get("units").asInt()).isEqualTo(3);
        assertThat(view.get("voters")).hasSize(4);
        var topics = List.of(view.get("topics").get(0).get("id").asString(), view.get("topics").get(1).get("id").asString(), view.get("topics").get(2).get("id").asString());
        var yes = Map.of(topics.get(0), "YES", topics.get(1), "YES", topics.get(2), "YES");
        owner.put(road + "/votes", with("unitId", p.a, "contactId", half, "votes", yes)).is(404);
        owner.put(road + "/votes", with("unitId", p.a, "contactId", p.landlord, "votes", Map.of(topics.get(0), "MAYBE"))).is(422);
        owner.put(road + "/votes", with("unitId", p.a, "contactId", p.landlord, "votes", yes)).ok();
        view = owner.get(road).ok().body();
        assertThat(view.get("enough").asBoolean()).isFalse();
        assertThat(view.get("topics").get(0).get("winning").asBoolean()).isFalse();
        owner.put(road + "/votes", with("unitId", p.b, "contactId", p.landlord, "byName", "Her son", "votes", yes)).ok();
        owner.put(road + "/votes", with("unitId", p.c, "contactId", half, "votes", Map.of(topics.get(0), "NO", topics.get(1), "NO", topics.get(2), "YES"))).ok();
        view = owner.get(road).ok().body();
        assertThat(Books.number(view.get("present"))).isEqualByComparingTo("83.3");
        assertThat(Books.number(view.get("topics").get(1).get("no"))).isEqualByComparingTo("0.5");
        owner.post(road + "/close", Map.of("minutes", "We talked.")).is(409);
        everything().sql("UPDATE property.meeting SET meets_at = now() - interval '1 hour' WHERE id = ?::uuid").param(id).update();
        owner.post(road + "/close", Map.of("minutes", " ")).is(422);
        owner.post(road + "/close", Map.of("minutes", "We talked.")).ok();
        view = owner.get(road).ok().body();
        // Everybody who voted wants to sell the garden, but one half of a unit did not vote.
        assertThat(view.get("topics").valueStream().map(t -> t.get("passed").asBoolean())).containsExactly(true, true, false);
        owner.put(road + "/votes", with("unitId", p.c, "contactId", other, "votes", yes)).is(409);
        // A later sale changes nothing.
        version = owner.get("/api/records/" + UNIT + "/" + p.a).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/" + UNIT + "/" + p.a, Map.of("version", version, "values", Map.of("owners", List.of()))).ok();
        assertThat(owner.get(road).ok().body().get("topics")).isEqualTo(view.get("topics"));
        signUp("Other owners").get(road).is(404);
    }

    /** The long plan never lets the fund run empty, and the owner gets only rent that came in. */
    @Test
    void ownersSeeTheirShareAndWhatToSave() {
        var books = new Books(signUp("Statement"));
        var p = new PropertyDesk(books.owner);
        var owner = books.owner;
        var tenant = p.person("Tina Tenant");
        var id = p.lease(p.a, tenant);
        owner.post("/api/property/bills", Map.of("post", true, "picks", List.of(with("contact", tenant, "lease", id, "unit", p.a)))).ok();
        p.post(id, "payments", "amount", 1500, "accountId", books.account("1000")).ok();
        var repair = Fill.add(owner, "property.repair", Map.of("name", "Tap", "unitId", p.a, "cost", 100));
        p.act("property.repair", repair, "done").ok();
        var path = "/api/reports/property.owner_statement?ownerId=" + p.landlord + "&from=" + MONTH.minusMonths(2) + "&to=" + TODAY + "&fee=10";
        var rows = owner.get(path).ok().body().get("result").get("rows");
        assertThat(rows.size()).isEqualTo(4);
        assertThat(plainNumbers(rows.get(0).get("values"), 1)).containsExactly("100", "3000", "1500", "100", "150", "1250");
        owner.get(path + "0000").is(422);
        p.post(id, "payments", "amount", 1500, "accountId", books.account("1000")).ok();
        assertThat(plainNumbers(owner.get(path).ok().body().get("result").get("rows").get(0).get("values"), 3).getFirst()).isEqualTo("3000");

        int year = TODAY.getYear();
        Fill.add(owner, "property.big_work", Map.of("name", "Paint", "propertyId", p.house, "year", year + 1, "every", 2, "cost", 300));
        var roof = Fill.add(owner, "property.big_work", Map.of("name", "Roof", "propertyId", p.house, "year", year + 3, "cost", 1000));
        owner.post("/api/records/property.big_work", Map.of("name", "Bad", "propertyId", p.house, "year", 12, "cost", 1)).is(422);
        // Paint in the second and fourth year, the roof in the fourth: 1600 less the 100 that is there, over four years.
        var plan = owner.get("/api/reports/property.long_plan?propertyId=" + p.house + "&saved=100&years=4&rise=0").ok().body().get("result").get("rows");
        assertThat(plan.size()).isEqualTo(5);
        assertThat(plainNumbers(plan.get(3).get("values"), 2)).containsExactly("1300", "375", "0");
        assertThat(plan.get(3).get("values").get(1).asString()).isEqualTo("Paint, Roof");
        p.act("property.big_work", roof, "done").ok();
        assertThat(owner.get("/api/records/property.big_work/" + roof).ok().body().get("record").get("archived").asBoolean()).isTrue();
        addMember(owner, "Staff").get("/api/reports/property.long_plan?propertyId=" + p.house).is(403);
    }

    private static List<String> plainNumbers(tools.jackson.databind.JsonNode values, int from) {
        var found = new java.util.ArrayList<String>();
        for (int i = from; i < values.size(); i++) found.add(new BigDecimal(values.get(i).asString()).stripTrailingZeros().toPlainString());
        return found;
    }

    @Test
    void aShopPaysAPartOfWhatItSells() {
        var p = new PropertyDesk(signUp("Mall"));
        var plain = p.lease(p.a, p.person("Home"));
        var lease = p.lease(p.b, p.person("Shop"), "salesPercent", 5, "salesFree", 1000);
        var before = p.charged(lease);
        var type = "property.shop_sales";
        var end = MONTH.plusMonths(1).minusDays(1);
        p.owner.post("/api/records/" + type, Map.of("leaseId", plain, "fromDate", MONTH, "toDate", end, "sales", 5000)).is(422);
        p.owner.post("/api/records/" + type, Map.of("leaseId", lease, "fromDate", MONTH.plusDays(1), "toDate", end, "sales", 5000)).is(422);
        var sales = Fill.add(p.owner, type, Map.of("leaseId", lease, "fromDate", MONTH, "toDate", end, "sales", 5000));
        p.owner.post("/api/records/" + type, Map.of("leaseId", lease, "fromDate", MONTH, "toDate", end, "sales", 1)).is(422);
        p.act(type, sales, "charge").ok();
        // 5% of the 4000 above the free 1000.
        assertThat(p.charged(lease).subtract(before)).isEqualByComparingTo("200");
        p.act(type, sales, "back").ok();
        assertThat(p.charged(lease)).isEqualByComparingTo(before);
        p.act(type, sales, "charge").ok();
        assertThat(p.charged(lease).subtract(before)).isEqualByComparingTo("200");
    }

    @Test
    void aCommitteeHasOneLeader() {
        var p = new PropertyDesk(signUp("Committee"));
        var ann = p.person("Ann");
        var bob = p.person("Bob");
        var values = with("name", "Committee", "propertyId", p.house, "startsOn", MONTH, "people", List.of(with("contactId", ann, "role", "CHAIR"), with("contactId", bob, "role", "CHAIR")));
        assertThat(p.owner.post("/api/records/property.committee", values).is(422).body().toString()).contains("Only one person");
        values.put("people", List.of(with("contactId", ann, "role", "CHAIR", "leftOn", MONTH.plusDays(5)), with("contactId", bob, "role", "CHAIR")));
        p.owner.post("/api/records/property.committee", values).ok();
    }

    @Test
    void anAgentGetsABillForTheTenantTheyFound() {
        var p = new PropertyDesk(signUp("Agents"));
        var lease = p.lease(p.a, p.person("Tenant"));
        var rent = amount(p.owner.get("/api/records/property.lease/" + lease).ok().body().get("record").get("values"), "rent");
        var agent = Fill.add(p.owner, "contacts.contact", Map.of("name", "Finder", "kind", "ORGANISATION"));
        var fee = Fill.add(p.owner, "property.agent_fee", Map.of("contactId", agent, "leaseId", lease, "basis", "PERCENT", "value", 5));
        var path = "/api/records/property.agent_fee/" + fee;
        assertThat(amount(p.owner.get(path).ok().body().get("record").get("values"), "amount")).isEqualByComparingTo(rent.multiply(new BigDecimal("0.6")));
        p.act("property.agent_fee", fee, "bill").is(409);
        var card = p.owner.get("/api/records/contacts.contact/" + agent).ok().body().get("record");
        p.owner.put("/api/records/contacts.contact/" + agent, Map.of("version", card.get("version").asInt(), "values", Map.of("supplier", true))).ok();
        p.act("property.agent_fee", fee, "bill").ok();
        var bill = p.owner.get(path).ok().body().get("record").get("values").get("billId").asString();
        assertThat(amount(p.owner.get("/api/records/accounting.bill/" + bill).ok().body().get("record").get("values"), "total")).isEqualByComparingTo(rent.multiply(new BigDecimal("0.6")));
        p.act("property.agent_fee", fee, "bill").is(409);
    }

    @Test
    void aUnitIsSoldInPartsAndHandedOver() {
        var owner = signUp("Unit sales");
        var books = new Books(owner);
        var p = new PropertyDesk(owner);
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
        var buyer = p.person("Bea Buyer");
        assertThat(owner.post("/api/records/property.sale", Map.of("unitId", p.a, "contactId", buyer, "price", 1000, "soldOn", today.toString(), "instalments", List.of(Map.of("text", "All", "dueOn", today.toString(), "amount", 900)))).status()).isEqualTo(422);
        var sale = Fill.add(owner, "property.sale", Map.of("unitId", p.a, "contactId", buyer, "price", 1000, "down", 100, "parts", 7, "everyMonths", 1, "soldOn", today.toString()));
        var lines = p.values("property.sale", sale).get("instalments");
        assertThat(lines.size()).isEqualTo(8);
        assertThat(lines.valueStream().map(l -> Books.number(l.get("amount"))).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add)).isEqualByComparingTo("1000");
        var other = Fill.add(owner, "property.sale", Map.of("unitId", p.a, "contactId", p.person("Late Buyer"), "price", 900, "soldOn", today.toString()));
        p.act("property.sale", sale, "book").ok();
        assertThat(p.act("property.sale", other, "book").status()).as("one buyer for one unit").isEqualTo(409);
        var view = owner.get("/api/m/property/sales/" + sale).ok().body();
        assertThat(Books.number(view.get("billed"))).as("only the booking money is due").isEqualByComparingTo("100");
        java.util.function.Function<String, java.math.BigDecimal> balance = code -> everything().sql("SELECT coalesce(sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id WHERE a.company_id = ? AND a.code = ?").params(owner.companyId(), code).query(java.math.BigDecimal.class).single();
        assertThat(balance.apply("2350")).isEqualByComparingTo("100");
        assertThat(balance.apply("4150")).isZero();

        // Another buyer takes over once the first has paid.
        var next = p.person("New Buyer");
        assertThat(owner.post("/api/m/property/sales/" + sale + "/transfer", Map.of("contactId", next)).status()).isEqualTo(409);
        books.post("accounting.receipt", Map.of("contactId", buyer, "date", today.toString(), "amount", 100, "accountId", books.account("1020"), "lines", List.of(Map.of("documentId", view.get("parts").get(0).get("invoiceId").asString(), "amount", 100))));
        owner.post("/api/m/property/sales/" + sale + "/transfer", Map.of("contactId", next, "reason", "Moved abroad")).ok();
        p.act("property.sale", sale, "handover").ok();
        assertThat(balance.apply("2350")).isZero();
        assertThat(balance.apply("4150")).isEqualByComparingTo("1000");
        assertThat(p.values("property.unit", p.a).get("owners").get(0).get("contactId").asString()).isEqualTo(next);

        // A cancelled sale is taken back, except what the company keeps.
        var second = Fill.add(owner, "property.sale", Map.of("unitId", p.b, "contactId", buyer, "price", 500, "soldOn", today.toString(), "down", 500, "kept", 50));
        p.act("property.sale", second, "book").ok();
        p.act("property.sale", second, "cancel").ok();
        assertThat(balance.apply("2350")).isZero();
        assertThat(balance.apply("4150")).isEqualByComparingTo("1050");
        assertThat(owner.get("/api/reports/property.sales").ok().body().get("result").get("rows").size()).isEqualTo(2);
        books.check();
    }

    @Test
    void aRoomIsLetByTheBed() {
        var p = new PropertyDesk(signUp("Hostel"));
        var room = p.unit("Room 7", 30);
        var url = "/api/property/units/" + room;
        p.owner.post(url + "/beds", with("count", 0)).is(422);
        p.owner.post(url + "/beds", with("count", 3, "rent", 200)).ok();
        var beds = p.owner.get(url).ok().body().get("beds");
        assertThat(beds.size()).isEqualTo(3);
        assertThat(beds.get(2).get("name").asString()).isEqualTo("Room 7, bed 3");
        var ann = p.person("Ann Bed");
        assertThat(p.owner.post("/api/records/" + LEASE, with("unitId", room, "contactId", ann, "startsOn", TODAY.toString(), "billFrom", TODAY.toString(), "rent", 900)).is(422).body().toString()).contains("let by the bed");
        p.lease(beds.get(0).get("id").asString(), ann);
        p.lease(beds.get(1).get("id").asString(), p.person("Bob Bed"));
        assertThat(p.owner.get(url).ok().body().get("beds").get(0).get("tenant").asString()).isEqualTo("Ann Bed");
        assertThat(p.owner.get("/api/property/vacant").ok().body().toString()).contains("Room 7, bed 3").doesNotContain("Room 7, bed 1").doesNotContain("\"Room 7\"");
        p.owner.post("/api/records/" + UNIT + "/" + room + "/archive").is(409);
        p.owner.post(url + "/beds", with("count", 1)).ok();

        // The owner pays for the empty beds, and the room pays as much as another flat of its size.
        var other = p.unit("Flat 30", 30);
        var cost = p.cost(p.rule("SIZE", "emptyPays", true), "amount", 800);
        var parts = p.division(cost).get("parts");
        var room7 = BigDecimal.ZERO;
        for (var part : parts) if (part.toString().contains("Room 7")) room7 = room7.add(new BigDecimal(part.get("amount").asString()));
        var flat = BigDecimal.ZERO;
        for (var part : parts) if (part.toString().contains("Flat 30")) flat = flat.add(new BigDecimal(part.get("amount").asString()));
        assertThat(room7).isEqualByComparingTo(flat);
        assertThat(parts.toString()).contains("Ann Bed");
        assertThat(other).isNotNull();

        // The meter of the room is paid by both, for the days they had a bed.
        var tariff = Fill.add(p.owner, TARIFF, with("name", "Power", "kind", "ELECTRICITY", "measure", "kWh", "steps", List.of(with("price", 2))));
        var meter = Fill.add(p.owner, METER, with("name", "E7", "propertyId", p.house, "unitId", room, "tariffId", tariff, "startValue", 0, "startDate", MONTH.minusMonths(1)));
        var reading = Fill.add(p.owner, READING, Map.of("meterId", meter, "date", MONTH.minusDays(1), "value", 100));
        p.act(READING, reading, "charge").ok();
        var paid = everything().sql("SELECT string_agg(amount::text, ' ') FROM property.charge WHERE reading_id = ?::uuid").param(reading).query(String.class).single();
        assertThat(paid.split(" ")).hasSize(2).allSatisfy(a -> assertThat(new BigDecimal(a)).isEqualByComparingTo("100"));
    }

    @Test
    void residentsSeeTheCostsButNotWhoPays() {
        var p = new PropertyDesk(signUp("Open books"));
        p.lease(p.a, p.person("Secret Sharer"));
        var cost = p.cost(p.rule("SIZE"), "amount", "100.01");
        var place = p.values(COST, cost).get("propertyId").asString();
        var path = "/api/property/properties/" + place + "/accounts";
        assertThat(p.owner.get(path).ok().body().get("url").isNull()).isTrue();
        var url = p.owner.post(path, Map.of()).ok().body().get("url").asString();
        var page = "/api/open/property/" + url.substring(url.lastIndexOf('/') + 1);
        assertThat(new Browser().get(page).ok().body().get("costs")).as("not shared yet").isEmpty();
        p.act(COST, cost, "approve").ok();
        p.act(COST, cost, "share").ok();
        var seen = new Browser().get(page).ok().body();
        assertThat(seen.get("costs").get(0).get("amount").asString()).contains("100.01");
        assertThat(seen.get("total").asString()).contains("100.01");
        assertThat(seen.toString()).doesNotContain("Secret Sharer").doesNotContain("Lora Lord");
        p.owner.delete(path).ok();
        new Browser().get(page).is(404);
    }
}
