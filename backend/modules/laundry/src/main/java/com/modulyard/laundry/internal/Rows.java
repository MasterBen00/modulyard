package com.modulyard.laundry.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jooq.Record;

/** Rows as they go out. A day from the database has no time and no zone, and it has to stay that way. */
final class Rows {

    private Rows() {}

    static Map<String, Object> plain(Record row) {
        var values = new LinkedHashMap<String, Object>();
        for (var field : row.fields()) values.put(field.getName(), switch (row.get(field)) {
            case java.sql.Date day -> day.toLocalDate();
            case java.sql.Time time -> time.toLocalTime();
            case null -> null;
            case Object other -> other;
        });
        return values;
    }
}
