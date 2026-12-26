package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** The files of documents: adding, new versions, older versions, and removing for good. */
@Component
class Contents {

    /** @param sameName add it as a new version when the folder already has a file with this name */
    record New(UUID folder, String name, UUID type, List<String> tags, String note, boolean sameName, RecordLinks.Target link) {}
    record Added(UUID id, int version) {}
    record Version(UUID id, UUID document, int number, String fileName, String kind, long size, String note, String person, OffsetDateTime at, String textState, String previewState) {}
    record Text(String state, String text) {}
    record Stored(UUID id, UUID document, String fileName, String kind, UUID file, UUID preview) {}

    private final DSLContext db;
    private final Keeping keeping;
    private final TransactionTemplate transaction;
    private final Records records;
    private final FileContents files;
    private final History history;
    private final Jobs jobs;
    private final Access access;
    private final RecordLinks links;
    private final com.modulyard.platform.ScannedText scanner;

    Contents(DSLContext db, TransactionTemplate transaction, Records records, FileContents files, History history, Jobs jobs, Access access, RecordLinks links, Keeping keeping, com.modulyard.platform.ScannedText scanner) {
        this.scanner = scanner;
        this.keeping = keeping;
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.files = files;
        this.history = history;
        this.jobs = jobs;
        this.access = access;
        this.links = links;
    }

    /** Keep the contents first and the row after it, so a row never points at nothing. */
    private <T> T keep(Kinds.Checked file, java.util.function.Function<UUID, T> save) {
        var company = Actor.current().requireCompany();
        var id = UUID.randomUUID();
        files.save(company, id, file.content(), Kinds.contentType(file.kind()));
        try {
            return transaction.execute(s -> save.apply(id));
        } catch (RuntimeException e) {
            files.delete(company, id);
            throw e;
        }
    }

    Added add(Kinds.Checked file, New wish) {
        Actor.current().require(DOCUMENT + ".create");
        // Checked before the contents are kept, and again when saving.
        var same = transaction.execute(s -> {
            if (wish.folder() == null) throw Problem.invalidField("folderId", "Choose a folder.");
            access.need(FOLDER, wish.folder(), Access.CHANGE);
            if (wish.link() != null) links.mayPointAt(wish.link());
            if (!wish.sameName() || !Actor.current().can(DOCUMENT + ".edit")) return null;
            var found = db.fetchOne("SELECT id FROM documents.document WHERE folder_id = ?::uuid AND lower(file_name) = lower(?) AND archived_at IS NULL AND state <> 'REVIEW' ORDER BY id LIMIT 1", wish.folder(), file.fileName());
            return found == null || !access.mayEdit(DOCUMENT, found.get(0, UUID.class)) ? null : found.get(0, UUID.class);
        });
        if (same != null) {
            var added = newVersion(same, file, wish.note());
            if (wish.link() != null) transaction.executeWithoutResult(s -> links.add(same, wish.link()));
            return added;
        }
        return keep(file, id -> {
            var values = new HashMap<String, Object>();
            var ending = file.fileName().lastIndexOf('.');
            var name = wish.name() == null || wish.name().isBlank() ? file.fileName().substring(0, ending) : wish.name();
            values.put("name", name.isBlank() ? file.fileName() : name);
            values.put("folderId", wish.folder());
            values.put("typeId", wish.type());
            values.put("tags", wish.tags());
            values.put("fileName", file.fileName());
            values.put("kind", file.kind());
            values.put("versionNumber", 1);
            var document = records.make(DOCUMENT, values);
            point(document, insert(document, 1, file, id, wish.note()));
            if (wish.link() != null) links.add(document, wish.link());
            return new Added(document, 1);
        });
    }

    Added newVersion(UUID document, Kinds.Checked file, String note) {
        transaction.executeWithoutResult(s -> changeable(document));
        return keep(file, id -> {
            changeable(document);
            int number = next(document);
            var version = insert(document, number, file, id, note);
            show(document, number, file.fileName(), file.kind(), version, "version " + number + " added");
            return new Added(document, number);
        });
    }

    /** The old contents become the newest version. Nothing in between is lost. Needs a transaction. */
    Added restore(UUID document, int number) {
        changeable(document);
        var old = db.fetchOne("SELECT id, file_name, kind FROM documents.version WHERE document_id = ?::uuid AND number = ?", document, number);
        if (old == null) throw Problem.notFound();
        int next = next(document);
        if (number == next - 1) throw Problem.invalid("This is the newest version already.");
        var version = db.fetchSingle("""
                INSERT INTO documents.version (company_id, document_id, number, file_name, kind, size, sha256, file_id, note, user_id, text_state, preview_state, preview_id)
                SELECT company_id, document_id, ?, file_name, kind, size, sha256, file_id, ?, ?::uuid, text_state, preview_state, preview_id FROM documents.version WHERE id = ?::uuid RETURNING id
                """, next, "Version " + number + " again", Actor.current().userId(), old.get(0)).get(0, UUID.class);
        db.execute("INSERT INTO documents.version_text (company_id, version_id, text) SELECT company_id, ?::uuid, text FROM documents.version_text WHERE version_id = ?::uuid", version, old.get(0));
        read(version);
        show(document, next, old.get(1, String.class), old.get(2, String.class), version, "version " + number + " restored");
        return new Added(document, next);
    }

    private void changeable(UUID document) {
        access.edit(DOCUMENT, document, Access.CHANGE);
        var record = records.lock(DOCUMENT, document);
        if (record.archived()) throw Problem.conflict("This document is in the recycle bin. Restore it first.");
        if (record.text("state").equals("REVIEW")) throw Problem.conflict("This document is being reviewed. Take it back first.");
    }

    private int next(UUID document) {
        return db.fetchSingle("SELECT max(number) + 1 FROM documents.version WHERE document_id = ?::uuid", document).get(0, Integer.class);
    }

    private UUID insert(UUID document, int number, Kinds.Checked file, UUID contents, String note) {
        if (note != null && note.length() > 2000) throw Problem.invalidField("note", "Use at most 2,000 characters.");
        var actor = Actor.current();
        var version = db.fetchSingle("""
                INSERT INTO documents.version (company_id, document_id, number, file_name, kind, size, sha256, file_id, note, user_id, text_state, preview_state)
                VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?::uuid, ?, ?::uuid, ?, ?) RETURNING id
                """, actor.requireCompany(), document, number, file.fileName(), file.kind(), (long) file.content().length, sha256(file.content()), contents, note == null || note.isBlank() ? null : note.strip(), actor.userId(),
                Kinds.hasText(file.kind()) || Kinds.SCANS.contains(file.kind()) && scanner.ready() ? "WAITING" : "NONE", Kinds.NEW_OFFICE.contains(file.kind()) ? "WAITING" : "NONE").get(0, UUID.class);
        db.execute("INSERT INTO documents.version_text (company_id, version_id) VALUES (?::uuid, ?::uuid)", actor.requireCompany(), version);
        read(version);
        return version;
    }

    /** Reading the text and drawing a preview take a while, so they are done in the background. */
    private void read(UUID version) {
        var row = db.fetchSingle("SELECT text_state, preview_state, kind FROM documents.version WHERE id = ?::uuid", version);
        if (row.get(0).equals("WAITING")) jobs.add(Kinds.SCANS.contains(row.get(2, String.class)) ? ReadScan.KIND : ReadText.KIND, new ReadText.Payload(version));
        if (row.get(1).equals("WAITING")) jobs.add(MakePreview.KIND, new MakePreview.Payload(version));
    }

    private void point(UUID document, UUID version) {
        db.execute("UPDATE documents.document SET version_id = ?::uuid WHERE id = ?::uuid", version, document);
    }

    /** A new file was not reviewed yet, whatever was decided about the one before. */
    private void show(UUID document, int number, String fileName, String kind, UUID version, String action) {
        point(document, version);
        records.set(DOCUMENT, document, Map.of("versionNumber", number, "fileName", fileName, "kind", kind, "state", "DRAFT"), action);
    }

    private static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // Reading. Each of these first opens the document as a record, so permissions and own, team or branch limits count as in lists.

    private static final String VERSION = """
            SELECT v.id, v.document_id, v.number, v.file_name, v.kind, v.size, v.note, u.name, v.created_at, v.text_state, v.preview_state
              FROM documents.version v LEFT JOIN platform.app_user u ON u.id = v.user_id WHERE v.document_id = ?::uuid ORDER BY v.number DESC""";

    List<Version> versions(UUID document) {
        records.get(DOCUMENT, document);
        return db.resultQuery(VERSION, document).fetch(r -> new Version(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, Integer.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Long.class),
                r.get(6, String.class), r.get(7, String.class), r.get(8, OffsetDateTime.class), r.get(9, String.class), r.get(10, String.class)));
    }

    Stored version(UUID version) {
        var found = db.resultQuery("SELECT id, document_id, file_name, kind, file_id, preview_id FROM documents.version WHERE id = ?::uuid", version)
                .fetchOne(r -> new Stored(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, UUID.class)));
        if (found == null) throw Problem.notFound();
        records.get(DOCUMENT, found.document());
        return found;
    }

    Text text(UUID version) {
        version(version);
        return db.fetchSingle("SELECT v.text_state, t.text FROM documents.version v JOIN documents.version_text t ON t.version_id = v.id WHERE v.id = ?::uuid", version).map(r -> new Text(r.get(0, String.class), r.get(1, String.class)));
    }

    InputStream open(UUID file) {
        return files.open(Actor.current().requireCompany(), file);
    }

    // The end

    /** Only from the recycle bin. The history keeps a line that it was there. Needs a transaction. */
    void deleteForGood(String type, UUID id) {
        if (type.equals(FOLDER)) deleteFolder(id);
        else deleteDocument(id);
    }

    private void deleteFolder(UUID folder) {
        Actor.current().require(FOLDER + ".archive");
        access.need(FOLDER, folder, Access.MANAGE);
        var record = records.lock(FOLDER, folder);
        if (!record.archived()) throw Problem.conflict("Archive this folder first.");
        access.asModule(() -> {
            if (db.fetchOne("SELECT 1 FROM documents.document WHERE folder_id = ?::uuid UNION ALL SELECT 1 FROM documents.folder WHERE parent_id = ?::uuid LIMIT 1", folder, folder) != null) throw Problem.invalid("There is still something from this folder in the recycle bin.");
            db.execute("DELETE FROM documents.access_rule WHERE folder_id = ?::uuid", folder);
            db.execute("DELETE FROM documents.folder WHERE id = ?::uuid", folder);
            history.add(FOLDER, folder, "deleted for good", Map.of("Name", new History.Change(record.text("name"), null)));
            return null;
        });
    }

    private void deleteDocument(UUID document) {
        Actor.current().require(DOCUMENT + ".archive");
        records.get(DOCUMENT, document);
        access.need(DOCUMENT, document, Access.MANAGE);
        Rec record = records.lock(DOCUMENT, document);
        if (!record.archived()) throw Problem.conflict("Archive this document first.");
        keeping.mayDelete(document);
        if (db.fetchOne("SELECT 1 FROM documents.signing WHERE document_id = ?::uuid AND state IN ('OUT', 'SIGNED') AND archived_at IS NULL LIMIT 1", document) != null) throw Problem.conflict("People signed this document, or are asked to. Archive the signature request first.");
        access.asModule(() -> {
            var kept = db.fetch("SELECT DISTINCT unnest(ARRAY[file_id, preview_id]) FROM documents.version WHERE document_id = ?::uuid UNION SELECT sealed_id FROM documents.signing WHERE document_id = ?::uuid", document, document).getValues(0, UUID.class).stream().filter(java.util.Objects::nonNull).toList();
            db.execute("DELETE FROM documents.link_visit WHERE link_id IN (SELECT id FROM documents.shared_link WHERE document_id = ?::uuid)", document);
            db.execute("DELETE FROM documents.version_text WHERE version_id IN (SELECT id FROM documents.version WHERE document_id = ?::uuid)", document);
            db.execute("DELETE FROM documents.signing WHERE document_id = ?::uuid", document);
            for (var table : List.of("shared_link", "record_link", "access_rule", "reminder", "version")) db.execute("DELETE FROM documents." + table + " WHERE document_id = ?::uuid", document);
            db.execute("DELETE FROM documents.document WHERE id = ?::uuid", document);
            history.add(DOCUMENT, document, "deleted for good", Map.of("Name", new History.Change(record.text("name"), null)));
            jobs.add(RemoveContents.KIND, new RemoveContents.Payload(Actor.current().companyId(), kept));
            return null;
        });
    }
}
