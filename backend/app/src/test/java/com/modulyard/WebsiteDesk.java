package com.modulyard;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.function.IntFunction;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** What the staff and the customers of a store do in several tests. */
class WebsiteDesk {

    static final String API = "/api/website", PAGE = "website.page", PRODUCT = "website.product", ORDER = "website.store_order", COUPON = "website.coupon", WAY = "website.delivery_way", MESSAGE = "website.message";
    static final String READER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Firefox/140.0";

    final IntegrationTest.Browser owner;
    final Books books;
    final String address = "shop-" + Long.toString(System.nanoTime(), 36);
    final Map<String, Object> site;
    private final int port;
    private String unit;

    @SuppressWarnings("unchecked")
    WebsiteDesk(IntegrationTest.Browser owner, int port, tools.jackson.databind.json.JsonMapper json) {
        this.owner = owner;
        this.port = port;
        books = new Books(owner);
        site = json.convertValue(owner.get(API + "/settings").ok().body().get("site"), Map.class);
        var bank = books.account("1000");
        site.putAll(Map.of("address", address, "online", true, "shop", true, "payBank", true, "payTest", true, "bankText", "Test Bank 123", "account", bank, "cash", bank));
        save();
    }

    void save() { owner.put(API + "/settings", site).ok(); }

    String unit() {
        if (unit == null) unit = add("catalogue.unit", Map.of("name", "Piece " + System.nanoTime(), "symbol", "pc", "decimals", 0));
        return unit;
    }

    String add(String type, Map<String, Object> values) { return Fill.add(owner, type, values); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode record(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    JsonNode get(String type, String id) { return record(type, id).get("values"); }

    IntegrationTest.Answer edit(String type, String id, Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return owner.put("/api/records/" + type + "/" + id, Map.of("version", record(type, id).get("version").asInt(), "values", values));
    }

    /** Something that needs no stock. */
    String work(String name, Object price) { return add("catalogue.item", Map.of("name", name, "kind", "SERVICE", "state", "ACTIVE", "unitId", unit(), "salesPrice", price, "taxGroupId", books.tax("VAT 15%"))); }

    String product(String item, Object... more) {
        var values = new HashMap<String, Object>(Map.of("itemId", item, "online", true));
        for (int i = 0; i < more.length; i += 2) values.put((String) more[i], more[i + 1]);
        return add(PRODUCT, values);
    }

    static Map<String, Object> block(String kind, String title, String text) {
        var block = new HashMap<String, Object>();
        block.put("kind", kind);
        block.put("title", title);
        block.put("text", text);
        block.put("items", List.of());
        return block;
    }

    String page(String title, String address, Map<String, Object> values, Object... blocks) {
        var all = new HashMap<>(values);
        all.put("title", title);
        all.put("address", address);
        var id = add(PAGE, all);
        blocks(id, blocks).ok();
        return id;
    }

    IntegrationTest.Answer blocks(String page, Object... blocks) { return owner.put(API + "/pages/" + page, Map.of("version", record(PAGE, page).get("version").asInt(), "blocks", List.of(blocks))); }

    String live(String title, String address, Object... blocks) {
        var id = page(title, address, Map.of(), blocks);
        act(PAGE, id, "publish").ok();
        return id;
    }

    JsonNode orders() { return owner.post("/api/records/" + ORDER + "/find", Map.of("filters", List.of())).ok().body().get("rows"); }
    JsonNode only() {
        if (orders().size() != 1) throw new AssertionError("Orders: " + orders().size());
        return record(ORDER, orders().get(0).get("id").asString());
    }

    Shopper shopper() { return new Shopper(this, port); }

    record Page(int status, String text, String to, Map<String, List<String>> headers) {
        Page is(int expected) {
            if (status != expected) throw new AssertionError("Expected " + expected + " but got " + status + " to " + to + ": " + plain());
            return this;
        }
        /** What a person reads. */
        String plain() { return text.replaceAll("(?s)<(script|style).*?</\\1>", " ").replaceAll("<[^>]+>", " ").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&").replaceAll("\\s+", " "); }
        String field(String name) {
            var m = Pattern.compile("name=\"" + name + "\" value=\"([^\"]*)\"").matcher(text);
            if (!m.find()) throw new AssertionError("No field " + name);
            return m.group(1);
        }
    }

    /** A person outside with a browser of their own. */
    static class Shopper {
        final String base;
        private final int port;
        private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        String agent = READER;
        Map<String, String> headers = Map.of();

        Shopper(WebsiteDesk desk, int port) { this(desk, port, desk.address); }

        Shopper(WebsiteDesk desk, int port, String address) {
            base = "/s/" + address;
            this.port = port;
        }

        private Page send(String path, String body) {
            try {
                var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + base + path)).header("User-Agent", agent);
                headers.forEach(request::header);
                if (body != null) request.header("Content-Type", "application/x-www-form-urlencoded").POST(BodyPublishers.ofString(body));
                HttpResponse<String> r = http.send(request.build(), BodyHandlers.ofString());
                return new Page(r.statusCode(), r.body(), r.headers().firstValue("Location").orElse(null), r.headers().map());
            } catch (Exception e) {
                throw new AssertionError(path, e);
            }
        }

        Page see(String path) { return send(path, null); }

        Page press(String path, Object... pairs) {
            var parts = new ArrayList<String>();
            for (int i = 0; i < pairs.length; i += 2) parts.add(pairs[i] + "=" + URLEncoder.encode(String.valueOf(pairs[i + 1]), StandardCharsets.UTF_8));
            return send(path, String.join("&", parts));
        }

        Page follow(Page page) { return see(page.is(303).to().substring(base.length())); }

        Shopper takes(String item, Object quantity) {
            press("/basket", "item", item, "quantity", quantity).is(303);
            return this;
        }

        Shopper says(String email, Object... more) {
            var all = new ArrayList<Object>(List.of("name", "Rina Das", "email", email, "phone", "+880 1711 000000", "kind", "DELIVER", "line1", "5 Lake Road", "city", "Dhaka", "postcode", "1205"));
            for (int i = 0; i < more.length; i += 2) {
                int at = all.indexOf(more[i]);
                if (at % 2 == 0 && at >= 0) all.set(at + 1, more[i + 1]);
                else all.addAll(List.of(more[i], more[i + 1]));
            }
            press("/checkout", all.toArray()).is(303);
            return this;
        }

        /** Presses the last button. @return the page of the order, without the start of the address */
        Page order(String pay) { return press("/checkout/pay", "pay", pay, "seen", see("/checkout/pay").is(200).field("seen")); }

        String done(String pay) {
            var to = order(pay).is(303).to();
            return to.substring(base.length()).replaceAll("(/pay|\\?new)$", "");
        }
    }

    /** Does the same from many places at one moment. */
    static <T> List<T> together(int many, IntFunction<T> work) {
        try (var pool = Executors.newFixedThreadPool(many)) {
            var start = new CountDownLatch(1);
            var all = new ArrayList<java.util.concurrent.Future<T>>();
            for (int i = 0; i < many; i++) {
                int n = i;
                all.add(pool.submit(() -> {
                    start.await();
                    return work.apply(n);
                }));
            }
            start.countDown();
            var out = new ArrayList<T>();
            for (var f : all) out.add(f.get());
            return out;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
