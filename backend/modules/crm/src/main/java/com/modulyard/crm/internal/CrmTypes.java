package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CrmTypes {

    static final String REPORTS = "crm.reports.view";

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList();
    private static final Field FROM = Field.link("sourceId", "Source", SOURCE);
    private static final Field WANTS = Field.link("interestId", "Interested in", INTEREST);
    private static final Field WHERE = Field.link("areaId", "Area", AREA).hiddenInList();
    private static final Field WHY = Field.link("reasonId", "Reason", REASON).asReadOnly().hiddenInList();
    private static final Field CLOSE_NOTE = Field.of("closeNote", "About the reason", Kind.LONG_TEXT).asReadOnly().hiddenInList();
    private static final Field CLOSED = Field.of("closedOn", "Closed on", Kind.DATE).asReadOnly().hiddenInList();
    private static final Field ORDER = Field.of("position", "Order", Kind.WHOLE_NUMBER);

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData crmPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Calls, meetings and notes", "crm.activity").where("(t.contact_id = who.contact OR t.lead_id IN (SELECT l.id FROM crm.lead l WHERE (l.contact_id = who.contact OR lower(l.email) = who.email)) OR t.deal_id IN (SELECT d.id FROM crm.deal d WHERE who.contact IN (d.contact_id, d.person_id)))").erase("name = 'Erased'", "place", "note"),
                com.modulyard.platform.PersonalData.Place.of("Emails from the mailboxes of colleagues", "crm.own_email").where("lower(t.address) = lower(who.email)").delete(),
                com.modulyard.platform.PersonalData.Place.of("Follow-up emails", "crm.follow_up").where("t.email = lower(who.email)").delete(),
                com.modulyard.platform.PersonalData.Place.of("Customers in care", "crm.care").where("t.contact_id = who.contact").delete(),
                com.modulyard.platform.PersonalData.Place.of("What was noted about them in account plans", "crm.plan_person").where("t.contact_id = who.contact").delete(),
                com.modulyard.platform.PersonalData.Place.of("Leads", "crm.lead").orEmail("email").erase("name = 'Erased person'", "organisation", "job_title", "email", "phone", "city", "note", "close_note"),
                com.modulyard.platform.PersonalData.Place.of("Deals", "crm.deal").where("who.contact IN (t.contact_id, t.person_id)").erase("next_step", "note", "close_note"));
    }

    @Bean
    static ModuleTables crmTables() {
        return new ModuleTables("crm", List.of("contacts"));
    }

    @Bean
    RecordType lead(Leads leads) {
        return new RecordType(LEAD, "Lead", "Leads", "crm.lead", "name", NAME, Field.text("organisation", "Organisation").searchable(), Field.text("jobTitle", "Job title").hiddenInList(),
                Field.of("email", "Email", Kind.EMAIL).searchable(), Field.of("phone", "Phone", Kind.PHONE).searchable(), Field.text("city", "Town or city").hiddenInList(),
                Field.choice("state", "State", "NEW", "New", "WORKING", "Working on it", "CONVERTED", "Converted", "LOST", "Closed").startingWith("NEW").asRequired(),
                Field.of("score", "Score", Kind.WHOLE_NUMBER).asReadOnly(), FROM, WANTS, WHERE, Field.of("value", "Worth, about", Kind.MONEY), Field.of("mine", "Keep this with me", Kind.YES_NO).hiddenInList(), NOTE,
                Field.link("contactId", "Became", Contacts.CONTACT).asReadOnly().hiddenInList(), WHY, CLOSE_NOTE, CLOSED)
                .sortedBy("-createdAt").beforeSave(leads::check).afterSave(leads::saved).lockedWhen(Leads::locked)
                .action(new Action("reopen", "Open again", LEAD + ".edit", false, r -> r.text("state").equals("LOST"), leads::reopen));
    }

    @Bean
    RecordType deal(Deals deals) {
        return new RecordType(DEAL, "Deal", "Deals", "crm.deal", "name", NAME, Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(), Field.link("personId", "Person to talk to", Contacts.CONTACT).choosingFrom("kind=PERSON").hiddenInList(),
                Field.link("stageId", "Stage", STAGE), Field.link("pipelineId", "Pipeline", PIPELINE).asReadOnly().hiddenInList(), Field.choice("state", "State", "OPEN", "Open", "WON", "Won", "LOST", "Lost").asReadOnly(),
                Field.of("value", "Value", Kind.MONEY), Field.of("chance", "Chance %", Kind.DECIMAL), Field.of("expectedOn", "Expected on", Kind.DATE),
                Field.text("nextStep", "Next step"), Field.of("nextStepOn", "Next step on", Kind.DATE), Field.of("competitors", "Competitors", Kind.TAGS).hiddenInList(),
                FROM.hiddenInList(), Field.link("partnerId", "Brought by partner", PARTNER).hiddenInList(), Field.of("partnerPercent", "The partner gets, %", Kind.DECIMAL).hiddenInList(), Field.lines("shares", "Others who sell it too. The rest counts for the owner", "crm.deal_share", Field.link("personId", "Seller", Field.MEMBER).asRequired(), Field.of("percent", "Part, %", Kind.DECIMAL).asRequired()), WANTS.hiddenInList(), WHERE, NOTE, WHY, CLOSE_NOTE, CLOSED, Field.link("leadId", "From lead", LEAD).asReadOnly().hiddenInList())
                .sortedBy("-createdAt").beforeSave(deals::check).afterSave(deals::saved).lockedWhen(Deals::locked)
                .action(new Action("reopen", "Open again", DEAL + ".edit", false, r -> !r.text("state").equals("OPEN"), deals::reopen));
    }

    @Bean
    RecordType activity(Activities activities, Access access) {
        return new RecordType(ACTIVITY, "Activity", "Activities", "crm.activity", "name", Field.text("name", "What").asRequired().searchable(),
                Field.choice("kind", "Kind", "CALL", "Call", "MEETING", "Meeting", "EMAIL", "Email", "NOTE", "Note").asRequired(),
                Field.of("date", "Date", Kind.DATE).startingWith("TODAY"), Field.text("time", "Time, such as 14:30"), Field.of("minutes", "Minutes", Kind.WHOLE_NUMBER).hiddenInList(), Field.text("place", "Place").hiddenInList(), Field.of("done", "Done", Kind.YES_NO),
                Field.link("dealId", "Deal", DEAL), Field.link("leadId", "Lead", LEAD), Field.link("contactId", "Contact", Contacts.CONTACT), NOTE)
                .sortedBy("-date").beforeSave(activities::check).afterSave(activities::saved)
                .action(new Action("done", "Mark as done", ACTIVITY + ".edit", false, r -> !r.yes("done"), r -> { access.edit(ACTIVITY, r); activities.done(r); }));
    }

    @Bean
    RecordType pipeline(Pipelines pipelines) {
        return RecordType.forSetUp(PIPELINE, "Pipeline", "Pipelines", "crm.pipeline", "name", NAME, ORDER, Field.of("idleDays", "Days without activity before the owner is told", Kind.WHOLE_NUMBER).startingWith("14"))
                .sortedBy("position").beforeSave(pipelines::checkPipeline).afterSave(pipelines::renameStages).beforeArchive(pipelines::archivePipeline);
    }

    @Bean
    RecordType stage(Pipelines pipelines) {
        var fields = new ArrayList<>(List.of(Field.text("name", "Name").asReadOnly().searchable(), Field.link("pipelineId", "Pipeline", PIPELINE).asRequired().hiddenInList(), Field.text("label", "Stage").asRequired().hiddenInList(), ORDER, Field.of("chance", "Chance to win %", Kind.DECIMAL)));
        for (var need : List.of("needsValue", "Needs a value", "needsExpectedOn", "Needs an expected date", "needsPerson", "Needs a person to talk to", "needsNextStep", "Needs a next step", "needsCompetitors", "Needs competitors", "needsInterest", "Needs what they are interested in").stream().gather(java.util.stream.Gatherers.windowFixed(2)).toList()) {
            fields.add(Field.of(need.get(0), need.get(1), Kind.YES_NO).hiddenInList());
        }
        fields.add(Field.of("guide", "Guide for sellers: what to do and ask in this stage", Kind.LONG_TEXT).hiddenInList());
        return RecordType.forSetUp(STAGE, "Stage", "Stages", "crm.stage", "name", fields.toArray(Field[]::new)).beforeSave(pipelines::checkStage).beforeArchive(pipelines::archiveStage);
    }

    @Bean RecordType source() { return RecordType.forSetUp(SOURCE, "Source", "Sources", "crm.source", "name", NAME); }
    @Bean RecordType interest() { return RecordType.forSetUp(INTEREST, "Interest", "Interests", "crm.interest", "name", NAME); }

    @Bean
    RecordType reason() {
        return RecordType.forSetUp(REASON, "Reason", "Won and lost reasons", "crm.reason", "name", NAME, Field.choice("kind", "Used when", "WON", "A deal is won", "LOST", "A deal or lead is lost").asRequired());
    }

    @Bean
    RecordType area() {
        return RecordType.forSetUp(AREA, "Area", "Areas", "crm.area", "name", NAME, Field.of("places", "Towns and cities in it", Kind.TAGS));
    }

    @Bean
    RecordType assignRule() {
        return RecordType.forSetUp(ASSIGN_RULE, "Assignment rule", "Assignment rules", "crm.assign_rule", "name", NAME, ORDER, Field.link("areaId", "Only for area", AREA), Field.link("interestId", "Only when interested in", INTEREST), Field.link("sourceId", "Only from source", SOURCE),
                Field.choice("how", "Give each lead to", "TURN", "The next person in turn", "WORKLOAD", "Whoever has the fewest open leads and deals").startingWith("TURN").asRequired(),
                Field.lines("people", "People", "crm.assign_person", Field.link("personId", "Person", Field.MEMBER).asRequired()))
                .sortedBy("position").beforeSave(draft -> {
                    draft.setIfEmpty("position", 1);
                    var people = draft.lines("people");
                    if (people.isEmpty()) draft.problem("people", "Add at least one person.");
                    if (people.stream().map(p -> p.get("personId")).distinct().count() < people.size()) draft.problem("people", "Somebody is here twice.");
                });
    }

    @Bean
    RecordType emailTemplate(Emails emails) {
        return RecordType.forSetUp(EMAIL_TEMPLATE, "Email template", "Email templates", "crm.email_template", "name", NAME, Field.text("subject", "Subject").asRequired(), Field.of("text", "Text", Kind.LONG_TEXT).asRequired().hiddenInList()).beforeSave(emails::checkTemplate);
    }

    @Bean
    RecordType webForm() {
        return RecordType.forSetUp(WEB_FORM, "Web form", "Web forms", "crm.web_form", "name", NAME, Field.text("title", "Heading on the page").asRequired(), Field.of("intro", "Text under the heading", Kind.LONG_TEXT).hiddenInList(),
                Field.of("thanks", "Shown after sending", Kind.LONG_TEXT).startingWith("Thank you. We will answer soon.").hiddenInList(), FROM, WANTS, Field.text("code", "Code in the address").asReadOnly().hiddenInList())
                .beforeSave(draft -> {
                    draft.setIfEmpty("thanks", "Thank you. We will answer soon.");
                    if (draft.isNew()) draft.set("code", Tokens.make());
                });
    }

    @Bean
    ModuleManifest crmManifest(RecordType crmMeetingPage, RecordType crmTarget, RecordType crmAccountPlan, RecordType crmPartner, RecordType lead, RecordType deal, RecordType activity, RecordType pipeline, RecordType stage, RecordType source, RecordType interest, RecordType reason, RecordType area, RecordType assignRule, RecordType emailTemplate, RecordType webForm, RecordType scoreRule, RecordType crmCare, RecordType crmSequence) {
        var all = new ArrayList<Permission>(List.of(new Permission(REPORTS, "See CRM reports", false), new Permission(Emails.SEND, "Send emails to leads and customers", false)));
        for (var type : List.of(lead, deal, activity, crmAccountPlan, crmPartner, pipeline, stage, source, interest, reason, area, assignRule, emailTemplate, webForm, crmMeetingPage, scoreRule, crmCare, crmSequence)) all.addAll(type.permissions());
        crmTarget.permissions().forEach(p -> all.add(p.forStaff(p.key().endsWith(".view") || p.key().endsWith(".edit") ? ModuleManifest.Staff.OWN : ModuleManifest.Staff.NOTHING)));
        return new ModuleManifest("crm", "CRM", List.of("contacts"), all);
    }
}
