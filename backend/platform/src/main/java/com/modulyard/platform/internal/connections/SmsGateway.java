package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Text messages through any service that takes them at a web address. Most local services do, and their guide shows what to send. */
@Component
class SmsGateway implements Connector {

    private static final String ADDRESS = "address", BODY = "body", KEY = "key", FAILED = "failedWords";
    private static final Pattern PLACE = Pattern.compile("\\{(to|digits|text|reference|key)}");
    private static final int MOST = 500_000;
    private final OutsideWeb web;
    private final JsonMapper json;

    SmsGateway(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "sms-gateway"; }
    @Override public String title() { return "Another SMS service"; }
    @Override public Kind kind() { return Kind.SMS; }
    @Override public String about() {
        return "For any service that takes text messages at a web address. Their guide shows an address and what to send there. Copy that, and write {to} for the number with +, {digits} for the number without +, {text} for the message, {key} for your key and {reference} for our own number of the message. "
                + "The number of the person and the words of the message are sent to that service.";
    }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting(ADDRESS, "Web address, starts with https://", false), new Setting(BODY, "What to send, such as api_key={key}&number={digits}&message={text}", false), new Setting(KEY, "Your key. Without {key} above it is sent as the Authorization header", true),
                new Setting(FAILED, "Words in the answer that mean it did not work, with commas between them", false, true));
    }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> settings) {
        var wrong = new LinkedHashMap<String, String>();
        if (!settings.get(ADDRESS).matches("https://\\S+")) wrong.put(ADDRESS, "This starts with https://.");
        else if (settings.get(ADDRESS).contains("{")) wrong.put(ADDRESS, "Put these in what to send, not in the address, as addresses are kept in many logs.");
        var body = settings.get(BODY);
        if (!body.contains("{text}") || !body.contains("{to}") && !body.contains("{digits}")) wrong.put(BODY, "Write {text} where the message goes, and {to} or {digits} where the number goes.");
        else if (body.strip().startsWith("{\"") || body.strip().startsWith("[")) try {
            json.readTree(filled(body, Map.of("to", "1", "digits", "1", "text", "1", "reference", "1", "key", "1"), true));
        } catch (RuntimeException e) {
            wrong.put(BODY, "This is not complete JSON. Copy it again from the guide of the service.");
        }
        return wrong;
    }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        var settings = call.settings();
        var address = settings.getOrDefault(STAND_IN, settings.get(ADDRESS));
        var body = settings.get(BODY).strip();
        boolean asJson = body.startsWith("{\"") || body.startsWith("[");
        var headers = new LinkedHashMap<String, String>();
        if (!body.contains("{key}")) headers.put("Authorization", settings.get(KEY));
        if (call.operation().equals(TEST)) {
            // Only looks whether somebody answers there. Many services say no to a question without a message, and that is fine.
            web.look(address, headers, MOST);
            return Map.of("status", "ready");
        }
        if (!call.operation().equals("send")) throw new Refused("This service cannot do this.");
        headers.put("Content-Type", asJson ? "application/json" : "application/x-www-form-urlencoded");
        headers.put("Idempotency-Key", call.reference());
        var to = String.valueOf(call.data().get("to"));
        var sent = filled(body, Map.of("to", to, "digits", to.replaceAll("\\D", ""), "text", String.valueOf(call.data().get("text")), "reference", call.reference(), "key", settings.get(KEY)), asJson);
        var reply = web.tell(address, headers, sent.getBytes(StandardCharsets.UTF_8), MOST);
        var said = new String(reply.body(), StandardCharsets.UTF_8).replaceAll("[\\s\\p{Cntrl}]+", " ").strip().replace(settings.get(KEY), "hidden");
        var shown = said.length() > 300 ? said.substring(0, 300) : said;
        if (!reply.good()) throw new Refused("The service said no (" + reply.code() + "). " + shown);
        if (settings.get(FAILED) != null) for (var word : settings.get(FAILED).split(","))
            if (!word.isBlank() && said.toLowerCase(Locale.ROOT).contains(word.strip().toLowerCase(Locale.ROOT))) throw new Refused("The service said: " + shown);
        return Map.of("id", call.reference(), "status", "accepted", "answer", shown);
    }

    /** In one go, so that braces inside a message are left as they are. */
    private String filled(String body, Map<String, String> values, boolean asJson) {
        return PLACE.matcher(body).replaceAll(m -> {
            var value = values.get(m.group(1));
            if (!asJson) return java.util.regex.Matcher.quoteReplacement(URLEncoder.encode(value, StandardCharsets.UTF_8));
            var quoted = json.writeValueAsString(value);
            return java.util.regex.Matcher.quoteReplacement(quoted.substring(1, quoted.length() - 1));
        });
    }
}
