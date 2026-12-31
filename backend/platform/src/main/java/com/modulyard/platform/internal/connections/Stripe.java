package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.connections.Signatures;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Card payments through Stripe. The customer pays on Stripe's own page, so no card number ever comes here.
 * What we ask and what comes back is described at {@code docs.stripe.com/api}, read in December 2026.
 */
@Component
class Stripe implements Connector {

    private static final String KEY = "secretKey", SIGNING = "webhookSecret", ADDRESS = "https://api.stripe.com";
    private static final int MOST = 5_000_000;
    /** Secret keys, and keys that may do only some things. Stripe adds kinds, such as rkcs_ for a test space without an account, so only the public key is kept out. */
    static final String KEYS = "(?!pk_)[a-z]+_(test|live)_\\S+";
    /** These have no smaller unit. Everything else goes in hundredths, also ISK and UGX, except for the ones below. */
    private static final Set<String> WHOLE = Set.of("BIF", "CLP", "DJF", "GNF", "JPY", "KMF", "KRW", "MGA", "PYG", "RWF", "VND", "VUV", "XAF", "XOF", "XPF");
    private static final Set<String> THOUSANDTHS = Set.of("BHD", "JOD", "KWD", "OMR", "TND");

    private final OutsideWeb web;
    private final JsonMapper json;

    Stripe(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "stripe"; }
    @Override public String title() { return "Stripe"; }
    @Override public Kind kind() { return Kind.PAYMENT; }

    @Override
    public String about() {
        return "Customers pay by card on Stripe's own page, so card numbers never come here. The email address of the customer, the amount and the number of the invoice or order are sent to Stripe. You need your own account at stripe.com, and Stripe takes its fee from each payment.";
    }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting(KEY, "Secret key, starts with sk_", true), new Setting(SIGNING, "Signing secret of the webhook, starts with whsec_", true, true));
    }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> settings) {
        var wrong = new LinkedHashMap<String, String>();
        if (!settings.get(KEY).matches(KEYS)) wrong.put(KEY, "This starts with sk_test_ or sk_live_. The key that starts with pk_ is another one.");
        if (settings.get(SIGNING) != null && !settings.get(SIGNING).startsWith("whsec_")) wrong.put(SIGNING, "This starts with whsec_.");
        return wrong;
    }

    @Override
    public String wrongKeys(Map<String, String> settings, boolean live) {
        boolean real = settings.get(KEY).contains("_live_");
        return real == live ? null : real ? "This is a live key. Use a test key, or say that these are live keys." : "This is a test key. No real money moves with it.";
    }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        var data = call.data();
        return switch (call.operation()) {
            case TEST -> {
                // What we need most. A key with few rights may do this, and often not see the balance.
                get(call, "/v1/checkout/sessions", Map.of("limit", "1"));
                yield Map.of("status", "ready");
            }
            case "page" -> page(call);
            case "look" -> look(call, text(data, "id"));
            case "charge" -> charge(call);
            case "refund" -> refund(call);
            case "payouts" -> payouts(call);
            case "payout" -> payout(call, text(data, "id"));
            default -> throw new Refused("Stripe cannot do this.");
        };
    }

    // ---- paying

    private Map<String, Object> page(Call call) throws IOException {
        var data = call.data();
        var currency = text(data, "currency");
        var form = new LinkedHashMap<String, String>();
        form.put("mode", "payment");
        form.put("success_url", text(data, "back"));
        form.put("cancel_url", text(data, "back"));
        form.put("client_reference_id", ours(call));
        form.put("line_items[0][quantity]", "1");
        form.put("line_items[0][price_data][currency]", currency.toLowerCase(Locale.ROOT));
        form.put("line_items[0][price_data][unit_amount]", String.valueOf(units(new BigDecimal(text(data, "amount")), currency)));
        form.put("line_items[0][price_data][product_data][name]", text(data, "text"));
        form.put("payment_intent_data[description]", text(data, "text"));
        form.put("payment_intent_data[metadata][reference]", ours(call));
        form.put("metadata[reference]", ours(call));
        // Stripe keeps a page open for at least half an hour.
        long minutes = data.get("minutes") instanceof Number n ? Math.clamp(n.longValue(), 31, 1_430) : 1_430;
        form.put("expires_at", String.valueOf(Instant.now().plus(Duration.ofMinutes(minutes)).getEpochSecond()));
        if (data.get("email") != null) form.put("customer_email", text(data, "email"));
        if (Boolean.TRUE.equals(data.get("save"))) {
            form.put("customer_creation", "always");
            form.put("payment_intent_data[setup_future_usage]", "off_session");
        }
        var made = post(call, "/v1/checkout/sessions", form);
        return Map.of("id", need(made, "id"), "url", need(made, "url"));
    }

    private Map<String, Object> look(Call call, String id) throws IOException {
        var page = get(call, "/v1/checkout/sessions/" + part(id), Map.of("expand[]", "payment_intent"));
        var answer = new LinkedHashMap<String, Object>();
        var currency = need(page, "currency").toUpperCase(Locale.ROOT);
        boolean paid = need(page, "payment_status").equals("paid");
        var status = string(page, "status");
        // Some ways to pay, such as a bank debit, take days after the customer is done.
        answer.put("state", paid ? "PAID" : "expired".equals(status) ? "ENDED" : "complete".equals(status) ? "PENDING" : "OPEN");
        answer.put("amount", amount(page.path("amount_total").asLong(), currency));
        answer.put("currency", currency);
        var intent = page.path("payment_intent");
        if (intent.isObject()) {
            answer.put("payment", need(intent, "id"));
            if (!paid && "complete".equals(status) && List.of("requires_payment_method", "canceled").contains(String.valueOf(string(intent, "status")))) answer.put("state", "ENDED");
            var customer = string(page, "customer");
            var method = string(intent, "payment_method");
            if (paid && customer != null && method != null && "off_session".equals(string(intent, "setup_future_usage"))) answer.put("payRef", customer + "/" + method);
        }
        return answer;
    }

    /** Takes money without the customer, with the card they saved before. */
    private Map<String, Object> charge(Call call) throws IOException {
        var data = call.data();
        var saved = text(data, "to").split("/");
        if (saved.length != 2 || !saved[0].startsWith("cus_")) throw new Refused("This is not a card that was saved with Stripe.");
        // Stripe forgets our reference after a day, so an older try is looked for first.
        for (var one : before(call)) if (List.of("succeeded", "processing").contains(String.valueOf(string(one, "status")))) return charged(one);
        var currency = text(data, "currency");
        var form = new LinkedHashMap<String, String>();
        form.put("amount", String.valueOf(units(new BigDecimal(text(data, "amount")), currency)));
        form.put("currency", currency.toLowerCase(Locale.ROOT));
        form.put("customer", saved[0]);
        form.put("payment_method", saved[1]);
        form.put("off_session", "true");
        form.put("confirm", "true");
        form.put("description", text(data, "text"));
        form.put("metadata[reference]", call.reference());
        return charged(post(call, "/v1/payment_intents", form));
    }

    private JsonNode before(Call call) throws IOException {
        try {
            return get(call, "/v1/payment_intents/search", Map.of("query", "metadata['reference']:'" + call.reference().replace("\\", "").replace("'", "") + "'")).path("data");
        } catch (KeyRefused e) {
            throw e;
        } catch (Refused e) {
            // Searching is not offered in every country.
            return json.createArrayNode();
        }
    }

    private Map<String, Object> charged(JsonNode intent) throws IOException {
        var status = String.valueOf(string(intent, "status"));
        if (status.equals("succeeded")) return Map.of("id", need(intent, "id"), "payment", need(intent, "id"), "status", "paid");
        if (status.equals("processing")) throw new IOException("The bank has not answered yet.");
        throw new Refused(status.equals("requires_action") ? "The bank wants the customer to confirm this payment." : "The payment did not go through.");
    }

    private Map<String, Object> refund(Call call) throws IOException {
        var data = call.data();
        var made = post(call, "/v1/refunds", new LinkedHashMap<>(Map.of("payment_intent", text(data, "payment"), "amount", String.valueOf(units(new BigDecimal(text(data, "amount")), text(data, "currency"))), "metadata[reference]", call.reference())));
        if (List.of("failed", "canceled").contains(String.valueOf(string(made, "status")))) throw new Refused("The money could not be sent back.");
        return Map.of("id", need(made, "id"), "status", String.valueOf(string(made, "status")));
    }

    // ---- what arrives at the bank

    private Map<String, Object> payouts(Call call) throws IOException {
        var found = new ArrayList<String>();
        for (var one : get(call, "/v1/payouts", Map.of("limit", "50", "status", "paid")).path("data")) found.add(need(one, "id"));
        return Map.of("payouts", found);
    }

    private Map<String, Object> payout(Call call, String id) throws IOException {
        var payout = get(call, "/v1/payouts/" + part(id), Map.of());
        var currency = need(payout, "currency").toUpperCase(Locale.ROOT);
        var lines = new ArrayList<Map<String, Object>>();
        String last = null;
        for (boolean more = true; more; ) {
            var query = new LinkedHashMap<>(Map.of("payout", need(payout, "id"), "limit", "100", "expand[]", "data.source"));
            if (last != null) query.put("starting_after", last);
            var page = get(call, "/v1/balance_transactions", query);
            for (var one : page.path("data")) {
                last = need(one, "id");
                var type = String.valueOf(string(one, "type"));
                if (type.equals("payout")) continue;
                var line = new LinkedHashMap<String, Object>();
                var source = one.path("source");
                line.put("id", last);
                line.put("kind", type.contains("refund") ? "REFUND" : Set.of("charge", "payment").contains(type) ? "PAYMENT" : "OTHER");
                line.put("payment", source.isObject() ? string(source, "payment_intent") : null);
                line.put("refund", type.contains("refund") && source.isObject() ? string(source, "id") : null);
                line.put("text", string(one, "description"));
                line.put("amount", amount(one.path("amount").asLong(), currency));
                line.put("fee", amount(one.path("fee").asLong(), currency));
                lines.add(line);
            }
            more = page.path("has_more").asBoolean(false) && last != null;
        }
        return Map.of("id", need(payout, "id"), "state", String.valueOf(string(payout, "status")).toUpperCase(Locale.ROOT), "currency", currency, "amount", amount(payout.path("amount").asLong(), currency),
                "arrives", Instant.ofEpochSecond(payout.path("arrival_date").asLong()).atZone(ZoneOffset.UTC).toLocalDate().toString(), "lines", lines);
    }

    // ---- messages

    @Override public boolean listens() { return true; }

    /** Only the numbers are taken from a message. What happened is always asked again, so an old message cannot change anything. */
    @Override
    public Message read(Incoming incoming) {
        var secret = incoming.settings().get(SIGNING);
        if (secret == null) throw new Refused("There is no signing secret yet");
        String time = null;
        var signatures = new ArrayList<String>();
        for (var piece : String.valueOf(incoming.headers().get("stripe-signature")).split(",")) {
            if (piece.strip().startsWith("t=")) time = piece.strip().substring(2);
            else if (piece.strip().startsWith("v1=")) signatures.add(piece.strip().substring(3));
        }
        if (!Signatures.recent(time, Duration.ofMinutes(5))) throw new Refused("Too old");
        var expected = Signatures.hmacSha256(secret, (time + ".").getBytes(StandardCharsets.UTF_8), incoming.body());
        if (signatures.stream().noneMatch(s -> Signatures.same(expected, s))) throw new Refused("Wrong signature");
        var event = json.readTree(incoming.body());
        if (event.path("livemode").asBoolean() != incoming.live()) throw new Refused("This is about " + (incoming.live() ? "test" : "real") + " payments");
        var about = event.path("data").path("object");
        var type = need(event, "type");
        var data = new LinkedHashMap<String, Object>();
        data.put("id", need(about, "id"));
        String operation = "other";
        if (type.startsWith("checkout.session.")) operation = "page";
        else if (type.equals("payout.paid") || type.equals("payout.failed")) operation = "payout";
        else if (type.equals("charge.dispute.created") || type.equals("charge.refunded")) {
            operation = type.equals("charge.refunded") ? "refunded" : "dispute";
            data.put("payment", string(about, "payment_intent"));
            data.put("reason", string(about, "reason"));
            if (operation.equals("refunded") && string(about, "currency") != null) data.put("refunded", amount(about.path("amount_refunded").asLong(), string(about, "currency").toUpperCase(Locale.ROOT)));
        }
        return new Message(need(event, "id"), operation, data, null);
    }

    // ---- asking

    private JsonNode get(Call call, String path, Map<String, String> query) throws IOException { return get(call, path, query, null); }

    /** @param version of Stripe's interface, or null for the one of the account */
    JsonNode get(Call call, String path, Map<String, String> query, String version) throws IOException {
        return answer(web.look(address(call) + path + (query.isEmpty() ? "" : "?" + form(query)), headers(call, version), MOST), call);
    }

    private JsonNode post(Call call, String path, Map<String, String> form) throws IOException { return post(call, path, form, call.reference(), null); }

    /** @param once Stripe does the same thing only once for the same words */
    JsonNode post(Call call, String path, Map<String, String> form, String once, String version) throws IOException {
        var headers = headers(call, version);
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("Idempotency-Key", once);
        return answer(web.tell(address(call) + path, headers, form(form).getBytes(StandardCharsets.UTF_8), MOST), call);
    }

    private JsonNode answer(OutsideWeb.Reply reply, Call call) throws IOException {
        JsonNode said;
        try {
            said = json.readTree(reply.body());
        } catch (RuntimeException e) {
            if (reply.good()) throw new IOException("Stripe gave an answer we do not understand");
            said = json.createObjectNode();
        }
        if (reply.good()) return said;
        // Another try with the same reference is still running.
        if (reply.code() == 409) throw new IOException("Stripe is still busy with this.");
        var why = string(said.path("error"), "message");
        throw new Refused(why == null ? "Stripe said no (" + reply.code() + ")." : why.replace(call.settings().get(KEY), "hidden"));
    }

    private static String address(Call call) { return call.settings().getOrDefault(STAND_IN, ADDRESS); }
    private static Map<String, String> headers(Call call, String version) {
        var headers = new LinkedHashMap<>(Map.of("Authorization", "Bearer " + call.settings().get(KEY), "Accept", "application/json"));
        if (version != null) headers.put("Stripe-Version", version);
        return headers;
    }
    private static String ours(Call call) { return call.data().get("reference") == null ? call.reference() : text(call.data(), "reference"); }

    private static String form(Map<String, String> values) {
        var all = new StringBuilder();
        values.forEach((k, v) -> all.append(all.isEmpty() ? "" : "&").append(encode(k)).append('=').append(encode(v)));
        return all.toString();
    }

    private static String encode(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8); }

    static String part(String id) {
        if (!id.matches("[A-Za-z0-9_]{3,255}")) throw new Refused("This is not a number of Stripe.");
        return id;
    }

    static String text(Map<String, Object> data, String key) {
        if (data.get(key) == null) throw new Refused("The value " + key + " is missing.");
        return String.valueOf(data.get(key));
    }

    static String string(JsonNode node, String field) {
        var value = node.path(field);
        return value.isString() ? value.asString() : value.isObject() && value.path("id").isString() ? value.path("id").asString() : null;
    }

    static String need(JsonNode node, String field) {
        var value = string(node, field);
        if (value == null) throw new IllegalStateException("Stripe did not say its " + field);
        return value;
    }

    private static int decimals(String currency) { return WHOLE.contains(currency) ? 0 : THOUSANDTHS.contains(currency) ? 3 : 2; }

    static long units(BigDecimal amount, String currency) {
        try {
            // Stripe wants the last of three decimals to be zero.
            return amount.setScale(THOUSANDTHS.contains(currency) ? 2 : decimals(currency), RoundingMode.UNNECESSARY).movePointRight(decimals(currency)).longValueExact();
        } catch (ArithmeticException e) {
            throw new Refused("Stripe cannot take " + amount.toPlainString() + " " + currency + ".");
        }
    }

    static String amount(long units, String currency) { return BigDecimal.valueOf(units, decimals(currency)).toPlainString(); }
}
