package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static com.modulyard.website.Website.QUESTION;
import static com.modulyard.website.Website.REVIEW;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The store together with the stock module. */
class WebsiteStockTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static String goods(Stockroom room, WebsiteDesk d, String name, int many) {
        var item = room.item(name, 60);
        d.edit("catalogue.item", item, "salesPrice", 100).ok();
        if (many > 0) room.receive(Stockroom.line(item, many));
        d.product(item);
        return item;
    }

    @Test
    void theLastOneGoesToOneCustomer() {
        var d = new WebsiteDesk(signUp("Last"), port, json);
        var room = new Stockroom(d.owner);
        var item = goods(room, d, "Vase", 1);
        var shoppers = java.util.stream.IntStream.range(0, 6).mapToObj(i -> d.shopper().takes(item, 1).says(newEmail())).toList();
        var answers = together(6, i -> shoppers.get(i).press("/checkout/pay", "pay", "BANK", "seen", "100.00"));
        assertThat(answers.stream().filter(a -> a.status() == 303)).hasSize(1);
        assertThat(answers.stream().filter(a -> a.status() == 409)).hasSize(5);
        assertThat(d.orders()).hasSize(1);
        assertThat(d.shopper().see("/product/vase").plain()).contains("Sold out");

        // Nobody pays, so it is free again after the set time.
        var id = d.only().get("id").asString();
        everything().sql("UPDATE website.store_order SET pay_by = now() - interval '1 minute' WHERE id = ?::uuid").param(id).update();
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'website.expire' AND status = 'waiting'").update();
        worker.runWaiting();
        assertThat(d.get(ORDER, id).get("state").asString()).isEqualTo("EXPIRED");
        assertThat(d.shopper().see("/product/vase").plain()).contains("Only 1 left");
        d.shopper().takes(item, 1).says(newEmail()).done("CASH");
    }

    @Test
    void theDeliverySendsTheOrderAndBillsIt() {
        var d = new WebsiteDesk(signUp("Parcel"), port, json);
        var room = new Stockroom(d.owner);
        var item = goods(room, d, "Mug", 10);
        var email = newEmail();
        var s = d.shopper().takes(item, 3).says(email);
        var path = s.done("CASH");
        var order = d.only();
        assertThat(order.get("values").get("byStock").asBoolean()).isTrue();
        d.act(ORDER, order.get("id").asString(), "sent").is(409);
        var delivery = everything().sql("SELECT document_id::text FROM accounting.order_link WHERE order_id = ?::uuid AND way = 'MOVED'").param(order.get("values").get("orderId").asString()).query(String.class).list().getFirst();
        room.act(Stockroom.DELIVERY, delivery, "deliver").ok();
        assertThat(d.only().get("values").get("state").asString()).isEqualTo("SENT");
        assertThat(s.see(path).plain()).contains("Sent on");
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'website.bill' AND status = 'waiting'").update();
        worker.runWaiting();
        // The driver brings the cash, which pays the invoice.
        d.act(ORDER, order.get("id").asString(), "paid").ok();
        assertThat(everything().sql("SELECT balance FROM accounting.invoice WHERE company_id = ?").param(d.owner.companyId()).query(BigDecimal.class).single()).isEqualByComparingTo("0");
        d.books.check();
    }

    @Test
    void someProductsAreSoldBeforeTheyArrive() {
        var d = new WebsiteDesk(signUp("Later"), port, json);
        var room = new Stockroom(d.owner);
        var item = goods(room, d, "Chair", 0);
        var s = d.shopper();
        assertThat(s.see("/product/chair").plain()).contains("Sold out");
        var product = d.owner.post("/api/records/" + PRODUCT + "/find", Map.of("filters", java.util.List.of())).ok().body().get("rows").get(0).get("id").asString();
        d.edit(PRODUCT, product, "withoutStock", true).ok();
        assertThat(s.see("/product/chair").plain()).contains("Sent as soon as we have it");
        s.takes(item, 2).says(newEmail()).done("CASH");
        assertThat(d.only().get("values").get("state").asString()).isEqualTo("OPEN");
    }

    @Test
    void peopleHearWhenItIsBackAndBuyersWriteReviews() {
        var d = new WebsiteDesk(signUp("Reviews"), port, json);
        var room = new Stockroom(d.owner);
        var item = goods(room, d, "Lamp", 0);
        String rina = newEmail(), eve = newEmail();
        var s = d.shopper();
        assertThat(s.see("/product/lamp").plain()).contains("Tell me when it is back");
        s.press("/product/lamp/tell", "item", item, "email", "wrong").is(422);
        s.press("/product/lamp/tell", "item", item, "email", eve).is(303);
        d.owner.daily();
        worker.runWaiting();
        var mails = "SELECT count(*) FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' = 'Lamp is back'";
        assertThat(everything().sql(mails).param(eve).query(Integer.class).single()).isZero();
        room.receive(Stockroom.line(item, 5));
        d.owner.daily();
        worker.runWaiting();
        d.owner.daily();
        worker.runWaiting();
        assertThat(everything().sql(mails).param(eve).query(Integer.class).single()).isEqualTo(1);
        s.press("/product/lamp/tell", "item", item, "email", eve).is(409);

        s.press("/product/lamp/wish", "on", "yes").is(303);
        s.press("/account", "email", rina).is(200);
        s.press("/account/enter", "token", WebsiteFill.token(rina)).is(303);
        s.press("/product/lamp/wish", "on", "yes").is(303);
        assertThat(s.see("/account").plain()).contains("My list", "Lamp");
        s.press("/product/lamp/review", "stars", 5, "name", "Rina").is(409);
        s.takes(item, 1).says(rina).done("CASH");
        s.press("/product/lamp/review", "stars", 5, "name", "Rina").is(409);
        everything().sql("UPDATE website.store_order SET state = 'SENT' WHERE company_id = ?").param(d.owner.companyId()).update();
        assertThat(s.see("/product/lamp").plain()).contains("Write a review");
        s.press("/product/lamp/review", "stars", 9, "name", "Rina").is(422);
        s.press("/product/lamp/review", "stars", 4, "name", "Rina", "text", "Bright <b>light</b>").is(303);
        s.press("/product/lamp/review", "stars", 1, "name", "Rina").is(409);
        assertThat(d.shopper().see("/product/lamp").plain()).doesNotContain("Bright").contains("Nobody has written a review yet");
        var review = d.owner.post("/api/records/" + REVIEW + "/find", Map.of("filters", java.util.List.of())).ok().body().get("rows").get(0).get("id").asString();
        d.act(REVIEW, review, "show").ok();
        d.edit(REVIEW, review, "answer", "Thank you!").ok();
        var page = d.shopper().see("/product/lamp").is(200);
        assertThat(page.plain()).contains("from 1 review", "Thank you!");
        assertThat(page.text()).contains("&lt;b&gt;light").doesNotContain("<b>light").contains("aggregateRating");
        d.act(REVIEW, review, "hide").ok();
        assertThat(d.shopper().see("/product/lamp").plain()).doesNotContain("Thank you!");
    }

    @Test
    void aBasketLeftBehindIsRememberedOnceAndOnlyWhenAsked() {
        var d = new WebsiteDesk(signUp("Left"), port, json);
        var item = goods(new Stockroom(d.owner), d, "Clock", 5);
        assertThat(d.shopper().takes(item, 1).see("/checkout").plain()).doesNotContain("leave my basket");
        d.site.put("remind", true);
        d.save();
        String asked = newEmail(), silent = newEmail(), buyer = newEmail();
        var first = d.shopper().takes(item, 2);
        assertThat(first.see("/checkout").plain()).contains("leave my basket");
        first.says(asked, "remind", "1");
        d.shopper().takes(item, 1).says(silent);
        var bought = d.shopper().takes(item, 1).says(buyer, "remind", "1");
        d.owner.daily();
        var mails = "SELECT count(*) FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your basket at%'";
        java.util.function.Function<String, Long> sent = to -> everything().sql(mails).param(to).query(Long.class).single();
        assertThat(sent.apply(asked)).isZero();
        everything().sql("UPDATE website.cart SET updated_at = now() - interval '1 day' WHERE company_id = ?").param(d.owner.companyId()).update();
        bought.done("CASH");
        d.owner.daily();
        d.owner.daily();
        assertThat(List.of(sent.apply(asked), sent.apply(silent), sent.apply(buyer))).containsExactly(1L, 0L, 0L);

        // The link gives another browser the goods, and nothing about the person.
        var text = everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE 'Your basket at%'").param(asked).query(String.class).single();
        assertThat(text).contains("- Clock");
        var token = text.replaceAll("(?s).*/basket/back\\?token=(\\S+).*", "$1");
        var other = d.shopper();
        assertThat(other.see("/basket/back?token=" + token).is(200).plain()).contains("Your basket is still here");
        other.press("/basket/back", "token", token).is(303);
        assertThat(other.see("/basket").plain()).contains("Clock");
        assertThat(other.see("/checkout").text()).contains("Checkout").doesNotContain(asked, "Rina Das", "5 Lake Road");
        assertThat(other.see("/basket/back?token=wrong").plain()).contains("does not work any more");
    }

    @Test
    void aQuestionIsAnsweredByMailAndProductsCanBeCompared() {
        var d = new WebsiteDesk(signUp("Ask"), port, json);
        var room = new Stockroom(d.owner);
        goods(room, d, "Red chair", 2);
        goods(room, d, "Blue chair", 0);
        var ids = everything().sql("SELECT address, id::text FROM website.product WHERE company_id = ?").param(d.owner.companyId()).query((r, n) -> Map.entry(r.getString(1), r.getString(2))).list().stream().collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        d.edit(PRODUCT, ids.get("red-chair"), "facts", List.of(Map.of("name", "Weight", "value", "4 kg"), Map.of("name", "Wood", "value", "Oak"))).ok();
        d.edit(PRODUCT, ids.get("blue-chair"), "facts", List.of(Map.of("name", "weight", "value", "5 kg"))).ok();
        var s = d.shopper();
        assertThat(s.see("/product/red-chair").plain()).contains("4 kg", "Nobody has asked anything yet");
        var both = s.see("/compare?p=red-chair&p=blue-chair&p=nothing").is(200).plain();
        assertThat(both).contains("4 kg", "5 kg", "Oak", "Sold out");
        assertThat(both.split("(?i)weight")).hasSize(2);
        assertThat(s.see("/compare?p=red-chair").plain()).contains("Choose at least two");

        var email = newEmail();
        s.press("/product/red-chair/ask", "name", "Rina", "email", "wrong", "question", "Is it <b>strong</b>?").is(422);
        s.press("/product/red-chair/ask", "name", "Rina", "email", email, "question", "Is it <b>strong</b>?").is(303);
        assertThat(s.see("/product/red-chair").plain()).doesNotContain("strong");
        var id = d.owner.post("/api/records/" + QUESTION + "/find", Map.of("filters", List.of())).ok().body().get("rows").get(0).get("id").asString();
        d.act(QUESTION, id, "show").is(409);
        d.edit(QUESTION, id, "answer", "Yes, it holds 150 kg.").ok();
        d.act(QUESTION, id, "show").ok();
        assertThat(s.see("/product/red-chair").text()).contains("150 kg", "&lt;b&gt;strong").doesNotContain("Rina", email);
        d.act(QUESTION, id, "hide").ok();
        assertThat(s.see("/product/red-chair").plain()).doesNotContain("150 kg");
        d.act(QUESTION, id, "show").ok();
        assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE payload->>'to' = ? AND payload->>'text' LIKE '%150 kg%'").param(email).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void somethingNewCanBeOrderedAhead() {
        var d = new WebsiteDesk(signUp("Soon"), port, json);
        var room = new Stockroom(d.owner);
        var item = goods(room, d, "Lamp", 0);
        d.edit("catalogue.item", item, "comesOn", java.time.LocalDate.now().plusDays(30).toString(), "preorderMost", 3).ok();
        var s = d.shopper();
        assertThat(s.see("/product/lamp").plain()).contains("Order ahead, it comes on");
        s.takes(item, 2).says(newEmail()).done("CASH");
        assertThat(d.only().get("values").get("state").asString()).isEqualTo("OPEN");
        assertThat(d.shopper().takes(item, 2).says(newEmail()).press("/checkout/pay", "pay", "CASH", "seen", "200.00").status()).isEqualTo(409);
    }
}
