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
        assertThat(order.get("values").get("reference").asString()).isEqualTo("PO 77");
        assertThat(d.get("sales.order", order.get("values").get("orderId").asString()).get("reference").asString()).isEqualTo("PO 77");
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
    void colleaguesApproveTheExactPurchaseBeforeAnOrderExists() {
        var d = new WebsiteDesk(signUp("Purchase review"), port, json);
        d.site.put("trade", "ALSO");
        d.save();
        var item = d.work("Office tea", 20);
        d.product(item);
        var email = newEmail();
        var payer = d.add(BUYER, Map.of("business", "Corner Cafe", "name", "Buyer", "email", email, "onAccount", true,
                "purchaseApproval", true, "approvesPurchases", true));
        d.act(BUYER, payer, "approve").ok();
        var contact = d.get(BUYER, payer).get("contactId").asString();
        var managerEmail = newEmail();
        var manager = d.add(BUYER, Map.of("business", "Corner Cafe", "name", "Approver", "email", managerEmail,
                "contactId", contact, "approvesPurchases", true));
        d.act(BUYER, manager, "approve").ok();
        var outsiderEmail = newEmail();
        var outsider = d.add(BUYER, Map.of("business", "Other company", "name", "Outsider", "email", outsiderEmail, "approvesPurchases", true));
        d.act(BUYER, outsider, "approve").ok();
        var buyer = d.shopper();
        var approver = d.shopper();
        var other = d.shopper();
        enter(buyer, email);
        enter(approver, managerEmail);
        enter(other, outsiderEmail);

        String path = "/account/purchases";
        buyer.takes(item, 1).says(email, "reference", "PO A");
        assertThat(buyer.done("ACCOUNT")).isEqualTo(path);
        assertThat(d.orders()).isEmpty();
        assertThat(buyer.done("ACCOUNT")).isEqualTo(path);
        var first = approver.see(path).is(200).field("request");
        assertThat(other.see(path).plain()).doesNotContain("PO A");
        other.press(path, "request", first, "decision", "approve").is(404);
        buyer.press(path, "request", first, "decision", "approve").is(403);
        approver.press(path, "request", first, "decision", "reject").is(303);
        assertThat(buyer.see(path).plain()).contains("Rejected");
        assertThat(buyer.done("ACCOUNT")).isEqualTo(path);
        assertThat(d.orders()).isEmpty();

        buyer.says(email, "reference", "PO B");
        assertThat(buyer.done("ACCOUNT")).isEqualTo(path);
        var replacement = approver.see(path).field("request");
        assertThat(replacement).isNotEqualTo(first);
        for (int attempt = 0; attempt < 2; attempt++) approver.press(path, "request", replacement, "decision", "approve").is(303);
        buyer.press("/basket/change", "item", item, "quantity", 2).is(303);
        assertThat(buyer.done("ACCOUNT")).isEqualTo(path);
        var changed = approver.see(path).field("request");
        assertThat(changed).isNotEqualTo(replacement);
        assertThat(d.orders()).isEmpty();
        approver.press(path, "request", changed, "decision", "approve").is(303);
        assertThat(buyer.see(buyer.done("ACCOUNT")).plain()).contains("PO B", "40.00");
        assertThat(d.orders()).hasSize(1);
    }

    @Test
    void aSavedListKeepsQuantitiesAndUsesTheCurrentCatalogue() {
        var d = new WebsiteDesk(signUp("Reorder lists"), port, json);
        var tea = d.work("Black tea", 20);
        var coffee = d.work("Old coffee", 10);
        var room = new Stockroom(d.owner);
        var filters = room.item("Coffee filters", 10);
        d.edit("catalogue.item", filters, "salesPrice", 25).ok();
        d.product(filters);
        room.receive(Stockroom.line(filters, 2));
        d.product(tea);
        var old = d.product(coffee);
        var email = newEmail();
        var shopper = d.shopper();
        var other = d.shopper();
        enter(shopper, email);
        enter(other, newEmail());
        shopper.takes(tea, 2).takes(coffee, 1).takes(filters, 2);
        assertThat(shopper.see("/basket").plain()).contains("Save basket as a list");
        var path = "/account/lists";
        shopper.press(path, "action", "save", "name", "Office supplies").is(303);
        shopper.press(path, "action", "save", "name", "office supplies").is(409);
        var id = shopper.see(path).is(200).field("list");
        other.press(path, "action", "load", "list", id).is(404);
        other.press(path, "action", "remove", "list", id).is(404);
        shopper.press("/basket/change", "item", tea, "remove", "1").is(303);
        shopper.press("/basket/change", "item", coffee, "remove", "1").is(303);
        shopper.press("/basket/change", "item", filters, "remove", "1").is(303);
        d.edit("catalogue.item", tea, "salesPrice", 30).ok();
        d.edit(PRODUCT, old, "online", false).ok();
        d.shopper().takes(filters, 1).says(newEmail()).done("BANK");
        assertThat(shopper.press(path, "action", "load", "list", id).is(200).plain()).contains(
                "Added 1 lines", "Skipped items", "Old coffee", "This item is no longer available online.",
                "Coffee filters", "There is not enough stock for the saved quantity.");
        assertThat(shopper.press(path, "action", "load", "list", id).is(200).plain()).contains("0 lines", "1 already in the basket");
        assertThat(shopper.see("/basket").plain()).contains("Black tea", "60.00").doesNotContain("Old coffee", "Coffee filters");
        shopper.press(path, "action", "remove", "list", id).is(303);
        assertThat(shopper.see(path).plain()).contains("Save a list from your basket");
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
