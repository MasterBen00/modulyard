package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.internal.access.Secrets;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** The main calendar of a Google account, as described at {@code developers.google.com/workspace/calendar/api/v3/reference/events}. */
@Component
class GoogleCalendar extends OutsideCalendar {

    GoogleCalendar(OutsideWeb web, JsonMapper json) { super(web, json); }

    @Override public String key() { return "google-calendar"; }
    @Override public String title() { return "Google Calendar"; }
    @Override public String about() {
        return "Each person signs in with their own Google account under My account. Then nobody is booked while their Google calendar is busy, and their appointments here appear there. Only times are read and kept, never what an event is about. "
                + "Make an OAuth client for a web application in the Google Cloud console, switch on the Calendar API there, and give it this return address: your app's address and /settings/account.";
    }
    @Override public List<Setting> settings() { return List.of(new Setting(CLIENT, "Client ID, ends with apps.googleusercontent.com", false), new Setting(SECRET, "Client secret", true)); }

    @Override URI signInPage(Map<String, String> s) { return URI.create(s.getOrDefault(STAND_IN, "https://accounts.google.com") + "/o/oauth2/v2/auth"); }
    @Override URI tokens(Map<String, String> s) { return URI.create(s.getOrDefault(STAND_IN, "https://oauth2.googleapis.com") + "/token"); }
    @Override String scopes() { return "https://www.googleapis.com/auth/calendar.events"; }
    // Without these two Google gives no key to renew with when somebody signs in again.
    @Override Map<String, String> more() { return Map.of("access_type", "offline", "prompt", "consent"); }
    @Override String publicPage(Map<String, String> s) { return s.getOrDefault(STAND_IN, "https://accounts.google.com") + "/.well-known/openid-configuration"; }

    private static String events(Call call) { return call.settings().getOrDefault(STAND_IN, "https://www.googleapis.com") + "/calendar/v3/calendars/primary/events"; }

    @Override
    List<Map<String, Object>> busy(Call call) throws IOException {
        var all = list();
        String next = null;
        for (int page = 0; page < PAGES; page++) {
            // Google writes out each time of a repeated event.
            var said = said(web.look(events(call) + "?singleEvents=true&maxResults=250&timeMin=" + encode(call.data().get("from")) + "&timeMax=" + encode(call.data().get("to")) + (next == null ? "" : "&pageToken=" + encode(next)), headers(call), MOST), call);
            var zone = said.path("timeZone").asString(String.valueOf(call.data().get("zone")));
            for (var e : said.path("items")) {
                if (e.path("status").asString("").equals("cancelled") || e.path("transparency").asString("").equals("transparent") || e.path("eventType").asString("").equals("workingLocation")) continue;
                if (e.path("attendees").valueStream().anyMatch(a -> a.path("self").asBoolean(false) && a.path("responseStatus").asString("").equals("declined"))) continue;
                var start = e.path("start");
                var end = e.path("end");
                if (start.hasNonNull("dateTime") && end.hasNonNull("dateTime")) add(all, e.path("id").asString(""), start.get("dateTime").asString(), end.get("dateTime").asString());
                else if (start.hasNonNull("date") && end.hasNonNull("date")) add(all, e.path("id").asString(""), day(start.get("date").asString(), zone), day(end.get("date").asString(), zone));
            }
            next = said.path("nextPageToken").asString(null);
            if (next == null) return all;
        }
        throw new Refused("This calendar has too many events to read.");
    }

    @Override
    String put(Call call) throws IOException {
        var d = call.data();
        // Google lets us choose the number, so writing the same thing twice gives one event.
        var id = d.get("id") != null ? String.valueOf(d.get("id")) : java.util.HexFormat.of().formatHex(Secrets.hash(call.reference())).substring(0, 40);
        var body = new LinkedHashMap<String, Object>(Map.of("id", id, "status", "confirmed", "summary", d.get("title"), "start", Map.of("dateTime", d.get("from")), "end", Map.of("dateTime", d.get("to")),
                "extendedProperties", Map.of("private", Map.of("modulyard", call.reference()))));
        if (d.get("link") != null) body.put("description", d.get("link"));
        var changed = write("PUT", events(call) + "/" + encode(id), call, body);
        if (changed.code() == 404 || changed.code() == 410) changed = write("POST", events(call), call, body);
        return said(changed, call).path("id").asString(id);
    }

    @Override
    void remove(Call call) throws IOException {
        var gone = write("DELETE", events(call) + "/" + encode(call.data().get("id")), call, null);
        if (gone.code() != 404 && gone.code() != 410) said(gone, call);
    }

    private static String encode(Object value) { return URLEncoder.encode(String.valueOf(value), StandardCharsets.UTF_8); }
}
