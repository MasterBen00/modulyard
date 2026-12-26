package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A mailbox that is read, and files that land in the folder they were sent to. */
class FolderMailTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void filesOfAnEmailLandInTheirFolder() throws Exception {
        var owner = signUp("Post room");
        var d = new DocumentsDesk(owner);
        var folder = d.folder("Post", null);
        var at = "/api/m/documents/folders/" + folder + "/mail";
        assertThat(owner.post(at).status()).isEqualTo(409);
        try (var server = new MailServer("files" + System.nanoTime() + "@example.com")) {
            server.arrives(server.address, "Before", "Old mail stays where it is", "old.txt", "old".getBytes());
            var wrong = new HashMap<>(server.settings("documents"));
            wrong.put("password", "other");
            assertThat(owner.post("/api/mailboxes", wrong).status()).isEqualTo(422);
            var mailbox = owner.post("/api/mailboxes", server.settings("documents")).ok().body().get("id").asString();
            assertThat(owner.get("/api/mailboxes").ok().body().toString()).doesNotContain(MailServer.PASSWORD);
            var made = owner.post(at).ok().body();
            var to = made.get("address").asString();
            assertThat(to).startsWith("files").contains("+");

            server.arrives(to, "March", "Here they are", "march.txt", "Numbers of March".getBytes(), "run.exe", new byte[] {'M', 'Z'});
            server.arrives(server.address, "No folder", "Text", "lost.txt", "x".getBytes());
            server.arrives(server.address, "By subject [" + made.get("code").asString() + "]", "Text", "april.txt", "y".getBytes());
            owner.post("/api/mailboxes/" + mailbox + "/check").ok();
            worker.runWaiting();
            var mails = owner.get("/api/mailboxes/" + mailbox + "/mails").ok().body();
            assertThat(mails.size()).isEqualTo(3);
            assertThat(mails.get(2).get("outcome").asString()).startsWith("1 file put into Post. Not accepted: run.exe");
            assertThat(mails.get(1).get("outcome").asString()).startsWith("Left out");
            assertThat(d.found("march")).containsExactly("march");
            assertThat(d.found("april")).containsExactly("april");
            assertThat(d.found("lost")).isEmpty();
            assertThat(d.found("old")).isEmpty();

            // Read once only, and a new address ends the old one.
            assertThat(owner.post(at).ok().body().get("address").asString()).isNotEqualTo(to);
            server.arrives(to, "May", "Text", "may.txt", "z".getBytes());
            owner.post("/api/mailboxes/" + mailbox + "/check").ok();
            worker.runWaiting();
            assertThat(owner.get("/api/mailboxes/" + mailbox + "/mails").ok().body().size()).isEqualTo(4);
            assertThat(d.found("may")).isEmpty();
            assertThat(addMember(owner, "Staff").get("/api/mailboxes").status()).isEqualTo(403);

            var elsewhere = new HashMap<>(server.settings("documents"));
            elsewhere.put("password", "");
            elsewhere.put("host", "localhost");
            assertThat(owner.put("/api/mailboxes/" + mailbox, elsewhere).status()).isEqualTo(422);
            owner.delete("/api/mailboxes/" + mailbox).ok();
            assertThat(owner.get(at).ok().body().get("mailbox").asBoolean()).isFalse();
        }
    }
}
