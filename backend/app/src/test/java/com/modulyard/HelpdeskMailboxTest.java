package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Mail of the help desk's mailbox becomes tickets. */
class HelpdeskMailboxTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void aMailBecomesATicket() throws Exception {
        var owner = signUp("Mail desk");
        try (var server = new MailServer("help" + System.nanoTime() + "@example.com")) {
            var mailbox = owner.post("/api/mailboxes", server.settings("helpdesk")).ok().body().get("id").asString();
            server.arrives(server.address, "The lamp is broken", "It does not light up");
            owner.post("/api/mailboxes/" + mailbox + "/check").ok();
            worker.runWaiting();
            assertThat(owner.get("/api/mailboxes/" + mailbox + "/mails").ok().body().get(0).get("outcome").asString()).isEqualTo("New ticket");
            assertThat(owner.post("/api/records/" + "helpdesk.ticket" + "/find", Map.of()).ok().body().toString()).contains("The lamp is broken");
        }
    }
}
