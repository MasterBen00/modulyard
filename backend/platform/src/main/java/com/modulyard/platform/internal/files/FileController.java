package com.modulyard.platform.internal.files;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.PlanRoom;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.internal.transfer.ImportCheck;
import com.modulyard.platform.records.RecordScope;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Files attached to a record. Whoever may see the record may see its files. */
@RestController
class FileController implements com.modulyard.platform.records.RecordFiles {

    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry("pdf", "application/pdf"), Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"), Map.entry("gif", "image/gif"), Map.entry("webp", "image/webp"),
            Map.entry("txt", "text/plain"), Map.entry("csv", "text/csv"), Map.entry("doc", "application/msword"), Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"), Map.entry("zip", "application/zip"));
    private static final Set<String> PREVIEW = Set.of("application/pdf", "image/png", "image/jpeg", "image/gif", "image/webp");

    record View(UUID id, String name, String contentType, long size, String person, OffsetDateTime at, boolean preview) {}
    private record Stored(UUID id, String type, UUID recordId, String name, String contentType) {}

    private final DSLContext db;
    private final PlanRoom room;
    private final TransactionTemplate transaction;
    private final Records records;
    private final FileStore store;
    private final History history;
    private final Jobs jobs;

    FileController(PlanRoom room, DSLContext db, TransactionTemplate transaction, Records records, FileStore store, History history, Jobs jobs) {
        this.db = db;
        this.room = room;
        this.transaction = transaction;
        this.records = records;
        this.store = store;
        this.history = history;
        this.jobs = jobs;
    }

    @GetMapping("/api/files/of/{type}/{id}")
    List<View> list(@PathVariable String type, @PathVariable UUID id) {
        return transaction.execute(s -> {
            records.get(type, id);
            return db.resultQuery("""
                    SELECT f.id, f.name, f.content_type, f.size, u.name, f.created_at FROM platform.stored_file f LEFT JOIN platform.app_user u ON u.id = f.user_id
                     WHERE f.record_type = ? AND f.record_id = ?::uuid ORDER BY f.id DESC
                    """, type, id).fetch(r -> new View(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Long.class),
                            r.get(4, String.class), r.get(5, OffsetDateTime.class), PREVIEW.contains(r.get(2, String.class))));
        });
    }

    record Pictured(List<UUID> ids) {}

    /** The newest picture of each of these records, for lists and tiles. */
    @PostMapping("/api/files/pictures/{type}")
    Map<UUID, UUID> pictures(@PathVariable String type, @RequestBody Pictured of) {
        if (of.ids() == null || of.ids().size() > 2000) throw Problem.invalid("Ask for at most 2000.");
        if (of.ids().isEmpty()) return Map.of();
        var scope = Actor.current().require(type + ".view");
        return transaction.execute(s -> {
            var found = db.resultQuery("SELECT DISTINCT ON (record_id) record_id, id FROM platform.stored_file WHERE record_type = ? AND record_id = ANY(?::uuid[]) AND content_type IN ('image/png', 'image/jpeg', 'image/webp', 'image/gif') ORDER BY record_id, id DESC", type, of.ids().toArray(UUID[]::new))
                    .fetchMap(r -> r.get(0, UUID.class), r -> r.get(1, UUID.class));
            if (found.isEmpty()) return found;
            // Someone who sees only some records gets only their pictures.
            if (scope != Scope.ALL) found.keySet().removeIf(id -> {
                try {
                    records.get(type, id);
                    return false;
                } catch (Problem e) {
                    return true;
                }
            });
            return found;
        });
    }

    @PostMapping("/api/files/of/{type}/{id}")
    Map<String, UUID> add(@PathVariable String type, @PathVariable UUID id, @RequestParam MultipartFile file) throws Exception {
        return Map.of("id", transaction.execute(s -> {
            requireEdit(type, id);
            records.get(type, id);
            return kept(type, id, String.valueOf(file.getOriginalFilename()), bytes(file));
        }));
    }

    private static byte[] bytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Override
    public UUID add(String type, UUID record, String name, byte[] content) { return kept(type, record, name, content); }

    private UUID kept(String type, UUID id, String written, byte[] content) {
        var actor = Actor.current();
        var name = written.replaceAll("^.*[/\\\\]", "").replaceAll("\\p{Cntrl}", "").strip();
        var ending = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        var contentType = TYPES.get(ending);
        if (contentType == null || name.length() > 255) throw Problem.invalidField("file", "This kind of file is not accepted.");
        if (content.length == 0) throw Problem.invalidField("file", "This file is empty.");
        if (!looksRight(ending, content)) throw Problem.invalidField("file", "The contents do not match the file name ending ." + ending + ".");
        room.oneFileMore(content.length);
        var fileId = db.fetchSingle("SELECT uuidv7()").get(0, UUID.class);
        if (!ImportCheck.active()) TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) { if (status != STATUS_COMMITTED) store.delete(actor.companyId(), fileId); }
        });
        store.save(actor.companyId(), fileId, content, contentType);
        db.execute("""
                INSERT INTO platform.stored_file (id, company_id, record_type, record_id, name, content_type, size, sha256, user_id)
                VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?, ?, ?, ?, ?::uuid)
                """, fileId, actor.companyId(), type, id, name, contentType, (long) content.length, sha256(content), actor.userId());
        history.add(type, id, "file added", Map.of("File", new History.Change(null, name)));
        return fileId;
    }

    private static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Checks the first bytes, so a program cannot pretend to be a picture. */
    private static boolean looksRight(String ending, byte[] c) {
        return switch (ending) {
            case "pdf" -> starts(c, "%PDF-");
            case "png" -> starts(c, "\u0089PNG");
            case "jpg", "jpeg" -> starts(c, "\u00ff\u00d8\u00ff");
            case "gif" -> starts(c, "GIF8");
            case "webp" -> starts(c, "RIFF") && c.length > 12 && new String(c, 8, 4, StandardCharsets.ISO_8859_1).equals("WEBP");
            case "docx", "xlsx", "pptx", "zip" -> starts(c, "PK");
            case "doc", "xls" -> starts(c, "\u00d0\u00cf\u0011\u00e0");
            default -> {
                for (int i = 0; i < Math.min(c.length, 8000); i++) if (c[i] == 0) yield false;
                yield true;
            }
        };
    }

    private static boolean starts(byte[] content, String prefix) {
        var wanted = prefix.getBytes(StandardCharsets.ISO_8859_1);
        return content.length >= wanted.length && java.util.Arrays.equals(content, 0, wanted.length, wanted, 0, wanted.length);
    }

    private Stored find(UUID id) {
        var file = db.resultQuery("SELECT id, record_type, record_id, name, content_type FROM platform.stored_file WHERE id = ?::uuid", id)
                .fetchOne(r -> new Stored(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class)));
        if (file == null) throw Problem.notFound();
        records.get(file.type(), file.recordId());
        return file;
    }

    private void requireEdit(String type, UUID id) {
        var actor = Actor.current();
        var scope = actor.require(type + ".edit");
        if (scope == Scope.ALL) return;
        var owner = RecordScope.forOwner("t", scope, actor.userId());
        var parameters = new ArrayList<Object>();
        parameters.add(id);
        parameters.addAll(owner.parameters());
        var source = records.type(type).source();
        if (db.fetchOne("SELECT 1 FROM " + source + " t WHERE t.id = ?::uuid" + owner.sql() + " LIMIT 1", parameters.toArray()) == null) throw Problem.notFound();
    }

    @GetMapping("/api/files/{id}")
    ResponseEntity<InputStreamResource> open(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean preview) throws IOException {
        var file = transaction.execute(s -> find(id));
        boolean inline = preview && PREVIEW.contains(file.contentType());
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                        .filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; frame-ancestors 'self'")
                .header("X-Frame-Options", "SAMEORIGIN")
                .body(new InputStreamResource(store.open(Actor.current().companyId(), id)));
    }

    @DeleteMapping("/api/files/{id}")
    void remove(@PathVariable UUID id) {
        transaction.executeWithoutResult(s -> {
            var file = find(id);
            requireEdit(file.type(), file.recordId());
            db.execute("DELETE FROM platform.stored_file WHERE id = ?::uuid", id);
            history.add(file.type(), file.recordId(), "file removed", Map.of("File", new History.Change(file.name(), null)));
            jobs.add(FileCleanup.KIND, new FileCleanup.Payload(Actor.current().companyId(), id));
        });
    }
}
