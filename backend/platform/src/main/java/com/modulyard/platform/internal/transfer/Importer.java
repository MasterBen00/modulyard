package com.modulyard.platform.internal.transfer;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.MoveIn;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.records.RecordFields;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adds one row at a time. The row and the note of how far we got are saved together,
 * so an import that stops halfway carries on without adding anything twice.
 */
@Component
class Importer implements Jobs.Handler<Importer.Payload> {

    static final String KIND = "import";
    /** Stands for the column that says which rows make one record, such as an order number. */
    static final String SAME = "#same";

    record Payload(UUID runId) {}
    record Run(String type, String status, List<List<String>> rows, Map<Integer, String> mapping, int nextRow, MoveIn.From from, Map<String, String> fixed, boolean together, int columns) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final RecordFields fields;
    private final JsonMapper json;
    private final ByName names;
    private final MoveIns moves;

    Importer(DSLContext db, TransactionTemplate transaction, Records records, RecordFields fields, JsonMapper json, ByName names, MoveIns moves) {
        this.moves = moves;
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.fields = fields;
        this.json = json;
        this.names = names;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    Run lock(UUID id) {
        var run = db.resultQuery("SELECT record_type, status, rows::text, mapping::text, next_row, source, fixed::text, together, cardinality(headers) FROM platform.import_run WHERE id = ?::uuid AND user_id = ?::uuid FOR UPDATE",
                id, Actor.current().userId()).fetchOne(r -> new Run(r.get(0, String.class), r.get(1, String.class),
                        json.readValue(r.get(2, String.class), new TypeReference<>() {}), json.readValue(r.get(3, String.class), new TypeReference<>() {}), r.get(4, Integer.class),
                        r.get(5, String.class) == null ? null : moves.from(r.get(0, String.class), r.get(5, String.class)).orElse(null), json.readValue(r.get(6, String.class), new TypeReference<>() {}), r.get(7, Boolean.class), r.get(8, Integer.class)));
        if (run == null) throw Problem.notFound();
        return run;
    }

    @Override
    public void run(Payload payload) {
        var skipped = new BitSet();
        var run = transaction.execute(s -> {
            var waiting = lock(payload.runId());
            var problems = db.fetchSingle("SELECT problems::text FROM platform.import_run WHERE id = ?::uuid", payload.runId()).get(0, String.class);
            for (var problem : json.readTree(problems)) skipped.set(problem.get("row").asInt());
            return waiting;
        });
        if (!run.status().equals("running")) return;
        var kinds = kinds(run.type());
        var groups = groups(run);
        for (int i = run.nextRow(); i < run.rows().size(); i++) {
            int number = i;
            var rows = groups.get(i);
            if (rows == null || skipped.get(i)) {
                transaction.executeWithoutResult(s -> finishRow(payload.runId(), number, "created_ids = created_ids || ?::uuid[]", new UUID[0]));
                continue;
            }
            try {
                transaction.executeWithoutResult(s -> {
                    var created = create(run, rows, kinds);
                    finishRow(payload.runId(), number, "created_ids = created_ids || ?::uuid", created);
                });
            } catch (Problem problem) {
                transaction.executeWithoutResult(s -> finishRow(payload.runId(), number, "problems = problems || ?::jsonb",
                        json.writeValueAsString(problems(rows, problem, kinds))));
            }
        }
        transaction.executeWithoutResult(s -> db.execute("UPDATE platform.import_run SET status = 'done' WHERE id = ?::uuid", payload.runId()));
    }

    Map<String, Field> kinds(String type) {
        var kinds = new LinkedHashMap<String, Field>();
        fields.visible(type).forEach(f -> kinds.put(f.name(), f));
        return kinds;
    }

    UUID create(Run run, List<Integer> rows, Map<String, Field> kinds) {
        var input = values(run, rows, kinds);
        var extra = moves.extra(run.type()).orElse(null);
        var more = new LinkedHashMap<String, Object>();
        if (extra != null) for (var field : extra.fields()) {
            if (input.containsKey(field)) more.put(field, input.remove(field));
        }
        var created = records.create(run.type(), input);
        if (!more.isEmpty()) extra.save().accept(created, more);
        return created;
    }

    static List<Map<String, Object>> problems(List<Integer> rows, Problem problem, Map<String, Field> kinds) {
        var reasons = problem.fields().isEmpty() ? problem.getMessage() : problem.fields().entrySet().stream()
                .map(e -> title(e.getKey(), kinds) + ": " + e.getValue()).distinct().sorted().reduce((a, b) -> a + " " + b).orElse("");
        return rows.stream().map(r -> Map.<String, Object>of("row", r, "message", reasons)).toList();
    }

    private void finishRow(UUID run, int number, String change, Object value) {
        if (db.execute("UPDATE platform.import_run SET next_row = ?, " + change + " WHERE id = ?::uuid AND next_row = ?", number + 1, value, run, number) != 1) {
            throw new IllegalStateException("Another worker is running this import");
        }
    }

    private static String cell(Run run, int row, int column) {
        var cells = run.rows().get(row);
        return column < cells.size() ? cells.get(column).strip() : "";
    }

    /** One entry per record, keyed by its first row. */
    static Map<Integer, List<Integer>> groups(Run run) {
        if (run.together()) return Map.of(0, java.util.stream.IntStream.range(0, run.rows().size()).boxed().toList());
        var column = run.mapping().entrySet().stream().filter(e -> e.getValue().equals(SAME)).map(Map.Entry::getKey).findFirst().orElse(null);
        var groups = new LinkedHashMap<Integer, List<Integer>>();
        var same = new java.util.HashMap<String, List<Integer>>();
        for (int row = 0; row < run.rows().size(); row++) {
            var key = column == null ? "" : cell(run, row, column);
            if (key.isEmpty()) groups.put(row, List.of(row));
            else {
                var group = same.get(key);
                if (group == null) {
                    group = new ArrayList<>();
                    same.put(key, group);
                    groups.put(row, group);
                }
                group.add(row);
            }
        }
        return groups;
    }

    /** Turns "lines.2.itemId" into "Item". */
    private static String title(String path, Map<String, Field> kinds) {
        if (kinds.containsKey(path)) return kinds.get(path).title();
        var parts = path.split("[.]");
        var lines = kinds.get(parts[0]);
        return lines == null || parts.length != 3 ? path : lines.lines().stream().filter(f -> f.name().equals(parts[2])).map(Field::title).findFirst().orElse(path);
    }

    /** A field that has lines gives one line per row. The other fields take the first value there is. */
    private Map<String, Object> values(Run run, List<Integer> rows, Map<String, Field> kinds) {
        var values = new LinkedHashMap<String, Object>();
        for (int row : rows) {
            var texts = new LinkedHashMap<String, String>();
            run.mapping().forEach((column, name) -> {
                if (!name.equals(SAME) && !permitted(name, kinds)) throw Problem.invalid("You cannot import one of these fields.");
                var text = MoveIns.ours(run.from(), name, cell(run, row, column));
                if (!text.isEmpty() && !name.equals(SAME)) texts.put(name, tidy(field(name, kinds), text));
            });
            if (run.from() != null) run.from().instead().forEach((name, others) -> {
                if (!texts.containsKey(name)) others.stream().map(texts::get).filter(java.util.Objects::nonNull).findFirst().ifPresent(text -> texts.put(name, text));
            });
            // What is the same for every row does not make a line of its own.
            run.fixed().forEach((name, text) -> {
                if (!permitted(name, kinds)) throw Problem.invalid("You cannot import one of these fields.");
                int dot = dot(name, kinds);
                if (!text.isBlank() && (dot < 0 || texts.keySet().stream().anyMatch(n -> n.startsWith(name.substring(0, dot + 1))))) texts.putIfAbsent(name, text.strip());
            });
            var lines = new LinkedHashMap<String, Map<String, Object>>();
            texts.forEach((name, text) -> {
                var field = field(name, kinds);
                int dot = dot(name, kinds);
                if (dot < 0) values.computeIfAbsent(name, key -> value(run, field, text, name, name));
                else lines.computeIfAbsent(name.substring(0, dot), key -> new LinkedHashMap<>()).put(field.name(), value(run, field, text, name, name.substring(0, dot) + ".0." + field.name()));
            });
            lines.forEach((name, line) -> {
                @SuppressWarnings("unchecked") var all = (List<Object>) values.computeIfAbsent(name, key -> new ArrayList<Object>());
                all.add(line);
            });
        }
        return values;
    }

    private static boolean permitted(String name, Map<String, Field> kinds) {
        int dot = dot(name, kinds);
        if (dot < 0) return kinds.containsKey(name);
        var list = kinds.get(name.substring(0, dot));
        return list != null && list.lines().stream().anyMatch(f -> f.name().equals(name.substring(dot + 1))
                && (f.viewPermission() == null || Actor.current().can(f.viewPermission())));
    }

    /** Where the name of the list ends, or -1 for a field of the record itself. Custom fields have a dot in their name too. */
    private static int dot(String name, Map<String, Field> kinds) {
        return kinds.containsKey(name) ? -1 : name.indexOf('.');
    }

    private static Field field(String name, Map<String, Field> kinds) {
        int dot = dot(name, kinds);
        if (dot < 0) return kinds.get(name);
        return kinds.get(name.substring(0, dot)).lines().stream().filter(f -> f.name().equals(name.substring(dot + 1))).findFirst().orElseThrow();
    }

    /** Files write some things in their own way. */
    private static String tidy(Field field, String text) {
        return switch (field.kind()) {
            case DECIMAL, MONEY, WHOLE_NUMBER -> text.matches("-?\\d{1,3}(,\\d{2,3})+(\\.\\d+)?") ? text.replace(",", "") : text;
            case DATE -> text.matches("\\d{4}-\\d\\d-\\d\\d[ T].*") ? text.substring(0, 10) : text;
            case TEXT -> field.name().equals("countryCode") && text.length() > 2 ? COUNTRIES.getOrDefault(MoveIns.plain(text), text) : text;
            default -> text;
        };
    }

    private static final Map<String, String> COUNTRIES = java.util.Arrays.stream(java.util.Locale.getISOCountries())
            .collect(java.util.stream.Collectors.toMap(c -> MoveIns.plain(java.util.Locale.of("", c).getDisplayCountry(java.util.Locale.ENGLISH)), c -> c, (a, b) -> a));

    private Object value(Run run, Field field, String text, String name, String path) {
        if (field.kind() != Field.Kind.LINK) return text;
        // Chosen on the screen, not read from the file.
        if (text.equals(run.fixed().get(name)) && text.matches("[0-9a-f-]{36}")) return text;
        try {
            return names.link(field, text, path);
        } catch (Problem notThere) {
            if (ImportCheck.brought(field.linkTo(), text)) return null;
            var makes = run.from() == null ? null : run.from().makes().get(name);
            if (makes == null || !notThere.fields().getOrDefault(path, "").endsWith("was not found.")) throw notThere;
            var made = new LinkedHashMap<String, Object>();
            for (var part : makes) made.put(part, text);
            return records.create(field.linkTo(), made);
        }
    }

    List<List<Object>> problemRows(UUID id) {
        return transaction.execute(s -> {
            var row = db.fetchOne("SELECT headers, rows::text, problems::text FROM platform.import_run WHERE id = ?::uuid AND user_id = ?::uuid", id, Actor.current().userId());
            if (row == null) throw Problem.notFound();
            List<List<String>> rows = json.readValue(row.get(1, String.class), new TypeReference<>() {});
            var result = new ArrayList<List<Object>>();
            var headers = new ArrayList<Object>(List.of(row.get(0, String[].class)));
            headers.add("What to fix");
            result.add(headers);
            for (var problem : json.readTree(row.get(2, String.class))) {
                var line = new ArrayList<Object>(rows.get(problem.get("row").asInt()));
                while (line.size() < headers.size() - 1) line.add("");
                line.add(problem.get("message").asString());
                result.add(line);
            }
            return result;
        });
    }

    /** Whether nothing happened to it after the transaction that made it, in which a module may have changed it too. */
    private boolean untouched(String type, Rec record) {
        return record.version() == 1 || db.fetchSingle("SELECT updated_at = created_at FROM " + fields.type(type).table() + " WHERE id = ?::uuid", record.id()).get(0, Boolean.class);
    }

    /** Archives what the import added. Records changed since then are kept. */
    int undo(UUID id) {
        return transaction.execute(s -> {
            var run = lock(id);
            if (!run.status().equals("done")) throw Problem.conflict("Only a finished import can be undone, and only once.");
            int kept = 0;
            var extra = moves.extra(run.type()).orElse(null);
            for (var created : db.fetchSingle("SELECT created_ids FROM platform.import_run WHERE id = ?::uuid", id).get(0, UUID[].class)) {
                var record = records.lock(run.type(), created);
                if (!record.archived() && untouched(run.type(), record)) {
                    if (extra != null) extra.undo().accept(record);
                    records.archive(run.type(), created, true);
                }
                else kept++;
            }
            db.execute("UPDATE platform.import_run SET status = 'undone' WHERE id = ?::uuid", id);
            return kept;
        });
    }
}
