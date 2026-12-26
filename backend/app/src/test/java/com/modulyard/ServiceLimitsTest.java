package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ServiceLimitsTest extends IntegrationTest {

    @Autowired Connections connections;
    @Autowired JobWorker worker;

    private static Answer connect(Browser owner, String connector, String key, boolean backup) {
        return owner.post("/api/connections", Map.of("connector", connector, "backup", backup, "settings", Map.of("account", "a", "key", key)));
    }

    private static JsonNode service(Browser owner, int at) { return owner.get("/api/connections").ok().body().get("connections").get(at); }

    @Test
    void theBackupTakesOverWhenTheKeyFails() {
        var owner = signUp("Two services");
        connect(owner, "fake-sms", "k", true).is(422);
        var first = connect(owner, "fake-sms", "wrong-1", false).ok().body().get("id").asString();
        connect(owner, "fake-sms", "k2", false).is(409);
        connect(owner, "fake-sms", "k2", true).ok();
        connect(owner, "fake-payment", "k", false).ok();
        connect(owner, "fake-payment", "k", true).is(422);
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) {
            connections.queue(Connector.Kind.SMS, "send", Map.of("to", "123"), "one");
            // The service said no to this number: another one would say the same.
            connections.queue(Connector.Kind.SMS, "send", Map.of("to", "5000"), "two");
        }
        worker.runWaiting();
        var calls = owner.get("/api/connections/calls").ok().body();
        assertThat(calls).hasSize(2);
        for (var c : calls) assertThat(c.get("status").asString()).isEqualTo(c.get("reference").asString().equals("one") ? "done" : "refused");
        var sms = sms(owner, true);
        assertThat(sms.get("use").get("thisMonth").asInt()).isEqualTo(1);
        assertThat(sms(owner, false).get("stoppedAt").isNull()).isFalse();
        owner.delete("/api/connections/" + first).ok();
        assertThat(sms(owner, false).get("backup").asBoolean()).isFalse();
    }

    @Test
    void useIsCountedWarnedAboutAndLimited() {
        var owner = signUp("Careful with money");
        var id = connect(owner, "fake-sms", "k", false).ok().body().get("id").asString();
        owner.put("/api/connections/" + id + "/limits", Map.of("price", -1)).is(422);
        owner.put("/api/connections/" + id + "/limits", Map.of("price", 0.25, "warnAt", 1, "most", 2)).ok();
        owner.post("/api/connections/" + id + "/test").ok();
        for (int i = 0; i < 3; i++) {
            try (var ignored = Actor.enter(Actor.system(owner.companyId()))) { connections.queue(Connector.Kind.SMS, "send", Map.of("to", "123"), "n" + i); }
            worker.runWaiting();
        }
        var use = service(owner, 0).get("use");
        assertThat(use.get("thisMonth").asInt()).isEqualTo(2);
        assertThat(use.get("cost").asDouble()).isEqualTo(0.5);
        assertThat(owner.get("/api/connections/calls").ok().body().get(0).get("error").asString()).contains("limit of 2");
        assertThat(service(owner, 0).get("stoppedAt").isNull()).isTrue();
        assertThat(everything().sql("SELECT count(*) FROM platform.notification WHERE company_id = ? AND text LIKE '%was used once%'").param(owner.companyId()).query(Long.class).single()).isEqualTo(1);
        signUp("Nosy").put("/api/connections/" + id + "/limits", Map.of("most", 9)).is(404);
    }

    private static JsonNode sms(Browser owner, boolean backup) {
        for (var c : owner.get("/api/connections").ok().body().get("connections")) if (c.get("kind").asString().equals("SMS") && c.get("backup").asBoolean() == backup) return c;
        throw new AssertionError("Not connected");
    }
}
