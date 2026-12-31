package com.modulyard.platform.internal.records;

import com.modulyard.platform.internal.web.Dates;
import com.modulyard.platform.records.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Turns what a browser, file or API sends into the right type, or explains what is wrong. */
public final class Values {

    private Values() {}

    public static final class Wrong extends Exception {
        Wrong(String message) { super(message, null, false, false); }
    }

    public static Object read(Field field, Object raw) throws Wrong {
        if (raw == null) return null;
        // Copied text sometimes holds this invisible character, which the database cannot keep.
        var text = raw.toString().replace("\0", "").strip();
        if (raw instanceof String && text.isEmpty()) return null;
        if (raw instanceof java.util.Map || raw instanceof java.util.Collection && field.kind() != Field.Kind.TAGS) throw new Wrong("This is not possible here.");
        try {
            return switch (field.kind()) {
                case TEXT -> limited(text, 500);
                case LONG_TEXT -> limited(text, 20_000);
                case EMAIL -> {
                    if (!text.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) throw new Wrong("Enter a complete email address.");
                    yield limited(text, 254);
                }
                case PHONE -> {
                    if (!text.matches("[+0-9 ()\\-./x]{3,40}")) throw new Wrong("Enter a phone number.");
                    yield text;
                }
                case WHOLE_NUMBER -> new BigDecimal(text).intValueExact();
                case DECIMAL, MONEY -> {
                    var number = new BigDecimal(text);
                    if (number.precision() - number.scale() > 13 || number.stripTrailingZeros().scale() > 6) {
                        throw new Wrong("This number is too large or has too many decimals.");
                    }
                    yield number;
                }
                case DATE -> {
                    var date = LocalDate.parse(text);
                    if (!Dates.fits(date.getYear())) throw new Wrong(Dates.WRONG);
                    yield date;
                }
                case MOMENT -> {
                    var moment = OffsetDateTime.parse(text);
                    if (!Dates.fits(moment.getYear())) throw new Wrong(Dates.WRONG);
                    yield moment;
                }
                case YES_NO -> switch (text.toLowerCase(java.util.Locale.ROOT)) {
                    case "true", "yes", "1" -> true;
                    case "false", "no", "0" -> false;
                    default -> throw new Wrong("Enter yes or no.");
                };
                case CHOICE -> field.choices().stream().filter(c -> c.value().equals(text) || c.title().equalsIgnoreCase(text))
                        .findFirst().orElseThrow(() -> new Wrong("Choose one from the list.")).value();
                case TAGS -> {
                    var parts = raw instanceof java.util.Collection<?> c ? c.stream().filter(java.util.Objects::nonNull).map(String::valueOf) : java.util.Arrays.stream(raw instanceof String[] a ? a : text.split(","));
                    var tags = parts.map(t -> t.replace("\0", "").strip()).filter(t -> !t.isEmpty()).distinct().toArray(String[]::new);
                    if (tags.length > 30) throw new Wrong("Use at most 30 tags.");
                    for (var tag : tags) limited(tag, 60);
                    yield tags.length == 0 ? null : tags;
                }
                case LINK -> UUID.fromString(text);
                // The id of a file that is attached to the same record. Opening it asks for the right to see its record.
                case FILE -> UUID.fromString(text).toString();
                case LINES -> throw new IllegalArgumentException();
            };
        } catch (IllegalArgumentException | ArithmeticException | java.time.format.DateTimeParseException e) {
            throw new Wrong(switch (field.kind()) {
                case WHOLE_NUMBER -> "Enter a whole number.";
                case DECIMAL, MONEY -> "Enter a number.";
                case DATE -> "Enter a date as year-month-day, such as 2026-12-31.";
                case LINK -> "Choose one from the list.";
                case FILE -> "Choose a file.";
                default -> "This value is not valid.";
            });
        }
    }

    private static String limited(String text, int length) throws Wrong {
        if (text.length() > length) throw new Wrong("Use at most " + length + " characters.");
        return text;
    }

    /** The PostgreSQL type for a value of this kind. */
    static String sqlType(Field field) {
        return switch (field.kind()) {
            case TEXT, LONG_TEXT, EMAIL, PHONE, CHOICE -> "text";
            case WHOLE_NUMBER -> "integer";
            case DECIMAL, MONEY -> "numeric";
            case DATE -> "date";
            case MOMENT -> "timestamptz";
            case YES_NO -> "boolean";
            case TAGS -> "text[]";
            case LINK, FILE -> "uuid";
            case LINES -> throw new IllegalArgumentException("Lines have no single type");
        };
    }

    static Class<?> javaType(Field field) {
        return switch (field.kind()) {
            case TEXT, LONG_TEXT, EMAIL, PHONE, CHOICE, FILE -> String.class;
            case WHOLE_NUMBER -> Integer.class;
            case DECIMAL, MONEY -> BigDecimal.class;
            case DATE -> LocalDate.class;
            case MOMENT -> OffsetDateTime.class;
            case YES_NO -> Boolean.class;
            case TAGS -> String[].class;
            case LINK -> UUID.class;
            case LINES -> java.util.List.class;
        };
    }

    static boolean same(Object a, Object b) {
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) return x.compareTo(y) == 0;
        return java.util.Objects.deepEquals(a, b);
    }
}
