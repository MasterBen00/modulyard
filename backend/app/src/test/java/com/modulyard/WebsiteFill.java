package com.modulyard;

import static com.modulyard.WebsiteDesk.*;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class WebsiteFill implements Fill {

    private final JsonMapper json;
    private final org.springframework.core.env.Environment environment;

    WebsiteFill(JsonMapper json, org.springframework.core.env.Environment environment) {
        this.json = json;
        this.environment = environment;
    }

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new WebsiteDesk(owner, environment.getRequiredProperty("local.server.port", Integer.class), json);
        var category = d.add("catalogue.category", Map.of("name", "Cups"));
        var item = d.work("Repair", 100);
        d.edit("catalogue.item", item, "categoryId", category).ok();
        var other = d.product(d.work("Cleaning", 50));
        d.product(item, "related", List.of(Map.of("productId", other)));
        owner.upload(API + "/pictures", "dot.gif", Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")).ok();
        d.add("website.order_rule", Map.of("name", "Large", "kind", "TOTAL", "amount", 100000, "active", true));
        var buyer = d.add("website.buyer", Map.of("business", "Corner shop", "name", "Rina", "email", "corner@example.test"));
        d.act("website.buyer", buyer, "approve").ok();
        d.add(COUPON, Map.of("code", "TEN", "kind", "PERCENT", "value", 10));
        d.add(WAY, Map.of("name", "Post", "kind", "DELIVER", "charge", 20));
        var page = d.live("Write", "write", block("FORM", "Write", null));
        d.edit(PAGE, page, "address", "write-us").ok();
        var email = "fill" + System.nanoTime() + "@example.test";
        var s = d.shopper();
        s.press("/message/" + page, "block", 0, "name", "Rina", "email", email, "message", "Hello").is(303);
        s.press("/account", "email", email).is(200);
        s.press("/account/enter", "token", token(email)).is(303);
        s.press("/account", "email", email).is(200);
        s.takes(item, 1);
        s.press("/account/lists", "action", "save", "name", "Repeat supplies").is(303);
        s.says(email).done("CASH");
        d.shopper().takes(item, 1);
        IntegrationTest.everything().sql("""
                INSERT INTO website.purchase_request (company_id, site_id, cart_id, buyer_id, contact_id, state, snapshot)
                SELECT b.company_id, c.site_id, c.id, b.id, b.contact_id, 'WAITING', '{}'::jsonb
                FROM website.buyer b JOIN website.cart c ON c.company_id = b.company_id
                WHERE b.id = ?::uuid ORDER BY c.id DESC LIMIT 1
                """).param(buyer).update();
        var file = d.add("website.download", Map.of("name", "Guide", "itemId", item));
        IntegrationTest.everything().sql("INSERT INTO website.downloaded (company_id, order_id, file_id, times) SELECT company_id, id, ?::uuid, 1 FROM website.store_order WHERE company_id = ?::uuid LIMIT 1").params(file, d.owner.companyId()).update();
        IntegrationTest.everything().sql("INSERT INTO website.order_card (company_id, order_id, code, value) SELECT company_id, id, 'G-1', 1 FROM website.store_order WHERE company_id = ?::uuid LIMIT 1").param(d.owner.companyId()).update();
        d.act(ORDER, d.only().get("id").asString(), "sent").ok();
        s.press("/product/repair/wish", "on", "yes").is(303);
        s.press("/product/repair/review", "stars", 5, "name", "Rina").is(303);
        s.press("/product/repair/ask", "name", "Rina", "email", email, "question", "How long does it take?").is(303);
        var tested = d.live("Tested", "tested", Map.of("kind", "TEXT", "text", "Old"));
        d.blocks(tested, Map.of("kind", "TEXT", "text", "New")).ok();
        d.owner.post("/api/website/pages/" + tested + "/tests", Map.of("goal", "ORDER")).ok();
        s.see("/tested").is(200);
        IntegrationTest.everything().sql("INSERT INTO website.product_fact (company_id, parent_id, position, name, value) SELECT company_id, id, 0, 'Weight', '1 kg' FROM website.product WHERE item_id = ?::uuid").param(item).update();
        IntegrationTest.everything().sql("INSERT INTO website.stock_wait (company_id, item_id, product_id, email) SELECT company_id, item_id, id, 'waits@example.test' FROM website.product WHERE item_id = ?::uuid").param(item).update();
        s.see("/").is(200);
        owner.put(API + "/market", Map.of("open", true, "percent", 10, "holdDays", 0, "account", d.books.account("5000"), "unit", d.unit())).ok();
        var seller = d.add("website.seller", Map.of("name", "Potter", "person", "Pia", "email", "pia" + System.nanoTime() + "@example.test"));
        d.act("website.seller", seller, "approve").ok();
        var theirs = d.add("catalogue.item", Map.of("name", "Bowl", "kind", "NON_STOCK", "state", "ACTIVE", "unitId", d.unit(), "salesPrice", 100));
        d.product(theirs, "sellerId", seller, "sellerStock", 5);
        var buys = d.shopper().takes(theirs, 1).says(email);
        buys.done("BANK");
        var part = d.owner.post("/api/records/website.seller_order/find", Map.of("filters", List.of())).ok().body().get("rows").get(0);
        d.act(ORDER, d.get("website.seller_order", part.get("id").asString()).get("orderId").asString(), "paid").ok();
        d.act("website.seller_order", part.get("id").asString(), "sent").ok();
        d.act("website.seller", seller, "payout").ok();
        d.add("website.dispute", Map.of("partId", part.get("id").asString(), "problem", "Broken"));
        d.act("website.other_site", d.add("website.other_site", Map.of("name", "Second " + System.nanoTime())), "start").ok();
    }

    static String token(String email) {
        return IntegrationTest.everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? AND payload->>'text' LIKE '%enter?token=%' ORDER BY id DESC LIMIT 1").param(email).query(String.class).single().replaceAll("(?s).*token=(\\S+).*", "$1");
    }
}
