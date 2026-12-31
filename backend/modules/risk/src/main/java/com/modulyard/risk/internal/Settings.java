package com.modulyard.risk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** From which score a risk is medium, high or extreme, and who hears about incidents. Without a saved row the usual values count. */
@Component
class Settings {

    record Values(int mediumFrom, int highFrom, int extremeFrom, UUID alertUserId) {
        String level(int score) { return score >= extremeFrom ? "EXTREME" : score >= highFrom ? "HIGH" : score >= mediumFrom ? "MEDIUM" : "LOW"; }
    }
    /** The same with a name, for the screen. */
    record View(int mediumFrom, int highFrom, int extremeFrom, UUID alertUserId, String alertUser) {}

    private final DSLContext db;

    Settings(DSLContext db) {
        this.db = db;
    }

    Values get() {
        var row = db.fetchOne("SELECT medium_from, high_from, extreme_from, alert_user_id FROM risk.settings");
        return row == null ? new Values(5, 10, 15, null) : new Values(row.get(0, Integer.class), row.get(1, Integer.class), row.get(2, Integer.class), row.get(3, UUID.class));
    }

    View view() {
        var v = get();
        return new View(v.mediumFrom(), v.highFrom(), v.extremeFrom(), v.alertUserId(), db.fetchSingle("SELECT (SELECT name FROM platform.app_user WHERE id = ?::uuid)", v.alertUserId()).get(0, String.class));
    }

    void save(Values v) {
        if (v.mediumFrom() < 2) throw Problem.invalidField("mediumFrom", "Enter 2 or more.");
        if (v.highFrom() <= v.mediumFrom()) throw Problem.invalidField("highFrom", "Enter more than for medium.");
        if (v.extremeFrom() <= v.highFrom() || v.extremeFrom() > 25) throw Problem.invalidField("extremeFrom", "Enter more than for high, and at most 25.");
        if (v.alertUserId() != null && db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", v.alertUserId()) == null) throw Problem.invalidField("alertUserId", "Choose someone who works here.");
        db.execute("""
                INSERT INTO risk.settings (company_id, medium_from, high_from, extreme_from, alert_user_id) VALUES (?::uuid, ?, ?, ?, ?::uuid)
                ON CONFLICT (company_id) DO UPDATE SET medium_from = excluded.medium_from, high_from = excluded.high_from, extreme_from = excluded.extreme_from, alert_user_id = excluded.alert_user_id""",
                Actor.current().requireCompany(), v.mediumFrom(), v.highFrom(), v.extremeFrom(), v.alertUserId());
        // Ratings of the past keep the level they had. The register shows what counts now.
        db.execute("UPDATE risk.risk SET level = CASE WHEN score >= ? THEN 'EXTREME' WHEN score >= ? THEN 'HIGH' WHEN score >= ? THEN 'MEDIUM' ELSE 'LOW' END", v.extremeFrom(), v.highFrom(), v.mediumFrom());
    }
}
