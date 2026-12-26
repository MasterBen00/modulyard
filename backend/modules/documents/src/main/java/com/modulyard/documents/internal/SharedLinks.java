package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Links that open one document for somebody without an account. A link is never stronger than whoever made it: each use asks again
 * whether that person may still open the document and share it.
 */
@Component
class SharedLinks {

    /** @param endsOn the last day it works; @param mostDownloads 0 for only looking, null for no limit; @param marked every page says who it is for */
    record Wish(String label, LocalDate endsOn, String password, Integer mostDownloads, Boolean marked) {}
    record Made(UUID id, String url) {}
    record View(UUID id, String label, String person, OffsetDateTime madeAt, OffsetDateTime endsAt, boolean stopped, boolean works, boolean password, long visits, OffsetDateTime lastAt, Integer mostDownloads, long downloads, boolean marked) {}
    record Visit(String what, String address, OffsetDateTime at) {}
    record Live(UUID link, String document, String passwordHash, OffsetDateTime endsAt, UUID version, String fileName, String kind, long size, UUID file, UUID preview, String label, Integer mostDownloads, long downloads, boolean marked, OffsetDateTime madeAt) {
        boolean mayDownload() { return mostDownloads == null || downloads < mostDownloads; }
    }

    private static final int MOST_DAYS = 366;

    private final DSLContext db;
    private final Records records;
    private final Access access;
    private final Company.Current companies;
    private final History history;
    private final PasswordEncoder passwords;
    private final String webUrl;

    SharedLinks(DSLContext db, Records records, Access access, Company.Current companies, History history, PasswordEncoder passwords, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.access = access;
        this.companies = companies;
        this.history = history;
        this.passwords = passwords;
        this.webUrl = webUrl;
    }

    private void check(UUID document) {
        Actor.current().require(DocumentTypes.SHARE);
        records.get(DOCUMENT, document);
        access.need(DOCUMENT, document, Access.CHANGE);
    }

    Made make(UUID document, Wish wish) {
        check(document);
        var actor = Actor.current();
        if (records.lock(DOCUMENT, document).archived()) throw Problem.conflict("This document is in the recycle bin. Restore it first.");
        var company = companies.get();
        if (wish.label() == null || wish.label().isBlank()) throw Problem.invalidField("label", "Say who the link is for, so you can tell links apart later.");
        if (wish.label().length() > 200) throw Problem.invalidField("label", "Use at most 200 characters.");
        if (wish.endsOn() == null || wish.endsOn().isBefore(company.today()) || wish.endsOn().isAfter(company.today().plusDays(MOST_DAYS))) throw Problem.invalidField("endsOn", "Choose a day from today to one year from now.");
        boolean secret = wish.password() != null && !wish.password().isEmpty();
        if (secret && (wish.password().length() < 8 || wish.password().length() > 200)) throw Problem.invalidField("password", "Use at least 8 characters.");
        boolean marked = Boolean.TRUE.equals(wish.marked());
        if (wish.mostDownloads() != null && (wish.mostDownloads() < 0 || wish.mostDownloads() > 1000)) throw Problem.invalidField("mostDownloads", "Enter 0 to 1,000.");
        var kind = db.fetchSingle("SELECT v.kind FROM documents.document d JOIN documents.version v ON v.id = d.version_id WHERE d.id = ?::uuid", document).get(0, String.class);
        if (marked && !Watermark.can(kind)) throw Problem.invalidField("marked", "Only PDF files, office files and pictures can be marked.");
        if (wish.mostDownloads() != null && wish.mostDownloads() == 0 && List.of("TEXT", "NONE").contains(Kinds.look(kind))) throw Problem.invalidField("mostDownloads", "This file cannot be shown in a browser, so it needs at least one download.");
        var token = Tokens.make();
        var id = db.fetchSingle("INSERT INTO documents.shared_link (company_id, document_id, label, token_hash, password_hash, made_by, ends_at, most_downloads, marked) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::uuid, ?::timestamptz, ?, ?) RETURNING id",
                actor.requireCompany(), document, wish.label().strip(), Tokens.hash(token), secret ? passwords.encode(wish.password()) : null, actor.userId(), wish.endsOn().plusDays(1).atStartOfDay(company.timeZone()).toOffsetDateTime(), wish.mostDownloads(), marked).get(0, UUID.class);
        history.add(DOCUMENT, document, "shared by link with: " + wish.label().strip());
        return new Made(id, webUrl + "/open/document/" + token);
    }

    private static final String MAKER_MAY = """
            EXISTS (SELECT 1 FROM documents.who(l.document_id, NULL) w WHERE w.person_id = l.made_by) AND (documents.is_owner(l.made_by) OR EXISTS (
                SELECT 1 FROM platform.role_permission rp WHERE rp.permission = 'documents.links.manage' AND rp.role_id = ANY(documents.roles_of(l.made_by))))""";

    List<View> list(UUID document) {
        check(document);
        return db.resultQuery("SELECT l.id, l.label, u.name, l.made_at, l.ends_at, l.stopped_at IS NOT NULL, l.stopped_at IS NULL AND l.ends_at > now() AND " + MAKER_MAY + ", l.password_hash IS NOT NULL, v.n, v.last, l.most_downloads, v.taken, l.marked FROM documents.shared_link l LEFT JOIN platform.app_user u ON u.id = l.made_by"
                + " CROSS JOIN LATERAL (SELECT count(*) AS n, max(at) AS last, count(*) FILTER (WHERE what = 'DOWNLOADED') AS taken FROM documents.link_visit WHERE link_id = l.id AND what <> 'WRONG_PASSWORD') v WHERE l.document_id = ?::uuid ORDER BY l.id DESC LIMIT 200", document)
                .fetch(r -> new View(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class), r.get(4, OffsetDateTime.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, Boolean.class), r.get(8, Long.class), r.get(9, OffsetDateTime.class), r.get(10, Integer.class), r.get(11, Long.class), r.get(12, Boolean.class)));
    }

    private UUID documentOf(UUID link) {
        var found = db.fetchOne("SELECT document_id FROM documents.shared_link WHERE id = ?::uuid", link);
        if (found == null) throw Problem.notFound();
        check(found.get(0, UUID.class));
        return found.get(0, UUID.class);
    }

    List<Visit> visits(UUID link) {
        documentOf(link);
        return db.resultQuery("SELECT what, address, at FROM documents.link_visit WHERE link_id = ?::uuid ORDER BY id DESC LIMIT 200", link).fetch(r -> new Visit(r.get(0, String.class), r.get(1, String.class), r.get(2, OffsetDateTime.class)));
    }

    void stop(UUID link) {
        var document = documentOf(link);
        if (db.execute("UPDATE documents.shared_link SET stopped_at = now() WHERE id = ?::uuid AND stopped_at IS NULL", link) > 0) history.add(DOCUMENT, document, "shared link stopped");
    }

    // Used from outside, as the system

    Live live(String token) {
        var found = db.resultQuery("""
                SELECT l.id, d.name, l.password_hash, l.ends_at, v.id, v.file_name, v.kind, v.size, v.file_id, v.preview_id, l.label, l.most_downloads, (SELECT count(*) FROM documents.link_visit x WHERE x.link_id = l.id AND x.what = 'DOWNLOADED'), l.marked, l.made_at
                  FROM documents.shared_link l JOIN documents.document d ON d.id = l.document_id JOIN documents.version v ON v.id = d.version_id
                 WHERE l.token_hash = ? AND l.stopped_at IS NULL AND l.ends_at > now() AND d.archived_at IS NULL AND\s""" + MAKER_MAY, Tokens.hash(token)).fetchOne(r -> new Live(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class),
                        r.get(3, OffsetDateTime.class), r.get(4, UUID.class), r.get(5, String.class), r.get(6, String.class), r.get(7, Long.class), r.get(8, UUID.class), r.get(9, UUID.class), r.get(10, String.class), r.get(11, Integer.class), r.get(12, Long.class), r.get(13, Boolean.class), r.get(14, OffsetDateTime.class)));
        if (found == null) throw Problem.notFound();
        return found;
    }

    /** Two downloads at the same moment count one after the other. */
    void downloaded(Live link, String address) {
        db.execute("SELECT 1 FROM documents.shared_link WHERE id = ?::uuid FOR UPDATE", link.link());
        if (link.mostDownloads() != null && db.fetchSingle("SELECT count(*) FROM documents.link_visit WHERE link_id = ?::uuid AND what = 'DOWNLOADED'", link.link()).get(0, Long.class) >= link.mostDownloads())
            throw Problem.conflict(link.mostDownloads() == 0 ? "This document is only to look at." : "This link was used for as many downloads as it allows.");
        visited(link, "DOWNLOADED", address);
    }

    boolean opens(Live link, String password) {
        return link.passwordHash() == null || (password != null && password.length() <= 200 && passwords.matches(password, link.passwordHash()));
    }

    void visited(Live link, String what, String address) {
        db.execute("INSERT INTO documents.link_visit (company_id, link_id, what, address) VALUES (?::uuid, ?::uuid, ?, ?)", Actor.current().requireCompany(), link.link(), what, address);
    }
}
