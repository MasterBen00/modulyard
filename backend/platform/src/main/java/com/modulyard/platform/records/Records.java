package com.modulyard.platform.records;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reads and saves records of any type, always with the actor's permissions. */
public interface Records {

    /** @param operator is, not, contains, more, less, at_least, at_most, empty, filled or one_of
     *  @param label what a chosen record is called, kept so that a screen can show it. It takes no part in the search */
    record Filter(String field, String operator, Object value, String label) {
        public Filter(String field, String operator, Object value) { this(field, operator, value, null); }
    }

    /** @param sort a field name, with a minus sign in front to reverse it */
    record Query(String search, List<Filter> filters, String sort, boolean archived, int page, int size) {
        public static Query all() { return new Query(null, List.of(), null, false, 0, 50); }
        public Query where(String field, String operator, Object value) {
            var next = new java.util.ArrayList<>(filters);
            next.add(new Filter(field, operator, value));
            return new Query(search, next, sort, archived, page, size);
        }
    }

    record Page(List<Rec> rows, long total) {}

    Page find(String type, Query query);

    /**
     * @param also fields of the record a link points to, written as "contactId>city". Filters, sorting and totals understand these names too,
     *     when the person may see all records of that other kind.
     */
    Page find(String type, Query query, List<String> also);

    /** Every record that the query finds, in its order and one after the other, without a count. For whole lists: reading them page by page takes longer with each page. */
    void each(String type, Query query, java.util.function.Consumer<Rec> what);

    /** The same in groups of some hundred, for code that asks for the next group itself, such as a file that is written. The groups end with this call. */
    void groupsOf(String type, Query query, java.util.function.Consumer<java.util.Iterator<List<Rec>>> what);

    /** The fields of a kind of record, with the linked ones that are named. */
    List<Field> fields(String type, java.util.Collection<String> also);

    /** The lines a name such as "lines.itemId" or "lines.itemId>brandId" is about, or null when it is about the record itself. */
    static String linesIn(String name) {
        if (name == null || name.startsWith("custom.")) return null;
        int dot = name.indexOf('.'), link = name.indexOf('>');
        return dot < 0 || link >= 0 && link < dot ? null : name.substring(0, dot);
    }

    record Group(Object value, String label, long count) {}

    /** Counts the matching records for each value of a choice, link or yes/no field. */
    List<Group> groups(String type, Query query, String field);

    /** The fields the actor may see, with the company's own fields. */
    List<Field> fields(String type);

    /** @param step for dates: DAY, WEEK, MONTH, QUARTER or YEAR; null for the value itself */
    record By(String field, String step) {}
    /** @param how COUNT, SUM, AVERAGE, LOWEST or HIGHEST; @param field what is added up, or null for COUNT */
    record Measure(String how, String field) {}
    /** @param labels readable text for links, otherwise null; both in the order of the asked fields */
    record Total(List<Object> values, List<String> labels, List<BigDecimal> amounts) {}

    /** The most rows {@link #totals} gives. */
    int MOST_TOTALS = 2_000;

    /**
     * Adds up the matching records the actor may see. Fields of lines are written like "lines.itemId"; then amounts must come from
     * the lines too, as a record's own total would be counted once for each line.
     */
    List<Total> totals(String type, Query query, List<By> by, List<Measure> measures);

    /** Stops with "not found" when it does not exist or the actor may not see it. */
    Rec get(String type, UUID id);

    String ONLY_OWN = "Your role lets you do this only with your own records, or those of your team or branch.";

    /** Whether the actor has this right, such as ".edit", on this very record. A role can cover all records, or only the person's own or those of a team or branch. */
    boolean reaches(String type, UUID id, String right);

    /** Stops unless the actor has this right on this very record. */
    default void need(String type, UUID id, String right) {
        com.modulyard.platform.Actor.current().require(type + right);
        get(type, id);
        if (!reaches(type, id, right)) throw com.modulyard.platform.Problem.notAllowed(ONLY_OWN);
    }

    /** Locks the record until the transaction ends, so nobody else can change it meanwhile. */
    Rec lock(String type, UUID id);

    UUID create(String type, Map<String, Object> values);

    /** For module code: like create, but also accepts read-only fields. */
    UUID make(String type, Map<String, Object> values);

    /** Changes only the given fields. A line keeps its id when it is sent back with it. */
    /** Describes a kind of record, also one the company made itself. */
    RecordType type(String key);

    void change(String type, UUID id, int version, Map<String, Object> values);

    /** For module code: also sets read-only fields and works on locked records. Checks no permission. */
    void set(String type, UUID id, Map<String, Object> values, String action);

    /** For module code: points every link to one record at another of the same type, as when two are merged. Checks no permission. */
    void moveLinks(String type, UUID from, UUID to);

    void archive(String type, UUID id, boolean archived);

    void act(String type, UUID id, String action);
}
