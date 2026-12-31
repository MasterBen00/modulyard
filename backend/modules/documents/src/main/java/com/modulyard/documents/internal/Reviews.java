package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.ApprovalDecided;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.History;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Review and approval. The company's approval rules say who is asked. Without a rule, anybody whose role may approve documents
 * and who can open this one decides, but never the person who sent it.
 */
@Component
class Reviews {

    record Decision(boolean approved, String note) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Approvals approvals;
    private final Access access;
    private final History history;
    private final Notifications notifications;
    private final TransactionTemplate transaction;

    Reviews(DSLContext db, ObjectProvider<Records> records, Approvals approvals, Access access, History history, Notifications notifications, TransactionTemplate transaction) {
        this.db = db;
        this.records = records;
        this.approvals = approvals;
        this.access = access;
        this.history = history;
        this.notifications = notifications;
        this.transaction = transaction;
    }

    Optional<String> locked(Rec document) {
        if (document.text("state").equals("REVIEW")) return Optional.of("This document is being reviewed, so it stays as it is until then.");
        return access.locked(DOCUMENT, document);
    }

    boolean maySend(Rec document) {
        return List.of("DRAFT", "CHANGES").contains(document.text("state")) && access.mayEdit(DOCUMENT, document.id());
    }

    boolean mayTakeBack(Rec document) {
        return document.text("state").equals("REVIEW") && access.mayEdit(DOCUMENT, document.id());
    }

    void send(Rec document) {
        access.edit(DOCUMENT, document.id(), Access.CHANGE);
        access.asModule(() -> {
            records.getObject().set(DOCUMENT, document.id(), Map.of("state", "REVIEW"), "sent for review");
            db.execute("UPDATE documents.document SET sent_by = ?::uuid WHERE id = ?::uuid", Actor.current().userId(), document.id());
            boolean nobody = approvals.ask(DOCUMENT, document.id(), "Document " + document.text("name") + ", version " + document.get("versionNumber"), new Approvals.Facts(null, null, null, null));
            // Somebody has to know about it. Whoever looks after the folder can decide or ask the right person.
            if (nobody) notifications.send(Notifications.Kind.ALERT, db.fetch("SELECT owner_id FROM documents.folder WHERE id = ?::uuid AND owner_id IS NOT NULL", document.link("folderId")).getValues(0, UUID.class), "Waits for review: " + document.text("name"), DOCUMENT, document.id());
            return null;
        });
    }

    void takeBack(Rec document) {
        access.edit(DOCUMENT, document.id(), Access.CHANGE);
        approvals.drop(DOCUMENT, document.id());
        finish(document.id(), "DRAFT", "taken back from review", null);
    }

    /** For documents that no approval rule is about. */
    boolean mayDecide(Rec document) {
        if (!document.text("state").equals("REVIEW") || document.archived() || !Actor.current().can(APPROVE)) return false;
        return transaction.execute(s -> db.fetchOne("""
                SELECT 1 FROM documents.document d WHERE d.id = ?::uuid AND (d.sent_by IS DISTINCT FROM platform.acting_user())
                   AND NOT EXISTS (SELECT 1 FROM platform.approval a WHERE a.record_type = 'documents.document' AND a.record_id = d.id AND a.state = 'WAITING') LIMIT 1""", document.id())) != null;
    }

    private static final String APPROVE = DocumentTypes.APPROVE;

    void decide(UUID id, Decision decision) {
        Actor.current().require(APPROVE);
        records.getObject().get(DOCUMENT, id);
        // Whoever decides may be allowed to open the document only, and then the database gives no lock.
        var document = access.asModule(() -> records.getObject().lock(DOCUMENT, id));
        if (!document.text("state").equals("REVIEW")) throw Problem.conflict("This document is not in review.");
        if (!mayDecide(document)) throw Problem.notAllowed("Somebody else has to decide about this.");
        if (!decision.approved() && (decision.note() == null || decision.note().isBlank())) throw Problem.invalidField("note", "Say why, so the other person knows what to change.");
        if (decision.note() != null && decision.note().length() > 2000) throw Problem.invalidField("note", "Use at most 2,000 characters.");
        var note = decision.note() == null || decision.note().isBlank() ? null : decision.note().strip();
        var sender = db.fetchSingle("SELECT sent_by FROM documents.document WHERE id = ?::uuid", id).get(0, UUID.class);
        finish(id, decision.approved() ? "APPROVED" : "CHANGES", decision.approved() ? "approved" : "changes asked for", note);
        if (sender != null) notifications.send(Notifications.Kind.ALERT, List.of(sender), (decision.approved() ? "Approved: " : "Changes asked for: ") + document.text("name") + (note == null ? "" : ". " + note), DOCUMENT, id);
    }

    @EventListener
    void decided(ApprovalDecided decided) {
        if (!decided.type().equals(DOCUMENT)) return;
        // Whoever decided could open the document only while being asked.
        boolean waiting = access.asModule(() -> records.getObject().lock(DOCUMENT, decided.id()).text("state").equals("REVIEW"));
        if (waiting) finish(decided.id(), decided.approved() ? "APPROVED" : "CHANGES", decided.approved() ? "approved" : "changes asked for", decided.note());
    }

    private void finish(UUID id, String state, String action, String note) {
        access.asModule(() -> {
            records.getObject().set(DOCUMENT, id, Map.of("state", state), action);
            if (note != null && !note.isBlank()) history.add(DOCUMENT, id, "note on the review", Map.of("Note", new History.Change(null, note.strip())));
            return null;
        });
    }
}
