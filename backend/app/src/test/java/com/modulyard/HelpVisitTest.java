package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Going to a customer: planned in the office, worked through on a phone that may be offline for hours. */
class HelpVisitTest extends IntegrationTest {

    private static final String VISIT = "helpdesk.visit", API = "/api/m/helpdesk/visits/";
    private static final String DOT = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

    private static Map<String, Object> work(String state, JsonNode visit, boolean done, Object... more) {
        var w = new HashMap<String, Object>(Map.of("state", state, "at", OffsetDateTime.now().minusHours(1).toString(), "parts", List.of(Map.of("text", "Bulb", "quantity", 2))));
        var step = visit.get("steps").get(0);
        w.put("steps", List.of(Map.of("id", step.get("id").asString(), "text", "changed text is ignored", "needed", false, "done", done, "note", "was wet")));
        for (int i = 0; i < more.length; i += 2) w.put((String) more[i], more[i + 1]);
        return w;
    }

    @Test
    void aVisitIsPlannedAndFinishedWithASignature() {
        var d = new HelpdeskDesk(signUp("Visits")).start();
        var goes = addMember(d.owner, "Staff");
        var other = addMember(d.owner, "Staff");
        var ticket = d.ticket("Lamp is dark", newEmail());
        var kind = Fill.add(d.owner, "helpdesk.visit_kind", Map.of("name", "Repair at home", "minutes", 90, "needsSign", true, "steps", List.of(Map.of("text", "Switch the power off", "needed", true))));
        var start = OffsetDateTime.now().plusDays(1).withNano(0).withSecond(0);
        var plan = new HashMap<String, Object>(Map.of("title", "Look at the lamp", "address", "Road 1", "kindId", kind, "ticketId", ticket, "memberId", HelpdeskDesk.userId(goes), "startsAt", start.toString()));
        var visit = Fill.add(d.owner, VISIT, plan);
        // Nobody can be at two places at once, but right after is fine.
        plan.put("startsAt", start.plusMinutes(60).toString());
        assertThat(d.owner.post("/api/records/" + VISIT, plan).is(422).body().toString()).contains("This person is at FV-");
        plan.put("startsAt", start.plusMinutes(90).toString());
        Fill.add(d.owner, VISIT, plan);

        var mine = goes.get(API + "mine").ok().body().get("visits");
        assertThat(mine).hasSize(2);
        assertThat(mine.get(0).get("minutes").asInt()).isEqualTo(90);
        assertThat(mine.get(0).get("needsSign").asBoolean()).isTrue();
        assertThat(other.get(API + "mine").ok().body().get("visits")).isEmpty();
        other.post(API + visit + "/work", work("WORKING", mine.get(0), true)).is(409);
        new Browser().get(API + "mine").is(401);

        goes.post(API + visit + "/work", work("WORKING", mine.get(0), false)).ok();
        // The message that they left arrives late, and changes nothing about where they are.
        goes.post(API + visit + "/work", work("ON_WAY", mine.get(0), false)).ok();
        assertThat(d.owner.get("/api/records/" + VISIT + "/" + visit).ok().body().get("record").get("values").get("state").asString()).isEqualTo("WORKING");
        goes.post(API + visit + "/work", work("DONE", mine.get(0), false, "report", "New bulbs", "signer", "Rima", "signature", DOT)).is(422);
        goes.post(API + visit + "/work", work("DONE", mine.get(0), true, "report", "New bulbs")).is(422);
        var done = work("DONE", mine.get(0), true, "report", "New bulbs", "signer", "Rima", "signature", DOT);
        goes.post(API + visit + "/work", done).ok();
        goes.post(API + visit + "/work", done).ok();

        var values = d.owner.get("/api/records/" + VISIT + "/" + visit).ok().body().get("record").get("values");
        assertThat(values.get("state").asString()).isEqualTo("DONE");
        assertThat(values.get("signer").asString()).isEqualTo("Rima");
        assertThat(OffsetDateTime.parse(values.get("finishedAt").asString())).isBefore(OffsetDateTime.now().minusMinutes(50));
        assertThat(values.get("steps").get(0).get("text").asString()).isEqualTo("Switch the power off");
        assertThat(values.get("steps").get(0).get("note").asString()).isEqualTo("was wet");
        assertThat(d.view(ticket).get("messages").toString().split("New bulbs", -1)).as("one note on the ticket").hasSize(2);
        assertThat(d.owner.get(API + visit + "/signature").status()).isEqualTo(200);
        signUp("Somebody else").get(API + visit + "/signature").is(404);
    }

    @Test
    void theOfficeSeesTheWeekAndTellsTheCustomer() {
        var d = new HelpdeskDesk(signUp("Plan")).start();
        var email = newEmail();
        var customer = Fill.add(d.owner, "contacts.contact", Map.of("name", "Rima Das", "kind", "PERSON", "email", email, "phone", "+880 1700 000999", "addresses", List.of(Map.of("purpose", "HOME", "line1", "Lake Road 4", "city", "Dhaka"))));
        var visit = Fill.add(d.owner, VISIT, Map.of("title", "Measure", "contactId", customer));
        var board = d.owner.get("/api/m/helpdesk/visits").ok().body();
        assertThat(board.get("visits")).isEmpty();
        assertThat(board.get("open").get(0).get("address").asString()).contains("Lake Road 4").contains("Dhaka");
        d.owner.post("/api/records/" + VISIT + "/" + visit + "/actions/tell").is(409);
        d.change(VISIT, visit, Map.of("memberId", HelpdeskDesk.userId(d.owner), "startsAt", OffsetDateTime.now().plusDays(1).toString())).ok();
        board = d.owner.get("/api/m/helpdesk/visits").ok().body();
        assertThat(board.get("visits")).hasSize(1);
        assertThat(board.get("open")).isEmpty();
        d.owner.post("/api/records/" + VISIT + "/" + visit + "/actions/tell").ok();
        assertThat(everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ?").param(email).query(String.class).single()).contains("Where: Lake Road 4, Dhaka");
        d.owner.post("/api/records/" + VISIT + "/" + visit + "/actions/cancel").ok();
        assertThat(d.owner.get(API + "mine").ok().body().get("visits")).isEmpty();
    }
}
