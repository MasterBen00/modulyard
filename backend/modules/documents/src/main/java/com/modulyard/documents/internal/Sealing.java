package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.DOCUMENT;
import static com.modulyard.documents.Documents.SIGNING;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Paper;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/** Once everybody signed: one PDF with the signatures in their places and a last page that says who signed, when and what. */
@Component
class Sealing implements Jobs.Handler<Sealing.Payload> {

    static final String KIND = "documents_seal";

    record Payload(UUID signing) {}
    private record Person(String name, String email, String signedAs, OffsetDateTime asked, OffsetDateTime opened, OffsetDateTime done, String address, boolean code) {}
    private record Work(String name, String fileName, String kind, UUID file, UUID preview, String previewState, String fingerprint, List<Person> people, List<SignedPages.Mark> marks) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Contents contents;
    private final FileContents files;
    private final Paper paper;
    private final Company.Current companies;
    private final History history;
    private final String webUrl;

    Sealing(DSLContext db, TransactionTemplate transaction, Contents contents, FileContents files, Paper paper, Company.Current companies, History history, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.contents = contents;
        this.files = files;
        this.paper = paper;
        this.companies = companies;
        this.history = history;
        this.webUrl = webUrl;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    static String nameOf(String fileName) { return fileName.replaceFirst("\\.[^.]{1,5}$", "") + " signed.pdf"; }

    @Override
    public void run(Payload payload) throws Exception {
        var work = transaction.execute(t -> work(payload.signing()));
        if (work == null) return;
        if (Kinds.NEW_OFFICE.contains(work.kind()) && "WAITING".equals(work.previewState())) throw new IOException("The PDF of this file is not made yet.");
        byte[] pages = null;
        try {
            if (work.kind().equals("pdf")) pages = SignedPages.mark(read(work.file()), work.marks());
            else if (work.preview() != null) pages = SignedPages.mark(read(work.preview()), work.marks());
            else if (Watermark.PICTURES.contains(work.kind())) pages = SignedPages.fromPicture(read(work.file()), work.fileName());
        } catch (IOException | RuntimeException e) {
            // Such as a PDF that needs a password. The history then stands alone, with the fingerprint of the file.
            LoggerFactory.getLogger(Sealing.class).info("The pages of signing {} stay apart: {}", payload.signing(), e.getMessage());
        }
        boolean inside = pages != null;
        var check = transaction.execute(t -> Tokens.make());
        var proof = paper.pdf(transaction.execute(t -> paper.page("Signing history", work.name(), body(work, inside, check))));
        var sealed = inside ? SignedPages.together(pages, proof) : proof;
        var company = Actor.current().requireCompany();
        var id = UUID.randomUUID();
        files.save(company, id, sealed, "application/pdf");
        var kept = transaction.execute(t -> {
            boolean first = db.execute("UPDATE documents.signing SET sealed_id = ?::uuid, sealed_sha256 = ?, sealed_check = ? WHERE id = ?::uuid AND sealed_id IS NULL", id, sha256(sealed), check, payload.signing()) > 0;
            if (first) history.add(SIGNING, payload.signing(), "the signed copy was made");
            return first;
        });
        if (!kept) files.delete(company, id);
    }

    private static byte[] sha256(byte[] content) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(content);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] read(UUID file) throws IOException {
        try (var in = contents.open(file)) {
            return in.readAllBytes();
        }
    }

    private Work work(UUID signing) {
        var g = db.fetchOne("SELECT g.name, v.file_name, v.kind, v.file_id, v.preview_id, v.preview_state, v.sha256 FROM documents.signing g JOIN documents.version v ON v.id = g.version_id WHERE g.id = ?::uuid AND g.state = 'SIGNED' AND g.sealed_id IS NULL", signing);
        if (g == null) return null;
        var people = db.fetch("SELECT name, email, signed_as, asked_at, opened_at, done_at, address, code IS NOT NULL FROM documents.signer WHERE signing_id = ?::uuid ORDER BY position", signing)
                .map(r -> new Person(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class), r.get(4, OffsetDateTime.class), r.get(5, OffsetDateTime.class), r.get(6, String.class), r.get(7, Boolean.class)));
        var marks = new ArrayList<SignedPages.Mark>();
        for (var f : db.fetch("SELECT f.page, f.x, f.y, f.width, f.height, f.kind, s.signed_as, s.drawing, s.done_at, s.answers ->> f.id::text FROM documents.signing_field f JOIN documents.signer s ON s.signing_id = f.signing_id AND lower(s.email) = f.email WHERE f.signing_id = ?::uuid ORDER BY f.page, f.id", signing)) {
            var kind = f.get(5, String.class);
            var text = switch (kind) {
                case "NAME", "SIGNATURE" -> f.get(6, String.class);
                case "DATE" -> companies.get().date(f.get(8, OffsetDateTime.class).atZoneSameInstant(companies.get().timeZone()).toLocalDate());
                default -> f.get(9, String.class);
            };
            boolean tick = kind.equals("TICK");
            if (tick && !"true".equals(text)) continue;
            marks.add(new SignedPages.Mark(f.get(0, Integer.class), f.get(1, Double.class), f.get(2, Double.class), f.get(3, Double.class), f.get(4, Double.class), text, kind.equals("SIGNATURE") ? f.get(7, byte[].class) : null, tick, kind.equals("SIGNATURE")));
        }
        return new Work(g.get(0, String.class), g.get(1, String.class), g.get(2, String.class), g.get(3, UUID.class), g.get(4, UUID.class), g.get(5, String.class), HexFormat.of().formatHex(g.get(6, byte[].class)), people, marks);
    }

    private String body(Work work, boolean inside, String check) {
        var out = new StringBuilder("<p>" + (inside ? "The pages before this one were signed by everybody named here." : "Everybody named here signed the file below. It is kept apart, because its pages cannot be shown here.") + "</p>");
        out.append("<p><b>").append(HtmlUtils.htmlEscape(work.fileName())).append("</b><br>Fingerprint of the file they signed (SHA-256):<br><small style=\"word-break:break-all\">").append(work.fingerprint()).append("</small></p>");
        out.append("<table><thead><tr><th>Who</th><th>Signed as</th><th>What happened</th></tr></thead><tbody>");
        for (var p : work.people()) out.append("<tr><td>").append(HtmlUtils.htmlEscape(p.name())).append("<br><small>").append(HtmlUtils.htmlEscape(p.email())).append("</small></td><td>").append(HtmlUtils.htmlEscape(p.signedAs())).append("</td><td><small>Asked ").append(at(p.asked()))
                .append(p.opened() == null ? "" : "<br>Opened " + at(p.opened())).append("<br><b>Signed ").append(at(p.done())).append("</b>").append(p.address() == null ? "" : "<br>From " + HtmlUtils.htmlEscape(p.address())).append(p.code() ? "<br>Entered a code the company gave them" : "").append("</small></td></tr>");
        return out.append("</tbody></table><p>To check that a copy was not changed, open this address and choose the copy:<br><small style=\"word-break:break-all\">").append(HtmlUtils.htmlEscape(webUrl + "/open/signed/" + check)).append("</small></p>").toString();
    }

    private String at(OffsetDateTime moment) {
        if (moment == null) return "";
        return moment.atZoneSameInstant(companies.get().timeZone()).format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss z", Locale.ENGLISH));
    }

    @RestController
    static class Web {

        private static final int MOST_FIELDS = 100;

        record Box(UUID id, String email, String kind, String label, boolean needed, int page, BigDecimal x, BigDecimal y, BigDecimal width, BigDecimal height) {}
        /** @param pages 0 when this file has no pages to put fields on */
        record Layout(int pages, List<Box> fields) {}
        record Boxes(List<Box> fields) {}
        record Code(String code) {}
        record Passed(String token) {}
        record Signer(String name, OffsetDateTime at) {}
        record Proof(String company, String name, String fileName, LocalDate finishedOn, String fingerprint, String sealed, List<Signer> people) {}

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final Records records;
        private final Contents contents;
        private final Access access;
        private final Company.Current companies;
        private final Throttle throttle;
        private final Signing.Web signing;

        Web(DSLContext db, TransactionTemplate transaction, Records records, Contents contents, Access access, Company.Current companies, Throttle throttle, Signing.Web signing) {
            this.db = db;
            this.transaction = transaction;
            this.records = records;
            this.contents = contents;
            this.access = access;
            this.companies = companies;
            this.throttle = throttle;
            this.signing = signing;
        }

        private record Pages(UUID version, UUID file) {}

        /** The PDF that is or will be signed: the file itself, or the one made from it. */
        private Pages pages(UUID signing, boolean change) {
            var record = records.get(SIGNING, signing);
            access.need(DOCUMENT, record.link("documentId"), change ? Access.CHANGE : Access.OPEN);
            return db.resultQuery("""
                    SELECT v.id, CASE WHEN v.kind = 'pdf' THEN v.file_id ELSE v.preview_id END FROM documents.signing g JOIN documents.document d ON d.id = g.document_id JOIN documents.version v ON v.id = coalesce(g.version_id, d.version_id) WHERE g.id = ?::uuid""", signing)
                    .fetchOne(r -> new Pages(r.get(0, UUID.class), r.get(1, UUID.class)));
        }

        private byte[] read(UUID file) {
            if (file == null) throw Problem.notFound();
            try (var in = contents.open(file)) {
                return in.readAllBytes();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @GetMapping("/api/m/documents/signings/{id}/fields")
        Layout fields(@PathVariable UUID id) {
            var pages = transaction.execute(t -> pages(id, false));
            var boxes = transaction.execute(t -> db.resultQuery("SELECT id, email, kind, label, needed, page, x, y, width, height FROM documents.signing_field WHERE signing_id = ?::uuid ORDER BY page, y, x", id).fetch(r -> new Box(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class),
                    r.get(3, String.class), r.get(4, Boolean.class), r.get(5, Integer.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class))));
            return new Layout(pages == null || pages.file() == null ? 0 : SignedPages.count(read(pages.file())), boxes);
        }

        @GetMapping("/api/m/documents/signings/{id}/pages/{page}")
        ResponseEntity<byte[]> page(@PathVariable UUID id, @PathVariable int page) { return picture(read(transaction.execute(t -> pages(id, false)).file()), page); }

        private static ResponseEntity<byte[]> picture(byte[] pdf, int page) {
            return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore()).body(SignedPages.picture(pdf, page));
        }

        @PutMapping("/api/m/documents/signings/{id}/fields")
        void save(@PathVariable UUID id, @RequestBody Boxes wish) {
            Actor.current().require(SIGNING + ".edit");
            var file = transaction.execute(t -> pages(id, true));
            var boxes = wish.fields() == null ? List.<Box>of() : wish.fields();
            if (boxes.size() > MOST_FIELDS) throw Problem.invalid("Use at most " + MOST_FIELDS + " fields.");
            if (!boxes.isEmpty() && file.file() == null) throw Problem.conflict("Fields need pages. Use a PDF, or wait until the preview of this file is ready.");
            int count = boxes.isEmpty() ? 0 : SignedPages.count(read(file.file()));
            transaction.executeWithoutResult(t -> {
                var record = records.lock(SIGNING, id);
                if (!record.is("state", "DRAFT")) throw Problem.conflict("This went out. Make a new request to change something.");
                var emails = record.lines("signers").stream().map(l -> l.get("email").toString().toLowerCase(Locale.ROOT)).toList();
                db.execute("DELETE FROM documents.signing_field WHERE signing_id = ?::uuid", id);
                for (var b : boxes) {
                    var email = b.email() == null ? "" : b.email().toLowerCase(Locale.ROOT);
                    if (!emails.contains(email)) throw Problem.invalid("Choose for each field who fills it in.");
                    if (b.kind() == null || !List.of("SIGNATURE", "NAME", "DATE", "TEXT", "TICK").contains(b.kind())) throw Problem.invalid("Choose what each field is.");
                    var label = b.label() == null || b.label().isBlank() ? null : b.label().strip();
                    if (List.of("TEXT", "TICK").contains(b.kind()) && label == null) throw Problem.invalid("Say what they fill in, for each text and tick.");
                    if (label != null && label.length() > 200) throw Problem.invalid("Use at most 200 characters for a label.");
                    if (b.page() < 1 || b.page() > count || outside(b.x(), b.width()) || outside(b.y(), b.height())) throw Problem.invalid("A field lies outside its page.");
                    db.execute("INSERT INTO documents.signing_field (company_id, signing_id, version_id, email, kind, label, needed, page, x, y, width, height) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                            id, file.version(), email, b.kind(), label, b.needed(), b.page(), b.x(), b.y(), b.width(), b.height());
                }
            });
        }

        private static boolean outside(BigDecimal start, BigDecimal size) { return start == null || size == null || start.signum() < 0 || size.compareTo(new BigDecimal("0.005")) < 0 || start.add(size).compareTo(BigDecimal.ONE) > 0; }

        @GetMapping("/api/m/documents/signings/{id}/sealed")
        ResponseEntity<InputStreamResource> sealed(@PathVariable UUID id) {
            return transaction.execute(t -> {
                access.need(DOCUMENT, records.get(SIGNING, id).link("documentId"), Access.OPEN);
                return sealedFile(id);
            });
        }

        private ResponseEntity<InputStreamResource> sealedFile(UUID id) {
            var file = db.fetchOne("SELECT g.sealed_id, v.file_name FROM documents.signing g JOIN documents.version v ON v.id = g.version_id WHERE g.id = ?::uuid AND g.sealed_id IS NOT NULL", id);
            if (file == null) throw Problem.conflict("The signed copy is still being made. Try again in a minute.");
            return FileAnswers.download(contents, nameOf(file.get(1, String.class)), "pdf", file.get(0, UUID.class));
        }

        // ---- from outside

        @GetMapping("/api/open/sign/{token}/pages/{page}")
        ResponseEntity<byte[]> openPage(@PathVariable String token, @PathVariable int page, HttpServletRequest request) {
            return picture(signing.inside(token, request, l -> read(l.kind().equals("pdf") ? l.file() : l.preview())), page);
        }

        @GetMapping("/api/open/sign/{token}/sealed")
        ResponseEntity<InputStreamResource> openSealed(@PathVariable String token, HttpServletRequest request) { return signing.inside(token, request, l -> sealedFile(l.signing())); }

        /** Whoever knows the code gets another address that opens the document. */
        @PostMapping("/api/open/sign/{token}/code")
        Passed code(@PathVariable String token, @RequestBody Code wish, HttpServletRequest request) {
            throttle.use("signing code", request.getRemoteAddr(), 30);
            // The count of wrong tries has to stay, so the refusal comes after the transaction.
            var passed = signing.any(token, request, l -> {
                if (!l.locked()) return token;
                var row = db.fetchSingle("SELECT code, tries FROM documents.signer WHERE id = ?::uuid", l.signer());
                if (row.get(1, Integer.class) >= 5) return "";
                var given = wish.code() == null ? "" : wish.code().strip();
                if (!java.security.MessageDigest.isEqual(given.getBytes(java.nio.charset.StandardCharsets.UTF_8), row.get(0, String.class).getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
                    db.execute("UPDATE documents.signer SET tries = tries + 1 WHERE id = ?::uuid", l.signer());
                    return null;
                }
                var next = Tokens.make();
                db.execute("UPDATE documents.signer SET tries = 0, tokens = tokens || ?, passed = passed || ? WHERE id = ?::uuid", Tokens.hash(next), Tokens.hash(next), l.signer());
                return next;
            });
            if (passed == null) throw Problem.invalidField("code", "This is not the right code. Ask the company for it.");
            if (passed.isEmpty()) throw Problem.invalidField("code", "Too many wrong codes. Try again tomorrow, or ask the company.");
            return new Passed(passed);
        }

        /** The address on the last page of a signed copy. It shows what that page says, and the fingerprint of the copy itself. */
        @GetMapping("/api/open/signed/{check}")
        ResponseEntity<Proof> proof(@PathVariable String check, HttpServletRequest request) {
            throttle.use("signed", request.getRemoteAddr(), 100);
            try (var ignored = Actor.enter(Actor.system(Tokens.company(check)))) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex, nofollow").body(transaction.execute(t -> {
                    var g = db.fetchOne("SELECT g.id, g.name, v.file_name, g.finished_on, v.sha256, g.sealed_sha256 FROM documents.signing g JOIN documents.version v ON v.id = g.version_id JOIN platform.company c ON c.id = g.company_id WHERE g.sealed_check = ? AND NOT 'documents' = ANY(c.modules_off)", check);
                    if (g == null) throw Problem.notFound();
                    return new Proof(companies.get().name(), g.get(1, String.class), g.get(2, String.class), g.get(3, LocalDate.class), HexFormat.of().formatHex(g.get(4, byte[].class)), HexFormat.of().formatHex(g.get(5, byte[].class)),
                            db.fetch("SELECT signed_as, done_at FROM documents.signer WHERE signing_id = ?::uuid ORDER BY position", g.get(0)).map(r -> new Signer(r.get(0, String.class), r.get(1, OffsetDateTime.class))));
                }));
            }
        }
    }
}
