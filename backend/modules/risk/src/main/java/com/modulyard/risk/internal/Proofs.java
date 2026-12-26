package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Files that prove something was done. The file, its day and its person stay as they were: proof is only ever added. */
@Component
class Proofs {

    static final List<String> TYPES = List.of(REQUIREMENT, LICENCE, TASK, INSPECTION, INCIDENT, ACTION, RISK, CONTROL, AUDIT, FINDING);
    private static final Map<String, String> KINDS = Map.of("pdf", "application/pdf", "png", "image/png", "jpg", "image/jpeg", "jpeg", "image/jpeg", "webp", "image/webp",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    /** A file that was checked, with the id it is going to have. */
    record File(UUID id, String name, String type, byte[] content) {}
    record View(UUID id, UUID answerId, String name, String type, long size, String sha256, String note, String person, OffsetDateTime at, OffsetDateTime takenAt) {}
    record Stored(UUID id, String name, String type) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final FileContents files;
    private final History history;

    Proofs(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, FileContents files, History history) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.files = files;
        this.history = history;
    }

    static File file(UUID id, String given, byte[] content) {
        var name = String.valueOf(given).replaceAll("^.*[/\\\\]", "").replaceAll("\\p{Cntrl}", "").strip();
        var ending = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        var type = KINDS.get(ending);
        if (type == null || name.length() > 255) throw Problem.invalidField("file", "Use a PDF, a picture, or a Word or Excel file.");
        if (content.length == 0) throw Problem.invalidField("file", "This file is empty.");
        var start = new String(content, 0, Math.min(12, content.length), StandardCharsets.ISO_8859_1);
        boolean right = switch (ending) {
            case "pdf" -> start.startsWith("%PDF-");
            case "png" -> start.startsWith("\u0089PNG");
            case "webp" -> start.startsWith("RIFF") && start.endsWith("WEBP");
            case "docx", "xlsx" -> start.startsWith("PK");
            default -> start.startsWith("\u00ff\u00d8\u00ff");
        };
        if (!right) throw Problem.invalidField("file", "The contents do not match the file name ending ." + ending + ".");
        return new File(id, name, type, content);
    }

    /** Stores the contents first, and removes them again when the rest is refused. Not inside a transaction. */
    void keep(File file, Consumer<File> save) {
        var company = Actor.current().requireCompany();
        files.save(company, file.id(), file.content(), file.type());
        boolean saved = false;
        try {
            transaction.executeWithoutResult(t -> save.accept(file));
            saved = true;
        } finally {
            if (!saved) files.delete(company, file.id());
        }
    }

    /** @param takenAt when the phone made the picture, or null */
    void add(File file, String type, UUID record, UUID answer, String note, OffsetDateTime takenAt) {
        var now = OffsetDateTime.now();
        db.execute("""
                INSERT INTO risk.proof (id, company_id, record_type, record_id, answer_id, name, type, size, sha256, note, added_by, taken_at)
                VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?::uuid, ?::timestamptz)""", file.id(), Actor.current().requireCompany(), type, record, answer, file.name(), file.type(), (long) file.content().length,
                sha256(file.content()), note == null || note.isBlank() ? null : note.strip(), me(), takenAt == null || takenAt.isAfter(now) ? now : takenAt);
        history.add(type, record, "proof added", Map.of("File", new History.Change(null, file.name())));
    }

    boolean has(String type, UUID record) { return db.fetchOne("SELECT 1 FROM risk.proof WHERE record_type = ? AND record_id = ?::uuid LIMIT 1", type, record) != null; }

    List<View> of(String type, UUID record) {
        return db.resultQuery("SELECT p.id, p.answer_id, p.name, p.type, p.size, p.sha256, p.note, u.name, p.added_at, p.taken_at FROM risk.proof p JOIN platform.app_user u ON u.id = p.added_by WHERE p.record_type = ? AND p.record_id = ?::uuid ORDER BY p.added_at DESC, p.id DESC", type, record)
                .fetch(r -> new View(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Long.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, OffsetDateTime.class), r.get(9, OffsetDateTime.class)));
    }

    /** Whoever may see the record may see its proof. */
    Stored find(UUID id) {
        var row = db.fetchOne("SELECT record_type, record_id, name, type FROM risk.proof WHERE id = ?::uuid", id);
        if (row == null) throw Problem.notFound();
        records.getObject().get(row.get(0, String.class), row.get(1, UUID.class));
        return new Stored(id, row.get(2, String.class), row.get(3, String.class));
    }

    /** Proof and confirmations name a person, so a program with a key cannot give them. */
    static UUID me() {
        var me = Actor.current().userId();
        if (me == null) throw Problem.notAllowed("Only a person who is signed in can do this.");
        return me;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static void type(String type) { if (!TYPES.contains(type)) throw Problem.notFound(); }

}
