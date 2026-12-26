package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What a phone may keep of a course. */
class OfflineLessonsTest extends IntegrationTest {

    @Test
    void aPhoneGetsThePagesThatCanBeReachedByReading() {
        var d = new LearningDesk(signUp("Reading trains"));
        var course = d.course("In order", LearningDesk.content(true, LearningDesk.page("One"), LearningDesk.page("Two"), LearningDesk.task("Do it"), LearningDesk.page("Three")));
        d.enrol(course, LearningDesk.user(d.owner)).ok();
        var kept = d.owner.get(LearningDesk.MY + "/offline").ok().body().get("courses");
        assertThat(kept.size()).isEqualTo(1);
        var lessons = kept.get(0).get("lessons");
        assertThat(lessons.valueStream().map(l -> l.get("blocks").isNull()).toList()).containsExactly(false, false, true, true);
        d.owner.post(LearningDesk.MY + "/" + kept.get(0).get("id").asString() + "/lessons/" + lessons.get(0).get("key").asString() + "/done").ok();
        JsonNode again = d.owner.get(LearningDesk.MY + "/offline").ok().body().get("courses").get(0).get("lessons");
        assertThat(again.get(0).get("done").asBoolean()).isTrue();
        assertThat(again.get(1).get("done").asBoolean()).isFalse();
    }
}
