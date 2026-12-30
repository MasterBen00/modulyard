package com.modulyard.platform.insight;

import com.modulyard.platform.Actor;
import com.modulyard.platform.records.RecordScope;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;

/**
 * Looks for things a person should do something about.
 *
 * @param why what it means and how to fix it
 * @param permission people who have it for all records see the result
 * @param find gets today's date, and gives the most important ones first, at most {@link #MOST}
 */
public record Watch(String key, String title, Kind kind, String why, String permission, Function<LocalDate, List<Finding>> find, String recordType, boolean queueOnly) {
    public Watch(String key, String title, Kind kind, String why, String permission, Function<LocalDate, List<Finding>> find) {
        this(key, title, kind, why, permission, find, null, false);
    }

    /** A queue whose SQL appends the record scope before sorting and limiting. */
    public static Watch forRecords(String key, String title, Kind kind, String why, String type, Function<LocalDate, List<Finding>> find) {
        return new Watch(key, title, kind, why, type + ".view", find, type, false);
    }

    public static Watch forQueue(String key, String title, Kind kind, String why, String type, Function<LocalDate, List<Finding>> find) {
        return new Watch(key, title, kind, why, type + ".view", find, type, true);
    }

    public static List<Finding> scopedRows(DSLContext db, String type, String alias, String sql, String orderBy, Object... values) {
        var actor = Actor.current();
        var scope = RecordScope.forOwner(alias, actor.require(type + ".view"), actor.userId());
        var parameters = new ArrayList<>(Arrays.asList(values));
        parameters.addAll(scope.parameters());
        return rows(db, type, sql + scope.sql() + " ORDER BY " + orderBy, parameters.toArray());
    }

    public static final int MOST = 200;

    /** All but CHECK are in the morning summary. CHECK is for mistakes in the records, shown in the health check. */
    public enum Kind { LATE, UNPAID, LOW, UNUSUAL, CHECK }

    /** @param link opens the place to fix it */
    public record FollowUp(UUID id, String assignee, LocalDate dueOn) {}
    public record Finding(String text, String link, UUID recordId, FollowUp followUp) {
        public Finding(String text, String link) { this(text, link, null, null); }
    }

    /** For a query that gives a text and an id. @param type the record type the id belongs to */
    public static List<Finding> rows(DSLContext db, String type, String sql, Object... values) {
        var found = new ArrayList<Finding>();
        for (var row : db.fetch(sql + " LIMIT " + MOST, values)) {
            var id = row.get(1, UUID.class);
            found.add(new Finding(row.get(0, String.class), "/r/" + type + "/" + id, id, null));
        }
        return found;
    }
}
