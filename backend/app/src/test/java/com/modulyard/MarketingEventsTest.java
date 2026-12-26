package com.modulyard;

import static com.modulyard.MarketingDesk.API;
import static com.modulyard.MarketingDesk.OPEN;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Surveys nobody can trace, and events with a door. */
class MarketingEventsTest extends IntegrationTest {

    private static final String SURVEY = "marketing.survey", EVENT = "marketing.event";

    private String mails(String email, String subject) {
        return String.join("\n---\n", everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE ? ORDER BY id").params(email, subject + "%").query(String.class).list());
    }

    private static String ticket(String mail) { return mail.replaceAll("(?s).*/open/marketing/ticket/(\\S+).*", "$1"); }

    private String event(Browser owner, int seats, Object... more) {
        var values = new java.util.HashMap<String, Object>(Map.of("name", "Open day", "startsAt", OffsetDateTime.now().plusDays(5).toString(), "endsAt", OffsetDateTime.now().plusDays(5).plusHours(2).toString(), "open", true, "seats", seats, "place", "5 Lake Road"));
        for (int i = 0; i < more.length; i += 2) values.put((String) more[i], more[i + 1]);
        return Fill.add(owner, EVENT, values);
    }

    @Test
    void aSurveyAddsUpAndKeepsNoNames() {
        var owner = signUp("Survey");
        var d = new MarketingDesk(owner);
        owner.post("/api/records/" + SURVEY, Map.of("name", "Bad", "title", "Bad", "questions", List.of(Map.of("question", "Colour?", "kind", "CHOICE", "choices", "Red")))).is(422);
        var id = Fill.add(owner, SURVEY, Map.of("name", "Year", "title", "How are we doing?", "open", true, "questions", List.of(Map.of("question", "Recommend us?", "kind", "SCORE", "needed", true),
                Map.of("question", "Colour?", "kind", "CHOICE", "choices", "Red, Blue"), Map.of("question", "Anything else?", "kind", "TEXT"))));
        var page = OPEN + "survey/" + d.code(SURVEY, id);
        var visitor = new Browser();
        var questions = visitor.get(page).ok().body().get("questions");
        String score = questions.get(0).get("id").asString(), colour = questions.get(1).get("id").asString(), text = questions.get(2).get("id").asString();
        assertThat(visitor.post(page, Map.of("answers", Map.of(score, "11", colour, "Green"))).is(422).body().get("fields").size()).isEqualTo(2);
        visitor.post(page, Map.of("answers", Map.of(colour, "Red"))).is(422);
        visitor.post(page, Map.of("answers", Map.of(score, "10", colour, "Red", text, "Good <b>work</b>"))).ok();
        visitor.post(page, Map.of("answers", Map.of(score, "9", colour, "Red"))).ok();
        visitor.post(page, Map.of("answers", Map.of(score, "8"))).ok();
        visitor.post(page, Map.of("answers", Map.of(score, "3"))).ok();
        visitor.post(page, Map.of("answers", Map.of(score, "0"), "website", "http://spam.test")).ok();
        var results = owner.get(API + "surveys/" + id + "/results").ok().body();
        assertThat(results.get("replies").asInt()).isEqualTo(4);
        // Two of four love it and one does not: 50 less 25.
        assertThat(results.get("questions").get(0).get("score").asInt()).isEqualTo(25);
        assertThat(results.get("questions").get(0).get("average").asDecimal()).isEqualByComparingTo("7.5");
        assertThat(results.get("questions").get(1).get("counts").get(0).get("number").asInt()).isEqualTo(2);
        assertThat(results.get("questions").get(2).get("texts").get(0).asString()).isEqualTo("Good <b>work</b>");
        new Browser().get(API + "surveys/" + id + "/results").is(401);
        signUp("Other survey").get(API + "surveys/" + id + "/results").is(404);
    }

    @Test
    void theLastSeatGoesToOneAndAFreeSeatToWhoeverWaits() throws Exception {
        var owner = signUp("Seats");
        var d = new MarketingDesk(owner);
        var id = event(owner, 1, "onlineLink", "https://meet.example.com/room");
        var page = OPEN + "event/" + d.code(EVENT, id);
        assertThat(new Browser().get(page).ok().body().toString()).contains("\"left\":1").doesNotContain("meet.example.com");
        var emails = List.of(newEmail(), newEmail(), newEmail(), newEmail());
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            for (var sent : pool.invokeAll(emails.stream().<java.util.concurrent.Callable<Integer>>map(e -> () -> new Browser().post(page, Map.of("name", "Guest", "email", e)).status()).toList())) assertThat(sent.get()).isEqualTo(200);
        }
        var view = owner.get(API + "events/" + id).ok().body();
        assertThat(view.get("coming").asInt()).isEqualTo(1);
        assertThat(view.get("waiting").asInt()).isEqualTo(3);

        var first = emails.stream().filter(e -> !mails(e, "Your ticket").isEmpty()).toList();
        assertThat(first).hasSize(1);
        // Again with the same address changes nothing, and the answer does not tell.
        new Browser().post(page, Map.of("name", "Again", "email", first.getFirst())).ok();
        assertThat(owner.get(API + "events/" + id).ok().body().get("coming").asInt()).isEqualTo(1);
        var token = ticket(mails(first.getFirst(), "Your ticket"));
        var mine = OPEN + "ticket/" + token;
        assertThat(new Browser().get(mine).ok().body().get("online").asString()).contains("meet.example.com");
        assertThat(new Browser().post(mine + "/cancel").ok().body().get("state").asString()).isEqualTo("CANCELLED");
        new Browser().post(mine + "/cancel").is(409);
        assertThat(emails.stream().filter(e -> !e.equals(first.getFirst()) && !mails(e, "Your ticket").isEmpty())).hasSize(1);
        new Browser().get(OPEN + "ticket/" + token.substring(1)).is(404);

        // More seats let the others in.
        d.owner.put("/api/records/" + EVENT + "/" + id, Map.of("version", owner.get("/api/records/" + EVENT + "/" + id).ok().body().get("record").get("version").asInt(), "values", Map.of("seats", 3))).ok();
        assertThat(owner.get(API + "events/" + id).ok().body().get("coming").asInt()).isEqualTo(3);
    }

    @Test
    void theDoorLetsATicketInOnceAndGuestsHearWhatChanges() {
        var owner = signUp("Door");
        var survey = Fill.add(owner, SURVEY, Map.of("name", "After", "title", "How was it?", "open", true, "questions", List.of(Map.of("question", "Again?", "kind", "YES_NO"))));
        var id = event(owner, 10, "thanks", "It was lovely to have you.", "surveyId", survey);
        var other = event(owner, 10);
        String rina = newEmail(), noah = newEmail();
        for (var email : List.of(rina, noah)) owner.post(API + "events/" + id + "/guests", Map.of("name", "Guest", "email", email)).ok();
        var version = owner.get("/api/records/" + EVENT + "/" + id).ok().body().get("record").get("version").asInt();
        owner.put("/api/records/" + EVENT + "/" + id, Map.of("version", version, "values", Map.of("place", "The big hall"))).ok();
        assertThat(mails(rina, "New time or place")).contains("The big hall");

        everything().sql("UPDATE marketing.event SET starts_at = now() + interval '1 day', ends_at = now() + interval '1 day 1 hour' WHERE id = ?::uuid").param(id).update();
        owner.daily();
        owner.daily();
        assertThat(mails(rina, "Tomorrow")).contains("The big hall").doesNotContain("---");

        var ticket = "http://localhost/open/marketing/ticket/" + ticket(mails(rina, "Your ticket"));
        owner.post(API + "events/" + other + "/door", Map.of("ticket", ticket)).is(409);
        owner.post(API + "events/" + id + "/door", Map.of("ticket", "rubbish")).is(409);
        assertThat(owner.post(API + "events/" + id + "/door", Map.of("ticket", ticket)).ok().body().get("name").asString()).isEqualTo("Guest");
        assertThat(owner.post(API + "events/" + id + "/door", Map.of("ticket", ticket)).is(409).body().toString()).contains("used before");

        everything().sql("UPDATE marketing.event SET starts_at = now() - interval '26 hours', ends_at = now() - interval '25 hours' WHERE id = ?::uuid").param(id).update();
        owner.daily();
        owner.daily();
        assertThat(mails(rina, "Thank you for coming")).contains("lovely to have you", "/open/marketing/survey/").doesNotContain("---");
        assertThat(mails(noah, "Thank you for coming")).isEmpty();
        assertThat(owner.get("/api/reports/marketing.events?from=2020-01-01&to=2099-01-01").ok().body().toString()).contains("50.0");

        owner.post(API + "events/" + other + "/guests", Map.of("name", "Guest", "email", noah)).ok();
        owner.post("/api/records/" + EVENT + "/" + other + "/actions/callOff").ok();
        assertThat(mails(noah, "Cancelled")).contains("does not take place");
        owner.post(API + "events/" + other + "/guests", Map.of("name", "Late", "email", newEmail())).is(409);
        addMember(owner, "Staff").post(API + "events/" + id + "/door", Map.of("ticket", ticket)).is(403);
    }
}
