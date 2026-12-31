package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Everything that happens to a ticket. */
@Component
class Tickets {

    static final int LONGEST = 20_000;
    private static final Set<String> DONE = Set.of("SOLVED", "CLOSED", "MERGED");

    /** @param organisation where this person works, or the organisation itself */
    private record Contact(UUID id, String name, String email, UUID organisation) {}
    /** Someone who writes to us. @param externalId the mail's own id, or null */
    record Writer(String name, String email, String externalId, boolean automatic, String phone) {
        Writer(String name, String email, String externalId, boolean automatic) { this(name, email, externalId, automatic, null); }
    }
    record Reply(String text, String then, UUID after, boolean anyway) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Clocks clocks;
    private final Assigning assigning;
    private final Outgoing outgoing;
    private final Settings settings;
    private final Numbers numbers;
    private final Notifications notifications;
    private final History history;
    private final Company.Current companies;

    Tickets(DSLContext db, ObjectProvider<Records> records, Clocks clocks, Assigning assigning, Outgoing outgoing, Settings settings, Numbers numbers, Notifications notifications, History history, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.clocks = clocks;
        this.assigning = assigning;
        this.outgoing = outgoing;
        this.settings = settings;
        this.numbers = numbers;
        this.notifications = notifications;
        this.history = history;
        this.companies = companies;
    }

    // Rules for saving

    void check(Draft d) {
        var actor = Actor.current();
        var before = d.before();
        d.setIfEmpty("state", "NEW");
        d.setIfEmpty("priority", "NORMAL");
        if (before == null) {
            d.setIfEmpty("source", actor.userId() != null && actor.sessionId() == null ? "API" : "MANUAL");
            d.setIfEmpty("queueId", settings.get().queueId());
        } else {
            // What the customer first wrote stays as it was.
            d.set("description", before.get("description"));
        }
        if (d.text("state").equals("MERGED") && (before == null || !before.text("state").equals("MERGED"))) d.problem("state", "Use Merge, so you can choose the other ticket.");
        customer(d);
        if (!d.problems().isEmpty()) return;
        moved(before == null ? null : before.text("state"), d.text("state"), before).forEach(d::set);

        // The owner decides who may see a ticket, so it always follows the person it is assigned to.
        if (before != null && Objects.equals(d.get("assigneeId"), before.get("assigneeId")) && !Objects.equals(d.get("ownerId"), before.get("ownerId"))) d.set("assigneeId", d.get("ownerId"));
        if (before == null && d.get("assigneeId") == null && d.get("ownerId") != null && !d.get("ownerId").equals(actor.userId())) d.set("assigneeId", d.get("ownerId"));
        boolean otherQueue = before != null && d.get("queueId") != null && !Objects.equals(d.get("queueId"), before.get("queueId"));
        if (!DONE.contains(d.text("state")) && (before == null ? d.get("assigneeId") == null : otherQueue && Objects.equals(d.get("assigneeId"), before.get("assigneeId")))) {
            var next = assigning.choose(d.link("queueId"), d.text("kind"), (String[]) d.get("tags"));
            if (next != null || before == null) d.set("assigneeId", next);
        }
        d.set("ownerId", d.get("assigneeId"));
        if (before == null) d.set("number", numbers.next("HD", companies.get().today()));
        else if (d.get("assigneeId") != null && !d.get("assigneeId").equals(before.get("assigneeId"))) tellAssignee(before.id(), before.text("number"), d.text("subject"), d.link("assigneeId"));
    }

    private void customer(Draft d) {
        var before = d.before();
        var email = d.text("requesterEmail");
        if (before == null) {
            if (d.get("contactId") == null && email != null) d.set("contactId", find(email));
        } else if (d.get("contactId") != null && !d.get("contactId").equals(before.get("contactId")) && before.get("contactId") != null && Objects.equals(email, before.text("requesterEmail"))) {
            // Another contact is another person to answer.
            d.set("requesterEmail", null);
            d.set("requesterName", null);
        }
        if (d.get("contactId") != null && (d.get("requesterEmail") == null || d.get("requesterName") == null)) {
            var contact = contact(d.link("contactId"));
            if (contact == null) return;
            d.setIfEmpty("requesterEmail", contact.email());
            d.setIfEmpty("requesterName", contact.name());
        }
        if (before != null && !same(d.text("requesterEmail"), before.text("requesterEmail"))) {
            // The earlier customer's addresses end here, also those of tickets merged into this one, and the new customer sees only what comes next.
            db.execute("UPDATE helpdesk.ticket SET link_key = gen_random_uuid() WHERE id = ?::uuid OR merged_into_id = ?::uuid", before.id(), before.id());
            if (before.get("requesterEmail") != null) db.execute("UPDATE helpdesk.message SET hidden = true WHERE ticket_id = ?::uuid", before.id());
        }
    }

    private static boolean same(String a, String b) { return a == null ? b == null : a.equalsIgnoreCase(b); }

    private Contact contact(UUID id) {
        return db.resultQuery("SELECT id, name, email, coalesce(organisation_id, CASE WHEN kind = 'ORGANISATION' THEN id END) FROM contacts.contact WHERE id = ?::uuid", id)
                .fetchOne(r -> new Contact(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class)));
    }

    /** A person before an organisation, as one address can belong to both. */
    private UUID find(String email) {
        var row = db.fetchOne("""
                SELECT c.id FROM contacts.contact c WHERE c.archived_at IS NULL AND (lower(c.email) = lower(?) OR EXISTS (SELECT 1 FROM contacts.channel h WHERE h.parent_id = c.id AND h.kind = 'EMAIL' AND lower(h.value) = lower(?)))
                 ORDER BY c.kind DESC, c.id LIMIT 1""", email, email);
        return row == null ? null : row.get(0, UUID.class);
    }

    /** What else changes when a ticket goes from one state to another. */
    private static Map<String, Object> moved(String from, String to, Rec before) {
        var more = new HashMap<String, Object>();
        if (to.equals(from)) return more;
        if (to.equals("SOLVED")) more.put("solvedAt", OffsetDateTime.now());
        else if ("SOLVED".equals(from) && !DONE.contains(to)) {
            more.put("solvedAt", null);
            more.put("reopened", (Integer) before.get("reopened") + 1);
        }
        return more;
    }

    void saved(Rec ticket) {
        var id = ticket.id();
        boolean isNew = ticket.version() == 1;
        if (isNew) {
            if (ticket.text("description") != null) addCustomer(id, ticket.text("description"), new Writer(ticket.text("requesterName"), ticket.text("requesterEmail"), null, false));
            if (ticket.get("assigneeId") != null) tellAssignee(id, ticket.text("number"), ticket.text("subject"), ticket.link("assigneeId"));
            else if (!DONE.contains(ticket.text("state"))) tellTeam(ticket, "New ticket " + ticket.text("number") + ": " + ticket.text("subject"));
        }
        clocks.follow(ticket);
        // A ticket that starts as solved was brought in from somewhere else, so nobody is waiting to be asked.
        if (!isNew && ticket.text("state").equals("SOLVED") && settings.get().survey()) ask(ticket);
    }

    void checkArchive(Rec ticket) {
        if (!DONE.contains(ticket.text("state"))) throw Problem.conflict("Solve or close this ticket first.");
    }

    // Telling people

    /** A mail service works with somebody's API key. That person still wants to know what it brought. */
    private void tell(Notifications.Kind kind, java.util.Collection<UUID> people, String text, UUID ticket) {
        if (Actor.current().sessionId() == null) notifications.remind(kind, people, text, TICKET, ticket);
        else notifications.send(kind, people, text, TICKET, ticket);
    }

    private void tellAssignee(UUID id, String number, String subject, UUID person) {
        tell(Notifications.Kind.TASK, Set.of(person), number + " is yours: " + subject, id);
    }

    private void tellTeam(Rec ticket, String text) {
        var team = db.fetch("SELECT m.member_id FROM helpdesk.team_member m JOIN helpdesk.queue q ON q.team_id = m.parent_id WHERE q.id = ?::uuid AND NOT m.away", ticket.link("queueId")).getValues(0, UUID.class);
        tell(Notifications.Kind.ALERT, team, text, ticket.id());
    }

    // Messages

    private Records records() { return records.getObject(); }

    private Rec locked(UUID id) {
        var ticket = records().lock(TICKET, id);
        if (ticket.text("state").equals("MERGED")) throw Problem.conflict("This ticket was merged into another one. Go there instead.");
        if (ticket.archived()) throw Problem.conflict("Restore this ticket first.");
        return ticket;
    }

    private static String clean(String text, String help) {
        if (text == null || text.isBlank()) throw Problem.invalidField("text", help);
        if (text.length() > LONGEST) throw Problem.invalidField("text", "Use at most 20,000 characters.");
        return text.strip();
    }

    private void change(Rec ticket, String state, Map<String, Object> more, String action) {
        var values = new LinkedHashMap<>(moved(ticket.text("state"), state, ticket));
        values.putAll(more);
        values.put("state", state);
        records().set(TICKET, ticket.id(), values, action);
    }

    /** @return the address it was sent to, or null when the ticket has none */
    String reply(UUID id, Reply reply) {
        Actor.current().require(HelpdeskTypes.ANSWER);
        var text = clean(reply.text(), "Write your answer first.");
        var then = reply.then() == null ? "WAITING" : reply.then();
        if (!Set.of("OPEN", "WAITING", "SOLVED").contains(then)) throw Problem.invalidField("then", "Choose one from the list.");
        // The lock makes a second answer wait until the first one is saved, and then it sees it.
        var ticket = locked(id);
        if (reply.after() != null && !reply.anyway()) {
            var newer = db.fetchOne("""
                    SELECT coalesce(author_name, author_email, 'The customer') FROM helpdesk.message WHERE ticket_id = ?::uuid AND kind <> 'NOTE' AND NOT automatic AND id <> ?::uuid
                       AND created_at >= (SELECT created_at FROM helpdesk.message WHERE id = ?::uuid) ORDER BY created_at DESC LIMIT 1""", id, reply.after(), reply.after());
            if (newer != null) throw Problem.conflict(newer.get(0, String.class) + " wrote while you were writing. Read it first, then send your answer.");
        }
        var to = outgoing.reply(id, text);
        var more = new HashMap<String, Object>();
        if (ticket.get("firstReplyAt") == null) more.put("firstReplyAt", OffsetDateTime.now());
        if (ticket.get("assigneeId") == null && Actor.current().userId() != null) {
            more.put("assigneeId", Actor.current().userId());
            more.put("ownerId", Actor.current().userId());
        }
        change(ticket, then, more, "answered");
        return to;
    }

    void note(UUID id, String text) {
        Actor.current().require(HelpdeskTypes.ANSWER);
        var ticket = locked(id);
        addNote(id, clean(text, "Write a note first."));
        if (ticket.get("assigneeId") != null) tell(Notifications.Kind.COMMENT, Set.of(ticket.link("assigneeId")), "A new private note on " + ticket.text("number") + ": " + ticket.text("subject"), id);
    }

    /** Work that this ticket started has ended. Whoever did it may know nothing of the help desk. */
    void followedUp(UUID id, String news) {
        var ticket = Actor.withModuleRights(() -> records().get(TICKET, id));
        addNote(id, news);
        var text = ticket.text("number") + ", " + ticket.text("subject") + ": " + news;
        if (ticket.get("assigneeId") != null) tell(Notifications.Kind.TASK, Set.of(ticket.link("assigneeId")), text, id);
        else if (!DONE.contains(ticket.text("state")) && ticket.get("queueId") != null) tellTeam(ticket, text);
    }

    private void addNote(UUID ticket, String text) {
        var user = Actor.current().userId();
        db.execute("INSERT INTO helpdesk.message (company_id, ticket_id, kind, author_id, author_name, text) VALUES (?::uuid, ?::uuid, 'NOTE', ?::uuid, (SELECT name FROM platform.app_user WHERE id = ?::uuid), ?)",
                Actor.current().requireCompany(), ticket, user, user, text);
    }

    /** A note that nobody typed. Like every note, only the company sees it. */
    void systemNote(UUID ticket, String text) {
        db.execute("INSERT INTO helpdesk.message (company_id, ticket_id, kind, automatic, text) VALUES (?::uuid, ?::uuid, 'NOTE', true, ?)", Actor.current().requireCompany(), ticket, text);
    }

    private void addCustomer(UUID ticket, String text, Writer writer) {
        db.execute("INSERT INTO helpdesk.message (company_id, ticket_id, kind, automatic, author_name, author_email, text, external_id) VALUES (?::uuid, ?::uuid, 'CUSTOMER', ?, ?, ?, ?, ?)",
                Actor.current().requireCompany(), ticket, writer.automatic(), writer.name(), writer.email(), text, writer.externalId());
    }

    // What customers do. Whoever calls these has checked that the person may.

    UUID open(String source, String subject, String text, UUID queue, UUID contact, Writer writer) {
        var values = new HashMap<String, Object>();
        var line = subject == null ? "" : subject.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        values.put("subject", line.isEmpty() ? "No subject" : line.substring(0, Math.min(line.length(), 300)));
        values.put("description", cut(text));
        values.put("source", source);
        values.put("requesterName", writer.name());
        values.put("requesterEmail", writer.email());
        values.put("requesterPhone", writer.phone());
        values.put("queueId", queue);
        values.put("contactId", contact);
        var id = Actor.withModuleRights(() -> records().make(TICKET, values));
        if (writer.externalId() != null || writer.automatic()) db.execute("UPDATE helpdesk.message SET external_id = ?, automatic = ? WHERE ticket_id = ?::uuid AND kind = 'CUSTOMER'", writer.externalId(), writer.automatic(), id);
        return id;
    }

    private static String cut(String text) {
        var plain = text == null || text.isBlank() ? "(empty message)" : text.strip();
        return plain.length() <= LONGEST ? plain : plain.substring(0, LONGEST - 40).strip() + "\n\n(The rest was too long.)";
    }

    /** Tells the customer that the ticket exists. @return whether something was sent */
    boolean confirm(UUID id) {
        if (!settings.get().confirm()) return false;
        var number = db.fetchSingle("SELECT number FROM helpdesk.ticket WHERE id = ?::uuid", id).get(0, String.class);
        return outgoing.automatic(id, "Thank you for writing to us. We got your request, and its number is " + number + ". We will answer as soon as we can.");
    }

    void said(UUID id, String text, Writer writer) {
        Actor.withModuleRights(() -> {
            var ticket = locked(id);
            addCustomer(id, cut(text), writer);
            // "I am on holiday" is worth reading, but it is not an answer.
            if (writer.automatic()) return null;
            change(ticket, ticket.text("state").equals("NEW") ? "NEW" : "OPEN", Map.of(), "got an answer from the customer");
            var news = "New answer on " + ticket.text("number") + ": " + ticket.text("subject");
            if (ticket.get("assigneeId") != null) tell(Notifications.Kind.COMMENT, Set.of(ticket.link("assigneeId")), news, id);
            else tellTeam(ticket, news);
            return null;
        });
    }

    void solvedByCustomer(UUID id) {
        Actor.withModuleRights(() -> {
            var ticket = locked(id);
            if (DONE.contains(ticket.text("state"))) return null;
            // The page they are on asks how it went, so no email is needed.
            if (settings.get().survey()) addSurvey(ticket);
            change(ticket, "SOLVED", Map.of(), "solved by the customer");
            return null;
        });
    }

    private boolean addSurvey(Rec ticket) {
        return db.execute("INSERT INTO helpdesk.survey (company_id, name, ticket_id, contact_id, owner_id) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::uuid) ON CONFLICT (company_id, ticket_id) DO NOTHING",
                Actor.current().requireCompany(), ticket.text("number") + ": " + ticket.text("subject"), ticket.id(), ticket.get("contactId"), ticket.get("assigneeId")) == 1;
    }

    private void ask(Rec ticket) {
        if (ticket.get("requesterEmail") == null || db.fetchOne("SELECT 1 FROM helpdesk.survey WHERE ticket_id = ?::uuid LIMIT 1", ticket.id()) != null) return;
        if (outgoing.automatic(ticket.id(), "We marked your request as solved. How did we do? Tell us on the page of your request. If something is still wrong, write to us there.")) addSurvey(ticket);
    }

    // Actions

    void take(Rec ticket) {
        var me = Actor.current().userId();
        records().set(TICKET, ticket.id(), Map.of("assigneeId", me, "ownerId", me), "taken");
    }

    void to(Rec ticket, String state, String action) { change(ticket, state, Map.of(), action); }

    void addContact(Rec ticket) {
        var email = ticket.text("requesterEmail");
        var phone = ticket.text("requesterPhone");
        var id = email == null ? null : find(email);
        if (id == null) {
            var values = new HashMap<String, Object>(Map.of("name", ticket.text("requesterName") == null ? email == null ? phone : email : ticket.text("requesterName"), "kind", "PERSON", "customer", true));
            if (email != null) values.put("email", email);
            if (phone != null) values.put("phone", phone);
            id = records().create(com.modulyard.contacts.Contacts.CONTACT, values);
        }
        records().set(TICKET, ticket.id(), Map.of("contactId", id), "customer added to contacts");
    }

    // Merge, split and link

    /** The same person, or people of the same organisation. */
    private boolean sameCustomer(Rec a, Rec b) {
        if (a.text("requesterEmail") != null && same(a.text("requesterEmail"), b.text("requesterEmail"))) return true;
        if (a.get("contactId") == null || b.get("contactId") == null) return false;
        var one = contact(a.link("contactId"));
        var two = contact(b.link("contactId"));
        return one.id().equals(two.id()) || (one.organisation() != null && one.organisation().equals(two.organisation()));
    }

    void merge(UUID from, UUID into) {
        Actor.current().require(HelpdeskTypes.MERGE);
        if (from.equals(into)) throw Problem.invalidField("into", "Choose another ticket.");
        // Always in the same order, so two people merging the same pair cannot block each other.
        var first = locked(from.compareTo(into) < 0 ? from : into);
        var second = locked(from.compareTo(into) < 0 ? into : from);
        var source = first.id().equals(from) ? first : second;
        var target = first.id().equals(from) ? second : first;
        // Whoever typed an email address into the chat can read that chat, and nobody checked the address.
        if (target.text("source").equals("CHAT")) throw Problem.invalidField("into", "Nobody checked who is in a live chat. Merge the chat into the other ticket instead.");
        if (!sameCustomer(source, target)) throw Problem.invalidField("into", "These tickets are from different customers, who would then read each other's messages. Link them instead.");
        db.execute("UPDATE helpdesk.message SET ticket_id = ?::uuid, from_ticket_id = coalesce(from_ticket_id, ticket_id) WHERE ticket_id = ?::uuid", into, from);
        db.execute("UPDATE helpdesk.ticket SET merged_into_id = ?::uuid WHERE merged_into_id = ?::uuid", into, from);
        db.execute("""
                INSERT INTO helpdesk.ticket_link (company_id, first_id, second_id) SELECT company_id, least(other, ?::uuid), greatest(other, ?::uuid)
                  FROM (SELECT company_id, CASE WHEN first_id = ?::uuid THEN second_id ELSE first_id END AS other FROM helpdesk.ticket_link WHERE ?::uuid IN (first_id, second_id)) l WHERE other <> ?::uuid ON CONFLICT DO NOTHING
                """, into, into, from, from, into);
        db.execute("DELETE FROM helpdesk.ticket_link WHERE ?::uuid IN (first_id, second_id)", from);
        records().set(TICKET, from, Map.of("state", "MERGED", "mergedIntoId", into), "merged into " + target.text("number"));
        systemNote(into, source.text("number") + " was merged into this ticket.");
        // An unanswered question stays unanswered.
        boolean waiting = Set.of("NEW", "OPEN").contains(source.text("state")) && !Set.of("NEW", "OPEN").contains(target.text("state"));
        change(target, waiting ? "OPEN" : target.text("state"), Map.of(), source.text("number") + " merged into it");
    }

    UUID split(UUID id, Set<UUID> messages, String subject) {
        Actor.current().require(HelpdeskTypes.MERGE);
        var ticket = locked(id);
        if (subject == null || subject.isBlank()) throw Problem.invalidField("subject", "Give the new ticket a subject.");
        if (messages == null || messages.isEmpty()) throw Problem.invalidField("messages", "Choose the messages to move.");
        var moving = messages.toArray(UUID[]::new);
        int found = db.fetchSingle("SELECT count(*) FROM helpdesk.message WHERE ticket_id = ?::uuid AND id = ANY(?::uuid[])", id, moving).get(0, Integer.class);
        if (found != moving.length) throw Problem.conflict("Some of these messages were moved meanwhile. Reload to see what changed.");
        if (found == db.fetchSingle("SELECT count(*) FROM helpdesk.message WHERE ticket_id = ?::uuid", id).get(0, Integer.class)) throw Problem.invalidField("messages", "Leave at least one message here.");
        var values = new HashMap<String, Object>(Map.of("subject", subject, "source", ticket.text("source"), "priority", ticket.text("priority"), "splitFromId", id));
        for (var name : List.of("kind", "tags", "queueId", "assigneeId", "contactId", "requesterName", "requesterEmail")) if (ticket.get(name) != null) values.put(name, ticket.get(name));
        var answered = db.fetchSingle("SELECT min(created_at) FROM helpdesk.message WHERE id = ANY(?::uuid[]) AND kind = 'REPLY' AND NOT automatic", (Object) moving).get(0, OffsetDateTime.class);
        if (answered != null) values.put("firstReplyAt", answered);
        var made = Actor.withModuleRights(() -> records().make(TICKET, values));
        db.execute("UPDATE helpdesk.message SET ticket_id = ?::uuid, from_ticket_id = coalesce(from_ticket_id, ticket_id) WHERE id = ANY(?::uuid[])", made, moving);
        var number = db.fetchSingle("SELECT number FROM helpdesk.ticket WHERE id = ?::uuid", made).get(0, String.class);
        systemNote(id, (found == 1 ? "One message was" : found + " messages were") + " moved to " + number + ".");
        systemNote(made, "This was part of " + ticket.text("number") + ".");
        history.add(TICKET, id, "split into " + number);
        return made;
    }

    void link(UUID a, UUID b, boolean on) {
        Actor.current().require(HelpdeskTypes.MERGE);
        if (a.equals(b)) throw Problem.invalidField("other", "Choose another ticket.");
        var one = records().get(TICKET, a);
        var two = records().get(TICKET, b);
        // PostgreSQL orders these by their text, which Java's own comparison does not.
        var pair = new ArrayList<>(Arrays.asList(a, b));
        pair.sort(java.util.Comparator.comparing(UUID::toString));
        int done = on ? db.execute("INSERT INTO helpdesk.ticket_link (company_id, first_id, second_id) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), pair.get(0), pair.get(1))
                : db.execute("DELETE FROM helpdesk.ticket_link WHERE first_id = ?::uuid AND second_id = ?::uuid", pair.get(0), pair.get(1));
        if (done == 0) return;
        history.add(TICKET, a, (on ? "linked to " : "no longer linked to ") + two.text("number"));
        history.add(TICKET, b, (on ? "linked to " : "no longer linked to ") + one.text("number"));
    }
}
