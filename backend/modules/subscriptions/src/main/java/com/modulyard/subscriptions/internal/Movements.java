package com.modulyard.subscriptions.internal;

import com.modulyard.platform.Actor;
import com.modulyard.subscriptions.internal.Store.Sub;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Writes down every change of the monthly income, so the changes always add up to the income itself. */
@Component
class Movements {

    private final DSLContext db;

    Movements(DSLContext db) {
        this.db = db;
    }

    /** Before the new amount is saved. A customer with two subscriptions is new only once, and lost only when both are gone. */
    void change(Sub s, BigDecimal monthly, LocalDate on) {
        var change = monthly.subtract(s.monthly());
        if (s.test() || change.signum() == 0) return;
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended(?::text, 460))", s.contact());
        var before = db.fetchSingle("SELECT coalesce(sum(monthly), 0) FROM subscriptions.subscription WHERE contact_id = ?::uuid AND NOT test", s.contact()).get(0, BigDecimal.class);
        boolean known = db.fetchOne("SELECT 1 FROM subscriptions.movement m JOIN subscriptions.subscription s ON s.id = m.subscription_id WHERE s.contact_id = ?::uuid LIMIT 1", s.contact()) != null;
        var kind = change.signum() > 0 ? before.signum() > 0 ? "GROWTH" : known ? "RETURNED" : "NEW" : before.add(change).signum() > 0 ? "REDUCTION" : "LOST";
        db.execute("INSERT INTO subscriptions.movement (company_id, subscription_id, date, kind, amount) VALUES (?::uuid, ?::uuid, ?::date, ?, ?)", Actor.current().requireCompany(), s.id(), on, kind, change);
    }
}
