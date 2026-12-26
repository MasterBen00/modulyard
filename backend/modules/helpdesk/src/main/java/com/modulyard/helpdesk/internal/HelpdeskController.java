package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For people in the company. The address starts with /api/m/, so API keys reach it too. */
@RestController
@RequestMapping("/api/m/helpdesk")
class HelpdeskController {

    /** @param from the ticket it was written in, when it was moved; @param hidden the customer the ticket has now cannot read it */
    record Message(UUID id, String kind, boolean automatic, UUID authorId, String name, String email, String text, String sentTo, String from, boolean hidden, OffsetDateTime at) {}
    record Other(UUID id, String number, String subject, String state) {}
    record Conversation(List<Message> messages, List<Other> links, List<Clocks.View> clocks, String customerPage, SupportPlans.Cover plan) {}
    record Note(String text) {}
    record Merge(UUID into) {}
    record Split(Set<UUID> messages, String subject) {}
    record Link(UUID other, boolean on) {}
    record Here(boolean writing) {}
    record Person(String name, boolean writing) {}
    record Article(UUID id, String title, String address) {}
    record Handy(List<SavedReplies.Filled> replies, List<Article> articles) {}
    record SettingsView(Settings.All settings, String helpPage, boolean started) {}

    private static final int LARGEST = 20_000_000;

    private final DSLContext db;
    private final Records records;
    private final Tickets tickets;
    private final Clocks clocks;
    private final Incoming incoming;
    private final SavedReplies replies;
    private final Settings settings;
    private final Addresses addresses;

    private final SupportPlans supportPlans;

    HelpdeskController(DSLContext db, Records records, Tickets tickets, Clocks clocks, Incoming incoming, SavedReplies replies, Settings settings, Addresses addresses, SupportPlans supportPlans) {
        this.supportPlans = supportPlans;
        this.db = db;
        this.records = records;
        this.tickets = tickets;
        this.clocks = clocks;
        this.incoming = incoming;
        this.replies = replies;
        this.settings = settings;
        this.addresses = addresses;
    }

    @GetMapping("/tickets/{id}")
    @Transactional(readOnly = true)
    public Conversation conversation(@PathVariable UUID id) {
        var ticket = records.get(TICKET, id);
        var messages = db.resultQuery("""
                SELECT m.id, m.kind, m.automatic, m.author_id, m.author_name, m.author_email, m.text, m.sent_to, t.number, m.hidden, m.created_at
                  FROM helpdesk.message m LEFT JOIN helpdesk.ticket t ON t.id = m.from_ticket_id WHERE m.ticket_id = ?::uuid ORDER BY m.created_at, m.id""", id)
                .fetch(r -> new Message(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class),
                        r.get(7, String.class), r.get(8, String.class), r.get(9, Boolean.class), r.get(10, OffsetDateTime.class)));
        // Only linked tickets that this person may see.
        var ids = db.fetch("SELECT CASE WHEN first_id = ?::uuid THEN second_id ELSE first_id END FROM helpdesk.ticket_link WHERE ?::uuid IN (first_id, second_id)", id, id).getValues(0, UUID.class);
        var links = ids.isEmpty() ? List.<Other>of() : db.resultQuery("SELECT id, number, subject, state FROM helpdesk.ticket WHERE id = ANY(?::uuid[]) ORDER BY number", (Object) ids.toArray(UUID[]::new))
                .fetch(r -> new Other(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class))).stream().filter(o -> visible(o.id())).toList();
        boolean open = !ticket.archived() && !ticket.text("state").equals("MERGED") && Actor.current().can(HelpdeskTypes.ANSWER);
        return new Conversation(messages, links, clocks.explain(id), open ? addresses.web(id) : null, supportPlans.of(ticket));
    }

    private boolean visible(UUID id) {
        return records.find(TICKET, new Records.Query(null, List.of(new Records.Filter("number", "is", db.fetchSingle("SELECT number FROM helpdesk.ticket WHERE id = ?::uuid", id).get(0, String.class))), null, false, 0, 1)).total() > 0;
    }

    @PostMapping("/tickets/{id}/reply")
    @Transactional
    public Map<String, String> reply(@PathVariable UUID id, @RequestBody Tickets.Reply reply) {
        var to = tickets.reply(id, reply);
        return to == null ? Map.of() : Map.of("sentTo", to);
    }

    @PostMapping("/tickets/{id}/note")
    @Transactional
    public void note(@PathVariable UUID id, @RequestBody Note note) { tickets.note(id, note.text()); }

    @PostMapping("/tickets/{id}/merge")
    @Transactional
    public void merge(@PathVariable UUID id, @RequestBody Merge merge) {
        if (merge.into() == null) throw Problem.invalidField("into", "Choose a ticket.");
        tickets.merge(id, merge.into());
    }

    @PostMapping("/tickets/{id}/split")
    @Transactional
    public Map<String, UUID> split(@PathVariable UUID id, @RequestBody Split split) { return Map.of("id", tickets.split(id, split.messages(), split.subject())); }

    @PostMapping("/tickets/{id}/link")
    @Transactional
    public void link(@PathVariable UUID id, @RequestBody Link link) {
        if (link.other() == null) throw Problem.invalidField("other", "Choose a ticket.");
        tickets.link(id, link.other(), link.on());
    }

    /** Sent every few seconds by an open ticket page. @return who else has it open */
    @PostMapping("/tickets/{id}/here")
    @Transactional
    public List<Person> here(@PathVariable UUID id, @RequestBody Here here) {
        records.get(TICKET, id);
        var me = Actor.current().userId();
        db.execute("DELETE FROM helpdesk.presence WHERE ticket_id = ?::uuid AND seen_at < now() - interval '1 day'", id);
        db.execute("INSERT INTO helpdesk.presence (company_id, ticket_id, user_id, writing) VALUES (?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT (company_id, ticket_id, user_id) DO UPDATE SET writing = excluded.writing, seen_at = now()",
                Actor.current().requireCompany(), id, me, here.writing());
        return db.resultQuery("SELECT u.name, p.writing FROM helpdesk.presence p JOIN platform.app_user u ON u.id = p.user_id WHERE p.ticket_id = ?::uuid AND p.user_id <> ?::uuid AND p.seen_at > now() - interval '25 seconds' ORDER BY u.name", id, me)
                .fetch(r -> new Person(r.get(0, String.class), r.get(1, Boolean.class)));
    }

    /** Saved replies filled in for this ticket, and public articles to point to. */
    @GetMapping("/tickets/{id}/handy")
    @Transactional(readOnly = true)
    public Handy handy(@PathVariable UUID id) {
        Actor.current().require(HelpdeskTypes.ANSWER);
        var ticket = records.get(TICKET, id);
        return new Handy(replies.of(ticket), !settings.get().articlesOpen() ? List.of() : db.resultQuery("SELECT id, title FROM helpdesk.article WHERE state = 'PUBLIC' AND archived_at IS NULL ORDER BY title, id LIMIT 200")
                .fetch(r -> new Article(r.get(0, UUID.class), r.get(1, String.class), addresses.article(r.get(0, UUID.class)))));
    }

    /** One email as separate fields. See docs/modules/09-helpdesk.md. */
    @PostMapping(path = "/email", consumes = "application/json")
    @Transactional
    public Incoming.Outcome email(@RequestBody Incoming.Mail mail) {
        Actor.current().require(HelpdeskTypes.RECEIVE);
        return incoming.receive(mail);
    }

    /** One email exactly as it arrived. */
    @PostMapping(path = "/email", consumes = {"message/rfc822", "application/octet-stream"})
    @Transactional
    public Incoming.Outcome rawEmail(@RequestBody byte[] raw) {
        Actor.current().require(HelpdeskTypes.RECEIVE);
        if (raw.length > LARGEST) throw Problem.invalid("This email is too large. Use at most 20 MB.");
        return incoming.receive(Incoming.parse(raw));
    }

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public SettingsView settings() {
        Actor.current().require(HelpdeskTypes.SETTINGS);
        return new SettingsView(settings.get(), addresses.helpPage(), db.fetchOne("SELECT 1 FROM helpdesk.queue LIMIT 1") != null);
    }

    @PutMapping("/settings")
    @Transactional
    public void settings(@RequestBody Settings.All all) {
        Actor.current().require(HelpdeskTypes.SETTINGS);
        settings.save(all);
    }

    @PostMapping("/start")
    @Transactional
    public void start() {
        Actor.current().require(HelpdeskTypes.SETTINGS);
        settings.start();
    }
}
