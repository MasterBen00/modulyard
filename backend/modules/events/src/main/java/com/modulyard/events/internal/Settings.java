package com.modulyard.events.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.util.HashMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this company sells its tickets. */
@Component
class Settings {

    /** @param howToPay for people who pay later, such as the bank account; @param holdMinutes how long places are kept while somebody pays; @param offerHours how long somebody from the waiting list may think; @param walkInId the contact for people who buy at the door without a name */
    record Values(boolean pageOpen, String note, String howToPay, int holdMinutes, int offerHours, boolean remind, boolean thanks, UUID walkInId) {}

    static final Values USUAL = new Values(false, null, null, 15, 24, true, true, null);

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT page_open, note, how_to_pay, hold_minutes, offer_hours, remind, thanks, walk_in_id FROM events.settings");
        return r == null ? USUAL : new Values(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, UUID.class));
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.holdMinutes() < 5 || v.holdMinutes() > 120) wrong.put("holdMinutes", "Use 5 to 120.");
        if (v.offerHours() < 1 || v.offerHours() > 168) wrong.put("offerHours", "Use 1 to 168.");
        if (v.note() != null && v.note().length() > 4000) wrong.put("note", "Use at most 4000 characters.");
        if (v.howToPay() != null && v.howToPay().length() > 2000) wrong.put("howToPay", "Use at most 2000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM events.settings");
        db.execute("INSERT INTO events.settings (company_id, page_open, note, how_to_pay, hold_minutes, offer_hours, remind, thanks, walk_in_id) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?::uuid)",
                Actor.current().requireCompany(), v.pageOpen(), Seats.blank(v.note()), Seats.blank(v.howToPay()), v.holdMinutes(), v.offerHours(), v.remind(), v.thanks(), v.walkInId());
    }
}
