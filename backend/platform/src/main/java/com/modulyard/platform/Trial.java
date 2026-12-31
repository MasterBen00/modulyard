package com.modulyard.platform;

import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What-if mode. Whatever leaves the app has to ask this first: a copy of a company never reaches anybody outside. */
@Component
public class Trial {

    private final DSLContext db;

    private final boolean demo;

    Trial(DSLContext db, @Value("${modulyard.demo:false}") boolean demo) {
        this.db = db;
        this.demo = demo;
    }

    /** Whether the current company is only a copy to try things in. On a public demo server every company is. */
    @Transactional(readOnly = true)
    public boolean here() {
        if (demo) return true;
        var company = Actor.find().map(Actor::companyId).orElse(null);
        return company != null && db.fetchOne("SELECT 1 FROM platform.company WHERE id = ?::uuid AND trial_of IS NOT NULL LIMIT 1", company) != null;
    }
}
