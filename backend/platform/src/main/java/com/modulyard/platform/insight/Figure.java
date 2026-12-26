package com.modulyard.platform.insight;

import com.modulyard.platform.records.Field.Kind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.function.Function;
import org.jooq.DSLContext;

/**
 * One business figure with one agreed meaning, so it is equal wherever it is shown.
 *
 * @param about the exact definition, for people
 * @param kind MONEY, DECIMAL or WHOLE_NUMBER
 * @param better MORE when growth is good, LESS when it is bad
 * @param onDay true for something that is so on a day, such as stock value. It then looks only at the last day
 * @param link the report behind it, where {from} and {to} are filled in, or null
 */
public record Figure(String key, String title, String about, String permission, Kind kind, Better better, boolean onDay, String link, Function<Period, BigDecimal> value, boolean average) {

    public Figure(String key, String title, String about, String permission, Kind kind, Better better, boolean onDay, String link, Function<Period, BigDecimal> value) {
        this(key, title, about, permission, kind, better, onDay, link, value, false);
    }

    /** For a percentage or an average: months cannot be added up, and with nothing to go by there is no figure instead of zero. */
    public Figure asAverage() {
        var made = value;
        return new Figure(key, title, about, permission, kind, better, onDay, link, made, true);
    }

    public enum Better { MORE, LESS, NEITHER }

    public record Period(LocalDate from, LocalDate to) {}

    /** For a query whose first two values are the first and last day. */
    public static Function<Period, BigDecimal> between(DSLContext db, String sql) {
        return p -> db.fetchSingle(sql, p.from(), p.to()).get(0, BigDecimal.class);
    }

    /** For a query whose only value is the day. */
    public static Function<Period, BigDecimal> on(DSLContext db, String sql) {
        return p -> db.fetchSingle(sql, p.to()).get(0, BigDecimal.class);
    }

    /** Null only for an average of nothing. */
    public BigDecimal of(Period period) {
        var found = value.apply(period);
        return found == null && !average ? BigDecimal.ZERO : found;
    }
}
