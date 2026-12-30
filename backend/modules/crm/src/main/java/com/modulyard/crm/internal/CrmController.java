package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Addresses under /api/m/ also work with an API key. The calendar address is personal, so it does not. */
@RestController
class CrmController {

    record Named(UUID id, String name) {}
    record Board(List<Named> pipelines, UUID pipeline, List<Deals.Column> columns) {}
    record Order(List<UUID> stages) {}
    record Inbound(String messageId, String from, String fromName, String subject, String text) {}

    private final DSLContext db;
    private final Leads leads;
    private final Deals deals;
    private final Pipelines pipelines;
    private final Activities activities;
    private final Emails emails;
    private final Calendars calendars;
    private final Access access;
    private final com.modulyard.platform.records.Records records;

    private final Scores scores;
    private final DealQuotes quotes;

    CrmController(DSLContext db, Leads leads, Deals deals, Pipelines pipelines, Activities activities, Emails emails, Calendars calendars, Access access, com.modulyard.platform.records.Records records, Scores scores, DealQuotes quotes) {
        this.quotes = quotes;
        this.scores = scores;
        this.db = db;
        this.leads = leads;
        this.deals = deals;
        this.pipelines = pipelines;
        this.activities = activities;
        this.emails = emails;
        this.calendars = calendars;
        this.access = access;
        this.records = records;
    }

    @GetMapping("/api/m/crm/board")
    @Transactional(readOnly = true)
    public Board board(@RequestParam(required = false) UUID pipeline, @RequestParam(defaultValue = "false") boolean mine) {
        var actor = Actor.current();
        actor.require(DEAL + ".view");
        var all = db.resultQuery("SELECT id, name FROM crm.pipeline WHERE archived_at IS NULL ORDER BY position, id").fetch(r -> new Named(r.get(0, UUID.class), r.get(1, String.class)));
        if (all.isEmpty()) return new Board(all, null, List.of());
        var shown = pipeline == null ? all.getFirst().id() : pipeline;
        if (all.stream().noneMatch(p -> p.id().equals(shown))) throw Problem.notFound();
        return new Board(all, shown, deals.board(shown, mine ? actor.userId() : null));
    }

    /** Makes the first pipeline, sources and reasons. */
    @PostMapping("/api/m/crm/start")
    @Transactional
    public void start() {
        Actor.current().require(PIPELINE + ".create");
        pipelines.start();
    }

    @PutMapping("/api/m/crm/pipelines/{id}/order")
    @Transactional
    public void order(@PathVariable UUID id, @RequestBody Order order) {
        Actor.current().require(STAGE + ".edit");
        access.edit(PIPELINE, records.lock(PIPELINE, id));
        pipelines.order(id, order.stages());
    }

    @GetMapping("/api/m/crm/leads/{id}/duplicates")
    @Transactional(readOnly = true)
    public List<Leads.Match> duplicates(@PathVariable UUID id) { return leads.duplicates(id); }

    @GetMapping("/api/m/crm/leads/{id}/score")
    @Transactional(readOnly = true)
    public List<Scores.Reason> score(@PathVariable UUID id) { return scores.reasons(id); }

    @PostMapping("/api/m/crm/leads/{id}/convert")
    @Transactional
    public Leads.Converted convert(@PathVariable UUID id, @RequestBody Leads.Convert wish) { return leads.convert(id, wish); }

    @PostMapping("/api/m/crm/leads/{id}/close")
    @Transactional
    public void closeLead(@PathVariable UUID id, @RequestBody Leads.Close body) { leads.close(id, body); }

    @PostMapping("/api/m/crm/deals/{id}/close")
    @Transactional
    public void closeDeal(@PathVariable UUID id, @RequestBody Deals.Close body) { deals.close(id, body); }

    @GetMapping("/api/m/crm/deals/{id}/quotes")
    @Transactional(readOnly = true)
    public DealQuotes.View quotes(@PathVariable UUID id) { return quotes.view(id); }

    @PostMapping("/api/m/crm/deals/{id}/quotes")
    @Transactional
    public Map<String, UUID> makeQuote(@PathVariable UUID id) { return Map.of("id", quotes.make(id)); }

    @GetMapping("/api/m/crm/deals/{id}/stages")
    @Transactional(readOnly = true)
    public Deals.Progress stages(@PathVariable UUID id) { return deals.progress(id); }

    @GetMapping("/api/m/crm/timeline/{type}/{id}")
    @Transactional(readOnly = true)
    public Activities.Timeline timeline(@PathVariable String type, @PathVariable UUID id) { return activities.timeline(type, id); }

    @PostMapping("/api/m/crm/emails/fill")
    @Transactional(readOnly = true)
    public Emails.Filled fill(@RequestBody Emails.About about) { return emails.fill(about); }

    @PostMapping("/api/m/crm/emails")
    @Transactional
    public Map<String, UUID> send(@RequestBody Emails.Send email) { return Map.of("activity", emails.send(email)); }

    /** A mail program or service hands over one email. The same messageId is taken once, so sending it again is harmless. */
    @PostMapping("/api/m/crm/inbound-email")
    @Transactional
    public Leads.Landed inbound(@RequestBody Inbound email) {
        var actor = Actor.current();
        actor.require(LEAD + ".create");
        var id = Leads.clean(email.messageId(), 500);
        if (id == null) throw Problem.invalidField("messageId", "Send the email's own Message-ID, so it is never added twice.");
        var from = email.from() == null ? "" : email.from().strip();
        var address = Leads.email(from.contains("<") ? from.replaceAll("(?s).*<([^>]*)>.*", "$1") : from);
        if (address == null || !address.matches("[^\\s@<>]+@[^\\s@<>]+\\.[^\\s@<>]+")) throw Problem.invalidField("from", "Send the address the email came from.");
        var name = Leads.clean(email.fromName() != null ? email.fromName() : from.contains("<") ? from.substring(0, from.indexOf('<')).replace("\"", "") : null, 200);
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('crm.inbound ' || ?::text || ' ' || ?::text, 0))", actor.requireCompany().toString(), id);
        var before = db.resultQuery("SELECT record_type, record_id FROM crm.inbound_email WHERE message_id = ?", id).fetchOne(r -> new Leads.Landed(r.get(0, String.class), r.get(1, UUID.class), false));
        if (before != null) return before;
        var source = db.fetchOne("SELECT id FROM crm.source WHERE lower(name) = 'email' AND archived_at IS NULL ORDER BY id LIMIT 1");
        var landed = leads.receive(new Leads.Message(name == null ? address.substring(0, address.indexOf('@')) : name, null, address, null, null, Leads.clean(email.subject(), 500), Leads.clean(email.text(), 20_000)), "EMAIL", source == null ? null : source.get(0, UUID.class), null, actor.userId());
        db.execute("INSERT INTO crm.inbound_email (company_id, message_id, record_type, record_id) VALUES (?::uuid, ?, ?, ?::uuid)", actor.companyId(), id, landed.type(), landed.id());
        return landed;
    }

    @GetMapping("/api/crm/calendar")
    @Transactional(readOnly = true)
    public Calendars.Feed calendar() { return calendars.mine(); }

    @PostMapping("/api/crm/calendar")
    @Transactional
    public Calendars.Address newCalendar() { return calendars.make(); }

    @DeleteMapping("/api/crm/calendar")
    @Transactional
    public void noCalendar() { calendars.remove(); }
}
