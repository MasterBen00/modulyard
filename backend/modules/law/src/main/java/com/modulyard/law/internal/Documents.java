package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;
import static com.modulyard.law.Law.TEMPLATE;
import static com.modulyard.law.internal.Access.*;
import static com.modulyard.law.internal.LawTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
class Documents {
    record Write(UUID templateId, String name, boolean engagement, boolean shared) {}
    record Link(String url) {}
    record File(String name, String contentType, byte[] content) {}
    private static final int MAX_UPLOAD = 8 * 1024 * 1024;
    private static final Pattern FIELD = Pattern.compile("\\{\\{\\s*([a-zA-Z]+)\\s*}}");

    private final DSLContext db;
    private final Company.Current companies;
    private final Access access;
    private final Numbers numbers;
    private final Jobs jobs;
    private final History history;
    private final String web;

    Documents(DSLContext db, Company.Current companies, Access access, Numbers numbers, Jobs jobs, History history, @Value("${modulyard.web-url}") String web) {
        this.db = db; this.companies = companies; this.access = access; this.numbers = numbers; this.jobs = jobs; this.history = history; this.web = web;
    }

    UUID write(UUID id, Write form) {
        var m = access.matter(id, WORK, true);
        Actor.current().require(TEMPLATE + ".view");
        if ("DECLINED".equals(m.get("state", String.class))) throw Problem.conflict("This matter was declined.");
        var template = db.fetchOptional("SELECT name, body FROM law.template WHERE id = ?::uuid AND archived_at IS NULL", form.templateId())
                .orElseThrow(() -> Problem.invalidField("templateId", "Choose a letter template."));
        var name = text("name", form.name() == null ? template.get("name", String.class) : form.name(), 220, true);
        var client = contact(m);
        var other = m.get("other_id") == null ? null : db.fetchOptional("SELECT name FROM contacts.contact WHERE id = ?::uuid", m.get("other_id")).map(r -> r.get(0, String.class)).orElse(null);
        var fields = values("client", client.get("name"), "matter", m.get("name"), "number", m.get("number"), "otherSide", other,
                "reference", m.get("reference"), "court", m.get("court"), "field", m.get("field"), "date", companies.get().today(), "office", companies.get().name());
        var body = FIELD.matcher(template.get("body", String.class)).replaceAll(match -> {
            if (!fields.containsKey(match.group(1))) throw Problem.invalidField("templateId", "Unknown letter field: " + match.group(1) + ".");
            return Matcher.quoteReplacement(java.util.Objects.toString(fields.get(match.group(1)), ""));
        });
        var number = numbers.next("LTR", companies.get().today());
        var content = new File(name + ".txt", "text/plain", body.getBytes(StandardCharsets.UTF_8));
        var result = insert(id, content, form.engagement() ? "ENGAGEMENT" : "LETTER", number, !form.engagement() && form.shared());
        history.add(MATTER, id, "letter created");
        return result;
    }

    UUID upload(UUID id, MultipartFile file, boolean receipt) throws IOException {
        access.matter(id, receipt ? TIME : WORK, true);
        var fileId = insert(id, checked(file), receipt ? "RECEIPT" : "UPLOAD", null, false);
        history.add(MATTER, id, receipt ? "expense receipt uploaded" : "office file uploaded");
        return fileId;
    }

    UUID uploadFromClient(UUID id, MultipartFile file) {
        try {
            var fileId = insert(id, checked(file), "CLIENT_UPLOAD", null, false);
            history.add(MATTER, id, "file received from client");
            return fileId;
        } catch (IOException e) {
            throw Problem.unavailable("The file could not be read.");
        }
    }

    private File checked(MultipartFile upload) throws IOException {
        if (upload.isEmpty() || upload.getSize() > MAX_UPLOAD) throw Problem.invalidField("file", "Choose a file up to 8 MB.");
        var filename = upload.getOriginalFilename();
        var name = filename == null ? null : filename.replaceAll("^.*[/\\\\]", "").replaceAll("\\p{Cntrl}", "");
        name = text("file", name, 240, true);
        byte[] content = upload.getBytes();
        var prefix = new String(content, 0, Math.min(content.length, 8), StandardCharsets.ISO_8859_1);
        var lower = name.toLowerCase(java.util.Locale.ROOT);
        String type;
        if (lower.endsWith(".pdf") && prefix.startsWith("%PDF-")) type = "application/pdf";
        else if (lower.endsWith(".png") && prefix.equals("\u0089PNG\r\n\u001a\n")) type = "image/png";
        else if ((lower.endsWith(".jpg") || lower.endsWith(".jpeg")) && prefix.startsWith("\u00ff\u00d8\u00ff")) type = "image/jpeg";
        else if (lower.endsWith(".txt") && validText(content)) type = "text/plain";
        else throw Problem.invalidField("file", "Choose a PDF, PNG, JPEG or text file whose name matches its contents.");
        return new File(name, type, content);
    }

    private static boolean validText(byte[] content) {
        for (byte value : content) if (value == 0) return false;
        try {
            StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(content));
            return true;
        } catch (java.nio.charset.CharacterCodingException e) {
            return false;
        }
    }

    private UUID insert(UUID matter, File file, String kind, String number, boolean shared) {
        return db.fetchSingle("""
                INSERT INTO law.document (company_id, matter_id, number, name, content_type, content, kind, shared, added_by)
                VALUES (platform.current_company(), ?::uuid, ?, ?, ?, ?, ?, ?, ?::uuid) RETURNING id
                """, matter, number, file.name(), file.contentType(), file.content(), kind, shared, Actor.current().userId()).get(0, UUID.class);
    }

    Link send(UUID matter, UUID letter) {
        var m = access.matter(matter, WORK, true);
        var row = db.fetchOptional("SELECT kind, accepted_at, revoked_at, access_key FROM law.document WHERE id = ?::uuid AND matter_id = ?::uuid FOR UPDATE", letter, matter)
                .orElseThrow(Problem::notFound);
        if (!"ENGAGEMENT".equals(row.get(0, String.class)) || row.get(1) != null || row.get(2) != null) throw Problem.conflict("Choose an engagement letter waiting for a signature.");
        var current = row.get(3, UUID.class);
        var key = current == null ? UUID.randomUUID() : current;
        var link = address("law-engagement", key);
        if (current != null) return link;
        mail(m, "Your engagement letter", "Please read and sign your engagement letter.", link);
        db.execute("UPDATE law.document SET revoked_at = now() WHERE matter_id = ?::uuid AND kind = 'ENGAGEMENT' AND accepted_at IS NULL AND access_key IS NOT NULL AND revoked_at IS NULL", matter);
        db.execute("UPDATE law.document SET access_key = ?::uuid, sent_at = now() WHERE id = ?::uuid", key, letter);
        history.add(MATTER, matter, "engagement letter sent");
        return link;
    }

    void share(UUID matter, UUID id, boolean shared) {
        access.matter(matter, WORK, true);
        if (db.execute("""
                UPDATE law.document SET shared = ? WHERE matter_id = ?::uuid AND id = ?::uuid
                  AND (kind IN ('LETTER', 'UPLOAD') OR kind = 'ENGAGEMENT' AND accepted_at IS NOT NULL)
                """, shared, matter, id) == 0) throw Problem.notFound();
        history.add(MATTER, matter, shared ? "document shared" : "document sharing stopped");
    }

    Link portal(UUID matter, String action) {
        var m = access.matter(matter, WORK, true);
        if ("disable".equals(action)) {
            db.execute("UPDATE law.matter SET client_key = NULL WHERE id = ?::uuid", matter);
            history.add(MATTER, matter, "client page disabled");
            return new Link(null);
        }
        if (!List.of("send", "rotate").contains(action)) throw Problem.notFound();
        if (!List.of("OPEN", "WAITING", "CLOSED").contains(m.get("state", String.class))) throw Problem.conflict("Open the matter before sharing the client page.");
        var key = m.get("client_key", UUID.class);
        if (key == null || "rotate".equals(action)) {
            key = UUID.randomUUID();
            db.execute("UPDATE law.matter SET client_key = ?::uuid WHERE id = ?::uuid", key, matter);
        }
        var link = address("law-client", key);
        mail(m, "Your law office page", "Use this link to see dates, shared documents and bills.", link);
        history.add(MATTER, matter, "client page sent");
        return link;
    }

    private Link address(String page, UUID key) { return new Link(web + "/" + page + "/" + Actor.current().requireCompany() + "/" + key); }
    private Record contact(Record matter) { return db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", matter.get("client_id")); }

    private void mail(Record matter, String subject, String message, Link link) {
        var email = contact(matter).get("email", String.class);
        if (email == null || email.isBlank()) throw Problem.invalidField("email", "Add an email address to the client first.");
        jobs.add(Email.KIND, new Email(email, subject, message + "\n\n" + link.url() + "\n\n" + companies.get().name()));
    }

    List<Map<String, Object>> list(UUID matter) {
        return db.fetch("""
                SELECT id, number, name, kind, shared, added_at AS "addedAt", sent_at AS "sentAt", revoked_at AS "revokedAt",
                       accepted_at AS "acceptedAt", accepted_by AS "acceptedBy", signature
                FROM law.document WHERE matter_id = ?::uuid ORDER BY added_at DESC, id LIMIT 300
                """, matter).map(Rows::plain);
    }

    File file(UUID matter, UUID id, boolean publicPage) {
        return db.fetchOptional("SELECT name, content_type, content FROM law.document WHERE id = ?::uuid AND matter_id = ?::uuid AND (? = false OR shared)", id, matter, publicPage)
                .map(r -> new File(r.get(0, String.class), r.get(1, String.class), r.get(2, byte[].class))).orElseThrow(Problem::notFound);
    }

    static ResponseEntity<byte[]> download(File f) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(f.name(), StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff").body(f.content());
    }
}
