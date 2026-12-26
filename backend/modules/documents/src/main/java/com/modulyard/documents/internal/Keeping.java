package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.History;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** How long documents have to be kept, what happens after that, and holds, which stop both. */
@Component
class Keeping implements Daily {

    static final String HOLD = "documents.holds.manage";
    /** In one morning. The rest follows on the next days. */
    private static final int MOST = 500;
    /** The time counts from the day it was added, or from the day it expires when that is later. */
    private static final String UNTIL = "(greatest(d.created_at::date, d.expires_on) + make_interval(months => t.keep_months))::date";

    record View(LocalDate until, String after, String heldBecause, String heldBy, OffsetDateTime heldAt, boolean mayHold) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final History history;
    private final Notifications notifications;

    Keeping(DSLContext db, ObjectProvider<Records> records, Company.Current companies, History history, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.history = history;
        this.notifications = notifications;
    }

    View view(UUID document) {
        records.getObject().get(DOCUMENT, document);
        return db.resultQuery("SELECT CASE WHEN t.keep_months IS NOT NULL THEN " + UNTIL + " END, t.after_keeping, d.held_because, u.name, d.held_at FROM documents.document d LEFT JOIN documents.type t ON t.id = d.type_id LEFT JOIN platform.app_user u ON u.id = d.held_by WHERE d.id = ?::uuid", document)
                .fetchOne(r -> new View(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), Actor.current().can(HOLD)));
    }

    /** @param reason empty to end the hold */
    void hold(UUID document, String reason) {
        Actor.current().require(HOLD);
        records.getObject().lock(DOCUMENT, document);
        boolean on = reason != null && !reason.isBlank();
        if (on && reason.length() > 500) throw Problem.invalidField("reason", "Use at most 500 characters.");
        if (on) db.execute("UPDATE documents.document SET held_because = ?, held_by = ?::uuid, held_at = now() WHERE id = ?::uuid", reason.strip(), Actor.current().userId(), document);
        else if (db.execute("UPDATE documents.document SET held_because = NULL, held_by = NULL, held_at = NULL WHERE id = ?::uuid AND held_by IS NOT NULL", document) == 0) throw Problem.conflict("This document is not on hold.");
        history.add(DOCUMENT, document, on ? "put on hold: " + reason.strip() : "ended the hold");
    }

    /** Moving something to the bin is only stopped by a hold: it can still be brought back. */
    void mayBin(UUID document) {
        var held = db.fetchOne("SELECT held_because FROM documents.document WHERE id = ?::uuid AND held_by IS NOT NULL", document);
        if (held != null) throw Problem.conflict("This document is on hold: " + held.get(0, String.class));
    }

    void mayDelete(UUID document) {
        mayBin(document);
        var until = db.fetchOne("SELECT " + UNTIL + ", t.name FROM documents.document d JOIN documents.type t ON t.id = d.type_id WHERE d.id = ?::uuid AND t.keep_months IS NOT NULL", document);
        if (until != null && until.get(0, LocalDate.class).isAfter(companies.get().today())) throw Problem.conflict("Documents of the type “" + until.get(1) + "” are kept. This one can be deleted from " + companies.get().date(until.get(0, LocalDate.class)) + ".");
    }

    @Override
    public void run(LocalDate today) {
        for (var r : db.fetch("SELECT d.id, d.name, d.owner_id, t.after_keeping, " + UNTIL + " FROM documents.document d JOIN documents.type t ON t.id = d.type_id WHERE d.archived_at IS NULL AND d.held_by IS NULL AND d.state <> 'REVIEW' AND t.keep_months IS NOT NULL AND t.after_keeping <> 'STAY' AND " + UNTIL + """
                 <= ?::date AND (t.after_keeping = 'BIN' OR NOT EXISTS (SELECT 1 FROM documents.reminder m WHERE m.document_id = d.id AND m.kind = 'KEPT')) ORDER BY d.id LIMIT ?""", today, MOST)) {
            var id = r.get(0, UUID.class);
            if (r.get(3).equals("BIN")) {
                records.getObject().archive(DOCUMENT, id, true);
                history.add(DOCUMENT, id, "kept long enough, so moved to the recycle bin");
            } else {
                db.execute("INSERT INTO documents.reminder (company_id, document_id, expires_on, kind) VALUES (platform.current_company(), ?::uuid, ?::date, 'KEPT') ON CONFLICT DO NOTHING", id, r.get(4, LocalDate.class));
                if (r.get(2) != null) notifications.remind(Notifications.Kind.REMINDER, List.of(r.get(2, UUID.class)), r.get(1) + " was kept long enough. Is it still needed?", DOCUMENT, id);
            }
        }
    }
}
