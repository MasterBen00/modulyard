package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.connections.Signatures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Messages from and to customers through the WhatsApp Business Cloud API of Meta, as described at {@code developers.facebook.com/docs/whatsapp/cloud-api}, read in December 2026. */
@Component
class WhatsApp implements Connector {

    private static final String NUMBER = "phoneNumberId", TOKEN = "permanentToken", SECRET = "appSecret", HELLO = "verifyToken", ADDRESS = "https://graph.facebook.com/v23.0/";
    private static final int MOST = 1_000_000, MOST_FILE = 16_000_000, LONGEST = 4_096;
    private final OutsideWeb web;
    private final JsonMapper json;

    WhatsApp(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "whatsapp"; }
    @Override public String title() { return "WhatsApp"; }
    @Override public Kind kind() { return Kind.WHATSAPP; }
    @Override public String about() {
        return "Customers write to your business number on WhatsApp, and it becomes a ticket of the help desk. Your answers go back to WhatsApp. You need a WhatsApp Business account at Meta with a number of its own. "
                + "WhatsApp only lets you answer within 24 hours after the customer wrote last. What you and the customer write passes through Meta.";
    }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting(NUMBER, "Phone number ID, only digits. This is not the phone number", false), new Setting(TOKEN, "Permanent access token", true), new Setting(SECRET, "App secret, to receive messages", true, true),
                new Setting(HELLO, "Verify token, any words you choose. Enter the same words at Meta", true, true));
    }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> settings) { return settings.get(NUMBER).matches("[0-9]{5,30}") ? Map.of() : Map.of(NUMBER, "This has only digits. You find it at Meta, under WhatsApp and then API Setup."); }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        var address = call.settings().get(STAND_IN) == null ? ADDRESS : call.settings().get(STAND_IN) + "/";
        var headers = new LinkedHashMap<>(Map.of("Authorization", "Bearer " + call.settings().get(TOKEN), "Accept", "application/json"));
        var data = call.data();
        return switch (call.operation()) {
            case TEST -> {
                answer(web.look(address + call.settings().get(NUMBER) + "?fields=display_phone_number", headers, MOST), call);
                yield Map.of("status", "ready");
            }
            case "send" -> {
                var text = String.valueOf(data.get("text"));
                headers.put("Content-Type", "application/json");
                var body = new LinkedHashMap<String, Object>(Map.of("messaging_product", "whatsapp", "recipient_type", "individual", "to", String.valueOf(data.get("to")).replaceAll("\\D", ""), "type", "text",
                        "text", Map.of("preview_url", false, "body", text.length() <= LONGEST ? text : text.substring(0, LONGEST - 1) + "…"), "biz_opaque_callback_data", call.reference()));
                var said = answer(web.tell(address + call.settings().get(NUMBER) + "/messages", headers, json.writeValueAsBytes(body), MOST), call);
                yield Map.of("id", said.path("messages").path(0).path("id").asString(""), "status", "accepted");
            }
            case "file" -> {
                var id = String.valueOf(data.get("id"));
                if (!id.matches("[0-9A-Za-z_-]{3,100}")) throw new Refused("This is not a file of WhatsApp.");
                var about = answer(web.look(address + id, headers, MOST), call);
                var where = about.path("url").asString("");
                // The key goes along, so only to Meta.
                if (call.settings().get(STAND_IN) == null && !where.matches("https://([a-z0-9-]+\\.)*(fbsbx|facebook|whatsapp)\\.(com|net)/.*")) throw new Refused("WhatsApp gave an address that is not theirs.");
                var file = web.look(where, headers, MOST_FILE);
                if (!file.good()) throw new Refused("WhatsApp does not have this file any more.");
                yield Map.of("content", Base64.getEncoder().encodeToString(file.body()));
            }
            default -> throw new Refused("WhatsApp cannot do this.");
        };
    }

    private JsonNode answer(OutsideWeb.Reply reply, Call call) throws IOException {
        JsonNode said;
        try {
            said = json.readTree(reply.body());
        } catch (RuntimeException e) {
            if (reply.good()) throw new IOException("WhatsApp gave an answer we do not understand");
            said = json.createObjectNode();
        }
        if (reply.good()) return said;
        var error = said.path("error");
        if (error.path("code").asInt(0) == 190) throw new KeyRefused("WhatsApp does not accept the access token any more. Make a new permanent one at Meta.");
        throw no(error.path("code").asInt(0), error.path("message").asString(""), call.settings());
    }

    private static Refused no(int code, String why, Map<String, String> settings) {
        if (code == 131047) return new Refused("The customer wrote more than 24 hours ago, so WhatsApp does not take this answer. Reach them by phone or email.");
        if (why.isBlank()) return new Refused("WhatsApp said no.");
        return new Refused(why.replace(settings.get(TOKEN), "hidden"));
    }

    // ---- messages

    @Override public boolean listens() { return true; }

    /** Meta asks once whether this address is ours. */
    @Override
    public String greeted(Map<String, String> query, Map<String, String> settings) {
        var ours = settings.get(HELLO);
        var challenge = query.get("hub.challenge");
        return ours != null && "subscribe".equals(query.get("hub.mode")) && challenge != null && challenge.matches("[0-9A-Za-z_-]{1,200}")
                && MessageDigest.isEqual(ours.getBytes(StandardCharsets.UTF_8), String.valueOf(query.get("hub.verify_token")).getBytes(StandardCharsets.UTF_8)) ? challenge : null;
    }

    @Override
    public Message read(Incoming incoming) {
        var secret = incoming.settings().get(SECRET);
        var signature = incoming.headers().get("x-hub-signature-256");
        if (secret == null || signature == null || !signature.startsWith("sha256=") || !Signatures.same(Signatures.hmacSha256(secret, incoming.body()), signature.substring(7))) throw new Refused("Wrong signature");
        var messages = new ArrayList<Map<String, Object>>();
        var failed = new ArrayList<Map<String, Object>>();
        for (var entry : json.readTree(incoming.body()).path("entry")) for (var change : entry.path("changes")) {
            var value = change.path("value");
            // One app at Meta can serve several numbers.
            if (!incoming.settings().get(NUMBER).equals(value.path("metadata").path("phone_number_id").asString(""))) continue;
            var names = new HashMap<String, String>();
            for (var c : value.path("contacts")) names.put(c.path("wa_id").asString(""), c.path("profile").path("name").asString(""));
            for (var m : value.path("messages")) {
                var from = m.path("from").asString("");
                var type = m.path("type").asString("");
                // Somebody put a heart under an answer.
                if (from.isEmpty() || type.equals("reaction")) continue;
                var one = new LinkedHashMap<String, Object>(Map.of("id", m.path("id").asString(""), "from", "+" + from, "name", names.getOrDefault(from, ""), "kind", type));
                var part = m.path(type);
                one.put("text", switch (type) {
                    case "text" -> part.path("body").asString("");
                    case "button" -> part.path("text").asString("");
                    case "interactive" -> part.path("button_reply").path("title").asString(part.path("list_reply").path("title").asString(""));
                    case "location" -> "Place: " + part.path("latitude").asString("") + ", " + part.path("longitude").asString("") + " " + part.path("name").asString("") + " " + part.path("address").asString("");
                    default -> part.path("caption").asString("");
                });
                if (part.path("id").isString()) {
                    one.put("file", part.path("id").asString());
                    one.put("fileType", part.path("mime_type").asString(""));
                    one.put("fileName", part.path("filename").asString(""));
                }
                messages.add(one);
            }
            for (var s : value.path("statuses")) if (s.path("status").asString("").equals("failed")) {
                var error = s.path("errors").path(0);
                failed.add(Map.of("reference", s.path("biz_opaque_callback_data").asString(""), "error", no(error.path("code").asInt(0), error.path("title").asString(""), incoming.settings()).getMessage()));
            }
        }
        try {
            var id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(incoming.body()));
            return new Message(id, "messages", Map.of("messages", messages, "failed", failed), null);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
