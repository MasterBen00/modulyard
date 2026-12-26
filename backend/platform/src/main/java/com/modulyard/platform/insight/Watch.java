package com.modulyard.platform.insight;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.jooq.DSLContext;

/**
 * Looks for things a person should do something about.
 *
 * @param why what it means and how to fix it
 * @param permission people who have it for all records see the result
 * @param find gets today's date, and gives the most important ones first, at most {@link #MOST}
 */
public record Watch(String key, String title, Kind kind, String why, String permission, Function<LocalDate, List<Finding>> find) {

    public static final int MOST = 200;

    /** All but CHECK are in the morning summary. CHECK is for mistakes in the records, shown in the health check. */
    public enum Kind { LATE, UNPAID, LOW, UNUSUAL, CHECK }

    /** @param link opens the place to fix it */
    public record Finding(String text, String link) {}

    /** For a query that gives a text and an id. @param type the record type the id belongs to */
    public static List<Finding> rows(DSLContext db, String type, String sql, Object... values) {
        var found = new ArrayList<Finding>();
        for (var row : db.fetch(sql + " LIMIT " + MOST, values)) found.add(new Finding(row.get(0, String.class), "/r/" + type + "/" + row.get(1)));
        return found;
    }
}
