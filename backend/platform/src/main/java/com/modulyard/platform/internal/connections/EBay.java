package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Orders and stock numbers of an eBay seller, after the Fulfillment and Inventory descriptions at {@code developer.ebay.com}, read in December 2026.
 * Without "live" it talks to eBay's sandbox. A marketplace connector answers "orders", "stock", "level" and "sent" in the words used here.
 */
@Component
class EBay implements Connector {

    private static final String ID = "clientId", SECRET = "clientSecret", NAME = "ruName";
    private static final String SCOPES = "https://api.ebay.com/oauth/api_scope/sell.fulfillment https://api.ebay.com/oauth/api_scope/sell.inventory";
    private static final int MOST = 10_000_000, PAGE = 100, PAGES = 100;

    private final OutsideWeb web;
    private final JsonMapper json;

    EBay(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "ebay"; }
    @Override public String title() { return "eBay"; }
    @Override public Kind kind() { return Kind.MARKETPLACE; }
    @Override public String about() {
        return "Brings in what you sell on eBay, sends your stock numbers there, and tells buyers the parcel number. Make an application at developer.ebay.com and enter the address of this page there as the accepted address. The name eBay gives to that address, the RuName, goes below.";
    }
    @Override
    public List<Setting> settings() { return List.of(new Setting(ID, "App ID (Client ID)", false), new Setting(SECRET, "Cert ID (Client Secret)", true), new Setting(NAME, "RuName", false)); }

    @Override
    public String wrongKeys(Map<String, String> settings, boolean live) {
        var id = String.valueOf(settings.get(ID));
        if (live && id.contains("-SBX-")) return "These are keys of the sandbox. Use the production keys, or switch to test mode.";
        if (!live && id.contains("-PRD-")) return "These are production keys. Use the sandbox keys to test, or switch to live.";
        return null;
    }

    private static String api(Map<String, String> s, boolean live) { return s.getOrDefault(STAND_IN, live ? "https://api.ebay.com" : "https://api.sandbox.ebay.com"); }
    private static String safe(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20"); }
    private static String form(Map<String, String> parts) { return parts.entrySet().stream().map(e -> e.getKey() + "=" + safe(e.getValue())).collect(Collectors.joining("&")); }

    /** eBay wants the name of the address, not the address, and the keys in a header. */
    @Override
    public SignIn signIn() {
        return new SignIn() {
            @Override
            public URI start(Map<String, String> s, boolean live, String state, String challenge, URI back) {
                return URI.create((live ? "https://auth.ebay.com" : "https://auth.sandbox.ebay.com") + "/oauth2/authorize?" + form(Map.of("client_id", s.get(ID), "redirect_uri", s.get(NAME), "response_type", "code", "scope", SCOPES, "state", state)));
            }

            @Override
            public Tokens finish(Map<String, String> s, boolean live, String code, String verifier, URI back) throws IOException { return ask(s, live, Map.of("grant_type", "authorization_code", "code", code, "redirect_uri", s.get(NAME))); }

            @Override
            public Tokens renew(Map<String, String> s, boolean live, String renewal) throws IOException { return ask(s, live, Map.of("grant_type", "refresh_token", "refresh_token", renewal, "scope", SCOPES)); }

            private Tokens ask(Map<String, String> s, boolean live, Map<String, String> parts) throws IOException {
                var reply = web.tell(api(s, live) + "/identity/v1/oauth2/token", Map.of("Authorization", "Basic " + Base64.getEncoder().encodeToString((s.get(ID) + ":" + s.get(SECRET)).getBytes(StandardCharsets.UTF_8)),
                        "Content-Type", "application/x-www-form-urlencoded", "Accept", "application/json"), form(parts).getBytes(StandardCharsets.UTF_8), MOST);
                if (reply.code() == 400 || reply.code() == 401) throw new KeyRefused("eBay does not accept the sign-in any more. Sign in again.");
                if (!reply.good()) throw new IOException("eBay answered " + reply.code());
                var said = json.readTree(reply.body());
                if (said.path("access_token").asString("").isBlank()) throw new IOException("eBay sent no key");
                return new Tokens(said.path("access_token").asString(""), said.hasNonNull("refresh_token") ? said.path("refresh_token").asString("") : null, said.hasNonNull("expires_in") ? Duration.ofSeconds(said.path("expires_in").asLong()) : null);
            }
        };
    }

    @Override
    public Map<String, Object> call(Call c) throws IOException {
        return switch (c.operation()) {
            case TEST -> {
                look(c, "/sell/fulfillment/v1/order?limit=1");
                yield Map.of("status", "ready");
            }
            case "orders" -> Map.of("orders", orders(c));
            case "stock" -> Map.of("items", stock(c));
            case "level" -> level(c);
            case "sent" -> sent(c);
            default -> throw new Refused("eBay cannot do this.");
        };
    }

    // ---- orders

    private List<Map<String, Object>> orders(Call c) throws IOException {
        var since = Instant.parse(String.valueOf(c.data().get("since"))).truncatedTo(ChronoUnit.MILLIS);
        var all = new ArrayList<Map<String, Object>>();
        for (int page = 0; page < PAGES; page++) {
            var said = look(c, "/sell/fulfillment/v1/order?filter=" + safe("lastmodifieddate:[" + since + "..]") + "&limit=" + PAGE + "&offset=" + page * PAGE);
            for (var order : said.path("orders")) all.add(order(order));
            if (said.path("next").asString("").isBlank() || said.path("orders").isEmpty()) return all;
        }
        throw new Refused("There are too many orders since " + since + ".");
    }

    private static BigDecimal amount(JsonNode money) { return new BigDecimal(money.path("value").asString("0")); }

    private static Map<String, Object> order(JsonNode o) {
        var lines = new ArrayList<Map<String, Object>>();
        String currency = "";
        for (var l : o.path("lineItems")) {
            // The price of all pieces together, after a discount when there is one.
            var price = l.hasNonNull("discountedLineItemCost") ? l.path("discountedLineItemCost") : l.path("lineItemCost");
            currency = price.path("currency").asString("");
            lines.add(Map.of("line", l.path("lineItemId").asString(""), "code", l.path("sku").asString(""), "title", l.path("title").asString(""), "quantity", l.path("quantity").asInt(1), "amount", amount(price).toPlainString()));
        }
        var sums = o.path("pricingSummary");
        var step = o.path("fulfillmentStartInstructions").path(0).path("shippingStep").path("shipTo");
        var a = step.path("contactAddress");
        var place = Stream.of(step.path("fullName"), step.path("companyName"), a.path("addressLine1"), a.path("addressLine2"), a.path("postalCode"), a.path("city"), a.path("stateOrProvince"), a.path("countryCode"), step.path("primaryPhone").path("phoneNumber"))
                .map(n -> n.asString("").strip()).filter(t -> !t.isEmpty()).collect(Collectors.joining(", "));
        var made = new HashMap<String, Object>();
        made.put("id", o.path("orderId").asString(""));
        made.put("at", o.path("creationDate").asString(""));
        made.put("buyer", o.path("buyer").path("username").asString(""));
        made.put("address", place);
        made.put("note", o.path("buyerCheckoutNotes").asString(""));
        made.put("currency", currency);
        made.put("lines", lines);
        // The discount on postage is below zero already.
        made.put("postage", amount(sums.path("deliveryCost")).add(amount(sums.path("deliveryDiscount"))).toPlainString());
        made.put("total", amount(sums.path("total")).toPlainString());
        made.put("taxDone", o.path("ebayCollectAndRemitTax").asBoolean(false));
        made.put("paid", "PAID".equals(o.path("orderPaymentStatus").asString("")));
        made.put("sent", "FULFILLED".equals(o.path("orderFulfillmentStatus").asString("")));
        made.put("cancelled", "CANCELED".equals(o.path("cancelStatus").path("cancelState").asString("")));
        return made;
    }

    /** eBay asks for the pieces of each line. With a number it also wants the courier, in its own short words. */
    private Map<String, Object> sent(Call c) throws IOException {
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : (List<?>) c.data().get("lines")) lines.add(Map.of("lineItemId", ((Map<?, ?>) l).get("line"), "quantity", ((Map<?, ?>) l).get("quantity")));
        var order = String.valueOf(c.data().get("order"));
        // A repeated call must not say it twice.
        if (look(c, "/sell/fulfillment/v1/order/" + safe(order)).path("orderFulfillmentStatus").asString("").equals("FULFILLED")) return Map.of("status", "told");
        var body = new HashMap<String, Object>(Map.of("lineItems", lines));
        var number = c.data().get("number") == null ? "" : String.valueOf(c.data().get("number")).replaceAll("[^A-Za-z0-9]", "");
        if (!number.isEmpty()) {
            body.put("trackingNumber", number);
            body.put("shippingCarrierCode", c.data().get("courier") == null ? "Other" : String.valueOf(c.data().get("courier")).replaceAll("[^A-Za-z0-9]", ""));
        }
        tell(c, "/sell/fulfillment/v1/order/" + safe(order) + "/shipping_fulfillment", body);
        return Map.of("status", "told");
    }

    // ---- stock

    private List<Map<String, Object>> stock(Call c) throws IOException {
        var all = new ArrayList<Map<String, Object>>();
        // Here the offset counts pages, not items.
        for (int page = 0; page < PAGES; page++) {
            var said = look(c, "/sell/inventory/v1/inventory_item?limit=" + PAGE + "&offset=" + page);
            for (var i : said.path("inventoryItems")) all.add(Map.of("code", i.path("sku").asString(""), "title", i.path("product").path("title").asString(""), "quantity", i.path("availability").path("shipToLocationAvailability").path("quantity").asInt(0)));
            if (said.path("inventoryItems").isEmpty() || all.size() >= said.path("total").asInt(0)) return all;
        }
        return all;
    }

    /** eBay wants the number twice: for the item, and for each offer that shows it. */
    private Map<String, Object> level(Call c) throws IOException {
        var code = String.valueOf(c.data().get("code"));
        int quantity = Integer.parseInt(String.valueOf(c.data().get("quantity")));
        var offers = new ArrayList<Map<String, Object>>();
        var found = web.look(api(c.settings(), c.live()) + "/sell/inventory/v1/offer?sku=" + safe(code), headers(c), MOST);
        // No offer at all is told as "not found".
        if (found.code() != 404) for (var o : answer(found).path("offers")) if (o.path("status").asString("").equals("PUBLISHED")) offers.add(Map.of("offerId", o.path("offerId").asString(""), "availableQuantity", quantity));
        var one = new HashMap<String, Object>(Map.of("sku", code, "shipToLocationAvailability", Map.of("quantity", quantity)));
        if (!offers.isEmpty()) one.put("offers", offers);
        var said = tell(c, "/sell/inventory/v1/bulk_update_price_quantity", Map.of("requests", List.of(one)));
        for (var r : said.path("responses")) if (r.path("statusCode").asInt(200) >= 400) throw new Refused(reason(r.path("errors"), r.path("statusCode").asInt()));
        return Map.of("status", "set");
    }

    // ---- talking

    private static Map<String, String> headers(Call c) {
        if (c.settings().get(ACCESS) == null) throw new KeyRefused("Sign in at eBay first.");
        return Map.of("Authorization", "Bearer " + c.settings().get(ACCESS), "Content-Type", "application/json", "Content-Language", "en-US", "Accept", "application/json");
    }

    private JsonNode look(Call c, String path) throws IOException { return answer(web.look(api(c.settings(), c.live()) + path, headers(c), MOST)); }
    private JsonNode tell(Call c, String path, Object body) throws IOException { return answer(web.tell(api(c.settings(), c.live()) + path, headers(c), json.writeValueAsBytes(body), MOST)); }

    private static String reason(JsonNode errors, int code) {
        var first = errors.path(0);
        var why = first.path("longMessage").asString(first.path("message").asString(""));
        return why.isBlank() ? "eBay said no (" + code + ")." : why;
    }

    private JsonNode answer(OutsideWeb.Reply reply) throws IOException {
        if (reply.code() == 401) throw new KeyRefused("eBay does not accept the sign-in any more. Sign in again.");
        if (reply.code() == 429 || reply.code() >= 500) throw new IOException("eBay answered " + reply.code());
        JsonNode said;
        try {
            said = reply.body().length == 0 ? json.createObjectNode() : json.readTree(reply.body());
        } catch (RuntimeException e) {
            throw new IOException("eBay gave an answer we do not understand");
        }
        if (!reply.good()) throw new Refused(reason(said.path("errors"), reply.code()));
        return said;
    }
}
