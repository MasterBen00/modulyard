package com.modulyard.construction.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.HashMap;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What new estimates of this company begin with. */
@Component
class Settings {

    /** @param overhead in percent of the cost, like risk and profit; @param validDays how long a price holds; @param holdPercent what clients usually hold back */
    record Values(BigDecimal overhead, BigDecimal risk, BigDecimal profit, int validDays, BigDecimal holdPercent, String terms) {}

    static final Values USUAL = new Values(BigDecimal.TEN, BigDecimal.valueOf(3), BigDecimal.valueOf(8), 30, BigDecimal.ZERO, null);

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    Values get() {
        var r = db.fetchOne("SELECT overhead, risk, profit, valid_days, hold_percent, terms FROM construction.settings");
        return r == null ? USUAL : new Values(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, Integer.class), r.get(4, BigDecimal.class), r.get(5, String.class));
    }

    private static boolean outside(BigDecimal n, int most) { return n == null || n.signum() < 0 || n.compareTo(BigDecimal.valueOf(most)) > 0; }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (outside(v.overhead(), 200)) wrong.put("overhead", "Use 0 to 200.");
        if (outside(v.risk(), 200)) wrong.put("risk", "Use 0 to 200.");
        if (outside(v.profit(), 200)) wrong.put("profit", "Use 0 to 200.");
        if (outside(v.holdPercent(), 50)) wrong.put("holdPercent", "Use 0 to 50.");
        if (v.validDays() < 1 || v.validDays() > 365) wrong.put("validDays", "Use 1 to 365.");
        if (v.terms() != null && v.terms().length() > 10_000) wrong.put("terms", "Use at most 10000 characters.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("DELETE FROM construction.settings");
        db.execute("INSERT INTO construction.settings (company_id, overhead, risk, profit, valid_days, hold_percent, terms) VALUES (?::uuid, ?, ?, ?, ?, ?, ?)", Actor.current().requireCompany(), v.overhead(), v.risk(), v.profit(), v.validDays(), v.holdPercent(), Pages.blank(v.terms()));
    }
}
