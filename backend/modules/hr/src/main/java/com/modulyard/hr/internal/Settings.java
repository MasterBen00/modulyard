package com.modulyard.hr.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class Settings {

    static final String MANAGE = "hr.settings.manage";

    /**
     * @param leaveYearMonth the month the leave year starts in
     * @param awayLimit warn when this many people of a team are away on one day
     * @param ownOk somebody without a manager may approve their own requests, for a company where nobody else can
     */
    record View(int leaveYearMonth, int awayLimit, boolean ownOk) {}

    private final DSLContext db;
    private final History history;

    Settings(DSLContext db, History history) {
        this.db = db;
        this.history = history;
    }

    View get() {
        return db.resultQuery("SELECT leave_year_month, away_limit, own_ok FROM hr.setting").fetchOptional(r -> new View(r.get(0, Integer.class), r.get(1, Integer.class), r.get(2, Boolean.class))).orElse(new View(1, 2, false));
    }

    void set(View next) {
        Actor.current().require(MANAGE);
        if (next.leaveYearMonth() < 1 || next.leaveYearMonth() > 12) throw Problem.invalidField("leaveYearMonth", "Choose a month.");
        if (next.awayLimit() < 1 || next.awayLimit() > 1000) throw Problem.invalidField("awayLimit", "Use between 1 and 1000.");
        var before = get();
        if (next.leaveYearMonth() != before.leaveYearMonth() && db.fetchOne("SELECT 1 FROM hr.leave_entry WHERE rule_id IS NOT NULL LIMIT 1") != null)
            throw Problem.invalidField("leaveYearMonth", "Leave was already earned by this year, so its first month stays.");
        var company = Actor.current().requireCompany();
        db.execute("INSERT INTO hr.setting (company_id, leave_year_month, away_limit, own_ok) VALUES (?::uuid, ?, ?, ?) ON CONFLICT (company_id) DO UPDATE SET leave_year_month = excluded.leave_year_month, away_limit = excluded.away_limit, own_ok = excluded.own_ok",
                company, next.leaveYearMonth(), next.awayLimit(), next.ownOk());
        history.add("company", company, "HR settings changed", Map.of("HR settings", new History.Change(before.toString(), next.toString())));
    }
}
