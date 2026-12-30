package com.modulyard.repairs.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this repair shop works. */
@Component
class Settings {

    /**
     * @param pageOpen the page with prices, where people ask for a repair; @param trackOpen people find their repair with its number; @param terms printed and shown before somebody agrees; @param warrantyDays on our own work
     * @param checkFee what looking at it costs when the customer says no, with tax; @param quoteDays how long a price is good; @param remindDays between two reminders to collect; @param payFirst nothing is given back before it is paid; @param warehouseId where parts come from, or null for the usual one
     */
    record Values(boolean pageOpen, String note, boolean trackOpen, String terms, int warrantyDays, BigDecimal checkFee, UUID checkTaxId, int quoteDays, int remindDays, boolean tellSteps, boolean remindMail, boolean serviceMail, boolean payFirst, UUID warehouseId, String distanceUnit, boolean texts) {}

    static final Values USUAL = new Values(false, null, true, null, 90, null, null, 14, 7, true, false, false, false, null, "KM", false);

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT page_open, note, track_open, terms, warranty_days, check_fee, check_tax_id, quote_days, remind_days, tell_steps, remind_mail, service_mail, pay_first, warehouse_id, distance_unit, texts FROM repairs.settings");
        if (r == null) return USUAL;
        return new Values(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, BigDecimal.class), r.get(6, UUID.class), r.get(7, Integer.class), r.get(8, Integer.class), r.get(9, Boolean.class), r.get(10, Boolean.class), r.get(11, Boolean.class),
                r.get(12, Boolean.class), r.get(13, UUID.class), r.get(14, String.class), r.get(15, Boolean.class));
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.warrantyDays() < 0 || v.warrantyDays() > 3650) wrong.put("warrantyDays", "Use 0 to 3650.");
        if (v.checkFee() != null && v.checkFee().signum() < 0) wrong.put("checkFee", "Use 0 or more.");
        if (v.quoteDays() < 1 || v.quoteDays() > 365) wrong.put("quoteDays", "Use 1 to 365.");
        if (v.remindDays() < 1 || v.remindDays() > 365) wrong.put("remindDays", "Use 1 to 365.");
        if (v.distanceUnit() == null || !v.distanceUnit().matches("KM|MI")) wrong.put("distanceUnit", "Choose one.");
        if (v.note() != null && v.note().length() > 5000) wrong.put("note", "Use at most 5000 characters.");
        if (v.terms() != null && v.terms().length() > 10_000) wrong.put("terms", "Use at most 10000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM repairs.settings");
        db.execute("INSERT INTO repairs.settings (company_id, page_open, note, track_open, terms, warranty_days, check_fee, check_tax_id, quote_days, remind_days, tell_steps, remind_mail, service_mail, pay_first, warehouse_id, distance_unit, texts) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?::uuid, ?, ?, ?, ?, ?, ?, ?::uuid, ?, ?)",
                Actor.current().requireCompany(), v.pageOpen(), Bench.blank(v.note()), v.trackOpen(), Bench.blank(v.terms()), v.warrantyDays(), v.checkFee(), v.checkTaxId(), v.quoteDays(), v.remindDays(), v.tellSteps(), v.remindMail(), v.serviceMail(), v.payFirst(), v.warehouseId(), v.distanceUnit(), v.texts());
    }
}
