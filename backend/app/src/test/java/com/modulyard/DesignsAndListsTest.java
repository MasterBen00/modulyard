package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** How the website looks, the livelier blocks, and the list of products for Google and Facebook. */
class DesignsAndListsTest extends IntegrationTest {

    @Autowired tools.jackson.databind.json.JsonMapper json;

    private WebsiteDesk desk(String name) { return new WebsiteDesk(signUp(name), port, json); }

    private static String picture(WebsiteDesk d) {
        try (var out = new java.io.ByteArrayOutputStream()) {
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(600, 600, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
            return d.owner.upload(API + "/pictures", "x.png", out.toByteArray()).ok().body().get("id").asString();
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> looks(WebsiteDesk d) { return (Map<String, Object>) d.site.get("looks"); }

    @Test
    void aDesignAndSmallChoicesArriveOnThePageAndNothingElseDoes() {
        var d = desk("Six designs");
        d.site.putAll(Map.of("design", "FOOD", "font", "ROUND"));
        looks(d).putAll(Map.of("headings", "WARM", "row", "THREE", "top", "BRAND", "news", "Free delivery <b>today</b>", "newsTo", "/shop", "still", true));
        d.save();
        var page = d.shopper().see("/shop").is(200);
        assertThat(page.text()).contains("data-design=\"food\"", "data-row=\"three\"", "data-top=\"brand\"", "data-still", "--head:Fraunces", "--font:Nunito", "Free delivery &lt;b&gt;today").doesNotContain("data-width", "data-headings");
        looks(d).put("width", "\" onload=\"x");
        assertThat(d.owner.put(API + "/settings", d.site).is(422).body().toString()).contains("looks.width");
        looks(d).put("width", null);
        looks(d).put("newsTo", "javascript:alert(1)");
        d.owner.put(API + "/settings", d.site).is(422);
        looks(d).put("newsTo", null);
        d.site.put("design", "NEON");
        d.owner.put(API + "/settings", d.site).is(422);
        assertThat(d.shopper().see("/shop").text()).contains("data-design=\"food\"");
        // The letters come from this website, so nobody else learns who visits.
        for (var name : List.of("inter", "playfair-display", "fraunces", "nunito", "space-grotesk")) assertThat(new WebsiteDesk.Shopper(d, port, "_").see("/" + name + ".woff2").is(200).headers().get("content-type")).containsExactly("font/woff2");
        assertThat(page.headers().get("content-security-policy").getFirst()).contains("font-src 'self'").doesNotContain("frame-src");
    }

    @Test
    void aLookIsSeenBeforeItIsSaved() {
        var d = desk("Try it on");
        var look = new HashMap<String, Object>(Map.of("design", "TECH", "color", "#AA2200", "font", "MODERN", "corners", "ROUND", "look", "LIGHT", "looks", Map.of("foot", "DARK", "still", false, "loose", false)));
        var html = d.owner.post(API + "/settings/preview", look).ok().body().get("html").asString();
        assertThat(html).contains("data-design=\"tech\"", "data-foot=\"dark\"", "--brand:#aa2200", "Welcome to");
        // Half typed is no reason to show nothing.
        look.put("color", "#A");
        look.put("font", null);
        d.owner.post(API + "/settings/preview", look).ok();
        assertThat(d.shopper().see("/shop").text()).contains("data-design=\"clean\"").doesNotContain("data-foot");
        var other = d.add("website.other_site", Map.of("name", "Second " + System.nanoTime(), "online", true, "shop", true));
        look.putAll(Map.of("color", "#AA2200", "font", "SHARP"));
        d.owner.put(API + "/others/" + other + "/look", look).ok();
        var seen = d.owner.get(API + "/others/" + other).ok().body();
        assertThat(seen.get("look").get("design").asString()).isEqualTo("TECH");
        var address = d.get("website.other_site", other).get("address").asString();
        assertThat(new WebsiteDesk.Shopper(d, port, address).see("/shop").is(200).text()).contains("data-design=\"tech\"", "--font:'Space Grotesk'");
        assertThat(d.shopper().see("/shop").text()).contains("data-design=\"clean\"");
        look.put("design", "NEON");
        d.owner.put(API + "/others/" + other + "/look", look).is(422);
    }

    @Test
    void slidesVideoAndCountdown() {
        var d = desk("Moving parts");
        var slides = block("SLIDES", null, null);
        slides.put("look", "MOVES");
        slides.put("items", List.of(Map.of("title", "First slide", "text", "Hello", "to", "/shop"), Map.of("title", "Second slide")));
        var video = block("VIDEO", "How it is made", null);
        video.put("to", "https://youtu.be/dQw4w9WgXcQ?si=abc");
        var ends = block("COUNTDOWN", "Sale", "Everything must go");
        ends.put("until", "2099-01-05T18:00");
        var page = d.live("Moving", "moving", slides, video, ends);
        var seen = d.shopper().see("/moving").is(200);
        assertThat(seen.text()).contains("data-slides=\"moves\"", "<h1>First slide</h1>", "data-video=\"https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ", "href=\"https://www.youtube.com/watch?v=dQw4w9WgXcQ\"", "data-until=\"").doesNotContain("<iframe");
        assertThat(seen.plain()).contains("Until", "18:00", "The video comes from YouTube when you press play.");
        assertThat(seen.headers().get("content-security-policy").getFirst()).contains("frame-src https://www.youtube-nocookie.com");
        assertThat(d.shopper().see("/cookies").plain()).contains("loaded only when you press play");
        // What is over is gone, and a page cannot frame just anything.
        ends.put("until", "2020-01-05T18:00");
        d.blocks(page, ends).ok();
        d.act(PAGE, page, "publish").ok();
        assertThat(d.shopper().see("/moving").text()).doesNotContain("Everything must go");
        assertThat(d.shopper().see("/cookies").plain()).doesNotContain("press play");
        for (var bad : List.of("https://example.com/v.mp4", "https://youtube.com.evil.test/watch?v=dQw4w9WgXcQ", "https://www.youtube.com/watch?v=short")) {
            video.put("to", bad);
            assertThat(d.blocks(page, video).is(422).body().toString()).contains("YouTube or Vimeo");
        }
        video.put("to", "https://vimeo.com/123456789/abcdef1234");
        d.blocks(page, video).ok();
        ends.put("until", "tomorrow");
        d.blocks(page, ends).is(422);
    }

    @Test
    void googleAndFacebookReadTheProducts() throws Exception {
        var d = desk("Product list");
        var picture = picture(d);
        var lamp = d.work("Lamp & shade", 40);
        var product = d.product(lamp, "about", "A **good** lamp.\u000B", "facts", List.of(Map.of("name", "Condition", "value", "Used")));
        d.shopper().see("/products.xml").is(404);
        d.site.put("feed", true);
        d.save();
        assertThat(d.shopper().see("/products.xml").is(200).text()).doesNotContain("<item>");
        assertThat(d.owner.get(API + "/settings").ok().body().get("leftOut").asInt()).isEqualTo(1);
        d.owner.put(API + "/products/" + product + "/pictures", Map.of("pictures", List.of(picture))).ok();
        var list = d.shopper().see("/products.xml").is(200).text();
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new org.xml.sax.InputSource(new java.io.StringReader(list)));
        assertThat(list).contains("<g:title>Lamp &amp; shade</g:title>", "<g:description>A good lamp.</g:description>", "<g:price>40.00 ", "<g:availability>in_stock</g:availability>", "<g:condition>used</g:condition>", "<g:identifier_exists>no</g:identifier_exists>", "/picture/" + picture);
        assertThat(d.owner.get(API + "/settings").ok().body().get("lists").get(0).asString()).endsWith("/products.xml");
        d.shopper().see("/products-2.xml").is(404);
        // Prices for business customers only are nobody else's to read.
        d.site.put("trade", "ONLY");
        d.save();
        d.shopper().see("/products.xml").is(404);
    }

    @Test
    void eachVariantStandsInTheListAndItsLinkShowsItsPrice() {
        var d = desk("Variants");
        var shirt = d.work("Shirt", 20);
        d.edit("catalogue.item", shirt, "options", List.of(Map.of("name", "Colour", "choices", List.of("Red", "Blue")), Map.of("name", "Size", "choices", List.of("S", "L")))).ok();
        d.owner.post("/api/catalogue/items/" + shirt + "/variants", Map.of()).ok();
        var product = d.product(shirt);
        d.owner.put(API + "/products/" + product + "/pictures", Map.of("pictures", List.of(picture(d)))).ok();
        d.site.put("feed", true);
        d.save();
        var found = d.owner.post("/api/records/catalogue.item/find", Map.of("search", "Shirt, Blue, L", "filters", List.of())).ok().body().get("rows").get(0).get("id").asString();
        d.edit("catalogue.item", found, "salesPrice", 25, "barcode", "4006381333931").ok();
        var list = d.shopper().see("/products.xml").is(200).text();
        assertThat(list.split("<item>")).hasSize(5);
        assertThat(list).contains("<g:color>Blue</g:color><g:size>L</g:size>", "<g:gtin>4006381333931</g:gtin>", "<g:item_group_id>" + product, "?item=" + found);
        var address = d.get(PRODUCT, product).get("address").asString();
        assertThat(d.shopper().see("/product/" + address + "?item=" + found).plain()).contains("25.00");
        assertThat(d.shopper().see("/product/" + address + "?item=" + found).text()).containsPattern("value=\"" + found + "\" checked");
    }
}
