package com.modulyard.platform.records;

import java.util.Arrays;
import java.util.List;

/**
 * One field of a record. Its database column is the name in snake_case.
 * Create one with {@link #of} and adjust it with the methods below.
 */
public record Field(String name, String title, Kind kind, boolean required, boolean readOnly, boolean search, boolean inList,
        List<Choice> choices, String linkTo, String linkWhere, String viewPermission, String linesTable, List<Field> lines, boolean custom, String start, Only only, String formula) {

    public enum Kind { TEXT, LONG_TEXT, EMAIL, PHONE, WHOLE_NUMBER, DECIMAL, MONEY, DATE, MOMENT, YES_NO, CHOICE, TAGS, LINK, FILE, LINES }

    /** This field counts only for records whose other field has one of these values, or any value when there are none. */
    public record Only(String field, List<String> values) {
        /** A yes or no counts as filled in when it is yes. */
        public boolean fits(Object value) { return value != null && !Boolean.FALSE.equals(value) && !value.toString().isBlank() && (values.isEmpty() || values.contains(value.toString())) || values.contains("*"); }
    }

    public record Choice(String value, String title) {}

    /** The link target for people who work in the company. */
    public static final String MEMBER = "platform.member";
    /** The link target for the roles people have. */
    public static final String ROLE = "platform.role";

    public static Field of(String name, String title, Kind kind) {
        return new Field(name, title, kind, false, false, false, true, List.of(), null, null, null, null, List.of(), false, null, null, null);
    }

    public static Field text(String name, String title) {
        return of(name, title, Kind.TEXT);
    }

    /** @param linkTo the key of another record type, or {@link #MEMBER} */
    public static Field link(String name, String title, String linkTo) {
        return new Field(name, title, Kind.LINK, false, false, false, true, List.of(), linkTo, null, null, null, List.of(), false, null, null, null);
    }

    /** @param pairs value, title, value, title and so on */
    public static Field choice(String name, String title, String... pairs) {
        var choices = new java.util.ArrayList<Choice>();
        for (int i = 0; i < pairs.length; i += 2) choices.add(new Choice(pairs[i], pairs[i + 1]));
        return new Field(name, title, Kind.CHOICE, false, false, false, true, List.copyOf(choices), null, null, null, null, List.of(), false, null, null, null);
    }

    /**
     * Rows that belong to the record, such as invoice lines. The table needs parent_id and position columns.
     * Lines in which the system sets every column are read-only as a whole. Nobody can add or remove one.
     */
    public static Field lines(String name, String title, String table, Field... fields) {
        return new Field(name, title, Kind.LINES, false, fields.length > 0 && Arrays.stream(fields).allMatch(Field::readOnly), false, false, List.of(), null, null, null, table, Arrays.asList(fields), false, null, null, null);
    }

    public Field asRequired() {
        return new Field(name, title, kind, true, readOnly, search, inList, choices, linkTo, linkWhere, viewPermission, linesTable, lines, custom, start, only, formula);
    }

    /** Set by the system. People can see it but not type into it. */
    public Field asReadOnly() {
        return new Field(name, title, kind, required, true, search, inList, choices, linkTo, linkWhere, viewPermission, linesTable, lines, custom, start, only, formula);
    }

    /** Included when someone searches the list. Give the column a trigram index. */
    public Field searchable() {
        return new Field(name, title, kind, required, readOnly, true, inList, choices, linkTo, linkWhere, viewPermission, linesTable, lines, custom, start, only, formula);
    }

    /** Left out of the list unless someone adds the column. */
    public Field hiddenInList() {
        return new Field(name, title, kind, required, readOnly, search, false, choices, linkTo, linkWhere, viewPermission, linesTable, lines, custom, start, only, formula);
    }

    /** Removed from every answer unless the person has this permission. */
    public Field sensitive(String permission) {
        return new Field(name, title, kind, required, readOnly, search, inList, choices, linkTo, linkWhere, permission, linesTable, lines, custom, start, only, formula);
    }

    /** Suggests only linked records with this value, such as "kind=BANK". Check it again when saving. */
    public Field choosingFrom(String linkWhere) {
        return new Field(name, title, kind, required, readOnly, search, inList, choices, linkTo, linkWhere, viewPermission, linesTable, lines, custom, start, only, formula);
    }

    /** Filled in when someone opens a new record. "TODAY" works for dates. Counts too when a new record comes through the API without this field. */
    public Field startingWith(String start) {
        return new Field(name, title, kind, required, readOnly, search, inList, choices, linkTo, linkWhere, viewPermission, linesTable, lines, custom, start, only, formula);
    }

    /** Counts only when this other field of the record is filled in. In lines, the field of the record they belong to. */
    public Field onlyWith(String other) {
        return new Field(name, title, kind, required, readOnly, search, inList, choices, linkTo, linkWhere, viewPermission, linesTable, lines, custom, start, new Only(other, List.of()), formula);
    }

    /** Money that is in the currency this other field of the record says, or in our own when that is empty. */
    public Field moneyIn(String other) {
        return new Field(name, title, kind, required, readOnly, search, inList, choices, linkTo, linkWhere, viewPermission, linesTable, lines, custom, start, new Only(other, List.of("*")), formula);
    }

    public Field asCustom() {
        return new Field(name, title, kind, required, readOnly, search, inList, choices, linkTo, linkWhere, viewPermission, linesTable, lines, true, start, only, formula);
    }

    public String column() {
        return name.replaceAll("([A-Z])", "_$1").toLowerCase(java.util.Locale.ROOT);
    }
}
