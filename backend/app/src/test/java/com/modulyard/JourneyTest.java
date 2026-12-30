package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import jakarta.mail.internet.MimeMessage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import tools.jackson.databind.JsonNode;

/** People walk through the steps of a journey, each at their own speed and each only once. */
class JourneyTest extends IntegrationTest {

    private static final String JOURNEY = "marketing.journey", CONTACT = "contacts.contact";
    @Autowired JobWorker worker;

    /** Takes every mail and forgets it. */
    @TestConfiguration
    static class Post {
        @Bean @Primary JavaMailSenderImpl journeyTestMail() {
            return new JavaMailSenderImpl() {
                @Override public void send(MimeMessage message) {}
            };
        }
    }

    private static String mail(MarketingDesk d, String name) {
        var id = Fill.add(d.owner, MarketingDesk.CAMPAIGN, Map.of("name", name, "topicId", d.topic, "forJourneys", true));
        d.design(id, "A", name, MarketingDesk.text("Hello"), MarketingDesk.button("See it", "https://shop.example.com/a"));
        return id;
    }

    private void later(String journey, int days) {
        everything().sql("UPDATE marketing.journey_person SET due_at = due_at - make_interval(days => ?) WHERE journey_id = ?::uuid").params(days, journey).update();
        everything().sql("UPDATE marketing.journey SET looked_at = looked_at - make_interval(days => ?) WHERE id = ?::uuid").params(days, journey).update();
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind IN ('marketing.journey', 'marketing.send') AND payload->>'company' = (SELECT company_id::text FROM marketing.journey WHERE id = ?::uuid)").param(journey).update();
        for (int i = 0; i < 3; i++) worker.runWaiting();
    }

    private static JsonNode view(MarketingDesk d, String journey) { return d.owner.get(MarketingDesk.API + "journeys/" + journey).ok().body(); }
    private static long people(MarketingDesk d, String journey, String state) { return view(d, journey).get("people").path(state).asLong(0); }
    private static List<String> got(String campaign) { return everything().sql("SELECT email FROM marketing.message WHERE campaign_id = ?::uuid AND state = 'SENT' ORDER BY email").param(campaign).query(String.class).list(); }

    @Test
    void aTopicOptOutDuringTheWaitIsVisibleOnTheJourney() {
        var d = new MarketingDesk(signUp("Journey topic opt out")).start();
        d.settings(Map.of("perHour", 20000));
        var optedOut = newEmail();
        var stillAllowed = newEmail();
        var contacts = d.people(optedOut, stillAllowed);
        String welcome = mail(d, "Start"), followUp = mail(d, "Follow up");
        var journey = Fill.add(d.owner, JOURNEY, Map.of("name", "With a follow-up", "audienceId", d.audience(), "steps", List.of(
                Map.of("name", "Welcome", "kind", "MAIL", "campaignId", welcome),
                Map.of("name", "Wait", "kind", "WAIT", "days", 2),
                Map.of("name", "Follow up", "kind", "MAIL", "campaignId", followUp))));
        d.act(JOURNEY, journey, "start").ok();
        later(journey, 0);
        assertThat(got(welcome)).containsExactlyInAnyOrder(optedOut, stillAllowed);
        var consent = everything().sql("SELECT id::text FROM marketing.consent WHERE email = ?").param(optedOut).query(String.class).single();
        d.owner.put(MarketingDesk.API + "consents/" + consent + "/topics", Map.of("off", List.of(d.topic))).ok();
        later(journey, 2);
        assertThat(got(followUp)).containsExactly(stillAllowed);
        var stopped = view(d, journey).get("latest").valueStream().filter(p -> p.get("contact").asString().equals(contacts.getFirst())).findFirst().orElseThrow();
        assertThat(stopped.get("state").asString()).isEqualTo("DONE");
        assertThat(stopped.get("mailState").asString()).isEqualTo("SKIPPED");
        assertThat(stopped.get("mailNote").asString()).contains("Switched this topic off");
    }

    @Test
    void eachPersonGoesTheirOwnWay() {
        var d = new MarketingDesk(signUp("Journeys")).start();
        d.settings(Map.of("perHour", 20000));
        String clicks = newEmail(), waits = newEmail(), leaves = newEmail(), buys = newEmail();
        d.people(clicks, waits, leaves);
        d.contact("No permission", newEmail());
        var buyers = d.audience(Map.of("field", "tags", "operator", "is", "value", List.of("Buyer"), "label", "Buyer"));
        String welcome = mail(d, "Welcome"), remind = mail(d, "Remember us");
        var me = d.owner.me().get("userId").asString();
        var steps = List.of(Map.of("name", "Hello", "kind", "MAIL", "campaignId", welcome), Map.of("name", "Two days", "kind", "WAIT", "days", 2), Map.of("name", "Interested?", "kind", "IF", "question", "CLICKED", "otherwise", "remind"),
                Map.of("name", "Call", "kind", "TELL", "memberId", me, "text", "Call this customer"), Map.of("name", "Enough", "kind", "END"), Map.of("name", "Remind", "kind", "MAIL", "campaignId", remind));
        d.owner.post("/api/records/" + JOURNEY, Map.of("name", "Circles", "audienceId", d.audience(), "steps", List.of(Map.of("name", "A", "kind", "WAIT", "days", 1), Map.of("name", "B", "kind", "IF", "question", "CLICKED", "otherwise", "A")))).is(422);
        var journey = Fill.add(d.owner, JOURNEY, Map.of("name", "New customers", "audienceId", d.audience(), "goalId", buyers, "steps", steps));
        d.act(JOURNEY, journey, "start").ok();
        later(journey, 0);
        assertThat(got(welcome)).containsExactlyInAnyOrder(clicks, waits, leaves);
        assertThat(d.state(welcome)).as("ready for the next person").isEqualTo("SENDING");
        assertThat(people(d, journey, "ON_WAY")).isEqualTo(3);
        d.owner.put("/api/records/" + JOURNEY + "/" + journey, Map.of("version", d.owner.get("/api/records/" + JOURNEY + "/" + journey).ok().body().get("record").get("version").asInt(), "values", Map.of("name", "Other"))).is(422);

        later(journey, 1);
        assertThat(got(remind)).as("still waiting").isEmpty();
        everything().sql("UPDATE marketing.message SET clicked_at = now() WHERE campaign_id = ?::uuid AND email = ?").params(welcome, clicks).update();
        everything().sql("UPDATE marketing.consent SET state = 'LEFT', left_at = now() WHERE email = ?").param(leaves).update();
        // Somebody new comes in, and is not behind the others.
        d.people(buys);
        later(journey, 1);
        assertThat(got(remind)).containsExactly(waits);
        assertThat(got(welcome)).contains(buys);
        assertThat(people(d, journey, "DONE")).isEqualTo(2);
        assertThat(people(d, journey, "LEFT")).isEqualTo(1);
        assertThat(d.owner.get("/api/notifications").ok().body().toString()).contains("Call this customer");
        var question = view(d, journey).get("steps").get(2);
        assertThat(question.get("yes").asInt() + " " + question.get("no").asInt()).isEqualTo("1 1");

        var contact = everything().sql("SELECT contact_id::text FROM marketing.message WHERE campaign_id = ?::uuid AND email = ?").params(welcome, buys).query(String.class).single();
        d.owner.put("/api/records/" + CONTACT + "/" + contact, Map.of("version", d.owner.get("/api/records/" + CONTACT + "/" + contact).ok().body().get("record").get("version").asInt(), "values", Map.of("tags", List.of("Buyer")))).ok();
        later(journey, 2);
        assertThat(people(d, journey, "GOAL")).isEqualTo(1);
        assertThat(got(remind)).as("no reminder after buying").containsExactly(waits);
        assertThat(got(welcome)).as("everybody got one welcome").hasSize(4);

        d.act(MarketingDesk.CAMPAIGN, welcome, "stop").ok();
        d.people(newEmail());
        later(journey, 1);
        assertThat(d.values(JOURNEY, journey).get("state").asString()).isEqualTo("PAUSED");
        assertThat(d.values(JOURNEY, journey).get("stopReason").asString()).contains("Hello");
        d.act(JOURNEY, journey, "resume").is(409);
        d.act(JOURNEY, journey, "end").ok();
        assertThat(people(d, journey, "ON_WAY")).isZero();
    }

    @Test
    void onlyNewPeopleCanTakePart() {
        var d = new MarketingDesk(signUp("Only new")).start();
        String old = newEmail(), fresh = newEmail();
        d.people(old);
        var hello = mail(d, "Hello there");
        var journey = Fill.add(d.owner, JOURNEY, Map.of("name", "Newcomers", "onlyNew", true, "audienceId", d.audience(), "steps", List.of(Map.of("name", "Hello", "kind", "MAIL", "campaignId", hello))));
        d.act(JOURNEY, journey, "start").ok();
        d.people(fresh);
        later(journey, 0);
        assertThat(got(hello)).containsExactly(fresh);
        assertThat(people(d, journey, "BEFORE")).isEqualTo(1);
    }
}
