package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.projects.Projects;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BuildTypes {

    static final String MONEY = "construction.money.see", APPROVE = "construction.sheet.approve", PEOPLE = "construction.people.see", REPORTS = "construction.reports.see", SETTINGS = "construction.settings.manage";
    private static final List<String> BASIS = List.of("contacts", "catalogue", "accounting", "projects");

    private static Field text(String name, String title) { return Field.text(name, title); }
    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field number(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field moment(String name, String title) { return Field.of(name, title, Kind.MOMENT).asReadOnly().hiddenInList(); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    /** Nobody outside, and nobody without the right, learns what something costs us. */
    private static Field cost(String name, String title) { return Field.of(name, title, Kind.MONEY).sensitive(MONEY); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field file(String name, String title) { return Field.of(name, title, Kind.FILE).hiddenInList(); }
    private static Field no() { return Field.text("number", "Number").asReadOnly().searchable(); }
    private static Field project() { return Field.link("projectId", "Project", Projects.PROJECT).asRequired(); }
    private static Field item(String title) { return Field.link("workItemId", title, Projects.WORK_ITEM); }
    private static Field note() { return lng("note", "Note for us"); }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }
    private static Predicate<Rec> in(String... states) { return r -> List.of(states).contains(r.text("state")); }
    private static Optional<String> locked(boolean when, String why) { return when ? Optional.of(why) : Optional.empty(); }

    @Bean static ModuleTables constructionTables() { return new ModuleTables("construction", BASIS); }
    @Bean
    static PersonalData constructionPersonalData() {
        return new PersonalData(Place.of("Estimates", "construction.estimate").where("t.contact_id = who.contact").erase("address", "answered_by", "note"), Place.of("Questions about a building", "construction.question").where("t.contact_id = who.contact").erase("answered_by"),
                Place.of("Defects they repair", "construction.defect").where("t.contact_id = who.contact"), Place.of("Hired machines", "construction.machine").where("t.contact_id = who.contact"),
                Place.of("Day sheets", "construction.sheet_labour").where("t.contact_id = who.contact").erase("name = 'Erased'"));
    }
    @Bean NumberSeries constructionEstimateNumbers() { return new NumberSeries("EST", "Estimates of building work"); }
    @Bean NumberSeries constructionSheetNumbers() { return new NumberSeries("DSH", "Day sheets"); }
    @Bean NumberSeries constructionQuestionNumbers() { return new NumberSeries("QSN", "Questions about a building"); }
    @Bean NumberSeries constructionVariationNumbers() { return new NumberSeries("VAR", "Variations"); }
    @Bean NumberSeries constructionDefectNumbers() { return new NumberSeries("DFT", "Defects"); }
    @Bean NumberSeries constructionInspectionNumbers() { return new NumberSeries("SCHK", "Inspections on site"); }
    @Bean NumberSeries constructionIncidentNumbers() { return new NumberSeries("SAF", "Safety on site"); }
    @Bean
    ModuleManifest constructionManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(MONEY, "See what work, people and machines cost, and prices of estimates and variations", false, Staff.NOTHING), new Permission(APPROVE, "Approve day sheets", false, Staff.NOTHING), new Permission(PEOPLE, "See who was hurt in an accident", false, Staff.NOTHING),
                new Permission(REPORTS, "See the reports of construction", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of construction", false, Staff.NOTHING)));
        for (var key : List.of(ESTIMATE, RATE, RESOURCE, SHEET, MACHINE, DRAWING, QUESTION, VARIATION, DEFECT, INSPECTION, CHECKLIST, INCIDENT)) for (var type : types) if (type.key().equals(key)) for (var p : type.permissions())
            all.add(List.of(ESTIMATE, RATE, RESOURCE, VARIATION).contains(key) ? p.forStaff(Staff.NOTHING) : p);
        return new ModuleManifest("construction", "Construction", BASIS, all);
    }

    // ---- prices

    @Bean
    RecordType constructionResource(Prices rules) {
        return RecordType.forSetUp(RESOURCE, "Cost price", "Cost prices", "construction.resource", "name", text("name", "What").asRequired().searchable(), text("code", "Code").searchable(), Field.choice("kind", "Kind", "LABOUR", "People", "MATERIAL", "Material", "PLANT", "Machine", "SUBCONTRACT", "Subcontractor", "OTHER", "Other").asRequired().startingWith("LABOUR"),
                        text("unit", "Unit, such as hour, m³ or bag").asRequired(), cost("cost", "Cost of one unit"), number("waste", "Waste, in %").startingWith("0"), Field.link("itemId", "Catalogue item", Catalogue.ITEM).hiddenInList(), date("checkedOn", "Cost is from").asReadOnly(), note())
                .sortedBy("name").beforeSave(rules::checkResource).afterSave(rules::savedResource).beforeArchive(rules::archiveResource);
    }
    @Bean
    RecordType constructionRate(Prices rules) {
        return RecordType.forSetUp(RATE, "Rate of work", "Rates of work", "construction.rate", "name", text("code", "Code").asRequired().searchable(), text("name", "Work").asRequired().searchable(), text("section", "Part of the work, such as Foundations"), text("unit", "Unit").asRequired(), cost("cost", "Cost of one unit").asReadOnly(), number("hours", "Hours in one unit").asReadOnly(),
                        Field.lines("lines", "What goes into one unit", "construction.rate_line", Field.link("resourceId", "What", RESOURCE).asRequired(), number("quantity", "How much").asRequired()), note())
                .sortedBy("code").beforeSave(rules::checkRate).afterSave(rules::savedRate);
    }
    @Bean
    RecordType constructionEstimate(Prices rules, Access access) {
        return new RecordType(ESTIMATE, "Estimate", "Estimates", "construction.estimate", "name", no(), text("name", "Work").asRequired().searchable(), Field.link("contactId", "Client", Contacts.CONTACT).asRequired(), Field.of("address", "Where", Kind.LONG_TEXT).searchable().hiddenInList(), Field.choice("state", "State", "DRAFT", "Being worked out", "SENT", "Sent", "WON", "Won", "LOST", "Lost").asReadOnly(),
                date("dueOn", "Has to be sent by"), date("validUntil", "Valid until. Left empty, as usual").hiddenInList(), number("overhead", "Overhead on top of the cost, in %").hiddenInList().sensitive(MONEY), number("risk", "Risk on top, in %").hiddenInList().sensitive(MONEY), number("profit", "Profit on top, in %").hiddenInList().sensitive(MONEY),
                Field.lines("lines", "Work", "construction.estimate_line", text("section", "Part of the work"), Field.link("rateId", "Rate of work", RATE), text("code", "Number"), text("name", "What. Left empty, as the rate"), text("unit", "Unit"), number("quantity", "Quantity").asRequired(), cost("cost", "Cost each"), money("ownPrice", "Own price each"), money("price", "Price each").asReadOnly(), number("hours", "Hours each"), yes("optional", "Extra the client may choose"), yes("chosen", "Chosen")),
                money("total", "Price, without tax").asReadOnly(), cost("cost", "Expected cost").asReadOnly(), number("hours", "Hours of work").asReadOnly().hiddenInList(), lng("intro", "What the client reads first"), lng("terms", "Terms. Left empty, those from the settings"), note(), Field.link("beforeId", "Made from", ESTIMATE).asReadOnly().hiddenInList(), Field.link("projectId", "Project", Projects.PROJECT).asReadOnly().hiddenInList(),
                moment("sentAt", "Sent at"), moment("answeredAt", "Answered at"), text("answeredBy", "Answered by").asReadOnly().hiddenInList(), text("lostWhy", "Why it was lost").asReadOnly().hiddenInList())
                .sortedBy("-number").beforeSave(rules::check).beforeArchive(rules::archive)
                .printed(r -> "Estimate", r -> null, "overhead", "risk", "profit", "cost", "hours", "note", "state", "dueOn", "beforeId", "projectId", "sentAt", "lostWhy", "ownerId", "lines.rateId", "lines.cost", "lines.ownPrice", "lines.hours")
                .lockedWhen(r -> locked(!r.is("state", "DRAFT"), r.is("state", "WON") ? "The client said yes to this estimate." : "This estimate is with the client or answered. Open it again to change it."))
                .action(step(ESTIMATE, "send", "Send to the client", true, access, in("DRAFT", "SENT"), rules::send)).action(step(ESTIMATE, "reprice", "Take the costs of today", true, access, in("DRAFT"), rules::reprice)).action(step(ESTIMATE, "open", "Open it again", true, access, r -> !r.is("state", "DRAFT") && r.link("projectId") == null, rules::open));
    }

    // ---- on site

    @Bean
    RecordType constructionMachine(Site rules) {
        return new RecordType(MACHINE, "Machine", "Machines", "construction.machine", "name", text("name", "Name").asRequired().searchable(), text("number", "Number on it").searchable(), Field.choice("ownership", "Whose is it", "OWN", "Ours", "HIRED", "Hired").asRequired().startingWith("OWN"), Field.choice("state", "State", "READY", "Ready", "BROKEN", "Broken", "BACK", "Given back").asRequired().startingWith("READY"), Field.link("projectId", "Stands at", Projects.PROJECT),
                cost("hourCost", "Cost of an hour at work").hiddenInList(), cost("idleCost", "Cost of an hour waiting").hiddenInList(), Field.link("contactId", "Hired from", Contacts.CONTACT).hiddenInList(), date("hiredFrom", "Hired since").hiddenInList(), date("hiredUntil", "Hired until"), date("checkOn", "Next safety check on"), note())
                .sortedBy("name").beforeSave(rules::checkMachine);
    }
    @Bean
    RecordType constructionSheet(Site rules) {
        return new RecordType(SHEET, "Day sheet", "Day sheets", "construction.sheet", "number", no(), project(), date("date", "Day").asRequired().startingWith("TODAY"), Field.choice("state", "State", "OPEN", "Open", "APPROVED", "Approved").asReadOnly(),
                Field.lines("labour", "Who worked on what", "construction.sheet_labour", text("name", "Who or which crew").asRequired(), Field.link("resourceId", "Trade", RESOURCE), item("Work item"), number("people", "People").asRequired().startingWith("1"), number("hours", "Hours each").asRequired().startingWith("8"), cost("cost", "Cost of an hour"), Field.link("contactId", "Company", Contacts.CONTACT)),
                Field.lines("machines", "Machines", "construction.sheet_machine", Field.link("machineId", "Machine", MACHINE).asRequired(), item("Work item"), number("hours", "Hours at work"), number("idle", "Hours waiting"), cost("cost", "Cost at work").asReadOnly(), cost("idleCost", "Cost waiting").asReadOnly()),
                Field.lines("done", "What got done", "construction.sheet_done", item("Work item").asRequired(), number("quantity", "How much").asRequired(), text("place", "Where")),
                number("hours", "Hours").asReadOnly(), cost("cost", "Cost").asReadOnly(), note(), Field.link("approvedBy", "Approved by", Field.MEMBER).asReadOnly().hiddenInList(), moment("approvedAt", "Approved at"))
                .sortedBy("-date").beforeSave(rules::checkSheet).beforeArchive(rules::archiveSheet).lockedWhen(r -> locked(r.is("state", "APPROVED"), "This sheet was approved. Open it again to change it."))
                .action(new Action("approve", "Approve", APPROVE, false, in("OPEN"), rules::approve)).action(new Action("open", "Open it again", APPROVE, true, in("APPROVED"), rules::reopen));
    }
    @Bean
    RecordType constructionDrawing(Site rules, Access access) {
        return new RecordType(DRAWING, "Drawing", "Drawings", "construction.drawing", "name", text("code", "Number").asRequired().searchable(), text("name", "Name").asRequired().searchable(), project(), text("trade", "Trade, such as Structure or Electricity"), text("revision", "Revision").asRequired().startingWith("A"), date("issuedOn", "From").startingWith("TODAY"), Field.choice("state", "State", "CURRENT", "Build from this", "REPLACED", "Replaced").asReadOnly(), file("file", "Picture or PDF"), note())
                .sortedBy("code").beforeSave(rules::checkDrawing).beforeArchive(rules::archiveDrawing).action(step(DRAWING, "current", "Use this one again", true, access, in("REPLACED"), rules::current));
    }
    @Bean
    RecordType constructionChecklist(Site rules) {
        return RecordType.forSetUp(CHECKLIST, "Checklist for the site", "Checklists for the site", "construction.checklist", "name", text("name", "Name").asRequired().searchable(), Field.choice("kind", "For", "QUALITY", "Quality", "SAFETY", "Safety").asRequired().startingWith("QUALITY"), Field.lines("lines", "What is checked", "construction.checklist_line", text("text", "What").asRequired(), yes("must", "Must be answered"))).beforeSave(rules::checkList);
    }
    @Bean
    RecordType constructionInspection(Site rules, Access access) {
        return new RecordType(INSPECTION, "Inspection", "Inspections", "construction.inspection", "number", no(), project(), Field.link("checklistId", "Checklist", CHECKLIST).asRequired(), text("place", "Where").searchable(), date("date", "Day").startingWith("TODAY"), Field.choice("state", "State", "OPEN", "Open", "DONE", "Done").asReadOnly(), whole("bad", "Not good").asReadOnly(),
                Field.lines("lines", "Answers. Left empty, they come from the checklist", "construction.inspection_line", text("text", "What").asRequired(), yes("must", "Must be answered"), Field.choice("result", "Result", "GOOD", "Good", "BAD", "Not good", "NONE", "Does not apply"), text("note", "Note"), Field.link("defectId", "Defect", DEFECT).asReadOnly()),
                Field.link("doneBy", "Done by", Field.MEMBER).asReadOnly().hiddenInList(), moment("doneAt", "Done at"), note())
                .sortedBy("-date").beforeSave(rules::checkInspection).lockedWhen(r -> locked(r.is("state", "DONE"), "This inspection is done. Open it again to change it."))
                .action(step(INSPECTION, "finish", "Finish", false, access, in("OPEN"), rules::finish)).action(step(INSPECTION, "open", "Open it again", true, access, in("DONE"), rules::openInspection));
    }
    @Bean
    RecordType constructionIncident(Site rules, Access access) {
        return new RecordType(INCIDENT, "Safety report", "Safety", "construction.incident", "name", no(), text("name", "What happened, in a few words").asRequired().searchable(), Field.choice("kind", "Kind", "ACCIDENT", "Accident", "NEAR_MISS", "It almost went wrong", "DAMAGE", "Damage", "TALK", "Safety talk").asRequired().startingWith("NEAR_MISS"), project(), date("date", "Day").startingWith("TODAY"), Field.choice("state", "State", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(),
                lng("text", "What exactly happened, or what the talk was about"), lng("people", "Who was hurt").sensitive(PEOPLE), whole("count", "How many people took part in the talk").hiddenInList(), whole("lostDays", "Working days lost").startingWith("0"), yes("reported", "Reported to the office that asks for it").hiddenInList(), lng("action", "What we change, so it does not happen again"), Field.link("actionById", "Who does it", Field.MEMBER).hiddenInList(), date("dueOn", "Until"), file("photo", "Photo"))
                .sortedBy("-date").beforeSave(rules::checkIncident).lockedWhen(r -> locked(r.is("state", "CLOSED"), "This report is closed. Open it again to change it."))
                .action(step(INCIDENT, "close", "Close", false, access, in("OPEN"), rules::closeIncident)).action(step(INCIDENT, "open", "Open it again", false, access, in("CLOSED"), rules::openIncident));
    }

    // ---- with others

    @Bean
    RecordType constructionQuestion(Talks rules, Access access) {
        return new RecordType(QUESTION, "Question", "Questions", "construction.question", "name", no(), text("name", "About").asRequired().searchable(), project(), Field.of("text", "Question", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.link("contactId", "Who has to answer", Contacts.CONTACT).asRequired(), Field.link("drawingId", "Drawing", DRAWING).hiddenInList(), item("Work item").hiddenInList(), date("neededBy", "Needed by"),
                Field.choice("state", "State", "DRAFT", "Not sent", "SENT", "Waits for an answer", "ANSWERED", "Answered", "CLOSED", "Closed").asReadOnly(), moment("sentAt", "Sent at"), lng("answer", "Answer").asReadOnly(), text("answeredBy", "Answered by").asReadOnly().hiddenInList(), moment("answeredAt", "Answered at"), whole("extraDays", "Takes this many days longer").asReadOnly().hiddenInList(), yes("changesCost", "Changes the cost").asReadOnly().hiddenInList(), note())
                .sortedBy("-number").beforeSave(rules::checkQuestion).lockedWhen(r -> locked(!r.is("state", "DRAFT"), r.is("state", "CLOSED") ? "This question is closed." : "This question was sent, so its words stay."))
                .action(step(QUESTION, "send", "Send it", false, access, in("DRAFT", "SENT"), rules::ask)).action(step(QUESTION, "close", "Close", false, access, in("SENT", "ANSWERED", "DRAFT"), rules::closeQuestion)).action(step(QUESTION, "open", "Open it again", false, access, in("CLOSED"), rules::openQuestion));
    }
    @Bean
    RecordType constructionVariation(Talks rules, Access access) {
        return new RecordType(VARIATION, "Variation", "Variations", "construction.variation", "name", no(), text("name", "What changes").asRequired().searchable(), project(), Field.choice("reason", "Why", "CLIENT", "The client wants it", "DESIGN", "The design changed", "GROUND", "Not known before, such as the ground", "RULES", "An office asks for it", "OURS", "We suggest it", "OTHER", "Something else").asRequired().startingWith("CLIENT"), lng("text", "More about it. The client reads this"), Field.link("questionId", "After question", QUESTION).hiddenInList(),
                Field.lines("lines", "Work. A minus takes away agreed work", "construction.variation_line", item("Agreed work item, for more or less of it"), text("name", "Or new work"), text("unit", "Unit"), number("quantity", "Quantity").asRequired(), money("price", "Price each"), cost("cost", "Cost each"), text("code", "Number")),
                whole("days", "The end moves by days").startingWith("0"), money("total", "Price changes by, without tax").asReadOnly().sensitive(MONEY), cost("cost", "Expected cost changes by").asReadOnly().hiddenInList(), Field.choice("state", "State", "DRAFT", "Draft", "SENT", "Waits for an answer", "AGREED", "Agreed", "REFUSED", "Refused").asReadOnly(), moment("sentAt", "Sent at"), moment("answeredAt", "Answered at"), text("answeredBy", "Answered by").asReadOnly().hiddenInList(), text("refusedWhy", "Why it was refused").asReadOnly().hiddenInList(), note())
                .sortedBy("-number").beforeSave(rules::checkVariation).printed(r -> "Variation", r -> null, "cost", "note", "state", "questionId", "ownerId", "lines.cost", "lines.workItemId")
                .lockedWhen(r -> locked(!r.is("state", "DRAFT"), r.is("state", "AGREED") ? "This was agreed, and the project was changed." : "This is with the client or answered. Open it again to change it."))
                .beforeArchive(r -> { if (r.is("state", "AGREED")) throw com.modulyard.platform.Problem.conflict("This was agreed, so it stays. Write another variation that takes it back."); })
                .action(step(VARIATION, "send", "Send to the client", true, access, in("DRAFT", "SENT"), rules::propose)).action(step(VARIATION, "open", "Open it again", true, access, in("SENT", "REFUSED"), rules::openVariation));
    }
    @Bean
    RecordType constructionDefect(Talks rules, Access access) {
        return new RecordType(DEFECT, "Defect", "Defects", "construction.defect", "name", no(), text("name", "What is wrong").asRequired().searchable(), project(), text("place", "Where, such as Floor 2, bathroom").searchable(), Field.choice("stage", "Found", "BUILDING", "While building", "HANDOVER", "At handover", "WARRANTY", "In the warranty").asRequired().startingWith("BUILDING"), yes("urgent", "Urgent"), Field.link("contactId", "Who repairs it", Contacts.CONTACT), date("dueOn", "Until"),
                Field.choice("state", "State", "OPEN", "Open", "FIXED", "Repaired, look at it", "DONE", "Good").asReadOnly(), lng("note", "More about it. Who repairs it reads this"), file("photo", "Photo"), Field.link("drawingId", "On drawing", DRAWING).hiddenInList(), number("x", "Place on the drawing, from the left").hiddenInList(), number("y", "Place on the drawing, from the top").hiddenInList(),
                moment("toldAt", "Sent at"), moment("fixedAt", "Repaired at"), lng("fixedNote", "What was repaired").asReadOnly(), file("fixedPhoto", "Photo after the repair"), moment("doneAt", "Checked at"))
                .sortedBy("-number").beforeSave(rules::checkDefect).lockedWhen(r -> locked(r.is("state", "DONE"), "This was repaired and checked."))
                .action(step(DEFECT, "send", "Send to who repairs it", false, access, r -> r.is("state", "OPEN") && r.link("contactId") != null, rules::send)).action(step(DEFECT, "accept", "It is good", false, access, in("FIXED", "OPEN"), rules::accept)).action(step(DEFECT, "back", "Not good yet", true, access, in("FIXED", "DONE"), rules::back));
    }
}
