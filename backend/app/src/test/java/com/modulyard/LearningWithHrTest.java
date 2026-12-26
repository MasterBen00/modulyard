package com.modulyard;

import static com.modulyard.LearningDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Adding whole departments and positions, which needs HR. */
class LearningWithHrTest extends IntegrationTest {

    @Test
    void aDepartmentOrPositionIsAddedAtOnce() {
        var d = new LearningDesk(signUp("Departments"));
        var hr = new HrDesk(d.owner);
        var course = d.course("For the shop", content(true, page("One")));
        String shop = Fill.add(d.owner, "organisation.department", Map.of("name", "Shop")), seller = Fill.add(d.owner, "hr.position", Map.of("name", "Seller"));
        var ann = addMember(d.owner, "Staff");
        var email = newEmail();
        hr.person("Ann", ann, "departmentId", shop, "positionId", seller);
        hr.person("Without login", "departmentId", shop);
        hr.person("With card", "departmentId", shop, "contactId", d.contact("With card", email));
        hr.person("Elsewhere");
        assertThat(d.owner.get(API + "/enrol-options").ok().body().get("hr").asBoolean()).isTrue();
        var byDepartment = with("how", "DEPARTMENT", "group", shop);
        assertThat(d.owner.post(API + "/courses/" + course + "/enrol/look", byDepartment).ok().body()).hasSize(3);
        var added = d.enrol(course, byDepartment).ok().body();
        assertThat(added.get("added").asInt()).isEqualTo(2);
        assertThat(added.get("skipped")).hasSize(1);
        assertThat(added.get("skipped").get(0).get("problem").asString()).contains("Has no login");
        assertThat(ann.get(MY).ok().body().get("courses")).hasSize(1);
        new Browser().get(privatePlace(email)).ok();
        assertThat(d.enrol(course, with("how", "POSITION", "group", seller)).ok().body().get("added").asInt()).isZero();

        // Only for somebody who may see employees, and only while the company uses HR.
        d.owner.post("/api/roles", Map.of("name", "No HR", "permissions", Map.of(COURSE + ".view", "ALL", COURSE + ".edit", "ALL", ENROLMENT + ".create", "ALL"))).ok();
        var tom = addMember(d.owner, "No HR");
        assertThat(tom.get(API + "/enrol-options").ok().body().get("hr").asBoolean()).isFalse();
        tom.post(API + "/courses/" + course + "/enrol", byDepartment).is(422);
        everything().sql("UPDATE platform.company SET modules_off = '{payroll,hr}' WHERE id = ?").param(d.owner.companyId()).update();
        d.enrol(course, byDepartment).is(422);
        d.enrol(course, with("how", "ROLE", "group", d.owner.roleId("Staff"))).ok();
    }
}
