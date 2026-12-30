package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For customers, who have no account: the web form, help articles, and one ticket through its secret address. */
@RestController
@RequestMapping("/api/open/helpdesk")
class OpenHelpController {

    record Choice(UUID id, String name) {}
    record Found(UUID id, String title, String topic, String start) {}
    record Page(String company, boolean form, boolean articles, List<Choice> queues, boolean chat, boolean questions) {}
    record ChatPage(String company, boolean here) {}
    /** @param website a trap, as in {@link Ask} */
    record Hello(String name, String email, String text, String page, String website) {}
    record Here(boolean writing) {}
    /** @param here a colleague takes chats now; @param typing their first name while they write */
    record Talk(String state, List<Said> messages, boolean here, String typing) {}
    record Article(String company, String title, String topic, String body, boolean form) {}
    /** @param website a trap: people do not see this field, but programs fill it in */
    record Ask(String name, String email, String subject, String text, UUID queueId, String website) {}
    record Feedback(boolean helpful, String comment) {}
    record Said(boolean customer, boolean automatic, String name, String text, OffsetDateTime at) {}
    /** @param survey null when nothing is asked; score is null until it is answered */
    record Request(String company, String number, String subject, String state, List<Said> messages, Survey survey, String helpPage) {}
    record Survey(Integer score, String comment) {}
    record Text(String subject, String text) {}
    private record Requester(String name, String email, UUID contact) {}

    private static final int MOST_MESSAGES = 200;

    private final DSLContext db;
    private final Tickets tickets;
    private final Settings settings;
    private final Addresses addresses;
    private final Company.Current companies;
    private final TransactionTemplate transaction;
    private final Throttle throttle;

    private final Chats chats;

    OpenHelpController(Chats chats, DSLContext db, Tickets tickets, Settings settings, Addresses addresses, Company.Current companies, TransactionTemplate transaction, Throttle throttle) {
        this.chats = chats;
        this.db = db;
        this.tickets = tickets;
        this.settings = settings;
        this.addresses = addresses;
        this.companies = companies;
        this.transaction = transaction;
        this.throttle = throttle;
    }

    <T> T in(UUID company, String action, HttpServletRequest request, Supplier<T> work) {
        throttle.use("helpdesk " + action, request.getRemoteAddr());
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                var off = db.fetchOne("SELECT 'helpdesk' = ANY(modules_off) FROM platform.company WHERE id = ?::uuid", company);
                if (off == null || off.get(0, Boolean.class)) throw Problem.notFound();
                return work.get();
            });
        }
    }

    private <T> T with(String token, String action, HttpServletRequest request, Function<UUID, T> work) {
        var place = Addresses.read(token).orElseThrow(Problem::notFound);
        return in(place.company(), action, request, () -> work.apply(addresses.open(place, token).orElseThrow(Problem::notFound)));
    }

    // The help page

    @GetMapping("/{company}")
    Page page(@PathVariable UUID company, HttpServletRequest request) {
        return in(company, "view", request, () -> {
            var chosen = settings.get();
            if (!chosen.formOpen() && !chosen.articlesOpen() && !chosen.chatOpen() && !chosen.communityOpen()) throw Problem.notFound();
            return new Page(companies.get().name(), chosen.formOpen(), chosen.articlesOpen(), !chosen.formOpen() ? List.of()
                    : db.resultQuery("SELECT id, name FROM helpdesk.queue WHERE in_form AND archived_at IS NULL ORDER BY name, id").fetch(r -> new Choice(r.get(0, UUID.class), r.get(1, String.class))), chosen.chatOpen(), chosen.communityOpen());
        });
    }

    @GetMapping("/{company}/articles")
    List<Found> articles(@PathVariable UUID company, @RequestParam(defaultValue = "") String search, HttpServletRequest request) {
        return in(company, "view", request, () -> {
            if (!settings.get().articlesOpen()) throw Problem.notFound();
            var words = search.strip().substring(0, Math.min(search.strip().length(), 200));
            return db.resultQuery("""
                    SELECT id, title, topic, left(body, 160) FROM helpdesk.article, websearch_to_tsquery('english', ?) q
                     WHERE state = 'PUBLIC' AND archived_at IS NULL AND (? = '' OR words @@ q OR position(lower(?) in lower(title)) > 0) ORDER BY ts_rank(words, q) DESC, topic NULLS LAST, title, id LIMIT 50""", words, words, words)
                    .fetch(r -> new Found(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
        });
    }

    @GetMapping("/{company}/articles/{id}")
    Article article(@PathVariable UUID company, @PathVariable UUID id, HttpServletRequest request) {
        return in(company, "view", request, () -> {
            needArticle(id);
            var row = db.fetchSingle("SELECT title, topic, body FROM helpdesk.article WHERE id = ?::uuid", id);
            return new Article(companies.get().name(), row.get(0, String.class), row.get(1, String.class), row.get(2, String.class), settings.get().formOpen());
        });
    }

    private void needArticle(UUID id) {
        if (!settings.get().articlesOpen() || db.fetchOne("SELECT 1 FROM helpdesk.article WHERE id = ?::uuid AND state = 'PUBLIC' AND archived_at IS NULL LIMIT 1", id) == null) throw Problem.notFound();
    }

    @PostMapping("/{company}/articles/{id}/feedback")
    void feedback(@PathVariable UUID company, @PathVariable UUID id, @RequestBody Feedback feedback, HttpServletRequest request) {
        in(company, "feedback", request, () -> {
            needArticle(id);
            var comment = optional(feedback.comment(), "comment", 2000);
            db.execute("INSERT INTO helpdesk.article_feedback (company_id, article_id, helpful, comment) VALUES (?::uuid, ?::uuid, ?, ?)", company, id, feedback.helpful(), comment);
            return db.execute("UPDATE helpdesk.article SET " + (feedback.helpful() ? "helpful = helpful + 1" : "not_helpful = not_helpful + 1") + " WHERE id = ?::uuid", id);
        });
    }

    /** The answer never holds the ticket's address: anyone can type somebody else's email here, so the address only goes there. */
    @PostMapping("/{company}/tickets")
    void ask(@PathVariable UUID company, @RequestBody Ask ask, HttpServletRequest request) {
        in(company, "form", request, () -> {
            if (!settings.get().formOpen()) throw Problem.notFound();
            if (ask.website() != null && !ask.website().isBlank()) return null;
            var name = needed(ask.name(), "name", 100, "Enter your name.");
            var email = needed(ask.email(), "email", 254, "Enter your email address, so we can answer.");
            if (!email.matches("[^\\s@<>\",;:]+@[^\\s@<>\",;:]+\\.[^\\s@<>\",;:]+")) throw Problem.invalidField("email", "Enter a complete email address.");
            var subject = needed(ask.subject(), "subject", 300, "Say in a few words what it is about.");
            var text = needed(ask.text(), "text", Tickets.LONGEST, "Tell us what you need.");
            if (ask.queueId() != null && db.fetchOne("SELECT 1 FROM helpdesk.queue WHERE id = ?::uuid AND in_form AND archived_at IS NULL LIMIT 1", ask.queueId()) == null) throw Problem.invalidField("queueId", "Choose one from the list.");
            return tickets.confirm(tickets.open("FORM", subject, text, ask.queueId(), null, new Tickets.Writer(name, email.toLowerCase(java.util.Locale.ROOT), null, false)));
        });
    }

    // One ticket

    @GetMapping("/t/{token}")
    ResponseEntity<Request> ticket(@PathVariable String token, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(with(token, "view", request, id -> {
            var row = db.fetchSingle("SELECT number, subject, state FROM helpdesk.ticket WHERE id = ?::uuid", id);
            var said = said(id);
            var survey = row.get(2, String.class).equals("SOLVED") ? db.resultQuery("SELECT score FROM helpdesk.survey WHERE ticket_id = ?::uuid", id).fetchOne(r -> new Survey(r.get(0, Integer.class), null)) : null;
            var chosen = settings.get();
            return new Request(companies.get().name(), row.get(0, String.class), row.get(1, String.class), row.get(2, String.class), said, survey, chosen.formOpen() || chosen.articlesOpen() || chosen.communityOpen() ? addresses.helpPage() : null);
        }));
    }

    /** Named one by one: only what the customer wrote and what was sent to them, never "everything but notes". */
    private List<Said> said(UUID id) {
        return db.resultQuery("SELECT kind = 'CUSTOMER', automatic, author_name, text, created_at FROM helpdesk.message WHERE ticket_id = ?::uuid AND kind IN ('CUSTOMER', 'REPLY') AND NOT hidden ORDER BY created_at, id", id)
                .fetch(r -> new Said(r.get(0, Boolean.class), r.get(1, Boolean.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class)));
    }

    // The small chat window

    @GetMapping("/{company}/chat")
    ChatPage chat(@PathVariable UUID company, HttpServletRequest request) {
        return in(company, "view", request, () -> {
            if (!settings.get().chatOpen()) throw Problem.notFound();
            return new ChatPage(companies.get().name(), chats.attended());
        });
    }

    /** Starts a new ticket. Its address shows only what is said in it, so it can be given to whoever typed the email. */
    @PostMapping("/{company}/chat")
    Map<String, String> hello(@PathVariable UUID company, @RequestBody Hello hello, HttpServletRequest request) {
        return in(company, "form", request, () -> {
            if (!settings.get().chatOpen()) throw Problem.notFound();
            if (hello.website() != null && !hello.website().isBlank()) throw Problem.invalid("This did not work.");
            var name = needed(hello.name(), "name", 100, "Enter your name.");
            var email = needed(hello.email(), "email", 254, "Enter your email address, so we can answer when you have to leave.");
            if (!email.matches("[^\\s@<>\",;:]+@[^\\s@<>\",;:]+\\.[^\\s@<>\",;:]+")) throw Problem.invalidField("email", "Enter a complete email address.");
            var text = needed(hello.text(), "text", 5000, "Write your question first.");
            var page = hello.page() == null || !hello.page().matches("https?://\\S{1,500}") ? null : hello.page();
            var id = tickets.open("CHAT", text.length() > 80 ? text.substring(0, 80) + "…" : text, text, null, null, new Tickets.Writer(name, email.toLowerCase(java.util.Locale.ROOT), null, false));
            tickets.systemNote(id, "This came in by live chat. The customer typed the name and the email address, and nobody has checked them." + (page == null ? "" : " They were on the page " + page));
            chats.seen(id, false, page);
            return Map.of("token", addresses.webToken(id));
        });
    }

    /** Asked every few seconds while the window is open. */
    @PostMapping("/t/{token}/chat")
    ResponseEntity<Talk> talk(@PathVariable String token, @RequestBody Here here, HttpServletRequest request) {
        var place = Addresses.read(token).orElseThrow(Problem::notFound);
        throttle.use("helpdesk chat", request.getRemoteAddr(), 2000);
        try (var ignored = Actor.enter(Actor.system(place.company()))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(s -> {
                var off = db.fetchOne("SELECT 'helpdesk' = ANY(modules_off) FROM platform.company WHERE id = ?::uuid", place.company());
                if (off == null || off.get(0, Boolean.class)) throw Problem.notFound();
                var id = addresses.open(place, token).orElseThrow(Problem::notFound);
                chats.seen(id, here.writing(), null);
                return new Talk(db.fetchSingle("SELECT state FROM helpdesk.ticket WHERE id = ?::uuid", id).get(0, String.class), said(id), chats.attended(), chats.typing(id));
            }));
        }
    }

    private Requester requester(UUID id) {
        return db.fetchSingle("SELECT requester_name, requester_email, contact_id FROM helpdesk.ticket WHERE id = ?::uuid", id).into(Requester.class);
    }

    @PostMapping("/t/{token}/reply")
    void reply(@PathVariable String token, @RequestBody Text body, HttpServletRequest request) {
        with(token, "answer", request, id -> {
            var text = needed(body.text(), "text", Tickets.LONGEST, "Write your message first.");
            if (db.fetchSingle("SELECT count(*) FROM helpdesk.message WHERE ticket_id = ?::uuid AND kind = 'CUSTOMER'", id).get(0, Integer.class) >= MOST_MESSAGES) throw Problem.conflict("There are too many messages here. Please ask something new instead.");
            var who = requester(id);
            tickets.said(id, text, new Tickets.Writer(who.name(), who.email(), null, false));
            return null;
        });
    }

    @PostMapping("/t/{token}/solved")
    void solved(@PathVariable String token, HttpServletRequest request) {
        with(token, "answer", request, id -> {
            tickets.solvedByCustomer(id);
            return null;
        });
    }

    /** A new ticket for the same customer. @return its own address */
    @PostMapping("/t/{token}/new")
    Map<String, String> another(@PathVariable String token, @RequestBody Text body, HttpServletRequest request) {
        return with(token, "form", request, id -> {
            var who = requester(id);
            var made = tickets.open("PORTAL", needed(body.subject(), "subject", 300, "Say in a few words what it is about."), needed(body.text(), "text", Tickets.LONGEST, "Tell us what you need."), null, who.contact(), new Tickets.Writer(who.name(), who.email(), null, false));
            tickets.confirm(made);
            return Map.of("token", addresses.webToken(made));
        });
    }

    @PostMapping("/t/{token}/survey")
    void survey(@PathVariable String token, @RequestBody Survey answer, HttpServletRequest request) {
        with(token, "answer", request, id -> {
            if (answer.score() == null || answer.score() < 1 || answer.score() > 5) throw Problem.invalidField("score", "Choose one of the five.");
            // The first answer counts, so nobody can change the figures later.
            if (db.execute("UPDATE helpdesk.survey SET score = ?, comment = ?, answered_at = now(), updated_at = now(), version = version + 1 WHERE ticket_id = ?::uuid AND answered_at IS NULL", answer.score(), optional(answer.comment(), "comment", 2000), id) == 0)
                throw Problem.conflict("This was already answered. Thank you.");
            return null;
        });
    }

    static String needed(String text, String field, int length, String help) {
        var value = optional(text, field, length);
        if (value == null) throw Problem.invalidField(field, help);
        return value;
    }

    static String optional(String text, String field, int length) {
        if (text == null || text.isBlank()) return null;
        if (text.strip().length() > length) throw Problem.invalidField(field, "Use at most " + length + " characters.");
        return text.strip().replace("\u0000", "");
    }
}
