package com.modulyard.platform;

import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What-if mode. Whatever leaves the app has to ask this first: a copy of a company never reaches anybody outside. */
@Component
public class Trial {

    private final DSLContext db;

    Trial(DSLContext db) { this.db = db; }

    /** Whether the current company is only a copy to try things in. */
    @Transactional(readOnly = true)
    public boolean here() {
        var company = Actor.find().map(Actor::companyId).orElse(null);
        return company != null && db.fetchOne("SELECT 1 FROM platform.company WHERE id = ?::uuid AND trial_of IS NOT NULL", company) != null;
    }
}
