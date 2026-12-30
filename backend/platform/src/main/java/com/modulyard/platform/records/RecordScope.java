package com.modulyard.platform.records;

import com.modulyard.platform.Scope;
import java.util.List;
import java.util.UUID;

/** Record ownership rules shared by record lists and their operational queues. */
public record RecordScope(String sql, List<UUID> parameters) {
    /** The alias is supplied by the caller's SQL, not by a request. */
    public static RecordScope forOwner(String alias, Scope scope, UUID user) {
        if (scope == Scope.ALL) return new RecordScope("", List.of());
        if (scope == Scope.OWN) return new RecordScope(" AND " + alias + ".owner_id = ?::uuid", List.of(user));
        var column = scope == Scope.TEAM ? "department_id" : "branch_id";
        return new RecordScope(" AND (" + alias + ".owner_id = ?::uuid OR " + alias + ".owner_id IN (SELECT o.user_id FROM platform.membership o"
                + " JOIN platform.membership me ON me.company_id = o.company_id AND me." + column + " = o." + column
                + " WHERE o.company_id = platform.current_company() AND me.user_id = ?::uuid))", List.of(user, user));
    }
}
