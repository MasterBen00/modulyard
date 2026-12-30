package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class MarketplaceTest extends IntegrationTest {

    private static final String SELLER = "website.seller", PART = "website.seller_order", DISPUTE = "website.dispute", PAYOUT = "website.seller_payout";
    @Autowired private JobWorker worker;

    private static JsonNode part(Browser who, String company) {
        for (var p : who.get("/api/open/portal/" + company).ok().body().get("parts")) if (p.get("key").asString().equals("website.selling")) return p.get("items");
        return null;
    }

    private static JsonNode item(Browser who, String company, String title) { return part(who, company).valueStream().filter(i -> i.get("title").asString().startsWith(title)).findFirst().orElseThrow(() -> new AssertionError(title + " is not in " + part(who, company))); }

    private static Answer act(Browser who, String company, JsonNode item, String act, Map<String, String> values) {
        return who.post("/api/open/portal/" + company + "/act", Map.of("contact", contact(company), "part", "website.selling", "item", item.get("id").asString(), "act", act, "values", values));
    }

    private static String contact(String company) { return everything().sql("SELECT contact_id::text FROM website.seller WHERE company_id = ?::uuid").param(company).query(String.class).single(); }

    private static JsonNode rows(WebsiteDesk d, String type) { return d.owner.post("/api/records/" + type + "/find", Map.of("filters", List.of())).ok().body().get("rows"); }

    private static String mails(String to) { return String.join("\n", everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? ORDER BY id").param(to).query(String.class).list()); }

    @Test
    void aSellerOffersSendsAnswersAndIsPaid() {
        var owner = signUp("Market hall");
        var d = new WebsiteDesk(owner, port, json);
        d.add(WAY, Map.of("name", "Post", "kind", "DELIVER", "charge", 0));
        var company = owner.companyId().toString();
        d.shopper().see("/sell").is(404);
        var rules = new HashMap<String, Object>(Map.of("open", true, "percent", 10, "holdDays", 0));
        owner.put(API + "/market", rules).is(422);
        rules.putAll(Map.of("account", d.books.account("5000"), "unit", d.unit(), "terms", "Send within two days."));
        owner.put(API + "/market", rules).ok();
        assertThat(d.shopper().see("/sell").is(200).plain()).contains("keep 10%").contains("within two days");
        var email = "potter" + System.nanoTime() + "@example.test";
        d.shopper().press("/sell", "business", "Potter & Co", "name", "Pia", "email", "wrong").is(422);
        d.shopper().press("/sell", "business", "Potter & Co", "name", "Pia", "email", email, "message", "Cups").is(200);
        var seller = rows(d, SELLER).get(0).get("id").asString();
        d.act(SELLER, seller, "payout").is(409);
        d.act(SELLER, seller, "approve").ok();

        // In the portal the seller offers something, and the office puts it online.
        var pia = new Browser();
        pia.get("/api/auth/start");
        pia.post("/api/open/portal/" + company + "/code", Map.of("email", email)).ok();
        var code = everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your code: %' ORDER BY id DESC LIMIT 1").param(email).query(String.class).single().replaceAll("\\D", "");
        pia.post("/api/open/portal/" + company + "/enter", Map.of("email", email, "code", code)).ok();
        act(pia, company, item(pia, company, "Your balance"), "offer", Map.of("name", "Clay cup", "price", "0", "stock", "3")).is(422);
        act(pia, company, item(pia, company, "Your balance"), "offer", Map.of("name", "Clay cup", "price", "100", "stock", "3", "about", "Made by hand", "photo", "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")).ok();
        d.shopper().see("/product/clay-cup").is(404);
        act(pia, company, item(pia, company, "Clay cup"), "photo", Map.of()).is(422);
        act(pia, company, item(pia, company, "Clay cup"), "photo", Map.of("photo", "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")).ok();
        assertThat(d.owner.get(API + "/products/" + rows(d, PRODUCT).get(0).get("id").asString()).ok().body().get("pictures")).hasSize(2);
        var product = rows(d, PRODUCT).get(0).get("id").asString();
        d.edit(PRODUCT, product, "online", true).ok();
        d.product(d.work("Our card", 20));
        var page = d.shopper().see("/product/clay-cup").is(200);
        assertThat(page.plain()).contains("From Potter & Co , who also sends it");
        assertThat(d.shopper().see("/seller/potter-co").is(200).plain()).contains("Clay cup").doesNotContain("Our card");
        var cup = d.get(PRODUCT, product).get("itemId").asString();
        act(pia, company, item(pia, company, "Clay cup"), "change", Map.of("price", "110", "stock", "2")).ok();
        assertThat(d.get("catalogue.item", cup).get("salesPrice").asDouble()).isEqualTo(110);

        // Money first, and no more than there is.
        var buyer = "buyer" + System.nanoTime() + "@example.test";
        assertThat(d.shopper().takes(cup, 3).says(buyer).press("/checkout/pay", "pay", "BANK", "seen", "330").status()).isEqualTo(409);
        var shopper = d.shopper().takes(cup, 2).says(buyer);
        shopper.press("/checkout/pay", "pay", "CASH", "seen", shopper.see("/checkout/pay").is(200).field("seen")).is(422);
        var order = shopper.done("BANK");
        var id = d.only().get("id").asString();
        assertThat(d.get(PART, rows(d, PART).get(0).get("id").asString()).get("state").asString()).isEqualTo("WAITING");
        assertThat(part(pia, company).toString()).doesNotContain("Order ");
        assertThat(d.shopper().takes(cup, 1).says(buyer).press("/checkout/pay", "pay", "BANK", "seen", "110").status()).isEqualTo(409);
        d.act(ORDER, id, "paid").ok();
        assertThat(mails(email)).contains("Please send order");
        d.act(ORDER, id, "sent").is(409);
        var toSend = item(pia, company, "Order ");
        assertThat(toSend.toString()).contains("5 Lake Road").contains("2 x Clay cup");
        act(pia, company, toSend, "sent", Map.of("tracking", "PARCEL-7")).ok();
        assertThat(d.get(ORDER, id).get("state").asString()).isEqualTo("SENT");
        assertThat(shopper.see(order).plain()).contains("Potter & Co : sent on").contains("PARCEL-7");
        d.act(ORDER, id, "cancel").is(409);
        var part = d.get(PART, rows(d, PART).get(0).get("id").asString());
        double sold = part.get("amount").asDouble();
        assertThat(sold).isBetween(191.0, 220.0);
        assertThat(part.get("commission").asDouble()).isCloseTo(sold / 10, org.assertj.core.data.Offset.offset(0.01));

        // While something is wrong nothing is paid out.
        shopper.press(order + "/trouble", "part", rows(d, PART).get(0).get("id").asString(), "problem", "One is broken").is(303);
        shopper.press(order + "/trouble", "part", rows(d, PART).get(0).get("id").asString(), "problem", "Again").is(409);
        assertThat(mails(email)).contains("Something is wrong with");
        d.act(SELLER, seller, "payout").is(409);
        act(pia, company, item(pia, company, "Something is wrong"), "reply", Map.of("reply", "Sorry, take off 50")).ok();
        var trouble = rows(d, DISPUTE).get(0).get("id").asString();
        assertThat(d.get(DISPUTE, trouble).get("reply").asString()).contains("take off 50");
        d.act(DISPUTE, trouble, "close").is(422);
        d.edit(DISPUTE, trouble, "takeBack", 100000, "decision", "You get 50 back.").is(422);
        d.edit(DISPUTE, trouble, "takeBack", 50, "decision", "You get 50 back.").ok();
        d.act(DISPUTE, trouble, "close").ok();
        assertThat(mails(buyer)).contains("About your order");

        d.act(SELLER, seller, "payout").ok();
        var payout = d.get(PAYOUT, rows(d, PAYOUT).get(0).get("id").asString());
        double due = sold - part.get("commission").asDouble() - 50;
        assertThat(payout.get("amount").asDouble()).isCloseTo(due, org.assertj.core.data.Offset.offset(0.001));
        var bill = d.get("accounting.bill", payout.get("billId").asString());
        assertThat(bill.get("total").asDouble()).isCloseTo(due, org.assertj.core.data.Offset.offset(0.001));
        assertThat(bill.get("state").asString()).isEqualTo("DRAFT");
        d.act(SELLER, seller, "payout").is(409);
        assertThat(item(pia, company, "Order ").get("state").asString()).isEqualTo("Paid out");
        d.act("accounting.bill", payout.get("billId").asString(), "post").ok();
        worker.runWaiting();
        d.books.check();

        // A cancelled order gives the pieces back, and who is stopped sells nothing more.
        act(pia, company, item(pia, company, "Clay cup"), "change", Map.of("price", "110", "stock", "1")).ok();
        var second = d.shopper().takes(cup, 1).says(buyer);
        var other = second.done("BANK");
        assertThat(d.get(PRODUCT, product).get("sellerStock").asDouble()).isZero();
        second.press(other + "/cancel").is(303);
        assertThat(d.get(PRODUCT, product).get("sellerStock").asDouble()).isEqualTo(1);
        d.act(SELLER, seller, "stop").ok();
        d.shopper().see("/product/clay-cup").is(404);
        d.shopper().see("/seller/potter-co").is(404);
        d.edit(PRODUCT, product, "online", true).is(422);
        assertThat(owner.get(API + "/market").ok().body().get("sellers").size()).isEqualTo(1);
    }
}
