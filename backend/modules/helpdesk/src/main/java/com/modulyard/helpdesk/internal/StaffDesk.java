package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Members of the company ask their own teams. It needs no permission, and everybody sees only what they asked themselves. */
@RestController
@RequestMapping("/api/m/helpdesk/staff")
class StaffDesk {

    record Choice(UUID id, String name) {}
    /** @param token opens the page of the request */
    record Mine(String number, String subject, String state, OffsetDateTime asked, String token) {}
    record Desk(List<Choice> queues, List<Mine> requests, boolean articles) {}
    record Article(UUID id, String title, String topic, String body) {}
    record Ask(UUID queueId, String subject, String text) {}

    private final DSLContext db;
    private final Tickets tickets;
    private final Addresses addresses;

    StaffDesk(DSLContext db, Tickets tickets, Addresses addresses) {
        this.db = db;
        this.tickets = tickets;
        this.addresses = addresses;
    }

    private static UUID me() {
        Actor.current().requireCompany();
        var me = Actor.current().userId();
        if (me == null) throw Problem.notAllowed("Only a person can ask here.");
        return me;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Desk desk() {
        var me = me();
        return new Desk(db.resultQuery("SELECT id, name FROM helpdesk.queue WHERE for_staff AND archived_at IS NULL ORDER BY name, id").fetch(r -> new Choice(r.get(0, UUID.class), r.get(1, String.class))),
                // When a ticket was given to another customer, it is not this person's any more.
                db.resultQuery("""
                        SELECT t.id, t.number, t.subject, t.state, t.created_at FROM helpdesk.ticket t JOIN platform.app_user u ON u.id = t.staff_id
                         WHERE t.staff_id = ?::uuid AND lower(t.requester_email) = lower(u.email) AND t.archived_at IS NULL ORDER BY t.id DESC LIMIT 100""", me)
                        .fetch(r -> new Mine(r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), addresses.webToken(r.get(0, UUID.class)))),
                db.fetchOne("SELECT 1 FROM helpdesk.article WHERE state <> 'DRAFT' AND archived_at IS NULL LIMIT 1") != null);
    }

    @GetMapping("/articles")
    @Transactional(readOnly = true)
    public List<Article> articles(@RequestParam(defaultValue = "") String search) {
        me();
        var words = search.strip().substring(0, Math.min(search.strip().length(), 200));
        return db.resultQuery("""
                SELECT id, title, topic, body FROM helpdesk.article, websearch_to_tsquery('english', ?) q
                 WHERE state <> 'DRAFT' AND archived_at IS NULL AND (? = '' OR words @@ q OR position(lower(?) in lower(title)) > 0) ORDER BY ts_rank(words, q) DESC, state = 'STAFF' DESC, title, id LIMIT 10""", words, words, words)
                .fetch(r -> new Article(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }

    /** @return the token of the page of this request */
    @PostMapping
    @Transactional
    public Map<String, String> ask(@RequestBody Ask ask) {
        var me = me();
        if (ask.queueId() == null || db.fetchOne("SELECT 1 FROM helpdesk.queue WHERE id = ?::uuid AND for_staff AND archived_at IS NULL LIMIT 1", ask.queueId()) == null) throw Problem.invalidField("queueId", "Choose one from the list.");
        if (ask.subject() == null || ask.subject().isBlank() || ask.subject().length() > 300) throw Problem.invalidField("subject", "Say in a few words what it is about.");
        if (ask.text() == null || ask.text().isBlank()) throw Problem.invalidField("text", "Tell us what you need.");
        if (ask.text().length() > Tickets.LONGEST) throw Problem.invalidField("text", "Use at most 20,000 characters.");
        var who = db.fetchSingle("SELECT name, email FROM platform.app_user WHERE id = ?::uuid", me);
        var id = tickets.open("STAFF", ask.subject(), ask.text(), ask.queueId(), null, new Tickets.Writer(who.get(0, String.class), who.get(1, String.class), null, false));
        db.execute("UPDATE helpdesk.ticket SET staff_id = ?::uuid WHERE id = ?::uuid", me, id);
        return Map.of("token", addresses.webToken(id));
    }
}
