package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.SubscriptionsDesk.with;

import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class SubscriptionsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new SubscriptionsDesk(owner);
        var plan = d.plan("Filled plan", "features", List.of(with("name", "gb", "most", 50)));
        d.price(plan, "kind", "USAGE", "basePrice", 100, "unit", "GB", "stepping", "GRADUATED", "steps", List.of(with("upTo", 10, "price", 2), with("price", 1)));
        var more = d.fixed("Filled add-on", 10, "kind", "ADD_ON");
        var coupon = add(owner, SubscriptionsDesk.COUPON, with("code", "FILLED", "percent", 10));
        var today = LocalDate.now().toString();
        var id = add(owner, SubscriptionsDesk.SUBSCRIPTION, with("planId", plan, "startsOn", today, "contactId", d.customer("Subscribed", "subscribed@example.test"), "couponId", coupon, "addOns", List.of(with("planId", more, "quantity", 1))));
        d.act(id, "start").ok();
        d.use(id, "filled-" + owner.companyId(), "GB", 5, null).ok();
        add(owner, "subscriptions.term", with("subscriptionId", id, "startsOn", "2026-01-01", "endsOn", "2099-12-31", "increase", 3));
        add(owner, "subscriptions.card", with("name", "Member", "subscriptionId", id));
        var code = owner.post("/api/records/subscriptions.card/find", java.util.Map.of()).ok().body().get("rows").get(0).get("values").get("code").asString();
        var door = add(owner, "subscriptions.door", with("name", "Gym", "plans", java.util.List.of(with("planId", plan))));
        owner.post("/api/m/subscriptions/doors/" + door + "/check", java.util.Map.of("code", code)).ok();
        var credit = add(owner, "subscriptions.credit", with("subscriptionId", id, "unit", "GB", "quantity", 10, "price", 5));
        owner.post("/api/records/subscriptions.credit/" + credit + "/actions/sell").ok();
        IntegrationTest.everything().sql("INSERT INTO subscriptions.credit_use (company_id, credit_id, bill_id, quantity) SELECT c.company_id, c.id, b.id, 1 FROM subscriptions.credit c JOIN subscriptions.bill b ON b.subscription_id = c.subscription_id WHERE c.id = ?::uuid LIMIT 1").param(credit).update();
        add(owner, "subscriptions.partner", with("contactId", d.customer("Partner of ours", null), "kind", "RESELLER", "percent", 20, "startsOn", "2026-01-01", "plans", List.of(with("planId", plan))));
        IntegrationTest.everything().sql("WITH p AS (INSERT INTO subscriptions.partner_payout (company_id, name, partner_id, until, account_id, amount) SELECT b.company_id, 'Filled payout', s.contact_id, b.starts_on, (SELECT a.id FROM accounting.account a WHERE a.company_id = b.company_id LIMIT 1), 5 FROM subscriptions.bill b JOIN subscriptions.subscription s ON s.id = b.subscription_id WHERE s.id = ?::uuid ORDER BY b.id LIMIT 1 RETURNING company_id, id) INSERT INTO subscriptions.partner_payout_bill (company_id, payout_id, bill_id) SELECT p.company_id, p.id, (SELECT b.id FROM subscriptions.bill b WHERE b.subscription_id = ?::uuid ORDER BY b.id LIMIT 1) FROM p").param(id).param(id).update();
        var tea = add(owner, "catalogue.item", with("name", "Subscribed tea", "kind", "GOODS", "unitId", add(owner, "catalogue.unit", with("name", "Tin " + System.nanoTime(), "symbol", "tin", "decimals", 0)), "state", "ACTIVE"));
        var boxed = d.fixed("Filled boxes", 20, "boxEvery", 1, "goods", List.of(with("itemId", tea, "quantity", 1)));
        var boxes = add(owner, SubscriptionsDesk.SUBSCRIPTION, with("planId", boxed, "startsOn", today, "contactId", d.customer("Boxed", null), "goods", List.of(with("itemId", tea, "quantity", 2))));
        d.act(boxes, "start").ok();
        owner.post("/api/m/subscriptions/" + boxes + "/boxes/extra").ok();
        // These are written by the job of a later morning. They are as if it had run.
        IntegrationTest.everything().sql("INSERT INTO subscriptions.notice (company_id, subscription_id, renews_on) SELECT company_id, id, next_on FROM subscriptions.subscription WHERE id = ?::uuid").param(id).update();
        IntegrationTest.everything().sql("INSERT INTO subscriptions.attempt (company_id, subscription_id, invoice_id, step, kind, state, amount, made_on) SELECT company_id, subscription_id, invoice_id, 1, 'REMINDER', 'SENT', total, made_on FROM subscriptions.bill WHERE subscription_id = ?::uuid").param(id).update();
        IntegrationTest.everything().sql("INSERT INTO subscriptions.sign_up (company_id, plan_id, price_id, people, name, email, token_hash, ends_at) SELECT company_id, plan_id, id, 1, 'Filled', 'filled-sign-up@example.test', uuid_send(uuidv7()), now() + interval '1 day' FROM subscriptions.price WHERE company_id = ? LIMIT 1").param(owner.companyId()).update();
        // Written after the end of a month.
        owner.put("/api/subscriptions/income", with("active", true)).ok();
        IntegrationTest.everything().sql("INSERT INTO subscriptions.income_wait (company_id, month_end, account_id, amount, entry_id) SELECT company_id, '2020-01-31', (SELECT a.id FROM accounting.account a WHERE a.company_id = e.company_id LIMIT 1), 0, id FROM accounting.entry e WHERE company_id = ? LIMIT 1").param(owner.companyId()).update();
    }
}
