package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.connections.OutsideWeb;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

class PushTest extends IntegrationTest {

    private static final String KEY = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4", AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

    @MockitoSpyBean OutsideWeb web;
    @Autowired Notifications notifications;
    @Autowired TransactionTemplate transaction;
    @Autowired com.modulyard.platform.internal.jobs.JobWorker worker;

    static Map<String, Object> device(String endpoint) { return Map.of("endpoint", endpoint, "publicKey", KEY, "auth", AUTH); }

    private void remind(Browser who, Notifications.Kind kind) {
        var user = everything().sql("SELECT user_id FROM platform.membership WHERE company_id = ? ORDER BY id LIMIT 1").param(who.companyId()).query(java.util.UUID.class).single();
        try (var ignored = Actor.enter(Actor.system(who.companyId()))) {
            transaction.executeWithoutResult(s -> notifications.remind(kind, List.of(user), "Call the customer", "contacts.contact", java.util.UUID.randomUUID()));
        }
        worker.runWaiting();
    }

    @Test
    void aNotificationReachesThePhoneUntilItIsGone() throws IOException {
        var sent = new CopyOnWriteArrayList<Map<String, String>>();
        var code = new java.util.concurrent.atomic.AtomicInteger(201);
        // Only our own device: other tests leave notices for other addresses in the queue.
        Mockito.doAnswer(c -> { sent.add(c.getArgument(1)); return new OutsideWeb.Reply(code.get(), "", new byte[0]); })
                .when(web).tell(ArgumentMatchers.eq("https://push.example.net/1"), ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.anyInt());
        var owner = signUp("Push");
        assertThat(owner.get("/api/push").ok().body().get("key").asString()).hasSize(87).startsWith("B");
        owner.post("/api/push", device("http://push.example.net/1")).is(422);
        owner.post("/api/push", device("https://push.example.net/1")).ok();
        owner.post("/api/push", device("https://push.example.net/1")).ok();
        var mine = owner.get("/api/push").ok().body().get("devices");
        assertThat(mine).hasSize(1);
        var id = mine.get(0).get("id").asString();

        remind(owner, Notifications.Kind.TASK);
        assertThat(sent).singleElement().satisfies(h -> assertThat(h).containsEntry("Content-Encoding", "aes128gcm").hasEntrySatisfying("Authorization", a -> assertThat(a).startsWith("vapid t=ey").contains(", k=B")));
        // The words wait in the queue, and the queue shows them to nobody else.
        owner.put("/api/notifications/push", Map.of("about", List.of("MENTION"))).ok();
        assertThat(owner.get("/api/notifications/push").ok().body()).hasSize(1);
        remind(owner, Notifications.Kind.TASK);
        assertThat(sent).hasSize(1);

        var other = signUp("Not mine");
        other.post("/api/push/" + id + "/test", Map.of()).is(404);
        other.delete("/api/push/" + id).ok();
        owner.post("/api/push/" + id + "/test", Map.of()).ok();
        assertThat(sent).hasSize(2);
        code.set(410);
        remind(owner, Notifications.Kind.MENTION);
        assertThat(owner.get("/api/push").ok().body().get("devices")).isEmpty();
    }
}
