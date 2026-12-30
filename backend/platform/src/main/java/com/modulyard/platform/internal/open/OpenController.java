package com.modulyard.platform.internal.open;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.access.RateLimit;
import com.modulyard.platform.internal.access.Secrets;
import com.modulyard.platform.internal.print.PrintController;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.ByteBuffer;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What someone outside the company sees and does with a secret address. Only the printed document is shown, never other fields. */
@RestController
@RequestMapping("/api/open/{token}")
class OpenController {

    record Button(String key, String title, boolean good) {}
    record Said(String name, String text, OffsetDateTime at, boolean guest) {}
    record View(String company, String title, String html, List<OpenDocument.Choice> choices, List<Button> answers, List<Said> comments, String pay) {}
    record Url(String url) {}
    record Reply(String name, String note, Set<UUID> chosen) {}
    private record Link(UUID id, String type, UUID record, UUID madeBy, boolean seen) {}

    private final DSLContext db;
    private final Records records;
    private final ObjectProvider<OpenDocument> documents;
    private final PrintController printer;
    private final Notifications notifications;
    private final Company.Current companies;
    private final TransactionTemplate transaction;
    private final RateLimit limit;
    private final String webUrl;

    OpenController(DSLContext db, Records records, ObjectProvider<OpenDocument> documents, PrintController printer, Notifications notifications, Company.Current companies, TransactionTemplate transaction, RateLimit limit, @org.springframework.beans.factory.annotation.Value("${modulyard.web-url}") String webUrl) {
        this.webUrl = webUrl.replaceAll("/+$", "");
        this.db = db;
        this.records = records;
        this.documents = documents;
        this.printer = printer;
        this.notifications = notifications;
        this.companies = companies;
        this.transaction = transaction;
        this.limit = limit;
    }

    private <T> T with(String token, HttpServletRequest request, BiFunction<Link, OpenDocument, T> work) { return with(token, request, work, null); }

    /** @param after runs when the transaction is over, for work that waits for another service */
    private <T> T with(String token, HttpServletRequest request, BiFunction<Link, OpenDocument, T> work, java.util.function.UnaryOperator<T> after) {
        limit.use("open", request.getRemoteAddr());
        UUID company;
        try {
            var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(token));
            if (bytes.remaining() != 48) throw Problem.notFound();
            company = new UUID(bytes.getLong(), bytes.getLong());
        } catch (IllegalArgumentException e) {
            throw Problem.notFound();
        }
        try (var ignored = Actor.enter(Actor.system(company))) {
            var done = transaction.execute(s -> {
                var link = db.resultQuery("SELECT id, record_type, record_id, made_by, seen_at IS NOT NULL FROM platform.open_link WHERE token_hash = ? AND ends_at > now()", Secrets.hash(token))
                        .fetchOne(r -> new Link(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, Boolean.class)));
                if (link == null) throw Problem.notFound();
                return work.apply(link, documents.stream().filter(d -> d.type().equals(link.type())).findFirst().orElseThrow(Problem::notFound));
            });
            return after == null ? done : after.apply(done);
        }
    }

    private void tell(Link link, Rec record, String text) {
        var people = new HashSet<UUID>();
        if (link.madeBy() != null) people.add(link.madeBy());
        if (record.get("ownerId") != null) people.add(record.link("ownerId"));
        notifications.remind(Notifications.Kind.ALERT, people, text, link.type(), link.record());
    }

    @GetMapping
    ResponseEntity<View> view(@PathVariable String token, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(with(token, request, (link, document) -> {
            var record = records.get(link.type(), link.record());
            var page = printer.page(link.type(), link.record());
            return new View(companies.get().name(), page.name(), page.html(), document.choices().apply(record),
                    document.answers().stream().filter(a -> a.available().test(record)).map(a -> new Button(a.key(), a.title(), a.good())).toList(),
                    db.resultQuery("""
                            SELECT guest, text, created_at FROM platform.record_comment WHERE record_type = ? AND record_id = ?::uuid AND deleted_at IS NULL AND guest IS NOT NULL ORDER BY id LIMIT 200
                            """, link.type(), link.record()).fetch(r -> new Said(r.get(0, String.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), true)),
                    document.pay() == null ? null : document.pay().amount().apply(record));
        }));
    }

    /** Sent by the page itself once a person looks at it, so programs that only check links in emails do not count. */
    @PostMapping("/seen")
    void seen(@PathVariable String token, HttpServletRequest request) {
        with(token, request, (link, document) -> {
            if (link.seen()) return null;
            db.execute("UPDATE platform.open_link SET seen_at = now() WHERE id = ?::uuid", link.id());
            var page = printer.page(link.type(), link.record());
            tell(link, records.get(link.type(), link.record()), page.name() + " was opened by the person you sent it to");
            return null;
        });
    }

    @GetMapping("/pdf")
    ResponseEntity<byte[]> pdf(@PathVariable String token, HttpServletRequest request) {
        limit.use("open pdf", request.getRemoteAddr());
        return printer.file(with(token, request, (link, document) -> printer.page(link.type(), link.record())));
    }

    /** Opens a page of the payment service. */
    @PostMapping("/pay")
    Url pay(@PathVariable String token, HttpServletRequest request) {
        limit.use("open pay", request.getRemoteAddr());
        record Ready(Rec record, OpenDocument.Pay pay, String url) {}
        return new Url(with(token, request, (link, document) -> {
            var record = records.get(link.type(), link.record());
            if (document.pay() == null || document.pay().amount().apply(record) == null) throw Problem.conflict("There is nothing to pay here any more. Reload the page to see what changed.");
            return new Ready(record, document.pay(), null);
        }, ready -> new Ready(null, null, ready.pay().start().apply(ready.record(), webUrl + "/open/" + token))).url());
    }

    @PostMapping("/comment")
    void comment(@PathVariable String token, @RequestBody Reply reply, HttpServletRequest request) {
        with(token, request, (link, document) -> {
            var name = name(reply);
            if (reply.note() == null || reply.note().isBlank()) throw Problem.invalidField("note", "Write a comment first.");
            if (reply.note().length() > 5000) throw Problem.invalidField("note", "Use at most 5,000 characters.");
            if (db.fetchSingle("SELECT count(*) FROM platform.record_comment WHERE record_type = ? AND record_id = ?::uuid AND guest IS NOT NULL", link.type(), link.record()).get(0, Integer.class) >= 200) throw Problem.conflict("There are too many comments here. Please call or write an email.");
            db.execute("INSERT INTO platform.record_comment (company_id, record_type, record_id, guest, text) VALUES (?::uuid, ?, ?::uuid, ?, ?)", Actor.current().requireCompany(), link.type(), link.record(), name, reply.note().strip());
            tell(link, records.get(link.type(), link.record()), name + " commented on something you sent");
            return null;
        });
    }

    @PostMapping("/answers/{key}")
    void answer(@PathVariable String token, @PathVariable String key, @RequestBody Reply reply, HttpServletRequest request) {
        with(token, request, (link, document) -> {
            var answer = document.answers().stream().filter(a -> a.key().equals(key)).findFirst().orElseThrow(Problem::notFound);
            var name = name(reply);
            var note = reply.note() == null || reply.note().isBlank() ? null : reply.note().strip();
            if (note != null && note.length() > 5000) throw Problem.invalidField("note", "Use at most 5,000 characters.");
            var record = records.lock(link.type(), link.record());
            if (!answer.available().test(record)) throw Problem.conflict("This was already answered. Reload the page to see what changed.");
            answer.run().accept(new OpenDocument.Given(record, name, note, reply.chosen() == null ? Set.of() : reply.chosen()));
            tell(link, record, name + " answered: " + answer.title() + (note == null ? "" : ". " + note));
            return null;
        });
    }

    private static String name(Reply reply) {
        if (reply.name() == null || reply.name().isBlank()) throw Problem.invalidField("name", "Enter your name.");
        if (reply.name().length() > 100) throw Problem.invalidField("name", "Use at most 100 characters.");
        return reply.name().strip();
    }
}
