package com.modulyard.platform.records;

import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Describes one kind of record. Provide it as a Spring bean.
 * The table must be prepared with platform.make_record_table and platform.protect_company_table.
 */
public final class RecordType {

    /**
     * Something a person can do to a record besides editing it, such as posting an invoice. A role that covers only the own records
     * reaches only those here too.
     *
     * @param startsNew it only takes this record as an example for a new one, so seeing it is enough
     */
    public record Action(String key, String title, String permission, boolean confirm, Predicate<Rec> available, Consumer<Rec> run, boolean startsNew) {

        public Action(String key, String title, String permission, boolean confirm, Predicate<Rec> available, Consumer<Rec> run) { this(key, title, permission, confirm, available, run, false); }

        public Action asNew() { return new Action(key, title, permission, confirm, available, run, true); }
    }

    private final String key;
    private final String title;
    private final String pluralTitle;
    private final String table;
    private final String nameField;
    private final List<Field> fields;
    private String sort;
    private Consumer<Draft> beforeSave = draft -> {};
    private Consumer<Rec> afterSave = record -> {};
    private Consumer<Rec> beforeArchive = record -> {};
    private Function<Rec, Optional<String>> locked = record -> Optional.empty();
    private boolean setUp;
    private final List<Action> actions = new ArrayList<>();
    private boolean creatable = true;
    private String part;
    private String icon;
    private Function<Rec, String> printTitle;
    private Function<Rec, String> printNote = record -> null;
    private java.util.Set<String> notPrinted = java.util.Set.of();
    private Function<Rec, java.util.Set<String>> alsoNotPrinted = r -> java.util.Set.of();
    private Predicate<Rec> printPictures = record -> false;

    /**
     * @param key module and name, such as "contacts.contact"; permissions are built from it
     * @param table schema and table, such as "contacts.contact"
     * @param nameField the field that names a record in links and search
     */
    public RecordType(String key, String title, String pluralTitle, String table, String nameField, Field... fields) {
        this.key = key;
        this.title = title;
        this.pluralTitle = pluralTitle;
        this.table = table;
        this.nameField = nameField;
        this.fields = Arrays.asList(fields);
        this.sort = nameField;
        field(nameField);
    }

    /** For records that say how the company works, such as warehouses. Staff may see them, and only change them once a role allows it. */
    public static RecordType forSetUp(String key, String title, String pluralTitle, String table, String nameField, Field... fields) {
        var type = new RecordType(key, title, pluralTitle, table, nameField, fields);
        type.setUp = true;
        return type;
    }

    /** @param sort a field name, with a minus sign in front for newest or largest first */
    public RecordType sortedBy(String sort) { this.sort = sort; return this; }
    /** Runs before each save, inside the same transaction. */
    public RecordType beforeSave(Consumer<Draft> rule) { this.beforeSave = this.beforeSave.andThen(rule); return this; }
    /** Runs before a record is archived. Throw a Problem to stop it. */
    public RecordType beforeArchive(Consumer<Rec> rule) { this.beforeArchive = this.beforeArchive.andThen(rule); return this; }
    public RecordType afterSave(Consumer<Rec> rule) { this.afterSave = this.afterSave.andThen(rule); return this; }
    /** Returns a reason when a record can no longer be edited, such as a posted invoice. */
    public RecordType lockedWhen(Function<Rec, Optional<String>> rule) { this.locked = rule; return this; }
    public RecordType action(Action action) { this.actions.add(action); return this; }
    /** Only code creates these records. People can still see them. */
    public RecordType createdBySystem() { this.creatable = false; return this; }

    /** Only the rows with this type_key, for tables that hold several kinds of records. */
    public RecordType ownPart(String part, String icon) {
        if (!part.matches("[a-z0-9_]+")) throw new IllegalArgumentException(part);
        this.part = part;
        this.icon = icon;
        return this;
    }

    /**
     * How the record looks on paper.
     * @param note a line under the tables, or null
     * @param leaveOut fields for our own use, such as "note", or "lines.accountId" for one column
     */
    public RecordType printed(Function<Rec, String> title, Function<Rec, String> note, String... leaveOut) {
        this.printTitle = title;
        this.printNote = note;
        this.notPrinted = java.util.Set.of(leaveOut);
        return this;
    }

    /** More fields to leave out, for some records only. */
    public RecordType notPrintedFor(Function<Rec, java.util.Set<String>> more) { this.alsoNotPrinted = more; return this; }

    /** When this is true, pictures attached to the record are printed after the tables. */
    public RecordType printPictures(Predicate<Rec> when) { this.printPictures = when; return this; }

    public String key() { return key; }
    public boolean printsPictures(Rec record) { return printPictures.test(record); }
    public String printTitle(Rec record) { return printTitle == null ? title : printTitle.apply(record); }
    public String printNote(Rec record) { return printNote.apply(record); }
    /** False for a field that is never printed. */
    public boolean printed(String field) { return !notPrinted.contains(field); }
    public boolean printed(Rec record, String field) { return printed(field) && !alsoNotPrinted.apply(record).contains(field); }
    public String title() { return title; }
    public String pluralTitle() { return pluralTitle; }
    public String table() { return table; }
    /** What to read from. The same as the table, unless the table holds several kinds. */
    public String source() { return part == null ? table : "(SELECT * FROM " + table + " WHERE type_key = '" + part + "')"; }
    /** The type_key of the rows, or null when the whole table is of this kind. */
    public String part() { return part; }
    /** A picture the company chose, or null when the module says which. */
    public String icon() { return icon; }
    public String nameField() { return nameField; }
    public String sort() { return sort; }
    public List<Field> fields() { return fields; }
    public List<Action> actions() { return actions; }
    public boolean creatable() { return creatable; }
    public Consumer<Draft> beforeSave() { return beforeSave; }
    public Consumer<Rec> beforeArchive() { return beforeArchive; }
    public Consumer<Rec> afterSave() { return afterSave; }
    public Optional<String> lockReason(Rec record) { return locked.apply(record); }

    public Field field(String name) {
        return fields.stream().filter(f -> f.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(key + " has no field " + name));
    }

    /** The usual permissions, ready to put in the module manifest. */
    public List<Permission> permissions() {
        var plural = pluralTitle.toLowerCase(java.util.Locale.ROOT);
        var staff = setUp ? Staff.NOTHING : Staff.USUAL;
        return List.of(new Permission(key + ".view", "See " + plural, true), new Permission(key + ".create", "Add " + plural, false, staff),
                new Permission(key + ".edit", "Change " + plural, true, staff), new Permission(key + ".archive", "Archive " + plural, true),
                new Permission(key + ".export", "Export " + plural, false));
    }
}
