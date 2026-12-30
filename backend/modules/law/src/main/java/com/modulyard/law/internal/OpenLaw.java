package com.modulyard.law.internal;

import static com.modulyard.law.internal.Access.text;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/open/law/{company}")
class OpenLaw {
    record Client(String company, String number, String state, String currency, List<Map<String, Object>> dates, List<Map<String, Object>> documents, List<Map<String, Object>> bills) {}
    record Letter(String company, String number, String name, String text, OffsetDateTime acceptedAt, String acceptedBy, String signature) {}
    record Sign(String name, String signature, boolean agreed) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Throttle throttle;
    private final Documents documents;

    OpenLaw(DSLContext db, TransactionTemplate transaction, Company.Current companies, Throttle throttle, Documents documents) {
        this.db = db; this.transaction = transaction; this.companies = companies; this.throttle = throttle; this.documents = documents;
    }

    private <T> T work(UUID company, UUID key, boolean letter, HttpServletRequest request, Supplier<T> query) {
        throttle.use("law public page", request.getRemoteAddr(), 180);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'law' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                db.fetch("SELECT set_config(?, ?, true)", letter ? "modulyard.law_letter" : "modulyard.law_client", key.toString());
                return query.get();
            });
        }
    }

    private Record matter(UUID key, boolean lock) {
        return db.fetchOptional("SELECT id, number, state FROM law.matter WHERE client_key = ?::uuid AND archived_at IS NULL AND state IN ('OPEN', 'WAITING', 'CLOSED')" + (lock ? " FOR UPDATE" : ""), key)
                .orElseThrow(Problem::notFound);
    }

    @GetMapping("/client/{key}")
    ResponseEntity<Client> client(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return work(company, key, false, request, () -> {
            var m = matter(key, false);
            var id = m.get("id", UUID.class);
            var c = companies.get();
            var dates = db.fetch("""
                    SELECT kind, name, due_on AS "dueOn", at_time AS "atTime", court, place FROM law.diary
                    WHERE matter_id = ?::uuid AND state = 'OPEN' AND shared AND (NOT critical OR confirmed_at IS NOT NULL)
                    AND due_on >= ?::date ORDER BY due_on, at_time, id LIMIT 100
                    """, id, c.today()).map(Rows::plain);
            var files = db.fetch("SELECT id, name, number FROM law.document WHERE matter_id = ?::uuid AND shared ORDER BY added_at DESC, id LIMIT 100", id).map(Rows::plain);
            var bills = db.fetch(Bills.OPEN, id).map(Rows::plain).stream().map(r -> Access.values("number", r.get("number"), "dueOn", r.get("dueOn"), "amount", r.get("amount"))).toList();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Client(c.name(), m.get("number", String.class), m.get("state", String.class), c.currencyCode(), dates, files, bills));
        });
    }

    @GetMapping("/client/{key}/files/{file}")
    ResponseEntity<byte[]> download(@PathVariable UUID company, @PathVariable UUID key, @PathVariable UUID file, HttpServletRequest request) {
        return work(company, key, false, request, () -> Documents.download(documents.file(matter(key, false).get("id", UUID.class), file, true)));
    }

    @PostMapping("/client/{key}/files")
    ResponseEntity<Map<String, UUID>> upload(@PathVariable UUID company, @PathVariable UUID key, @RequestParam MultipartFile file, HttpServletRequest request) {
        throttle.use("law client upload", request.getRemoteAddr(), 12);
        return work(company, key, false, request, () -> {
            var m = matter(key, true);
            if ("CLOSED".equals(m.get("state", String.class))) throw Problem.conflict("This matter is closed. Contact the office if you need to send a file.");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("id", documents.uploadFromClient(m.get("id", UUID.class), file)));
        });
    }

    private Record letter(UUID key, boolean lock) {
        return db.fetchOptional("""
                SELECT id, number, name, content, accepted_at, accepted_by, signature
                FROM law.document WHERE access_key = ?::uuid AND kind = 'ENGAGEMENT' AND sent_at IS NOT NULL AND revoked_at IS NULL
                """ + (lock ? " FOR UPDATE" : ""), key).orElseThrow(Problem::notFound);
    }

    @GetMapping("/engagement/{key}")
    ResponseEntity<Letter> letter(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return work(company, key, true, request, () -> {
            var r = letter(key, false);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Letter(companies.get().name(), r.get("number", String.class),
                    r.get("name", String.class), new String(r.get("content", byte[].class), StandardCharsets.UTF_8), r.get("accepted_at", OffsetDateTime.class),
                    r.get("accepted_by", String.class), r.get("signature", String.class)));
        });
    }

    @PostMapping("/engagement/{key}")
    ResponseEntity<Void> accept(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Sign sign, HttpServletRequest request) {
        throttle.use("law engagement signature", request.getRemoteAddr(), 20);
        return work(company, key, true, request, () -> {
            var row = letter(key, true);
            if (row.get("accepted_at") != null) throw Problem.conflict("This letter has already been signed.");
            var name = text("name", sign.name(), 200, true);
            var signature = text("signature", sign.signature(), 200, true);
            if (!sign.agreed()) throw Problem.invalidField("agreed", "Confirm that you agree to the letter.");
            db.execute("UPDATE law.document SET accepted_at = now(), accepted_by = ?, signature = ? WHERE id = ?::uuid", name, signature, row.get("id"));
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        });
    }
}
