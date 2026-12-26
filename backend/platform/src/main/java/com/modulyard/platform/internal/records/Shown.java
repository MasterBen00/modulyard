package com.modulyard.platform.internal.records;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/** A value the way people read it, in the formats of the company. */
public final class Shown {

    private Shown() {}

    /** The currency of an amount in this record, or null when it is our own. */
    private static String currency(Field f, Rec record) {
        return f.kind() == Kind.MONEY && f.only() != null && record.get(f.only().field()) instanceof String code && code.matches("[A-Z]{3}") ? code : null;
    }

    /** A title such as "Price in its currency" says which one when the record is known. */
    public static String title(Field f, Rec record) {
        var currency = currency(f, record);
        return currency == null ? f.title() : f.title().replace("its currency", currency);
    }

    public static String text(Company c, Field f, Object value, String label, Rec record) {
        var currency = currency(f, record);
        return currency != null && value instanceof BigDecimal n ? c.money(n, currency) : text(c, f, value, label);
    }

    public static String text(Company c, Field f, Object value, String label) {
        return switch (value) {
            case null -> "";
            case BigDecimal n -> f.kind() == Kind.MONEY ? c.money(n) : c.number(n);
            case Integer n -> c.number(BigDecimal.valueOf(n));
            case LocalDate d -> c.date(d);
            case OffsetDateTime m -> c.moment(m);
            case Boolean b -> b ? "Yes" : "No";
            case String[] tags -> String.join(", ", tags);
            default -> f.kind() == Kind.LINK ? String.valueOf(label)
                    : f.choices().stream().filter(o -> o.value().equals(value)).map(Field.Choice::title).findFirst().orElse(value.toString());
        };
    }
}
