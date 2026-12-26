package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** A chat with a customer on the website is a ticket, and only what was said in it can be read with its address. */
class HelpChatTest extends IntegrationTest {

    private static final String OPEN = "/api/open/helpdesk/", CHATS = "/api/m/helpdesk/chats";
    @Autowired JobWorker worker;

    private HelpdeskDesk desk() {
        var d = new HelpdeskDesk(signUp("Chat company")).start();
        var settings = d.settings();
        settings.put("chatOpen", true);
        d.save(settings);
        return d;
    }

    private String hello(HelpdeskDesk d, String email, String text) {
        return new Browser().post(OPEN + d.owner.companyId() + "/chat", Map.of("name", "Rima Das", "email", email, "text", text, "page", "https://shop.example.test/lamps")).ok().body().get("token").asString();
    }

    private JsonNode talk(String token, boolean writing) { return new Browser().post(OPEN + "t/" + token + "/chat", Map.of("writing", writing)).ok().body(); }
    private static List<String> texts(JsonNode messages) { return messages.valueStream().map(m -> m.get("text").asString()).toList(); }
    private static int mails(String email) { return everything().sql("SELECT count(*)::int FROM platform.job WHERE kind = 'email' AND payload->>'to' = ?").param(email).query(Integer.class).single(); }
    private void later(HelpdeskDesk d) {
        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'helpdesk.chat_missed' AND company_id = ?::uuid").param(d.owner.companyId()).update();
        worker.runWaiting();
    }

    @Test
    void bothSidesTalkAndNothingIsLostWhenTheCustomerLeaves() {
        var d = desk();
        var email = newEmail();
        assertThat(new Browser().get(OPEN + d.owner.companyId() + "/chat").ok().body().get("here").asBoolean()).isFalse();
        var token = hello(d, email, "Do you have a green lamp?");
        assertThat(talk(token, true).get("here").asBoolean()).isFalse();

        var chat = d.owner.post(CHATS).ok().body().get(0);
        var ticket = chat.get("id").asString();
        assertThat(chat.get("here").asBoolean()).isTrue();
        assertThat(chat.get("writing").asBoolean()).isTrue();
        assertThat(chat.get("waits").asBoolean()).isTrue();
        assertThat(chat.get("page").asString()).isEqualTo("https://shop.example.test/lamps");

        d.owner.post("/api/m/helpdesk/tickets/" + ticket + "/note", Map.of("text", "HIDDEN note")).ok();
        d.owner.post("/api/m/helpdesk/tickets/" + ticket + "/here", Map.of("writing", true)).ok();
        assertThat(talk(token, false).get("typing").isNull()).isFalse();
        // The customer looks at the window, so nothing goes out by email.
        assertThat(d.reply(ticket, "Yes, two of them.", "WAITING").ok().body().has("sentTo")).isFalse();
        var seen = talk(token, false);
        assertThat(seen.get("here").asBoolean()).isTrue();
        assertThat(texts(seen.get("messages"))).containsExactly("Do you have a green lamp?", "Yes, two of them.");
        later(d);
        assertThat(mails(email)).isZero();

        // An answer that came just after the customer closed the window follows by email, once.
        d.reply(ticket, "Shall I keep one for you?", "WAITING").ok();
        later(d);
        later(d);
        assertThat(mails(email)).isEqualTo(1);

        everything().sql("UPDATE helpdesk.chat SET seen_at = now() - interval '5 minutes' WHERE ticket_id = ?::uuid").param(ticket).update();
        assertThat(d.reply(ticket, "I keep it until Friday.", "SOLVED").ok().body().get("sentTo").asString()).isEqualTo(email);
        assertThat(d.owner.post(CHATS).ok().body()).isEmpty();
        d.owner.delete(CHATS).ok();
        assertThat(new Browser().get(OPEN + d.owner.companyId() + "/chat").ok().body().get("here").asBoolean()).isFalse();
    }

    @Test
    void someoneElsesEmailAddressOpensNothing() {
        var d = desk();
        var email = newEmail();
        var real = d.ticket("My private matter", email);
        var token = hello(d, email, "Hello, it is me");
        assertThat(texts(talk(token, false).get("messages"))).containsExactly("Hello, it is me");
        var chat = d.owner.post(CHATS).ok().body().get(0).get("id").asString();
        d.owner.post("/api/m/helpdesk/tickets/" + real + "/merge", Map.of("into", chat)).is(422);
        d.owner.post("/api/m/helpdesk/tickets/" + chat + "/merge", Map.of("into", real)).ok();
        new Browser().post(OPEN + "t/" + token + "/chat", Map.of("writing", false)).is(404);
        new Browser().get(OPEN + "t/" + token).is(404);
    }

    @Test
    void theChatIsClosedUntilTheCompanyOpensIt() {
        var d = new HelpdeskDesk(signUp("No chat")).start();
        new Browser().get(OPEN + d.owner.companyId() + "/chat").is(404);
        new Browser().post(OPEN + d.owner.companyId() + "/chat", Map.of("name", "A", "email", newEmail(), "text", "Hi")).is(404);
        new Browser().post(CHATS).is(401);
    }
}
