package com.modulyard;

import static com.modulyard.LearningDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class LearningRequirementsTest extends IntegrationTest {
    @Test
    void aRoleIssueKeepsItsVersionCompletionAndExemptionWhenReissued() {
        var owner = signUp("Policy courses");
        var l = new LearningDesk(owner);
        owner.post("/api/roles", Map.of("name", "Policy learners", "permissions", Map.of("learning.own.edit", "ALL"))).ok();
        var learner = addMember(owner, "Policy learners");
        var second = addMember(owner, "Policy learners");
        var unrelated = addMember(owner, "Staff");
        var learnerId = learner.me().get("userId").asString();
        var secondId = second.me().get("userId").asString();
        var zone = ZoneId.of(owner.me().get("company").get("timeZone").asString());
        var today = LocalDate.now(zone);
        var role = owner.roleId("Policy learners");
        var firstLesson = page("Original policy");
        var course = l.course("Site policy", content(false, firstLesson));
        var register = API + "/courses/" + course + "/requirements";
        var request = with("role", role, "version", 1, "due", today.plusDays(5), "renewDays", 365);
        var first = owner.post(register, request).ok().body().get("id").asString();
        assertThat(owner.post(register, request).ok().body().get("id").asString()).isEqualTo(first);
        var firstEvidence = owner.get(register + "/" + first).ok().body();
        assertThat(firstEvidence).hasSize(2);
        assertThat(unrelated.get(MY + "/requirements").ok().body()).isEmpty();
        learner.get(register).is(403);
        learner.post(register, request).is(403);
        var exemption = register + "/" + first + "/people/" + secondId + "/exempt";
        second.post(exemption, Map.of("reason", "Self exemption")).is(403);
        owner.post(exemption, Map.of("reason", "Previously certified by training supervisor")).ok();
        owner.post(exemption, Map.of("reason", "Previously certified by training supervisor")).ok();
        assertThat(second.get(MY).ok().body().get("courses")).isEmpty();

        var original = person(firstEvidence, learnerId).get("enrolment").asString();
        read(learner, original, firstLesson);
        var completed = person(owner.get(register + "/" + first).ok().body(), learnerId);
        assertThat(completed.get("state").asString()).isEqualTo("COMPLETE");
        assertThat(completed.get("renewal").asString()).isEqualTo(LocalDate.parse(completed.get("completed").asString()).plusDays(365).toString());
        owner.post(register + "/" + first + "/people/" + learnerId + "/exempt", Map.of("reason", "Already complete")).is(409);
        var after = addMember(owner, "Policy learners");
        var afterId = after.me().get("userId").asString();
        assertThat(after.get(MY + "/requirements").ok().body()).isEmpty();

        var newLesson = page("Updated policy");
        l.publish(course, content(false, newLesson));
        var next = owner.post(register, with("role", role, "version", 2, "due", today.plusDays(10))).ok().body().get("id").asString();
        var evidence = owner.get(register + "/" + next).ok().body();
        assertThat(evidence).hasSize(3);
        assertThat(person(evidence, afterId).get("state").asString()).isEqualTo("OUTSTANDING");
        var updated = person(evidence, learnerId).get("enrolment").asString();
        assertThat(updated).isNotEqualTo(original);
        second.get(MY + "/" + updated).is(404);
        assertThat(person(owner.get(register + "/" + first).ok().body(), learnerId)).isEqualTo(completed);
        assertThat(person(owner.get(register + "/" + first).ok().body(), secondId).get("state").asString()).isEqualTo("EXEMPT");
        read(learner, updated, newLesson);
        assertThat(learner.get(MY + "/requirements").ok().body()).hasSize(2);
    }

    private static JsonNode person(JsonNode people, String user) {
        for (var person : people) if (person.get("user").asString().equals(user)) return person;
        throw new AssertionError("Learner was missing from the audience snapshot");
    }
}
