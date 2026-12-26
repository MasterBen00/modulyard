package com.modulyard.documents.internal;

import com.modulyard.documents.Documents;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Tells owners before a document expires, and once more when it has. A new date starts afresh. */
@Component
class Expiry implements Daily {

    private final DSLContext db;
    private final Notifications notifications;
    private final Company.Current companies;

    Expiry(DSLContext db, Notifications notifications, Company.Current companies) {
        this.db = db;
        this.notifications = notifications;
        this.companies = companies;
    }

    @Override
    public void run(LocalDate today) {
        var company = companies.get();
        db.fetch("""
                WITH due AS (
                    SELECT d.id, d.company_id, d.expires_on, CASE WHEN d.expires_on < ?::date THEN 'EXPIRED' ELSE 'SOON' END AS kind FROM documents.document d LEFT JOIN documents.type t ON t.id = d.type_id
                     WHERE d.archived_at IS NULL AND d.expires_on <= ?::date + 365 AND d.expires_on <= ?::date + coalesce(d.remind_days, t.remind_days, 30)),
                told AS (INSERT INTO documents.reminder (company_id, document_id, expires_on, kind) SELECT company_id, id, expires_on, kind FROM due ON CONFLICT DO NOTHING RETURNING document_id, expires_on, kind)
                SELECT d.id, d.name, d.owner_id, told.expires_on, told.kind FROM told JOIN documents.document d ON d.id = told.document_id WHERE d.owner_id IS NOT NULL ORDER BY d.id
                """, today, today, today).forEach(r -> notifications.remind(Notifications.Kind.REMINDER, List.of(r.get(2, UUID.class)),
                        r.get(1) + (r.get(4).equals("EXPIRED") ? " expired on " : " expires on ") + company.date(r.get(3, LocalDate.class)), Documents.DOCUMENT, r.get(0, UUID.class)));
    }
}
