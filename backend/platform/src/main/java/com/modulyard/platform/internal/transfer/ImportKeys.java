package com.modulyard.platform.internal.transfer;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;

/** Remembers unique values after their records have been rolled back. */
final class ImportKeys {

    record Key(int rule, List<String> values) {}
    private record Rule(String test, String[] parts, boolean nullsEqual) {
        String select() {
            return "CASE WHEN " + test + " THEN ARRAY[" + String.join(", ", Arrays.stream(parts).map(Rule::text).toList()) + "] END";
        }

        private static String text(String part) {
            var value = "(" + part + ")";
            return "CASE WHEN pg_typeof(" + value + ") = 'numeric'::regtype THEN trim_scale(" + value + "::text::numeric)::text ELSE " + value + "::text END";
        }
    }

    private final DSLContext db;
    private final Map<String, Field> fields;
    private final List<Rule> rules;
    private final String select;

    ImportKeys(DSLContext db, String table, Map<String, Field> fields) {
        this.db = db;
        this.fields = fields;
        rules = db.resultQuery("""
                SELECT coalesce(pg_get_expr(i.indpred, i.indrelid), 'true'), i.indnullsnotdistinct,
                       ARRAY(SELECT pg_get_indexdef(i.indexrelid, n, false) FROM generate_series(1, i.indnkeyatts::integer) n ORDER BY n)
                  FROM pg_index i WHERE i.indrelid = to_regclass(?) AND i.indisunique AND i.indisvalid
                """, table).fetch(r -> new Rule(r.get(0, String.class), r.get(2, String[].class), r.get(1, Boolean.class)));
        select = "SELECT " + String.join(", ", rules.stream().map(Rule::select).toList()) + " FROM " + table + " WHERE id = ?::uuid";
    }

    List<Key> of(UUID id) {
        if (rules.isEmpty()) return List.of();
        var values = db.fetchSingle(select, id);
        var found = new ArrayList<Key>();
        for (int i = 0; i < rules.size(); i++) {
            var key = values.get(i, String[].class);
            if (key != null && (rules.get(i).nullsEqual() || Arrays.stream(key).noneMatch(java.util.Objects::isNull))) {
                found.add(new Key(i, Arrays.asList(key)));
            }
        }
        return found;
    }

    Problem repeated(Key key) {
        var parts = Arrays.stream(rules.get(key.rule()).parts()).filter(c -> !c.equals("company_id")).toList();
        if (parts.size() == 1) {
            var column = parts.getFirst().replaceFirst("^(lower|upper)\\((\\w+)\\)$", "$2");
            for (var field : fields.values()) if (column.equals(field.column())) return Problem.invalidField(field.name(), "Another record already has this.");
        }
        return Problem.conflict("Another record like this exists already.");
    }
}
