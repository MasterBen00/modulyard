package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GoogleCalendarTest extends ConnectorKit {

    @Override protected String connector() { return "google-calendar"; }
    @Override protected Map<String, String> settings() { return Map.of("clientId", "123.apps.googleusercontent.com", "clientSecret", "made-up-secret"); }
    @Override protected String operation() { return "put"; }
    @Override protected Map<String, Object> data() { return Map.of("title", "Lesson", "from", "2027-02-01T09:00Z", "to", "2027-02-01T10:00Z", "link", "https://app.example/r/1"); }
    @Override protected String answer() { return "{\"id\":\"abc\"}"; }

    @Test
    void onlyTimesThatReallyTakeThePersonCount() throws Exception {
        answersAt("/calendar/v3/calendars/primary/events?singleEvents=true&maxResults=250&timeMin=2027-02-01T00%3A00Z&timeMax=2027-05-01T00%3A00Z&pageToken=two", """
                {"timeZone":"Europe/Paris","items":[{"id":"e","status":"confirmed","start":{"date":"2027-02-10"},"end":{"date":"2027-02-12"}}]}""");
        answersAt("/calendar/v3/calendars/primary/events?", """
                {"timeZone":"Europe/Paris","nextPageToken":"two","items":[
                 {"id":"a","status":"confirmed","start":{"dateTime":"2027-02-01T10:00:00+01:00"},"end":{"dateTime":"2027-02-01T11:00:00+01:00"}},
                 {"id":"b","status":"cancelled"},
                 {"id":"c","status":"confirmed","transparency":"transparent","start":{"dateTime":"2027-02-01T10:00:00Z"},"end":{"dateTime":"2027-02-01T11:00:00Z"}},
                 {"id":"d","status":"confirmed","attendees":[{"self":true,"responseStatus":"declined"}],"start":{"dateTime":"2027-02-01T10:00:00Z"},"end":{"dateTime":"2027-02-01T11:00:00Z"}}]}""");
        var said = ask("busy", Map.of("from", "2027-02-01T00:00Z", "to", "2027-05-01T00:00Z", "zone", "Asia/Dhaka"), "look");
        assertThat(said.get("events")).isEqualTo(List.of(Map.of("id", "a", "from", "2027-02-01T10:00:00+01:00", "to", "2027-02-01T11:00:00+01:00"), Map.of("id", "e", "from", "2027-02-10T00:00+01:00", "to", "2027-02-12T00:00+01:00")));
    }

    @Test
    void theSameWorkGivesTheSameEvent() throws Exception {
        ask("put", data(), "booking 1");
        ask("put", data(), "booking 1");
        assertThat(asked).hasSize(2).allMatch(a -> a.method().equals("PUT"));
        assertThat(asked.get(0).path()).isEqualTo(asked.get(1).path()).matches("/calendar/v3/calendars/primary/events/[0-9a-f]{40}");
        ask("remove", Map.of("id", "abc"), "gone");
        assertThat(asked.getLast().method()).isEqualTo("DELETE");
        assertThat(asked.getLast().path()).endsWith("/events/abc");
    }

    @Test
    void peopleSignInThemselvesAndTheSecretStaysOutOfTheAddress() {
        assertThat(it().personal()).isTrue();
        var page = it().signIn().start(settings(), true, "state-1", "challenge-1", URI.create("https://app.example/settings/account")).toString();
        assertThat(page).startsWith("https://accounts.google.com/o/oauth2/v2/auth?").contains("access_type=offline", "code_challenge=challenge-1", "calendar.events").doesNotContain("made-up-secret");
    }
}
