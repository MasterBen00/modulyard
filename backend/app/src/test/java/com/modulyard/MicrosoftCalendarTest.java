package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MicrosoftCalendarTest extends ConnectorKit {

    @Override protected String connector() { return "microsoft-calendar"; }
    @Override protected Map<String, String> settings() { return Map.of("clientId", "11111111-2222-3333-4444-555555555555", "clientSecret", "made-up-secret"); }
    @Override protected String operation() { return "put"; }
    @Override protected Map<String, Object> data() { return Map.of("title", "Lesson", "from", "2027-02-01T09:00+06:00", "to", "2027-02-01T10:00+06:00", "link", "https://app.example/r/1"); }
    @Override protected String answer() { return "{\"id\":\"AAMk=\"}"; }

    @Test
    void onlyTimesThatReallyTakeThePersonCount() throws Exception {
        answersAt("/v1.0/me/calendarView?", """
                {"value":[
                 {"id":"a","showAs":"busy","isAllDay":false,"start":{"dateTime":"2027-02-01T10:00:00.0000000","timeZone":"UTC"},"end":{"dateTime":"2027-02-01T11:00:00.0000000","timeZone":"UTC"}},
                 {"id":"b","showAs":"free","start":{"dateTime":"2027-02-01T10:00:00.0000000"},"end":{"dateTime":"2027-02-01T11:00:00.0000000"}},
                 {"id":"c","showAs":"busy","isCancelled":true,"start":{"dateTime":"2027-02-01T10:00:00.0000000"},"end":{"dateTime":"2027-02-01T11:00:00.0000000"}},
                 {"id":"d","showAs":"oof","isAllDay":true,"start":{"dateTime":"2027-02-10T00:00:00.0000000"},"end":{"dateTime":"2027-02-11T00:00:00.0000000"}}]}""");
        var said = ask("busy", Map.of("from", "2027-02-01T00:00Z", "to", "2027-05-01T00:00Z", "zone", "Asia/Dhaka"), "look");
        assertThat(said.get("events")).isEqualTo(List.of(Map.of("id", "a", "from", "2027-02-01T10:00:00.0000000Z", "to", "2027-02-01T11:00:00.0000000Z"), Map.of("id", "d", "from", "2027-02-10T00:00+06:00", "to", "2027-02-11T00:00+06:00")));
        assertThat(asked.getFirst().headers().get("prefer")).contains("outlook.timezone=\"UTC\"");
    }

    @Test
    void theNextPageMustBeAtMicrosoft() {
        answersAt("/v1.0/me/calendarView?", "{\"value\":[],\"@odata.nextLink\":\"https://somewhere.example/steal\"}");
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> ask("busy", Map.of("from", "2027-02-01T00:00Z", "to", "2027-05-01T00:00Z", "zone", "UTC"), "look"))).hasMessageContaining("address we do not know");
        assertThat(asked).hasSize(1);
    }

    @Test
    void timesAreWrittenInOneZoneAndAChangeGoesToTheSameEvent() throws Exception {
        assertThat(ask("put", data(), "booking 1")).containsEntry("id", "AAMk=");
        assertThat(asked.getFirst().method()).isEqualTo("POST");
        assertThat(asked.getFirst().body()).contains("2027-02-01T03:00:00", "\"transactionId\":\"booking 1\"");
        var again = new java.util.HashMap<>(data());
        again.put("id", "AAMk=");
        ask("put", again, "booking 1");
        assertThat(asked.getLast().method()).isEqualTo("PATCH");
        assertThat(asked.getLast().path()).isEqualTo("/v1.0/me/events/AAMk%3D");
    }

    @Test
    void aCompanyCanKeepItToItsOwnAccounts() {
        var own = Map.of("clientId", "c", "clientSecret", "s", "tenant", "contoso.example");
        assertThat(it().signIn().start(own, true, "s", "c", URI.create("https://app.example/settings/account")).toString()).startsWith("https://login.microsoftonline.com/contoso.example/oauth2/v2.0/authorize?");
        assertThat(it().wrongSettings(Map.of("clientId", "c", "clientSecret", "s", "tenant", "a/../b"))).containsKey("tenant");
    }
}
