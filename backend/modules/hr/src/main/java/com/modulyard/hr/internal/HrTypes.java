package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Approvable;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.StaffCosts;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class HrTypes {

    static final String REPORTS = "hr.reports.view";
    static final String PUNCH = "hr.punch.create";
    private static final String BRANCH = "organisation.branch";
    private static final String DEPARTMENT = "organisation.department";

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field TITLE = Field.text("name", "Title").asReadOnly();
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList();
    private static final Field WHO = Field.link("employeeId", "Employee", EMPLOYEE).asRequired();
    private static final Field STATE = Field.choice("state", "State", "WAITING", "Waiting", "APPROVED", "Approved", "REFUSED", "Not approved", "CANCELLED", "Taken back").asReadOnly();
    private static final Field MANAGER_OK = Field.of("managerOk", "Manager agreed", Kind.YES_NO).asReadOnly().hiddenInList();
    private static final Field RULES_OK = Field.of("rulesOk", "Approval rules met", Kind.YES_NO).asReadOnly().hiddenInList();
    private static final Field DECIDED_BY = Field.link("decidedById", "Decided by", Field.MEMBER).asReadOnly().hiddenInList();
    private static final Field DECISION = Field.of("decisionNote", "Note on the decision", Kind.LONG_TEXT).asReadOnly().hiddenInList();
    private static final Field STARTS = Field.of("startsOn", "First day", Kind.DATE).startingWith("TODAY").asRequired();
    private static final Field ENDS = Field.of("endsOn", "Last day", Kind.DATE);

    @Bean
    static ModuleTables hrTables() {
        return new ModuleTables("hr", List.of("contacts"));
    }

    // ---- people

    @Bean
    RecordType hrEmployee(People people, Checklists checklists, Earning earning, com.modulyard.platform.Company.Current companies) {
        return new RecordType(EMPLOYEE, "Employee", "Employees", "hr.employee", "name", NAME, Field.text("code", "Staff number").searchable(), Field.choice("state", "State", "JOINING", "Joining", "ACTIVE", "Works here", "LEFT", "Left").asReadOnly(),
                Field.link("positionId", "Position", POSITION), Field.link("departmentId", "Department", DEPARTMENT), Field.link("branchId", "Branch", BRANCH), Field.link("managerId", "Manager", EMPLOYEE),
                Field.of("workEmail", "Work email", Kind.EMAIL).hiddenInList(), Field.of("workPhone", "Work phone", Kind.PHONE), Field.link("userId", "Signs in as", Field.MEMBER).hiddenInList(), Field.link("contactId", "Contact card", Contacts.CONTACT).hiddenInList(),
                Field.of("joinedOn", "Joined on", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("leftOn", "Last day", Kind.DATE).asReadOnly().hiddenInList(), Field.of("leftNote", "Why they left", Kind.LONG_TEXT).asReadOnly().hiddenInList(), NOTE)
                .beforeSave(people::check).afterSave(e -> {
                    people.saved(e);
                    var today = companies.get().today();
                    if (e.version() == 1 && !e.date("joinedOn").isBefore(today)) checklists.start(people.get(e.id()), "JOINING", e.date("joinedOn"));
                    earning.run(people.get(e.id()), today);
                });
    }

    @Bean
    RecordType hrPosition() { return RecordType.forSetUp(POSITION, "Position", "Positions", "hr.position", "name", NAME, NOTE, Field.lines("skills", "Skills it needs", "hr.position_skill", Field.link("skillId", "Skill", com.modulyard.hr.Hr.SKILL).asRequired(), Skills.LEVEL))
            .beforeSave(d -> {
                for (int i = 0; i < d.lines("skills").size(); i++) if (d.lines("skills").get(i).get("level") instanceof Integer n && (n < 1 || n > 5)) d.problem("skills." + i + ".level", "Use between 1 and 5.");
            }); }

    @Bean
    RecordType hrJob(People people, Leave leave) {
        return new RecordType(JOB, "Job change", "Job history", "hr.job", "name", TITLE, WHO, Field.choice("kind", "What happens", "JOINED", "Joined", "TRANSFER", "Transfer", "PROMOTION", "Promotion", "CHANGE", "Change", "CONFIRMED", "Confirmed after probation", "LEFT", "Left", "CAME_BACK", "Came back").startingWith("TRANSFER").asRequired(),
                Field.of("startsOn", "From", Kind.DATE).startingWith("TODAY").asRequired(), Field.link("positionId", "New position", POSITION), Field.link("departmentId", "New department", DEPARTMENT), Field.link("branchId", "New branch", BRANCH), Field.link("managerId", "New manager", EMPLOYEE), NOTE)
                .sortedBy("-startsOn").beforeSave(people::checkJob).lockedWhen(people::jobLocked).afterSave(job -> {
                    people.jobSaved(job);
                    leave.recount(job.date("startsOn"), null, job.link("employeeId"));
                });
    }

    @Bean
    RecordType hrContract(Contracts contracts) {
        return new RecordType(CONTRACT, "Contract", "Contracts", "hr.contract", "name", TITLE, WHO, Field.choice("kind", "Kind", "PERMANENT", "Permanent", "FIXED", "Fixed time", "PART_TIME", "Part time", "TRAINEE", "Trainee", "CASUAL", "Casual").startingWith("PERMANENT").asRequired(),
                STARTS, ENDS, Field.of("probationEndsOn", "Probation until", Kind.DATE), Field.of("confirmedOn", "Confirmed on", Kind.DATE).asReadOnly().hiddenInList(),
                Field.choice("wageKind", "Wage is agreed for", "MONTHLY", "A month", "WEEKLY", "A week", "DAILY", "A day", "HOURLY", "An hour").startingWith("MONTHLY").asRequired(), NOTE)
                .sortedBy("-startsOn").beforeSave(contracts::check)
                .action(new Action("confirm", "Confirm after probation", CONTRACT + ".edit", true, c -> c.get("probationEndsOn") != null && c.get("confirmedOn") == null, contracts::confirm));
    }

    @Bean
    RecordType hrDocument(People people) {
        return new RecordType(DOCUMENT, "Document", "Employee documents", "hr.document", "name", NAME, WHO, Field.choice("kind", "Kind", "CONTRACT", "Contract", "IDENTITY", "Identity", "PERMIT", "Permit or licence", "CERTIFICATE", "Certificate", "OTHER", "Other").startingWith("OTHER").asRequired(),
                Field.of("expiresOn", "Expires on", Kind.DATE), Field.of("remindDays", "Remind days before", Kind.WHOLE_NUMBER).startingWith("30").hiddenInList(), NOTE).sortedBy("expiresOn").beforeSave(draft -> {
                    draft.setIfEmpty("remindDays", 30);
                    Planning.between(draft, "remindDays", 0, 365);
                    if (draft.get("employeeId") != null) draft.set("ownerId", people.get(draft.link("employeeId")).userId());
                });
    }

    @Bean
    RecordType hrChecklist() {
        return RecordType.forSetUp(CHECKLIST, "Checklist", "Joining and leaving lists", "hr.checklist", "name", NAME, Field.choice("kind", "When somebody", "JOINING", "Joins", "LEAVING", "Leaves").asRequired(), Field.link("departmentId", "Only for department", DEPARTMENT),
                Field.lines("lines", "Steps", "hr.checklist_line", Field.text("task", "What to do").asRequired(), Field.choice("who", "Who does it", "HR", "Whoever starts the list", "MANAGER", "The manager", "EMPLOYEE", "The employee", "PERSON", "This person").startingWith("HR").asRequired(),
                        Field.link("personId", "Person", Field.MEMBER), Field.of("days", "Days after the first or last day", Kind.WHOLE_NUMBER)))
                .beforeSave(draft -> {
                    var lines = draft.lines("lines");
                    if (lines.isEmpty()) draft.problem("lines", "Add at least one step.");
                    for (int i = 0; i < lines.size(); i++) {
                        lines.get(i).putIfAbsent("days", 0);
                        if (Math.abs((Integer) lines.get(i).get("days")) > 365) draft.problem("lines." + i + ".days", "Use between -365 and 365.");
                        if ("PERSON".equals(lines.get(i).get("who")) == (lines.get(i).get("personId") == null)) draft.problem("lines." + i + ".personId", "PERSON".equals(lines.get(i).get("who")) ? "Choose who." : "Choose \"This person\" to name somebody.");
                    }
                });
    }

    @Bean
    RecordType hrStep(Checklists checklists) {
        return new RecordType(STEP, "Joining or leaving step", "Joining and leaving steps", "hr.step", "name", NAME, WHO, Field.choice("kind", "For", "JOINING", "Joining", "LEAVING", "Leaving").asRequired(), Field.link("assigneeId", "Who does it", Field.MEMBER),
                Field.of("dueOn", "Due on", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("done", "Done", Kind.YES_NO), Field.of("doneOn", "Done on", Kind.DATE).asReadOnly().hiddenInList(), Field.link("checklistId", "From list", CHECKLIST).asReadOnly().hiddenInList())
                .sortedBy("dueOn").beforeSave(checklists::checkStep).afterSave(checklists::stepSaved);
    }

    // ---- working time

    @Bean
    RecordType hrShift(Planning planning) {
        return RecordType.forSetUp(SHIFT, "Shift", "Shifts", "hr.shift", "name", NAME, Field.text("starts", "Starts, such as 09:00").asRequired(), Field.text("ends", "Ends, such as 17:00").asRequired(), Field.of("breakMinutes", "Unpaid break, minutes", Kind.WHOLE_NUMBER),
                Field.of("graceMinutes", "Late or early is free up to, minutes", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("overtimeAfter", "Overtime counts from, minutes", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("countEarly", "Time before the start counts too", Kind.YES_NO).hiddenInList()).beforeSave(planning::checkShift);
    }

    @Bean
    RecordType hrWeek(Planning planning) {
        return RecordType.forSetUp(WEEK, "Working week", "Working weeks", "hr.week", "name", NAME, Field.lines("days", "Working days. A day that is not here is a day off", "hr.week_day",
                Field.choice("weekday", "Day", "MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday").asRequired(), Field.link("shiftId", "Shift", SHIFT).asRequired())).beforeSave(planning::checkWeek);
    }

    @Bean
    RecordType hrWeekRule(Planning planning) {
        return RecordType.forSetUp(WEEK_RULE, "Week in use", "Weeks in use", "hr.week_rule", "name", TITLE, Field.link("weekId", "Working week", WEEK).asRequired(), STARTS, ENDS, Field.link("employeeId", "Only for employee", EMPLOYEE), Field.link("departmentId", "Only for department", DEPARTMENT), Field.link("branchId", "Only for branch", BRANCH))
                .sortedBy("-startsOn").beforeSave(planning::checkRule).beforeArchive(planning::archiveRule).afterSave(planning::ruleSaved);
    }

    @Bean
    RecordType hrHoliday(Planning planning) {
        return RecordType.forSetUp(HOLIDAY, "Holiday", "Holidays", "hr.holiday", "name", NAME, Field.of("date", "Date", Kind.DATE).asRequired(), Field.link("branchId", "Only for branch", BRANCH)).sortedBy("date").beforeSave(planning::checkHoliday).afterSave(planning::holidaySaved);
    }

    @Bean
    RecordType hrBranchTime(Planning planning) {
        return RecordType.forSetUp(BRANCH_TIME, "Branch time zone", "Branch time zones", "hr.branch_time", "name", TITLE, Field.link("branchId", "Branch", BRANCH).asRequired(), Field.text("timeZone", "Time zone, such as Asia/Dhaka").asRequired()).beforeSave(planning::checkBranchTime);
    }

    @Bean
    RecordType hrRoster(Planning planning) {
        return new RecordType(ROSTER, "Roster line", "Roster lines", "hr.roster", "name", TITLE, WHO, Field.of("day", "Day", Kind.DATE).asRequired(), Field.link("shiftId", "Shift. Empty means a day off", SHIFT), NOTE).sortedBy("-day").beforeSave(planning::checkRoster).afterSave(planning::rosterSaved);
    }

    @Bean
    RecordType hrAttendance(Clock clock) {
        return new RecordType(ATTENDANCE, "Attendance", "Attendance", "hr.attendance", "name", TITLE.hiddenInList(), WHO, Field.of("day", "Working day", Kind.DATE).startingWith("TODAY").asRequired(), Field.text("fromTime", "Arrived, such as 09:00"), Field.text("toTime", "Left, such as 17:30"),
                Field.of("startedAt", "Arrived at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("endedAt", "Left at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.choice("source", "From", "WEB", "Web page", "DEVICE", "Device", "HAND", "Typed or imported", "CORRECTION", "Correction").asReadOnly(), NOTE)
                .sortedBy("-day").beforeSave(clock::check);
    }

    @Bean
    RecordType hrCorrection(Clock clock) {
        return new RecordType(CORRECTION, "Attendance correction", "Attendance corrections", "hr.correction", "name", TITLE.hiddenInList(), WHO, Field.link("attendanceId", "Attendance to change", ATTENDANCE).hiddenInList(), Field.of("day", "Working day", Kind.DATE).asRequired(), Field.text("fromTime", "Arrived"), Field.text("toTime", "Left"),
                Field.of("remove", "Take it away", Kind.YES_NO).hiddenInList(), Field.of("reason", "Reason", Kind.LONG_TEXT).asRequired(), STATE, MANAGER_OK, RULES_OK, DECIDED_BY, DECISION)
                .sortedBy("-createdAt").beforeSave(clock::checkCorrection).afterSave(clock::correctionSaved).lockedWhen(r -> Optional.of("A correction is not changed after it was sent. Send another one."));
    }

    // ---- leave

    @Bean
    RecordType hrLeaveType() {
        return RecordType.forSetUp(LEAVE_TYPE, "Kind of leave", "Kinds of leave", "hr.leave_type", "name", NAME, Field.of("paid", "Paid", Kind.YES_NO), Field.choice("counts", "Counts", "WORK_DAYS", "Only working days", "ALL_DAYS", "Also days off and holidays").startingWith("WORK_DAYS").asRequired(),
                Field.of("halfDays", "Half days are possible", Kind.YES_NO), Field.of("mayOverdraw", "May be taken without a balance", Kind.YES_NO), NOTE).beforeSave(draft -> {
                    if (!draft.isNew()) for (var field : List.of("paid", "counts")) if (!java.util.Objects.equals(draft.get(field), draft.before().get(field)) && taken(draft.before().id()))
                        draft.problem(field, "Somebody already took this leave, so this stays. Make a new kind of leave.");
                });
    }

    private final org.jooq.DSLContext db;
    HrTypes(org.jooq.DSLContext db) { this.db = db; }
    private boolean taken(java.util.UUID type) { return db.fetchOne("SELECT 1 FROM hr.leave_request WHERE leave_type_id = ?::uuid LIMIT 1", type) != null; }

    @Bean
    RecordType hrLeaveRule(Earning earning, com.modulyard.platform.Company.Current companies) {
        return RecordType.forSetUp(LEAVE_RULE, "Leave rule", "Leave rules", "hr.leave_rule", "name", TITLE, Field.link("leaveTypeId", "Kind of leave", LEAVE_TYPE).asRequired(), STARTS, ENDS,
                Field.choice("how", "Earned", "YEARLY", "All at the start of the leave year", "MONTHLY", "A part each month", "WORKED", "Once a year after joining, by days worked").startingWith("YEARLY").asRequired(), Field.of("daysAYear", "Days a year", Kind.DECIMAL),
                Field.of("workedDays", "Days worked for one day of leave", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("partYear", "Only a part for a part of the year", Kind.YES_NO).hiddenInList(), Field.of("afterMonths", "Can be used after months", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.of("most", "Highest balance", Kind.DECIMAL).hiddenInList(), Field.of("carryOver", "Carried into the next year, at most. Empty means all", Kind.DECIMAL).hiddenInList(), Field.of("carryMonths", "Carried days expire after months", Kind.WHOLE_NUMBER).hiddenInList(), NOTE)
                .sortedBy("-startsOn").beforeSave(earning::check).beforeArchive(earning::archive).afterSave(r -> earning.run(companies.get().today()));
    }

    @Bean
    RecordType hrLeaveRequest(Leave leave) {
        return new RecordType(LEAVE_REQUEST, "Leave request", "Leave requests", "hr.leave_request", "name", TITLE.hiddenInList(), WHO, Field.link("leaveTypeId", "Kind of leave", LEAVE_TYPE).asRequired(), STARTS, ENDS, Field.of("startsMidday", "Starts at midday", Kind.YES_NO).hiddenInList(), Field.of("endsMidday", "Ends at midday", Kind.YES_NO).hiddenInList(),
                Field.of("days", "Days", Kind.DECIMAL).asReadOnly(), NOTE, STATE, MANAGER_OK, RULES_OK, DECIDED_BY, DECISION)
                .sortedBy("-startsOn").beforeSave(leave::checkRequest).afterSave(leave::requestSaved).lockedWhen(r -> Optional.of("Leave is not changed after it was asked for. Take it back and ask again."));
    }

    @Bean
    RecordType hrLeaveEntry(Leave leave) {
        return new RecordType(LEAVE_ENTRY, "Leave ledger line", "Leave ledger", "hr.leave_entry", "name", Field.text("name", "Reason").asRequired(), WHO, Field.link("leaveTypeId", "Kind of leave", LEAVE_TYPE).asRequired(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY"),
                Field.choice("kind", "What", "EARNED", "Earned", "USED", "Used", "EXPIRED", "Expired").asReadOnly(), Field.of("days", "Days", Kind.DECIMAL).asRequired(), Field.link("requestId", "Leave request", LEAVE_REQUEST).asReadOnly().hiddenInList(), Field.link("ruleId", "Rule", LEAVE_RULE).asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(leave::checkEntry).lockedWhen(r -> Optional.of("The ledger is never changed. Add a line that corrects it."));
    }

    // ---- expenses

    @Bean
    RecordType hrClaimKind(ObjectProvider<StaffCosts> books) {
        var fields = new ArrayList<>(List.of(NAME, Field.of("limitEach", "Limit each time", Kind.MONEY), Field.of("limitMonth", "Limit a month", Kind.MONEY), Field.of("receiptAbove", "Receipt needed above", Kind.MONEY)));
        books.ifAvailable(b -> fields.add(Field.link("accountId", "Account in the books", b.accountType()).choosingFrom("kind=EXPENSE").hiddenInList()));
        fields.add(NOTE);
        return RecordType.forSetUp(CLAIM_KIND, "Kind of expense", "Kinds of expense", "hr.claim_kind", "name", fields.toArray(Field[]::new)).beforeSave(draft -> {
            var wrong = books.getIfAvailable() == null || draft.get("accountId") == null ? null : books.getObject().problem(draft.link("accountId"));
            if (wrong != null) draft.problem("accountId", wrong);
            for (var field : List.of("limitEach", "limitMonth")) if (draft.number(field) != null && draft.number(field).signum() <= 0) draft.problem(field, "Use an amount above 0, or leave it empty for no limit.");
            if (draft.number("receiptAbove") != null && draft.number("receiptAbove").signum() < 0) draft.problem("receiptAbove", "Use 0 to always ask for a receipt.");
        });
    }

    @Bean
    RecordType hrClaim(Claims claims) {
        var line = new ArrayList<>(List.of(Field.of("date", "Date", Kind.DATE).asRequired(), Field.link("kindId", "Kind", CLAIM_KIND).asRequired(), Field.text("description", "What").asRequired(), Field.of("amount", "Amount", Kind.MONEY).asRequired()));
        claims.projects().ifPresent(p -> line.add(Field.link("projectId", "For project", p.type())));
        return new RecordType(CLAIM, "Expense claim", "Expense claims", "hr.claim", "number", Field.text("number", "Number").asReadOnly(), Field.text("name", "What for").asRequired(), WHO, Field.of("total", "Total", Kind.MONEY).asReadOnly(), Field.text("currency", "Currency").asReadOnly().hiddenInList(),
                Field.choice("state", "State", "DRAFT", "Draft", "WAITING", "Waiting", "APPROVED", "To be paid back", "REPAID", "Paid back", "REFUSED", "Not approved", "CANCELLED", "Taken back").asReadOnly(),
                Field.of("approvedOn", "Approved on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("paidOn", "Paid back on", Kind.DATE).asReadOnly(), Field.choice("paidHow", "Paid by", "BANK", "Bank", "CASH", "Cash", "WALLET", "Mobile wallet", "PAYROLL", "With the wages").asReadOnly().hiddenInList(), Field.text("paidReference", "Payment reference").asReadOnly().hiddenInList(),
                Field.lines("lines", "Expenses", "hr.claim_line", line.toArray(Field[]::new)), MANAGER_OK, RULES_OK, DECIDED_BY, DECISION)
                .sortedBy("-createdAt").beforeSave(claims::check).lockedWhen(Claims::locked).printed(c -> "Expense claim " + c.text("number"), c -> null, "managerOk", "rulesOk")
                .action(new Action("submit", "Send for approval", CLAIM + ".edit", false, c -> Claims.locked(c).isEmpty(), c -> claims.submit(c.id())))
                .action(new Action("take_back", "Take back", CLAIM + ".edit", true, c -> c.text("state").equals("WAITING"), c -> claims.takeBack(c.id())));
    }

    @Bean Approvable hrLeaveApproval() { return new Approvable(LEAVE_REQUEST, "Leave requests"); }
    @Bean Approvable hrCorrectionApproval() { return new Approvable(CORRECTION, "Attendance corrections"); }
    @Bean Approvable hrClaimApproval() { return new Approvable(CLAIM, "Expense claims"); }
    @Bean NumberSeries hrEmployeeNumbers() { return new NumberSeries("EMP", "Staff numbers"); }
    @Bean NumberSeries hrClaimNumbers() { return new NumberSeries("CLM", "Expense claims"); }

    /** Everything about people starts with the owner only, who gives it to HR in a role of its own. */
    private static Permission secret(String key, String title) { return new Permission(key, title, false, Staff.SECRET); }

    @Bean
    com.modulyard.platform.KeptPrivate hrKeptPrivate() { return new com.modulyard.platform.KeptPrivate(java.util.Set.of(Benefits.HOLDER, DOCUMENT, OFFER, APPLICANT, INTERVIEW, LEAVE_REQUEST, CORRECTION, com.modulyard.hr.Hr.REVIEW, com.modulyard.hr.Hr.FEEDBACK, com.modulyard.hr.Hr.GOAL, com.modulyard.hr.Hr.STAFF_CASE, com.modulyard.hr.Hr.SURVEY)); }

    @Bean
    ModuleManifest hrManifest(RecordType hrPayBand, RecordType hrPayPlan, RecordType hrBenefit, RecordType hrBenefitHolder, RecordType hrSurvey, RecordType hrStaffCase, RecordType hrGoal, RecordType hrReviewRound, RecordType hrReview, RecordType hrFeedback, RecordType hrSkill, RecordType hrSkillHeld, RecordType hrEmployee, RecordType hrJob, RecordType hrContract, RecordType hrDocument, RecordType hrStep, RecordType hrRoster, RecordType hrAttendance, RecordType hrCorrection, RecordType hrLeaveRequest, RecordType hrLeaveEntry, RecordType hrClaim,
            RecordType hrPosition, RecordType hrChecklist, RecordType hrShift, RecordType hrWeek, RecordType hrWeekRule, RecordType hrHoliday, RecordType hrBranchTime, RecordType hrLeaveType, RecordType hrLeaveRule, RecordType hrClaimKind, RecordType hrOpening, RecordType hrApplicant, RecordType hrInterview, RecordType hrOffer, RecordType hrHeadcountPlan) {
        var all = new ArrayList<Permission>(List.of(new Permission(People.SELF, "Use My HR: ask for leave, record own hours and expenses, and answer the own team", false),
                new Permission(Settings.MANAGE, "Change HR settings", false, Staff.NOTHING), secret(Headcount.APPROVE, "Approve hiring requisitions against headcount"),
                secret(SEE_SALARY, "See salaries (each look is logged)"), secret("hr.salary.edit", "Change salaries"), secret(SEE_BANK, "See bank details of employees (each look is logged)"), secret("hr.bank.edit", "Change bank details of employees"),
                secret("hr.identity.view", "See identity numbers (each look is logged)"), secret("hr.identity.edit", "Change identity numbers"), secret("hr.personal.view", "See home address and emergency contact (each look is logged)"), secret("hr.personal.edit", "Change home address and emergency contact"),
                secret(PrivateDetails.LOG, "See who looked at private details"), secret(Decisions.ANY, "Answer leave, corrections and expenses for any manager"), secret(Claims.REPAY, "Mark expense claims as paid back"), secret(PUNCH, "Send arrivals and leavings from a device"), secret(REPORTS, "See HR reports")));
        for (var type : List.of(hrPayBand, hrPayPlan, hrBenefitHolder, hrEmployee, hrJob, hrContract, hrDocument, hrStep, hrRoster, hrAttendance, hrCorrection, hrLeaveRequest, hrLeaveEntry, hrClaim, hrOpening, hrApplicant, hrInterview, hrOffer, hrSkillHeld, hrGoal, hrReviewRound, hrReview, hrFeedback, hrSurvey, hrStaffCase))
            type.permissions().forEach(p -> all.add(p.forStaff(Staff.SECRET)));
        for (var type : List.of(hrBenefit, hrPosition, hrChecklist, hrShift, hrWeek, hrWeekRule, hrHoliday, hrBranchTime, hrLeaveType, hrLeaveRule, hrClaimKind, hrSkill, hrHeadcountPlan))
            // Staff only need to see holidays, kinds of leave and kinds of expense.
            type.permissions().forEach(p -> all.add(List.of(HOLIDAY, LEAVE_TYPE, CLAIM_KIND).contains(type.key()) ? p : p.forStaff(Staff.NOTHING)));
        return new ModuleManifest("hr", "HR", List.of("contacts"), all);
    }
}
