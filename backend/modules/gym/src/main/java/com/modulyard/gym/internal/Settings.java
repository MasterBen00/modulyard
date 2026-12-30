package com.modulyard.gym.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.util.HashMap;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this gym works. */
@Component
class Settings {

    /**
     * @param pageOpen the page for visitors, with how busy it is, classes and a form for a trial visit; @param places how many people fit in, or null; @param stayMinutes how long somebody stays when nobody writes down that they left
     * @param riskDays after so many days without a visit somebody may leave us; @param needHealth warn at the desk when the health questions are not answered; @param autoCharge the rent of lockers goes on the bills by itself
     */
    record Values(boolean pageOpen, String note, Integer places, int stayMinutes, int riskDays, String weightUnit, String lengthUnit, boolean needHealth, boolean missMail, boolean birthdayMail, boolean autoCharge) {
        String weight() { return weightUnit.toLowerCase(); }
    }

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT page_open, note, places, stay_minutes, risk_days, weight_unit, length_unit, need_health, miss_mail, birthday_mail, auto_charge FROM gym.settings");
        if (r == null) return new Values(false, null, null, 75, 14, "KG", "CM", true, false, false, false);
        return new Values(r.get(0, Boolean.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, String.class), r.get(7, Boolean.class), r.get(8, Boolean.class), r.get(9, Boolean.class), r.get(10, Boolean.class));
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.places() != null && (v.places() < 1 || v.places() > 100_000)) wrong.put("places", "Use 1 or more.");
        if (v.stayMinutes() < 10 || v.stayMinutes() > 600) wrong.put("stayMinutes", "Use 10 to 600.");
        if (v.riskDays() < 3 || v.riskDays() > 180) wrong.put("riskDays", "Use 3 to 180.");
        if (!"KG".equals(v.weightUnit()) && !"LB".equals(v.weightUnit())) wrong.put("weightUnit", "Choose one.");
        if (!"CM".equals(v.lengthUnit()) && !"IN".equals(v.lengthUnit())) wrong.put("lengthUnit", "Choose one.");
        if (v.note() != null && v.note().length() > 5000) wrong.put("note", "Use up to 5,000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM gym.settings");
        db.execute("INSERT INTO gym.settings (company_id, page_open, note, places, stay_minutes, risk_days, weight_unit, length_unit, need_health, miss_mail, birthday_mail, auto_charge) VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Actor.current().requireCompany(),
                v.pageOpen(), Members.blank(v.note()), v.places(), v.stayMinutes(), v.riskDays(), v.weightUnit(), v.lengthUnit(), v.needHealth(), v.missMail(), v.birthdayMail(), v.autoCharge());
    }
}
