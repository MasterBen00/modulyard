package com.modulyard.property.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How bills are made. Without a saved row the usual values count. */
@Component
class Settings {

    /** @param dueDays to pay after the first day of the period; @param daysAhead how early a period is charged; @param automatic make and post invoices each morning; @param emailBills tell the payer */
    record Values(int dueDays, int daysAhead, boolean automatic, boolean emailBills) {}

    private final DSLContext db;

    Settings(DSLContext db) {
        this.db = db;
    }

    Values get() {
        var row = db.fetchOne("SELECT due_days, days_ahead, automatic, email_bills FROM property.settings");
        return row == null ? new Values(7, 7, false, true) : new Values(row.get(0, Integer.class), row.get(1, Integer.class), row.get(2, Boolean.class), row.get(3, Boolean.class));
    }

    void save(Values v) {
        if (v.dueDays() < 0 || v.dueDays() > 365) throw Problem.invalidField("dueDays", "Enter 0 to 365 days.");
        if (v.daysAhead() < 0 || v.daysAhead() > 60) throw Problem.invalidField("daysAhead", "Enter 0 to 60 days.");
        db.execute("""
                INSERT INTO property.settings (company_id, due_days, days_ahead, automatic, email_bills) VALUES (?::uuid, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET due_days = excluded.due_days, days_ahead = excluded.days_ahead, automatic = excluded.automatic, email_bills = excluded.email_bills""",
                Actor.current().requireCompany(), v.dueDays(), v.daysAhead(), v.automatic(), v.emailBills());
    }
}
