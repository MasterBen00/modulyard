package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Text messages through Twilio, as described at {@code twilio.com/docs/messaging/api/message-resource}, read in December 2026. */
@Component
class Twilio implements Connector {

    private static final String ACCOUNT = "accountSid", TOKEN = "authToken", FROM = "from";
    private static final int MOST = 500_000;
    private final OutsideWeb web;
    private final JsonMapper json;

    Twilio(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "twilio"; }
    @Override public String title() { return "Twilio"; }
    @Override public Kind kind() { return Kind.SMS; }
    @Override public String about() {
        return "Sends text messages to phones in most countries. The number of the person and the words of the message are sent to Twilio, and Twilio charges you for each message. When Twilio does not answer in time a message is tried again, so in rare cases somebody gets it twice.";
    }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting(ACCOUNT, "Account SID, starts with AC", false), new Setting(TOKEN, "Auth token", true), new Setting(FROM, "Your Twilio number, such as +15551234567, or the messaging service that starts with MG", false));
    }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> settings) {
        var wrong = new LinkedHashMap<String, String>();
        if (!settings.get(ACCOUNT).matches("AC[0-9a-fA-F]{32}")) wrong.put(ACCOUNT, "This is AC and then 32 letters and numbers.");
        if (!settings.get(FROM).matches("\\+[1-9][0-9]{6,14}|MG[0-9a-fA-F]{32}|[A-Za-z0-9 ]{1,11}")) wrong.put(FROM, "Enter a number that starts with +, a messaging service that starts with MG, or a sender name of at most 11 letters.");
        return wrong;
    }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        var account = call.settings().getOrDefault(STAND_IN, "https://api.twilio.com") + "/2010-04-01/Accounts/" + call.settings().get(ACCOUNT);
        var headers = new LinkedHashMap<>(Map.of("Authorization", "Basic " + Base64.getEncoder().encodeToString((call.settings().get(ACCOUNT) + ":" + call.settings().get(TOKEN)).getBytes(StandardCharsets.UTF_8)), "Accept", "application/json"));
        if (call.operation().equals(TEST)) {
            answer(web.look(account + ".json", headers, MOST), call);
            return Map.of("status", "ready");
        }
        if (!call.operation().equals("send")) throw new Refused("Twilio cannot do this.");
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        var from = call.settings().get(FROM);
        var body = "To=" + encode(call.data().get("to")) + (from.startsWith("MG") && from.length() == 34 ? "&MessagingServiceSid=" : "&From=") + encode(from) + "&Body=" + encode(call.data().get("text"));
        var said = answer(web.tell(account + "/Messages.json", headers, body.getBytes(StandardCharsets.UTF_8), MOST), call);
        return Map.of("id", said.path("sid").asString(""), "status", said.path("status").asString(""));
    }

    private JsonNode answer(OutsideWeb.Reply reply, Call call) throws IOException {
        JsonNode said;
        try {
            said = json.readTree(reply.body());
        } catch (RuntimeException e) {
            if (reply.good()) throw new IOException("Twilio gave an answer we do not understand");
            said = json.createObjectNode();
        }
        if (reply.good()) return said;
        var why = said.path("message").asString("");
        throw new Refused(why.isBlank() ? "Twilio said no (" + reply.code() + ")." : why.replace(call.settings().get(TOKEN), "hidden"));
    }

    private static String encode(Object value) { return URLEncoder.encode(String.valueOf(value), StandardCharsets.UTF_8); }
}
