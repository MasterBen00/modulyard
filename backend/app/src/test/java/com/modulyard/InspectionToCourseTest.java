package com.modulyard;

import static com.modulyard.LearningDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What is not good in an inspection becomes an action, with a course and a proof before it can end. */
class InspectionToCourseTest extends IntegrationTest {

    private static final String LIST = "risk.checklist", INSPECTION = "risk.inspection", ACTION = "risk.action";

    private static String inspect(Browser owner, String list, String answer) {
        var id = Fill.add(owner, INSPECTION, Map.of("checklistId", list, "name", "Kitchen walk", "assigneeId", owner.me().get("userId").asString()));
        var questions = owner.get("/api/risk/inspections/" + id).ok().body().get("questions");
        owner.post("/api/risk/inspections/" + id + "/answers", Map.of("answers", List.of(with("id", questions.get(0).get("id").asString(), "answer", answer, "note", "A box is in the way")))).ok();
        owner.post("/api/risk/inspections/" + id + "/finish", with("text", null)).ok();
        // Pressed again: nothing is made twice.
        owner.post("/api/risk/inspections/" + id + "/finish", with("text", null)).ok();
        return id;
    }

    @Test
    void aFailedInspectionEndsOnlyAfterTheCourseAndTheProof() {
        var d = new LearningDesk(signUp("Kitchen"));
        var owner = d.owner;
        var ann = addMember(owner, "Staff");
        var annId = ann.me().get("userId").asString();
        var lesson = page("Keep exits free");
        var course = d.course("Fire safety", content(false, lesson));
        var question = Map.of("text", "Exit is free", "kind", "CHECK", "critical", true);
        owner.post("/api/records/" + LIST, Map.of("name", "No person", "courseId", course, "lines", List.of(question))).is(422);
        var list = Fill.add(owner, LIST, Map.of("name", "Kitchen", "actionById", annId, "actionDays", 3, "courseId", course, "lines", List.of(question)));

        inspect(owner, list, "GOOD");
        assertThat(owner.post("/api/records/" + ACTION + "/find", Map.of("filters", List.of())).ok().body().get("rows")).isEmpty();
        var inspection = inspect(owner, list, "BAD");
        var actions = owner.post("/api/records/" + ACTION + "/find", Map.of("filters", List.of())).ok().body().get("rows");
        assertThat(actions).hasSize(1);
        var action = actions.get(0).get("id").asString();
        assertThat(d.text(ACTION, action, "inspectionId")).isEqualTo(inspection);
        assertThat(d.text(ACTION, action, "detail")).contains("Exit is free").contains("A box is in the way");
        assertThat(d.text(ACTION, action, "courseId")).isEqualTo(course);

        var path = "/api/risk/actions/" + action;
        var mine = ann.get(MY).ok().body().get("courses");
        assertThat(mine).hasSize(1);
        assertThat(ann.post(path + "/finish", with("text", "Moved it")).is(409).body().toString()).contains("course");
        // Saving the action again gives no second course.
        d.edit(owner, ACTION, action, "priority", "URGENT").ok();
        assertThat(ann.get(MY).ok().body().get("courses")).hasSize(1);
        var enrolment = everything().sql("SELECT id::text FROM learning.enrolment WHERE company_id = ?").param(owner.companyId()).query(String.class).single();
        read(ann, enrolment, lesson);
        d.edit(owner, ACTION, action, "priority", "HIGH").ok();
        assertThat(ann.post(path + "/finish", with("text", "Moved it")).is(409).body().toString()).contains("proof");
        ann.upload("/api/risk/proof/of/" + ACTION + "/" + action, "exit.pdf", "%PDF-1.4 exit".getBytes()).ok();
        ann.post(path + "/finish", with("text", "Moved it")).ok();
        ann.post(path + "/confirm", with("worked", true, "note", "Yes")).is(403);
        assertThat(d.text(ACTION, action, "state")).isEqualTo("DONE");
        owner.post(path + "/confirm", with("worked", true, "note", "I looked at the photo and the door")).ok();
        assertThat(d.text(ACTION, action, "state")).isEqualTo("CLOSED");
        assertThat(everything().sql("SELECT count(*) FROM learning.enrolment WHERE company_id = ?").param(owner.companyId()).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void onlyThoseWhoMayGiveCoursesDoAndASwitchedOffModuleStopsNothing() {
        var d = new LearningDesk(signUp("Workshop"));
        var owner = d.owner;
        var annId = addMember(owner, "Staff").me().get("userId").asString();
        var course = d.course("Tools", content(false, page("Guards")));
        owner.post("/api/roles", Map.of("name", "Safety", "permissions", Map.of(ACTION + ".view", "ALL", ACTION + ".create", "ALL", ACTION + ".edit", "ALL", COURSE + ".view", "ALL"))).ok();
        var action = Map.of("title", "Read about guards", "assigneeId", annId, "dueOn", java.time.LocalDate.now().plusDays(3).toString(), "courseId", course);
        assertThat(addMember(owner, "Safety").post("/api/records/" + ACTION, action).is(422).body().toString()).contains("cannot give courses");
        owner.post("/api/records/" + ACTION, Map.of("title", "x", "assigneeId", annId, "dueOn", "2099-01-01", "courseId", d.draft("Not ready"))).is(422);

        var list = Fill.add(owner, LIST, Map.of("name", "Guards", "actionById", annId, "courseId", course, "lines", List.of(Map.of("text", "Guard is closed", "kind", "CHECK"))));
        everything().sql("UPDATE platform.company SET modules_off = '{learning}' WHERE id = ?").param(owner.companyId()).update();
        inspect(owner, list, "BAD");
        assertThat(everything().sql("SELECT count(*) FROM risk.action WHERE company_id = ? AND course_id IS NULL AND proof_needed").param(owner.companyId()).query(Integer.class).single()).isEqualTo(1);
        assertThat(everything().sql("SELECT count(*) FROM learning.enrolment WHERE company_id = ?").param(owner.companyId()).query(Integer.class).single()).isZero();
    }
}
