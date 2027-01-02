package com.modulyard;

import static com.modulyard.SubscriptionsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.Actor;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.internal.jobs.JobWorker;
import com.modulyard.subscriptions.CustomerPage;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class SubscriptionsTest extends IntegrationTest {

    @Autowired JobWorker worker;
    @Autowired List<Connections.Listener> paymentListeners;
    @Autowired CustomerPage customerPage;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;

    private static <T> List<T> together(int people, java.util.function.IntFunction<T> work) throws Exception {
        var start = new CyclicBarrier(people);
        try (var pool = Executors.newFixedThreadPool(people)) {
            var all = new ArrayList<Callable<T>>();
            for (int i = 0; i < people; i++) {
                int me = i;
                all.add(() -> {
                    start.await();
                    return work.apply(me);
                });
            }
            var found = new ArrayList<T>();
            for (var f : pool.invokeAll(all)) found.add(f.get());
            return found;
        }
    }

    private static int count(String table, SubscriptionsDesk d) { return everything().sql("SELECT count(*) FROM " + table + " WHERE company_id = ?").param(d.owner.companyId()).query(Integer.class).single(); }

    private static List<String> subjects(String email) { return everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? ORDER BY id").param(email).query(String.class).list(); }

    private static String mail(String email) { return everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(email).query(String.class).single(); }

    // ---- one period, one bill

    @Test
    void everyPeriodIsBilledOnceAndTheDayStaysTheSame() throws Exception {
        var d = new SubscriptionsDesk(signUp("Periods"));
        var id = d.start(d.fixed("Team", 310), "2026-01-31");
        assertThat(d.bills(id)).containsExactly("2026-01-31 2026-02-27 310");
        d.morning("2026-02-27", worker);
        assertThat(d.bills(id)).hasSize(1);
        d.morning("2026-02-28", worker);
        d.morning("2026-02-28", worker);
        assertThat(d.bills(id)).containsExactly("2026-01-31 2026-02-27 310", "2026-02-28 2026-03-30 310");

        // The computer was off for three months, and then the morning runs in several places at once.
        on("2026-06-01", () -> {
            try {
                together(4, i -> {
                    d.owner.daily();
                    return i;
                });
                together(4, i -> {
                    worker.runWaiting();
                    return i;
                });
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertThat(d.bills(id)).containsExactly("2026-01-31 2026-02-27 310", "2026-02-28 2026-03-30 310", "2026-03-31 2026-04-29 310", "2026-04-30 2026-05-30 310", "2026-05-31 2026-06-29 310");
        assertThat(d.text(id, "nextOn")).isEqualTo("2026-06-30");
        assertThat(count("accounting.invoice", d)).isEqualTo(5);

        // They are real invoices, posted and with the period on the line.
        var bill = d.overview(id).get("bills").get(0);
        var invoice = d.record("accounting.invoice", bill.get("invoiceId").asString()).get("values");
        assertThat(invoice.get("state").asString()).isEqualTo("OPEN");
        assertThat(invoice.get("reference").asString()).isEqualTo(d.text(id, "number"));
        assertThat(invoice.get("lines").get(0).get("description").asString()).startsWith("Team (price version 1), ");

        // Even code that forgets every rule is stopped by the database.
        assertThatThrownBy(() -> everything().sql("INSERT INTO subscriptions.bill (company_id, subscription_id, kind, round, starts_on, ends_on, made_on, net, tax, rounding, total, discounted) SELECT company_id, subscription_id, kind, round, starts_on, ends_on, made_on, net, tax, rounding, total, discounted FROM subscriptions.bill WHERE subscription_id = ?::uuid LIMIT 1").param(id).update())
                .hasMessageContaining("one_bill_for_each_period");
    }

    @Test
    void startingTwiceBillsOnce() throws Exception {
        var d = new SubscriptionsDesk(signUp("Clicks"));
        var id = d.draft(d.fixed("Team", 100), java.time.LocalDate.now().toString());
        assertThat(together(5, i -> d.act(id, "start").status())).containsOnlyOnce(200);
        assertThat(d.bills(id)).hasSize(1);
        var version = d.version(id);
        var other = d.fixed("Bigger", 200);
        var statuses = together(4, i -> d.owner.post("/api/m/subscriptions/" + id + "/change", with("version", version, "change", with("planId", other))).status());
        assertThat(statuses).containsOnlyOnce(200);
        assertThat(d.bills(id)).hasSize(2);
    }

    @Test
    void oneThatCannotBeBilledDoesNotHoldUpTheOthers() {
        var d = new SubscriptionsDesk(signUp("Closed"));
        var plan = d.fixed("Team", 100);
        var first = d.start(plan, "2026-01-10");
        var second = d.start(plan, "2026-01-10");
        // Something broken stops only its own subscription.
        everything().sql("UPDATE subscriptions.subscription SET anchor = NULL WHERE id = ?::uuid").param(first).update();
        d.morning("2026-02-10", worker);
        assertThat(d.bills(second)).hasSize(2);
        assertThat(everything().sql("SELECT count(*) FROM subscriptions.bill WHERE subscription_id = ?::uuid").param(first).query(Integer.class).single()).isEqualTo(1);
        assertThat(d.text(first, "nextOn")).isEqualTo("2026-02-10");
    }

    // ---- prices

    @Test
    void pricesForPeopleStepsAndUsage() {
        var d = new SubscriptionsDesk(signUp("Prices"));
        var seats = d.plan("Seats");
        d.price(seats, "kind", "PERSON", "basePrice", 50, "stepping", "GRADUATED", "included", 2, "steps", List.of(with("upTo", 5, "price", 10), with("price", 8)));
        // 50 fixed, 2 included, 5 at 10 and 3 at 8.
        assertThat(d.bills(d.start(seats, "2026-03-01", "people", 10))).containsExactly("2026-03-01 2026-03-31 124");
        var volume = d.plan("Volume");
        d.price(volume, "kind", "PERSON", "stepping", "VOLUME", "steps", List.of(with("upTo", 5, "price", 10), with("price", 8)));
        assertThat(d.bills(d.start(volume, "2026-03-01", "people", 10))).containsExactly("2026-03-01 2026-03-31 80");

        var cloud = d.plan("Cloud");
        d.price(cloud, "kind", "USAGE", "basePrice", 20, "unit", "GB", "included", 100, "unitPrice", "0.5");
        var id = d.start(cloud, "2026-03-01");
        var number = d.text(id, "number");
        on("2026-03-20", () -> {
            d.use(number, "a", "GB", 90, "2026-03-05T10:00:00Z").ok();
            d.use(number, "b", "gb", "60.5", "2026-03-20T03:00:00Z").ok();
            assertThat(d.use(number, "c", "GB", 1, "2026-03-22T03:00:00Z").is(422).body().toString()).contains("still to come");
            assertThat(d.use(number, "c", "messages", 1, null).is(422).body().toString()).contains("It counts GB.");
            assertThat(d.use("SUB-404", "c", "GB", 1, null).is(422).body().toString()).contains("There is no subscription");
            assertThat(plain(d.overview(id).get("next").get("total"))).isEqualTo("45.25");
        });
        d.morning("2026-04-01", worker);
        var bill = d.overview(id).get("bills").get(0);
        assertThat(lines(bill)).satisfiesExactly(l -> assertThat(l).startsWith("USAGE 25.25 Cloud (price version 1), 150.5 GB used, 100 included"), l -> assertThat(l).startsWith("TIME 20 Cloud (price version 1), fixed part"));
        // An event that comes late is on the next bill.
        on("2026-04-02", () -> d.use(number, "late", "GB", 200, "2026-03-30T10:00:00Z").ok());
        d.morning("2026-05-01", worker);
        assertThat(d.bills(id)).containsExactly("2026-03-01 2026-03-31 20", "2026-04-01 2026-04-30 45.25", "2026-05-01 2026-05-31 70");
    }

    @Test
    void usageCountsOnceHoweverOftenItIsSent() throws Exception {
        var d = new SubscriptionsDesk(signUp("Usage"));
        var plan = d.plan("Cloud");
        d.price(plan, "kind", "USAGE", "unit", "GB", "unitPrice", 1);
        var id = d.start(plan, "2026-03-01");
        on("2026-03-10", () -> {
            try {
                var answers = together(8, i -> d.use(id, "same", "GB", 5, "2026-03-10T01:00:00Z").ok().body());
                assertThat(answers.stream().mapToInt(a -> a.get("counted").asInt()).sum()).isEqualTo(1);
                assertThat(answers.stream().mapToInt(a -> a.get("repeated").asInt()).sum()).isEqualTo(7);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            assertThat(d.use(id, "same", "GB", 6, null).is(422).body().toString()).contains("used before for something else");
            // Twice in one list, and one that is wrong stops the whole list.
            var event = with("id", "two", "subscription", id, "unit", "GB", "quantity", 2);
            assertThat(d.owner.post("/api/m/subscriptions/usage", Map.of("events", List.of(event, event))).ok().body().get("counted").asInt()).isEqualTo(1);
            d.owner.post("/api/m/subscriptions/usage", Map.of("events", List.of(with("id", "three", "subscription", id, "unit", "GB", "quantity", 2), with("id", "four", "subscription", id, "unit", "GB", "quantity", -2)))).is(422);
            assertThat(plain(d.overview(id).get("usage").get(0).get("used"))).isEqualTo("7");
        });
        d.morning("2026-04-01", worker);
        assertThat(d.bills(id).getLast()).isEqualTo("2026-04-01 2026-04-30 7");
        // Still known after it was billed, and also after the subscription ended.
        on("2026-04-02", () -> {
            d.ask(id, "cancel", "now", true).ok();
            assertThat(d.use(id, "same", "GB", 5, null).ok().body().get("repeated").asInt()).isEqualTo(1);
            d.use(id, "new", "GB", 5, null).is(422);
        });
    }

    // ---- changes

    @Test
    void aChangeIsPaidToTheDayAndThePreviewIsTheBill() {
        var d = new SubscriptionsDesk(signUp("Upgrade"));
        var small = d.fixed("Small", 310);
        var big = d.fixed("Big", 620);
        var id = d.start(small, "2026-01-01");
        on("2026-01-11", () -> {
            var preview = d.preview(id, "planId", big);
            // 21 of 31 days: 210 back and 420 more.
            assertThat(plain(preview.get("bill").get("total"))).isEqualTo("210");
            assertThat(lines(preview.get("bill"))).satisfiesExactly(l -> assertThat(l).startsWith("CREDIT -210 Unused time given back: Small (price version 1), 21 of 31 days"), l -> assertThat(l).startsWith("TIME 420 Big (price version 1), 620.00 for 21 of 31 days"));
            assertThat(plain(preview.get("monthlyBefore"))).isEqualTo("310");
            assertThat(plain(preview.get("monthlyAfter"))).isEqualTo("620");
            assertThat(d.ask(id, "change", "change", with("planId", big), "expected", 200).is(409).body().toString()).contains("The amount is different now");
            d.ask(id, "change", "change", with("planId", big), "expected", preview.get("bill").get("total")).ok();
            assertThat(lines(d.overview(id).get("bills").get(0))).isEqualTo(lines(preview.get("bill")));
            assertThat(d.change(id, "planId", big).is(409).body().toString()).contains("Nothing is different");
        });
        // Back again after ten more days: only what was paid for the rest comes back, and it pays the next invoice.
        on("2026-01-21", () -> d.change(id, "planId", small).ok());
        // 11 days: 620 * 11 / 31 = 220 back, 110 more.
        assertThat(d.bills(id)).containsExactly("2026-01-01 2026-01-31 310", "2026-01-11 2026-01-31 210", "2026-01-21 2026-01-31 -110");
        var credit = d.overview(id).get("bills").get(0);
        assertThat(credit.get("document").asString()).isEqualTo("CREDIT");
        d.pay(d.overview(id).get("bills").get(2));
        d.morning("2026-02-01", worker);
        assertThat(d.bills(id)).hasSize(4).last().isEqualTo("2026-02-01 2026-02-28 310");
        var paid = everything().sql("SELECT sum(total) FILTER (WHERE kind = 'NORMAL') - sum(total) FILTER (WHERE kind = 'CREDIT') FROM accounting.invoice WHERE company_id = ?").param(d.owner.companyId()).query(java.math.BigDecimal.class).single();
        assertThat(paid).isEqualByComparingTo("720");
        assertThat(d.movements()).containsExactly("NEW 310 2026-01-01", "GROWTH 310 2026-01-11", "REDUCTION -310 2026-01-21");
    }

    @Test
    void creditLeftOverPaysTheNextInvoice() {
        var d = new SubscriptionsDesk(signUp("Credit"));
        var big = d.fixed("Big", 620);
        var small = d.fixed("Small", 62);
        var id = d.start(big, "2026-01-01");
        d.pay(d.overview(id).get("bills").get(0));
        on("2026-01-11", () -> d.change(id, "planId", small).ok());
        assertThat(d.bills(id).getLast()).isEqualTo("2026-01-11 2026-01-31 -378");
        d.morning("2026-02-01", worker);
        assertThat(d.overview(id).get("bills").get(0).get("state").asString()).isEqualTo("PAID");
        assertThat(plain(d.overview(id).get("bills").get(1).get("balance"))).isEqualTo("316");
    }

    @Test
    void peopleAddOnsAndAnotherPeriod() {
        var d = new SubscriptionsDesk(signUp("Seats"));
        var team = d.plan("Team");
        d.price(team, "kind", "PERSON", "unitPrice", 31);
        var help = d.plan("Help", "kind", "ADD_ON");
        d.price(help, "basePrice", 62, "setupFee", 15);
        var yearly = d.plan("Team, yearly", "unit", "YEAR");
        d.price(yearly, "kind", "PERSON", "unitPrice", 365);
        var id = d.start(team, "2026-01-01", "people", 2);
        on("2026-01-31", () -> {
            // The last day: one of 31 days for the third person, and for the add-on with its set-up fee.
            assertThat(lines(d.preview(id, "people", 3).get("bill"))).satisfiesExactly(l -> assertThat(l).startsWith("CREDIT -2 "), l -> assertThat(l).startsWith("TIME 3 Team (price version 1), 3 x 31.00 for 1 of 31 days"));
            d.change(id, "addOns", List.of(with("planId", help, "quantity", 2))).ok();
            assertThat(d.bills(id).getLast()).isEqualTo("2026-01-31 2026-01-31 19");
            assertThat(d.change(id, "addOns", List.of(with("planId", team))).is(422).body().toString()).contains("Choose an add-on");
            assertThat(d.change(id, "planId", yearly).is(422).body().toString()).contains("Both have to be the same");
        });
        d.morning("2026-02-01", worker);
        assertThat(d.bills(id).getLast()).isEqualTo("2026-02-01 2026-02-28 186");
        // Another length starts a new period today. 18 of 28 days come back.
        on("2026-02-11", () -> d.change(id, "planId", yearly, "addOns", List.of()).ok());
        assertThat(d.bills(id).getLast()).isEqualTo("2026-02-11 2027-02-10 610.43");
        assertThat(plain(d.values(id).get("monthly"))).isEqualTo("60.83");
    }

    @Test
    void taxOfTwoKindsStaysRightInTheBooks() {
        var d = new SubscriptionsDesk(signUp("Tax"));
        var taxed = new Taxed(d);
        var id = d.start(taxed.plan("Full", 310, "VAT 15%"), "2026-01-01");
        assertThat(d.bills(id).getLast()).endsWith(" 356.5");
        var other = taxed.plan("Low", 620, "VAT 5%");
        on("2026-01-11", () -> d.change(id, "planId", other).ok());
        // 420 with 5%, less 210 with 15%.
        assertThat(d.bills(id).getLast()).isEqualTo("2026-01-11 2026-01-31 199.5");
        assertThat(everything().sql("SELECT coalesce(sum(debit), 0) - coalesce(sum(credit), 0) FROM accounting.entry_line WHERE company_id = ?").param(d.owner.companyId()).query(java.math.BigDecimal.class).single()).isEqualByComparingTo("0");

        // Prices that include the tax bring in less each month.
        d.settings("taxIncluded", true).ok();
        var included = d.start(taxed.plan("Included", 115, "VAT 15%"), "2026-01-01");
        assertThat(d.bills(included).getLast()).endsWith(" 115");
        assertThat(plain(d.values(included).get("monthly"))).isEqualTo("100");
    }

    private record Taxed(SubscriptionsDesk d) {
        String plan(String name, int price, String tax) {
            var group = d.owner.post("/api/records/catalogue.tax_group/find", Map.of("filters", List.of(Map.of("field", "name", "operator", "is", "value", tax)))).ok().body().get("rows").get(0).get("id").asString();
            var item = Fill.add(d.owner, "catalogue.item", with("name", name, "kind", "SERVICE", "state", "ACTIVE", "unitId", Fill.add(d.owner, "catalogue.unit", Map.of("name", name, "symbol", name)), "taxGroupId", group));
            return d.fixed(name, price, "itemId", item);
        }
    }

    // ---- trials, fees and coupons

    @Test
    void trialSetUpFeeAndCoupon() {
        var d = new SubscriptionsDesk(signUp("Trial"));
        var email = newEmail();
        var plan = d.plan("Team", "trialDays", 10);
        d.price(plan, "kind", "USAGE", "basePrice", 200, "unit", "GB", "unitPrice", 1, "setupFee", 50);
        var coupon = Fill.add(d.owner, COUPON, with("code", "half", "percent", 50, "periods", 1, "mostUses", 1));
        var id = d.start(plan, "2026-01-01", "contactId", d.customer("Ann", email), "couponId", coupon);
        assertThat(d.text(id, "state")).isEqualTo("TRIAL");
        assertThat(d.bills(id)).isEmpty();
        assertThat(mail(email)).contains("Your free trial of Team has started.").contains("/open/subscriptions/");
        on("2026-01-05", () -> d.use(id, "trial", "GB", 500, "2026-01-04T10:00:00Z").ok());
        assertThat(plain(d.overview(id).get("next").get("total"))).isEqualTo("150");
        d.morning("2026-01-05", worker);
        d.morning("2026-01-06", worker);
        assertThat(subjects(email)).containsExactly("Your subscription has started: Team", "Your free trial ends soon: Team");
        assertThat(mail(email)).contains("we bill BDT 150.00");
        d.morning("2026-01-11", worker);
        d.morning("2026-02-11", worker);
        // Usage in the trial is free, the fee comes once, and the coupon counts for one period.
        assertThat(d.bills(id)).containsExactly("2026-01-11 2026-02-10 150", "2026-02-11 2026-03-10 200");
        assertThat(d.movements()).containsExactly("NEW 200 2026-01-11");

        var second = d.draft(plan, "2026-01-01", "couponId", coupon);
        assertThat(d.act(second, "start").is(409).body().toString()).contains("used as often as it can be");
        assertThat(d.edit(COUPON, coupon, "percent", 10).is(422).body().toString()).contains("Make a new one instead");

        // An amount off, for ever, counts in the monthly income too.
        var always = Fill.add(d.owner, COUPON, with("code", "ALWAYS", "amount", 30));
        var third = d.start(d.fixed("Plain", 100), "2026-01-01", "couponId", always);
        assertThat(lines(d.overview(third).get("bills").get(0))).anyMatch(l -> l.startsWith("COUPON -30 Coupon ALWAYS"));
        assertThat(plain(d.values(third).get("monthly"))).isEqualTo("70");
    }

    // ---- pause, resume, cancel

    @Test
    void pauseResumeAndCancel() {
        var d = new SubscriptionsDesk(signUp("Stop"));
        var email = newEmail();
        var plan = d.fixed("Team", 310);
        var id = d.start(plan, "2026-01-01", "contactId", d.customer("Ann", email));
        on("2026-01-11", () -> d.ask(id, "pause", "now", true, "resumeOn", "2026-02-15").ok());
        assertThat(d.bills(id).getLast()).isEqualTo("2026-01-01 2026-01-11 -210");
        assertThat(d.text(id, "state")).isEqualTo("PAUSED");
        d.morning("2026-02-14", worker);
        assertThat(d.bills(id)).hasSize(2);
        d.morning("2026-02-15", worker);
        assertThat(d.bills(id).getLast()).isEqualTo("2026-02-15 2026-03-14 310");
        assertThat(d.text(id, "state")).isEqualTo("ACTIVE");

        // Stopping and starting on one day costs nothing extra.
        on("2026-02-20", () -> {
            d.ask(id, "pause", "now", true).ok();
            d.act(id, "resume").ok();
            assertThat(d.bills(id)).hasSize(5);
            d.ask(id, "pause", "now", true).ok();
            d.act(id, "resume").ok();
            assertThat(d.bills(id).getLast()).isEqualTo("2026-02-20 2026-03-19 310");
        });

        // At the end of the period: nothing changes until then, and it can be taken back.
        on("2026-03-01", () -> {
            d.ask(id, "cancel", "now", false, "reason", "Too dear").ok();
            assertThat(d.change(id, "people", 2).is(409).body().toString()).contains("Keep going");
            d.act(id, "keep").ok();
            d.ask(id, "cancel", "now", false, "reason", "Too dear").ok();
        });
        assertThat(d.text(id, "state")).isEqualTo("ACTIVE");
        int before = d.bills(id).size();
        d.morning("2026-03-20", worker);
        assertThat(d.text(id, "state")).isEqualTo("ENDED");
        assertThat(d.text(id, "endReason")).isEqualTo("Too dear");
        assertThat(d.bills(id)).hasSize(before);
        d.morning("2026-04-20", worker);
        assertThat(d.bills(id)).hasSize(before);
        assertThat(subjects(email)).contains("Your subscription will end: Team", "Your subscription goes on: Team", "Your subscription has ended: Team");
        assertThat(d.edit(SUBSCRIPTION, id, "note", "x").status()).isEqualTo(422);

        assertThat(d.movements()).containsExactly("NEW 310 2026-01-01", "LOST -310 2026-01-11", "RETURNED 310 2026-02-15", "LOST -310 2026-02-20", "RETURNED 310 2026-02-20", "LOST -310 2026-02-20", "RETURNED 310 2026-02-20", "LOST -310 2026-03-20");
    }

    @Test
    void afterTheStartOnlyTheButtonsChangeIt() {
        var d = new SubscriptionsDesk(signUp("Locked"));
        var plan = d.fixed("Team", 100);
        var price = d.values(d.start(plan, "2026-01-01")).get("priceId").asString();
        var id = d.start(plan, "2026-01-01");
        assertThat(d.edit(SUBSCRIPTION, id, "people", 5).is(422).body().toString()).contains("Use the buttons");
        assertThat(d.edit(SUBSCRIPTION, id, "addOns", List.of(with("planId", d.fixed("More", 5, "kind", "ADD_ON"), "quantity", 1))).status()).isEqualTo(422);
        d.edit(SUBSCRIPTION, id, "note", "Pays late", "payRef", "card-1").ok();
        assertThat(d.edit(PRICE, price, "basePrice", 1).is(422).body().toString()).contains("Add a new version instead");
        assertThat(d.edit(PLAN, plan, "unit", "YEAR").is(422).body().toString()).contains("Customers use this plan");
        d.owner.post("/api/records/" + SUBSCRIPTION + "/" + id + "/archive").is(409);
        d.owner.post("/api/records/" + SUBSCRIPTION, with("contactId", d.customer(), "planId", d.plan("Empty"), "startsOn", "2026-01-01")).is(422);
        d.owner.post("/api/records/" + PRICE, with("planId", plan, "kind", "USAGE", "startsOn", "2026-01-01")).is(422);
        d.owner.post("/api/records/" + PRICE, with("planId", plan, "kind", "PERSON", "stepping", "VOLUME", "startsOn", "2026-01-01", "steps", List.of(with("upTo", 5, "price", 1), with("upTo", 3, "price", 1), with("price", 1)))).is(422);
    }

    // ---- price versions

    @Test
    void aNewPriceChangesOnlyTheChosenOnes() {
        var d = new SubscriptionsDesk(signUp("Versions"));
        var plan = d.fixed("Team", 100);
        String stays = d.start(plan, "2026-01-01"), moves = d.start(plan, "2026-01-01");
        var version = d.price(plan, "basePrice", 150);
        assertThat(d.values(d.start(plan, "2026-01-01")).get("priceId").asString()).isEqualTo(version);
        d.morning("2026-02-01", worker);
        assertThat(d.bills(stays).getLast()).endsWith(" 100");

        var list = d.owner.get("/api/m/subscriptions/prices/" + version + "/customers").ok().body();
        assertThat(list.get("total").asInt()).isEqualTo(2);
        assertThat(plain(list.get("rows").get(0).get("before")) + " " + plain(list.get("rows").get(0).get("after"))).isEqualTo("100 150");
        on("2026-02-10", () -> d.owner.post("/api/m/subscriptions/prices/" + version + "/move", Map.of("ids", List.of(moves))).ok());
        assertThat(d.owner.get("/api/m/subscriptions/prices/" + version + "/customers").ok().body().get("total").asInt()).isEqualTo(1);
        // Nothing before the next period.
        assertThat(d.bills(moves)).hasSize(2);
        assertThat(plain(d.overview(moves).get("next").get("total"))).isEqualTo("150");
        d.morning("2026-03-01", worker);
        assertThat(d.bills(stays).getLast()).endsWith(" 100");
        assertThat(d.bills(moves).getLast()).endsWith(" 150");
        assertThat(d.movements()).endsWith("GROWTH 50 2026-03-01");
        var prices = d.owner.get("/api/m/subscriptions/plans/" + plan + "/prices").ok().body();
        assertThat(prices.get(0).get("customers").asInt()).isEqualTo(2);
        assertThat(prices.get(0).get("current").asBoolean()).isTrue();
    }

    // ---- getting paid

    @Test
    void moneyIsCollectedOnceAndTheInvoiceIsPaid() {
        var d = new SubscriptionsDesk(signUp("Collect"));
        d.connect("NOTHING");
        var id = d.start(d.fixed("Team", 100), "2026-01-01", "payRef", "customer-1");
        assertThat(d.overview(id).get("attempts").get(0).get("state").asString()).isEqualTo("ASKED");
        on("2026-01-01", worker::runWaiting);
        on("2026-01-01", worker::runWaiting);
        var invoice = d.overview(id).get("bills").get(0).get("invoiceId").asString();
        var reference = "subscription invoice " + invoice + " try 0";
        var call = UUID.randomUUID();
        for (var result : List.of(
                new Connections.Result(call, Connector.Kind.PAYMENT, "charge", reference, Map.of(), null),
                new Connections.Result(call, Connector.Kind.PAYMENT, "charge", reference, Map.of(), null),
                new Connections.Result(call, Connector.Kind.PAYMENT, "charge", reference, Map.of(), "Stale refusal"))) {
            try (var ignored = Actor.enter(Actor.system(d.owner.companyId()))) {
                dailyTransaction.executeWithoutResult(tx -> paymentListeners.stream()
                        .filter(listener -> listener.kind() == Connector.Kind.PAYMENT)
                        .forEach(listener -> listener.finished(result)));
            }
        }
        var overview = d.overview(id);
        assertThat(overview.get("attempts").get(0).get("state").asString()).isEqualTo("PAID");
        assertThat(overview.get("bills").get(0).get("state").asString()).isEqualTo("PAID");
        assertThat(plain(overview.get("owed"))).isEqualTo("0");
        assertThat(overview.get("bills")).hasSize(1);
        assertThat(count("accounting.receipt", d)).isEqualTo(1);
        // The next days have nothing to do.
        d.morning("2026-01-05", worker);
        assertThat(count("subscriptions.attempt", d)).isEqualTo(1);
    }

    @Test
    void theCustomerPaysOnTheirPageAndSavesTheCard() {
        var d = new SubscriptionsDesk(signUp("Pay page"));
        var email = newEmail();
        var id = d.start(d.fixed("Team", 100), "2026-01-01", "contactId", d.customer("Ann", email));
        d.morning("2026-02-01", worker);
        var page = "/api/open/subscriptions/" + mail(email).replaceAll("(?s).*/open/subscriptions/(\\S+).*", "$1");
        var guest = new Browser();
        assertThat(guest.get(page).ok().body().get("canPay").asBoolean()).isFalse();
        guest.post(page + "/pay", Map.of("save", true)).is(409);
        d.connect("PAUSE");
        assertThat(guest.get(page).ok().body().get("canPay").asBoolean()).isTrue();
        assertThat(guest.get(page).ok().body().get("canSave").asBoolean()).isTrue();
        // The practice service sends them straight back, and then says that it is paid.
        on("2026-02-01", () -> {
            var url = guest.post(page + "/pay", Map.of("save", true)).ok().body().get("url").asString();
            assertThat(guest.download("GET", java.net.URI.create(url).getPath(), null).headers().firstValue("Location").orElseThrow()).contains("/open/subscriptions/").endsWith("paid=yes");
        });
        assertThat(plain(d.overview(id).get("owed"))).isEqualTo("0");
        assertThat(count("accounting.receipt", d)).isEqualTo(1);
        assertThat(d.values(id).get("payRef").isNull()).isFalse();
        assertThat(guest.get(page).ok().body().get("canPay").asBoolean()).isFalse();
        // The next period comes from the saved card, and both payments are known when the service pays out.
        d.morning("2026-03-01", worker);
        on("2026-03-01", worker::runWaiting);
        assertThat(d.overview(id).get("attempts").get(0).get("state").asString()).isEqualTo("PAID");
        assertThat(count("accounting.receipt", d)).isEqualTo(2);
        // The document of each bill opens, but not the one of somebody else.
        var bill = d.overview(id).get("bills").get(0).get("id").asString();
        var document = guest.post(page + "/bills/" + bill + "/open").ok().body().get("url").asString();
        assertThat(guest.get("/api" + java.net.URI.create(document).getPath()).ok().body().get("title").asString()).contains("INV");
        var other = d.start(d.fixed("Other", 10), "2026-03-01");
        guest.post(page + "/bills/" + d.overview(other).get("bills").get(0).get("id").asString() + "/open").is(404);
    }

    @Test
    void aServiceThatNeverAnsweredIsAskedAgainTheNextMorning() {
        var d = new SubscriptionsDesk(signUp("Silent"));
        d.connect("NOTHING");
        var id = d.start(d.fixed("Team", 100), "2026-01-01", "payRef", "card-999");
        on("2026-01-01", worker::runWaiting);
        everything().sql("UPDATE platform.job SET status = 'failed' WHERE company_id = ? AND kind = 'connection' OR company_id = ? AND payload ? 'callId'".replace("payload ? ", "payload ?? ")).params(d.owner.companyId(), d.owner.companyId()).update();
        // It works again, and the card is good.
        everything().sql("UPDATE platform.job SET payload = jsonb_set(payload, '{data,to}', '\"card-1\"') WHERE company_id = ? AND payload ?? 'callId'").param(d.owner.companyId()).update();
        d.morning("2026-01-03", worker);
        on("2026-01-03", worker::runWaiting);
        assertThat(d.overview(id).get("attempts")).hasSize(1);
        assertThat(d.overview(id).get("attempts").get(0).get("state").asString()).isEqualTo("PAID");
        assertThat(count("accounting.receipt", d)).isEqualTo(1);
    }

    @Test
    void aCouponCanComeLaterAndACreditedInvoiceCanBeMadeAgain() {
        var d = new SubscriptionsDesk(signUp("Later"));
        var id = d.start(d.fixed("Team", 100), "2026-01-01");
        var ten = Fill.add(d.owner, COUPON, with("code", "TEN", "percent", 10, "periods", 1, "mostUses", 1));
        var ever = Fill.add(d.owner, COUPON, with("code", "EVER", "percent", 20));
        on("2026-01-10", () -> {
            d.ask(id, "coupon", "couponId", ten).ok();
            d.ask(id, "coupon", "couponId", ten).is(409);
        });
        assertThat(plain(d.overview(id).get("next").get("total"))).isEqualTo("90");
        var second = d.start(d.fixed("Two", 50), "2026-01-01");
        d.ask(second, "coupon", "couponId", ten).is(409);
        d.morning("2026-02-01", worker);
        d.morning("2026-03-01", worker);
        assertThat(d.bills(id)).containsExactly("2026-01-01 2026-01-31 100", "2026-02-01 2026-02-28 90", "2026-03-01 2026-03-31 100");
        on("2026-03-05", () -> d.ask(id, "coupon", "couponId", ever).ok());
        assertThat(d.movements()).contains("REDUCTION -20 2026-03-05");
        on("2026-03-06", () -> d.ask(id, "coupon", "couponId", null).ok());
        assertThat(plain(d.overview(id).get("next").get("total"))).isEqualTo("100");

        var bill = d.overview(id).get("bills").get(0);
        var again = "/api/m/subscriptions/" + id + "/bills/" + bill.get("id").asString() + "/again";
        d.owner.post(again).is(409);
        var old = bill.get("invoiceId").asString();
        on("2026-03-07", () -> {
            var customer = d.record("accounting.invoice", old).get("values").get("contactId").asString();
            var note = Fill.add(d.owner, "accounting.invoice", with("contactId", customer, "kind", "CREDIT", "againstId", old, "lines", List.of(with("description", "Wrong address", "price", 100))));
            d.owner.post("/api/records/accounting.invoice/" + note + "/actions/post").ok();
            d.owner.post(again).ok();
            d.owner.post(again).is(409);
        });
        var now = d.overview(id).get("bills").get(0);
        assertThat(now.get("invoiceId").asString()).isNotEqualTo(old);
        assertThat(plain(now.get("balance"))).isEqualTo("100");
        assertThat(d.bills(id)).hasSize(3);
    }

    @Test
    void billingExceptionsAreScopedAndTheRetryIsAuditedOnce() {
        var d = new SubscriptionsDesk(signUp("Billing exceptions"));
        d.connect("NOTHING");
        var id = d.start(d.fixed("Team", 310), "2026-01-01", "payRef", "card-000");
        var queue = "/api/morning/focus?keys=subscriptions.billing_owed,subscriptions.billing_waiting";
        var retry = "/api/m/subscriptions/" + id + "/billing/retry";
        d.owner.post("/api/roles", Map.of("name", "Billing reader", "permissions", Map.of("subscriptions.subscription.view", "ALL"))).ok();
        var reader = addMember(d.owner, "Billing reader");
        d.owner.post("/api/roles", Map.of("name", "Own billing", "permissions", Map.of("subscriptions.subscription.view", "OWN", "subscriptions.billing.retry", "ALL"))).ok();
        var scoped = addMember(d.owner, "Own billing");
        on("2026-01-05", () -> {
            assertThat(d.owner.get(queue).ok().body().toString()).contains(id, "subscriptions.billing_waiting");
            assertThat(scoped.get(queue).ok().body().toString()).doesNotContain(id);
            reader.post(retry).is(403);
            scoped.post(retry).is(404);
            // The first request is in flight. The due job must not charge it a second time.
            d.owner.post(retry).ok();
            d.owner.post(retry).ok();
            assertThat(everything().sql("SELECT count(*) FROM platform.record_history WHERE record_id = ?::uuid AND action = 'billing retry queued'").param(id).query(Integer.class).single()).isEqualTo(1);
            worker.runWaiting();
            assertThat(d.overview(id).get("attempts").valueStream().filter(a -> a.get("kind").asString().equals("CHARGE") && a.get("step").asInt() == 0).count()).isEqualTo(1);
            assertThat(d.owner.get(queue).ok().body().toString()).contains(id);
            d.pay(d.overview(id).get("bills").get(0));
            assertThat(d.owner.get(queue).ok().body().toString()).doesNotContain(id);
        });
    }

    @Test
    void aRefusedPaymentIsTriedAgainAndThenItPauses() {
        var d = new SubscriptionsDesk(signUp("Refused"));
        d.connect("PAUSE");
        var email = newEmail();
        var id = d.start(d.fixed("Team", 310), "2026-01-01", "payRef", "card-000", "contactId", d.customer("Ann", email));
        on("2026-01-01", worker::runWaiting);
        assertThat(d.values(id).get("unpaid").asBoolean()).isTrue();
        assertThat(mail(email)).contains("We could not collect BDT 310.00").contains("We try again on").contains("Without payment your subscription stops on");
        for (var day : List.of("2026-01-02", "2026-01-04", "2026-01-04", "2026-01-05", "2026-01-08", "2026-01-13")) d.morning(day, worker);
        assertThat(everything().sql("SELECT string_agg(step || ' ' || made_on, ', ' ORDER BY step) FROM subscriptions.attempt WHERE subscription_id = ?::uuid").param(id).query(String.class).single()).isEqualTo("0 2026-01-01, 1 2026-01-04, 2 2026-01-08, 3 2026-01-13");
        assertThat(d.text(id, "state")).isEqualTo("ACTIVE");
        d.morning("2026-01-15", worker);
        assertThat(d.text(id, "state")).isEqualTo("PAUSED");
        assertThat(d.text(id, "endReason")).isEqualTo("Not paid");
        // 14 days were used. The other 17 days are taken off the open invoice.
        assertThat(plain(d.overview(id).get("owed"))).isEqualTo("140");
        d.morning("2026-01-16", worker);
        assertThat(count("subscriptions.attempt", d)).isEqualTo(4);

        // The customer cannot start again before paying, and can afterwards.
        var page = "/api/open/subscriptions/" + mail(email).replaceAll("(?s).*/open/subscriptions/(\\S+).*", "$1");
        assertThat(new Browser().post(page + "/resume").is(409).body().toString()).contains("Pay your open invoices first");
        d.pay(d.overview(id).get("bills").get(1));
        assertThat(d.values(id).get("unpaid").asBoolean()).isFalse();
        d.edit(SUBSCRIPTION, id, "payRef", null).ok();
        new Browser().post(page + "/resume").ok();
        assertThat(d.text(id, "state")).isEqualTo("ACTIVE");
    }

    @Test
    void withoutAPaymentServiceThereAreReminders() {
        var d = new SubscriptionsDesk(signUp("Reminders"));
        d.settings("retryDays", List.of(2), "endDays", 5, "whenUnpaid", "END").ok();
        d.settings("retryDays", List.of(5), "endDays", 5).is(422);
        var email = newEmail();
        var id = d.start(d.fixed("Team", 310), "2026-01-01", "contactId", d.customer("Ann", email));
        var due = java.time.LocalDate.parse(d.overview(id).get("bills").get(0).get("dueOn").asString());
        d.morning(due.plusDays(1).toString(), worker);
        assertThat(subjects(email)).doesNotContain("Reminder: Team");
        d.morning(due.plusDays(2).toString(), worker);
        d.morning(due.plusDays(3).toString(), worker);
        assertThat(subjects(email)).containsOnlyOnce("Reminder: Team");
        assertThat(d.values(id).get("unpaid").asBoolean()).isTrue();
        d.morning(due.plusDays(5).toString(), worker);
        assertThat(d.text(id, "state")).isEqualTo("ENDED");
        assertThat(mail(email)).contains("We did not receive your payment, so your subscription has ended.");
    }

    @Test
    void nobodyIsStoppedWithoutATryFirst() {
        var d = new SubscriptionsDesk(signUp("Away"));
        d.settings("whenUnpaid", "PAUSE").ok();
        var id = d.start(d.fixed("Team", 310), "2026-01-01");
        // The computer was off for months.
        d.morning("2026-06-10", worker);
        d.morning("2026-06-11", worker);
        assertThat(d.text(id, "state")).isEqualTo("ACTIVE");
        d.morning("2026-06-12", worker);
        assertThat(d.text(id, "state")).isEqualTo("PAUSED");
    }

    // ---- the customer's own page

    private JsonNode open(String page) { return new Browser().get(page).ok().body(); }

    @Test
    void aModuleOfYourOwnCanOpenTheCustomersPage() {
        var d = new SubscriptionsDesk(signUp("Own module"));
        var id = d.start(d.fixed("Team", 310), "2026-01-01");
        String url;
        try (var ignored = com.modulyard.platform.Actor.enter(com.modulyard.platform.Actor.system(d.owner.companyId()))) {
            url = transaction.execute(s -> customerPage.link(java.util.UUID.fromString(id)));
        }
        assertThat(new Browser().get("/api/open/subscriptions/" + url.replaceAll(".*/open/subscriptions/", "")).ok().body().toString()).contains("Team");
    }

    @Test
    void customersHelpThemselves() {
        var d = new SubscriptionsDesk(signUp("Own page"));
        var email = newEmail();
        var small = d.fixed("Small", 310);
        var big = d.fixed("Big", 620);
        var hidden = d.fixed("Secret", 1, "online", false);
        var id = d.start(small, "2026-01-01", "contactId", d.customer("Ann", email));
        var page = "/api/open/subscriptions/" + mail(email).replaceAll("(?s).*/open/subscriptions/(\\S+).*", "$1");
        on("2026-01-11", () -> {
            var mine = open(page);
            assertThat(mine.get("parts").get(0).get("name").asString()).isEqualTo("Small");
            assertThat(mine.get("bills")).hasSize(1);
            assertThat(plain(mine.get("next").get("total"))).isEqualTo("310");
            assertThat(mine.get("plans").toString()).contains("Big").doesNotContain("Secret");
            var guest = new Browser();
            guest.post(page + "/preview", with("planId", hidden)).is(404);
            var bill = guest.post(page + "/preview", with("planId", big)).ok().body().get("bill");
            assertThat(plain(bill.get("total"))).isEqualTo("210");
            guest.post(page + "/change", with("planId", big)).is(422);
            guest.post(page + "/change", with("planId", big, "expected", bill.get("total"))).ok();
            assertThat(d.values(id).get("planId").asString()).isEqualTo(big);

            // One step to cancel, and one to take it back.
            guest.post(page + "/cancel", Map.of()).ok();
            assertThat(open(page).get("atEnd").asString()).isEqualTo("END");
            guest.post(page + "/keep").ok();
            guest.post(page + "/pause", with("resumeOn", "2026-01-20")).is(422);
            guest.post(page + "/pause", with("resumeOn", "2026-03-01")).ok();
            // An older email still works, and we can close them all.
            assertThat(open(page).get("atEnd").asString()).isEqualTo("PAUSE");
            guest.post(page + "/keep").ok();

            // What we stopped is not theirs to take back.
            d.ask(id, "cancel", "now", false).ok();
            guest.post(page + "/keep").is(409);
            d.act(id, "keep").ok();
            d.settings("customerChange", false, "customerPause", false).ok();
            guest.post(page + "/change", with("planId", small, "expected", 0)).is(409);
            guest.post(page + "/pause", Map.of()).is(409);
            guest.post(page + "/cancel", with("reason", "Moving away")).ok();
            assertThat(d.text(id, "endReason")).isEqualTo("Cancelled by the customer: Moving away");
        });
        new Browser().get("/api/open/subscriptions/wrong").is(404);
        d.owner.delete("/api/m/subscriptions/" + id + "/links").ok();
        new Browser().get(page).is(404);
        var link = d.owner.post("/api/m/subscriptions/" + id + "/link").ok().body().get("url").asString();
        open("/api" + link.substring(link.indexOf("/open/")));
        d.owner.post("/api/m/subscriptions/" + id + "/link?send=true").ok();
    }

    // ---- a test that is only a test

    @Test
    void theTestClockNeverTouchesTheBooks() {
        var d = new SubscriptionsDesk(signUp("Clock"));
        var email = newEmail();
        var plan = d.fixed("Team", 310);
        var id = d.draft(plan, "2026-01-31", "test", true, "contactId", d.customer("Ann", email));
        d.act(id, "start").ok();
        assertThat(d.bills(id)).containsExactly("2026-01-31 2026-02-27 310");
        d.ask(id, "clock", "to", "2026-01-01").is(422);
        d.ask(id, "clock", "to", "2026-04-15").ok();
        assertThat(d.bills(id)).containsExactly("2026-01-31 2026-02-27 310", "2026-02-28 2026-03-30 310", "2026-03-31 2026-04-29 310");
        assertThat(d.overview(id).get("today").asString()).isEqualTo("2026-04-15");
        d.change(id, "planId", d.fixed("Big", 620)).ok();
        assertThat(d.bills(id)).hasSize(4);
        d.owner.daily();
        worker.runWaiting();
        assertThat(d.bills(id)).hasSize(4);
        assertThat(count("accounting.invoice", d)).isZero();
        assertThat(d.movements()).isEmpty();
        assertThat(subjects(email)).isEmpty();
        d.owner.post("/api/m/subscriptions/" + id + "/link?send=true").is(409);

        var real = d.start(plan, "2026-01-01");
        d.ask(real, "clock", "to", "2027-01-01").is(409);
    }

    // ---- who may

    @Test
    void everyActionNeedsItsPermission() {
        var d = new SubscriptionsDesk(signUp("Rights"));
        var plan = d.fixed("Team", 100);
        var price = d.price(plan, "basePrice", 120);
        var id = d.start(plan, "2026-01-01");
        var view = Map.of("subscriptions.subscription.view", "ALL", "subscriptions.plan.view", "ALL");
        d.owner.post("/api/roles", Map.of("name", "Looker", "permissions", view)).ok();
        var looker = addMember(d.owner, "Looker");
        looker.get("/api/m/subscriptions/" + id + "/overview").ok();
        var base = "/api/m/subscriptions/" + id;
        for (var path : List.of("/change/preview", "/change", "/stop/preview", "/pause", "/cancel", "/clock", "/link")) looker.post(base + path, with("version", 1, "change", Map.of(), "now", true)).is(403);
        looker.delete(base + "/links").is(403);
        for (var action : List.of("start", "resume", "keep")) looker.post("/api/records/" + SUBSCRIPTION + "/" + id + "/actions/" + action).is(403);
        looker.post("/api/m/subscriptions/usage", Map.of("events", List.of())).is(403);
        looker.get("/api/m/subscriptions/plans/" + plan + "/prices").is(403);
        looker.get("/api/m/subscriptions/prices/" + price + "/customers").is(403);
        looker.post("/api/m/subscriptions/prices/" + price + "/move", Map.of("ids", List.of(id))).is(403);
        looker.get("/api/m/subscriptions/settings").is(403);
        looker.put("/api/m/subscriptions/settings", Map.of()).is(403);
        new Browser().get(base + "/overview").is(401);

        // Someone who sees only their own cannot do anything with another one.
        d.owner.post("/api/roles", Map.of("name", "Own", "permissions", Map.of("subscriptions.subscription.view", "OWN", "subscriptions.run", "ALL"))).ok();
        var own = addMember(d.owner, "Own");
        own.get(base + "/overview").is(404);
        own.post(base + "/cancel", with("version", 1, "now", true)).is(404);
    }

    @Test
    void somebodyWhoWantsToCancelGetsAnOfferOnce() {
        var d = new SubscriptionsDesk(signUp("Stay"));
        var email = newEmail();
        var id = d.start(d.fixed("Small", 300), "2026-01-01", "contactId", d.customer("Ann", email));
        var page = "/api/open/subscriptions/" + mail(email).replaceAll("(?s).*/open/subscriptions/(\\S+).*", "$1");
        var always = Fill.add(d.owner, COUPON, with("code", "ALWAYS", "percent", 10));
        var stay = Fill.add(d.owner, COUPON, with("code", "STAY", "percent", 50, "periods", 1, "mostUses", 5));
        d.settings("stayCouponId", always).is(422);
        on("2026-01-11", () -> {
            var guest = new Browser();
            assertThat(open(page).get("stay").isNull()).isTrue();
            guest.post(page + "/stay").is(409);
            d.settings("stayCouponId", stay, "stayText", "We would miss you").ok();
            assertThat(open(page).get("stay").get("text").asString()).isEqualTo("We would miss you");
            guest.post(page + "/cancel", Map.of()).ok();
            guest.post(page + "/stay").ok();
            var mine = open(page);
            assertThat(mine.get("atEnd").asString()).isEqualTo("RENEW");
            assertThat(plain(mine.get("next").get("total"))).isEqualTo("150");
            assertThat(mine.get("stay").isNull()).isTrue();
            guest.post(page + "/stay").is(409);
        });
    }

    @Test
    void anAppAsksWhatACustomerMayUse() {
        var d = new SubscriptionsDesk(signUp("Features"));
        d.owner.post("/api/records/" + SubscriptionsDesk.PLAN, with("name", "Bad", "kind", "PLAN", "every", 1, "unit", "MONTH", "features", List.of(Map.of("name", "Has spaces")))).is(422);
        var plan = d.plan("Cloud", "features", List.of(Map.of("name", "Projects", "most", 3), Map.of("name", "gb", "most", 10), Map.of("name", "support")));
        d.price(plan, "kind", "USAGE", "unit", "GB", "unitPrice", 1);
        var more = d.plan("More projects", "kind", "ADD_ON", "features", List.of(Map.of("name", "projects", "most", 5)));
        d.price(more, "basePrice", 2);
        var id = d.draft(plan, java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka")).toString(), "addOns", List.of(Map.of("planId", more, "quantity", 2)));
        var path = "/api/m/subscriptions/features?subscription=";
        var before = d.owner.get(path + id).ok().body();
        assertThat(before.get("running").asBoolean()).isFalse();
        assertThat(before.get("features").size()).isZero();
        d.owner.post("/api/records/" + SubscriptionsDesk.SUBSCRIPTION + "/" + id + "/actions/start").ok();
        d.owner.post("/api/m/subscriptions/usage", Map.of("events", List.of(with("id", "one", "subscription", id, "unit", "GB", "quantity", 9)))).ok();
        var now = d.owner.get(path + before.get("number").asString()).ok().body();
        assertThat(now.get("running").asBoolean()).isTrue();
        var features = new java.util.ArrayList<String>();
        for (var f : now.get("features")) features.add(f.get("name").asString() + " " + (f.get("most").isNull() ? "-" : plain(f.get("most"))) + " " + (f.get("used").isNull() ? "-" : plain(f.get("used"))) + " " + (f.get("left").isNull() ? "-" : plain(f.get("left"))));
        assertThat(features).containsExactly("gb 10 9 1", "projects 13 - -", "support - - -");
        d.owner.get(path + "nothing").is(404);
        signUp("Other").get(path + id).is(404);
    }

    @Test
    void aHeadOfficePaysForItsShops() {
        var d = new SubscriptionsDesk(signUp("Head office"));
        var plan = d.fixed("Basic", 40);
        var head = d.customer("Head office", null);
        var id = d.start(plan, java.time.LocalDate.now().toString(), "payerId", head);
        var invoice = everything().sql("SELECT i.contact_id::text FROM subscriptions.bill b JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.subscription_id = ?::uuid").param(id).query(String.class).single();
        assertThat(invoice).isEqualTo(head);
        assertThat(d.text(id, "contactId")).isNotEqualTo(head);
        d.edit("subscriptions.subscription", id, "payerId", d.customer()).is(422);
    }

    @Test
    void customersHearWhenTheyNearTheirLimitAndTheServiceCanStop() {
        var d = new SubscriptionsDesk(signUp("Caps"));
        var plan = d.plan("Cloud");
        d.price(plan, "kind", "USAGE", "unit", "GB", "unitPrice", 2);
        var email = newEmail();
        var id = d.start(plan, "2026-03-01", "contactId", d.customer("Capped", email), "usageCap", 100);
        java.util.function.IntSupplier mails = () -> everything().sql("SELECT count(*) FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? AND payload->>'subject' LIKE '%your limit%'").param(email).query(Integer.class).single();
        java.util.function.BooleanSupplier reached = () -> d.owner.get("/api/m/subscriptions/features?subscription=" + id).ok().body().get("capReached").asBoolean();
        on("2026-03-10", () -> {
            d.use(id, "cap-1", "GB", 30, "2026-03-10T01:00:00Z").ok();
            worker.runWaiting();
            assertThat(mails.getAsInt()).isZero();
            d.use(id, "cap-2", "GB", 12, "2026-03-10T01:00:00Z").ok();
            d.use(id, "cap-3", "GB", 1, "2026-03-10T01:00:00Z").ok();
            worker.runWaiting();
            assertThat(mails.getAsInt()).isEqualTo(1);
            assertThat(reached.getAsBoolean()).isFalse();
            d.use(id, "cap-4", "GB", 7, "2026-03-10T01:00:00Z").ok();
            worker.runWaiting();
            assertThat(mails.getAsInt()).isEqualTo(2);
            assertThat(reached.getAsBoolean()).isTrue();
            d.edit("subscriptions.subscription", id, "usageCap", 0).is(422);
            d.edit("subscriptions.subscription", id, "usageCap", 500).ok();
            assertThat(reached.getAsBoolean()).isFalse();
        });
    }

    @Test
    void incomeIsCountedOverTheTimeItIsFor() throws Exception {
        var d = new SubscriptionsDesk(signUp("Over time"));
        d.owner.put("/api/subscriptions/income", Map.of("active", true)).ok();
        // 31 days of 10 each, from the 17th of January to the 16th of February.
        var id = d.start(d.fixed("Team", 310), "2026-01-17");
        var balances = "SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id WHERE e.company_id = ? AND a.code = '2210' AND e.date <= ?::date";
        java.util.function.Function<String, java.math.BigDecimal> owed = day -> everything().sql(balances).params(d.owner.companyId(), day).query(java.math.BigDecimal.class).single();
        d.morning("2026-02-01", worker);
        d.morning("2026-02-02", worker);
        assertThat(owed.apply("2026-01-31")).as("16 days are left after January").isEqualByComparingTo("-160");
        d.morning("2026-02-17", worker);
        d.morning("2026-03-01", worker);
        // The second period has 28 days, and 16 of them are after February.
        assertThat(owed.apply("2026-02-28").setScale(1, java.math.RoundingMode.HALF_UP)).isEqualByComparingTo("-177.1");
        d.owner.put("/api/subscriptions/income", Map.of("active", false)).ok();
        d.morning("2026-04-01", worker);
        assertThat(owed.apply("2026-03-31")).isEqualByComparingTo("0");
        assertThat(d.bills(id)).isNotEmpty();
        new Books(d.owner).check();
    }

    @Test
    void prepaidCreditsPayForUsageBeforeTheBill() {
        var d = new SubscriptionsDesk(signUp("Prepaid"));
        var plan = d.plan("Cloud");
        d.price(plan, "kind", "USAGE", "unit", "GB", "unitPrice", 2, "included", 5);
        var id = d.start(plan, "2026-03-01");
        java.util.function.Function<String, BigDecimal> balance = code -> everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id WHERE a.company_id = ?::uuid AND a.code = ?").params(d.owner.companyId(), code).query(BigDecimal.class).single();
        var sold = new ArrayList<String>();
        on("2026-03-02", () -> {
            assertThat(d.owner.post("/api/records/subscriptions.credit", with("subscriptionId", id, "unit", "GB", "quantity", 10, "price", 10, "endsOn", "2026-03-01")).status()).isEqualTo(422);
            // The one without an end is used last, although it was sold first.
            sold.add(Fill.add(d.owner, "subscriptions.credit", with("subscriptionId", id, "unit", "gb", "quantity", 100, "price", 100)));
            sold.add(Fill.add(d.owner, "subscriptions.credit", with("subscriptionId", id, "unit", "GB", "quantity", 20, "price", 30, "endsOn", "2026-03-15")));
            var wrong = Fill.add(d.owner, "subscriptions.credit", with("subscriptionId", id, "unit", "hours", "quantity", 1, "price", 1));
            d.owner.post("/api/records/subscriptions.credit/" + wrong + "/actions/sell").is(409);
            for (var c : sold) d.owner.post("/api/records/subscriptions.credit/" + c + "/actions/sell").ok();
            d.owner.post("/api/records/subscriptions.credit/" + sold.getFirst() + "/actions/sell").is(409);
            assertThat(balance.apply("2215")).isEqualByComparingTo("-130");
        });
        on("2026-03-10", () -> d.use(id, "early", "GB", 15, "2026-03-10T10:00:00Z").ok());
        on("2026-03-20", () -> d.use(id, "late", "GB", 130, "2026-03-20T10:00:00Z").ok());
        // 145 used, 5 included, 10 until the 15th from the first to end, 100 from the other, and 30 to pay.
        d.morning("2026-04-01", worker);
        assertThat(d.bills(id).getLast()).isEqualTo("2026-04-01 2026-04-30 60");
        d.morning("2026-04-02", worker);
        var short20 = d.record("subscriptions.credit", sold.get(1)).get("values");
        assertThat(plain(short20.get("remaining"))).isEqualTo("10");
        assertThat(short20.get("state").asString()).as("the last day is over").isEqualTo("ENDED");
        assertThat(d.record("subscriptions.credit", sold.get(0)).get("values").get("state").asString()).isEqualTo("USED");
        assertThat(balance.apply("2215")).as("everything is income now").isEqualByComparingTo("0");

        on("2026-04-02", () -> {
            var c = Fill.add(d.owner, "subscriptions.credit", with("subscriptionId", id, "unit", "GB", "quantity", 10, "price", 40));
            d.owner.post("/api/records/subscriptions.credit/" + c + "/actions/sell").ok();
            d.use(id, "april", "GB", 9, "2026-04-02T01:00:00Z").ok();
            assertThat(plain(d.overview(id).get("usage").get(0).get("prepaid"))).isEqualTo("10");
            assertThat(lines(d.overview(id).get("next"))).anySatisfy(l -> assertThat(l).startsWith("PREPAID 0 Paid with prepaid credits: 4 GB"));
            d.owner.post("/api/records/subscriptions.credit/" + c + "/actions/refund").ok();
            assertThat(balance.apply("2215")).isEqualByComparingTo("0");
            assertThat(lines(d.overview(id).get("next"))).noneSatisfy(l -> assertThat(l).startsWith("PREPAID"));
        });
    }

    @Test
    void aContractHasALeastUseAYearlyIncreaseAndANoticeTime() throws Exception {
        var d = new SubscriptionsDesk(signUp("Contract"));
        var email = newEmail();
        var plan = d.plan("Storage deal");
        d.price(plan, "kind", "USAGE", "basePrice", 100, "unitPrice", 2, "unit", "GB");
        var id = d.start(plan, "2026-01-01", "contactId", d.customer("Bound", email));
        on("2026-01-02", () -> {
            var term = Fill.add(d.owner, "subscriptions.term", with("subscriptionId", id, "startsOn", "2026-01-01", "endsOn", "2026-12-31", "renewMonths", 12, "noticeDays", 30, "leastUsage", 50, "increase", 5));
            assertThat(d.overview(id).get("contract").isNull()).isTrue();
            d.owner.post("/api/records/subscriptions.term/" + term + "/actions/agree").ok();
            var contract = d.overview(id).get("contract");
            assertThat(contract.get("noticeBy").asString()).isEqualTo("2026-12-01");
            assertThat(contract.get("moreOn").asString()).isEqualTo("2027-01-01");
            d.use(id, "t-1", "GB", 10, "2026-01-02T01:00:00Z").ok();
            d.owner.post("/api/records/subscriptions.term/" + Fill.add(d.owner, "subscriptions.term", with("subscriptionId", id, "startsOn", "2026-01-01", "endsOn", "2027-12-31")) + "/actions/agree").is(409);
        });
        // 10 GB for 20, so 30 are missing.
        d.morning("2026-02-01", worker);
        assertThat(d.overview(id).get("bills").get(0).get("lines").toString()).contains("LEAST", "Up to the agreed minimum");
        assertThat(plain(d.overview(id).get("bills").get(0).get("net"))).isEqualTo("150");
        on("2026-02-02", () -> d.use(id, "t-2", "GB", 40, "2026-02-02T01:00:00Z").ok());
        d.morning("2026-03-01", worker);
        assertThat(d.overview(id).get("bills").get(0).get("lines").toString()).doesNotContain("LEAST");
        assertThat(plain(d.overview(id).get("bills").get(0).get("net"))).isEqualTo("180");
        // A year later the price is 5% higher, and the contract went on.
        d.morning("2027-01-01", worker);
        d.morning("2027-01-02", worker);
        assertThat(d.overview(id).get("bills").get(0).get("lines").toString()).contains("yearly increase", "105");
        assertThat(plain(d.values(id).get("monthly"))).isEqualTo("105");
        on("2027-01-03", () -> {
            assertThat(d.overview(id).get("contract").get("until").asString()).isEqualTo("2027-12-31");
            var token = d.owner.post("/api/m/subscriptions/" + id + "/link", Map.of("send", false)).ok().body().toString().replaceAll("(?s).*/open/subscriptions/([\\w.~-]+).*", "$1");
            var customer = new Browser();
            var page = "/api/open/subscriptions/" + token;
            assertThat(customer.get(page).ok().body().get("canPause").asBoolean()).isFalse();
            customer.post(page + "/cancel", with("reason", "Moving")).ok();
            assertThat(customer.get(page).ok().body().get("contract").get("leavesOn").asString()).isEqualTo("2027-12-31");
            assertThat(d.text(id, "atEnd")).isEqualTo("RENEW");
        });
        d.morning("2027-12-01", worker);
        d.morning("2027-12-02", worker);
        assertThat(d.text(id, "atEnd")).isEqualTo("END");
        d.morning("2028-01-01", worker);
        assertThat(d.text(id, "state")).isEqualTo("ENDED");
        d.morning("2028-01-02", worker);
        assertThat(everything().sql("SELECT count(*) FROM subscriptions.term WHERE subscription_id = ?::uuid AND state = 'ACTIVE'").param(id).query(Integer.class).single()).isZero();
    }

    @Test
    void aCardIsAsGoodAsItsSubscription() {
        var d = new SubscriptionsDesk(signUp("Gym"));
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka")).toString();
        var plan = d.fixed("Gold", 100);
        var id = d.start(plan, today, "people", 1);
        var card = Fill.add(d.owner, "subscriptions.card", Map.of("name", "Mia", "subscriptionId", id));
        d.owner.post("/api/records/subscriptions.card", Map.of("name", "Friend", "subscriptionId", id)).is(422);
        var code = d.record("subscriptions.card", card).get("values").get("code").asString();
        var gym = Fill.add(d.owner, "subscriptions.door", Map.of("name", "Gym", "plans", List.of(Map.of("planId", plan, "most", 2))));
        var pool = Fill.add(d.owner, "subscriptions.door", Map.of("name", "Pool", "plans", List.of(Map.of("planId", d.fixed("Silver", 50)))));
        java.util.function.BiFunction<String, String, tools.jackson.databind.JsonNode> check = (door, c) -> d.owner.post("/api/m/subscriptions/doors/" + door + "/check", Map.of("code", c)).ok().body();
        assertThat(check.apply(gym, "M" + "2".repeat(12)).get("in").asBoolean()).isFalse();
        assertThat(check.apply(pool, code).get("reason").asString()).contains("Gold");
        var first = check.apply(gym, code.toLowerCase());
        assertThat(first.get("in").asBoolean()).isTrue();
        assertThat(first.get("left").asInt()).isEqualTo(1);
        assertThat(check.apply(gym, code).get("left").asInt()).as("held to the reader twice").isEqualTo(1);
        everything().sql("UPDATE subscriptions.visit SET at = now() - interval '2 minutes' WHERE card_id = ?::uuid").param(card).update();
        assertThat(check.apply(gym, code).get("left").asInt()).isZero();
        everything().sql("UPDATE subscriptions.visit SET at = greatest(at - interval '2 minutes', date_trunc('day', now() AT TIME ZONE 'Asia/Dhaka') AT TIME ZONE 'Asia/Dhaka') WHERE card_id = ?::uuid").param(card).update();
        assertThat(check.apply(gym, code).get("in").asBoolean()).isFalse();
        d.owner.post("/api/records/subscriptions.card/" + card + "/actions/block").ok();
        assertThat(check.apply(gym, code).get("reason").asString()).contains("blocked");
        addMember(d.owner, "Staff").post("/api/m/subscriptions/doors/" + gym + "/check", Map.of("code", code)).ok();
        signUp("Other gym").post("/api/m/subscriptions/doors/" + gym + "/check", Map.of("code", code)).is(404);
    }
}
