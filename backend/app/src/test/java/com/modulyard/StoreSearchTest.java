package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Finding something in a store: words, suggestions, filters, order and pages. */
class StoreSearchTest extends IntegrationTest {

    private static List<String> names(WebsiteDesk.Page page) { return Pattern.compile("<li class=\"card\">.*?<h3><a[^>]*>([^<]*)</a>", Pattern.DOTALL).matcher(page.is(200).text()).results().map(m -> m.group(1)).toList(); }

    private static String thing(WebsiteDesk d, String name, int price, String brand, String colour) {
        var item = d.work(name, price);
        d.edit("catalogue.item", item, "brandId", brand).ok();
        return d.product(item, "facts", List.of(Map.of("name", "Colour", "value", colour)));
    }

    @Test
    void customersFindWhatTheyWant() {
        var d = new WebsiteDesk(signUp("Search"), port, json);
        String north = d.add("catalogue.brand", Map.of("name", "Northlight")), loom = d.add("catalogue.brand", Map.of("name", "Loom")), fern = d.add("catalogue.brand", Map.of("name", "Fern"));
        thing(d, "Copper lamp", 40, north, "Red");
        thing(d, "Paper lamp", 20, loom, "Blue");
        thing(d, "Wool blanket", 80, loom, "Red");
        var mug = thing(d, "Coffee mug", 10, fern, "Blue");
        var s = d.shopper();

        assertThat(names(s.see("/shop?q=lamp"))).containsExactlyInAnyOrder("Copper lamp", "Paper lamp");
        // A word that is still being typed, and one with a mistake.
        assertThat(names(s.see("/shop?q=blan"))).containsExactly("Wool blanket");
        var close = s.see("/shop?q=coper+lamp");
        assertThat(close.plain()).contains("This comes closest");
        assertThat(names(close)).startsWith("Copper lamp");
        assertThat(s.see("/shop?q=zzzzqqq").plain()).contains("Nothing was found");
        // What people type is only text.
        for (var odd : List.of("%27%3B--", "%25", "%26%7C%21", "%5C", "a%00b")) assertThat(s.see("/shop?q=" + odd).status()).isLessThan(500);

        // Two of the same kind widen, two kinds narrow.
        assertThat(names(s.see("/shop?brand=" + north + "&brand=" + loom))).hasSize(3);
        assertThat(names(s.see("/shop?f=Colour:Red"))).containsExactlyInAnyOrder("Copper lamp", "Wool blanket");
        assertThat(names(s.see("/shop?f=Colour:Red&f=Colour:Blue"))).hasSize(4);
        var both = s.see("/shop?f=Colour:Red&brand=" + loom);
        assertThat(names(both)).containsExactly("Wool blanket");
        assertThat(both.plain()).contains("Colour: Red", "Clear all", "Northlight 1");
        assertThat(names(s.see("/shop?least=15&most=50&sort=dear"))).containsExactly("Copper lamp", "Paper lamp");
        assertThat(names(s.see("/shop?brand=nonsense&f=nothing&page=99"))).hasSize(4);

        // A change is there at once.
        d.edit(WebsiteDesk.PRODUCT, mug, "online", false).ok();
        assertThat(names(s.see("/shop?sort=name"))).containsExactly("Copper lamp", "Paper lamp", "Wool blanket");

        var guesses = json.readTree(s.see("/find.json?q=lam").is(200).text());
        assertThat(guesses).hasSize(2);
        assertThat(guesses.get(0).get("address").asString()).startsWith(s.base + "/product/");
        assertThat(json.readTree(s.see("/find.json?q=l").is(200).text())).isEmpty();
        assertThat(s.see("/sitemap.xml").is(200).text()).contains("/product/copper-lamp").doesNotContain("coffee-mug");
        s.see("/sitemap-7.xml").is(404);

        // Business customers only: no prices, no suggestions.
        d.site.put("trade", "ONLY");
        d.save();
        assertThat(d.shopper().see("/find.json?q=lam").text()).doesNotContain("40.00");
    }

    @Test
    void picturesComeInSizes() throws Exception {
        var d = new WebsiteDesk(signUp("Sizes"), port, json);
        var product = d.product(d.work("Print", 5));
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1200, 600, BufferedImage.TYPE_INT_RGB), "png", out);
        var id = d.owner.upload(WebsiteDesk.API + "/pictures", "x.png", out.toByteArray()).ok().body().get("id").asString();
        d.owner.put(WebsiteDesk.API + "/products/" + product + "/pictures", Map.of("pictures", List.of(id))).ok();
        assertThat(d.shopper().see("/product/print").text()).contains("/picture/" + id + "?w=800 800w");
        try (var http = HttpClient.newHttpClient()) {
            // The second time it comes from where it was kept.
            for (var size : List.of("400", "400", "1600", "17")) {
                var answer = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/s/" + d.address + "/picture/" + id + "?w=" + size)).build(), BodyHandlers.ofByteArray());
                assertThat(answer.statusCode()).isEqualTo(200);
                var picture = ImageIO.read(new ByteArrayInputStream(answer.body()));
                assertThat(picture.getWidth()).isEqualTo(size.equals("400") ? 400 : 1200);
                assertThat(picture.getHeight()).isEqualTo(size.equals("400") ? 200 : 600);
            }
        }
    }
}
