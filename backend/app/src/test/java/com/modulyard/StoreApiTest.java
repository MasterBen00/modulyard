package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The store as data: another website or a phone app sells with it. */
class StoreApiTest extends IntegrationTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private HttpResponse<String> send(WebsiteDesk d, String method, String path, Object body, String... headers) {
        try {
            var ask = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/s/" + d.site.get("address") + "/api" + path)).method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json.writeValueAsString(body)));
            if (body != null) ask.header("Content-Type", "application/json");
            if (headers.length > 0) ask.headers(headers);
            return HTTP.send(ask.build(), BodyHandlers.ofString());
        } catch (Exception e) {
            throw new AssertionError(path, e);
        }
    }

    private JsonNode ok(HttpResponse<String> answer) {
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        return json.readTree(answer.body().isEmpty() ? "null" : answer.body());
    }

    private WebsiteDesk open(String name) {
        var d = new WebsiteDesk(signUp(name), port, json);
        d.site.put("api", true);
        d.site.put("apiSites", List.of("https://Shop.example.com/", "myapp://"));
        d.save();
        return d;
    }

    @Test
    void anAppShowsTheStoreAndPlacesAnOrder() {
        var d = open("App store");
        var item = d.work("Tea tasting", 20);
        var product = d.product(item, "address", "tea-tasting");
        d.live("About", "about", Map.of("kind", "TEXT", "title", "Who we are", "text", "We like tea.", "items", List.of()));

        var store = ok(send(d, "GET", "/store", null));
        assertThat(store.get("sells").asBoolean()).isTrue();
        assertThat(store.toString()).doesNotContain("cash").doesNotContain("account").doesNotContain("bankText");
        assertThat(ok(send(d, "GET", "/pages/about", null)).get("blocks").get(0).get("text").asString()).isEqualTo("We like tea.");
        assertThat(send(d, "GET", "/pages/secret", null).statusCode()).isEqualTo(404);
        var products = ok(send(d, "GET", "/products?search=tasting", null));
        assertThat(products.get("total").asInt()).isEqualTo(1);
        assertThat(products.get("products").get(0).get("price").asDouble()).isEqualTo(20);
        assertThat(ok(send(d, "GET", "/products/tea-tasting", null)).get("choices").get(0).get("item").asString()).isEqualTo(item);
        assertThat(send(d, "GET", "/products?sort=odd", null).statusCode()).isEqualTo(422);
        assertThat(send(d, "GET", "/products?least=1e999999999", null).statusCode()).isEqualTo(422);

        assertThat(send(d, "GET", "/basket", null).statusCode()).isEqualTo(404);
        var basket = new String[] {"Basket", ok(send(d, "POST", "/basket", null)).get("token").asString()};
        ok(send(d, "PUT", "/basket/lines", Map.of("item", item, "quantity", 5), basket));
        var now = ok(send(d, "PUT", "/basket/lines", Map.of("item", item, "quantity", 2), basket));
        assertThat(now.get("total").asDouble()).as("the number is set, not added").isEqualTo(40);
        assertThat(now.get("ready").asBoolean()).isFalse();
        assertThat(send(d, "PUT", "/basket/lines", Map.of("item", item, "quantity", -2), basket).statusCode()).isEqualTo(422);

        assertThat(send(d, "PUT", "/basket/customer", Map.of("name", "Rina"), basket).body()).contains("Enter your email address.").contains("Enter the address.");
        var email = newEmail();
        now = ok(send(d, "PUT", "/basket/customer", Map.of("name", "Rina", "email", email, "line1", "1 Road", "city", "Leeds", "reference", "Guest PO"), basket));
        assertThat(now.get("reference").isNull()).isTrue();
        if (now.get("needsWay").asBoolean()) now = ok(send(d, "PUT", "/basket/delivery", Map.of("way", now.get("ways").get(0).get("id").asString()), basket));
        assertThat(now.get("ready").asBoolean()).isTrue();
        var total = now.get("total").asDouble();
        var pay = now.get("pay").get(0).asString();

        assertThat(send(d, "POST", "/orders", Map.of("pay", pay, "total", total - 1), basket).statusCode()).as("another total than the customer saw").isEqualTo(409);
        var order = ok(send(d, "POST", "/orders", Map.of("pay", pay, "total", total), basket));
        var again = ok(send(d, "POST", "/orders", Map.of("pay", pay, "total", total), basket));
        assertThat(again.get("number")).as("sent twice").isEqualTo(order.get("number"));
        assertThat(d.orders()).hasSize(1);
        assertThat(ok(send(d, "GET", "/orders/" + order.get("code").asString(), null)).get("lines").get(0).get("quantity").asDouble()).isEqualTo(2);
        assertThat(send(d, "GET", "/basket", null, basket).statusCode()).isEqualTo(404);

        // The customer signs in on the phone and finds the order.
        assertThat(send(d, "POST", "/sign-in", Map.of("email", email, "returnTo", "https://shop.example.com.evil.test/in")).statusCode()).isEqualTo(422);
        ok(send(d, "POST", "/sign-in", Map.of("email", email, "returnTo", "myapp://enter")));
        assertThat(send(d, "GET", "/customer", null).statusCode()).isEqualTo(401);
        var customer = new String[] {"Customer", ok(send(d, "POST", "/sign-in/enter", Map.of("token", WebsiteFill.token(email)))).get("token").asString()};
        assertThat(ok(send(d, "GET", "/customer", null, customer)).get("orders").get(0).get("number")).isEqualTo(order.get("number"));
        var reorderToken = ok(send(d, "POST", "/basket", null, customer)).get("token").asString();
        var reorder = new String[] {"Customer", customer[1], "Basket", reorderToken};
        ok(send(d, "PUT", "/basket/lines", Map.of("item", item, "quantity", 2), reorder));
        var list = ok(send(d, "POST", "/customer/lists", Map.of("name", "Tea list"), reorder)).get("id").asString();
        ok(send(d, "PUT", "/basket/lines", Map.of("item", item, "quantity", 0), reorder));
        d.edit(PRODUCT, product, "online", false).ok();
        var loaded = ok(send(d, "POST", "/customer/lists/" + list + "/load", null, reorder)).get("result");
        assertThat(loaded.get("skipped").get(0).asString()).isEqualTo("Tea tasting");
        assertThat(loaded.get("skippedDetails").get(0).get("reason").asString()).isEqualTo("UNAVAILABLE");
        ok(send(d, "DELETE", "/sign-in", null, customer));
        assertThat(send(d, "GET", "/customer", null, customer).statusCode()).isEqualTo(401);
    }

    @Test
    void aBusinessReferenceIsVisibleInTheBasketAndEveryOrderView() {
        var d = open("Trade references");
        var item = d.work("Tea tasting", 20);
        d.product(item);
        var email = newEmail();
        var buyer = d.add("website.buyer", Map.of("business", "Corner Cafe", "name", "Rina", "email", email, "onAccount", true));
        d.act("website.buyer", buyer, "approve").ok();
        ok(send(d, "POST", "/sign-in", Map.of("email", email)));
        var customer = ok(send(d, "POST", "/sign-in/enter", Map.of("token", WebsiteFill.token(email)))).get("token").asString();
        var basket = ok(send(d, "POST", "/basket", null, "Customer", customer)).get("token").asString();
        var headers = new String[] {"Customer", customer, "Basket", basket};
        ok(send(d, "PUT", "/basket/lines", Map.of("item", item, "quantity", 1), headers));
        var view = ok(send(d, "PUT", "/basket/customer", Map.of("name", "Rina", "email", email, "line1", "1 Road", "city", "Leeds", "reference", "  PO 207  "), headers));
        assertThat(view.get("reference").asString()).isEqualTo("PO 207");
        var request = Map.of("pay", "ACCOUNT", "total", view.get("total").asString());
        var first = ok(send(d, "POST", "/orders", request, headers));
        assertThat(first.get("reference").asString()).isEqualTo("PO 207");
        assertThat(ok(send(d, "POST", "/orders", request, headers))).isEqualTo(first);
        assertThat(ok(send(d, "GET", "/orders/" + first.get("code").asString(), null)).get("reference").asString()).isEqualTo("PO 207");
        var order = d.only().get("values");
        assertThat(order.get("reference").asString()).isEqualTo("PO 207");
        assertThat(d.get("sales.order", order.get("orderId").asString()).get("reference").asString()).isEqualTo("PO 207");
    }

    @Test
    void onlyNamedWebsitesMayUseItAndOnlyWhileItIsOn() {
        var d = open("Closed store");
        var ours = send(d, "GET", "/store", null, "Origin", "https://shop.example.com");
        assertThat(ours.statusCode()).isEqualTo(200);
        assertThat(ours.headers().firstValue("Access-Control-Allow-Origin")).contains("https://shop.example.com");
        assertThat(ours.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(send(d, "GET", "/store", null, "Origin", "https://other.example.com").statusCode()).isEqualTo(403);
        var first = send(d, "OPTIONS", "/basket/lines", null, "Origin", "https://shop.example.com", "Access-Control-Request-Method", "PUT", "Access-Control-Request-Headers", "content-type,basket");
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(first.headers().firstValue("Access-Control-Allow-Headers").orElse("").toLowerCase()).contains("basket");

        for (var wrong : List.of("http://shop.example.com", "javascript://", "https://shop.example.com/path", "*")) {
            d.site.put("apiSites", List.of(wrong));
            d.owner.put(API + "/settings", d.site).is(422);
        }
        d.site.put("apiSites", List.of());
        d.save();
        assertThat(send(d, "GET", "/store", null, "Origin", "https://shop.example.com").statusCode()).isEqualTo(403);
        // Business customers only: the data is as closed as the pages.
        d.site.put("trade", "ONLY");
        d.save();
        assertThat(send(d, "GET", "/products", null).statusCode()).isEqualTo(403);
        assertThat(send(d, "POST", "/basket", null).statusCode()).isEqualTo(403);
        d.site.put("api", false);
        d.save();
        assertThat(send(d, "GET", "/store", null).statusCode()).isEqualTo(404);
    }
}
