package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** HR knows what people miss, and Learning teaches it. */
class SkillGapsTest extends IntegrationTest {

    @Test
    void aFinishedCourseClosesTheGap() {
        var d = new LearningDesk(signUp("Skills"));
        var owner = d.owner;
        var ada = addMember(owner, "Staff");
        var skill = Fill.add(owner, "hr.skill", Map.of("name", "First aid", "months", 24));
        var position = Fill.add(owner, "hr.position", Map.of("name", "Guard", "skills", List.of(Map.of("skillId", skill, "level", 3))));
        var person = Fill.add(owner, "hr.employee", Map.of("name", "Ada Example", "userId", ada.me().get("userId").asString(), "positionId", position, "joinedOn", java.time.LocalDate.now().minusDays(9).toString()));
        var gap = owner.get("/api/m/learning/skill-gaps").ok().body().get("gaps");
        assertThat(gap).hasSize(1);
        assertThat(gap.get(0).get("courses")).isEmpty();
        ada.get("/api/m/learning/skill-gaps").is(403);

        var read = LearningDesk.lesson("PAGE", "Read this");
        owner.post("/api/records/learning.course", Map.of("name", "Twice", "teaches", List.of(Map.of("skillId", skill, "level", 3), Map.of("skillId", skill, "level", 4)))).is(422);
        var course = d.course("Helping people", LearningDesk.content(false, read), "teaches", List.of(Map.of("skillId", skill, "level", 3)));
        var way = owner.get("/api/m/learning/skill-gaps").ok().body().get("gaps").get(0).get("courses");
        assertThat(way.get(0).get("name").asString()).isEqualTo("Helping people");
        assertThat(way.get(0).get("state").isNull()).isTrue();
        var enrolment = d.enrol(course, ada);
        assertThat(owner.get("/api/m/learning/skill-gaps").ok().body().get("gaps").get(0).get("courses").get(0).get("state").asString()).isEqualTo("ACTIVE");

        LearningDesk.read(ada, enrolment, read);
        assertThat(owner.get("/api/m/learning/skill-gaps").ok().body().get("gaps")).isEmpty();
        var held = owner.post("/api/records/hr.skill_held/find", Map.of("filters", List.of(Map.of("field", "employeeId", "operator", "is", "value", person)))).ok().body().get("rows").get(0).get("values");
        assertThat(held.get("level").asInt()).isEqualTo(3);
        assertThat(held.get("proof").asString()).isEqualTo("Course Helping people");
        assertThat(held.get("expiresOn").asString()).isEqualTo(java.time.LocalDate.now().plusMonths(24).toString());
    }
}
