package com.modulyard.fieldservice.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.util.HashMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this company sends people out. */
@Component
class Settings {

    /**
     * @param pageOpen the page where people ask for a visit; @param warrantyDays on our own work; @param aheadDays how early a plan makes its next visit; @param roundMinutes time is charged in steps of this
     * @param warehouseId for people without a van of their own; @param signature nothing is finished without the customer's signature; @param billDone the invoice is started as soon as a visit is done
     */
    record Values(boolean pageOpen, String note, String terms, int warrantyDays, int aheadDays, int roundMinutes, UUID warehouseId, boolean tellPlanned, boolean tellDayBefore, boolean tellWay, boolean texts, boolean signature, boolean billDone) {}

    static final Values USUAL = new Values(false, null, null, 90, 14, 15, null, true, true, true, false, false, false);

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT page_open, note, terms, warranty_days, ahead_days, round_minutes, warehouse_id, tell_planned, tell_day_before, tell_way, texts, signature, bill_done FROM fieldservice.settings");
        return r == null ? USUAL : new Values(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, UUID.class), r.get(7, Boolean.class), r.get(8, Boolean.class), r.get(9, Boolean.class), r.get(10, Boolean.class), r.get(11, Boolean.class), r.get(12, Boolean.class));
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.warrantyDays() < 0 || v.warrantyDays() > 3650) wrong.put("warrantyDays", "Use 0 to 3650.");
        if (v.aheadDays() < 0 || v.aheadDays() > 120) wrong.put("aheadDays", "Use 0 to 120.");
        if (v.roundMinutes() < 1 || v.roundMinutes() > 60) wrong.put("roundMinutes", "Use 1 to 60.");
        if (v.note() != null && v.note().length() > 5000) wrong.put("note", "Use at most 5000 characters.");
        if (v.terms() != null && v.terms().length() > 10_000) wrong.put("terms", "Use at most 10000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM fieldservice.settings");
        db.execute("INSERT INTO fieldservice.settings (company_id, page_open, note, terms, warranty_days, ahead_days, round_minutes, warehouse_id, tell_planned, tell_day_before, tell_way, texts, signature, bill_done) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?::uuid, ?, ?, ?, ?, ?, ?)",
                Actor.current().requireCompany(), v.pageOpen(), Visits.blank(v.note()), Visits.blank(v.terms()), v.warrantyDays(), v.aheadDays(), v.roundMinutes(), v.warehouseId(), v.tellPlanned(), v.tellDayBefore(), v.tellWay(), v.texts(), v.signature(), v.billDone());
    }
}
