package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.TICKET;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A ticket can start a task of a project or a deal, when those modules are there. Whoever has the ticket hears when that is finished, so nobody has to
 * go and look before answering the customer. It goes through the general records, so the help desk needs neither module.
 */
@RestController
@RequestMapping("/api/m/helpdesk/tickets/{id}/follow-ups")
class FollowUps {

    private static final String TASK = "projects.task", DEAL = "crm.deal";
    private static final Map<String, String> MODULES = Map.of(TASK, "projects", DEAL, "crm");
    private static final Map<String, String> ENDS = Map.of("DONE", "finished", "WON", "won", "LOST", "lost");

    /** @param end how it ended, or null while it is open */
    record Shown(UUID id, String type, String name, String end) {}
    /** @param mayMake the types this person may start; @param hidden how many others there are that this person may not see */
    record View(List<String> mayMake, List<Shown> made, int hidden) {}
    /** @param name null for the subject of the ticket; @param projectId for a task */
    record Start(String type, String name, UUID projectId) {}
    record Made(UUID id) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<RecordType> types;
    private final ObjectProvider<Tickets> tickets;

    FollowUps(DSLContext db, ObjectProvider<Records> records, ObjectProvider<RecordType> types, ObjectProvider<Tickets> tickets) {
        this.db = db;
        this.records = records;
        this.types = types;
        this.tickets = tickets;
    }

    private boolean here(String type) {
        return MODULES.containsKey(type) && types.stream().anyMatch(t -> t.key().equals(type))
                && db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT ? = ANY(modules_off) LIMIT 1", MODULES.get(type)) != null;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public View view(@PathVariable UUID id) {
        var me = Actor.current();
        var ticket = records.getObject().get(TICKET, id);
        var made = new ArrayList<Shown>();
        int hidden = 0;
        for (var row : db.fetch("SELECT type, record_id FROM helpdesk.follow_up WHERE ticket_id = ?::uuid ORDER BY created_at, id", id)) {
            var type = row.get(0, String.class);
            if (!here(type)) continue;
            var found = me.can(type + ".view") ? records.getObject().find(type, Records.Query.all().where("id", "is", row.get(1, UUID.class))).rows() : List.<com.modulyard.platform.records.Rec>of();
            if (found.isEmpty()) hidden++;
            else made.add(new Shown(found.getFirst().id(), type, found.getFirst().text("name"), ENDS.get(found.getFirst().text("state"))));
        }
        var mayMake = ticket.archived() || !me.can(TICKET + ".edit") ? List.<String>of() : List.of(TASK, DEAL).stream().filter(t -> here(t) && me.can(t + ".create") && (t.equals(TASK) || ticket.get("contactId") != null)).toList();
        return new View(mayMake, made, hidden);
    }

    @PostMapping
    @Transactional
    public Made start(@PathVariable UUID id, @RequestBody Start asked) {
        if (asked.type() == null || !here(asked.type())) throw Problem.notFound();
        var me = Actor.current();
        var all = records.getObject();
        all.need(TICKET, id, ".edit");
        me.require(asked.type() + ".create");
        var ticket = all.lock(TICKET, id);
        if (ticket.archived()) throw Problem.conflict("Restore this ticket first.");
        var values = new HashMap<String, Object>(Map.of("name", asked.name() == null || asked.name().isBlank() ? ticket.text("subject") : asked.name().strip()));
        if (asked.type().equals(TASK)) {
            if (asked.projectId() == null) throw Problem.invalidField("projectId", "Choose a project.");
            values.put("projectId", asked.projectId());
        } else {
            if (ticket.get("contactId") == null) throw Problem.conflict("Choose the customer of this ticket first.");
            values.put("contactId", ticket.link("contactId"));
        }
        var made = all.make(asked.type(), values);
        db.execute("INSERT INTO helpdesk.follow_up (company_id, ticket_id, type, record_id) VALUES (?::uuid, ?::uuid, ?, ?::uuid)", me.requireCompany(), id, asked.type(), made);
        all.set(TICKET, id, Map.of(), asked.type().equals(TASK) ? "started a task" : "started a deal");
        return new Made(made);
    }

    /** Told once each time it ends. Opened again, the next end is told too. */
    @EventListener
    void changed(RecordChanged change) {
        if (!MODULES.containsKey(change.type()) || change.created()) return;
        var row = db.fetchOne("SELECT ticket_id, told FROM helpdesk.follow_up WHERE type = ? AND record_id = ?::uuid", change.type(), change.id());
        if (row == null) return;
        var now = Actor.withModuleRights(() -> records.getObject().get(change.type(), change.id()));
        var end = ENDS.get(now.text("state"));
        if (row.get(1, Boolean.class) == (end != null)) return;
        db.execute("UPDATE helpdesk.follow_up SET told = ? WHERE type = ? AND record_id = ?::uuid", end != null, change.type(), change.id());
        if (end != null) tickets.getObject().followedUp(row.get(0, UUID.class), (change.type().equals(TASK) ? "The task" : "The deal") + " that this ticket started is " + end + ".");
    }
}
