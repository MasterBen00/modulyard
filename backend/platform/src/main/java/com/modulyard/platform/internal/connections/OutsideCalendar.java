package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OAuth;
import com.modulyard.platform.connections.OutsideWeb;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the calendars of Google and Microsoft have in common.
 *
 * <p>Operations: "busy" with "from", "to" and "zone" gives "events", each with "id", "from" and "to". "put" with "title", "from", "to",
 * "link" and maybe "id" writes one event and gives its "id". "remove" takes an "id" away.
 */
abstract class OutsideCalendar implements Connector {

    static final String CLIENT = "clientId", SECRET = "clientSecret";
    static final int MOST = 5_000_000, PAGES = 40;
    private static final String JSON_TYPE = "application/json";
    final OutsideWeb web;
    final JsonMapper json;

    OutsideCalendar(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public Kind kind() { return Kind.CALENDAR; }
    @Override public boolean personal() { return true; }

    abstract URI signInPage(Map<String, String> settings);
    abstract URI tokens(Map<String, String> settings);
    abstract String scopes();
    abstract Map<String, String> more();
    /** A public page that says whether the service is there. */
    abstract String publicPage(Map<String, String> settings);

    abstract List<Map<String, Object>> busy(Call call) throws IOException;
    abstract String put(Call call) throws IOException;
    abstract void remove(Call call) throws IOException;

    @Override
    public SignIn signIn() {
        Function<Map<String, String>, OAuth> oauth = s -> new OAuth(signInPage(s), tokens(s), scopes(), more());
        return new SignIn() {
            @Override public URI start(Map<String, String> s, boolean live, String state, String challenge, URI back) { return oauth.apply(s).start(s, live, state, challenge, back); }
            @Override public Tokens finish(Map<String, String> s, boolean live, String code, String verifier, URI back) throws Exception { return oauth.apply(s).finish(s, live, code, verifier, back); }
            @Override public Tokens renew(Map<String, String> s, boolean live, String renewal) throws Exception { return oauth.apply(s).renew(s, live, renewal); }
        };
    }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        switch (call.operation()) {
            case TEST -> {
                said(web.look(publicPage(call.settings()), Map.of("Accept", JSON_TYPE), MOST), call);
                return Map.of("status", "ready");
            }
            case "busy" -> { return Map.of("events", busy(call)); }
            case "put" -> { return Map.of("id", put(call)); }
            case "remove" -> {
                remove(call);
                return Map.of();
            }
            default -> throw new Refused(title() + " cannot do this.");
        }
    }

    Map<String, String> headers(Call call, String... more) {
        var all = new LinkedHashMap<String, String>();
        all.put("Authorization", "Bearer " + call.settings().getOrDefault(ACCESS, ""));
        all.put("Accept", JSON_TYPE);
        for (int i = 0; i < more.length; i += 2) all.put(more[i], more[i + 1]);
        return all;
    }

    OutsideWeb.Reply write(String method, String address, Call call, Map<String, Object> body, String... more) throws IOException {
        var headers = headers(call, more);
        if (body != null) headers.put("Content-Type", JSON_TYPE);
        return web.ask(method, address, headers, body == null ? new byte[0] : json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8), MOST);
    }

    JsonNode said(OutsideWeb.Reply reply, Call call) throws IOException {
        JsonNode said;
        try {
            said = reply.body().length == 0 ? json.createObjectNode() : json.readTree(reply.body());
        } catch (RuntimeException e) {
            if (reply.good()) throw new IOException(title() + " gave an answer we do not understand");
            said = json.createObjectNode();
        }
        if (reply.good()) return said;
        var why = said.path("error").path("message").asString("");
        throw new Refused(why.isBlank() ? title() + " said no (" + reply.code() + ")." : clean(why, call));
    }

    private static String clean(String text, Call call) {
        for (var key : List.of(SECRET, ACCESS)) if (!call.settings().getOrDefault(key, "").isEmpty()) text = text.replace(call.settings().get(key), "hidden");
        return text;
    }

    static List<Map<String, Object>> list() { return new ArrayList<>(); }

    /** A whole day is the day where the person is, not in London. */
    static void add(List<Map<String, Object>> all, String id, String from, String to) {
        if (OffsetDateTime.parse(to).isAfter(OffsetDateTime.parse(from))) all.add(Map.of("id", id, "from", from, "to", to));
    }
    static String day(String date, String zone) { return LocalDate.parse(date.substring(0, 10)).atStartOfDay(ZoneId.of(zone)).toOffsetDateTime().toString(); }
}
