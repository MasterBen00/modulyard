package com.modulyard;

import static com.modulyard.HrDesk.*;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class HrFill implements Fill {

    static final byte[] PDF = "%PDF-1.4 receipt".getBytes();

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new HrDesk(owner);
        owner.put("/api/hr/settings", Map.of("leaveYearMonth", 1, "awayLimit", 2, "ownOk", true)).ok();
        var branch = Fill.add(owner, "organisation.branch", Map.of("name", "London"));
        d.make("hr.branch_time", "branchId", branch, "timeZone", "Europe/London");
        d.make("hr.checklist", "name", "First days", "kind", "JOINING", "lines", List.of(Map.of("task", "Prepare a desk", "who", "HR", "days", 0)));
        var position = d.make("hr.position", "name", "Clerk");
        var department = Fill.add(owner, "organisation.department", Map.of("name", "Administration"));
        d.make("hr.headcount_plan", "name", "Office staffing", "positionId", position, "departmentId", department, "seats", 2);
        var me = d.person("Ada Example", owner, "positionId", position);
        owner.post("/api/hr/people/" + me + "/joining-list").ok();
        var contract = d.make(CONTRACT, "employeeId", me, "startsOn", "2025-01-01", "endsOn", "2025-06-30", "wageKind", "MONTHLY");
        owner.put("/api/hr/contracts/" + contract + "/wage", Map.of("amount", "1000")).ok();
        owner.get("/api/hr/contracts/" + contract + "/wage").ok();
        owner.put("/api/hr/people/" + me + "/details/BANK", Map.of("bank", "Example Bank")).ok();
        d.make("hr.document", "name", "Licence", "employeeId", me, "expiresOn", "2025-02-01");
        var skill = d.make("hr.skill", "name", "First aid", "months", 24);
        d.make("hr.skill_held", "employeeId", me, "skillId", skill, "level", 3, "checkedOn", "2025-01-01");
        d.make("hr.position", "name", "Guard", "skills", List.of(Map.of("skillId", skill, "level", 2)));
        d.make("hr.holiday", "name", "Free day", "date", "2025-03-05");
        d.make("hr.roster", "employeeId", me, "day", "2025-03-07", "shiftId", d.day);
        owner.post("/api/m/hr/punches", Map.of("device", "Door", "punches", List.of(Map.of("person", d.text(EMPLOYEE, me, "code"), "at", "2025-03-04T09:00:00", "id", "1")))).ok();
        owner.post("/api/hr/me/corrections", Map.of("day", "2025-03-06", "fromTime", "09:00", "toTime", "17:00", "reason", "Forgot")).ok();
        var type = d.leaveType("Holiday");
        d.make("hr.leave_rule", "leaveTypeId", type, "startsOn", "2025-01-01", "endsOn", "2025-12-31", "how", "YEARLY", "daysAYear", 10);
        ask(owner, type, "2025-04-06", "2025-04-06").ok();
        var kind = d.make("hr.claim_kind", "name", "Travel");
        var claim = owner.post("/api/hr/me/claims", Map.of("name", "Trip", "lines", List.of(Map.of("date", "2025-04-01", "kindId", kind, "description", "Bus", "amount", "20")))).ok().body().get("id").asString();
        owner.upload("/api/hr/claims/" + claim + "/receipts", "bus.pdf", PDF).ok();
        var boss = d.person("Bea Boss");
        IntegrationTest.everything().sql("UPDATE hr.employee SET manager_id = ?::uuid, user_id = NULL WHERE id = ?::uuid").params(me, boss).update();
        d.make("hr.goal", "name", "Learn", "employeeId", me);
        d.make("hr.benefit_holder", "employeeId", me, "benefitId", d.make("hr.benefit", "name", "Health cover", "kind", "HEALTH", "family", true, "companyPays", 40), "startsOn", "2025-01-01", "family", java.util.List.of(java.util.Map.of("person", "Kim", "relation", "CHILD")));
        var round = d.make("hr.review_round", "name", "Year", "startsOn", "2025-01-01", "endsOn", "2025-12-31", "dueOn", "2026-01-31");
        d.act("hr.review_round", round, "start").ok();
        IntegrationTest.everything().sql("INSERT INTO hr.feedback (company_id, name, review_id, person_id, question) SELECT company_id, 'Feedback', id, reviewer_id, 'How was it?' FROM hr.review WHERE round_id = ?::uuid").param(round).update();
        d.make("hr.staff_case", "name", "Broken window", "kind", "DISCIPLINE", "employeeId", boss, "happenedOn", "2025-05-01", "about", "It broke", "steps", List.of(Map.of("date", "2025-05-02", "text", "Talked")));
        var survey = d.make("hr.survey", "name", "How is it?", "closesOn", "2099-01-01", "questions", List.of(Map.of("text", "Do you like it?", "kind", "SCORE")));
        IntegrationTest.everything().sql("INSERT INTO hr.survey_person (company_id, survey_id, employee_id) SELECT company_id, id, ?::uuid FROM hr.survey WHERE id = ?::uuid").params(me, survey).update();
        IntegrationTest.everything().sql("INSERT INTO hr.survey_answer (company_id, question_id, score) SELECT company_id, id, 4 FROM hr.survey_question WHERE parent_id = ?::uuid").param(survey).update();
        owner.post("/api/hr/swaps/open", Map.of("day", java.time.LocalDate.now().plusDays(3), "shiftId", d.day)).ok();
        d.make("hr.pay_band", "name", "Guards", "lowest", 10, "highest", 20, "positions", List.of(Map.of("positionId", d.make("hr.position", "name", "Night guard"))));
        var plan = d.make("hr.pay_plan", "name", "Spring", "startsOn", "2099-01-01");
        IntegrationTest.everything().sql("INSERT INTO hr.pay_proposal (company_id, plan_id, contract_id, sealed) SELECT company_id, ?::uuid, id, 'x'::bytea FROM hr.contract WHERE company_id = ? LIMIT 1").params(plan, owner.companyId()).update();
        HiringTest.fill(owner);
        owner.daily();
    }
}
