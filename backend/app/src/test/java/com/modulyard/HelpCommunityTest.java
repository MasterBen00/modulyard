package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Customers help each other, nothing shows unread, and no email address ever leaves. */
class HelpCommunityTest extends IntegrationTest {

    private static final String QUESTION = "helpdesk.question", RECORD = "/api/records/" + QUESTION + "/";

    private static List<String> mails(String email) { return everything().sql("SELECT payload->>'text' FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? ORDER BY id").param(email).query(String.class).list(); }

    @Test
    void customersAskAndAnswerAfterACheck() {
        var d = new HelpdeskDesk(signUp("Community company")).start();
        var open = "/api/open/helpdesk/" + d.owner.companyId() + "/questions";
        var visitor = new Browser();
        visitor.get(open).is(404);
        var settings = d.settings();
        settings.put("communityOpen", true);
        d.save(settings);

        var email = newEmail();
        visitor.post(open, Map.of("title", "Does the lamp fit outside?", "text", "On a wet balcony", "name", "Rima", "email", email)).ok();
        visitor.post(open, Map.of("title", "Buy pills", "name", "Bot", "website", "http://spam.example")).ok();
        visitor.post(open, Map.of("title", "No name")).is(422);
        assertThat(visitor.get(open).ok().body().get("questions")).as("unread").isEmpty();
        var rows = d.owner.post("/api/records/" + QUESTION + "/find", Map.of()).ok().body().get("rows");
        assertThat(rows).hasSize(1);
        var id = rows.get(0).get("id").asString();
        visitor.get(open + "/" + id).is(404);
        visitor.post(open + "/" + id + "/answers", Map.of("name", "Joy", "text", "Yes")).is(404);
        d.owner.post(RECORD + id + "/actions/publish").ok();
        assertThat(visitor.get(open + "?search=may+this+lamp+hang+outside").ok().body().get("questions")).as("some of the words are enough").hasSize(1);
        assertThat(visitor.get(open + "?search=warranty").ok().body().get("questions")).isEmpty();

        // A colleague has the question open while an answer comes in: their save must not lose it.
        var before = d.owner.get(RECORD + id).ok().body().get("record");
        visitor.post(open + "/" + id + "/answers", Map.of("name", "Joy", "text", "Mine is outside for a year.", "email", "joy@example.test")).ok();
        d.owner.put(RECORD + id, Map.of("version", before.get("version").asInt(), "values", Map.of("topic", "Lamps"))).is(409);
        assertThat(visitor.get(open + "/" + id).ok().body().get("answers")).isEmpty();
        assertThat(mails(email)).isEmpty();
        d.owner.post(RECORD + id + "/actions/publish").ok();
        assertThat(mails(email)).hasSize(1);

        var now = d.owner.get(RECORD + id).ok().body().get("record");
        var answers = new java.util.ArrayList<Object>();
        for (JsonNode a : now.get("values").get("answers")) {
            ((ObjectNode) a).put("best", true);
            answers.add(a);
        }
        answers.add(new HashMap<>(Map.of("body", "Yes, it is made for rain.")));
        d.owner.put(RECORD + id, Map.of("version", now.get("version").asInt(), "values", Map.of("answers", answers))).ok();
        assertThat(mails(email)).as("only the new answer").hasSize(2);
        var page = visitor.get(open + "/" + id).ok().body();
        assertThat(page.toString()).doesNotContain(email).doesNotContain("joy@example.test");
        assertThat(StreamSupport.stream(page.get("answers").spliterator(), false).map(a -> a.get("best").asBoolean() + " " + a.get("fromUs").asBoolean())).containsExactly("true false", "false true");
        visitor.post(open + "/" + id + "/same").ok();
        assertThat(visitor.get(open).ok().body().get("questions").get(0).get("same").asInt()).isEqualTo(1);

        visitor.post(open + "/" + id + "/stop", Map.of("key", UUID.randomUUID().toString())).ok();
        assertThat(d.owner.get(RECORD + id).ok().body().get("record").get("values").get("authorEmail").asString()).isEqualTo(email);
        visitor.post(open + "/" + id + "/stop", Map.of("key", mails(email).getFirst().replaceAll("(?s).*stop=(\\S+).*", "$1"))).ok();
        assertThat(d.owner.get(RECORD + id).ok().body().get("record").get("values").get("authorEmail").isNull()).isTrue();
    }
}
