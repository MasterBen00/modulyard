package com.modulyard;

import static com.modulyard.SubscriptionsDesk.on;
import static com.modulyard.SubscriptionsDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Partners sell plans at a lower price, or get a part of what their customers pay. */
class PartnerTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static final String AGREEMENT = "subscriptions.partner", PAYOUT = "subscriptions.partner_payout";

    @Test
    void aResellerPaysLess() {
        var owner = signUp("Sold by others");
        var d = new SubscriptionsDesk(owner);
        String plan = d.fixed("Team", 200), other = d.fixed("Solo", 50), reseller = d.customer("Reseller", null);
        var draft = with("planId", plan, "contactId", d.customer(), "startsOn", "2026-01-01", "partnerId", reseller);
        owner.post("/api/records/" + SubscriptionsDesk.SUBSCRIPTION, draft).is(422);
        var agreement = Fill.add(owner, AGREEMENT, with("contactId", reseller, "kind", "RESELLER", "percent", 25, "startsOn", "2026-01-01", "plans", List.of(with("planId", plan))));
        owner.post("/api/records/" + AGREEMENT, with("contactId", reseller, "kind", "COMMISSION", "percent", 10, "startsOn", "2026-06-01")).is(422);
        owner.post("/api/records/" + SubscriptionsDesk.SUBSCRIPTION, with("planId", other, "contactId", d.customer(), "startsOn", "2026-01-01", "partnerId", reseller)).is(422);
        var id = d.start(plan, "2026-01-01", "partnerId", reseller);
        assertThat(d.text(id, "payerId")).isEqualTo(reseller);
        assertThat(d.bills(id)).containsExactly("2026-01-01 2026-01-31 150");
        assertThat(SubscriptionsDesk.lines(d.overview(id).get("bills").get(0)).getFirst()).contains("25% off for partners");
        assertThat(d.record("accounting.invoice", d.overview(id).get("bills").get(0).get("invoiceId").asString()).get("values").get("contactId").asString()).isEqualTo(reseller);

        // Agreed is agreed. A new percent comes with a new agreement, from the next period on.
        d.edit(AGREEMENT, agreement, "percent", 30).is(422);
        on("2026-01-20", () -> owner.post("/api/records/" + AGREEMENT + "/" + agreement + "/actions/end").ok());
        Fill.add(owner, AGREEMENT, with("contactId", reseller, "kind", "RESELLER", "percent", 40, "startsOn", "2026-01-21"));
        d.morning("2026-02-01", worker);
        assertThat(d.bills(id)).containsExactly("2026-01-01 2026-01-31 150", "2026-02-01 2026-02-28 120");
        assertThat(d.values(id).get("monthly").asDouble()).isEqualTo(120);
    }

    @Test
    void aPartnerGetsAPart() {
        var owner = signUp("Brought by others");
        var d = new SubscriptionsDesk(owner);
        String plan = d.fixed("Basic", 100), partner = d.customer("Friend", null);
        Fill.add(owner, AGREEMENT, with("contactId", partner, "kind", "COMMISSION", "percent", 10, "months", 2, "startsOn", "2026-01-01"));
        var id = d.start(plan, "2026-01-01", "partnerId", partner);
        for (var day : List.of("2026-02-01", "2026-03-01")) d.morning(day, worker);
        var bills = d.overview(id).get("bills");
        assertThat(bills.size()).isEqualTo(3);
        assertThat(d.text(id, "payerId")).isNull();
        for (var bill : bills) if (!bill.get("from").asString().equals("2026-02-01")) on("2026-03-02", () -> d.pay(bill));
        // January is paid, February is open, and March is after the two months.
        var rows = owner.get("/api/reports/subscriptions.partners?from=2026-01-01&to=2026-03-31").ok().body().get("result").get("rows");
        assertThat(rows.toString()).contains("Friend");
        assertThat(rows.size()).isEqualTo(2);
        var cells = rows.get(0).get("values");
        assertThat(cells.get(3).asDouble()).isEqualTo(200);
        assertThat(cells.get(6).asDouble()).isEqualTo(10);

        // The commission goes into one bill of the partner, and each customer's bill counts once.
        var books = new Books(owner);
        var account = books.account("6900");
        var ask = with("partnerId", partner, "until", "2026-03-02", "accountId", account);
        owner.post("/api/records/" + PAYOUT, with("partnerId", d.customer(), "until", "2026-03-02", "accountId", account)).is(422);
        on("2026-03-02", () -> {
            var payout = Fill.add(owner, PAYOUT, ask);
            assertThat(d.record(PAYOUT, payout).get("values").get("amount").asDouble()).isEqualTo(10);
            var made = d.record(PAYOUT, payout).get("values").get("billId").asString();
            var bill = d.record("accounting.bill", made).get("values");
            assertThat(bill.get("contactId").asString()).isEqualTo(partner);
            assertThat(bill.get("total").asDouble()).isEqualTo(10);
            owner.post("/api/records/" + PAYOUT, ask).is(422);
            d.edit(PAYOUT, payout, "note", "Later").is(422);
            for (var one : d.overview(id).get("bills")) if (one.get("from").asString().equals("2026-02-01")) d.pay(one);
            var next = Fill.add(owner, PAYOUT, ask);
            assertThat(d.record(PAYOUT, next).get("values").get("amount").asDouble()).isEqualTo(10);
            var all = owner.get("/api/reports/subscriptions.partners?from=2026-01-01&to=2026-03-31").ok().body().get("result").get("rows").get(0).get("values");
            assertThat(all.get(7).asDouble()).isEqualTo(20);
            // A wrong payout is taken back together with its bill, and the commission is open again.
            owner.post("/api/records/" + PAYOUT + "/" + payout + "/archive").is(409);
            owner.post("/api/records/accounting.bill/" + made + "/archive").ok();
            owner.post("/api/records/" + PAYOUT + "/" + payout + "/archive").ok();
            Fill.add(owner, PAYOUT, ask);
        });
    }
}
