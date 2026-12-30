package com.modulyard.storerooms.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Own, team and branch limits for our own queries and buttons, with the same meaning as in lists. */
@Component
class Access {

    /** @param sql to add after a WHERE, for a table called t */
    record Limit(String sql, List<Object> values) {}

    private final DSLContext db;

    Access(DSLContext db) {
        this.db = db;
    }

    Limit limit(String permission) {
        var scope = Actor.current().require(permission);
        var me = Actor.current().userId();
        if (scope == Scope.ALL) return new Limit("", List.of());
        if (scope == Scope.OWN) return new Limit(" AND t.owner_id = ?::uuid", List.of(me));
        var column = scope == Scope.TEAM ? "department_id" : "branch_id";
        return new Limit(" AND (t.owner_id = ?::uuid OR t.owner_id IN (SELECT o.user_id FROM platform.membership o JOIN platform.membership me ON me.company_id = o.company_id AND me." + column + " = o." + column
                + " WHERE o.company_id = platform.current_company() AND me.user_id = ?::uuid))", List.of(me, me));
    }

    /** For work on everything at once. */
    void all(String permission) {
        if (Actor.current().require(permission) != Scope.ALL) throw Problem.notAllowed("This needs permission for all contracts.");
    }
}
