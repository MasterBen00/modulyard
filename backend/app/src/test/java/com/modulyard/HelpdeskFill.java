package com.modulyard;

import static com.modulyard.Fill.add;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class HelpdeskFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new HelpdeskDesk(owner);
        d.start();
        var settings = d.settings();
        settings.put("articlesOpen", true);
        settings.put("chatOpen", true);
        d.save(settings);
        add(owner, "helpdesk.working_hours", Map.of("name", "Holidays", "days", List.of(Map.of("day", "MONDAY", "opens", "09:00", "closes", "10:00")), "holidays", List.of(Map.of("date", "2026-12-25", "title", "Off"))));
        add(owner, "helpdesk.question", Map.of("title", "How long is the warranty?", "answers", List.of(Map.of("body", "Two years."))));
        add(owner, "helpdesk.saved_reply", Map.of("name", "Hello", "text", "Hello {name}"));
        var article = add(owner, "helpdesk.article", Map.of("title", "Opening times", "state", "PUBLIC", "body", "From nine."));
        owner.post("/api/open/helpdesk/" + owner.companyId() + "/articles/" + article + "/feedback", Map.of("helpful", true)).ok();
        var ticket = d.ticket("Broken", "fill@example.test");
        add(owner, "helpdesk.support_contract", Map.of("contactId", add(owner, "contacts.contact", Map.of("name", "Covered", "kind", "PERSON")), "planId", add(owner, "helpdesk.support_plan", Map.of("name", "Gold", "tickets", 5))));
        var other = d.ticket("Other", "fill@example.test");
        // Without the module for projects there is no task to follow it up with.
        var projects = "projects";
        if (Fill.has(owner, projects, "project")) owner.post("/api/m/helpdesk/tickets/" + ticket + "/follow-ups", Map.of("type", projects + ".task", "projectId", add(owner, projects + ".project", Map.of("name", "Follow-up work")))).ok();
        else IntegrationTest.everything().sql("INSERT INTO helpdesk.follow_up (company_id, ticket_id, type, record_id) VALUES (?, ?::uuid, ? || '.task', uuidv7())").params(owner.companyId(), ticket, projects).update();
        owner.post("/api/m/helpdesk/tickets/" + ticket + "/link", Map.of("other", other, "on", true)).ok();
        owner.post("/api/m/helpdesk/tickets/" + ticket + "/here", Map.of("writing", false)).ok();
        add(owner, "helpdesk.problem", Map.of("name", "Printer", "tickets", List.of(Map.of("ticketId", ticket))));
        add(owner, "helpdesk.blocked_sender", Map.of("address", "@spam.test"));
        IntegrationTest.everything().sql("INSERT INTO helpdesk.quality (company_id, name, ticket_id, person_id, correct, clear, friendly, checked_on) SELECT company_id, number, id, ?::uuid, 4, 4, 5, current_date FROM helpdesk.ticket WHERE id = ?::uuid").params(HelpdeskDesk.userId(owner), ticket).update();
        add(owner, "helpdesk.repair", Map.of("product", "Drill", "contactId", add(owner, "contacts.contact", Map.of("name", "Has a drill", "kind", "PERSON")), "receivedOn", "2026-01-05", "decision", "DATE", "problem", "Smokes", "lines", java.util.List.of(Map.of("kind", "PART", "text", "Motor", "quantity", 1, "price", 30))));
        var kind = add(owner, "helpdesk.visit_kind", Map.of("name", "Repair at home", "steps", List.of(Map.of("text", "Switch the power off", "needed", true))));
        add(owner, "helpdesk.visit", Map.of("title", "Lamp", "address", "Road 1", "kindId", kind, "ticketId", ticket, "parts", List.of(Map.of("text", "Bulb", "quantity", 1))));
        owner.post("/api/m/helpdesk/chats").ok();
        owner.post("/api/open/helpdesk/" + owner.companyId() + "/chat", Map.of("name", "Visitor", "email", "visitor@example.test", "text", "Hello?")).ok();
        d.reply(ticket, "Sent", "WAITING").ok();
        d.reply(ticket, "Done", "SOLVED").ok();
    }
}
