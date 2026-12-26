package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.ActAs;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Asks somebody without an account for files. What they send is added as the person who asked, with the rights that person has at that
 * time. The sender sees the name of the company and what was asked, and nothing of the folder.
 */
@RestController
class FileRequests {

    record Wish(String label, String message, Integer most, LocalDate endsOn) {}
    record Made(UUID id, String url) {}
    record View(UUID id, String label, String person, OffsetDateTime endsAt, boolean stopped, boolean works, int received, int most) {}
    record Asked(String company, String label, String message, int left, OffsetDateTime endsAt) {}
    private record Live(UUID id, UUID folder, UUID maker, String label, String message, int left, OffsetDateTime endsAt) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final Access access;
    private final Contents contents;
    private final Company.Current companies;
    private final History history;
    private final Notifications notifications;
    private final ActAs actAs;
    private final String webUrl;
    private final Slow asking;

    FileRequests(DSLContext db, TransactionTemplate transaction, Records records, Access access, Contents contents, Company.Current companies, History history, Notifications notifications, ActAs actAs,
            @Value("${modulyard.web-url}") String webUrl, @Value("${modulyard.public-requests-per-10-minutes:60}") int requests) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.access = access;
        this.contents = contents;
        this.companies = companies;
        this.history = history;
        this.notifications = notifications;
        this.actAs = actAs;
        this.webUrl = webUrl;
        this.asking = new Slow(requests);
    }

    private void check(UUID folder) {
        Actor.current().require(DocumentTypes.SHARE);
        Actor.current().require(DOCUMENT + ".create");
        records.get(FOLDER, folder);
        access.need(FOLDER, folder, Access.CHANGE);
    }

    @GetMapping("/api/m/documents/folders/{folder}/requests")
    List<View> list(@PathVariable UUID folder) {
        return transaction.execute(s -> {
            check(folder);
            return db.resultQuery("SELECT r.id, r.label, u.name, r.ends_at, r.stopped_at IS NOT NULL, r.stopped_at IS NULL AND r.ends_at > now() AND r.received < r.most, r.received, r.most FROM documents.file_request r JOIN platform.app_user u ON u.id = r.made_by WHERE r.folder_id = ?::uuid ORDER BY r.id DESC LIMIT 200", folder)
                    .fetch(r -> new View(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class), r.get(4, Boolean.class), r.get(5, Boolean.class), r.get(6, Integer.class), r.get(7, Integer.class)));
        });
    }

    @PostMapping("/api/m/documents/folders/{folder}/requests")
    Made make(@PathVariable UUID folder, @RequestBody Wish wish) {
        return transaction.execute(s -> {
            check(folder);
            if (records.lock(FOLDER, folder).archived()) throw Problem.conflict("This folder is in the recycle bin. Restore it first.");
            var company = companies.get();
            if (wish.label() == null || wish.label().isBlank()) throw Problem.invalidField("label", "Say what you need, such as Papers for your loan.");
            if (wish.label().length() > 200) throw Problem.invalidField("label", "Use at most 200 characters.");
            if (wish.message() != null && wish.message().length() > 2000) throw Problem.invalidField("message", "Use at most 2,000 characters.");
            if (wish.most() == null || wish.most() < 1 || wish.most() > 100) throw Problem.invalidField("most", "Use between 1 and 100.");
            if (wish.endsOn() == null || wish.endsOn().isBefore(company.today()) || wish.endsOn().isAfter(company.today().plusDays(366))) throw Problem.invalidField("endsOn", "Choose a day from today to one year from now.");
            var token = Tokens.make();
            var id = db.fetchSingle("INSERT INTO documents.file_request (company_id, folder_id, label, message, most, token_hash, made_by, ends_at) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?::uuid, ?::timestamptz) RETURNING id",
                    Actor.current().requireCompany(), folder, wish.label().strip(), wish.message() == null || wish.message().isBlank() ? null : wish.message().strip(), wish.most(), Tokens.hash(token), Actor.current().userId(),
                    wish.endsOn().plusDays(1).atStartOfDay(company.timeZone()).toOffsetDateTime()).get(0, UUID.class);
            history.add(FOLDER, folder, "asked for files by link: " + wish.label().strip());
            return new Made(id, webUrl + "/open/files/" + token);
        });
    }

    @PostMapping("/api/m/documents/requests/{id}/stop")
    void stop(@PathVariable UUID id) {
        transaction.executeWithoutResult(s -> {
            var found = db.fetchOne("SELECT folder_id FROM documents.file_request WHERE id = ?::uuid", id);
            if (found == null) throw Problem.notFound();
            check(found.get(0, UUID.class));
            if (db.execute("UPDATE documents.file_request SET stopped_at = now() WHERE id = ?::uuid AND stopped_at IS NULL", id) > 0) history.add(FOLDER, found.get(0, UUID.class), "stopped asking for files");
        });
    }

    // Used from outside

    /** Runs the work as the person who asked. The link ends with their rights. */
    private <T> T inside(String token, HttpServletRequest request, Function<Live, T> work) {
        asking.use(request.getRemoteAddr());
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            var live = transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'documents' = ANY(modules_off) LIMIT 1") == null) return null;
                return db.resultQuery("SELECT r.id, r.folder_id, r.made_by, r.label, r.message, r.most - r.received, r.ends_at FROM documents.file_request r JOIN documents.folder f ON f.id = r.folder_id WHERE r.token_hash = ? AND r.stopped_at IS NULL AND r.ends_at > now() AND f.archived_at IS NULL", Tokens.hash(token))
                        .fetchOne(r -> new Live(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, OffsetDateTime.class)));
            });
            if (live == null || !allowed(live)) throw Problem.notFound();
            return work.apply(live);
        }
    }

    private boolean allowed(Live live) {
        try {
            return actAs.member(live.maker(), () -> { transaction.executeWithoutResult(s -> check(live.folder())); return true; });
        } catch (Problem notAnyMore) {
            return false;
        }
    }

    @GetMapping("/api/open/files/{token}")
    Asked asked(@PathVariable String token, HttpServletRequest request) {
        return inside(token, request, l -> new Asked(transaction.execute(s -> companies.get().name()), l.label(), l.message(), l.left(), l.endsAt()));
    }

    @PostMapping("/api/open/files/{token}")
    void send(@PathVariable String token, @RequestParam MultipartFile file, @RequestParam String name, HttpServletRequest request) throws IOException {
        if (name.isBlank() || name.length() > 200) throw Problem.invalidField("name", "Enter your name, with at most 200 characters.");
        var content = file.getBytes();
        inside(token, request, l -> {
            var checked = Kinds.check(file.getOriginalFilename(), content);
            // Counted first, so many files at the same time cannot pass the limit.
            if (transaction.execute(s -> db.execute("UPDATE documents.file_request SET received = received + 1 WHERE id = ?::uuid AND received < most", l.id())) == 0) throw Problem.conflict("All the files that were asked for have arrived.");
            try {
                var added = actAs.member(l.maker(), () -> contents.add(checked, new Contents.New(l.folder(), null, null, null, "Sent by " + name.strip().replaceAll("\\s+", " ") + " with the link for: " + l.label(), false, null)));
                // From the system: nobody is told about what they did themselves.
                transaction.executeWithoutResult(s -> notifications.send(Notifications.Kind.ALERT, List.of(l.maker()), name.strip() + " sent " + checked.fileName(), DOCUMENT, added.id()));
                return added;
            } catch (RuntimeException e) {
                transaction.executeWithoutResult(s -> db.execute("UPDATE documents.file_request SET received = received - 1 WHERE id = ?::uuid AND received > 0", l.id()));
                throw e;
            }
        });
    }
}
