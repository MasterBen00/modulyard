package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Ties documents to records of any module, by the name of their type. Being tied gives nobody access: not to the record, and not to the document. */
@Component
class RecordLinks {

    record Target(String type, UUID id) {}
    record Linked(UUID id, String type, String title, UUID record, String name) {}
    record Found(UUID id, String name, String kind, String state, String folder) {}
    private record Row(UUID id, String type, UUID record) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<RecordType> all;
    private final History history;
    private final Access access;
    private final TransactionTemplate transaction;
    private Map<String, RecordType> types;

    RecordLinks(DSLContext db, ObjectProvider<Records> records, ObjectProvider<RecordType> all, History history, Access access, TransactionTemplate transaction) {
        this.db = db;
        this.records = records;
        this.all = all;
        this.history = history;
        this.access = access;
        this.transaction = transaction;
    }

    /** Asked for late, as our own record types need this class. */
    synchronized Map<String, RecordType> types() {
        if (types == null) {
            types = new TreeMap<>();
            all.forEach(t -> { if (!t.key().startsWith("documents.")) types.put(t.key(), t); });
        }
        return types;
    }

    static String name(RecordType type, Rec record) {
        return record.labels().getOrDefault(type.nameField(), String.valueOf(record.get(type.nameField())));
    }

    /** The record itself, if the person may see it. */
    Rec mayPointAt(Target target) {
        if (target.id() == null || target.type() == null || !types().containsKey(target.type())) throw Problem.invalid("Choose a record from the list.");
        return records.getObject().get(target.type(), target.id());
    }

    void add(UUID document, Target target) {
        access.edit(DOCUMENT, document, Access.CHANGE);
        mayPointAt(target);
        if (db.execute("INSERT INTO documents.record_link (company_id, document_id, record_type, record_id, user_id) VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), document, target.type(), target.id(), Actor.current().userId()) == 0) return;
        // Not its name: whoever reads the history of the document may not be allowed to see the other record.
        history.add(DOCUMENT, document, "linked to: " + types().get(target.type()).title().toLowerCase(java.util.Locale.ROOT));
    }

    void remove(UUID document, UUID link) {
        access.edit(DOCUMENT, document, Access.CHANGE);
        if (db.execute("DELETE FROM documents.record_link WHERE id = ?::uuid AND document_id = ?::uuid", link, document) == 0) throw Problem.notFound();
        history.add(DOCUMENT, document, "link to a record removed");
    }

    /**
     * What a document is tied to. Records the person may not see are left out, without saying so.
     * Call it outside a transaction: each record is asked for on its own, as a "no" ends the transaction it is in.
     */
    List<Linked> of(UUID document) {
        var rows = transaction.execute(s -> {
            records.getObject().get(DOCUMENT, document);
            return db.resultQuery("SELECT id, record_type, record_id FROM documents.record_link WHERE document_id = ?::uuid ORDER BY id LIMIT 100", document).fetch(r -> new Row(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class)));
        });
        var found = new ArrayList<Linked>();
        for (var row : rows) {
            var type = types().get(row.type());
            // The module may have been taken out of the app.
            if (type == null || !Actor.current().can(type.key() + ".view")) continue;
            try {
                found.add(new Linked(row.id(), type.key(), type.title(), row.record(), name(type, records.getObject().get(type.key(), row.record()))));
            } catch (Problem hidden) {
                // Not for this person.
            }
        }
        return found;
    }

    /** The documents tied to a record. The database leaves out those the person may not open. */
    List<Found> to(Target target) {
        mayPointAt(target);
        if (!Actor.current().can(DOCUMENT + ".view")) return List.of();
        var ids = db.fetch("SELECT document_id FROM documents.record_link WHERE record_type = ? AND record_id = ?::uuid ORDER BY id DESC LIMIT 200", target.type(), target.id()).getValues(0, UUID.class);
        var limit = Limit.now();
        var values = new ArrayList<Object>(List.of((Object) ids.toArray(UUID[]::new)));
        values.addAll(limit.values());
        return db.resultQuery("SELECT t.id, t.name, t.kind, t.state, f.name FROM documents.document t LEFT JOIN documents.folder f ON f.id = t.folder_id WHERE t.id = ANY(?::uuid[]) AND t.archived_at IS NULL" + limit.sql() + " ORDER BY t.name, t.id", values.toArray())
                .fetch(r -> new Found(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class)));
    }
}
