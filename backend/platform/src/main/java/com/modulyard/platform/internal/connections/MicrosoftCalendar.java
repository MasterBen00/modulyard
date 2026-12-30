package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.OutsideWeb;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** The main calendar of a Microsoft 365 or Outlook account through Microsoft Graph, as described at {@code learn.microsoft.com/graph/api/resources/calendar}. */
@Component
class MicrosoftCalendar extends OutsideCalendar {

    private static final String TENANT = "tenant";
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");

    MicrosoftCalendar(OutsideWeb web, JsonMapper json) { super(web, json); }

    @Override public String key() { return "microsoft-calendar"; }
    @Override public String title() { return "Microsoft 365 calendar"; }
    @Override public String about() {
        return "Each person signs in with their own Microsoft account under My account. Then nobody is booked while their Outlook calendar is busy, and their appointments here appear there. Only times are read and kept, never what an event is about. "
                + "Register an app in Microsoft Entra, give it the permission Calendars.ReadWrite, and add this return address: your app's address and /settings/account.";
    }
    @Override public List<Setting> settings() {
        return List.of(new Setting(CLIENT, "Application (client) ID", false), new Setting(SECRET, "Client secret", true), new Setting(TENANT, "Directory (tenant) ID, empty for accounts of any organization", false, true));
    }
    @Override public Map<String, String> wrongSettings(Map<String, String> settings) {
        return settings.getOrDefault(TENANT, "common").matches("[A-Za-z0-9.-]{1,100}") ? Map.of() : Map.of(TENANT, "This has only letters, numbers, dots and dashes.");
    }

    private static String door(Map<String, String> s) { return s.getOrDefault(STAND_IN, "https://login.microsoftonline.com") + "/" + s.getOrDefault(TENANT, "common"); }
    @Override URI signInPage(Map<String, String> s) { return URI.create(door(s) + "/oauth2/v2.0/authorize"); }
    @Override URI tokens(Map<String, String> s) { return URI.create(door(s) + "/oauth2/v2.0/token"); }
    @Override String scopes() { return "offline_access https://graph.microsoft.com/Calendars.ReadWrite"; }
    @Override Map<String, String> more() { return Map.of("prompt", "select_account"); }
    @Override String publicPage(Map<String, String> s) { return door(s) + "/v2.0/.well-known/openid-configuration"; }

    private static String me(Call call) { return call.settings().getOrDefault(STAND_IN, "https://graph.microsoft.com") + "/v1.0/me"; }

    @Override
    List<Map<String, Object>> busy(Call call) throws IOException {
        var all = list();
        var zone = String.valueOf(call.data().get("zone"));
        var address = me(call) + "/calendarView?$top=250&$select=id,start,end,isAllDay,isCancelled,showAs,responseStatus&startDateTime=" + encode(utc(call.data().get("from")) + "Z") + "&endDateTime=" + encode(utc(call.data().get("to")) + "Z");
        for (int page = 0; page < PAGES; page++) {
            var said = said(web.look(address.replace("$", "%24"), headers(call, "Prefer", "outlook.timezone=\"UTC\", IdType=\"ImmutableId\""), MOST), call);
            for (var e : said.path("value")) {
                var shown = e.path("showAs").asString("busy");
                if (e.path("isCancelled").asBoolean(false) || shown.equals("free") || shown.equals("workingElsewhere") || e.path("responseStatus").path("response").asString("").equals("declined")) continue;
                String from = e.path("start").path("dateTime").asString(""), to = e.path("end").path("dateTime").asString("");
                if (from.isEmpty() || to.isEmpty()) continue;
                boolean day = e.path("isAllDay").asBoolean(false);
                add(all, e.path("id").asString(""), day ? day(from, zone) : from + "Z", day ? day(to, zone) : to + "Z");
            }
            address = said.path("@odata.nextLink").asString(null);
            if (address == null) return all;
            // The key goes along, so only to where we were already.
            if (!address.startsWith(me(call) + "/")) throw new Refused("Microsoft sent us to an address we do not know.");
        }
        throw new Refused("This calendar has too many events to read.");
    }

    @Override
    String put(Call call) throws IOException {
        var d = call.data();
        var body = new LinkedHashMap<String, Object>(Map.of("subject", d.get("title"), "showAs", "busy", "start", Map.of("dateTime", utc(d.get("from")), "timeZone", "UTC"), "end", Map.of("dateTime", utc(d.get("to")), "timeZone", "UTC")));
        if (d.get("link") != null) body.put("body", Map.of("contentType", "text", "content", d.get("link")));
        String[] prefer = {"Prefer", "IdType=\"ImmutableId\""};
        if (d.get("id") != null) {
            var changed = write("PATCH", me(call) + "/events/" + encode(d.get("id")), call, body, prefer);
            if (changed.code() != 404) return said(changed, call).path("id").asString(String.valueOf(d.get("id")));
        }
        // Microsoft makes one event of two requests with the same number. An event that the person removed needs a new one.
        body.put("transactionId", call.reference() + (d.get("id") == null ? "" : " " + Integer.toHexString(d.get("id").hashCode())));
        var id = said(write("POST", me(call) + "/events", call, body, prefer), call).path("id").asString("");
        if (id.isEmpty()) throw new IOException("Microsoft gave no number for the event");
        return id;
    }

    @Override
    void remove(Call call) throws IOException {
        var gone = write("DELETE", me(call) + "/events/" + encode(call.data().get("id")), call, null, "Prefer", "IdType=\"ImmutableId\"");
        if (gone.code() != 404) said(gone, call);
    }

    private static String utc(Object moment) { return OffsetDateTime.parse(String.valueOf(moment)).withOffsetSameInstant(ZoneOffset.UTC).format(LOCAL); }
    private static String encode(Object value) { return URLEncoder.encode(String.valueOf(value), StandardCharsets.UTF_8).replace("+", "%20"); }
}
