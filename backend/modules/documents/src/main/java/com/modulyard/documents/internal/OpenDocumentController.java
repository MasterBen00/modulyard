package com.modulyard.documents.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The page behind a shared link. The password travels in the body, so it never ends up in an address or a log. */
@RestController
@RequestMapping("/api/open/documents")
class OpenDocumentController {

    record Key(String password, boolean preview) {}
    /** Without the right password only the company's name is told. */
    record Shown(String company, boolean needsPassword, String name, String fileName, String look, long size, OffsetDateTime endsAt, boolean mayDownload) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final SharedLinks links;
    private final Contents contents;
    private final Slow reading;
    private final Slow guessing;

    OpenDocumentController(DSLContext db, TransactionTemplate transaction, Company.Current companies, SharedLinks links, Contents contents,
            @Value("${modulyard.public-requests-per-10-minutes:60}") int reads, @Value("${modulyard.documents.wrong-passwords-per-10-minutes:10}") int guesses) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.links = links;
        this.contents = contents;
        this.reading = new Slow(reads);
        this.guessing = new Slow(guesses);
    }

    private <T> T inside(String token, HttpServletRequest request, Supplier<T> work) {
        reading.use(request.getRemoteAddr());
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return work.get();
        }
    }

    private SharedLinks.Live live(String token) {
        if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'documents' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
        return links.live(token);
    }

    /** Wrong passwords are counted for the link, so many addresses together get no further than one. */
    private void unlock(SharedLinks.Live link, String password, String address) {
        var who = link.link().toString();
        guessing.check(who);
        if (links.opens(link, password)) return;
        guessing.use(who);
        // Kept in the log although the request fails.
        transaction.executeWithoutResult(s -> links.visited(link, "WRONG_PASSWORD", address));
        throw Problem.invalidField("password", "This password is not right.");
    }

    @PostMapping("/{token}")
    Shown show(@PathVariable String token, @RequestBody Key key, HttpServletRequest request) {
        return inside(token, request, () -> {
            var link = transaction.execute(s -> live(token));
            var company = companies.get().name();
            if (link.passwordHash() != null && key.password() == null) return new Shown(company, true, null, null, null, 0, null, false);
            unlock(link, key.password(), request.getRemoteAddr());
            transaction.executeWithoutResult(s -> links.visited(link, "OPENED", request.getRemoteAddr()));
            var look = Kinds.look(link.kind());
            // Text can be downloaded. An office file is shown once its PDF is ready.
            if (look.equals("TEXT") || (Kinds.NEW_OFFICE.contains(link.kind()) && link.preview() == null)) look = "NONE";
            return new Shown(company, false, link.document(), link.fileName(), look, link.size(), link.endsAt(), link.mayDownload());
        });
    }

    @PostMapping("/{token}/file")
    ResponseEntity<InputStreamResource> file(@PathVariable String token, @RequestBody Key key, HttpServletRequest request) {
        return inside(token, request, () -> {
            var link = transaction.execute(s -> live(token));
            unlock(link, key.password(), request.getRemoteAddr());
            if (link.marked()) {
                boolean office = Kinds.NEW_OFFICE.contains(link.kind());
                if (office && link.preview() == null) throw Problem.conflict("This file is still being prepared. Try again in a minute.");
                var bytes = Watermark.on(contents.open(office ? link.preview() : link.file()), office ? "pdf" : link.kind(), "For " + link.label() + ", " + companies.get().date(link.madeAt().atZoneSameInstant(companies.get().timeZone()).toLocalDate()));
                if (!key.preview()) transaction.executeWithoutResult(s -> links.downloaded(link, request.getRemoteAddr()));
                return FileAnswers.bytes(bytes, key.preview(), link.fileName() + (office ? ".pdf" : ""), office ? "pdf" : link.kind());
            }
            if (key.preview()) return FileAnswers.preview(contents, link.fileName(), link.kind(), link.file(), link.preview());
            transaction.executeWithoutResult(s -> links.downloaded(link, request.getRemoteAddr()));
            return FileAnswers.download(contents, link.fileName(), link.kind(), link.file());
        });
    }
}
