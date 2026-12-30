package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Training;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RiskTypes {

    static final String REPORTS = "risk.reports.see", SETTINGS = "risk.settings.manage", HURT = "risk.injuries.see";
    private static final String BRANCH = "organisation.branch";
    private static final String[] UNITS = {"DAY", "Days", "WEEK", "Weeks", "MONTH", "Months", "YEAR", "Years"};
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NUMBER = Field.text("number", "Number").asReadOnly().searchable();
    private static final Field NOTE = longText("note", "Note");

    @Bean
    static ModuleTables riskTables() { return new ModuleTables("risk", List.of("contacts")); }

    @Bean NumberSeries riskInspectionNumbers() { return new NumberSeries("INS", "Inspections"); }
    @Bean NumberSeries riskIncidentNumbers() { return new NumberSeries("INC", "Incidents"); }
    @Bean NumberSeries riskActionNumbers() { return new NumberSeries("ACT", "Actions"); }
    @Bean NumberSeries riskRiskNumbers() { return new NumberSeries("RSK", "Risks"); }
    @Bean NumberSeries riskAuditNumbers() { return new NumberSeries("AUD", "Audits"); }
    @Bean NumberSeries riskFindingNumbers() { return new NumberSeries("FND", "Audit findings"); }

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field person(String name, String title) { return Field.link(name, title, Field.MEMBER); }
    private static Field longText(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field set(Field field) { return field.asReadOnly().hiddenInList(); }

    /** Only in an app that has the learning module. */
    private static Stream<Field> course(ListableBeanFactory beans, String title) {
        return beans.getBeanNamesForType(Training.class, false, false).length == 0 ? Stream.of() : Stream.of(Field.link("courseId", title, Training.COURSE).hiddenInList().sensitive(Training.COURSE + ".view"));
    }

    @Bean
    RecordType riskRequirement() {
        return RecordType.forSetUp(REQUIREMENT, "Requirement", "Requirements", "risk.requirement", "name", NAME,
                Field.choice("source", "Who asks it", "LAW", "The law", "BUYER", "A buyer", "STANDARD", "A standard", "COMPANY", "Our own rule").asRequired().startingWith("LAW"),
                Field.choice("state", "Do we meet it", "UNKNOWN", "Not checked yet", "MET", "Yes", "PARTLY", "Partly", "NOT_MET", "No").asRequired().startingWith("UNKNOWN"), person("assigneeId", "Who looks after it"), date("reviewOn", "Look at it again on"),
                Field.text("reference", "Where it is written, such as a section").hiddenInList(), Field.text("url", "Web address").hiddenInList(), Field.link("askedById", "Buyer or authority", Contacts.CONTACT).hiddenInList(),
                longText("detail", "What it asks"), longText("stateNote", "How we know"))
                .beforeSave(d -> { if (d.get("url") != null && !d.text("url").matches("https?://\\S+")) d.problem("url", "Enter a full address that begins with https://"); });
    }

    @Bean
    RecordType riskLicence(Licences licences) {
        return RecordType.forSetUp(LICENCE, "Licence", "Licences and insurance", "risk.licence", "name", NAME, Field.choice("kind", "Kind", "LICENCE", "Licence", "PERMIT", "Permit", "INSURANCE", "Insurance", "CERTIFICATE", "Certificate").asRequired().startingWith("LICENCE"),
                Field.choice("state", "State", "VALID", "Valid", "RENEWING", "Being renewed", "ENDED", "Ended").asReadOnly(), Field.text("number", "Its number").searchable(), date("validFrom", "Valid from").hiddenInList(), date("validUntil", "Valid until, empty when it has no end"),
                person("assigneeId", "Who renews it"), whole("daysBefore", "Days before the end to start").startingWith("60").hiddenInList(), Field.link("issuerId", "Given by", Contacts.CONTACT).hiddenInList(), Field.link("branchId", "Branch", BRANCH).hiddenInList(),
                Field.link("requirementId", "Requirement", REQUIREMENT).hiddenInList(), Field.lines("steps", "Steps to renew it", "risk.licence_step", Field.text("text", "Step").asRequired(), Field.of("done", "Done", Kind.YES_NO)), NOTE)
                .sortedBy("validUntil").beforeSave(licences::check).action(new Action("begin", "Start to renew", LICENCE + ".edit", false, r -> !r.is("state", "RENEWING"), licences::begin));
    }

    @Bean
    RecordType riskDuty(Duties duties) {
        return RecordType.forSetUp(DUTY, "Duty", "Duties", "risk.duty", "name", NAME, person("assigneeId", "Who does it").asRequired(), whole("every", "Every").asRequired().startingWith("1").hiddenInList(), Field.choice("everyUnit", "Days, weeks, months or years", UNITS).asRequired().startingWith("MONTH").hiddenInList(),
                date("startOn", "First day it is due").asRequired().startingWith("TODAY").hiddenInList(), date("nextOn", "Next on").asReadOnly(), whole("daysBefore", "Make the task so many days before").startingWith("0").hiddenInList(),
                Field.choice("countFrom", "Count the next time from", "FIXED", "The day it was due", "DONE", "The day it was done").asRequired().startingWith("FIXED").hiddenInList(), Field.of("proofNeeded", "Needs proof", Kind.YES_NO).startingWith("true").hiddenInList(),
                Field.link("checklistId", "Do it with a checklist", CHECKLIST).hiddenInList(), Field.link("requirementId", "Because of this requirement", REQUIREMENT), Field.link("controlId", "Shows that this control works", CONTROL).hiddenInList(), longText("instructions", "Instructions"))
                .sortedBy("nextOn").beforeSave(duties::check).afterSave(duties::saved).beforeArchive(duties::archive);
    }

    @Bean
    RecordType riskTask(Duties duties) {
        return new RecordType(TASK, "Due duty", "Due duties", "risk.task", "name", Field.text("name", "Duty").asReadOnly().searchable(), date("dueOn", "Due on").asReadOnly(), Field.choice("state", "State", "OPEN", "Open", "DONE", "Done", "EXCUSED", "Excused").asReadOnly(),
                person("assigneeId", "Who does it"), Field.link("dutyId", "Comes from", DUTY).asReadOnly().hiddenInList(), set(Field.of("proofNeeded", "Needs proof", Kind.YES_NO)), longText("instructions", "Instructions").asReadOnly(),
                person("doneById", "Done by").asReadOnly().hiddenInList(), Field.of("doneAt", "Done at", Kind.MOMENT).asReadOnly(), set(longText("result", "Result")), set(person("excusedById", "Excused by")), set(longText("excuse", "Why it was excused")))
                .sortedBy("-dueOn").createdBySystem().beforeSave(duties::checkTask).afterSave(duties::savedTask).lockedWhen(r -> r.is("state", "OPEN") || r.archived() ? Optional.empty() : Optional.of("This is closed."))
                .beforeArchive(r -> { throw Problem.conflict("What was due stays on record. Excuse it when it does not have to be done."); })
                .action(new Action("again", "Open again", TASK + ".edit", true, r -> !r.is("state", "OPEN"), duties::again));
    }

    @Bean
    RecordType riskPaper() {
        return RecordType.forSetUp(PAPER, "Proof", "Proofs", "risk.paper", "name", NAME, date("validUntil", "Good until, empty without an end"), person("assigneeId", "Who keeps it up to date"),
                Field.lines("requirements", "Shows that we meet", "risk.paper_requirement", Field.link("requirementId", "Requirement", REQUIREMENT).asRequired(), Field.text("part", "Which part of it")), NOTE)
                .beforeSave(d -> { if (d.lines("requirements").stream().map(l -> l.get("requirementId")).distinct().count() < d.lines("requirements").size()) d.problem("requirements", "Each requirement is needed once."); });
    }

    @Bean
    RecordType riskControl() {
        return RecordType.forSetUp(CONTROL, "Control", "Controls", "risk.control", "name", NAME, Field.choice("kind", "What it does", "PREVENT", "Stops it from happening", "DETECT", "Shows it early", "REPAIR", "Limits the damage").asRequired().startingWith("PREVENT"),
                Field.choice("works", "Does it work", "UNKNOWN", "Not checked yet", "WELL", "Well", "PARTLY", "Partly", "NOT", "No").asRequired().startingWith("UNKNOWN"), person("assigneeId", "Who looks after it"), longText("detail", "How it works"));
    }

    @Bean
    RecordType riskChecklist(Inspections inspections, ListableBeanFactory beans) {
        return RecordType.forSetUp(CHECKLIST, "Checklist", "Checklists", "risk.checklist", "name", Stream.concat(Stream.of(NAME, longText("about", "What it is for"), Field.lines("lines", "Questions", "risk.checklist_line", Field.text("section", "Part"), Field.text("text", "Question").asRequired(),
                Field.choice("kind", "Answer", "CHECK", "Good or not", "NUMBER", "A number", "TEXT", "Text"), Field.text("unit", "Unit"), Field.of("lowest", "Lowest", Kind.DECIMAL), Field.of("highest", "Highest", Kind.DECIMAL), Field.of("critical", "Important", Kind.YES_NO), Field.of("photo", "Needs a photo", Kind.YES_NO)),
                person("actionById", "When something is not good, who puts it right. Empty to make no action").hiddenInList(), whole("actionDays", "Days to put it right").startingWith("7").hiddenInList()), course(beans, "Course this person has to take then")).toArray(Field[]::new))
                .beforeSave(inspections::checkList);
    }

    @Bean
    RecordType riskInspection(Inspections inspections) {
        return new RecordType(INSPECTION, "Inspection", "Inspections", "risk.inspection", "name", NUMBER, Field.text("name", "Name, empty for the checklist and place").searchable(), Field.link("checklistId", "Checklist", CHECKLIST).asRequired().hiddenInList(), Field.text("place", "Place"), Field.link("branchId", "Branch", BRANCH).hiddenInList(),
                date("dueOn", "On").startingWith("TODAY"), person("assigneeId", "Who inspects"), Field.choice("state", "State", "OPEN", "Open", "DONE", "Finished", "CANCELLED", "Cancelled").asReadOnly(), Field.of("score", "Good, %", Kind.DECIMAL).asReadOnly(),
                set(whole("good", "Good")), whole("bad", "Not good").asReadOnly(), set(whole("criticalBad", "Important ones not good")), set(person("doneById", "Finished by")), set(Field.of("doneAt", "Finished at", Kind.MOMENT)), set(Field.link("taskId", "For the duty", TASK)), set(Field.link("auditId", "For the audit", AUDIT)), NOTE)
                .sortedBy("-dueOn").beforeSave(inspections::check).afterSave(inspections::saved).lockedWhen(r -> r.is("state", "OPEN") || r.archived() ? Optional.empty() : Optional.of(r.is("state", "DONE") ? "This inspection is finished. It stays as it was." : "This inspection was cancelled."))
                .beforeArchive(r -> { if (r.is("state", "OPEN")) throw Problem.conflict("Finish or cancel this inspection first."); })
                .action(new Action("cancel", "Cancel inspection", INSPECTION + ".edit", true, r -> r.is("state", "OPEN"), inspections::cancel));
    }

    @Bean
    RecordType riskIncident(Cases cases) {
        return new RecordType(INCIDENT, "Incident", "Incidents", "risk.incident", "title", NUMBER, Field.text("title", "What happened, in a few words").asRequired().searchable(), Field.choice("kind", "Kind", "ACCIDENT", "Accident, someone was hurt", "INCIDENT", "Incident, something went wrong", "NEAR_MISS", "Near miss, it almost went wrong").asRequired().startingWith("INCIDENT"),
                Field.choice("severity", "How bad", "SMALL", "Small", "MEDIUM", "Medium", "SERIOUS", "Serious", "VERY_SERIOUS", "Very serious").asRequired().startingWith("SMALL"), Field.choice("state", "State", "NEW", "New", "INVESTIGATING", "Being investigated", "CLOSED", "Closed").asReadOnly(),
                Field.of("happenedAt", "When", Kind.MOMENT), Field.text("place", "Where"), Field.link("branchId", "Branch", BRANCH).hiddenInList(), longText("detail", "What happened"), longText("doneAtOnce", "What was done at once"), Field.of("hurt", "Someone was hurt", Kind.YES_NO).hiddenInList(),
                Field.lines("people", "People who were hurt", "risk.incident_person", Field.text("name", "Name").asRequired(), Field.choice("relation", "Is", "STAFF", "Works here", "CONTRACTOR", "Contractor", "VISITOR", "Visitor", "OTHER", "Someone else"), Field.text("injury", "Injury"),
                        Field.choice("treatment", "Treatment", "NONE", "None", "FIRST_AID", "First aid", "DOCTOR", "Doctor", "HOSPITAL", "Hospital"), whole("daysAway", "Days away from work")).sensitive(HURT),
                person("assigneeId", "Who investigates"), Field.lines("whys", "Ask why, again and again", "risk.incident_why", Field.text("text", "Because").asRequired()),
                Field.choice("causeKind", "The cause has to do with", "PEOPLE", "People", "EQUIPMENT", "Machines and tools", "WAY_OF_WORKING", "The way of working", "MATERIAL", "Material", "SURROUNDINGS", "The surroundings", "MANAGEMENT", "Management").hiddenInList(),
                longText("cause", "The cause"), longText("lesson", "What we learned"), date("toldOn", "An authority or insurer was told on").hiddenInList(), Field.text("toldNote", "Who was told, and its reference").hiddenInList(),
                set(Field.of("closedAt", "Closed at", Kind.MOMENT)), set(person("closedById", "Closed by")))
                .sortedBy("-happenedAt").beforeSave(cases::checkIncident).afterSave(cases::savedIncident).printPictures(r -> true).lockedWhen(r -> r.is("state", "CLOSED") && !r.archived() ? Optional.of("This incident is closed.") : Optional.empty())
                .beforeArchive(r -> { if (!r.is("state", "CLOSED")) throw Problem.conflict("Close this incident first."); })
                .action(new Action("take", "I look into this", Cases.HANDLE, false, r -> r.is("state", "NEW"), cases::take)).action(new Action("close", "Close incident", Cases.HANDLE, true, r -> r.is("state", "INVESTIGATING"), cases::close))
                .action(new Action("again", "Open again", Cases.HANDLE, true, r -> r.is("state", "CLOSED"), cases::reopen));
    }

    @Bean
    RecordType riskAction(Cases cases, ListableBeanFactory beans) {
        return new RecordType(ACTION, "Action", "Actions", "risk.action", "title", Stream.concat(Stream.of(NUMBER, Field.text("title", "What has to be done").asRequired().searchable(), Field.choice("kind", "Kind", "CORRECT", "Corrects a problem", "PREVENT", "Prevents a problem").asRequired().startingWith("CORRECT").hiddenInList(),
                Field.choice("state", "State", "OPEN", "Open", "DONE", "Done, to be confirmed", "CLOSED", "Confirmed", "CANCELLED", "Not needed").asReadOnly(), Field.choice("priority", "Priority", "LOW", "Low", "NORMAL", "Normal", "HIGH", "High", "URGENT", "Urgent").asRequired().startingWith("NORMAL"),
                person("assigneeId", "Who does it").asRequired(), date("dueOn", "Due on").asRequired(), longText("detail", "More about it"), Field.of("proofNeeded", "Needs proof", Kind.YES_NO).startingWith("false").hiddenInList(), Field.link("incidentId", "Because of the incident", INCIDENT).hiddenInList(), Field.link("findingId", "Because of the audit finding", FINDING).hiddenInList(),
                Field.link("inspectionId", "Because of the inspection", INSPECTION).hiddenInList(), Field.link("riskId", "Because of the risk", RISK).hiddenInList(), Field.link("requirementId", "Because of the requirement", REQUIREMENT).hiddenInList(),
                set(longText("result", "What was done")), set(person("doneById", "Done by")), set(Field.of("doneAt", "Done at", Kind.MOMENT)), set(date("checkOn", "See whether it worked on")), set(person("checkedById", "Confirmed by")), set(Field.of("checkedAt", "Confirmed at", Kind.MOMENT)), set(longText("checkNote", "How we know")), set(whole("timesFailed", "Times it did not work"))), course(beans, "Course this person has to take first")).toArray(Field[]::new))
                .sortedBy("dueOn").beforeSave(cases::checkAction).afterSave(cases::savedAction).lockedWhen(r -> r.is("state", "OPEN") || r.archived() ? Optional.empty() : Optional.of(r.is("state", "DONE") ? "This is done, and waits until someone else confirms that it worked." : "This action is closed."))
                .beforeArchive(r -> { if (List.of("OPEN", "DONE").contains(r.text("state"))) throw Problem.conflict("This action is still open."); });
    }

    @Bean
    RecordType riskRisk(Ratings ratings) {
        return RecordType.forSetUp(RISK, "Risk", "Risks", "risk.risk", "name", NUMBER, Field.text("name", "What could happen").asRequired().searchable(), Field.choice("category", "Category", "SAFETY", "Safety and health", "LEGAL", "Law and contracts", "MONEY", "Money", "OPERATIONS", "Daily work", "PEOPLE", "People", "TECHNOLOGY", "Computers and data", "MARKET", "Customers and market", "OTHER", "Other").asRequired(),
                longText("cause", "Why it could happen"), longText("consequence", "What it would do to us"), person("assigneeId", "Who looks after it"), whole("chance", "Chance before controls, 1 rare to 5 almost sure").asRequired().hiddenInList(), whole("effect", "Effect before controls, 1 small to 5 disaster").asRequired().hiddenInList(),
                Field.lines("controls", "Controls", "risk.risk_control", Field.link("controlId", "Control", CONTROL).asRequired(), Field.text("note", "Note")), whole("chanceNow", "Chance with the controls").hiddenInList(), whole("effectNow", "Effect with the controls").hiddenInList(),
                whole("score", "Score").asReadOnly(), Field.choice("level", "Level", "LOW", "Low", "MEDIUM", "Medium", "HIGH", "High", "EXTREME", "Extreme").asReadOnly(), Field.choice("answer", "What we do", "REDUCE", "Make it smaller", "SHARE", "Share it, such as with insurance", "AVOID", "Avoid it", "ACCEPT", "Accept it").asRequired().startingWith("REDUCE").hiddenInList(),
                whole("reviewEvery", "Look again every so many months").startingWith("6").hiddenInList(), date("reviewOn", "Look again on"), NOTE)
                .sortedBy("-score").beforeSave(ratings::check).afterSave(ratings::saved);
    }

    @Bean
    RecordType riskAudit(Audits audits) {
        return RecordType.forSetUp(AUDIT, "Audit", "Audits", "risk.audit", "name", NUMBER, NAME, Field.choice("kind", "Kind", "INTERNAL", "We look at ourselves", "SUPPLIER", "We look at a supplier", "BUYER", "A buyer or authority looks at us").asRequired().startingWith("INTERNAL"), Field.link("contactId", "Supplier or buyer", Contacts.CONTACT), date("startsOn", "From").asRequired().startingWith("TODAY"), date("endsOn", "Until"), person("assigneeId", "Who leads it"), Field.choice("state", "State", "PLANNED", "Planned", "RUNNING", "Running", "REPORTED", "Reported").asReadOnly(),
                Field.link("checklistId", "Questions", CHECKLIST).hiddenInList(), longText("scope", "What is looked at"), set(longText("conclusion", "Conclusion")), set(Field.of("reportedAt", "Report made at", Kind.MOMENT)), set(person("reportedById", "Report made by")))
                .sortedBy("-startsOn").beforeSave(audits::check).afterSave(audits::saved).lockedWhen(r -> r.is("state", "REPORTED") && !r.archived() ? Optional.of("The report is made, so this audit stays as it was.") : Optional.empty())
                .beforeArchive(r -> { if (r.is("state", "RUNNING")) throw Problem.conflict("Make the report of this audit first."); }).action(new Action("start", "Start audit", AUDIT + ".edit", false, r -> r.is("state", "PLANNED"), audits::start));
    }

    @Bean
    RecordType riskFinding(Audits audits) {
        return RecordType.forSetUp(FINDING, "Finding", "Audit findings", "risk.finding", "title", NUMBER, Field.text("title", "What was found").asRequired().searchable(), Field.link("auditId", "Audit", AUDIT).asRequired(),
                Field.choice("kind", "Kind", "MAJOR", "Serious", "MINOR", "Minor", "IDEA", "Could be better", "GOOD", "Good example").asRequired().startingWith("MINOR"), Field.link("requirementId", "Requirement", REQUIREMENT), longText("detail", "What was seen"))
                .sortedBy("-number").beforeSave(audits::checkFinding).lockedWhen(r -> audits.reported(r) && !r.archived() ? Optional.of("The report of this audit is made, so its findings stay as they were.") : Optional.empty())
                .beforeArchive(r -> { if (audits.reported(r)) throw Problem.conflict("The report of this audit is made, so its findings stay as they were."); });
    }

    @Bean
    ModuleManifest riskManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Duties.EXCUSE, "Excuse a duty that was due", false, Staff.NOTHING), new Permission(Cases.HANDLE, "Investigate and close incidents", false, Staff.NOTHING),
                new Permission(Cases.CONFIRM, "Confirm that actions worked, and cancel them", false, Staff.NOTHING), new Permission(HURT, "See who was hurt and how", false, Staff.SECRET), new Permission(Audits.REPORT, "Make audit reports", false, Staff.NOTHING),
                new Permission(REPORTS, "See risk and compliance reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change risk settings", false, Staff.NOTHING),
                new Permission(TransactionHolds.RELEASE, "Release business transaction holds", false, Staff.NOTHING)));
        // Everyone may report an incident, and sees only their own. Planning work for others is for those a role allows it.
        var planned = List.of(ACTION + ".create", INSPECTION + ".create", TASK + ".create");
        for (var key : List.of(INCIDENT, TASK, INSPECTION, ACTION, LICENCE, REQUIREMENT, DUTY, RISK, CONTROL, AUDIT, FINDING, CHECKLIST)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> t.permissions().stream()
                .map(p -> planned.contains(p.key()) ? new Permission(p.key(), p.title(), p.scoped(), Staff.NOTHING) : List.of(INCIDENT, RISK, AUDIT, FINDING).contains(key) && p.key().endsWith(".view") ? new Permission(p.key(), p.title(), p.scoped(), key.equals(INCIDENT) ? Staff.OWN : Staff.NOTHING) : p).forEach(all::add));
        // Plans and substances are for everybody to look up. People see the equipment they have and the exceptions they asked for.
        for (var key : List.of(PLAN, DRILL, SUBSTANCE, GEAR, EXCEPTION, READING, PAPER, ROOM, PROCESSING, DATA_REQUEST, BREACH, TransactionHolds.HOLD)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> t.permissions().stream().map(p -> p.forStaff(p.key().endsWith(".view") && List.of(PLAN, SUBSTANCE).contains(key) ? Staff.USUAL
                : key.equals(GEAR) && p.key().endsWith(".view") || key.equals(EXCEPTION) && !p.key().endsWith(".export") ? Staff.OWN : Staff.NOTHING)).forEach(all::add));
        // Even managers do not read these unless a role says so: a report may be about them.
        types.stream().filter(t -> t.key().equals(CONCERN)).forEach(t -> t.permissions().stream().map(p -> p.forStaff(Staff.SECRET)).forEach(all::add));
        return new ModuleManifest("risk", "Risk and compliance", List.of("contacts"), all);
    }
}
