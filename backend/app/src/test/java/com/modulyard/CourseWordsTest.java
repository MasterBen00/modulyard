package com.modulyard;

import static com.modulyard.LearningDesk.content;
import static com.modulyard.LearningDesk.lesson;
import static com.modulyard.LearningDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Captions of videos, and questions drafted from what a course says. */
class CourseWordsTest extends IntegrationTest {

    @Test
    void captionsAreCheckedAndQuestionsAreOnlyDrafts() {
        var d = new LearningDesk(signUp("Words"));
        var course = d.draft("Fire");
        var at = "/api/m/learning/courses/" + course;
        // The practice service does what a line that starts with "use" says.
        var asks = "use give_questions {\"questions\":[{\"question\":\"What first?\",\"choices\":[{\"text\":\"Warn people\",\"right\":true},{\"text\":\"Take the lift\",\"right\":false}],\"explanation\":\"People first\"},{\"question\":\"Nothing right\",\"choices\":[{\"text\":\"a\",\"right\":false},{\"text\":\"b\",\"right\":false}],\"explanation\":\"\"}]}";
        var wrong = lesson("PAGE", "Film", "blocks", List.of(with("type", "VIDEO", "text", "Film", "captions", List.of(Map.of("at", 5, "to", 4, "text", "Backwards")))));
        d.owner.put(at, Map.of("saved", 1, "content", content(false, wrong))).is(422);
        var film = lesson("PAGE", "Film", "blocks", List.of(with("type", "VIDEO", "text", "Film", "captions", List.of(Map.of("at", 7, "to", 8, "text", "Second"), Map.of("at", 1.5, "to", 4, "text", asks))), with("type", "TEXT", "text", "Go out by the stairs.", "captions", List.of(Map.of("at", 1, "to", 2, "text", "Not here")))));
        var saved = d.owner.put(at, Map.of("saved", 1, "content", content(false, film))).ok().body().get("content").get("sections").get(0).get("lessons").get(0).get("blocks");
        assertThat(saved.get(0).get("captions").findValuesAsString("text")).containsExactly(asks, "Second");
        assertThat(saved.get(1).get("captions").isNull()).isTrue();

        var drafts = "/api/m/learning/question-drafts";
        assertThat(d.owner.get(drafts).ok().body().get("ready").asBoolean()).isFalse();
        d.owner.post("/api/connections", Map.of("connector", "fake-ai", "settings", Map.of("account", "a", "key", "k", "monthlyLimit", "0.015"))).ok();
        assertThat(d.owner.get(drafts).ok().body().get("ready").asBoolean()).isTrue();
        assertThat(d.owner.get(drafts + "/" + course).ok().body()).hasSize(1);
        d.owner.post(drafts + "/" + course, Map.of("count", 50)).is(422);
        var found = d.owner.post(drafts + "/" + course, Map.of("count", 5)).ok().body();
        assertThat(found).hasSize(1);
        assertThat(found.get(0).get("kind").asString()).isEqualTo("ONE");
        assertThat(d.owner.post("/api/records/learning.question/find", Map.of()).ok().body().get("rows").toString()).doesNotContain("What first?");
        d.owner.post(drafts + "/" + course, Map.of("count", 5)).ok();
        assertThat(d.owner.post(drafts + "/" + course, Map.of("count", 5)).is(422).body().toString()).contains("used up");
        addMember(d.owner, "Staff").post(drafts + "/" + course, Map.of()).is(403);
    }
}
