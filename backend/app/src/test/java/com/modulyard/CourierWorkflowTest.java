package com.modulyard;

import static com.modulyard.DeliveryDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourierWorkflowTest extends IntegrationTest {
    private static final String MERCHANT = "delivery.merchant", PAYOUT = "delivery.payout", CLAIM = "delivery.claim";

    @Test
    void dispatchQueueShowsOnlyReadableJobsAndClearsWhenResolved() {
        var d = new DeliveryDesk(signUp("Courier exceptions"));
        var owner = d.owner;
        owner.post("/api/roles", with("name", "Own dispatch", "permissions", Map.of(
                "delivery.plan", "ALL", "delivery.job.create", "ALL", "delivery.job.view", "OWN", "delivery.route.view", "OWN"))).ok();
        var scoped = addMember(owner, "Own dispatch");
        var out = Fill.add(scoped, JOB, with("recipient", "Scoped late", "address", "Road 1", "date", d.today(), "windowTo", "00:01"));
        var never = d.job("recipient", "Other late", "windowTo", "00:02");
        var failed = d.job("recipient", "Chosen failed");
        var driver = d.driver("Exception driver", owner);
        var route = d.route(driver, failed);
        send(owner, "START", "routeId", route).ok();
        send(owner, "FAILED", "stopId", d.stop(route, failed), "reasonId", d.reason).ok();
        var url = "/api/delivery/exceptions";
        assertThat(scoped.get(url).ok().body().toString()).contains(out, "OVERDUE").doesNotContain(never, failed, route);
        assertThat(owner.get(url).ok().body().toString()).contains(never, failed, route, "FAILED", "Nobody at home");
        addMember(owner, "Staff").get(url).is(403);
        d.step(JOB, out, "cancel").ok();
        d.step(JOB, failed, "again").ok();
        assertThat(owner.get(url).ok().body().toString()).contains(never).doesNotContain(out, failed);
    }

    @Test
    void countedCashMustMatchBankBeforePayoutAndLaterCashUsesAnAdjustment() {
        var d = new DeliveryDesk(signUp("Courier finance"));
        var o = d.owner;
        var books = new Books(o);
        var bank = books.account("1020");
        var merchant = merchant(o);
        var job = d.job("merchantId", merchant, "charge", 20, "cashDue", 100);
        var driver = d.driver("Cash driver", o);
        var route = d.route(driver, job);
        send(o, "START", "routeId", route).ok();
        send(o, "DONE", "stopId", d.stop(route, job), "cash", 100).ok();
        var payout = Fill.add(o, PAYOUT, with("merchantId", merchant, "untilDate", d.today()));
        var pay = "/api/delivery/payouts/" + payout + "/post";
        var posting = postOf(o, PAYOUT, payout, bank);
        assertThat(o.post(pay, posting).is(409).body().toString()).contains("Reconcile the deposited cash");

        var handover = handover(o, driver, 100);
        var deposit = "/api/delivery/handovers/" + handover + "/deposit";
        var ask = postOf(o, HANDOVER, handover, bank);
        var cashEntry = o.post(deposit, ask).ok().body().get("id").asString();
        assertThat(o.post(deposit, ask).ok().body().get("id").asString()).isEqualTo(cashEntry);
        d.step(HANDOVER, handover, "cancel").is(409);
        o.post(pay, posting).is(409);
        match(o, bank, d.today().toString(), 100, cashEntry, "Courier deposit");
        var paid = o.post(pay, posting).ok().body().get("id").asString();
        assertThat(o.post(pay, posting).ok().body().get("id").asString()).isEqualTo(paid);
        assertThat(d.values(PAYOUT, payout).get("net").asDouble()).isEqualTo(70);
        assertThat(o.get("/api/delivery/merchants/" + merchant + "/statement").ok().body().toString())
                .contains(cashEntry, paid, "\"kind\":\"DEPOSIT\"", "\"reconciled\":true");

        o.post("/api/delivery/jobs/" + job + "/cash", with("amount", 110, "why", "Counted another note")).ok();
        var adjustment = Fill.add(o, PAYOUT, with("merchantId", merchant, "untilDate", d.today()));
        var line = d.values(PAYOUT, adjustment).get("lines").get(0);
        assertThat(line.get("adjustment").asBoolean()).isTrue();
        assertThat(line.get("cash").asDouble()).isEqualTo(10);
        assertThat(line.get("charge").asDouble()).isEqualTo(1);
        var extra = handover(o, driver, 10);
        var extraDeposit = o.post("/api/delivery/handovers/" + extra + "/deposit", postOf(o, HANDOVER, extra, bank)).ok().body().get("id").asString();
        match(o, bank, d.today().toString(), 10, extraDeposit, "Courier correction");
        o.post("/api/delivery/payouts/" + adjustment + "/post", postOf(o, PAYOUT, adjustment, bank)).ok();
        o.post("/api/delivery/jobs/" + job + "/cash", with("amount", 105, "why", "Would change deposited funds")).is(409);
        assertThat(d.purse(driver).get("held").asDouble()).isZero();
        books.check();
    }

    @Test
    void acceptedMerchantClaimPostsOnceAndKeepsItsDecision() {
        var d = new DeliveryDesk(signUp("Courier claims"));
        var o = d.owner;
        var bank = new Books(o).account("1020");
        var merchant = merchant(o);
        var job = d.job("merchantId", merchant);
        var approved = Fill.add(o, CLAIM, with("jobId", job, "story", "Item broke", "agreed", 30));
        var rejected = Fill.add(o, CLAIM, with("jobId", job, "story", "Item missing", "answer", "Delivery was complete"));
        d.step(CLAIM, approved, "accept").ok();
        d.step(CLAIM, rejected, "refuse").ok();
        d.step(CLAIM, approved, "paid").is(409);
        var path = "/api/delivery/claims/" + approved + "/post";
        var ask = postOf(o, CLAIM, approved, bank);
        addMember(o, "Staff").post(path, ask).is(403);
        o.post("/api/delivery/claims/" + rejected + "/post", postOf(o, CLAIM, rejected, bank)).is(409);
        var entry = o.post(path, ask).ok().body().get("id").asString();
        assertThat(o.post(path, ask).ok().body().get("id").asString()).isEqualTo(entry);
        var claim = d.values(CLAIM, approved);
        assertThat(claim.get("state").asString()).isEqualTo("PAID");
        assertThat(claim.get("agreed").asDouble()).isEqualTo(30);
        assertThat(claim.get("decidedOn").asString()).isEqualTo(d.today().toString());
        assertThat(o.get("/api/delivery/merchants/" + merchant + "/statement").ok().body().toString())
                .contains(entry, "\"kind\":\"CLAIM\"").doesNotContain(rejected);
        new Books(o).check();
    }

    private static String merchant(Browser o) {
        var contact = Fill.add(o, "contacts.contact", with("name", "Senders Ltd", "kind", "ORGANISATION", "customer", true));
        return Fill.add(o, MERCHANT, with("contactId", contact, "cashPercent", 10, "settleInBooks", true));
    }

    private static String handover(Browser o, String driver, int amount) {
        return o.post("/api/delivery/handovers", with("driver", driver, "amount", amount, "key", UUID.randomUUID())).ok().body().get("id").asString();
    }

    private static Map<String, Object> postOf(Browser o, String type, String id, String bank) {
        var record = o.get("/api/records/" + type + "/" + id).ok().body().get("record");
        return with("bankId", bank, "version", record.get("version").asInt());
    }

    private static void match(Browser o, String bank, String date, int amount, String entry, String reference) {
        var csv = ("Date,Description,Amount\n" + date + "," + reference + "," + amount + "\n").getBytes(StandardCharsets.UTF_8);
        o.upload("/api/accounting/bank/" + bank + "/import", "bank.csv", csv).ok();
        var lines = o.get("/api/accounting/bank/" + bank).ok().body().get("lines");
        var line = lines.valueStream().filter(l -> l.get("description").asString().equals(reference)).findFirst().orElseThrow();
        o.post("/api/accounting/bank/lines/" + line.get("id").asString() + "/match", with("type", "accounting.entry", "id", entry)).ok();
    }
}
