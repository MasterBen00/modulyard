package com.modulyard.platform;

import com.modulyard.platform.records.Rec;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * A step of moving a company over from other software. A module gives a bean for each kind of record it can take over. A step
 * without a record type leads to a page of the module, at {@code to}.
 *
 * @param order lower ones come first, because later ones refer to them
 */
public record MoveIn(String type, int order, String title, String about, String to, List<From> from, Extra extra) {

    public MoveIn(String type, int order, String title, String about, String to, List<From> from) {
        this(type, order, title, about, to, from, null);
    }

    public static MoveIn of(String type, int order, String title, String about, From... from) {
        return new MoveIn(type, order, title, about, null, List.of(from));
    }

    public static MoveIn page(String to, String module, int order, String title, String about) {
        return new MoveIn(module, order, title, about, to, List.of());
    }

    /**
     * Existing fields set by a module's own operation after creating the record.
     *
     * @param undo takes that operation back when the import is undone. Not called for records that were changed since
     */
    public record Extra(Set<String> fields, BiConsumer<UUID, Map<String, Object>> save, Consumer<Rec> undo) {}

    public MoveIn also(Set<String> fields, BiConsumer<UUID, Map<String, Object>> save, Consumer<Rec> undo) {
        return new MoveIn(type, order, title, about, to, from, new Extra(Set.copyOf(fields), save, undo));
    }

    /**
     * How one program names things.
     *
     * @param key      unique, and starts with the program, such as "SUITE.suppliers"
     * @param title    what the file holds, when a program keeps in several files what is one list here
     * @param how      how to get the file
     * @param columns  its headings to our fields, the best first. "lines.cost" is a field in lines
     * @param values   for a field, its words to ours, in small letters. "*" is anything else, and an empty text leaves it out
     * @param fixed    what is the same for every row. Fields in lines only count for a line that has something else
     * @param makes    links that are added when they are not here yet, with the fields that get the name
     * @param lastPart fields that hold a path, such as "All / Office / Paper", of which only the end counts
     * @param instead  for a required field, the fields to take when it is empty
     * @param together whether all rows make one record
     */
    public record From(String key, String title, String how, Map<String, String> columns, Map<String, Map<String, String>> values, Map<String, String> fixed,
            Map<String, List<String>> makes, Set<String> lastPart, Map<String, List<String>> instead, boolean together) {

        public From(String key, String title, String how, Map<String, String> columns) {
            this(key, title, how, columns, Map.of(), Map.of(), Map.of(), Set.of(), Map.of(), false);
        }

        public From values(Map<String, Map<String, String>> values) { return new From(key, title, how, columns, values, fixed, makes, lastPart, instead, together); }
        public From fixed(Map<String, String> fixed) { return new From(key, title, how, columns, values, fixed, makes, lastPart, instead, together); }
        public From makes(Map<String, List<String>> makes) { return new From(key, title, how, columns, values, fixed, makes, lastPart, instead, together); }
        public From lastPart(String... fields) { return new From(key, title, how, columns, values, fixed, makes, Set.of(fields), instead, together); }
        public From instead(Map<String, List<String>> instead) { return new From(key, title, how, columns, values, fixed, makes, lastPart, instead, together); }
        public From asOne() { return new From(key, title, how, columns, values, fixed, makes, lastPart, instead, true); }
    }

    /** Headings to fields, given one after another, in this order. */
    public static Map<String, String> columns(String... headingsAndFields) {
        var all = new java.util.LinkedHashMap<String, String>();
        for (int i = 0; i < headingsAndFields.length; i += 2) all.put(headingsAndFields[i], headingsAndFields[i + 1]);
        return all;
    }
}
