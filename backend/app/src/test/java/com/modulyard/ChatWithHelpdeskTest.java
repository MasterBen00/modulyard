package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Apart from the other tests, as an app can have chats without tickets. */
class ChatWithHelpdeskTest extends IntegrationTest {

    @Test
    void aMessageBecomesATicketThatOthersInTheChatOpenOnlyWithTheirOwnRights() {
        var owner = new ChatDesk(signUp("Helpers"));
        var other = new ChatDesk(addMember(owner.who(), "Staff"));
        everything().sql("DELETE FROM platform.role_permission p USING platform.role r WHERE r.id = p.role_id AND r.name = 'Staff' AND p.permission LIKE 'helpdesk.%' AND r.company_id = ?::uuid").param(owner.who().companyId().toString()).update();
        var channel = owner.channel("PRIVATE", "Shop", other.id());
        var message = owner.sayId(channel, "The door is broken");
        assertThat(owner.who().get("/api/chat/make").ok().body().get("ticket").asBoolean()).isTrue();
        owner.who().post("/api/chat/messages/" + message + "/make", Map.of("kind", "TICKET", "title", "The door is broken", "text", "Since Monday")).ok();
        var card = owner.who().get("/api/chat/messages/" + message + "/cards").ok().body().get(0);
        assertThat(card.get("type").asString()).isEqualTo("helpdesk.ticket");
        assertThat(card.get("made").asString()).isEqualTo("TICKET");
        assertThat(other.who().get("/api/chat/make").ok().body().get("ticket").asBoolean()).isFalse();
        assertThat(other.who().get("/api/chat/messages/" + message + "/cards").ok().body().get(0).get("open").asBoolean()).isFalse();
        other.who().post("/api/chat/messages/" + message + "/make", Map.of("kind", "TICKET", "title", "x")).is(403);
    }
}
