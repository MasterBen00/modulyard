package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class ChatTest extends IntegrationTest {

    /** A word that stands for everything nobody else may ever see. */
    private static final String SECRET = "Zanzibar";
    private static final byte[] PICTURE = "\u0089PNG picture".getBytes(StandardCharsets.ISO_8859_1);

    @Autowired JobWorker worker;
    @Autowired DSLContext db;
    @Autowired TransactionTemplate transaction;

    /** An owner, and two people with the Staff role. */
    private record Office(ChatDesk owner, ChatDesk ann, ChatDesk bob, String ownerId, String annId, String bobId) {}

    private Office office() {
        var owner = new ChatDesk(signUp("Talkers"));
        var ann = new ChatDesk(addMember(owner.who(), "Staff"));
        var bob = new ChatDesk(addMember(owner.who(), "Staff"));
        return new Office(owner, ann, bob, owner.id(), ann.id(), bob.id());
    }

    private static List<String> all(JsonNode list, String field) {
        var found = new ArrayList<String>();
        list.forEach(x -> found.add(x.get(field).asString()));
        return found;
    }

    /** Alerts wait a few seconds, which the test does not. */
    private void alertsNow() {
        everything().sql("UPDATE chat.alert SET due_at = now() - interval '1 second' WHERE sent_at IS NULL AND due_at < now() + interval '1 minute'").update();
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'chat_alerts' AND run_at < now() + interval '1 minute'").update();
        worker.runWaiting();
    }

    private HttpResponse<String> withKey(String key, String method, String path, String body) {
        try {
            return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    // Privacy

    @Test
    void ownersOfTheCompanyCannotReadAPrivateChatInAnyWay() {
        var o = office();
        var channel = o.ann().channel("PRIVATE", SECRET + " plan", o.bobId());
        var file = o.ann().who().upload("/api/chat/channels/" + channel + "/files", SECRET + ".txt", SECRET.getBytes()).ok().body().get("id").asString();
        var message = o.ann().sayId(channel, SECRET + " is where we go", "files", List.of(file), "mentions", List.of(o.bobId(), o.ownerId()));
        var direct = o.ann().direct(o.bobId());
        o.ann().say(direct, SECRET + " again");
        o.ann().say(channel, "An answer about " + SECRET, "replyTo", message);
        alertsNow();

        assertThat(o.bob().texts(channel)).containsExactly(SECRET + " is where we go");
        var owner = o.owner().who();
        for (var place : List.of(channel, direct)) {
            for (var path : List.of("", "/messages", "/changes?after=0", "/access", "/card", "/pinned", "/files")) owner.get("/api/chat/channels/" + place + path).is(404);
            owner.post("/api/chat/channels/" + place + "/join").is(404);
            owner.post("/api/chat/channels/" + place + "/people", Map.of("people", List.of(o.ownerId()))).is(404);
            owner.post("/api/chat/channels/" + place + "/typing", Map.of()).is(404);
            owner.put("/api/chat/channels/" + place, Map.of("name", "Mine")).is(404);
            owner.post("/api/chat/channels/" + place + "/archive", Map.of("on", true)).is(404);
            owner.put("/api/chat/channels/" + place + "/people/" + o.annId(), Map.of("on", false)).is(404);
            owner.delete("/api/chat/channels/" + place + "/people/" + o.annId()).is(404);
            o.owner().trySay(place, "Let me in").is(404);
            owner.upload("/api/chat/channels/" + place + "/files", "a.txt", "x".getBytes()).is(404);
            owner.get("/api/chat/people?channel=" + place).is(404);
        }
        for (var path : List.of("/thread", "/cards")) owner.get("/api/chat/messages/" + message + path).is(404);
        for (var path : List.of("/saved", "/pinned")) owner.put("/api/chat/messages/" + message + path, Map.of("on", true)).is(404);
        owner.put("/api/chat/messages/" + message + "/reactions", Map.of("emoji", "👍", "on", true)).is(404);
        owner.put("/api/chat/messages/" + message, Map.of("text", "Changed")).is(404);
        owner.delete("/api/chat/messages/" + message).is(404);
        owner.post("/api/chat/messages/" + message + "/make", Map.of("kind", "NOTE", "title", "x")).is(404);
        owner.get("/api/chat/files/" + file).is(404);
        assertThat(owner.post("/api/chat/search", Map.of("text", SECRET, "channel", channel)).ok().body()).isEmpty();
        for (var path : List.of("/api/chat/home", "/api/chat/browse", "/api/chat/threads", "/api/chat/saved", "/api/notifications")) assertThat(owner.get(path).ok().body().toString()).as(path).doesNotContain(SECRET);
        // Even a question straight to the database, in the name of the owner, gives nothing.
        try (var ignored = Actor.enter(new Actor(UUID.fromString(o.ownerId()), owner.companyId(), null, true, Map.of()))) {
            transaction.executeWithoutResult(s -> {
                for (var table : List.of("channel", "member", "message", "mention", "file", "record_link", "thread_reader", "alert")) assertThat(db.fetch("SELECT 1 FROM chat." + table)).as(table).isEmpty();
                assertThat(db.execute("UPDATE chat.message SET text = 'x'")).isZero();
                assertThat(db.execute("DELETE FROM chat.member")).isZero();
            });
        }
    }

    @Test
    void noGeneralScreenKnowsAboutChats() {
        var o = office();
        var channel = o.owner().channel("PRIVATE", SECRET, o.annId());
        o.ann().say(channel, SECRET + " it is", "mentions", List.of(o.ownerId()));
        alertsNow();
        var owner = o.owner().who();
        assertThat(all(owner.get("/api/records").ok().body(), "key")).contains("chat.note").noneMatch(k -> k.startsWith("chat.") && !List.of("chat.note", "chat.news", "chat.keep_rule", "chat.hold", "chat.evidence").contains(k));
        for (var type : List.of("chat.channel", "chat.message")) {
            owner.post("/api/records/" + type + "/find", Map.of()).is(404);
            owner.post("/api/records/" + type + "/export", Map.of("format", "csv")).is(404);
            owner.get("/api/records/" + type + "/" + channel).is(404);
            owner.get("/api/records/" + type + "/" + channel + "/history").is(404);
            owner.get("/api/records/" + type + "/" + channel + "/comments").is(404);
        }
        assertThat(owner.post("/api/search", Map.of("text", SECRET)).ok().body().toString()).doesNotContain(SECRET);
        assertThat(owner.get("/api/reports").ok().body().toString()).doesNotContain("chat").doesNotContain(SECRET);
        assertThat(everything().sql("SELECT count(*) FROM platform.record_history h WHERE h.company_id = ?::uuid AND h::text ILIKE ?").params(owner.companyId().toString(), "%" + SECRET + "%").query(Long.class).single()).isZero();
        // Alerts and emails say who wrote, not what or where.
        assertThat(everything().sql("SELECT count(*) FROM platform.job j WHERE j::text ILIKE ?").param("%" + SECRET + "%").query(Long.class).single()).isZero();
        assertThat(all(o.owner().notes().get("latest"), "text")).anyMatch(t -> t.equals("Staff person mentioned you in a private chat"));
    }

    @Test
    void anApiKeyReadsNoChats() {
        var o = office();
        var channel = o.owner().channel("PUBLIC", "general");
        o.owner().say(channel, SECRET);
        var key = o.owner().who().post("/api/api-keys", Map.of("name", "Robot", "roleId", o.owner().who().roleId("Staff"))).ok().body().get("key").asString();
        for (var path : List.of("/api/chat/home", "/api/chat/channels/" + channel + "/messages", "/api/chat/live")) assertThat(withKey(key, "GET", path, "").statusCode()).as(path).isIn(401, 403);
        assertThat(withKey(key, "POST", "/api/search", "{\"text\":\"" + SECRET + "\"}").body()).doesNotContain(SECRET);
        try (var ignored = Actor.enter(new Actor(UUID.fromString(o.ownerId()), o.owner().who().companyId(), null, true, Map.of(), java.util.Set.of(), UUID.randomUUID()))) {
            transaction.executeWithoutResult(s -> assertThat(db.fetch("SELECT 1 FROM chat.message")).isEmpty());
        }
    }

    @Test
    void aRemovedPersonLosesAccessAtOnceAlsoOnAnOpenPage() {
        var o = office();
        var channel = o.owner().channel("PRIVATE", "Team", o.annId(), o.bobId());
        o.owner().say(channel, "Before");
        try (var ann = o.ann().listen(port); var bob = o.bob().listen(port)) {
            o.owner().say(channel, "One");
            ChatDesk.until(() -> ann.hears(channel) && bob.hears(channel));
            // Out of the channel: hears that the list changed, then nothing of this channel.
            o.owner().who().delete("/api/chat/channels/" + channel + "/people/" + o.annId()).ok();
            o.ann().page(channel).is(404);
            ChatDesk.until(() -> ann.hears("LIST"));
            int before = ann.heard.size(), others = bob.heard.size();
            o.owner().say(channel, "Without Ann");
            ChatDesk.until(() -> bob.heard.size() > others);
            assertThat(ann.heard.subList(before, ann.heard.size())).noneMatch(h -> h.contains(channel));
            assertThat(o.ann().search("Before")).isEmpty();

            // Suspended: every open page ends.
            var member = o.owner().who().member(o.bob().who().email);
            var change = new java.util.HashMap<String, Object>(Map.of("active", false, "roleIds", List.of(o.owner().who().roleId("Staff"))));
            o.owner().who().put("/api/members/" + member.get("id").asString(), change).ok();
            ChatDesk.until(() -> bob.ended);
            assertThat(bob.hears("CLOSED")).isTrue();
            assertThat(o.bob().page(channel).status()).isIn(401, 403, 404);
        }
    }

    @Test
    void somebodyWhoLeftTheCompanyDoesNotComeBackIntoItsPrivateChats() {
        var o = office();
        var channel = o.ann().channel("PRIVATE", "Team", o.bobId());
        o.ann().say(channel, "Hello");
        o.owner().who().delete("/api/members/" + o.owner().who().member(o.ann().who().email).get("id").asString()).ok();
        assertThat(o.ann().page(channel).status()).isIn(401, 403);
        // Somebody has to be able to add people.
        assertThat(o.bob().who().get("/api/chat/channels/" + channel).ok().body().get("mayManage").asBoolean()).isTrue();
        o.owner().who().post("/api/invitations", Map.of("email", o.ann().who().email, "roleId", o.owner().who().roleId("Staff"))).ok();
        var again = new Browser();
        again.email = o.ann().who().email;
        again.post("/api/auth/sign-in", Map.of("email", again.email, "password", PASSWORD));
        again.post("/api/auth/invitation/accept", Map.of("token", emailedToken(again.email), "name", "Ann", "password", PASSWORD)).ok();
        new ChatDesk(again).page(channel).is(404);
    }

    @Test
    void losingTheRightToUseChatEndsTheOpenPage() {
        var o = office();
        try (var ann = o.ann().listen(port)) {
            everything().sql("DELETE FROM platform.role_permission p USING platform.role r WHERE r.id = p.role_id AND r.name = 'Staff' AND p.permission = 'chat.message.create' AND r.company_id = ?::uuid").param(o.owner().who().companyId().toString()).update();
            ChatDesk.until(() -> ann.ended);
        }
        o.ann().who().get("/api/chat/home").is(403);
        o.ann().who().get("/api/chat/live").is(403);
    }

    @Test
    void anotherCompanyKnowsNothing() {
        var o = office();
        var channel = o.owner().channel("PUBLIC", "general");
        var message = o.owner().sayId(channel, SECRET);
        var stranger = new ChatDesk(signUp("Strangers"));
        stranger.page(channel).is(404);
        stranger.who().get("/api/chat/messages/" + message + "/thread").is(404);
        assertThat(stranger.search(SECRET)).isEmpty();
        stranger.who().post("/api/chat/direct", Map.of("people", List.of(o.annId()))).is(422);
        try (var ear = stranger.listen(port); var ann = o.ann().listen(port)) {
            o.owner().say(channel, "More");
            ChatDesk.until(() -> ann.hears(channel));
            assertThat(ear.hears(channel)).isFalse();
        }
    }

    @Test
    void aSharedRecordOpensOnlyForThoseWhoMaySeeIt() {
        var o = office();
        // Staff see notes of their own only.
        var note = o.ann().who().post("/api/records/chat.note", Map.of("name", SECRET + " budget", "text", "Numbers")).ok().body().get("id").asString();
        var channel = o.ann().channel("PUBLIC", "talk", o.bobId());
        var message = o.ann().sayId(channel, "Look", "links", List.of(Map.of("type", "chat.note", "id", note)));
        assertThat(o.ann().who().get("/api/chat/messages/" + message + "/cards").ok().body().get(0).get("name").asString()).isEqualTo(SECRET + " budget");
        var hidden = o.bob().who().get("/api/chat/messages/" + message + "/cards").ok().body();
        assertThat(hidden.get(0).get("open").asBoolean()).isFalse();
        assertThat(hidden.toString()).doesNotContain(SECRET).doesNotContain(note);
        assertThat(o.bob().page(channel).ok().body().toString()).doesNotContain(note);
        o.bob().who().get("/api/records/chat.note/" + note).is(404);
        o.bob().who().get("/api/chat/about/chat.note/" + note).is(404);
        o.bob().trySay(channel, "Me too", "links", List.of(Map.of("type", "chat.note", "id", note))).is(404);
        // The record's own page lists only chats that the reader is in.
        var about = o.ann().who().post("/api/chat/channels", Map.of("kind", "PRIVATE", "name", "Budget talk", "people", List.of(o.bobId()), "recordType", "chat.note", "recordId", note)).ok().body().get("id").asString();
        assertThat(all(o.ann().who().get("/api/chat/about/chat.note/" + note).ok().body().get("chats"), "id")).containsExactly(about);
        assertThat(o.owner().who().get("/api/chat/about/chat.note/" + note).ok().body().get("chats")).isEmpty();
        assertThat(o.bob().who().get("/api/chat/channels/" + about + "/card").ok().body().get("open").asBoolean()).isFalse();
    }

    // Order

    @Test
    void theSameMessageSentAgainIsStoredOnce() throws Exception {
        var o = office();
        var channel = o.owner().channel("PUBLIC", "general");
        var message = ChatDesk.message("Only once");
        try (var pool = Executors.newFixedThreadPool(8)) {
            var answers = IntStream.range(0, 8).mapToObj(i -> pool.submit(() -> o.owner().who().post("/api/chat/channels/" + channel + "/messages", message).ok().body().get("id").asString())).toList();
            var ids = new HashSet<String>();
            for (var answer : answers) ids.add(answer.get());
            assertThat(ids).hasSize(1);
        }
        assertThat(o.owner().texts(channel)).containsExactly("Only once");
    }

    @Test
    void messagesSentAtOnceGetOneOrderForEveryone() throws Exception {
        var o = office();
        var channel = o.owner().channel("PRIVATE", "Busy", o.annId(), o.bobId());
        var desks = List.of(o.owner(), o.ann(), o.bob());
        var seen = new ArrayList<Long>();
        try (var pool = Executors.newFixedThreadPool(9); var ear = o.bob().listen(port)) {
            var sending = IntStream.range(0, 90).mapToObj(i -> pool.submit(() -> desks.get(i % 3).say(channel, "Message " + i))).toList();
            // Reads along like a browser does, and must never step over a number.
            long change = 0;
            for (int turn = 0; turn < 5000 && seen.size() < 90; turn++) {
                var next = o.bob().who().get("/api/chat/channels/" + channel + "/changes?after=" + change).ok().body();
                next.get("messages").forEach(m -> seen.add(m.get("seq").asLong()));
                change = next.get("change").asLong();
            }
            for (var one : sending) one.get();
            assertThat(ear.hears(channel)).isTrue();
        }
        assertThat(seen).containsExactlyElementsOf(LongStream.rangeClosed(1, 90).boxed().toList());
        assertThat(o.ann().texts(channel)).isEqualTo(o.bob().texts(channel)).hasSize(50);
        assertThat(o.owner().page(channel).ok().body().get("older").asBoolean()).isTrue();
        var middle = o.owner().who().get("/api/chat/channels/" + channel + "/messages?around=40").ok().body();
        assertThat(middle.get("messages").get(0).get("seq").asLong()).isEqualTo(16);
        assertThat(middle.get("older").asBoolean() && middle.get("newer").asBoolean()).isTrue();
        assertThat(o.owner().who().get("/api/chat/channels/" + channel + "/messages?after=65").ok().body().get("messages")).hasSize(25);
    }

    @Test
    void twoPeopleWhoWriteToEachOtherAtOnceGetOneChat() throws Exception {
        var o = office();
        try (var pool = Executors.newFixedThreadPool(6)) {
            var ids = new HashSet<String>();
            var asking = IntStream.range(0, 6).mapToObj(i -> pool.submit(() -> i % 2 == 0 ? o.ann().direct(o.bobId()) : o.bob().direct(o.annId()))).toList();
            for (var id : asking) ids.add(id.get());
            assertThat(ids).hasSize(1);
        }
    }

    // Talking

    @Test
    void threadsMentionsReactionsEditsAndDeletes() {
        var o = office();
        var channel = o.owner().channel("PUBLIC", "general", o.annId(), o.bobId());
        var root = o.ann().sayId(channel, "Question");
        assertThat(o.bob().row(channel).get("unread").asInt()).isEqualTo(1);
        var answer = o.owner().sayId(channel, "Answer for @Staff person", "replyTo", root, "mentions", List.of(o.bobId()));
        assertThat(o.bob().row(channel).get("unread").asInt()).as("answers do not count for the channel").isEqualTo(1);
        assertThat(List.of(o.ann().home().get("threads").asInt(), o.bob().home().get("threads").asInt(), o.owner().home().get("threads").asInt())).containsExactly(1, 1, 0);
        var thread = o.ann().who().get("/api/chat/messages/" + answer + "/thread").ok().body();
        assertThat(thread.get("root").get("replies").asInt()).isEqualTo(1);
        assertThat(all(thread.get("replies"), "id")).containsExactly(answer);
        o.ann().who().put("/api/chat/messages/" + root + "/thread", Map.of("read", 2)).ok();
        assertThat(o.ann().home().get("threads").asInt()).isZero();
        o.ann().trySay(channel, "Deeper", "replyTo", answer).is(422);

        o.bob().who().put("/api/chat/messages/" + root + "/reactions", Map.of("emoji", "👍", "on", true)).ok();
        o.bob().who().put("/api/chat/messages/" + root + "/reactions", Map.of("emoji", "👍", "on", true)).ok();
        o.bob().who().put("/api/chat/messages/" + root + "/reactions", Map.of("emoji", "<b>", "on", true)).is(422);
        assertThat(o.ann().page(channel).ok().body().get("messages").get(0).get("reactions").get(0).get("count").asInt()).isEqualTo(1);

        long before = o.ann().page(channel).ok().body().get("change").asLong();
        o.bob().who().put("/api/chat/messages/" + root, Map.of("text", "Mine now")).is(403);
        assertThat(o.ann().who().put("/api/chat/messages/" + root, Map.of("text", "Better question")).ok().body().get("edited").asBoolean()).isTrue();
        o.owner().who().delete("/api/chat/messages/" + root).is(403);
        o.ann().who().delete("/api/chat/messages/" + root).ok();
        var changes = o.bob().who().get("/api/chat/channels/" + channel + "/changes?after=" + before).ok().body().get("messages");
        assertThat(changes).hasSize(1);
        assertThat(changes.get(0).get("deleted").asBoolean()).isTrue();
        assertThat(changes.get(0).get("text").asString()).isEmpty();
        assertThat(everything().sql("SELECT text FROM chat.message WHERE id = ?::uuid").param(root).query(String.class).single()).isEmpty();
        assertThat(o.ann().search("question")).isEmpty();
        o.ann().who().put("/api/chat/messages/" + root, Map.of("text", "Back")).is(409);
    }

    @Test
    void announcementsReachEveryoneAndOnlyManagersStartThem() {
        var o = office();
        o.ann().who().post("/api/chat/channels", Map.of("kind", "ANNOUNCEMENT", "name", "news")).is(403);
        var news = o.owner().channel("ANNOUNCEMENT", "news");
        var message = o.owner().sayId(news, "We are open");
        assertThat(o.ann().row(news).get("unread").asInt()).isEqualTo(1);
        o.ann().trySay(news, "Me too").is(403);
        o.ann().say(news, "Good", "replyTo", message);
        o.ann().who().put("/api/chat/messages/" + message + "/pinned", Map.of("on", true)).is(403);
        var late = new ChatDesk(addMember(o.owner().who(), "Staff"));
        assertThat(late.row(news)).isNotNull();
        o.ann().who().post("/api/chat/channels/" + news + "/leave").ok();
        assertThat(o.ann().row(news)).as("whoever left stays out").isNull();
    }

    @Test
    void peopleOfAChannel() {
        var o = office();
        var open = o.ann().channel("PUBLIC", "general");
        o.owner().who().post("/api/chat/channels", Map.of("kind", "PUBLIC", "name", "General")).is(422);
        o.ann().channel("PRIVATE", "general");
        assertThat(o.bob().row(open)).isNull();
        assertThat(all(o.bob().who().get("/api/chat/browse?search=gen").ok().body(), "id")).containsExactly(open);
        o.bob().trySay(open, "Hello").is(403);
        o.bob().who().post("/api/chat/channels/" + open + "/join").ok();
        o.bob().say(open, "Hello");
        o.bob().who().put("/api/chat/channels/" + open, Map.of("name", "mine")).is(403);
        o.ann().who().post("/api/chat/channels/" + open + "/leave").ok();
        assertThat(o.bob().who().get("/api/chat/channels/" + open).ok().body().get("mayManage").asBoolean()).as("the last one gets the keys").isTrue();
        o.bob().who().post("/api/chat/channels/" + open + "/archive", Map.of("on", true)).ok();
        o.bob().trySay(open, "Too late").is(403);

        var group = o.ann().direct(o.bobId(), o.ownerId());
        assertThat(o.bob().row(group).get("kind").asString()).isEqualTo("GROUP");
        o.ann().who().delete("/api/chat/channels/" + group + "/people/" + o.bobId()).is(403);
        var alone = o.ann().direct();
        assertThat(alone).isEqualTo(o.ann().direct());
        o.ann().say(alone, "Note to myself");
        assertThat(o.bob().row(o.ann().direct(o.bobId()))).as("an empty direct chat is not shown to the other").isNull();
    }

    @Test
    void theChannelExplainsWhoCanReadIt() {
        var o = office();
        var channel = o.ann().channel("PRIVATE", "Team", o.bobId());
        var why = o.bob().who().get("/api/chat/channels/" + channel + "/access").ok().body();
        assertThat(why.get("summary").asString()).isEqualTo("Only the people listed here can read this channel.");
        assertThat(all(why.get("people"), "why")).hasSize(2).anyMatch(w -> w.startsWith("Started this chat on")).anyMatch(w -> w.startsWith("Added by Staff person on"));
        assertThat(why.get("rules").toString()).contains("Owners and administrators");
        var open = o.ann().channel("PUBLIC", "general");
        assertThat(o.owner().who().get("/api/chat/channels/" + open + "/access").ok().body().get("people")).hasSize(3);
    }

    @Test
    void savedAndPinnedMessages() {
        var o = office();
        var channel = o.owner().channel("PRIVATE", "Team", o.annId());
        var message = o.owner().sayId(channel, "Keep this");
        o.ann().who().put("/api/chat/messages/" + message + "/saved", Map.of("on", true)).ok();
        o.ann().who().put("/api/chat/messages/" + message + "/pinned", Map.of("on", true)).ok();
        assertThat(o.ann().who().get("/api/chat/saved").ok().body()).hasSize(1);
        assertThat(o.owner().who().get("/api/chat/saved").ok().body()).as("saving is private").isEmpty();
        assertThat(o.owner().page(channel).ok().body().get("messages").get(0).get("saved").asBoolean()).isFalse();
        assertThat(o.owner().who().get("/api/chat/channels/" + channel + "/pinned").ok().body()).hasSize(1);
        o.owner().who().delete("/api/chat/channels/" + channel + "/people/" + o.annId()).ok();
        assertThat(o.ann().who().get("/api/chat/saved").ok().body()).as("gone with the access").isEmpty();
    }

    @Test
    void searchFindsWordsAndFilesInOwnChatsOnly() {
        var o = office();
        var channel = o.ann().channel("PRIVATE", "Team", o.bobId());
        o.ann().say(channel, "The 100% cotton shirts\nare here");
        var file = o.ann().who().upload("/api/chat/channels/" + channel + "/files", "shirts list.txt", "x".getBytes()).ok().body().get("id").asString();
        assertThat(o.ann().search("shirts")).as("a file that was not sent yet").hasSize(1);
        o.ann().say(channel, "", "files", List.of(file));
        assertThat(o.bob().search("SHIRTS")).hasSize(2);
        assertThat(o.bob().search("100%").get(0).get("snippet").asString()).isEqualTo("The 100% cotton shirts are here");
        assertThat(o.bob().search("0_%")).isEmpty();
        assertThat(o.owner().search("shirts")).isEmpty();
        o.bob().who().post("/api/chat/search", Map.of("text", "s")).is(422);
    }

    // Files

    @Test
    void filesFollowTheirMessage() {
        var o = office();
        var channel = o.ann().channel("PRIVATE", "Team", o.bobId());
        var files = "/api/chat/channels/" + channel + "/files";
        o.ann().who().upload(files, "tool.exe", "MZ".getBytes()).is(422);
        o.ann().who().upload(files, "fake.png", "<script>".getBytes()).is(422);
        o.ann().who().upload(files, "page.html", "<b>".getBytes()).is(422);
        var picture = o.ann().who().upload(files, "a.png", PICTURE).ok().body().get("id").asString();
        var voice = o.ann().who().upload(files + "?seconds=12", "voice.webm", new byte[] {0x1a, 0x45, (byte) 0xdf, (byte) 0xa3, 1}).ok().body().get("id").asString();
        o.bob().who().get("/api/chat/files/" + picture).is(404);
        o.bob().trySay(channel, "Not mine", "files", List.of(picture)).is(422);
        var sent = o.ann().say(channel, "", "files", List.of(picture, voice));
        assertThat(all(sent.get("files"), "look")).containsExactlyInAnyOrder("IMAGE", "VOICE");
        var shown = o.bob().who().download("GET", "/api/chat/files/" + picture + "?preview=true", null);
        assertThat(shown.body()).isEqualTo(PICTURE);
        assertThat(shown.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(shown.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(shown.headers().firstValue("Content-Security-Policy").orElse("")).contains("default-src 'none'");
        assertThat(o.bob().who().download("GET", "/api/chat/files/" + picture, null).headers().firstValue("Content-Disposition").orElse("")).startsWith("attachment");
        o.ann().who().delete("/api/chat/messages/" + sent.get("id").asString()).ok();
        o.bob().who().get("/api/chat/files/" + picture).is(404);
        assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE kind = 'chat_file_gone' AND payload->>'file' IN (?, ?)").params(picture, voice).query(Long.class).single()).isEqualTo(2);
        worker.runWaiting();

        var forgotten = o.ann().who().upload(files, "b.txt", "x".getBytes()).ok().body().get("id").asString();
        everything().sql("UPDATE chat.file SET created_at = now() - interval '2 days' WHERE id = ?::uuid").param(forgotten).update();
        o.owner().who().daily();
        assertThat(everything().sql("SELECT count(*) FROM chat.file WHERE id = ?::uuid").param(forgotten).query(Long.class).single()).isZero();
    }

    // Alerts

    private List<String> told(ChatDesk who) { return all(who.notes().get("latest"), "text"); }

    @Test
    void alertsFollowTheChoiceOfEachPerson() {
        var o = office();
        var channel = o.owner().channel("PUBLIC", "general", o.annId(), o.bobId());
        o.ann().who().put("/api/chat/channels/" + channel + "/alerts", Map.of("alerts", "ALL")).ok();
        o.owner().say(channel, "To all");
        alertsNow();
        assertThat(told(o.ann())).containsExactly("Owner of Talkers wrote in #general");
        assertThat(told(o.bob())).as("mentions only, to begin with").isEmpty();
        o.owner().say(channel, "Still unread");
        alertsNow();
        assertThat(told(o.ann())).as("one alert until they have read it").hasSize(1);
        o.owner().say(channel, "@everyone look", "everyone", true);
        alertsNow();
        assertThat(told(o.ann())).as("a mention counts for more").hasSize(2);
        assertThat(told(o.bob())).containsExactly("Owner of Talkers mentioned you in #general");

        o.bob().who().put("/api/chat/channels/" + channel + "/read", Map.of("seq", 3)).ok();
        assertThat(o.bob().row(channel).get("mentions").asInt()).isZero();
        o.bob().who().put("/api/chat/channels/" + channel + "/alerts", Map.of("alerts", "NOTHING")).ok();
        o.owner().say(channel, "@Bob", "mentions", List.of(o.bobId()));
        alertsNow();
        assertThat(told(o.bob())).hasSize(1);
        assertThat(o.bob().row(channel).get("mentions").asInt()).as("no alert, but the list still shows it").isEqualTo(1);
        o.bob().who().put("/api/chat/channels/" + channel + "/alerts", Map.of("alerts", "ALL", "mutedUntil", OffsetDateTime.now().plusHours(1).toString())).ok();
        o.owner().say(channel, "Muted", "mentions", List.of(o.bobId()));
        alertsNow();
        assertThat(told(o.bob())).hasSize(1);
        o.bob().who().put("/api/chat/channels/" + channel + "/alerts", Map.of("alerts", "ALL", "mutedUntil", OffsetDateTime.now().minusHours(1).toString())).ok();
        o.owner().say(channel, "Back", "mentions", List.of(o.bobId()));
        alertsNow();
        assertThat(told(o.bob())).hasSize(2);
    }

    @Test
    void readOrDeletedMessagesGiveNoAlert() {
        var o = office();
        var direct = o.ann().direct(o.bobId());
        o.ann().say(direct, "Seen at once");
        o.bob().who().put("/api/chat/channels/" + direct + "/read", Map.of("seq", 1)).ok();
        alertsNow();
        assertThat(told(o.bob())).isEmpty();
        var oops = o.ann().sayId(direct, "Oops");
        o.ann().who().delete("/api/chat/messages/" + oops).ok();
        alertsNow();
        assertThat(told(o.bob())).isEmpty();
        o.ann().say(direct, "Again");
        alertsNow();
        assertThat(told(o.bob())).containsExactly("Staff person wrote to you");
    }

    @Test
    void quietHoursHoldAlertsBackAndLoseNone() {
        var o = office();
        var direct = o.ann().direct(o.bobId());
        // A zone where it is between 01:00 and 23:00 now, so the hours around now lie on one day.
        var zone = java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC).getHour() < 2 ? "Asia/Dhaka" : java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC).getHour() > 20 ? "America/Lima" : "UTC";
        var local = java.time.ZonedDateTime.now(java.time.ZoneId.of(zone));
        var hours = java.time.format.DateTimeFormatter.ofPattern("HH:mm");
        o.bob().who().put("/api/chat/quiet", Map.of("from", local.minusHours(1).format(hours), "to", local.plusHours(2).format(hours), "timeZone", zone)).ok();
        o.ann().say(direct, "Shh");
        alertsNow();
        assertThat(told(o.bob())).isEmpty();
        var due = everything().sql("SELECT due_at FROM chat.alert WHERE user_id = ?::uuid").param(o.bobId()).query(OffsetDateTime.class).single();
        assertThat(Duration.between(OffsetDateTime.now(), due)).isBetween(Duration.ofMinutes(118), Duration.ofMinutes(121));
        o.bob().who().put("/api/chat/quiet", Map.of("timeZone", zone)).ok();
        alertsNow();
        assertThat(told(o.bob())).containsExactly("Staff person wrote to you");
        o.bob().who().put("/api/chat/quiet", Map.of("from", "22:00", "to", "07:00", "timeZone", "Mars/Base")).is(422);
    }

    @Test
    void quietHoursFollowTheClockOfThePerson() {
        // Over midnight, and on the night when London puts the clock forward.
        assertThat(everything().sql("SELECT chat.quiet_until('22:00', '07:00', 'Asia/Dhaka', '2026-05-01T17:00Z') = '2026-05-02T01:00Z'").query(Boolean.class).single()).isTrue();
        assertThat(everything().sql("SELECT chat.quiet_until('22:00', '07:00', 'Asia/Dhaka', '2026-05-01T20:00Z') = '2026-05-02T01:00Z'").query(Boolean.class).single()).isTrue();
        assertThat(everything().sql("SELECT chat.quiet_until('22:00', '07:00', 'Asia/Dhaka', '2026-05-01T02:00Z') IS NULL").query(Boolean.class).single()).isTrue();
        assertThat(everything().sql("SELECT chat.quiet_until('22:00', '07:00', 'Europe/London', '2026-03-28T23:00Z') = '2026-03-29T06:00Z'").query(Boolean.class).single()).isTrue();
    }

    // Making something of a message

    @Test
    void aMessageBecomesANoteOrATask() {
        var o = office();
        var channel = o.ann().channel("PRIVATE", "Team", o.bobId());
        var message = o.ann().sayId(channel, "Call the printer");
        o.ann().who().post("/api/chat/messages/" + message + "/make", Map.of("kind", "TASK", "title", "Call the printer", "text", "Before noon", "assignee", o.bobId())).ok();
        var card = o.bob().who().get("/api/chat/messages/" + message + "/cards").ok().body().get(0);
        assertThat(card.get("made").asString()).isEqualTo("TASK");
        assertThat(card.get("name").asString()).isEqualTo("Call the printer");
        assertThat(told(o.bob())).contains("Staff person gave you a task: Call the printer");
        assertThat(o.bob().who().get("/api/records/chat.note/" + card.get("id").asString()).ok().body().toString()).contains("Before noon");
        o.ann().who().post("/api/chat/messages/" + message + "/make", Map.of("kind", "NOTE", "title", "Printer")).ok();
        assertThat(o.ann().who().get("/api/chat/messages/" + message + "/cards").ok().body()).hasSize(2);
        o.ann().who().post("/api/chat/messages/" + message + "/make", Map.of("kind", "CAKE", "title", "Printer")).is(422);
    }

    @Test
    void typingIsPassedOnAndNotKept() {
        var o = office();
        var channel = o.ann().channel("PRIVATE", "Team", o.bobId());
        try (var bob = o.bob().listen(port); var ann = o.ann().listen(port)) {
            o.ann().who().post("/api/chat/channels/" + channel + "/typing", Map.of()).ok();
            ChatDesk.until(() -> bob.hears("TYPING"));
            assertThat(ann.hears("TYPING")).isFalse();
        }
    }

    @Test
    void votesListsAndMessagesForLater() {
        var owner = signUp("Votes");
        var bo = addMember(owner, "Staff");
        var eve = addMember(owner, "Staff");
        var a = new ChatDesk(owner);
        var channel = a.channel("PRIVATE", "Plans", bo.me().get("userId").asString());
        var base = "/api/chat/channels/" + channel;
        var ask = new java.util.HashMap<String, Object>(Map.of("clientId", java.util.UUID.randomUUID(), "kind", "POLL", "question", "Where do we eat?", "options", List.of("Here", "here ", "There")));
        owner.post(base + "/polls", ask).is(422);
        ask.put("options", List.of("Here", " There ", ""));
        var poll = owner.post(base + "/polls", ask).ok().body();
        assertThat(owner.post(base + "/polls", ask).ok().body().get("id")).isEqualTo(poll.get("id"));
        var message = "/api/chat/messages/" + poll.get("id").asString();
        String here = poll.get("poll").get("options").get(0).get("id").asString(), there = poll.get("poll").get("options").get(1).get("id").asString();
        assertThat(poll.get("poll").get("options")).hasSize(2);
        bo.put(message + "/vote", Map.of("option", here, "on", true)).ok();
        var after = bo.put(message + "/vote", Map.of("option", there, "on", true)).ok().body().get("poll");
        // One answer each: the second takes the place of the first.
        assertThat(after.get("options").get(0).get("votes").asInt()).isZero();
        assertThat(after.get("options").get(1).get("votes").asInt()).isEqualTo(1);
        assertThat(after.get("options").get(1).get("people")).hasSize(1);
        eve.put(message + "/vote", Map.of("option", here, "on", true)).is(404);
        bo.put(message + "/closed", Map.of("closed", true)).is(403);
        owner.put(message + "/closed", Map.of("closed", true)).ok();
        bo.put(message + "/vote", Map.of("option", here, "on", true)).is(409);

        ask.putAll(Map.of("clientId", java.util.UUID.randomUUID(), "secret", true, "many", true));
        var secret = owner.post(base + "/polls", ask).ok().body();
        var path = "/api/chat/messages/" + secret.get("id").asString();
        for (int i = 0; i < 2; i++) after = bo.put(path + "/vote", Map.of("option", secret.get("poll").get("options").get(i).get("id").asString(), "on", true)).ok().body().get("poll");
        assertThat(after.get("voters").asInt()).isEqualTo(1);
        assertThat(after.get("options").get(0).get("votes").asInt() + after.get("options").get(1).get("votes").asInt()).isEqualTo(2);
        assertThat(after.get("options").get(0).get("people")).isEmpty();

        // Anybody can tick a shared list, and anybody can take the tick away.
        ask.putAll(Map.of("clientId", java.util.UUID.randomUUID(), "kind", "LIST", "options", List.of("Buy cups")));
        var list = owner.post(base + "/polls", ask).ok().body();
        path = "/api/chat/messages/" + list.get("id").asString();
        var cups = list.get("poll").get("options").get(0).get("id").asString();
        bo.put(path + "/vote", Map.of("option", cups, "on", true)).ok();
        assertThat(owner.put(path + "/vote", Map.of("option", cups, "on", false)).ok().body().get("poll").get("options").get(0).get("votes").asInt()).isZero();
        owner.delete(path).ok();
        assertThat(everything().sql("SELECT count(*) FROM chat.poll_option WHERE message_id = ?::uuid").param(list.get("id").asString()).query(Long.class).single()).isZero();

        bo.post(base + "/later", Map.of("text", "Too late", "at", java.time.OffsetDateTime.now().minusMinutes(1).toString())).is(422);
        eve.post(base + "/later", Map.of("text", "Hello", "at", java.time.OffsetDateTime.now().plusHours(1).toString())).is(404);
        bo.post(base + "/later", Map.of("text", "Good morning all", "at", java.time.OffsetDateTime.now().plusHours(1).toString())).ok();
        bo.post(base + "/later", Map.of("text", "Never sent", "at", java.time.OffsetDateTime.now().plusHours(2).toString())).ok();
        assertThat(owner.get(base + "/later").ok().body()).isEmpty();
        var waiting = bo.get(base + "/later").ok().body();
        assertThat(waiting).hasSize(2);
        owner.delete("/api/chat/later/" + waiting.get(1).get("id").asString()).is(404);
        bo.delete("/api/chat/later/" + waiting.get(1).get("id").asString()).ok();
        assertThat(a.texts(channel)).doesNotContain("Good morning all");
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'chat.later'").update();
        worker.runWaiting();
        worker.runWaiting();
        assertThat(a.texts(channel)).containsOnlyOnce("Good morning all").doesNotContain("Never sent");
        assertThat(bo.get(base + "/later").ok().body()).isEmpty();
    }

    @Test
    void everybodyReadsTheNewsAndTheWriterSeesWhoConfirmed() {
        var o = office();
        var post = Fill.add(o.owner().who(), "chat.news", Map.of("title", "New fire exit", "text", "Use the left door.", "confirm", true));
        var ann = o.ann().who();
        assertThat(ann.get("/api/news").ok().body()).isEmpty();
        ann.post("/api/news/" + post + "/confirm").is(404);
        ann.get("/api/records/chat.news/" + post).is(403);
        o.owner().who().post("/api/records/chat.news/" + post + "/actions/publish").ok();
        var story = ann.get("/api/news").ok().body().get(0);
        assertThat(story.get("title").asString()).isEqualTo("New fire exit");
        assertThat(story.get("read").asBoolean()).isFalse();
        ann.post("/api/news/read").ok();
        ann.post("/api/news/" + post + "/confirm").ok();
        story = ann.get("/api/news").ok().body().get(0);
        assertThat(story.get("read").asBoolean()).isTrue();
        assertThat(story.get("confirmedAt").isNull()).isFalse();
        ann.get("/api/news/" + post + "/readers").is(403);
        var readers = o.owner().who().get("/api/news/" + post + "/readers").ok().body();
        assertThat(readers).hasSize(3);
        assertThat(readers.get(2).get("confirmedAt").isNull()).isFalse();
        assertThat(readers.get(1).get("confirmedAt").isNull()).isTrue();
        o.owner().who().post("/api/records/chat.news/" + post + "/actions/end").ok();
        assertThat(ann.get("/api/news").ok().body()).isEmpty();
        assertThat(ann.get("/api/news/colleagues").ok().body()).hasSize(3);
        assertThat(ann.get("/api/news/colleagues?search=nobodyatall").ok().body()).isEmpty();
    }

    // Keeping and legal requests

    @Test
    void oldMessagesGoUnlessSomebodyIsUnderAHold() {
        var o = office();
        var channel = o.owner().channel("PRIVATE", "Old talk", o.annId());
        var other = o.owner().direct(o.bobId());
        var file = o.ann().who().upload("/api/chat/channels/" + channel + "/files", "a.txt", "x".getBytes()).ok().body().get("id").asString();
        o.ann().say(channel, "Long ago", "files", List.of(file));
        o.owner().say(other, "Hello Bob");
        everything().sql("UPDATE chat.message SET created_at = now() - interval '100 days' WHERE channel_id IN (?::uuid, ?::uuid)").params(channel, other).update();
        o.ann().say(channel, "Today");
        o.ann().who().post("/api/records/chat.keep_rule", Map.of("name", "Mine", "chats", "ALL", "days", 90)).is(403);
        o.owner().who().post("/api/records/chat.keep_rule", Map.of("name", "Now", "chats", "ALL", "days", 1)).is(422);
        Fill.add(o.owner().who(), "chat.keep_rule", Map.of("name", "Quarter", "chats", "ALL", "days", 90));
        var hold = Fill.add(o.owner().who(), "chat.hold", Map.of("name", "Court case", "personId", o.annId()));
        o.owner().who().daily();
        assertThat(o.ann().texts(channel)).contains("Long ago");
        assertThat(o.owner().texts(other)).doesNotContain("Hello Bob");
        o.owner().who().post("/api/records/chat.hold/" + hold + "/archive").ok();
        o.owner().who().daily();
        assertThat(o.ann().texts(channel)).contains("Today").doesNotContain("Long ago");
        assertThat(everything().sql("SELECT count(*) FROM chat.file WHERE id = ?::uuid").param(file).query(Long.class).single()).isZero();
    }

    @Test
    void chatsOfOthersAreReadOnlyWithTheYesOfASecondPerson() {
        var o = office();
        var owner = o.owner().who();
        var channel = o.ann().channel("PRIVATE", "Secret", o.bobId());
        o.ann().say(channel, "=The plan");
        var hidden = o.owner().channel("PRIVATE", "Without Ann", o.bobId());
        o.owner().say(hidden, "Not about her");
        var role = owner.post("/api/roles", Map.of("name", "Second", "permissions", Map.of("chat.evidence.view", "ALL", "chat.evidence.edit", "ALL", "chat.message.create", "ALL"))).ok().body().get("id").asString();
        var second = addMember(owner, "Second");
        var day = java.time.LocalDate.now().toString();
        var id = Fill.add(owner, "chat.evidence", Map.of("name", "Case 7", "personId", o.annId(), "fromDate", java.time.LocalDate.now().minusDays(1).toString(), "toDate", java.time.LocalDate.now().plusDays(1).toString(), "reason", "A complaint"));
        var path = "/api/chat/evidence/" + id;
        owner.get(path).is(409);
        owner.post("/api/records/chat.evidence/" + id + "/actions/agree").is(403);
        o.ann().who().get(path).is(403);
        second.post("/api/records/chat.evidence/" + id + "/actions/agree").ok();
        second.get(path).is(403);
        var text = new String(owner.download("GET", path, null).body(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(text).contains("\"'=The plan\"").contains("Secret").doesNotContain("Not about her");
        assertThat(everything().sql("SELECT count(*) FROM platform.record_history WHERE record_id = ?::uuid AND action = 'chats downloaded'").param(id).query(Long.class).single()).isEqualTo(1);
        everything().sql("UPDATE chat.evidence SET open_until = current_date - 2 WHERE id = ?::uuid").param(id).update();
        owner.get(path).is(409);
    }

    @Test
    void whoWasAskedApprovesInTheChat() {
        var o = office();
        var channel = o.ann().channel("PRIVATE", "Team", o.bobId());
        var message = o.ann().sayId(channel, "Please look at this");
        o.ann().who().post("/api/chat/messages/" + message + "/make", Map.of("kind", "TASK", "title", "New rule", "assignee", o.bobId())).ok();
        var path = "/api/chat/messages/" + message + "/cards";
        var note = o.bob().who().get(path).ok().body().get(0);
        assertThat(note.get("approval").isNull()).isTrue();
        everything().sql("INSERT INTO platform.approval (company_id, record_type, record_id, title, approver_id, requester_id, own_ok) VALUES (?, 'chat.note', ?::uuid, 'New rule', ?::uuid, ?::uuid, false)").params(o.ann().who().companyId(), note.get("id").asString(), o.bobId(), o.ann().who().me().get("userId").asString()).update();
        assertThat(o.ann().who().get(path).ok().body().get(0).get("approval").isNull()).as("nobody approves their own").isTrue();
        var asked = o.bob().who().get(path).ok().body().get(0).get("approval").asString();
        o.bob().who().post("/api/approvals/" + asked, Map.of("approve", false, "note", "")).is(422);
        o.bob().who().post("/api/approvals/" + asked, Map.of("approve", true)).ok();
        assertThat(o.bob().who().get(path).ok().body().get(0).get("approval").isNull()).isTrue();
    }
}
