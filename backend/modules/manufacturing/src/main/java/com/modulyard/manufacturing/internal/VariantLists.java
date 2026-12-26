package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.LIST;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The list of a product with variants holds rules: a line or step only for some sizes or colours, or a material in the same colour.
 * When it is taken into use, each variant gets a list of its own from it. All other parts of production only see those.
 */
@Component
class VariantLists {

    private final DSLContext db;
    private final ObjectProvider<Records> records;

    VariantLists(DSLContext db, ObjectProvider<Records> records) {
        this.db = db;
        this.records = records;
    }

    private record Variant(UUID id, String name, Map<String, String> choices) {}

    /** The options of an item in lower case, each with its choices as they are written. */
    private LinkedHashMap<String, List<String>> options(UUID item) {
        var all = new LinkedHashMap<String, List<String>>();
        for (var r : db.fetch("SELECT name, choices FROM catalogue.item_option WHERE parent_id = ?::uuid ORDER BY position", item)) all.put(low(r.get(0, String.class)), List.of(r.get(1, String[].class)));
        return all;
    }

    private static String low(String text) { return text.strip().toLowerCase(Locale.ROOT); }

    private List<Variant> variants(UUID item) {
        List<Map<String, String>> combinations = List.of(Map.of());
        for (var option : options(item).entrySet()) {
            var next = new ArrayList<Map<String, String>>();
            for (var start : combinations) for (var choice : option.getValue()) {
                var longer = new LinkedHashMap<>(start);
                longer.put(option.getKey(), choice);
                next.add(longer);
            }
            if (next.size() > 5000) throw Problem.conflict("This product has too many choices for one list.");
            combinations = next;
        }
        var byName = new HashMap<String, Map<String, String>>();
        for (var c : combinations) byName.put(String.join(", ", c.values()), c);
        var found = new ArrayList<Variant>();
        // A variant whose choice was taken away from the product since keeps the list it has.
        for (var r : db.fetch("SELECT id, name, variant FROM catalogue.item WHERE variant_of_id = ?::uuid AND archived_at IS NULL ORDER BY name", item))
            if (byName.containsKey(r.get(2, String.class))) found.add(new Variant(r.get(0, UUID.class), r.get(1, String.class), byName.get(r.get(2, String.class))));
        return found;
    }

    // ---- while somebody writes the list

    void check(Draft draft) {
        var item = draft.link("itemId");
        if (item == null) return;
        var options = options(item);
        for (var part : List.of("lines", "steps")) {
            var rows = draft.lines(part);
            for (int i = 0; i < rows.size(); i++) {
                var place = part + "." + i + ".";
                var row = rows.get(i);
                var words = (String[]) row.get("onlyFor");
                if (words != null && words.length == 0) row.put("onlyFor", words = null);
                if (words != null && options.isEmpty()) draft.problem(place + "onlyFor", "This product has no options such as size or colour.");
                else if (words != null) for (var word : words) {
                    var wrong = rule(word, options, new HashMap<>());
                    if (wrong != null) draft.problem(place + "onlyFor", wrong);
                }
                if (Boolean.TRUE.equals(row.get("sameVariant")) && row.get("itemId") != null) {
                    var theirs = options((UUID) row.get("itemId"));
                    if (theirs.isEmpty()) draft.problem(place + "sameVariant", "This material has no variants.");
                    else for (var name : theirs.keySet()) if (!options.containsKey(name)) draft.problem(place + "sameVariant", "The product has no option \"" + name + "\", so nobody knows which one to take.");
                }
            }
        }
    }

    /** Reads "Red" or "Colour: Red". @return what is wrong with it, or null */
    private static String rule(String word, Map<String, List<String>> options, Map<String, Set<String>> into) {
        var colon = word.indexOf(':');
        var option = colon > 0 && options.containsKey(low(word.substring(0, colon))) ? low(word.substring(0, colon)) : null;
        var choice = low(option == null ? word : word.substring(colon + 1));
        var where = options.entrySet().stream().filter(o -> (option == null || o.getKey().equals(option)) && o.getValue().stream().anyMatch(c -> low(c).equals(choice))).map(Map.Entry::getKey).toList();
        if (where.isEmpty()) return "\"" + word + "\" is not a choice of this product. It has " + String.join(", ", options.values().stream().flatMap(List::stream).limit(12).toList()) + ".";
        if (where.size() > 1) return "\"" + word + "\" is a choice of more than one option. Write it as \"" + where.getFirst() + ": " + word + "\".";
        into.computeIfAbsent(where.getFirst(), k -> new LinkedHashSet<>()).add(choice);
        return null;
    }

    /** All options that are named must fit; for each one any of its named choices will do. */
    private static boolean fits(Object words, Variant variant, Map<String, List<String>> options) {
        if (words == null) return true;
        var asked = new HashMap<String, Set<String>>();
        for (var word : (String[]) words) {
            var wrong = rule(word, options, asked);
            if (wrong != null) throw Problem.conflict(wrong);
        }
        return asked.entrySet().stream().allMatch(a -> a.getValue().contains(low(variant.choices().get(a.getKey()))));
    }

    /** Whether the list says different things for different variants, so that it cannot be made as it stands. */
    boolean hasRules(UUID list) {
        return db.fetchOne("SELECT 1 FROM manufacturing.material_line WHERE parent_id = ?::uuid AND (only_for IS NOT NULL OR same_variant) UNION ALL SELECT 1 FROM manufacturing.material_step WHERE parent_id = ?::uuid AND only_for IS NOT NULL LIMIT 1", list, list) != null;
    }

    // ---- when it is taken into use

    /** @return the new lists, as drafts. A variant with a list that somebody wrote by hand keeps that one. */
    List<UUID> make(Rec list, boolean onlyNew) {
        var item = list.link("itemId");
        var options = options(item);
        if (options.isEmpty()) return List.of();
        var materials = new HashMap<UUID, List<Variant>>();
        var made = new ArrayList<UUID>();
        for (var variant : variants(item)) {
            var has = db.fetchOne("SELECT bool_or(from_list_id IS NULL), bool_or(from_list_id = ?::uuid) FROM manufacturing.material_list WHERE item_id = ?::uuid AND state <> 'OLD' AND archived_at IS NULL", list.id(), variant.id());
            if (Boolean.TRUE.equals(has.get(0, Boolean.class)) || onlyNew && Boolean.TRUE.equals(has.get(1, Boolean.class))) continue;
            var steps = new ArrayList<Map<String, Object>>();
            // Where each step of the big list went. A material of a step that is left out goes to the next one.
            var place = new ArrayList<Integer>();
            for (var step : list.lines("steps")) {
                place.add(steps.size() + 1);
                if (fits(step.get("onlyFor"), variant, options)) steps.add(copy(step));
            }
            var lines = new ArrayList<Map<String, Object>>();
            for (var line : list.lines("lines")) {
                if (!fits(line.get("onlyFor"), variant, options)) continue;
                var next = copy(line);
                if (line.get("step") != null) next.put("step", steps.isEmpty() ? null : Math.min(place.get(((Number) line.get("step")).intValue() - 1), steps.size()));
                if (Boolean.TRUE.equals(line.get("sameVariant"))) next.put("itemId", same((UUID) line.get("itemId"), variant, materials));
                lines.add(next);
            }
            if (lines.isEmpty()) throw Problem.conflict("Nothing is left to make " + variant.name() + " from. Add a material that counts for it.");
            var values = new HashMap<String, Object>();
            values.put("itemId", variant.id());
            for (var name : List.of("makes", "batchLeast", "batchMost", "keepsDays")) values.put(name, list.get(name));
            values.put("startsOn", list.get("startsOn"));
            values.put("endsOn", list.get("endsOn"));
            values.put("note", list.get("note"));
            values.put("fromListId", list.id());
            values.put("lines", lines);
            values.put("steps", steps);
            values.put("byProducts", list.lines("byProducts").stream().map(VariantLists::copy).toList());
            made.add(Actor.withModuleRights(() -> records.getObject().make(LIST, values)));
        }
        return made;
    }

    private static Map<String, Object> copy(Map<String, Object> row) {
        var copy = new HashMap<>(row);
        for (var name : List.of("id", "onlyFor", "sameVariant")) copy.remove(name);
        return copy;
    }

    private UUID same(UUID material, Variant product, Map<UUID, List<Variant>> known) {
        for (var m : known.computeIfAbsent(material, this::variants))
            if (m.choices().entrySet().stream().allMatch(c -> low(c.getValue()).equals(low(product.choices().getOrDefault(c.getKey(), ""))))) return m.id();
        throw Problem.conflict(db.fetchSingle("SELECT name FROM catalogue.item WHERE id = ?::uuid", material).get(0) + " has no variant that fits " + product.name() + ".");
    }

    /** Whether a variant has no list at all. */
    boolean waiting(Rec list) {
        return db.fetchOne("SELECT 1 FROM catalogue.item v WHERE v.variant_of_id = ?::uuid AND v.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM manufacturing.material_list m WHERE m.item_id = v.id AND m.state <> 'OLD' AND m.archived_at IS NULL) LIMIT 1", list.link("itemId")) != null;
    }

    /** Lists that were made from this one and are still in use. */
    List<UUID> madeFrom(UUID list) { return db.fetch("SELECT id FROM manufacturing.material_list WHERE from_list_id = ?::uuid AND state = 'ACTIVE' ORDER BY id", list).getValues(0, UUID.class); }
}
