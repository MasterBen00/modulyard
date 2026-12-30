package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.connections.Signatures;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Prices, labels and tracking of many couriers through EasyPost, as described at {@code docs.easypost.com/docs}, read in December 2026. */
@Component
class EasyPost implements Connector {

    private static final String KEY = "apiKey", SECRET = "webhookSecret", SIGNED = "hmac-sha256-hex=";
    private static final int MOST = 2_000_000, MOST_LABEL = 5_000_000;
    private static final BigDecimal OUNCES = new BigDecimal("35.27396195"), CM = new BigDecimal("2.54");
    /** Where we send from: our setting and their name for it. */
    private static final Map<String, String> FROM = new LinkedHashMap<>();
    static {
        FROM.put("fromName", "company");
        FROM.put("fromStreet", "street1");
        FROM.put("fromTown", "city");
        FROM.put("fromRegion", "state");
        FROM.put("fromPostcode", "zip");
        FROM.put("fromCountry", "country");
        FROM.put("fromPhone", "phone");
    }

    private final OutsideWeb web;
    private final JsonMapper json;

    EasyPost(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "easypost"; }
    @Override public String title() { return "EasyPost"; }
    @Override public Kind kind() { return Kind.COURIER; }
    @Override public String about() {
        return "Compares the prices of many couriers, buys the label and follows the parcel. The name, address, phone and email of the person who gets the parcel are sent to EasyPost, and EasyPost charges you for each label.";
    }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting(KEY, "API key", true), new Setting(SECRET, "Webhook secret, to hear by itself how a parcel is doing", true, true),
                new Setting("fromName", "You send from: name", false), new Setting("fromStreet", "Street and number", false), new Setting("fromTown", "Town", false), new Setting("fromRegion", "State or region", false, true),
                new Setting("fromPostcode", "Postcode", false, true), new Setting("fromCountry", "Country, in two letters such as US", false), new Setting("fromPhone", "Phone", false));
    }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> settings) {
        return String.valueOf(settings.get("fromCountry")).matches("[A-Za-z]{2}") ? Map.of() : Map.of("fromCountry", "Enter two letters, such as US or GB.");
    }

    @Override
    public String wrongKeys(Map<String, String> settings, boolean live) {
        var key = String.valueOf(settings.get(KEY));
        return key.startsWith("EZAK") && !live ? "This is a production key. Use the test key, or say that these are live keys." : key.startsWith("EZTK") && live ? "This is a test key. Live mode needs the production key." : null;
    }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        return switch (call.operation()) {
            case TEST -> {
                look(call, "/v2/shipments?page_size=1");
                yield Map.of("status", "ready");
            }
            case "rates" -> rates(call);
            case "book" -> book(call);
            case "look" -> {
                var tracker = look(call, shipment(call)).path("tracker");
                yield Map.of("state", state(tracker), "text", words(tracker));
            }
            case "cancel" -> {
                tell(call, shipment(call) + "/refund", Map.of());
                yield Map.of("status", "asked");
            }
            default -> throw new Refused("EasyPost cannot do this.");
        };
    }

    /** Making a shipment costs nothing. Only buying one of its rates does. */
    private Map<String, Object> rates(Call call) throws IOException {
        var data = call.data();
        var from = new LinkedHashMap<String, Object>();
        FROM.forEach((ours, theirs) -> { if (filled(call.settings().get(ours))) from.put(theirs, call.settings().get(ours)); });
        var to = new LinkedHashMap<String, Object>();
        if (data.get("to") instanceof Map<?, ?> given) {
            for (var one : Map.of("name", "name", "street", "street1", "street2", "street2", "town", "city", "region", "state", "postcode", "zip", "country", "country", "phone", "phone", "email", "email").entrySet())
                if (filled(given.get(one.getKey()))) to.put(one.getValue(), given.get(one.getKey()));
        }
        var parcel = new LinkedHashMap<String, Object>(Map.of("weight", number(data.get("weight"), "weight").multiply(OUNCES).setScale(1, RoundingMode.UP)));
        for (var side : List.of("length", "width", "height")) if (filled(data.get(side))) parcel.put(side, number(data.get(side), side).divide(CM, 1, RoundingMode.UP));
        var said = tell(call, "/v2/shipments", Map.of("shipment", Map.of("reference", call.reference(), "to_address", to, "from_address", from, "parcel", parcel)));
        var rates = new ArrayList<Map<String, Object>>();
        for (var r : said.path("rates")) {
            var one = new LinkedHashMap<String, Object>(Map.of("id", r.path("id").asString(""), "courier", r.path("carrier").asString(""), "service", r.path("service").asString(""), "price", r.path("rate").asString("0"), "currency", r.path("currency").asString("USD")));
            var days = r.path("delivery_days");
            if (days.isNumber()) one.put("days", days.asInt());
            rates.add(one);
        }
        // Why a courier gave no price, such as a parcel that is too heavy for it.
        var notes = new ArrayList<String>();
        for (var m : said.path("messages")) if (!m.path("message").asString("").isBlank()) notes.add((m.path("carrier").asString("") + ": " + m.path("message").asString("")).strip());
        return Map.of("shipment", said.path("id").asString(""), "rates", rates, "notes", notes.stream().distinct().limit(10).toList());
    }

    /** A shipment can be bought once. When this is a repeat, the label that was bought before is given. */
    private Map<String, Object> book(Call call) throws IOException {
        var at = shipment(call);
        var said = look(call, at);
        if (!bought(said)) said = tell(call, at + "/buy", Map.of("rate", Map.of("id", String.valueOf(call.data().get("rate")))));
        if (!bought(said)) throw new IOException("EasyPost gave no label yet");
        var rate = said.path("selected_rate");
        var answer = new LinkedHashMap<String, Object>(Map.of("shipment", said.path("id").asString(""), "number", said.path("tracking_code").asString(""), "courier", rate.path("carrier").asString(""), "service", rate.path("service").asString(""),
                "price", rate.path("rate").asString("0"), "currency", rate.path("currency").asString("USD")));
        var link = said.path("tracker").path("public_url").asString("");
        if (link.startsWith("https://")) answer.put("link", link);
        var label = label(call, said.path("postage_label").path("label_url").asString(""));
        if (label != null) answer.put("label", Base64.getEncoder().encodeToString(label));
        return answer;
    }

    private static boolean bought(JsonNode shipment) { return !shipment.path("tracking_code").asString("").isBlank(); }

    /** The label is paid at this moment, so a file that cannot be fetched must not look like a refusal. */
    private byte[] label(Call call, String address) throws IOException {
        if (address.isBlank()) return null;
        var here = call.settings().get(STAND_IN);
        try {
            return web.get(here == null ? address : here + URI.create(address).getRawPath(), Map.of(), MOST_LABEL).body();
        } catch (Refused | IllegalArgumentException e) {
            return null;
        }
    }

    // ---- messages

    @Override public boolean listens() { return true; }

    @Override
    public Message read(Incoming incoming) {
        var secret = incoming.settings().get(SECRET);
        var signature = String.valueOf(incoming.headers().get("x-hmac-signature"));
        if (!filled(secret) || !signature.startsWith(SIGNED) || !Signatures.same(Signatures.hmacSha256(Normalizer.normalize(secret, Normalizer.Form.NFKD), incoming.body()), signature.substring(SIGNED.length()))) throw new Refused("Wrong signature");
        var said = json.readTree(new String(incoming.body(), StandardCharsets.UTF_8));
        var tracker = said.path("result");
        var id = said.path("id").asString("");
        if (!said.path("description").asString("").startsWith("tracker.") || tracker.path("shipment_id").asString("").isBlank()) return new Message(id, "other", Map.of(), null);
        return new Message(id, "parcel", Map.of("shipment", tracker.path("shipment_id").asString(""), "state", state(tracker), "text", words(tracker)), null);
    }

    private static String state(JsonNode tracker) {
        return switch (tracker.path("status").asString("")) {
            case "in_transit", "out_for_delivery", "available_for_pickup" -> "ON_WAY";
            case "delivered" -> "DONE";
            case "return_to_sender", "failure", "cancelled", "error" -> "PROBLEM";
            default -> "WAITING";
        };
    }

    private static String words(JsonNode tracker) {
        return switch (tracker.path("status").asString("")) {
            case "pre_transit" -> "The courier waits for the parcel";
            case "in_transit" -> "On its way";
            case "out_for_delivery" -> "Out for delivery";
            case "available_for_pickup" -> "Waits for the customer at a pickup point";
            case "delivered" -> "Delivered";
            case "return_to_sender" -> "On its way back to you";
            case "failure" -> "The courier could not deliver it";
            case "cancelled" -> "The label was cancelled";
            case "error" -> "The courier has a problem with this parcel";
            default -> "Nothing is known yet";
        };
    }

    // ---- talking

    private String shipment(Call call) {
        var id = String.valueOf(call.data().get("shipment"));
        if (!id.matches("shp_[0-9A-Za-z]{1,80}")) throw new Refused("EasyPost does not know this parcel.");
        return "/v2/shipments/" + id;
    }

    private JsonNode look(Call call, String path) throws IOException { return answer(web.look(address(call, path), headers(call), MOST), call); }
    private JsonNode tell(Call call, String path, Map<String, Object> body) throws IOException { return answer(web.tell(address(call, path), headers(call), json.writeValueAsBytes(body), MOST), call); }
    private static String address(Call call, String path) { return call.settings().getOrDefault(STAND_IN, "https://api.easypost.com") + path; }

    private static Map<String, String> headers(Call call) {
        return Map.of("Authorization", "Basic " + Base64.getEncoder().encodeToString((call.settings().get(KEY) + ":").getBytes(StandardCharsets.UTF_8)), "Content-Type", "application/json", "Accept", "application/json");
    }

    private JsonNode answer(OutsideWeb.Reply reply, Call call) throws IOException {
        JsonNode said;
        try {
            said = json.readTree(reply.body());
        } catch (RuntimeException e) {
            if (reply.good()) throw new IOException("EasyPost gave an answer we do not understand");
            said = json.createObjectNode();
        }
        if (reply.good()) return said;
        var error = said.path("error");
        var why = new StringBuilder(error.path("message").isString() ? error.path("message").asString("") : "");
        for (var one : error.path("errors")) {
            var more = one.isString() ? one.asString("") : one.path("message").asString("");
            if (!more.isBlank() && why.indexOf(more) < 0) why.append(why.isEmpty() || why.toString().endsWith(".") ? " " : ". ").append(more);
        }
        throw new Refused(why.toString().isBlank() ? "EasyPost said no (" + reply.code() + ")." : why.toString().strip().replace(call.settings().get(KEY), "hidden"));
    }

    private static boolean filled(Object value) { return value != null && !String.valueOf(value).isBlank(); }

    private static BigDecimal number(Object value, String what) {
        try {
            var n = new BigDecimal(String.valueOf(value));
            if (n.signum() > 0) return n;
        } catch (NumberFormatException e) {
            // Said below.
        }
        throw new Refused("Enter the " + what + " of the parcel.");
    }
}
