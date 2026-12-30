package com.modulyard.pharmacy.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this company runs its pharmacy. */
@Component
class Settings {

    /** @param validDays how long a prescription can be used; @param remindDays before the medicine is used up; @param secondPerson whoever checks is not whoever prepared; @param fee added to what the medicines cost, each time something is handed out */
    record Values(int validDays, int remindDays, UUID warehouseId, String labelNote, boolean secondPerson, BigDecimal fee, boolean remind, boolean texts) {}

    static final Values USUAL = new Values(180, 5, null, null, false, BigDecimal.ZERO, true, false);

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT valid_days, remind_days, warehouse_id, label_note, second_person, fee, remind, texts FROM pharmacy.settings");
        return r == null ? USUAL : new Values(r.get(0, Integer.class), r.get(1, Integer.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, Boolean.class), r.get(5, BigDecimal.class), r.get(6, Boolean.class), r.get(7, Boolean.class));
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.validDays() < 1 || v.validDays() > 730) wrong.put("validDays", "Use 1 to 730.");
        if (v.remindDays() < 0 || v.remindDays() > 60) wrong.put("remindDays", "Use 0 to 60.");
        if (v.fee() == null || v.fee().signum() < 0) wrong.put("fee", "Use 0 or more.");
        if (v.labelNote() != null && v.labelNote().length() > 300) wrong.put("labelNote", "Use at most 300 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM pharmacy.settings");
        db.execute("INSERT INTO pharmacy.settings (company_id, valid_days, remind_days, warehouse_id, label_note, second_person, fee, remind, texts) VALUES (?::uuid, ?, ?, ?::uuid, ?, ?, ?, ?, ?)",
                Actor.current().requireCompany(), v.validDays(), v.remindDays(), v.warehouseId(), Care.blank(v.labelNote()), v.secondPerson(), v.fee(), v.remind(), v.texts());
    }
}
