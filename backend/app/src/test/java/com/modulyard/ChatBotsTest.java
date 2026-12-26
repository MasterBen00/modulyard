package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Other programs that write, questions with a slash, what somebody missed, and people from outside. */
class ChatBotsTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void aBotWritesAndReadsNothing() {
        var owner = new ChatDesk(signUp("Bots"));
        var ann = new ChatDesk(addMember(owner.who(), "Staff"));
        var channel = owner.channel("PRIVATE", "Builds", ann.id());
        ann.who().post("/api/chat/channels/" + channel + "/bots", Map.of("name", "Mine")).is(403);
        owner.who().post("/api/chat/channels/" + channel + "/bots", Map.of("name", " ")).is(422);
        var address = owner.who().post("/api/chat/channels/" + channel + "/bots", Map.of("name", "Build server")).ok().body().get("address").asString();
        var path = address.substring(address.indexOf("/api/"));

        var outside = new Browser();
        outside.post(path, Map.of("text", "Build 12 is done")).ok();
        outside.post(path, Map.of("text", "")).is(422);
        outside.post(path + "x", Map.of("text", "Hello")).is(404);
        outside.get(path).is(405);

        // It is unread for everybody, also for who added the bot, and nobody can change what it said.
        assertThat(owner.row(channel).get("unread").asInt()).isEqualTo(1);
        assertThat(ann.row(channel).get("unread").asInt()).isEqualTo(1);
        var said = owner.page(channel).ok().body().get("messages").get(0);
        assertThat(said.get("person").asString()).isEqualTo("Build server");
        assertThat(said.get("bot").asBoolean()).isTrue();
        owner.who().put("/api/chat/messages/" + said.get("id").asString(), Map.of("text", "Broken")).is(403);
        assertThat(owner.search("Build 12").get(0).get("person").asString()).isEqualTo("Build server");

        var bots = ann.who().get("/api/chat/channels/" + channel + "/bots").ok().body();
        assertThat(bots.toString()).contains("Build server").doesNotContain("/api/open/");
        owner.who().delete("/api/chat/channels/" + channel + "/bots/" + bots.get(0).get("id").asString()).ok();
        outside.post(path, Map.of("text", "Still here?")).is(404);
        var other = new ChatDesk(signUp("Other"));
        other.who().get("/api/chat/channels/" + channel + "/bots").is(404);
    }

    @Test
    void aQuestionWithASlashUsesTheRightsOfWhoAsks() {
        var owner = new ChatDesk(signUp("Commands"));
        Fill.add(owner.who(), "contacts.contact", Map.of("name", "Zanzibar Ltd", "kind", "ORGANISATION"));
        assertThat(owner.who().get("/api/chat/commands").ok().body().toString()).contains("find");
        var answer = owner.who().post("/api/chat/commands", Map.of("word", "find", "text", "zanzi")).ok().body();
        assertThat(answer.get("text").asString()).contains("Zanzibar Ltd");
        assertThat(answer.get("records").get(0).get("type").asString()).isEqualTo("contacts.contact");
        owner.who().post("/api/chat/commands", Map.of("word", "nothing", "text", "")).is(422);
    }

    @Test
    void whatSomebodyMissed() {
        var owner = new ChatDesk(signUp("Missed"));
        var ann = new ChatDesk(addMember(owner.who(), "Staff"));
        var channel = owner.channel("PRIVATE", "Team", ann.id());
        owner.say(channel, "Good morning");
        owner.say(channel, "Can you look?", "mentions", List.of(ann.id()));
        owner.say(channel, "Who has the key?");
        for (var i = 0; i < 3; i++) owner.say(channel, "Small talk");
        var missed = ann.who().get("/api/chat/catch-up").ok().body().get("chats");
        assertThat(missed.size()).isEqualTo(1);
        assertThat(missed.get(0).get("unread").asInt()).isEqualTo(6);
        var points = missed.get(0).get("points");
        assertThat(points.size()).isEqualTo(2);
        assertThat(points.get(0).get("why").asString()).isEqualTo("Mentions you");
        assertThat(points.get(1).get("why").asString()).isEqualTo("Question");
        ann.who().put("/api/chat/channels/" + channel + "/read", Map.of("seq", missed.get(0).get("upTo").asLong(), "back", false)).ok();
        assertThat(ann.who().get("/api/chat/catch-up").ok().body().get("chats").size()).isZero();
        assertThat(owner.who().get("/api/chat/catch-up").ok().body().get("chats").size()).isZero();
    }

    @Test
    void aGuestSeesOneChatUntilADay() {
        var owner = new ChatDesk(signUp("Guests"));
        var ann = new ChatDesk(addMember(owner.who(), "Staff"));
        var open = owner.channel("PUBLIC", "Everyone");
        var announcements = owner.channel("ANNOUNCEMENT", "Big news");
        var plans = owner.channel("PRIVATE", "Plans", ann.id());
        var secret = owner.channel("PRIVATE", "Secret");
        owner.say(plans, "Welcome");
        var email = newEmail();
        var today = LocalDate.now();
        ann.who().post("/api/chat/guests", Map.of("channel", plans, "email", email, "until", today.plusDays(9).toString())).is(403);
        owner.who().post("/api/chat/guests", Map.of("channel", open, "email", email, "until", today.plusDays(9).toString())).is(422);
        owner.who().post("/api/chat/guests", Map.of("channel", plans, "email", email, "until", today.minusDays(3).toString())).is(422);
        owner.who().post("/api/chat/guests", Map.of("channel", plans, "email", email, "until", today.plusDays(9).toString())).ok();
        owner.who().post("/api/chat/guests", Map.of("channel", secret, "email", email, "until", today.plusDays(9).toString())).is(422);

        var browser = new Browser();
        browser.post("/api/auth/invitation/accept", Map.of("token", emailedToken(email), "name", "Gail Guest", "password", PASSWORD)).ok();
        var gail = new ChatDesk(browser);
        assertThat(gail.home().get("guest").asBoolean()).isTrue();
        assertThat(gail.home().get("channels").size()).isEqualTo(1);
        assertThat(gail.texts(plans)).containsExactly("Welcome");
        gail.say(plans, "Thank you");
        for (var other : List.of(open, announcements, secret)) gail.page(other).is(404);
        browser.post("/api/chat/channels/" + open + "/join").is(404);
        assertThat(browser.get("/api/chat/browse").ok().body().size()).isZero();
        assertThat(browser.get("/api/chat/people").ok().body().size()).isZero();
        browser.post("/api/chat/direct", Map.of("people", List.of(ann.id()))).is(403);
        browser.post("/api/chat/channels", Map.of("kind", "PRIVATE", "name", "Own")).is(403);
        browser.get("/api/news").is(403);
        browser.get("/api/news/colleagues").is(403);
        browser.get("/api/members").is(403);
        browser.get("/api/roles").is(403);
        assertThat(browser.get("/api/chat/commands").ok().body().size()).isZero();
        // What the company makes for everybody is for its own people.
        var own = owner.who().post("/api/own-types", Map.of("title", "Vehicle", "pluralTitle", "Vehicles", "icon", "car", "everyone", true)).ok().body().get("key").asString();
        ann.who().post("/api/records/" + own + "/find", Map.of("filters", List.of())).ok();
        browser.post("/api/records/" + own + "/find", Map.of("filters", List.of())).is(403);
        owner.who().post("/api/chat/guests", Map.of("channel", plans, "email", newEmail(), "until", today.plusDays(9).toString())).ok();
        browser.post("/api/chat/channels/" + plans + "/people", Map.of("people", List.of(ann.id()))).is(403);
        assertThat(owner.who().get("/api/chat/channels/" + plans + "/access").ok().body().toString()).contains("Guest from outside, until");
        assertThat(owner.who().get("/api/chat/channels/" + open + "/access").ok().body().toString()).doesNotContain("Gail");
        assertThat(owner.who().get("/api/news/colleagues").ok().body().toString()).doesNotContain("Gail");

        var guest = owner.who().get("/api/chat/guests").ok().body().get(0);
        assertThat(guest.get("name").asString()).isEqualTo("Gail Guest");
        owner.who().put("/api/chat/guests/" + guest.get("id").asString(), Map.of("until", today.plusDays(20).toString())).ok();
        ann.who().delete("/api/chat/guests/" + guest.get("id").asString()).is(403);
        owner.who().delete("/api/chat/guests/" + guest.get("id").asString()).ok();
        assertThat(browser.get("/api/chat/home").status()).isIn(401, 403);
        assertThat(owner.texts(plans)).containsExactly("Welcome", "Thank you");
        owner.who().daily();
        worker.runWaiting();
    }
}
