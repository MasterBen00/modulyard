package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Gift cards bought and used in the online store. The till keeps the cards. */
class StoreGiftCardTest extends IntegrationTest {

    @org.springframework.beans.factory.annotation.Autowired com.modulyard.platform.internal.jobs.JobWorker worker;

    @Test
    void aCardIsSoldAndPaysAndTheBooksKnowWhatIsOwed() {
        var d = new WebsiteDesk(signUp("Presents"), port, json);
        var owner = d.owner;
        owner.post("/api/pos/settings/usual").ok();
        var item = d.work("Lamp repair", 100);
        d.product(item);
        var gift = d.add("catalogue.item", Map.of("name", "Gift card", "kind", "SERVICE", "state", "ACTIVE", "unitId", d.unit(), "salesPrice", 150));
        d.product(gift);
        owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "giftItemId", gift, "giftMonths", 12)).ok();
        d.add(COUPON, Map.of("code", "TEN", "kind", "PERCENT", "value", 10));

        // A coupon does not make money cheaper.
        var s = d.shopper().takes(gift, 1);
        s.press("/checkout", "name", "Rina", "email", newEmail()).is(303);
        s.press("/basket/coupon", "code", "TEN").is(303);
        assertThat(s.see("/checkout/pay").field("seen")).startsWith("150");
        s.press("/basket/coupon").is(303);
        var path = s.order("TEST").is(303).to().substring(s.base.length()).replace("/pay", "");
        s.press(path + "/pay", "result", "paid").is(303);
        s.press(path + "/pay", "result", "paid");
        var page = s.see(path).plain();
        assertThat(page).contains("Your gift card").doesNotContain("Your gift cards");
        var code = page.replaceAll(".*(G(-[2-9A-Z]{4}){3}).*", "$1");
        assertThat(owed(d)).isEqualByComparingTo("150");
        assertThat(d.books.figure(d.books.report("trial_balance", "on=2099-12-31"), "Sales", 2)).isEqualByComparingTo("0");

        // It pays all of the first order and the rest of the second one. Lower case and spaces do not matter.
        var buyer = d.shopper().takes(item, 1).says(newEmail());
        buyer.press("/basket/gift", "code", "G-AAAA-AAAA-AAAA").is(303);
        assertThat(buyer.see("/checkout/pay").plain()).contains("I have a gift card");
        buyer.press("/checkout/pay", "pay", "BANK", "seen", "100.00").is(409);
        buyer.press("/basket/gift", "code", " " + code.toLowerCase()).is(303);
        assertThat(buyer.see("/checkout/pay").plain()).contains("There is nothing to pay");
        var first = buyer.press("/checkout/pay", "seen", buyer.see("/checkout/pay").field("seen")).is(303).to().substring(s.base.length()).replace("?new", "");
        assertThat(buyer.see(first).plain()).contains("Nothing to pay");
        assertThat(owed(d)).isEqualByComparingTo("50");
        d.act(ORDER, d.orders().valueStream().filter(o -> o.get("values").get("giftCode") != null && !o.get("values").get("giftCode").isNull()).findFirst().orElseThrow().get("id").asString(), "sent").ok();
        worker.runWaiting();
        assertThat(buyer.see(first).plain()).contains("Invoice");
        assertThat(d.books.report("trial_balance", "on=2099-12-31").toString()).doesNotContain("1100 Customers");
        var again = d.shopper().takes(item, 1).says(newEmail());
        again.press("/basket/gift", "code", code).is(303);
        assertThat(again.see("/checkout/pay").field("seen")).startsWith("50");
        var second = again.done("BANK");
        assertThat(again.see(second).plain()).contains("Paid with a gift card");
        assertThat(owed(d)).isEqualByComparingTo("0");
        var empty = d.shopper().takes(item, 1).says(newEmail());
        empty.press("/basket/gift", "code", code).is(303);
        assertThat(empty.see("/checkout/pay").plain()).contains("Nothing is left on this gift card");

        // Cancelled, so the money is on the card again.
        again.press(second + "/cancel").is(303);
        assertThat(owed(d)).isEqualByComparingTo("50");
        assertThat(owner.get("/api/pos/gift-cards/" + code).ok().body().get("balance").asDouble()).isEqualTo(50);
    }

    /** An account without a balance is not on the report. */
    private static java.math.BigDecimal owed(WebsiteDesk d) {
        var report = d.books.report("trial_balance", "on=2099-12-31");
        return report.toString().contains("Gift cards not used yet") ? d.books.figure(report, "Gift cards not used yet", 2) : java.math.BigDecimal.ZERO;
    }
}
