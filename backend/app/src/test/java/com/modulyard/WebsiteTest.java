package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WebsiteTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private WebsiteDesk desk(String company) { return new WebsiteDesk(signUp(company), port, json); }

    private static long count(String text, Object... values) { return everything().sql(text).params(values).query(Long.class).single(); }
    private static List<String> mails(String email) { return everything().sql("SELECT payload->>'subject' FROM platform.job WHERE payload->>'to' = ? ORDER BY id").param(email).query(String.class).list(); }

    private void run(String kind) {
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = ? AND status = 'waiting'").param(kind).update();
        worker.runWaiting();
    }

    private static void number(tools.jackson.databind.JsonNode value, String expected) { assertThat(new BigDecimal(value.asString())).isEqualByComparingTo(expected); }

    @Test
    void erasingACustomerRemovesTheirSavedListsAndKeepsTheOtherCustomersLists() {
        var d = desk("Saved-list privacy");
        var email = "erase-list@example.test";
        var other = "keep-list@example.test";
        var contact = d.add("contacts.contact", Map.of("name", "Casey Example", "kind", "PERSON", "email", email));
        var item = d.work("Office supplies", 100);
        d.product(item);
        for (var address : List.of(email, other)) {
            var shopper = d.shopper();
            shopper.press("/account", "email", address).is(200);
            shopper.press("/account/enter", "token", WebsiteFill.token(address)).is(303);
            shopper.takes(item, 1).press("/account/lists", "action", "save", "name", "Repeat supplies").is(303);
        }

        var owner = d.owner;
        var lists = everything().sql("""
                SELECT c.email, l.id FROM website.saved_list l JOIN website.customer c
                       ON c.company_id = l.company_id AND c.id = l.customer_id
                 WHERE l.company_id = ?
                """).param(owner.companyId()).query((row, index) -> Map.entry(row.getString(1), row.getObject(2, java.util.UUID.class)))
                .list().stream().collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        assertThat(lists).containsOnlyKeys(email, other);
        var path = "/api/contacts/" + contact + "/personal-data";
        assertThat(owner.get(path).ok().body().toString()).contains("Saved reorder lists", "Items in saved reorder lists");
        owner.post(path + "/erase", Map.of("name", "Casey Example")).ok();

        assertThat(count("SELECT count(*) FROM website.customer WHERE company_id = ? AND email = ?", owner.companyId(), email)).isZero();
        assertThat(count("SELECT count(*) FROM website.saved_list WHERE company_id = ? AND id = ?", owner.companyId(), lists.get(email))).isZero();
        assertThat(count("SELECT count(*) FROM website.saved_list_line WHERE company_id = ? AND list_id = ?", owner.companyId(), lists.get(email))).isZero();
        assertThat(count("SELECT count(*) FROM website.saved_list WHERE company_id = ? AND id = ?", owner.companyId(), lists.get(other))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM website.saved_list_line WHERE company_id = ? AND list_id = ?", owner.companyId(), lists.get(other))).isEqualTo(1);
    }

    // ---- pages

    @Test
    void visitorsSeeOnlyWhatWasPublished() {
        var d = desk("Pages");
        var s = d.shopper();
        var page = d.page("About us", "about", Map.of("searchText", "All about us"), block("TEXT", "Hello", "First words"));
        s.see("/about").is(404);
        d.act(PAGE, page, "publish").ok();
        assertThat(s.see("/about").is(200).text()).contains("<h1>Hello</h1>", "First words", "content=\"All about us\"");

        // A change stays with the staff until it is published, and it can be thrown away.
        d.blocks(page, block("TEXT", "Hello", "Second words")).ok();
        assertThat(d.get(PAGE, page).get("state").asString()).isEqualTo("CHANGED");
        assertThat(s.see("/about").text()).contains("First words").doesNotContain("Second words");
        assertThat(d.owner.post(API + "/pages/" + page + "/preview", Map.of("title", "x", "blocks", List.of(block("TEXT", "Hello", "Third words")))).ok().body().get("html").asString()).contains("Third words", "site.css");
        d.act(PAGE, page, "drop").ok();
        assertThat(d.owner.get(API + "/pages/" + page).ok().body().toString()).contains("First words").doesNotContain("Second words");
        d.blocks(page, block("TEXT", "Hello", "Second words")).ok();
        d.act(PAGE, page, "publish").ok();
        assertThat(s.see("/about").text()).contains("Second words");

        // Two people who edit the same page do not overwrite each other.
        d.owner.put(API + "/pages/" + page, Map.of("version", 1, "blocks", List.of())).is(409);

        // The old address leads to the new one, also after a second move.
        d.edit(PAGE, page, "address", "about-us").ok();
        assertThat(s.see("/about").is(301).to()).isEqualTo("/s/" + d.address + "/about-us");
        d.edit(PAGE, page, "address", "who-we-are").ok();
        assertThat(s.see("/about").is(301).to()).endsWith("/who-we-are");
        d.edit(PAGE, page, "address", "about").ok();
        s.see("/about").is(200);
        assertThat(s.see("/about-us").is(301).to()).endsWith("/about");
        assertThat(s.see("/sitemap.xml").is(200).text()).contains("http://web.test/s/" + d.address + "/about<");

        d.owner.post("/api/records/" + PAGE, Map.of("title", "Second", "address", "about")).is(422);
        d.owner.post("/api/records/" + PAGE, Map.of("title", "Shop", "address", "shop")).is(422);
        d.act(PAGE, page, "offline").ok();
        s.see("/about").is(404);

        d.site.put("online", false);
        d.save();
        s.see("").is(404);
        d.site.put("online", true);
        d.save();
        s.see("").is(200);
        everything().sql("UPDATE platform.company SET modules_off = '{website}' WHERE id = ?").param(d.owner.companyId()).update();
        s.see("").is(404);
    }

    @Test
    void nothingTypedBecomesPartOfThePage() {
        var d = desk("Safe");
        var bad = "<script>alert(1)</script>\"'><img src=x onerror=alert(1)>";
        d.live("Safe", "safe", block("TEXT", bad, bad + " [press](javascript:alert(1)) **bold**"));
        d.product(d.work(bad, 10), "summary", bad, "about", bad);
        var s = d.shopper();
        for (var path : List.of("/safe", "/shop", "/shop?q=" + java.net.URLEncoder.encode(bad, java.nio.charset.StandardCharsets.UTF_8))) {
            var page = s.see(path).is(200);
            assertThat(page.text()).doesNotContain("<script>alert", "<img src=x", "href=\"javascript");
            assertThat(page.headers().get("content-security-policy").getFirst()).contains("default-src 'none'", "script-src 'self'");
        }
        var product = s.see("/product/" + d.owner.post("/api/records/" + PRODUCT + "/find", Map.of("filters", List.of())).ok().body().get("rows").get(0).get("values").get("address").asString("")).text();
        assertThat(product).doesNotContain("<script>alert", "<img src=x");
        var link = new java.util.HashMap<>(block("BUTTON", null, null));
        link.putAll(Map.of("button", "Go", "to", "javascript:alert(1)"));
        d.blocks(d.page("Link", "link", Map.of()), link).is(422);
    }

    @Test
    void theBlogAndTheFormWork() {
        var d = desk("Blog");
        var s = d.shopper();
        var today = LocalDate.now();
        for (var post : List.of(Map.entry("Old news", today.minusDays(3)), Map.entry("Later news", today.plusDays(3)))) {
            var id = d.page(post.getKey(), post.getKey().toLowerCase().replace(' ', '-'), Map.of("kind", "POST", "date", post.getValue()), block("TEXT", null, "Words"));
            d.act(PAGE, id, "publish").ok();
        }
        assertThat(s.see("/blog").is(200).plain()).contains("Old news").doesNotContain("Later news");
        s.see("/blog/old-news").is(200);
        s.see("/blog/later-news").is(404);
        assertThat(s.see("/sitemap.xml").text()).contains("/blog/old-news").doesNotContain("later-news");

        var page = d.live("Contact", "contact", block("FORM", "Write", null));
        assertThat(s.see("/contact").text()).contains("action=\"/s/" + d.address + "/message/" + page);
        var email = newEmail();
        assertThat(s.follow(s.press("/message/" + page, "block", 0, "name", "Rina", "email", email, "message", "Do you open on Sunday?")).plain()).contains("We received your message");
        // A program fills in every field, and a form on another website is refused.
        s.press("/message/" + page, "block", 0, "website", "x", "name", "Bot", "email", email, "message", "Buy").is(303);
        s.headers = Map.of("Origin", "https://evil.example");
        s.press("/message/" + page, "block", 0, "name", "Eve", "email", email, "message", "Hi").is(403);
        s.headers = Map.of("Sec-Fetch-Site", "cross-site");
        s.press("/message/" + page, "block", 0, "name", "Eve", "email", email, "message", "Hi").is(403);
        s.headers = Map.of("Origin", "http://web.test");
        s.press("/message/" + page, "block", 0, "name", "", "email", "nope", "message", "Hi").is(422);
        var messages = d.owner.post("/api/records/" + MESSAGE + "/find", Map.of("filters", List.of())).ok().body().get("rows");
        assertThat(messages).hasSize(1);
        d.act(MESSAGE, messages.get(0).get("id").asString(), "done").ok();
    }

    @Test
    void aFirstVersionIsMadeOnce() {
        var d = desk("Start");
        d.owner.post(API + "/start").ok();
        d.owner.post(API + "/start").is(409);
        var pages = d.owner.post("/api/records/" + PAGE + "/find", Map.of("filters", List.of())).ok().body().get("rows");
        assertThat(pages).hasSize(3);
        for (var p : pages) d.act(PAGE, p.get("id").asString(), "publish").ok();
        var s = d.shopper();
        assertThat(s.see("").is(200).plain()).contains("Welcome to", "About us");
        s.see("/about").is(200);
        s.see("/contact").is(200);
    }

    // ---- buying

    @Test
    void theServerMakesThePriceAndPressingTwiceGivesOneOrder() {
        var d = desk("Prices");
        var item = d.work("Bicycle repair", 115);
        d.product(item);
        d.add(WAY, Map.of("name", "Van", "kind", "DELIVER", "charge", 60, "freeFrom", 500));
        d.add(COUPON, Map.of("code", "ten", "kind", "PERCENT", "value", 10));
        var s = d.shopper();
        assertThat(s.see("/product/bicycle-repair").is(200).plain()).contains("115");
        // A price or a total sent along changes nothing.
        s.press("/basket", "item", item, "quantity", 2, "price", 1, "total", 1).is(303);
        var email = newEmail();
        s.says(email);
        s.press("/basket/coupon", "code", "TEN", "back", "checkout/pay").is(303);
        var page = s.see("/checkout/pay").is(200);
        // 2 x 115 = 230, less 10% = 207, and 60 for the van.
        assertThat(page.field("seen")).isEqualTo("267.00");
        assertThat(page.plain()).contains("How we got to this total", "10% off everything", "Van");
        assertThat(s.press("/checkout/pay", "pay", "CASH", "seen", "1.00").is(409).plain()).contains("A price changed");
        s.press("/checkout/pay", "pay", "CARD", "seen", "267.00").is(422);

        var answers = together(8, i -> s.press("/checkout/pay", "pay", "CASH", "seen", "267.00"));
        assertThat(answers).allMatch(a -> a.status() == 303);
        assertThat(answers.stream().map(Page::to).distinct()).hasSize(1);
        var order = d.only().get("values");
        number(order.get("total"), "267");
        number(order.get("saved"), "23");
        var sale = d.get("sales.order", order.get("orderId").asString());
        number(sale.get("total"), "267");
        // 207 with 15% tax inside is 180 and 27. The van has no tax group.
        number(sale.get("tax"), "27");
        assertThat(count("SELECT used FROM website.coupon WHERE company_id = ?", d.owner.companyId())).isEqualTo(1);
        assertThat(mails(email)).hasSize(1);
        assertThat(s.follow(answers.getFirst()).is(200).plain()).contains("Thank you for your order", "You pay in cash when it arrives");
        assertThat(s.see("/basket").plain()).contains("Your basket is empty");
    }

    @Test
    void couponsAndAreasFollowTheirRules() {
        var d = desk("Rules");
        var item = d.work("Lamp", 100);
        d.product(item);
        d.add(WAY, Map.of("name", "Dhaka van", "kind", "DELIVER", "charge", 50, "freeFrom", 300, "places", List.of("Dhaka", "13")));
        d.add(WAY, Map.of("name", "At the shop", "kind", "COLLECT", "place", "1 Main Road"));
        d.add(COUPON, Map.of("code", "OLD", "kind", "AMOUNT", "value", 10, "endsOn", LocalDate.now().minusDays(2)));
        d.add(COUPON, Map.of("code", "BIG", "kind", "AMOUNT", "value", 500, "least", 200));
        d.add(COUPON, Map.of("code", "ONCE", "kind", "AMOUNT", "value", 33.33, "once", true));
        d.add(COUPON, Map.of("code", "ONE", "kind", "PERCENT", "value", 50, "mostUses", 1));
        d.add(COUPON, Map.of("code", "VAN", "kind", "DELIVERY"));
        d.owner.post("/api/records/" + COUPON, Map.of("code", "MUCH", "kind", "PERCENT", "value", 120)).is(422);
        d.owner.post("/api/records/" + COUPON, Map.of("code", "once", "kind", "PERCENT", "value", 20)).is(422);

        var email = newEmail();
        var s = d.shopper().takes(item, 1);
        for (var c : List.of("OLD:ended on", "BIG:counts from", "NOPE:do not know")) {
            s.press("/basket/coupon", "code", c.split(":")[0]).is(303);
            assertThat(s.see("/basket").plain()).contains(c.split(":")[1]);
        }
        s.press("/basket/coupon", "code", "").is(303);
        s.says(email, "city", "Sylhet", "postcode", "3100");
        assertThat(s.see("/checkout/delivery").plain()).contains("We do not deliver to Sylhet yet");
        s.press("/checkout/pay", "pay", "CASH", "seen", "100.00").is(303);
        assertThat(d.orders()).isEmpty();
        s.says(email, "city", "Gazipur", "postcode", "1340");
        assertThat(s.see("/checkout/pay").field("seen")).isEqualTo("150.00");
        s.press("/basket/coupon", "code", "van").is(303);
        assertThat(s.see("/checkout/pay").field("seen")).isEqualTo("100.00");
        s.press("/basket/coupon", "code", "").is(303);
        s.press("/basket/change", "item", item, "quantity", 3).is(303);
        assertThat(s.see("/checkout/pay").field("seen")).isEqualTo("300.00");
        s.press("/basket/coupon", "code", "ONCE").is(303);
        // It is 266.67 now, so the van is not free any more.
        assertThat(s.see("/checkout/pay").field("seen")).isEqualTo("316.67");
        s.done("CASH");
        number(d.only().get("values").get("total"), "316.67");

        var again = d.shopper().takes(item, 1).says(email, "kind", "COLLECT", "line1", "", "city", "");
        again.press("/basket/coupon", "code", "ONCE").is(303);
        assertThat(again.see("/checkout/pay").plain()).contains("You used the coupon ONCE before", "1 Main Road");
        again.press("/basket/coupon", "code", "ONE").is(303);
        var other = d.shopper().takes(item, 1).says(newEmail(), "kind", "COLLECT");
        other.press("/basket/coupon", "code", "ONE").is(303);
        var both = List.of(again, other);
        // Two customers press at once, and the coupon has one use left.
        assertThat(together(2, i -> both.get(i).press("/checkout/pay", "pay", "CASH", "seen", "50.00").status())).containsExactlyInAnyOrder(303, 409);
        assertThat(count("SELECT used FROM website.coupon WHERE code = 'ONE' AND company_id = ?", d.owner.companyId())).isEqualTo(1);
    }

    @Test
    void anUnpaidOrderEndsAndAPaidOneDoesNot() {
        var d = desk("Waiting");
        var item = d.work("Tour", 200);
        d.product(item);
        d.add(COUPON, Map.of("code", "TWO", "kind", "AMOUNT", "value", 20, "mostUses", 1));
        String first = newEmail(), second = newEmail();
        var s = d.shopper().takes(item, 1).says(first);
        s.press("/basket/coupon", "code", "TWO").is(303);
        var path = s.done("BANK");
        assertThat(s.see(path).is(200).plain()).contains("Please pay", "Test Bank 123");
        var t = d.shopper().takes(item, 1).says(second);
        var other = t.done("BANK");
        var rows = d.orders();
        String unpaid = null, paid = null;
        for (var r : rows) if (d.get(ORDER, r.get("id").asString()).get("email").asString().equals(first)) unpaid = r.get("id").asString(); else paid = r.get("id").asString();
        d.act(ORDER, paid, "paid").ok();
        d.act(ORDER, paid, "paid").is(409);

        // Too early: nothing happens.
        run("website.expire");
        assertThat(d.get(ORDER, unpaid).get("state").asString()).isEqualTo("WAITING");
        everything().sql("UPDATE website.store_order SET pay_by = now() - interval '1 minute' WHERE id = ?::uuid").param(unpaid).update();
        everything().sql("INSERT INTO platform.job (company_id, kind, payload, run_at) VALUES (?, 'website.expire', jsonb_build_object('order', ?), now())").params(d.owner.companyId(), unpaid).update();
        run("website.expire");
        assertThat(d.get(ORDER, unpaid).get("state").asString()).isEqualTo("EXPIRED");
        assertThat(d.get("sales.order", d.get(ORDER, unpaid).get("orderId").asString()).get("state").asString()).isEqualTo("CANCELLED");
        assertThat(count("SELECT used FROM website.coupon WHERE company_id = ?", d.owner.companyId())).isZero();
        assertThat(d.get(ORDER, paid).get("state").asString()).isEqualTo("OPEN");
        assertThat(s.see(path).plain()).contains("Ended, as no payment came in time");
        assertThat(t.see(other).plain()).contains("Paid on");
        assertThat(mails(first)).hasSize(2);

        // Paid and then cancelled: the money goes back once.
        d.act(ORDER, paid, "cancel").ok();
        assertThat(d.get(ORDER, paid).get("state").asString()).isEqualTo("CANCELLED");
        assertThat(together(3, i -> d.act(ORDER, d.orders().get(0).get("id").asString(), "ready").status())).allMatch(x -> x >= 400);
        var gone = paid;
        assertThat(together(4, i -> d.act(ORDER, gone, "refund").status()).stream().filter(x -> x == 200)).hasSize(1);
        assertThat(count("SELECT count(*) FROM accounting.receipt WHERE company_id = ?", d.owner.companyId())).isEqualTo(2);
        d.books.check();
    }

    @Test
    void theTestPaymentCountsOnceAndTheInvoiceUsesIt() {
        var d = desk("Paid");
        var item = d.work("Lesson", 230);
        d.product(item);
        d.site.put("returnDays", 14);
        d.save();
        var email = newEmail();
        var s = d.shopper().takes(item, 2).says(email);
        var path = s.done("TEST");
        assertThat(mails(email)).isEmpty();
        assertThat(s.see(path + "/pay").is(200).plain()).contains("No money moves");
        assertThat(together(6, i -> s.press(path + "/pay", "result", "paid").status())).allMatch(x -> x == 303);
        assertThat(count("SELECT count(*) FROM accounting.receipt WHERE company_id = ?", d.owner.companyId())).isEqualTo(1);
        assertThat(mails(email)).hasSize(1);
        var id = d.only().get("id").asString();

        d.act(ORDER, id, "sent").ok();
        run("website.bill");
        assertThat(d.get(ORDER, id).get("state").asString()).isEqualTo("SENT");
        var invoice = everything().sql("SELECT total::text || ' ' || balance::text || ' ' || state FROM accounting.invoice WHERE company_id = ?").param(d.owner.companyId()).query(String.class).single();
        assertThat(invoice).startsWith("460").contains(" 0");
        var page = s.see(path).is(200);
        assertThat(page.text()).contains("/paper/");
        var paper = page.text().replaceAll("(?s).*href=\"[^\"]*(/paper/[^\"]+)\".*", "$1");
        // The service that makes PDFs is down in this test, which is not the same as not found.
        s.see(path + paper).is(503);
        s.see(path + "/paper/" + java.util.UUID.randomUUID()).is(404);
        d.books.check();

        // Somebody else orders with the same email address. The invoice has the name and address of the first customer.
        var stranger = d.shopper().takes(item, 1).says(email);
        var theirs = stranger.done("TEST");
        stranger.press(theirs + "/pay", "result", "paid").is(303);
        var second = everything().sql("SELECT id::text FROM website.store_order WHERE company_id = ? AND id <> ?::uuid").param(d.owner.companyId()).param(id).query(String.class).single();
        d.act(ORDER, second, "sent").ok();
        run("website.bill");
        var bill = everything().sql("SELECT l.document_id::text FROM accounting.order_link l JOIN website.store_order o ON o.order_id = l.order_id WHERE o.id = ?::uuid AND l.way = 'BILLED' LIMIT 1").param(second).query(String.class).single();
        assertThat(stranger.see(theirs).is(200).text()).contains("Sign in with your email address").doesNotContain("/paper/");
        stranger.see(theirs + "/paper/" + bill).is(404);
        stranger.press("/account", "email", email).is(200);
        stranger.press("/account/enter", "token", WebsiteFill.token(email)).is(303);
        assertThat(stranger.see(theirs).is(200).text()).contains("/paper/" + bill);
        stranger.see(theirs + "/paper/" + bill).is(503);

        var line = page.text().replaceAll("(?s).*name=\"r([0-9a-f-]{36})\".*", "$1");
        s.press(path + "/return", "r" + line, 3, "reason", "BROKEN").is(422);
        assertThat(s.follow(s.press(path + "/return", "r" + line, 1, "reason", "BROKEN", "note", "It rattles")).plain()).contains("We know that you want to send something back");
        s.press(path + "/return", "r" + line, 1, "reason", "BROKEN").is(409);
        s.press(path + "/cancel").is(409);
        assertThat(d.owner.get(API + "/orders/" + id).ok().body().get("returnNote").asString()).contains("It rattles");
    }

    // ---- people

    @Test
    void aCustomerSeesOnlyTheirOwnThings() {
        var d = desk("Private");
        var item = d.work("Ring", 100);
        d.product(item);
        String rina = newEmail(), eve = newEmail();
        var known = d.add("contacts.contact", Map.of("name", "Rina Shop", "kind", "ORGANISATION", "customer", false, "email", rina, "phone", "+880 1"));
        var s = d.shopper().takes(item, 1).says(rina);
        var path = s.done("CASH");
        // What a stranger types does not change the contact.
        assertThat(d.get("contacts.contact", known).get("name").asString()).isEqualTo("Rina Shop");
        assertThat(d.get("contacts.contact", known).get("phone").asString()).isEqualTo("+880 1");
        assertThat(d.only().get("values").get("contactId").asString()).isEqualTo(known);

        assertThat(s.see("/account").is(200).plain()).contains("Send me a link").doesNotContain("Rina Shop");
        s.press("/account", "email", rina).is(200);
        var token = WebsiteFill.token(rina);
        // Opening the link signs nobody in, as mail programs do that too.
        assertThat(s.see("/account/enter?token=" + token).is(200).text()).contains(token);
        assertThat(s.see("/account").plain()).contains("Send me a link");
        s.press("/account/enter", "token", token).is(303);
        assertThat(s.see("/account").is(200).plain()).contains(rina, d.only().get("values").get("number").asString());
        d.shopper().press("/account/enter", "token", token).is(200);

        var other = d.shopper();
        other.press("/account", "email", eve).is(200);
        other.press("/account/enter", "token", WebsiteFill.token(eve)).is(303);
        assertThat(other.see("/account").plain()).contains(eve, "not ordered anything").doesNotContain(rina);
        other.see("/order/" + "x".repeat(43)).is(404);
        // Somebody who got the link to the order, such as a family member, can follow it.
        assertThat(other.see(path).is(200).headers().get("referrer-policy")).containsExactly("no-referrer");
        s.press("/account/leave").is(303);
        assertThat(s.see("/account").plain()).contains("Send me a link");

        // Another company's store knows nothing of this one.
        var far = desk("Far away");
        far.shopper().see(path).is(404);
        far.shopper().see("/product/ring").is(404);
        assertThat(far.shopper().press("/basket", "item", item, "quantity", 1).status()).isEqualTo(422);
        far.site.put("address", d.address);
        assertThat(far.owner.put(API + "/settings", far.site).is(422).body().toString()).contains("taken");
    }

    @Test
    void staffNeedTheRightPermission() {
        var d = desk("Staff");
        var page = d.page("Draft", "draft", Map.of(), block("TEXT", "Hi", "There"));
        var member = addMember(d.owner, "Staff");
        member.get(API + "/settings").is(403);
        member.put(API + "/settings", d.site).is(403);
        member.post("/api/records/" + PAGE + "/" + page + "/actions/publish").is(403);
        new Browser().get(API + "/settings").is(401);
        assertThat(d.owner.upload(API + "/pictures", "x.png", "<svg onload=alert(1)>".getBytes()).status()).isEqualTo(422);
    }

    @Test
    void visitsAreCountedWithoutKeepingWhoCame() {
        var d = desk("Visits");
        d.live("About", "about", block("TEXT", "Hi", "There"));
        var s = d.shopper();
        for (int i = 0; i < 3; i++) s.see("/about").is(200);
        s.see("/blog").is(200);
        var robot = d.shopper();
        robot.agent = "Googlebot/2.1";
        robot.see("/about").is(200);
        var company = d.owner.companyId();
        assertThat(count("SELECT visits FROM website.visit WHERE company_id = ? AND path = '/about'", company)).isEqualTo(3);
        assertThat(count("SELECT visitors FROM website.visit WHERE company_id = ? AND path = '*'", company)).isEqualTo(1);
        everything().sql("UPDATE website.visitor SET day = day - 1 WHERE company_id = ?").param(company).update();
        d.owner.daily();
        assertThat(count("SELECT count(*) FROM website.visitor WHERE company_id = ?", company)).isZero();
        for (var r : List.of("visits", "result", "left", "best")) {
            var report = d.owner.get("/api/reports/website." + r + "?from=2020-01-01&to=2021-12-31").ok().body().get("result");
            assertThat(report.get("problem").isNull()).as(r + report).isTrue();
        }
        var today = LocalDate.now();
        assertThat(d.owner.get("/api/reports/website.visits?from=" + today.minusDays(1) + "&to=" + today.plusDays(1)).ok().body().toString()).contains("/about");
    }

    @Test
    void anEarlierVersionComesBackAndADayPublishesByItself() {
        var d = desk("Versions");
        var s = d.shopper();
        var page = d.page("News", "news", Map.of(), block("TEXT", "First", "Old words"));
        d.act(PAGE, page, "publish").ok();
        var at = "/api/website/pages/" + page;
        java.util.function.Consumer<String> write = text -> d.owner.put(at, Map.of("version", d.owner.get(at).ok().body().get("page").get("version").asInt(), "blocks", List.of(block("TEXT", "Now", text)))).ok();
        write.accept("New words");
        d.act(PAGE, page, "publish").ok();
        assertThat(s.see("/news").is(200).text()).contains("New words");
        var versions = d.owner.get(at + "/versions").ok().body();
        assertThat(versions).hasSize(2);
        d.owner.post(at + "/versions/" + versions.get(1).get("id").asString() + "/restore").ok();
        assertThat(s.see("/news").is(200).text()).contains("New words");
        d.act(PAGE, page, "publish").ok();
        assertThat(s.see("/news").is(200).text()).contains("Old words").doesNotContain("New words");

        write.accept("Words for later");
        d.edit(PAGE, page, "publishOn", LocalDate.now().minusDays(3)).is(422);
        d.edit(PAGE, page, "publishOn", LocalDate.now().plusDays(3)).ok();
        d.owner.daily();
        assertThat(s.see("/news").is(200).text()).contains("Old words");
        everything().sql("UPDATE website.page SET publish_on = publish_on - 9 WHERE id = ?::uuid").param(page).update();
        d.owner.daily();
        assertThat(s.see("/news").is(200).text()).contains("Words for later");
        assertThat(d.owner.get("/api/records/" + PAGE + "/" + page).ok().body().get("record").get("values").get("publishOn").isNull()).isTrue();
    }

    @Test
    void theSiteTellsWhichCookiesItSets() {
        var d = desk("Cookies");
        var s = d.shopper();
        assertThat(s.see("/cookies").is(200).plain()).contains("remembers what is in your basket");
        d.live("Our cookies", "cookies", block("TEXT", null, "Words of our own"));
        assertThat(s.see("/cookies").is(200).plain()).contains("Words of our own").doesNotContain("remembers what is in your basket");
    }

    private static tools.jackson.databind.JsonNode bought(WebsiteDesk d, String item, String email) {
        d.shopper().takes(item, 1).says(email).done("CASH");
        var newest = everything().sql("SELECT id::text FROM website.store_order WHERE email = ? ORDER BY id DESC LIMIT 1").param(email).query(String.class).single();
        return d.record(ORDER, newest);
    }

    @Test
    void anUnusualOrderWaitsForAPerson() {
        var d = desk("Careful");
        var item = d.work("Phone", 900);
        d.product(item);
        d.owner.post("/api/records/website.order_rule", Map.of("name", "Large", "kind", "TOTAL")).is(422);
        d.add("website.order_rule", Map.of("name", "Large first order", "kind", "FIRST", "amount", 500, "active", true));
        d.add("website.order_rule", Map.of("name", "Three in a day", "kind", "MANY", "count", 3, "active", true));
        d.add("website.order_rule", Map.of("name", "Not in use", "kind", "TOTAL", "amount", 1, "active", false));
        var email = newEmail();
        var first = bought(d, item, email);
        assertThat(first.get("values").get("review").asString()).isEqualTo("WAITING");
        assertThat(first.get("values").get("reviewWhy").asString()).isEqualTo("Large first order");
        d.act(ORDER, first.get("id").asString(), "sent").is(409);
        d.act(ORDER, first.get("id").asString(), "good").ok();
        d.act(ORDER, first.get("id").asString(), "sent").ok();
        assertThat(bought(d, item, email).get("values").get("review").isNull()).isTrue();
        assertThat(bought(d, item, email).get("values").get("reviewWhy").asString()).isEqualTo("Three in a day");
    }

    @Test
    void theWebsiteIsLightDarkOrAsTheDeviceIsSet() {
        var d = new WebsiteDesk(signUp("Dark look"), port, json);
        java.util.function.Supplier<String> home = () -> d.shopper().see("/shop").is(200).text();
        assertThat(home.get()).doesNotContain("color-scheme:dark");
        d.site.put("look", "DARK");
        d.save();
        assertThat(home.get()).contains("color-scheme:dark").doesNotContain("@media (prefers-color-scheme:dark)");
        d.site.put("look", "DEVICE");
        d.site.put("color", "#101040");
        d.save();
        var page = home.get();
        assertThat(page).contains("@media (prefers-color-scheme:dark)");
        // Links in the colour of the company can be read on both papers.
        var inks = java.util.regex.Pattern.compile("--ink-brand:(#[0-9a-f]{6})").matcher(page).results().map(m -> m.group(1)).toList();
        assertThat(inks).hasSize(2);
        assertThat(contrast(inks.get(0), "#ffffff")).isGreaterThanOrEqualTo(4.5);
        assertThat(contrast(inks.get(1), "#14171b")).isGreaterThanOrEqualTo(4.5);
        d.site.put("look", "PINK");
        d.owner.put(WebsiteDesk.API + "/settings", d.site).is(422);
    }

    private static double contrast(String a, String b) {
        java.util.function.ToDoubleFunction<String> light = c -> {
            double sum = 0;
            double[] share = {0.2126, 0.7152, 0.0722};
            for (int i = 0; i < 3; i++) {
                double v = Integer.parseInt(c.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
                sum += share[i] * (v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4));
            }
            return sum;
        };
        double x = light.applyAsDouble(a), y = light.applyAsDouble(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }
}
