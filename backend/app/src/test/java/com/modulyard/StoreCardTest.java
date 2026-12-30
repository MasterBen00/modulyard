package com.modulyard;

import static com.modulyard.WebsiteDesk.ORDER;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/** The checkout of the store with the page of a payment service. */
@Import(OnlinePaymentsTest.Service.class)
class StoreCardTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static void known(String page, String state, String amount) { OnlinePaymentsTest.KNOWN.put(page, Map.of("state", state, "amount", amount, "currency", "BDT", "payment", "pi_" + page)); }

    private void message(Browser owner, String page) {
        var address = owner.get("/api/connections").ok().body().get("connections").get(0).get("incoming").asString();
        new Browser().send("POST", java.net.URI.create(address).getPath(), Map.of("event", UUID.randomUUID().toString(), "about", "page", "id", page)).ok();
        for (int i = 0; i < 3; i++) worker.runWaiting();
    }

    /** As if the time to pay is over. */
    private void late(WebsiteDesk d, String order, int minutes) {
        everything().sql("UPDATE website.store_order SET pay_by = now() - make_interval(mins => ?) WHERE id = ?::uuid").params(minutes, order).update();
        everything().sql("DELETE FROM platform.job WHERE kind = 'website.expire' AND payload->>'order' = ?").param(order).update();
        everything().sql("INSERT INTO platform.job (company_id, kind, payload, run_at) VALUES (?, 'website.expire', jsonb_build_object('order', ?), now())").params(d.owner.companyId(), order).update();
        for (int i = 0; i < 3; i++) worker.runWaiting();
    }

    private JsonNode of(WebsiteDesk d, String email) {
        for (var r : d.orders()) if (d.get(ORDER, r.get("id").asString()).get("email").asString().equals(email)) return d.record(ORDER, r.get("id").asString());
        throw new AssertionError(email);
    }

    @Test
    void anOrderIsPaidOnTheOtherPageAndTheMoneyCanGoBack() {
        var d = new WebsiteDesk(signUp("Card store"), port, json);
        var item = d.work("Tour", 200);
        d.product(item);
        d.site.put("payCard", true);
        d.save();
        var email = newEmail();
        var s = d.shopper().takes(item, 1).says(email);
        // It is offered only once a service is connected.
        assertThat(s.see("/checkout/pay").text()).doesNotContain("value=\"CARD\"");
        s.order("CARD").is(422);
        d.owner.post("/api/connections", Map.of("connector", "test-payments", "settings", Map.of("key", UUID.randomUUID().toString().substring(0, 8)))).ok();
        assertThat(s.see("/checkout/pay").text()).contains("value=\"CARD\"");
        assertThat(s.order("CARD").is(303).to()).endsWith("/pay");
        var order = of(d, email);
        var id = order.get("id").asString();
        var path = "/order/" + order.get("values").get("code").asString();
        assertThat(s.see(path + "/pay").is(200).plain()).contains("Go to the payment page");
        var to = s.see(path + "/pay?go=1").is(303).to();
        assertThat(to).startsWith("https://pay.test/");
        assertThat(s.see(path + "/pay?go=1").is(303).to()).isEqualTo(to);
        s.see("/order/ffffffffffffffffffffffff/pay?go=1").is(404);
        assertThat(d.get(ORDER, id).get("state").asString()).isEqualTo("WAITING");

        var page = to.substring(to.lastIndexOf('/') + 1);
        known(page, "PAID", "200");
        message(d.owner, page);
        message(d.owner, page);
        assertThat(d.get(ORDER, id).get("state").asString()).isEqualTo("OPEN");
        assertThat(d.get(ORDER, id).get("paidOn").isNull()).isFalse();
        assertThat(everything().sql("SELECT count(*)::int FROM accounting.receipt WHERE company_id = ?").param(d.owner.companyId()).query(Integer.class).single()).isEqualTo(1);
        assertThat(s.see(path).plain()).contains("Paid on");
        s.see(path + "/pay?go=1").is(409);

        d.act(ORDER, id, "cancel").ok();
        d.act(ORDER, id, "refund").ok();
        d.act(ORDER, id, "refund").is(409);
        assertThat(d.get(ORDER, id).get("refundId").isNull()).isTrue();
        worker.runWaiting();
        assertThat(d.get(ORDER, id).get("refundId").isNull()).isFalse();
        assertThat(d.get(ORDER, id).get("refunding").asBoolean()).isFalse();
        d.books.check();
    }

    @Test
    void anOrderWaitsForABankButNotForEver() {
        var d = new WebsiteDesk(signUp("Slow bank"), port, json);
        var item = d.work("Tour", 200);
        d.product(item);
        d.site.put("payCard", true);
        d.save();
        d.owner.post("/api/connections", Map.of("connector", "test-payments", "settings", Map.of("key", UUID.randomUUID().toString().substring(0, 8)))).ok();
        String slow = newEmail(), left = newEmail(), paid = newEmail();
        var pages = new java.util.HashMap<String, String>();
        for (var email : java.util.List.of(slow, left, paid)) {
            var s = d.shopper().takes(item, 1).says(email);
            var path = s.done("CARD");
            var to = s.see(path + "/pay?go=1").is(303).to();
            pages.put(email, to.substring(to.lastIndexOf('/') + 1));
        }
        known(pages.get(slow), "PENDING", "200");
        message(d.owner, pages.get(slow));
        var slowId = of(d, slow).get("id").asString();
        late(d, slowId, 90);
        assertThat(d.get(ORDER, slowId).get("state").asString()).isEqualTo("WAITING");
        assertThat(d.shopper().see("/order/" + of(d, slow).get("values").get("code").asString()).plain()).contains("Your bank is still working");

        // The message was lost, but the check before the end finds the money.
        known(pages.get(paid), "PAID", "200");
        var paidId = of(d, paid).get("id").asString();
        late(d, paidId, 1);
        assertThat(d.get(ORDER, paidId).get("state").asString()).isEqualTo("OPEN");

        var leftId = of(d, left).get("id").asString();
        late(d, leftId, 90);
        assertThat(d.get(ORDER, leftId).get("state").asString()).isEqualTo("EXPIRED");
        // Money that comes after all is kept for the customer, and somebody looks at it.
        known(pages.get(left), "PAID", "200");
        message(d.owner, pages.get(left));
        assertThat(everything().sql("SELECT state FROM accounting.online_payment WHERE page_id = ?").param(pages.get(left)).query(String.class).single()).isEqualTo("REVIEW");
        d.books.check();
    }
}
