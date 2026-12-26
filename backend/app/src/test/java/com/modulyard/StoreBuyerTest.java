package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A store for business customers: access, their own prices, buying by code and paying by invoice. */
class StoreBuyerTest extends IntegrationTest {

    private static final String BUYER = "website.buyer";
    @Autowired JobWorker worker;

    private static void enter(Shopper s, String email) {
        s.press("/account", "email", email).is(200);
        s.press("/account/enter", "token", WebsiteFill.token(email)).is(303);
    }

    @Test
    void onlyApprovedBusinessesSeePricesAndBuyOnAccount() {
        var d = new WebsiteDesk(signUp("Trade"), port, json);
        d.site.put("trade", "SOMETIMES");
        d.owner.put(API + "/settings", d.site).is(422);
        d.site.put("trade", "ONLY");
        d.save();
        var item = d.work("Coffee beans", 100);
        d.edit("catalogue.item", item, "code", "BEAN-1").ok();
        d.product(item, "address", "beans");
        d.live("Home", "start", Map.of("kind", "PRODUCTS", "title", "New", "look", "NEWEST", "items", List.of()));

        // Everybody else is kept out, also by hand-made requests.
        var stranger = d.shopper();
        assertThat(stranger.see("/shop").is(200).plain()).contains("For business customers").doesNotContain("Coffee beans");
        assertThat(stranger.see("/product/beans").plain()).doesNotContain("100.00");
        assertThat(stranger.see("/start").plain()).doesNotContain("100.00");
        assertThat(stranger.see("/sitemap.xml").text()).doesNotContain("beans");
        stranger.press("/basket", "item", item, "quantity", 1).is(403);
        stranger.press("/quick", "lines", "BEAN-1 1").is(403);

        // Asking twice makes one record, and the answer does not tell.
        var email = newEmail();
        stranger.press("/trade", "business", "Corner cafe", "name", "Rina").is(422);
        for (int i = 0; i < 2; i++) assertThat(stranger.press("/trade", "business", "Corner cafe", "name", "Rina Das", "email", email.toUpperCase(), "message", "Beans").is(200).plain()).contains("Thank you");
        var asked = d.owner.post("/api/records/" + BUYER + "/find", Map.of("filters", List.of())).ok().body().get("rows");
        assertThat(asked).hasSize(1);
        var buyer = asked.get(0).get("id").asString();
        enter(stranger, email);
        assertThat(stranger.see("/shop").plain()).contains("no access to this store yet");

        d.edit(BUYER, buyer, "onAccount", true, "most", 1000).ok();
        d.act(BUYER, buyer, "approve").ok();
        var contact = d.get(BUYER, buyer).get("contactId").asString();
        d.edit("contacts.contact", contact, "creditLimit", 500).ok();
        assertThat(stranger.see("/shop").plain()).contains("Coffee beans");

        // Codes with a number behind them; what is not known is told.
        var added = stranger.press("/quick", "lines", "bean-1 2\nNO-SUCH;4\n\nBEAN-1\t1").is(200).plain();
        assertThat(added).contains("2 products added", "NO-SUCH: we do not know this code");
        stranger.says(email, "reference", "PO 77");
        assertThat(stranger.see("/checkout/pay").plain()).contains("By invoice", "Corner cafe");
        var path = stranger.done("ACCOUNT");
        assertThat(stranger.see(path).plain()).contains("PO 77", "by invoice");
        var order = d.only();
        assertThat(order.get("values").get("state").asString()).isEqualTo("OPEN");
        assertThat(order.get("values").get("contactId").asString()).isEqualTo(contact);
        d.act(ORDER, order.get("id").asString(), "paid").is(409);

        // 300 of 500 is used, sent or not.
        stranger.press(path + "/again").is(303);
        stranger.says(email);
        assertThat(stranger.press("/checkout/pay", "pay", "ACCOUNT", "seen", stranger.see("/checkout/pay").field("seen")).is(409).plain()).contains("200.00 more on account");
        d.act(ORDER, order.get("id").asString(), "sent").ok();
        worker.runWaiting();
        assertThat(stranger.see(path).plain()).contains("Invoice");
        stranger.press("/checkout/pay", "pay", "ACCOUNT", "seen", stranger.see("/checkout/pay").field("seen")).is(409);
        stranger.press("/basket/change", "item", item, "quantity", 2).is(303);
        stranger.done("ACCOUNT");

        // Larger than agreed.
        stranger.takes(item, 11).says(email);
        assertThat(stranger.press("/checkout/pay", "pay", "BANK", "seen", stranger.see("/checkout/pay").field("seen")).is(409).plain()).contains("up to");

        d.act(BUYER, buyer, "stop").ok();
        assertThat(stranger.see("/shop").plain()).doesNotContain("Coffee beans");
        stranger.press(path + "/again").is(409);
    }

    @Test
    void nobodyElseMayPayLater() {
        var d = new WebsiteDesk(signUp("Open shop"), port, json);
        var item = d.work("Tea", 10);
        d.product(item);
        assertThat(d.shopper().see("/trade").status()).isEqualTo(404);
        var s = d.shopper().takes(item, 1).says(newEmail(), "reference", "PO 1");
        s.press("/checkout/pay", "pay", "ACCOUNT", "seen", "10.00").is(422);
        assertThat(s.see(s.done("BANK")).plain()).doesNotContain("PO 1");
    }
}
