package com.modulyard.documents.internal;

import com.modulyard.documents.Documents;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Scope;
import java.util.List;

/**
 * A role can also be limited to documents of its own, its team or its branch, as for every record. This is for our own queries, with the same meaning as in lists.
 *
 * @param sql to add after a WHERE, for a table called t
 */
record Limit(String sql, List<Object> values) {

    static Limit now() { return of(Documents.DOCUMENT + ".view"); }

    static Limit of(String permission) {
        var scope = Actor.current().require(permission);
        var me = Actor.current().userId();
        if (scope == Scope.ALL) return new Limit("", List.of());
        if (scope == Scope.OWN) return new Limit(" AND t.owner_id = ?::uuid", List.of(me));
        var column = scope == Scope.TEAM ? "department_id" : "branch_id";
        return new Limit(" AND (t.owner_id = ?::uuid OR t.owner_id IN (SELECT o.user_id FROM platform.membership o JOIN platform.membership me ON me.company_id = o.company_id AND me." + column + " = o." + column
                + " WHERE o.company_id = platform.current_company() AND me.user_id = ?::uuid))", List.of(me, me));
    }
}
