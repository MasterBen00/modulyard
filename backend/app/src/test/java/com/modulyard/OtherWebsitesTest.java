package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OtherWebsitesTest extends IntegrationTest {

    private static final String OTHER = "website.other_site";

    @Test
    void aBrandHasItsOwnWebsiteInTheSameStore() {
        var owner = signUp("Two brands");
        var d = new WebsiteDesk(owner, port, json);
        d.add(WAY, Map.of("name", "Post", "kind", "DELIVER", "charge", 0));
        String blue = d.add("catalogue.brand", Map.of("name", "Blue")), red = d.add("catalogue.brand", Map.of("name", "Red"));
        String cup = d.work("Cup", 100), hat = d.work("Hat", 50), both = d.work("Card", 10);
        d.edit("catalogue.item", cup, "brandId", blue).ok();
        d.edit("catalogue.item", hat, "brandId", red).ok();
        d.edit("catalogue.item", both, "brandId", blue).ok();
        d.product(cup);
        d.product(hat);
        var address = "blue-" + Long.toString(System.nanoTime(), 36);
        owner.post("/api/records/" + OTHER, Map.of("name", "Same", "address", d.address)).is(422);
        owner.post("/api/records/" + OTHER, Map.of("name", "Same", "address", "a b")).is(422);
        owner.post("/api/records/" + OTHER, Map.of("name", "Same", "address", "fine-one", "color", "red")).is(422);
        var site = d.add(OTHER, Map.of("name", "Blue things", "address", address, "brandId", blue, "color", "#112233", "online", false, "shop", true));
        d.product(both, "onlySiteId", site);
        var other = new Shopper(d, port, address);
        other.see("").is(404);
        d.edit(OTHER, site, "online", true).ok();
        d.act(OTHER, site, "start").ok();
        assertThat(d.get(OTHER, site).get("links").size()).isEqualTo(3);
        d.act(OTHER, site, "start").is(409);
        var home = owner.post("/api/records/" + PAGE + "/find", Map.of("filters", List.of(Map.of("field", "siteId", "operator", "is", "value", site), Map.of("field", "title", "operator", "is", "value", "Home")))).ok().body().get("rows").get(0).get("id").asString();
        d.act(PAGE, home, "publish").ok();
        // The main website may have a first page and another "about" too.
        var main = d.live("Main home", "/", block("TEXT", "The main one", "Hello"));
        d.edit(PAGE, main, "siteId", site).is(422);

        assertThat(other.see("").is(200).plain()).contains("Welcome to Blue things").doesNotContain("The main one");
        assertThat(d.shopper().see("").is(200).plain()).contains("The main one").doesNotContain("Blue things");
        assertThat(other.see("/shop").is(200).plain()).contains("Cup").contains("Card").doesNotContain("Hat");
        assertThat(d.shopper().see("/shop").is(200).plain()).contains("Cup").contains("Hat").doesNotContain("Card");
        other.see("/product/hat").is(404);
        d.shopper().see("/product/card").is(404);
        assertThat(other.see("/sitemap.xml").is(200).text()).contains("/product/card").doesNotContain("/product/hat");

        // What this website does not sell cannot be put in its basket either.
        assertThat(other.press("/basket", "item", hat, "quantity", 1).status()).isNotEqualTo(303);
        var email = "blue" + System.nanoTime() + "@example.test";
        other.takes(both, 2).says(email).done("CASH");
        var order = d.only().get("values");
        assertThat(order.get("siteId").asString()).isEqualTo(site);
        var mail = everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(email).query(String.class).single();
        assertThat(mail).contains("/s/" + address + "/order/").contains("Blue things");
        assertThat(owner.get(API + "/others/" + site).ok().body().get("url").asString()).endsWith("/s/" + address);

        // Nobody else can take the address, and an archived website is gone.
        new WebsiteDesk(signUp("Somebody else"), port, json).owner.post("/api/records/" + OTHER, Map.of("name", "Mine", "address", address)).is(422);
        d.site.put("address", address);
        owner.put(API + "/settings", d.site).is(422);
        owner.post("/api/records/" + OTHER + "/" + site + "/archive").ok();
        other.see("").is(404);
    }
}
