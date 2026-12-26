package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Hours written down without a connection count once, however often the phone sends them. */
class TimePhoneTest extends IntegrationTest {

    private static final String PHONE = "/api/projects/phone";

    @Test
    void hoursFromThePhoneCountOnce() {
        var p = new ProjectsDesk(signUp("Phone hours"));
        var ida = addMember(p.owner, "Staff");
        var open = p.project("Open", Map.of());
        var task = p.task(open, "Draw", Map.of());
        p.project("Not hers", Map.of("members", List.of(Map.of("userId", p.me))));
        p.project("Finished", Map.of("state", "DONE"));
        var phone = ida.get(PHONE).ok().body();
        assertThat(phone.get("projects")).hasSize(1);
        assertThat(phone.get("projects").get(0).get("tasks").get(0).get("name").asString()).isEqualTo("Draw");

        var entry = new HashMap<String, Object>(Map.of("key", UUID.randomUUID().toString(), "date", phone.get("today").asString(), "projectId", open, "taskId", task, "hours", 1.5, "note", "In the train"));
        ida.post(PHONE, entry).ok();
        ida.post(PHONE, entry).ok();
        var entries = ida.get(PHONE).ok().body().get("entries");
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).get("key").asString()).isEqualTo(entry.get("key"));
        entry.putAll(Map.of("key", UUID.randomUUID().toString(), "hours", 23));
        ida.post(PHONE, entry).is(422);
        assertThat(p.owner.get(PHONE).ok().body().get("entries")).isEmpty();
        new Browser().get(PHONE).is(401);
    }
}
