package com.modulyard;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class ChatFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var desk = new ChatDesk(owner);
        // Alerts and mentions need a second person, whose invitation is accepted in the same browser.
        var email = IntegrationTest.newEmail();
        owner.post("/api/invitations", Map.of("email", email, "roleId", owner.roleId("Staff"))).ok();
        owner.post("/api/auth/invitation/accept", Map.of("token", IntegrationTest.emailedToken(email), "name", "Chat person", "password", IntegrationTest.PASSWORD)).ok();
        var other = desk.id();
        owner.post("/api/auth/sign-in", Map.of("email", owner.email, "password", IntegrationTest.PASSWORD)).ok();
        var channel = desk.channel("PRIVATE", "Secret", other);
        var file = owner.upload("/api/chat/channels/" + channel + "/files", "a.txt", "text".getBytes()).ok().body().get("id").asString();
        var message = desk.sayId(channel, "Hello @Chat person", "mentions", List.of(other), "files", List.of(file));
        desk.say(channel, "An answer", "replyTo", message);
        owner.put("/api/chat/messages/" + message + "/reactions", Map.of("emoji", "👍", "on", true)).ok();
        owner.put("/api/chat/messages/" + message + "/saved", Map.of("on", true)).ok();
        owner.post("/api/chat/messages/" + message + "/make", Map.of("kind", "TASK", "title", "Do it")).ok();
        var places = List.of(java.util.UUID.randomUUID(), java.util.UUID.randomUUID());
        for (var place : places) owner.post("/api/chat/channels/" + channel + "/call", Map.of("place", place)).ok();
        var call = owner.get("/api/chat/channels/" + channel + "/call").ok().body().get("id").asString();
        owner.post("/api/chat/calls/" + call + "/notes", Map.of("place", places.get(0), "to", places.get(1), "body", Map.of("candidate", Map.of()))).ok();
        var poll = owner.post("/api/chat/channels/" + channel + "/polls", Map.of("clientId", java.util.UUID.randomUUID(), "kind", "POLL", "question", "Tea?", "options", List.of("Yes", "No"))).ok().body();
        owner.put("/api/chat/messages/" + poll.get("id").asString() + "/vote", Map.of("option", poll.get("poll").get("options").get(0).get("id").asString(), "on", true)).ok();
        owner.post("/api/chat/channels/" + channel + "/later", Map.of("text", "Good morning", "at", java.time.OffsetDateTime.now().plusDays(9).toString())).ok();
        Fill.add(owner, "chat.keep_rule", Map.of("name", "Years", "chats", "ALL", "days", 3650));
        Fill.add(owner, "chat.hold", Map.of("name", "Case 1", "personId", other));
        Fill.add(owner, "chat.evidence", Map.of("name", "Case 1", "personId", other, "fromDate", "2026-01-01", "toDate", "2026-01-31", "reason", "Court"));
        var news = Fill.add(owner, "chat.news", Map.of("title", "News", "text", "Text"));
        owner.post("/api/records/chat.news/" + news + "/actions/publish").ok();
        owner.post("/api/news/read").ok();
        owner.post("/api/chat/channels/" + channel + "/bots", Map.of("name", "Build server")).ok();
        owner.post("/api/chat/guests", Map.of("channel", channel, "email", IntegrationTest.newEmail(), "until", java.time.LocalDate.now().plusDays(5).toString())).ok();
        owner.put("/api/chat/quiet", Map.of("from", "22:00", "to", "07:00", "timeZone", "Asia/Dhaka")).ok();
    }
}
