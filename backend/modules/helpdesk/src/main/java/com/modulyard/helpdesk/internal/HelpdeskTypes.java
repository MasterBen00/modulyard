package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class HelpdeskTypes {

    static final String ANSWER = "helpdesk.message.create";
    static final String MERGE = "helpdesk.ticket.merge";
    static final String RECEIVE = "helpdesk.email.receive";
    static final String REPORTS = "helpdesk.reports.view";
    static final String SETTINGS = "helpdesk.settings.manage";

    static final String[] PRIORITIES = {"URGENT", "Urgent", "HIGH", "High", "NORMAL", "Normal", "LOW", "Low"};
    static final String[] KINDS = {"QUESTION", "Question", "PROBLEM", "Problem", "REQUEST", "Request", "COMPLAINT", "Complaint"};
    static final String[] SOURCES = {"EMAIL", "Email", "FORM", "Web form", "PORTAL", "Customer page", "API", "API or import", "MANUAL", "Added by hand", "STAFF", "A colleague", "CHAT", "Live chat", "WHATSAPP", "WhatsApp"};

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData helpdeskPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Messages on tickets", "helpdesk.message").where("t.ticket_id IN (SELECT k.id FROM helpdesk.ticket k WHERE (k.contact_id = who.contact OR lower(k.requester_email) = who.email))").erase("author_name", "author_email", "sent_to", "text = 'Erased'"),
                com.modulyard.platform.PersonalData.Place.of("Support plans", "helpdesk.support_contract").erase("name = 'Erased'", "note"),
                com.modulyard.platform.PersonalData.Place.of("Answers about our help", "helpdesk.survey").erase("comment"),
                com.modulyard.platform.PersonalData.Place.of("Tickets", "helpdesk.ticket").orEmail("requester_email").erase("subject = 'Erased'", "description", "requester_name", "requester_email", "requester_phone").busyWhen("t.state IN ('NEW', 'OPEN', 'WAITING')", "A ticket is still open."));
    }

    @Bean
    static ModuleTables helpdeskTables() {
        return new ModuleTables("helpdesk", List.of("contacts", "catalogue", "accounting"));
    }

    private static Predicate<Rec> in(String... states) { return r -> List.of(states).contains(r.text("state")); }

    @Bean
    RecordType ticket(Tickets tickets) {
        return new RecordType(TICKET, "Ticket", "Tickets", "helpdesk.ticket", "subject", Field.text("subject", "Subject").asRequired().searchable(),
                Field.text("number", "Number").asReadOnly().searchable(),
                Field.choice("state", "State", "NEW", "New", "OPEN", "Open", "WAITING", "Waiting for customer", "SOLVED", "Solved", "CLOSED", "Closed without answer", "MERGED", "Merged").asRequired().startingWith("NEW"),
                Field.of("dueAt", "Due", Kind.MOMENT).asReadOnly(), Field.choice("priority", "Priority", PRIORITIES).asRequired().startingWith("NORMAL"),
                Field.link("queueId", "Queue", QUEUE), Field.link("assigneeId", "Assigned to", Field.MEMBER), Field.link("contactId", "Customer", Contacts.CONTACT),
                Field.text("requesterName", "Customer's name").hiddenInList(), Field.of("requesterEmail", "Customer's email", Kind.EMAIL).hiddenInList().searchable(), Field.of("requesterPhone", "Customer's phone", Kind.PHONE).asReadOnly().hiddenInList().searchable(),
                Field.choice("kind", "Type", KINDS), Field.of("tags", "Tags", Kind.TAGS), Field.of("description", "What did the customer ask?", Kind.LONG_TEXT).hiddenInList().searchable(),
                Field.choice("source", "Came by", SOURCES).asReadOnly().hiddenInList(), Field.of("escalated", "Needs help now", Kind.YES_NO).asReadOnly().hiddenInList(),
                Field.of("firstReplyAt", "First reply", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("solvedAt", "Solved", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.of("reopened", "Times reopened", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(),
                Field.link("mergedIntoId", "Merged into", TICKET).asReadOnly().hiddenInList(), Field.link("splitFromId", "Split from", TICKET).asReadOnly().hiddenInList())
                .sortedBy("dueAt").beforeSave(tickets::check).afterSave(tickets::saved).beforeArchive(tickets::checkArchive)
                .lockedWhen(r -> in("MERGED").test(r) ? Optional.of("This was merged into another ticket. Go there instead.") : Optional.empty())
                .action(new Action("take", "Assign to me", ANSWER, false, r -> in("NEW", "OPEN", "WAITING").test(r) && Actor.current().userId() != null && !Actor.current().userId().equals(r.get("assigneeId")), tickets::take))
                .action(new Action("solve", "Mark as solved", ANSWER, false, in("NEW", "OPEN", "WAITING"), r -> tickets.to(r, "SOLVED", "solved")))
                .action(new Action("wait", "Wait for customer", ANSWER, false, in("NEW", "OPEN"), r -> tickets.to(r, "WAITING", "waiting for the customer")))
                .action(new Action("close", "Close without answer", ANSWER, true, in("NEW", "OPEN", "WAITING"), r -> tickets.to(r, "CLOSED", "closed without answer")))
                .action(new Action("reopen", "Open again", ANSWER, false, in("WAITING", "SOLVED", "CLOSED"), r -> tickets.to(r, "OPEN", "opened again")))
                .action(new Action("contact", "Add customer to contacts", Contacts.CONTACT + ".create", false, r -> in("NEW", "OPEN", "WAITING", "SOLVED").test(r) && r.get("contactId") == null && (r.get("requesterEmail") != null || r.get("requesterPhone") != null), tickets::addContact));
    }

    @Bean
    RecordType helpArticle() {
        return new RecordType(ARTICLE, "Help article", "Help articles", "helpdesk.article", "title", Field.text("title", "Title").asRequired().searchable(), Field.text("topic", "Topic"),
                Field.choice("state", "State", "DRAFT", "Draft", "PUBLIC", "Public", "STAFF", "Only for our staff").asRequired().startingWith("DRAFT"), Field.of("body", "Text", Kind.LONG_TEXT).asRequired().hiddenInList(),
                Field.of("helpful", "Said it helped", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("notHelpful", "Said it did not", Kind.WHOLE_NUMBER).asReadOnly())
                .beforeSave(d -> d.setIfEmpty("state", "DRAFT"));
    }

    @Bean
    RecordType savedReply() {
        return new RecordType(SAVED_REPLY, "Saved reply", "Saved replies", "helpdesk.saved_reply", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("queueId", "Only for queue", QUEUE),
                Field.of("text", "Text. These are filled in: " + SavedReplies.NAMES, Kind.LONG_TEXT).asRequired().hiddenInList()).beforeSave(SavedReplies::check);
    }

    @Bean
    RecordType ticketQueue() {
        return RecordType.forSetUp(QUEUE, "Queue", "Queues", "helpdesk.queue", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("teamId", "Team", TEAM).asRequired(),
                Field.choice("assignBy", "Assign new tickets", "HAND", "By hand", "TURN", "By turn", "WORKLOAD", "To the least busy person", "SKILL", "By skill, matching tags and type").asRequired().startingWith("HAND"),
                Field.link("serviceTargetId", "Service target", SERVICE_TARGET), Field.of("inForm", "Customers can choose it in the web form", Kind.YES_NO), Field.of("forStaff", "Colleagues can ask here", Kind.YES_NO))
                .beforeSave(d -> d.setIfEmpty("assignBy", "HAND"));
    }

    @Bean
    RecordType helpTeam() {
        return RecordType.forSetUp(TEAM, "Support team", "Support teams", "helpdesk.team", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("leadId", "Gets help requests", Field.MEMBER),
                Field.lines("members", "People", "helpdesk.team_member", Field.link("memberId", "Person", Field.MEMBER).asRequired(), Field.of("skills", "Skills", Kind.TAGS), Field.of("away", "Away", Kind.YES_NO)))
                .beforeSave(HelpdeskTypes::checkTeam);
    }

    private static void checkTeam(Draft d) {
        var seen = new HashSet<Object>();
        var members = d.lines("members");
        for (int i = 0; i < members.size(); i++) if (members.get(i).get("memberId") != null && !seen.add(members.get(i).get("memberId"))) d.problem("members." + i + ".memberId", "This person is already in the list.");
    }

    @Bean
    RecordType serviceTarget(Plans plans) {
        return RecordType.forSetUp(SERVICE_TARGET, "Service target", "Service targets", "helpdesk.service_target", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("workingHoursId", "Working hours", WORKING_HOURS).asRequired(),
                Field.lines("goals", "Answer within these working hours", "helpdesk.service_goal", Field.choice("priority", "Priority", PRIORITIES).asRequired(), Field.of("firstReplyHours", "First reply, hours", Kind.DECIMAL), Field.of("solutionHours", "Solution, hours", Kind.DECIMAL)))
                .beforeSave(plans::checkTarget);
    }

    @Bean
    RecordType workingHours(Plans plans) {
        return RecordType.forSetUp(WORKING_HOURS, "Working hours", "Working hours", "helpdesk.working_hours", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("timeZone", "Time zone, such as Asia/Dhaka"),
                Field.lines("days", "Open", "helpdesk.working_day", Field.choice("day", "Day", "MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday").asRequired(),
                        Field.text("opens", "From").asRequired().startingWith("09:00"), Field.text("closes", "To").asRequired().startingWith("17:00")),
                Field.lines("holidays", "Holidays", "helpdesk.holiday", Field.of("date", "Date", Kind.DATE).asRequired(), Field.text("title", "Name").asRequired())).beforeSave(plans::checkHours);
    }

    @Bean
    RecordType helpSurvey() {
        return new RecordType(SURVEY, "Survey answer", "Survey answers", "helpdesk.survey", "name", Field.text("name", "Ticket").asReadOnly().searchable(), Field.link("ticketId", "Open ticket", TICKET).asReadOnly().hiddenInList(), Field.link("contactId", "Customer", Contacts.CONTACT).asReadOnly(),
                Field.of("score", "Score, 1 to 5", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("comment", "Comment", Kind.LONG_TEXT).asReadOnly(), Field.of("askedAt", "Asked", Kind.MOMENT).asReadOnly(), Field.of("answeredAt", "Answered", Kind.MOMENT).asReadOnly())
                .createdBySystem().sortedBy("-askedAt").beforeArchive(r -> { throw Problem.conflict("Survey answers stay with their ticket."); });
    }

    @Bean
    ModuleManifest helpdeskManifest(RecordType ticket, RecordType helpArticle, RecordType savedReply, RecordType ticketQueue, RecordType helpTeam, RecordType serviceTarget, RecordType workingHours, RecordType helpSurvey, RecordType supportContract, RecordType supportPlan, RecordType helpProblem, RecordType helpQuality, RecordType helpBlockedSender, RecordType helpRepair, RecordType helpVisit, RecordType helpVisitKind, RecordType helpQuestion) {
        var all = new ArrayList<Permission>(List.of(new Permission(ANSWER, "Answer customers and write private notes", false), new Permission(MERGE, "Merge, split and link tickets", false),
                new Permission(RECEIVE, "Hand in email for the help desk (for an API key)", false), new Permission(REPORTS, "See help desk reports", false), new Permission(SETTINGS, "Change help desk settings", false)));
        for (var type : List.of(ticket, helpArticle, savedReply, ticketQueue, helpTeam, serviceTarget, workingHours, helpSurvey, supportContract, supportPlan, helpProblem, helpRepair, helpVisit, helpVisitKind, helpQuestion)) all.addAll(type.permissions());
        for (var type : List.of(helpQuality, helpBlockedSender)) type.permissions().forEach(p -> all.add(p.forStaff(ModuleManifest.Staff.NOTHING)));
        all.add(new Permission(Repairs.BILL, "Start invoices from completed repairs", false, ModuleManifest.Staff.NOTHING));
        all.add(new Permission(Repairs.ISSUE, "Issue stock to completed repairs", false, ModuleManifest.Staff.NOTHING));
        return new ModuleManifest("helpdesk", "Help desk", List.of("contacts", "catalogue", "accounting"), all);
    }

    @Bean NumberSeries helpVisitNumbers() { return new NumberSeries("FV", "Visits to customers"); }
    @Bean NumberSeries repairNumbers() { return new NumberSeries("FIX", "Repairs of customers' things"); }
    @Bean NumberSeries ticketNumbers() { return new NumberSeries("HD", "Tickets"); }
}
