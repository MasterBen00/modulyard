package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Several people sign one version of a document, together or one after the other. Each gets an address of their own. What they sign is
 * the file with the fingerprint shown to them: it is worked out again from the stored file each time somebody signs.
 */
@Configuration
class Signing implements Daily {

    /** Signed papers can be fetched this long after the last person signed. */
    private static final int DAYS_AFTER = 60;
    private static final int REMINDERS = 2, REMIND_AFTER = 3;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Access> access;
    private final Company.Current companies;
    private final Jobs jobs;
    private final History history;
    private final Notifications notifications;
    private final String webUrl;

    Signing(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Access> access, Company.Current companies, Jobs jobs, History history, Notifications notifications, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.access = access;
        this.companies = companies;
        this.jobs = jobs;
        this.history = history;
        this.notifications = notifications;
        this.webUrl = webUrl;
    }

    /** A signature stays, because it is the proof of what was agreed. */
    @Bean
    static com.modulyard.platform.OldData documentsOldData() {
        return new com.modulyard.platform.OldData(com.modulyard.platform.OldData.Place.of("documents.link_visit", "Visits to shared links that ended", "documents.link_visit", "at").only("(SELECT l.ends_at FROM documents.shared_link l WHERE l.id = t.link_id) < now()"));
    }

    @Bean
    static PersonalData signingPersonalData() {
        return new PersonalData(PersonalData.Place.of("People asked to sign", "documents.signer").where("lower(t.email) = who.email AND t.state <> 'SIGNED'").erase("name = 'Erased person', email = 'erased@example.invalid', reason = NULL, address = NULL, tokens = '{}'"),
                PersonalData.Place.of("People asked to sign", "documents.signing_person").where("lower(t.email) = who.email AND NOT EXISTS (SELECT 1 FROM documents.signer s WHERE s.signing_id = t.parent_id AND s.position = t.position AND s.state = 'SIGNED')").erase("name = 'Erased person', email = 'erased@example.invalid'"));
    }

    @Bean
    RecordType documentsSigning() {
        return new RecordType(SIGNING, "Signature request", "Signature requests", "documents.signing", "name", Field.text("name", "What it is about").asRequired().searchable(), Field.link("documentId", "Document", DOCUMENT).asRequired(),
                Field.choice("state", "State", "DRAFT", "Draft", "OUT", "Waiting for signatures", "SIGNED", "Signed by everybody", "DECLINED", "Declined", "STOPPED", "Stopped", "ENDED", "Too late").asReadOnly(), Field.of("endsOn", "Sign until", Kind.DATE).asRequired(),
                Field.of("finishedOn", "Everybody signed on", Kind.DATE).asReadOnly(), Field.of("inOrder", "One after the other, in this order", Kind.YES_NO).hiddenInList(), Field.of("message", "Message to them", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("signers", "Who signs", "documents.signing_person", Field.text("name", "Name").asRequired(), Field.of("email", "Email", Kind.EMAIL).asRequired(), Field.text("code", "Code you tell them by phone, if you want one")))
                .sortedBy("-endsOn").beforeSave(this::check).lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This went out. Make a new request to change something."))
                .beforeArchive(r -> { if (r.is("state", "OUT")) throw Problem.conflict("Stop this request first."); })
                .action(new Action("send", "Send", SIGNING + ".edit", true, r -> r.is("state", "DRAFT"), this::send))
                .action(new Action("stop", "Stop", SIGNING + ".edit", true, r -> r.is("state", "OUT"), r -> records.getObject().set(SIGNING, r.id(), Map.of("state", "STOPPED"), "stopped")));
    }

    private void check(Draft d) {
        if (d.isNew()) d.set("state", "DRAFT");
        if (d.date("endsOn") != null && d.date("endsOn").isAfter(companies.get().today().plusYears(1))) d.problem("endsOn", "Use at most one year.");
        if (d.lines("signers").size() > 20) d.problem("signers", "Ask at most 20 people.");
        for (int i = 0; i < d.lines("signers").size(); i++) {
            var code = d.lines("signers").get(i).get("code");
            if (code != null && (code.toString().strip().length() < 4 || code.toString().length() > 30)) d.problem("signers." + i + ".code", "Use 4 to 30 letters or digits.");
        }
        var emails = d.lines("signers").stream().map(l -> l.get("email")).filter(java.util.Objects::nonNull).map(e -> e.toString().toLowerCase(java.util.Locale.ROOT)).toList();
        if (emails.stream().distinct().count() < emails.size()) d.problem("signers", "Everybody needs an email address of their own, because it shows who signed.");
    }

    private void send(Rec r) {
        Actor.current().require(DocumentTypes.SHARE);
        var document = r.link("documentId");
        if (records.getObject().get(DOCUMENT, document).archived()) throw Problem.conflict("This document is in the recycle bin. Restore it first.");
        access.getObject().need(DOCUMENT, document, Access.CHANGE);
        if (r.date("endsOn").isBefore(companies.get().today())) throw Problem.conflict("Choose a day that is still to come first.");
        if (r.lines("signers").isEmpty()) throw Problem.conflict("Say who has to sign first.");
        db.execute("UPDATE documents.signing SET version_id = (SELECT version_id FROM documents.document WHERE id = ?::uuid) WHERE id = ?::uuid", document, r.id());
        // Somebody may have been taken off the list after the fields were put on the pages.
        db.execute("DELETE FROM documents.signing_field f WHERE signing_id = ?::uuid AND NOT EXISTS (SELECT 1 FROM documents.signing_person p WHERE p.parent_id = f.signing_id AND lower(p.email) = f.email)", r.id());
        if (db.fetchOne("SELECT 1 FROM documents.signing_field f JOIN documents.signing g ON g.id = f.signing_id WHERE g.id = ?::uuid AND f.version_id <> g.version_id LIMIT 1", r.id()) != null) throw Problem.conflict("The document has a new version since you put the fields on its pages. Open the fields, check them and save them again.");
        db.execute("INSERT INTO documents.signer (company_id, signing_id, position, name, email, code) SELECT company_id, parent_id, position, name, email, btrim(code) FROM documents.signing_person WHERE parent_id = ?::uuid", r.id());
        records.getObject().set(SIGNING, r.id(), Map.of("state", "OUT"), "sent");
        history.add(DOCUMENT, document, "sent for signing: " + r.text("name"));
        ask(r.id());
    }

    /** Asks everybody who is next: one person, or all of them at once. */
    private void ask(UUID signing) {
        for (var s : db.fetch("""
                SELECT s.id FROM documents.signer s JOIN documents.signing g ON g.id = s.signing_id WHERE g.id = ?::uuid AND s.state = 'WAITING'
                   AND (NOT g.in_order OR NOT EXISTS (SELECT 1 FROM documents.signer b WHERE b.signing_id = g.id AND b.position < s.position AND b.state <> 'SIGNED')) ORDER BY s.position""", signing).getValues(0, UUID.class)) {
            db.execute("UPDATE documents.signer SET state = 'ASKED', asked_at = now() WHERE id = ?::uuid", s);
            mail(s, "Please sign: ", "asks you to sign \"%s\". Please do it by %s.");
        }
    }

    /** Makes a new address each time, because only fingerprints are kept. Older addresses of the same person keep working. */
    private void mail(UUID signer, String subject, String text) {
        var token = Tokens.make();
        db.execute("UPDATE documents.signer SET tokens = tokens || ? WHERE id = ?::uuid", Tokens.hash(token), signer);
        var s = db.fetchSingle("SELECT s.email, s.name, g.name, g.ends_on, g.message FROM documents.signer s JOIN documents.signing g ON g.id = s.signing_id WHERE s.id = ?::uuid", signer);
        var company = companies.get();
        jobs.add(Email.KIND, new Email(s.get(0, String.class), (subject + s.get(2)).replaceAll("\\s+", " "), "Hello " + s.get(1) + ",\n\n" + company.name() + " " + text.formatted(s.get(2), company.date(s.get(3, LocalDate.class)))
                + (s.get(4) == null ? "" : "\n\n" + s.get(4)) + "\n\n" + webUrl + "/open/sign/" + token + "\n\nThis address is only for you. Do not pass it on.\n\n" + company.name()));
    }

    @Override
    public void run(LocalDate today) {
        db.execute("UPDATE documents.signer SET tries = 0 WHERE tries > 0");
        for (var g : db.fetch("SELECT id, owner_id, name FROM documents.signing WHERE state = 'OUT' AND ends_on < ?::date ORDER BY id", today)) {
            records.getObject().set(SIGNING, g.get(0, UUID.class), Map.of("state", "ENDED"), "not everybody signed in time");
            tell(g.get(0, UUID.class), g.get(1, UUID.class), "Not everybody signed in time: " + g.get(2));
        }
        for (var s : db.fetch("SELECT s.id FROM documents.signer s JOIN documents.signing g ON g.id = s.signing_id WHERE g.state = 'OUT' AND s.state = 'ASKED' AND s.reminded < ? AND s.asked_at < now() - make_interval(days => ? * (s.reminded + 1)) ORDER BY s.id", REMINDERS, REMIND_AFTER).getValues(0, UUID.class)) {
            db.execute("UPDATE documents.signer SET reminded = reminded + 1 WHERE id = ?::uuid", s);
            mail(s, "Still to sign: ", "is waiting for your signature on \"%s\". Please do it by %s.");
        }
    }

    private void tell(UUID signing, UUID owner, String text) {
        if (owner != null) notifications.send(Notifications.Kind.ALERT, List.of(owner), text, SIGNING, signing);
    }

    record Person(String name, String email, String state, OffsetDateTime askedAt, OffsetDateTime openedAt, OffsetDateTime doneAt, String signedAs, String reason, String address, boolean code, int fields) {}
    /** @param sealed whether the signed copy is ready */
    record View(Integer version, String fileName, String fingerprint, List<Person> people, boolean sealed) {}
    /** Something this person fills in at one place of the pages. */
    record Ask(UUID id, String kind, String label, boolean needed, int page, double x, double y, double width, double height) {}
    record Other(String name, String state, OffsetDateTime at) {}
    /** @param look PDF, IMAGE or NONE; @param may whether this person can sign now */
    record Paper(String company, String name, String message, String signer, String state, String request, boolean may, String fileName, String look, long size, String fingerprint, LocalDate until, String signedAs, OffsetDateTime at, List<Other> others, boolean locked, List<Ask> asks, boolean sealed) {}
    record Sign(String name, boolean agree, String drawing, Map<String, String> answers) {}
    record Decline(String reason) {}
    /** @param locked whether the code is still to be entered */
    record Live(UUID signer, UUID signing, String name, String message, String signerName, String state, String request, UUID owner, UUID document, String fileName, String kind, long size, UUID file, UUID preview, byte[] sha256, LocalDate until, String signedAs, OffsetDateTime at, boolean locked) {}

    @RestController
    static class Web {

        private static final int LOOKS = 300;

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final Records records;
        private final Company.Current companies;
        private final Contents contents;
        private final History history;
        private final Throttle throttle;
        private final Signing signing;
        private final tools.jackson.databind.json.JsonMapper json;

        Web(DSLContext db, TransactionTemplate transaction, Records records, Company.Current companies, Contents contents, History history, Throttle throttle, Signing signing, tools.jackson.databind.json.JsonMapper json) {
            this.json = json;
            this.db = db;
            this.transaction = transaction;
            this.records = records;
            this.companies = companies;
            this.contents = contents;
            this.history = history;
            this.throttle = throttle;
            this.signing = signing;
        }

        @GetMapping("/api/m/documents/signings/{id}")
        View view(@PathVariable UUID id) {
            return transaction.execute(t -> {
                records.get(SIGNING, id);
                var v = db.fetchOne("SELECT v.number, v.file_name, v.sha256 FROM documents.signing g JOIN documents.version v ON v.id = g.version_id WHERE g.id = ?::uuid", id);
                return new View(v == null ? null : v.get(0, Integer.class), v == null ? null : v.get(1, String.class), v == null ? null : HexFormat.of().formatHex(v.get(2, byte[].class)),
                        db.fetch("SELECT name, email, state, asked_at, opened_at, done_at, signed_as, reason, address, code IS NOT NULL, (SELECT count(*)::int FROM documents.signing_field f WHERE f.signing_id = signer.signing_id AND f.email = lower(signer.email)) FROM documents.signer WHERE signing_id = ?::uuid ORDER BY position", id).map(r -> new Person(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class),
                                r.get(3, OffsetDateTime.class), r.get(4, OffsetDateTime.class), r.get(5, OffsetDateTime.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), r.get(9, Boolean.class), r.get(10, Integer.class))),
                        db.fetchOne("SELECT 1 FROM documents.signing WHERE id = ?::uuid AND sealed_id IS NOT NULL LIMIT 1", id) != null);
            });
        }

        // ---- from outside

        <R> R inside(String token, HttpServletRequest request, Function<Live, R> work) {
            return any(token, request, l -> {
                if (l.locked()) throw Problem.notAllowed("Enter the code first.");
                return work.apply(l);
            });
        }

        <R> R any(String token, HttpServletRequest request, Function<Live, R> work) {
            throttle.use("signing", request.getRemoteAddr(), LOOKS);
            try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
                return transaction.execute(t -> {
                    if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'documents' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                    // Two people may sign at the same moment. The second waits, and then sees that all are done.
                    var id = db.fetchOne("SELECT signing_id FROM documents.signer WHERE ? = ANY(tokens)", Tokens.hash(token));
                    if (id == null) throw Problem.notFound();
                    db.fetch("SELECT 1 FROM documents.signing WHERE id = ?::uuid FOR UPDATE", id.get(0));
                    var today = companies.get().today();
                    var live = db.resultQuery("""
                            SELECT s.id, g.id, g.name, g.message, s.name, s.state, g.state, g.owner_id, g.document_id, v.file_name, v.kind, v.size, v.file_id, v.preview_id, v.sha256, g.ends_on, s.signed_as, s.done_at, s.code IS NOT NULL AND NOT ? = ANY(s.passed)
                              FROM documents.signer s JOIN documents.signing g ON g.id = s.signing_id JOIN documents.version v ON v.id = g.version_id JOIN documents.document d ON d.id = g.document_id
                             WHERE ? = ANY(s.tokens) AND g.archived_at IS NULL AND d.archived_at IS NULL AND (g.state = 'OUT' AND g.ends_on >= ?::date OR g.state = 'SIGNED' AND g.finished_on > ?::date)""", Tokens.hash(token), Tokens.hash(token), today, today.minusDays(DAYS_AFTER))
                            .fetchOne(r -> new Live(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, UUID.class), r.get(8, UUID.class), r.get(9, String.class),
                                    r.get(10, String.class), r.get(11, Long.class), r.get(12, UUID.class), r.get(13, UUID.class), r.get(14, byte[].class), r.get(15, LocalDate.class), r.get(16, String.class), r.get(17, OffsetDateTime.class), r.get(18, Boolean.class)));
                    if (live == null) throw Problem.notFound();
                    return work.apply(live);
                });
            }
        }

        /** What this person fills in, from the first page to the last. */
        private List<Ask> asks(Live l) {
            return db.resultQuery("SELECT f.id, f.kind, f.label, f.needed, f.page, f.x, f.y, f.width, f.height FROM documents.signing_field f JOIN documents.signer s ON s.signing_id = f.signing_id AND lower(s.email) = f.email WHERE s.id = ?::uuid ORDER BY f.page, f.y, f.x", l.signer())
                    .fetch(r -> new Ask(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, Integer.class), r.get(5, Double.class), r.get(6, Double.class), r.get(7, Double.class), r.get(8, Double.class)));
        }

        private static boolean may(Live l) { return l.request().equals("OUT") && l.state().equals("ASKED"); }

        @GetMapping("/api/open/sign/{token}")
        ResponseEntity<Paper> look(@PathVariable String token, HttpServletRequest request) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow").body(any(token, request, l -> {
                if (l.locked()) return new Paper(companies.get().name(), l.name(), null, l.signerName(), l.state(), l.request(), false, null, "NONE", 0, null, l.until(), null, null, List.of(), true, List.of(), false);
                db.execute("UPDATE documents.signer SET opened_at = now() WHERE id = ?::uuid AND opened_at IS NULL", l.signer());
                var look = Kinds.look(l.kind());
                if (look.equals("TEXT") || (Kinds.NEW_OFFICE.contains(l.kind()) && l.preview() == null)) look = "NONE";
                return new Paper(companies.get().name(), l.name(), l.message(), l.signerName(), l.state(), l.request(), may(l), l.fileName(), look, l.size(), HexFormat.of().formatHex(l.sha256()), l.until(), l.signedAs(), l.at(),
                        db.fetch("SELECT name, state, done_at FROM documents.signer WHERE signing_id = ?::uuid AND id <> ?::uuid ORDER BY position", l.signing(), l.signer()).map(r -> new Other(r.get(0, String.class), r.get(1, String.class), r.get(2, OffsetDateTime.class))), false, may(l) ? asks(l) : List.of(), db.fetchOne("SELECT 1 FROM documents.signing WHERE id = ?::uuid AND sealed_id IS NOT NULL LIMIT 1", l.signing()) != null);
            }));
        }

        @GetMapping("/api/open/sign/{token}/file")
        ResponseEntity<InputStreamResource> file(@PathVariable String token, HttpServletRequest request) { return inside(token, request, l -> FileAnswers.download(contents, l.fileName(), l.kind(), l.file())); }

        @GetMapping("/api/open/sign/{token}/preview")
        ResponseEntity<InputStreamResource> preview(@PathVariable String token, HttpServletRequest request) { return inside(token, request, l -> FileAnswers.preview(contents, l.fileName(), l.kind(), l.file(), l.preview())); }

        /** The file on disk must still be the one everybody signs. */
        private void unchanged(Live l) {
            try (var in = new DigestInputStream(contents.open(l.file()), MessageDigest.getInstance("SHA-256"))) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
                if (!MessageDigest.isEqual(in.getMessageDigest().digest(), l.sha256())) throw Problem.conflict("This file is not the one that was sent. Do not sign it, and tell the company.");
            } catch (IOException | NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        @PostMapping("/api/open/sign/{token}/sign")
        void sign(@PathVariable String token, @RequestBody Sign wish, HttpServletRequest request) {
            inside(token, request, l -> {
                if (!may(l)) throw Problem.conflict("You answered already.");
                var name = wish.name() == null ? "" : wish.name().strip().replaceAll("\\s+", " ");
                if (name.length() < 2 || name.length() > 200) throw Problem.invalidField("name", "Enter your full name.");
                if (!wish.agree()) throw Problem.invalidField("agree", "Say that you agree first.");
                unchanged(l);
                var drawing = SignedPages.drawing(wish.drawing());
                var answers = new java.util.TreeMap<String, String>();
                for (var ask : asks(l)) {
                    var given = wish.answers() == null ? null : wish.answers().get(ask.id().toString());
                    given = given == null ? "" : given.strip();
                    boolean tick = ask.kind().equals("TICK");
                    if (!tick && !ask.kind().equals("TEXT")) continue;
                    if (ask.needed() && (given.isEmpty() || tick && !given.equals("true"))) throw Problem.invalidField("answers." + ask.id(), tick ? "Tick this first." : "Fill this in.");
                    if (given.length() > 300) throw Problem.invalidField("answers." + ask.id(), "Use at most 300 characters.");
                    if (!given.isEmpty()) answers.put(ask.id().toString(), given.replaceAll("\\s+", " "));
                }
                db.execute("UPDATE documents.signer SET state = 'SIGNED', done_at = now(), signed_as = ?, address = ?, drawing = ?, answers = ?::jsonb WHERE id = ?::uuid", name, request.getRemoteAddr(), drawing, json.writeValueAsString(answers), l.signer());
                history.add(SIGNING, l.signing(), "signed by " + name);
                if (db.fetchOne("SELECT 1 FROM documents.signer WHERE signing_id = ?::uuid AND state <> 'SIGNED' LIMIT 1", l.signing()) != null) {
                    signing.ask(l.signing());
                    return null;
                }
                records.set(SIGNING, l.signing(), Map.of("state", "SIGNED", "finishedOn", companies.get().today()), "signed by everybody");
                history.add(DOCUMENT, l.document(), "signed by everybody: " + l.name());
                signing.jobs.add(Sealing.KIND, new Sealing.Payload(l.signing()));
                signing.tell(l.signing(), l.owner(), "Signed by everybody: " + l.name());
                for (var s : db.fetch("SELECT id FROM documents.signer WHERE signing_id = ?::uuid ORDER BY position", l.signing()).getValues(0, UUID.class)) signing.mail(s, "Signed by everybody: ", "tells you that everybody signed \"%s\". You can see and keep the file for " + DAYS_AFTER + " days here:");
                return null;
            });
        }

        @PostMapping("/api/open/sign/{token}/decline")
        void decline(@PathVariable String token, @RequestBody Decline wish, HttpServletRequest request) {
            inside(token, request, l -> {
                if (!may(l)) throw Problem.conflict("You answered already.");
                var reason = wish.reason() == null ? "" : wish.reason().strip();
                if (reason.isEmpty() || reason.length() > 2000) throw Problem.invalidField("reason", "Say why, in at most 2,000 characters.");
                db.execute("UPDATE documents.signer SET state = 'DECLINED', done_at = now(), reason = ?, address = ? WHERE id = ?::uuid", reason, request.getRemoteAddr(), l.signer());
                records.set(SIGNING, l.signing(), Map.of("state", "DECLINED"), "declined by " + l.signerName());
                signing.tell(l.signing(), l.owner(), l.signerName() + " does not sign: " + l.name());
                return null;
            });
        }
    }
}
