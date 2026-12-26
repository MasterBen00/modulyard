package com.modulyard.rental.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Rules for new contracts. Without a saved row the usual values count. */
@Component
class Settings {

    /** @param terms printed on each contract; @param early RECALCULATE or KEEP the price when something comes back early; @param quoteDays how long a quote counts; @param opens the usual time of day; @param online the page for customers is on */
    record Values(String terms, String early, int quoteDays, String opens, boolean online, String onlineNote) {}

    private final DSLContext db;

    Settings(DSLContext db) {
        this.db = db;
    }

    Values get() {
        var row = db.fetchOne("SELECT terms, early, quote_days, opens, online, online_note FROM rental.settings");
        return row == null ? new Values(null, "RECALCULATE", 7, "09:00", false, null) : new Values(row.get(0, String.class), row.get(1, String.class), row.get(2, Integer.class), row.get(3, String.class), row.get(4, Boolean.class), row.get(5, String.class));
    }

    void save(Values v) {
        if (v.terms() != null && v.terms().length() > 50_000) throw Problem.invalidField("terms", "Use at most 50,000 characters.");
        if (!"KEEP".equals(v.early()) && !"RECALCULATE".equals(v.early())) throw Problem.invalidField("early", "Choose one.");
        if (v.quoteDays() < 1 || v.quoteDays() > 365) throw Problem.invalidField("quoteDays", "Enter 1 to 365 days.");
        if (!Terms.clock(v.opens())) throw Problem.invalidField("opens", "Enter a time such as 09:00.");
        if (v.onlineNote() != null && v.onlineNote().length() > 2000) throw Problem.invalidField("onlineNote", "Use at most 2,000 characters.");
        db.execute("""
                INSERT INTO rental.settings (company_id, terms, early, quote_days, opens, online, online_note) VALUES (?::uuid, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET terms = excluded.terms, early = excluded.early, quote_days = excluded.quote_days, opens = excluded.opens, online = excluded.online, online_note = excluded.online_note""",
                Actor.current().requireCompany(), v.terms() == null || v.terms().isBlank() ? null : v.terms().strip(), v.early(), v.quoteDays(), v.opens(), v.online(), v.onlineNote() == null || v.onlineNote().isBlank() ? null : v.onlineNote().strip());
    }
}
