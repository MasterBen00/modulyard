package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cards, bKash, Nagad, Rocket and bank accounts in Bangladesh through SSLCommerz. The customer pays on their page.
 * Built after their version 4 and their own open libraries, read in December 2026.
 */
@Component
class SslCommerz implements Connector {

    private static final String STORE = "storeId", PASSWORD = "storePassword";
    private static final int MOST = 2_000_000;

    private final OutsideWeb web;
    private final JsonMapper json;

    SslCommerz(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "sslcommerz"; }
    @Override public String title() { return "SSLCommerz"; }
    @Override public Kind kind() { return Kind.PAYMENT; }

    @Override
    public String about() {
        return "For Bangladesh. Customers pay by card, bKash, Nagad, Rocket or bank account on SSLCommerz's own page, so no card number ever comes here. The email address of the customer, the amount and the number of the invoice or order are sent to SSLCommerz. "
                + "You need your own store at sslcommerz.com, and they take their fee from each payment. They do not tell us what they paid out to your bank, so you book that from your bank statement. A card cannot be saved for the next time.";
    }

    @Override
    public List<Setting> settings() { return List.of(new Setting(STORE, "Store ID", false), new Setting(PASSWORD, "Store password (API secret key)", true)); }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        var data = call.data();
        return switch (call.operation()) {
            case TEST -> {
                // A payment that nobody made: the answer only says whether we may ask.
                found(call, "modulyard-test");
                yield Map.of("status", "ready");
            }
            case "page" -> page(call);
            case "look" -> look(call, text(data, "id"));
            case "refund" -> refund(call);
            case "payouts" -> Map.of("payouts", List.of());
            case "charge" -> throw new Refused("SSLCommerz cannot take money without the customer.");
            default -> throw new Refused("SSLCommerz cannot do this.");
        };
    }

    private Map<String, Object> page(Call call) throws IOException {
        var data = call.data();
        if (Boolean.TRUE.equals(data.get("save"))) throw new Refused("SSLCommerz cannot save a card.");
        var ours = data.get("reference") == null ? call.reference() : text(data, "reference");
        var number = number(ours);
        var form = signed(call);
        form.put("total_amount", new BigDecimal(text(data, "amount")).toPlainString());
        form.put("currency", text(data, "currency"));
        form.put("tran_id", number);
        for (var where : List.of("success_url", "fail_url", "cancel_url")) form.put(where, text(data, "back"));
        // They insist on these, also when nothing is sent to a home.
        form.put("cus_name", "Customer");
        form.put("cus_email", data.get("email") == null ? "customer@example.com" : text(data, "email"));
        form.put("cus_phone", "01700000000");
        form.put("cus_add1", "Dhaka");
        form.put("cus_city", "Dhaka");
        form.put("cus_country", "Bangladesh");
        form.put("shipping_method", "NO");
        form.put("num_of_item", "1");
        form.put("product_name", shortened(text(data, "text"), 250));
        form.put("product_category", "General");
        form.put("product_profile", "general");
        form.put("value_a", shortened(ours, 250));
        var said = read(web.tell(address(call) + "/gwprocess/v4/api.php", Map.of("Content-Type", "application/x-www-form-urlencoded", "Accept", "application/json"), encoded(form).getBytes(StandardCharsets.UTF_8), MOST), call);
        if (!"SUCCESS".equals(string(said, "status")) || string(said, "GatewayPageURL") == null) throw no(string(said, "failedreason"), call);
        return Map.of("id", number, "url", string(said, "GatewayPageURL"));
    }

    private Map<String, Object> look(Call call, String number) throws IOException {
        JsonNode paid = null;
        boolean waits = false, over = false;
        for (var one : found(call, number)) switch (String.valueOf(string(one, "status"))) {
            case "VALID", "VALIDATED" -> paid = one;
            case "PENDING" -> waits = true;
            // They say this from the moment the page is made, also when the customer turned back. Only with a number of the bank is money on its way.
            case "PROCESSING" -> waits = waits || string(one, "bank_tran_id") != null && !string(one, "bank_tran_id").isBlank();
            case "FAILED", "CANCELLED", "EXPIRED" -> over = true;
            // UNATTEMPTED: the page is open and nothing was chosen yet.
            default -> { }
        }
        // On one page a customer can try again after a card was refused, so a payment counts before a failure.
        if (paid == null) return Map.of("state", waits ? "PENDING" : over ? "ENDED" : "OPEN");
        var answer = new LinkedHashMap<String, Object>();
        var currency = string(paid, "currency_type") == null ? "BDT" : string(paid, "currency_type").toUpperCase(Locale.ROOT);
        var amount = new BigDecimal(need(paid, currency.equals("BDT") || string(paid, "currency_amount") == null ? "amount" : "currency_amount"));
        answer.put("state", "PAID");
        answer.put("amount", amount.toPlainString());
        answer.put("currency", currency);
        answer.put("payment", need(paid, "bank_tran_id"));
        if (currency.equals("BDT") && string(paid, "store_amount") != null) answer.put("fee", amount.subtract(new BigDecimal(string(paid, "store_amount"))).max(BigDecimal.ZERO).toPlainString());
        if ("1".equals(string(paid, "risk_level"))) answer.put("warning", "SSLCommerz says that this payment is risky. Speak with the customer before you deliver.");
        return answer;
    }

    private Map<String, Object> refund(Call call) throws IOException {
        var data = call.data();
        var query = signed(call);
        query.put("bank_tran_id", text(data, "payment"));
        query.put("refund_amount", new BigDecimal(text(data, "amount")).toPlainString());
        query.put("refund_remarks", "Refund " + shortened(call.reference(), 200));
        query.put("refund_trans_id", number(call.reference()));
        query.put("refe_id", shortened(call.reference(), 50));
        JsonNode said;
        try {
            said = asked(call, query);
        } catch (IOException e) {
            // We do not know that a repeated call is done once, so a person must look before the money goes out twice.
            throw new Refused("SSLCommerz did not answer. Look in their panel whether the money went back before you try again.");
        }
        var status = String.valueOf(string(said, "status")).toLowerCase(Locale.ROOT);
        if (!List.of("success", "processing").contains(status)) throw no(string(said, "errorReason"), call);
        var id = string(said, "refund_ref_id");
        return Map.of("id", id == null ? number(call.reference()) : id, "status", status);
    }

    // ---- messages

    @Override public boolean listens() { return true; }

    /** Only the number is taken from it. Whether it was paid is always asked again. */
    @Override
    public Message read(Incoming incoming) {
        var said = new LinkedHashMap<String, String>();
        for (var pair : new String(incoming.body(), StandardCharsets.UTF_8).split("&")) {
            int at = pair.indexOf('=');
            if (at > 0) said.put(decoded(pair.substring(0, at)), decoded(pair.substring(at + 1)));
        }
        var names = said.get("verify_key");
        var number = said.get("tran_id");
        if (names == null || number == null || !List.of(names.split(",")).contains("tran_id")) throw new Refused("Not signed");
        var parts = new TreeMap<String, String>();
        for (var name : names.split(",")) parts.put(name, said.getOrDefault(name, ""));
        parts.put("store_passwd", HexFormat.of().formatHex(md5(incoming.settings().get(PASSWORD))));
        var all = new StringBuilder();
        parts.forEach((k, v) -> all.append(all.isEmpty() ? "" : "&").append(k).append('=').append(v));
        if (!com.modulyard.platform.connections.Signatures.same(md5(all.toString()), said.get("verify_sign"))) throw new Refused("Wrong signature");
        return new Message(number + " " + said.getOrDefault("val_id", "") + " " + said.getOrDefault("status", ""), "page", Map.of("id", number), null);
    }

    // ---- asking

    private Iterable<JsonNode> found(Call call, String number) throws IOException {
        var query = signed(call);
        query.put("tran_id", number);
        var said = asked(call, query);
        return said.path("element").isArray() ? said.path("element") : List.of();
    }

    /** They want the password in the address of this one. It goes over https, and no problem we report has the address in it. */
    private JsonNode asked(Call call, Map<String, String> query) throws IOException {
        query.put("format", "json");
        var said = read(web.look(address(call) + "/validator/api/merchantTransIDvalidationAPI.php?" + encoded(query), Map.of("Accept", "application/json"), MOST), call);
        var allowed = String.valueOf(string(said, "APIConnect"));
        // A wrong store or password is FAILED, an empty one INVALID_REQUEST.
        if (List.of("FAILED", "INVALID_REQUEST", "INACTIVE").contains(allowed)) throw new KeyRefused("SSLCommerz does not accept this store. Check the store ID and the password, and whether they are for testing or live.");
        if (!allowed.equals("DONE")) throw new IOException("SSLCommerz is not ready");
        return said;
    }

    private JsonNode read(OutsideWeb.Reply reply, Call call) throws IOException {
        JsonNode said;
        try {
            said = json.readTree(reply.body());
        } catch (RuntimeException e) {
            if (reply.good()) throw new IOException("SSLCommerz gave an answer we do not understand");
            said = json.createObjectNode();
        }
        if (!reply.good()) throw no(string(said, "failedreason"), call);
        return said;
    }

    private static Refused no(String why, Call call) {
        if (why == null || why.isBlank()) return new Refused("SSLCommerz said no.");
        if (why.toLowerCase(Locale.ROOT).contains("credential")) return new KeyRefused("SSLCommerz does not accept this store. Check the store ID and the password, and whether they are for testing or live.");
        return new Refused(why.replace(call.settings().get(PASSWORD), "hidden"));
    }

    private static Map<String, String> signed(Call call) { return new LinkedHashMap<>(Map.of("store_id", call.settings().get(STORE), "store_passwd", call.settings().get(PASSWORD))); }
    private static String address(Call call) { return call.settings().getOrDefault(STAND_IN, call.live() ? "https://securepay.sslcommerz.com" : "https://sandbox.sslcommerz.com"); }

    /** They take at most 30 letters, and our numbers are longer. The same reference always gives the same number. */
    static String number(String reference) {
        UUID id;
        try {
            id = UUID.fromString(reference);
        } catch (IllegalArgumentException e) {
            id = UUID.nameUUIDFromBytes(reference.getBytes(StandardCharsets.UTF_8));
        }
        return "M" + Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array());
    }

    /** Their signature is made this way. It only decides whether we go and ask. */
    private static byte[] md5(String text) {
        try {
            return MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encoded(Map<String, String> values) {
        var all = new StringBuilder();
        values.forEach((k, v) -> all.append(all.isEmpty() ? "" : "&").append(URLEncoder.encode(k, StandardCharsets.UTF_8)).append('=').append(URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return all.toString();
    }

    private static String decoded(String text) {
        try {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new Refused("Not readable");
        }
    }

    private static String shortened(String text, int most) { return text.length() <= most ? text : text.substring(0, most); }

    private static String text(Map<String, Object> data, String key) {
        if (data.get(key) == null) throw new Refused("The value " + key + " is missing.");
        return String.valueOf(data.get(key));
    }

    private static String string(JsonNode node, String field) {
        var value = node.path(field);
        return value.isString() || value.isNumber() ? value.asString() : null;
    }

    private static String need(JsonNode node, String field) {
        var value = string(node, field);
        if (value == null) throw new IllegalStateException("SSLCommerz did not say its " + field);
        return value;
    }
}
