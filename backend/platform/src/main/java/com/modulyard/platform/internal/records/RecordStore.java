package com.modulyard.platform.internal.records;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.RecordScope;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds SQL from record types. Table and column names come only from our own definitions,
 * or from custom field keys that the database limits to lowercase letters, digits and underscores.
 * Everything a person types is passed as a separate value, never placed in the SQL text.
 */
@Component
class RecordStore implements Records {

    private static final int MAX_LINES = 500;

    private final DSLContext db;
    private final Types types;
    private final History history;
    private final JsonMapper json;
    private final org.springframework.context.ApplicationEventPublisher events;

    RecordStore(DSLContext db, Types types, History history, JsonMapper json, org.springframework.context.ApplicationEventPublisher events) {
        this.db = db;
        this.types = types;
        this.history = history;
        this.json = json;
        this.events = events;
    }

    private static final class Sql {
        final StringBuilder text = new StringBuilder();
        final List<Object> values = new ArrayList<>();

        Sql add(String sql, Object... more) {
            text.append(sql);
            values.addAll(java.util.Arrays.asList(more));
            return this;
        }
    }

    // Reading

    @Override
    @Transactional(readOnly = true)
    public Page find(String typeKey, Query query) { return find(typeKey, query, List.of()); }

    @Override
    @Transactional(readOnly = true)
    public List<Field> fields(String type, Collection<String> also) {
        Actor.current().require(type + ".view");
        return withLinked(visible(types.fields(types.get(type))), also.stream());
    }

    private static Stream<String> names(Query query) {
        var sort = query.sort() == null ? "" : query.sort().startsWith("-") ? query.sort().substring(1) : query.sort();
        return Stream.concat(query.filters().stream().map(Filter::field), Stream.of(sort));
    }

    /** Adds the fields that are written as "contactId>city" or "lines.itemId>brandId". What a field needs to read itself is kept in linesTable. */
    private List<Field> withLinked(List<Field> fields, Stream<String> names) {
        var wanted = names.filter(n -> n != null && n.indexOf('>') > 0).distinct().toList();
        if (wanted.isEmpty()) return fields;
        var all = new ArrayList<>(fields);
        for (var name : wanted) {
            var lines = Records.linesIn(name);
            var own = lines == null ? name : name.substring(lines.length() + 1);
            if (lines == null) {
                all.add(linked(fields, own, "t"));
                continue;
            }
            for (int i = 0; i < all.size(); i++) {
                var f = all.get(i);
                if (f.kind() != Kind.LINES || !f.name().equals(lines)) continue;
                var more = new ArrayList<>(f.lines());
                more.add(linked(visible(f.lines()), own, "x"));
                all.set(i, new Field(f.name(), f.title(), f.kind(), f.required(), f.readOnly(), f.search(), f.inList(), f.choices(), f.linkTo(), f.linkWhere(), f.viewPermission(), f.linesTable(), more, f.custom(), f.start(), f.only(), f.formula()));
            }
        }
        return all;
    }

    private Field linked(List<Field> fields, String name, String from) {
        int at = name.indexOf('>');
        var base = fields.stream().filter(f -> f.name().equals(name.substring(0, at)) && f.kind() == Kind.LINK && !Field.MEMBER.equals(f.linkTo()) && !Field.ROLE.equals(f.linkTo())).findFirst().orElseThrow(() -> Problem.invalid("There is no field called " + name + " here."));
        var target = types.get(base.linkTo());
        // Somebody who sees only some of them would learn about the others here.
        if (Actor.current().scopeOf(target.key() + ".view").orElse(null) != Scope.ALL) throw Problem.invalid("You may not see all " + target.pluralTitle().toLowerCase(java.util.Locale.ROOT) + ", so this cannot use them.");
        var field = visible(types.fields(target)).stream().filter(f -> f.name().equals(name.substring(at + 1)) && !List.of(Kind.LINES, Kind.TAGS, Kind.LONG_TEXT, Kind.FILE).contains(f.kind())).findFirst().orElseThrow(() -> Problem.invalid("There is no field called " + name + " here."));
        var read = "(SELECT " + expression(field).replace("t.", "l.") + " FROM " + target.source() + " l WHERE l.id = " + (from.equals("x") ? "x." + base.column() : expression(base)) + ")";
        return new Field(name, field.title() + " (" + base.title().toLowerCase(java.util.Locale.ROOT) + ")", field.kind(), false, true, false, true, field.choices(), field.linkTo(), null, null, read, List.of(), false, null, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Page find(String typeKey, Query query, List<String> also) {
        var type = types.get(typeKey);
        var scope = Actor.current().require(type.key() + ".view");
        var fields = withLinked(visible(types.fields(type)), Stream.concat(names(query), also.stream()));
        var where = where(type, fields, scope, query);
        long total = db.fetchSingle("SELECT count(*) FROM " + type.source() + " t" + where.text, where.values.toArray()).get(0, Long.class);
        var order = orderBy(type, fields, query.sort());
        if (total == 0) return new Page(List.of(), 0);
        var shown = fields.stream().filter(f -> f.kind() != Kind.LINES).toList();
        var sql = select(type, shown).add(where.text.toString(), where.values.toArray())
                .add(order).add(" LIMIT ? OFFSET ?", Math.clamp(query.size(), 1, 500), (long) query.page() * query.size());
        return new Page(db.fetch(sql.text.toString(), sql.values.toArray()).map(r -> record(shown, r)), total);
    }

    @Override
    @Transactional(readOnly = true)
    public void each(String typeKey, Query query, java.util.function.Consumer<Rec> what) {
        groupsOf(typeKey, query, groups -> groups.forEachRemaining(g -> g.forEach(what)));
    }

    @Override
    @Transactional(readOnly = true)
    public void groupsOf(String typeKey, Query query, java.util.function.Consumer<java.util.Iterator<List<Rec>>> what) {
        var type = types.get(typeKey);
        var scope = Actor.current().require(type.key() + ".view");
        var fields = withLinked(visible(types.fields(type)), names(query));
        var where = where(type, fields, scope, query);
        var shown = fields.stream().filter(f -> f.kind() != Kind.LINES).toList();
        var sql = select(type, shown).add(where.text.toString(), where.values.toArray()).add(orderBy(type, fields, query.sort()));
        try (var rows = db.resultQuery(sql.text.toString(), sql.values.toArray()).fetchSize(500).fetchLazy()) {
            what.accept(new java.util.Iterator<>() {
                @Override public boolean hasNext() { return rows.hasNext(); }
                @Override public List<Rec> next() { return rows.fetchNext(500).map(r -> record(shown, r)); }
            });
        }
    }

    /** The first few with these words, for the search over every list. Only their names, and nothing is counted. */
    @Transactional(readOnly = true)
    public List<Rec> named(RecordType type, String text, int most) {
        var scope = Actor.current().require(type.key() + ".view");
        var fields = visible(types.fields(type));
        var name = fields.stream().filter(f -> f.name().equals(type.nameField())).toList();
        if (name.isEmpty() || fields.stream().noneMatch(Field::search)) return List.of();
        var where = where(type, fields, scope, new Query(text, List.of(), null, false, 0, most));
        var names = select(type, name);
        // Found first and sorted afterwards. Otherwise a rare word makes the database read the whole list in its order. A word that is nearly everywhere ends early.
        var sql = new Sql().add("WITH found AS MATERIALIZED (SELECT t.id FROM " + type.source() + " t").add(where.text.toString(), where.values.toArray()).add(" LIMIT 2000) ")
                .add(names.text.toString(), names.values.toArray()).add(" WHERE t.id IN (SELECT id FROM found)").add(orderBy(type, fields, null)).add(" LIMIT ?", most);
        return db.fetch(sql.text.toString(), sql.values.toArray()).map(r -> record(name, r));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Group> groups(String typeKey, Query query, String fieldName) {
        var type = types.get(typeKey);
        var scope = Actor.current().require(type.key() + ".view");
        var fields = withLinked(visible(types.fields(type)), Stream.concat(names(query), Stream.of(fieldName)));
        var field = fields.stream().filter(f -> f.name().equals(fieldName) && (f.kind() == Kind.CHOICE || f.kind() == Kind.LINK || f.kind() == Kind.YES_NO))
                .findFirst().orElseThrow(() -> Problem.invalid("This list cannot be grouped by this column."));
        var where = where(type, fields, scope, query);
        var label = field.kind() == Kind.LINK ? label(field, "g.value") : "NULL::text";
        var groups = new ArrayList<>(db.resultQuery("SELECT g.value, " + label + ", g.n FROM (SELECT " + expression(field) + " AS value, count(*) AS n FROM "
                + type.source() + " t" + where.text + " GROUP BY 1) g ORDER BY 2, 1 LIMIT 500", where.values.toArray())
                .fetch(r -> new Group(r.get(0, Values.javaType(field)), r.get(1, String.class), r.get(2, Long.class))));
        if (field.kind() == Kind.CHOICE) {
            var order = field.choices().stream().map(Field.Choice::value).toList();
            groups.sort(java.util.Comparator.comparingInt(g -> g.value() == null ? Integer.MAX_VALUE : order.indexOf(g.value())));
        }
        return groups;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Field> fields(String type) {
        Actor.current().require(type + ".view");
        return visible(types.fields(types.get(type)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Total> totals(String typeKey, Query query, List<By> by, List<Measure> measures) {
        var type = types.get(typeKey);
        var scope = Actor.current().require(type.key() + ".view");
        var fields = withLinked(visible(types.fields(type)), Stream.concat(names(query), Stream.concat(by.stream().map(By::field), measures.stream().map(Measure::field))));
        if (by.size() > 3 || measures.isEmpty() || measures.size() > 8) throw Problem.invalid("Choose at most 3 ways to group and between 1 and 8 amounts.");
        var used = java.util.stream.Stream.concat(by.stream().map(By::field), measures.stream().map(Measure::field)).map(Records::linesIn).filter(java.util.Objects::nonNull).distinct().toList();
        if (used.size() > 1) throw Problem.invalid("Use one kind of line at a time.");
        var lines = used.isEmpty() ? null : fields.stream().filter(f -> f.name().equals(used.getFirst()) && f.kind() == Kind.LINES).findFirst().orElseThrow(() -> Problem.invalid("There are no lines called " + used.getFirst() + "."));

        var inner = new ArrayList<String>();
        var outer = new ArrayList<String>();
        var groups = new ArrayList<Field>();
        for (int i = 0; i < by.size(); i++) {
            var field = chosen(fields, lines, by.get(i).field());
            if (field.kind() == Kind.LINES || field.kind() == Kind.TAGS || field.kind() == Kind.LONG_TEXT || field.kind() == Kind.FILE) throw Problem.invalid(field.title() + " cannot be used to group.");
            var value = part(lines, field, by.get(i).field());
            if (field.kind() == Kind.MOMENT) value = "(" + value + " AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date";
            var step = by.get(i).step();
            if (step != null) {
                if (field.kind() != Kind.DATE && field.kind() != Kind.MOMENT || !List.of("DAY", "WEEK", "MONTH", "QUARTER", "YEAR").contains(step)) throw Problem.invalid(field.title() + " cannot be grouped like that.");
                value = "date_trunc('" + step + "', " + value + ")::date";
            }
            inner.add(value + " AS k" + i);
            outer.add("g.k" + i);
            outer.add(field.kind() == Kind.LINK ? label(field, "g.k" + i) : "NULL::text");
            groups.add(field);
        }
        for (int i = 0; i < measures.size(); i++) {
            var m = measures.get(i);
            if (m.how().equals("COUNT")) inner.add("count(DISTINCT t.id)::numeric AS m" + i);
            else {
                var field = chosen(fields, lines, m.field());
                if (!List.of(Kind.MONEY, Kind.DECIMAL, Kind.WHOLE_NUMBER).contains(field.kind())) throw Problem.invalid(field.title() + " is not an amount.");
                if (lines != null && !m.field().startsWith(lines.name() + ".")) throw Problem.invalid(field.title() + " belongs to the whole record, so it cannot be split over its lines.");
                var how = switch (m.how()) { case "SUM" -> "sum"; case "AVERAGE" -> "avg"; case "LOWEST" -> "min"; case "HIGHEST" -> "max"; default -> throw Problem.invalid("This sum is not known: " + m.how()); };
                inner.add(how + "(" + part(lines, field, m.field()) + ")::numeric AS m" + i);
            }
            outer.add("g.m" + i);
        }
        var keys = java.util.stream.IntStream.range(0, by.size()).mapToObj(i -> String.valueOf(i + 1)).collect(Collectors.joining(", "));
        var where = where(type, fields, scope, query);
        var sql = "SELECT " + String.join(", ", outer) + " FROM (SELECT " + String.join(", ", inner) + " FROM " + type.source() + " t" + (lines == null ? "" : " JOIN " + lines.linesTable() + " x ON x.parent_id = t.id")
                + where.text + (by.isEmpty() ? "" : " GROUP BY " + keys) + ") g LIMIT " + MOST_TOTALS;
        return db.resultQuery(sql, where.values.toArray()).fetch(r -> {
            var values = new ArrayList<Object>();
            var labels = new ArrayList<String>();
            for (int i = 0; i < groups.size(); i++) {
                var field = groups.get(i);
                values.add(r.get(i * 2, field.kind() == Kind.MOMENT ? java.time.LocalDate.class : Values.javaType(field)));
                labels.add(r.get(i * 2 + 1, String.class));
            }
            var amounts = new ArrayList<java.math.BigDecimal>();
            for (int i = 0; i < measures.size(); i++) amounts.add(r.get(groups.size() * 2 + i, java.math.BigDecimal.class));
            return new Total(values, labels, amounts);
        });
    }

    private static Field chosen(List<Field> fields, Field lines, String name) {
        var own = lines != null && name != null && name.startsWith(lines.name() + ".") ? name.substring(lines.name().length() + 1) : null;
        return (own == null ? fields : visible(lines.lines())).stream().filter(f -> f.name().equals(own == null ? name : own)).findFirst().orElseThrow(() -> Problem.invalid("There is no field called " + name + " here."));
    }

    private static String inLine(Field field) { return field.linesTable() != null ? field.linesTable() : "x." + field.column(); }

    /** The column in t, or in x for a field of the lines. */
    private static String part(Field lines, Field field, String name) {
        return lines != null && name.startsWith(lines.name() + ".") ? inLine(field) : expression(field);
    }

    @Override
    // Nothing was changed, so the caller may go on without a record it may not see.
    @Transactional(readOnly = true, noRollbackFor = Problem.class)
    public Rec get(String typeKey, UUID id) {
        var type = types.get(typeKey);
        return one(type, id, ".view", false, visible(types.fields(type)));
    }

    // On its own it needs a transaction as well: without one the database shows no rows of any company.
    @Override
    @Transactional(readOnly = true)
    public void need(String type, UUID id, String right) { Records.super.need(type, id, right); }

    @Override
    @Transactional(readOnly = true)
    public boolean reaches(String typeKey, UUID id, String right) {
        var type = types.get(typeKey);
        var scope = Actor.current().scopeOf(typeKey + right).orElse(null);
        return scope == Scope.ALL || scope != null && load(type, id, scope, false, List.of()) != null;
    }

    @Override
    @Transactional(readOnly = true)
    public RecordType type(String key) { return types.get(key); }

    @Override
    @Transactional
    public Rec lock(String typeKey, UUID id) {
        var type = types.get(typeKey);
        return one(type, id, ".view", true, types.fields(type));
    }

    private Rec one(RecordType type, UUID id, String permission, boolean lock, List<Field> fields) {
        var scope = Actor.current().require(type.key() + permission);
        var record = load(type, id, scope, lock, fields);
        if (record == null) throw Problem.notFound();
        return record;
    }

    private Rec load(RecordType type, UUID id, Scope scope, boolean lock, List<Field> fields) {
        var single = fields.stream().filter(f -> f.kind() != Kind.LINES).toList();
        var sql = select(type, single).add(" WHERE t.id = ?::uuid", id);
        addScope(sql, scope);
        if (lock) sql.add(" FOR UPDATE OF t");
        var row = db.fetchOne(sql.text.toString(), sql.values.toArray());
        if (row == null) return null;
        var record = record(single, row);
        for (var field : fields) if (field.kind() == Kind.LINES) record.values().put(field.name(), readLines(field, id));
        return record;
    }

    private List<Map<String, Object>> readLines(Field field, UUID parent) {
        var sql = new Sql().add("SELECT t.id");
        columns(sql, field.lines());
        sql.add(" FROM " + field.linesTable() + " t WHERE t.parent_id = ?::uuid ORDER BY t.position", parent);
        return db.fetch(sql.text.toString(), sql.values.toArray()).map(r -> {
            var line = new LinkedHashMap<String, Object>();
            line.put("id", r.get("id", UUID.class));
            for (var f : field.lines()) {
                line.put(f.name(), r.get(f.name(), Values.javaType(f)));
                if (f.kind() == Kind.LINK && line.get(f.name()) != null) line.put(f.name() + "Label", r.get(f.name() + "__label", String.class));
            }
            return line;
        });
    }

    private Sql select(RecordType type, List<Field> fields) {
        var sql = new Sql().add("SELECT t.id, t.version, t.archived_at IS NOT NULL AS archived");
        columns(sql, fields);
        return sql.add(" FROM " + type.source() + " t");
    }

    private void columns(Sql sql, List<Field> fields) {
        for (var field : fields) {
            sql.add(", " + expression(field) + " AS \"" + field.name() + "\"");
            if (field.kind() == Kind.LINK) sql.add(", " + label(field, expression(field)) + " AS \"" + field.name() + "__label\"");
        }
    }

    private static String expression(Field field) {
        if (field.kind() != Kind.LINES && field.linesTable() != null) return field.linesTable();
        if (!field.custom()) return "t." + field.column();
        return "(t.custom->>'" + field.name().substring("custom.".length()) + "')::" + Values.sqlType(field);
    }

    private String label(Field field, String id) {
        if (field.linkTo().equals(Field.MEMBER)) return "(SELECT l.name FROM platform.app_user l WHERE l.id = " + id + ")";
        if (field.linkTo().equals(Field.ROLE)) return "(SELECT l.name FROM platform.role l WHERE l.id = " + id + ")";
        var target = types.get(field.linkTo());
        return "(SELECT l." + target.field(target.nameField()).column() + "::text FROM " + target.source() + " l WHERE l.id = " + id + ")";
    }

    private static Rec record(List<Field> fields, org.jooq.Record row) {
        var values = new LinkedHashMap<String, Object>();
        var labels = new HashMap<String, String>();
        for (var field : fields) {
            values.put(field.name(), row.get(field.name(), Values.javaType(field)));
            if (field.kind() == Kind.LINK && values.get(field.name()) != null) labels.put(field.name(), row.get(field.name() + "__label", String.class));
        }
        return new Rec(row.get("id", UUID.class), row.get("version", Integer.class), row.get("archived", Boolean.class), values, labels);
    }

    private static List<Field> visible(List<Field> fields) {
        var actor = Actor.current();
        return fields.stream().filter(f -> f.viewPermission() == null || actor.can(f.viewPermission())).toList();
    }

    private Sql where(RecordType type, List<Field> fields, Scope scope, Query query) {
        var sql = new Sql().add(query.archived() ? " WHERE t.archived_at IS NOT NULL" : " WHERE t.archived_at IS NULL");
        addScope(sql, scope);
        if (query.search() != null && !query.search().isBlank()) {
            var searched = fields.stream().filter(Field::search).map(f -> "t." + f.column() + " ILIKE ?").toList();
            var pattern = "%" + likeText(query.search().strip()) + "%";
            if (searched.isEmpty()) throw Problem.invalid("This list cannot be searched.");
            sql.add(" AND (" + String.join(" OR ", searched) + ")", searched.stream().map(s -> pattern).toArray());
        }
        for (var filter : query.filters()) {
            if (filter == null || filter.field() == null || filter.operator() == null) throw Problem.invalid("A filter needs a field and an operator.");
            if (filter.field().equals("id")) {
                try {
                    var ids = (filter.value() instanceof Collection<?> many ? many : java.util.Collections.singletonList(filter.value())).stream().map(v -> (Object) UUID.fromString(String.valueOf(v))).toList();
                    sql.add(ids.isEmpty() ? " AND false" : " AND t.id IN (" + String.join(", ", java.util.Collections.nCopies(ids.size(), "?::uuid")) + ")", ids.toArray());
                } catch (IllegalArgumentException e) {
                    throw Problem.invalid("This is not the id of a record.");
                }
                continue;
            }
            var lines = fields.stream().filter(f -> f.kind() == Kind.LINES && filter.field().startsWith(f.name() + ".")).findFirst().orElse(null);
            var name = lines == null ? filter.field() : filter.field().substring(lines.name().length() + 1);
            var field = (lines == null ? fields : visible(lines.lines())).stream().filter(f -> f.name().equals(name) && f.kind() != Kind.LINES).findFirst()
                    .orElseThrow(() -> Problem.invalid("This list has no field called " + filter.field() + "."));
            // For lines: the record has at least one line like this.
            sql.add(lines == null ? " AND " : " AND EXISTS (SELECT 1 FROM " + lines.linesTable() + " x WHERE x.parent_id = t.id AND ");
            addFilter(sql, field, lines == null ? expression(field) : inLine(field), filter);
            if (lines != null) sql.add(")");
        }
        return sql;
    }

    private static String likeText(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static void addFilter(Sql sql, Field field, String column, Filter filter) {
        var type = Values.sqlType(field);
        try {
            switch (filter.operator()) {
                case "empty" -> sql.add(column + " IS NULL");
                case "filled" -> sql.add(column + " IS NOT NULL");
                case "contains" -> sql.add(column + "::text ILIKE ?", "%" + likeText(String.valueOf(filter.value())) + "%");
                case "one_of" -> {
                    var options = new ArrayList<Object>();
                    for (var value : filter.value() instanceof Collection<?> c ? c : java.util.Collections.singletonList(filter.value())) options.add(Values.read(field, value));
                    if (options.isEmpty()) sql.add("false");
                    else sql.add(column + " IN (" + options.stream().map(o -> "?::" + type).collect(Collectors.joining(", ")) + ")", options.toArray());
                }
                // For tags this means "has this tag".
                case "is" -> sql.add(column + (field.kind() == Kind.TAGS ? " && ?::" : " IS NOT DISTINCT FROM ?::") + type, Values.read(field, filter.value()));
                case "not" -> sql.add(column + " IS DISTINCT FROM ?::" + type, Values.read(field, filter.value()));
                case "more" -> sql.add(column + " > ?::" + type, Values.read(field, filter.value()));
                case "less" -> sql.add(column + " < ?::" + type, Values.read(field, filter.value()));
                case "at_least" -> sql.add(column + " >= ?::" + type, Values.read(field, filter.value()));
                case "at_most" -> sql.add(column + " <= ?::" + type, Values.read(field, filter.value()));
                default -> throw Problem.invalid("This filter is not known: " + filter.operator());
            }
        } catch (Values.Wrong e) {
            throw Problem.invalid(field.title() + ": " + e.getMessage());
        }
    }

    /** OWN: records you own. TEAM and BRANCH: owned by someone in your department or branch. */
    private static void addScope(Sql sql, Scope scope) {
        var filter = RecordScope.forOwner("t", scope, Actor.current().userId());
        sql.add(filter.sql(), filter.parameters().toArray());
    }

    private static String orderBy(RecordType type, List<Field> fields, String wanted) {
        var sort = wanted == null || wanted.isBlank() ? type.sort() : wanted;
        boolean down = sort.startsWith("-");
        var name = down ? sort.substring(1) : sort;
        var field = fields.stream().filter(f -> f.name().equals(name) && f.kind() != Kind.LINES).findFirst()
                .orElseThrow(() -> Problem.invalid("This list cannot be sorted by " + name + "."));
        return " ORDER BY " + expression(field) + (down ? " DESC NULLS LAST, t.id DESC" : ", t.id");
    }

    // Saving

    @Override
    @Transactional
    public UUID create(String typeKey, Map<String, Object> input) {
        return create(typeKey, input, false);
    }

    @Override
    @Transactional
    public UUID make(String typeKey, Map<String, Object> input) {
        return create(typeKey, input, true);
    }

    private UUID create(String typeKey, Map<String, Object> input, boolean system) {
        var type = types.get(typeKey);
        var actor = Actor.current();
        actor.require(type.key() + ".create");
        var fields = types.fields(type);
        var values = new LinkedHashMap<String, Object>();
        for (var field : fields) if (field.kind() == Kind.YES_NO && !field.custom() && field.start() == null) values.put(field.name(), false);
        var draft = new Draft(null, values);
        read(fields, input, draft, system);
        for (var field : fields) {
            // What the form fills in, for those who send less through the API. Something left empty on purpose stays empty.
            if (field.start() == null || field.kind() == Kind.LINES || draft.get(field.name()) != null || (input.containsKey(field.name()) && !field.readOnly())) continue;
            try {
                draft.set(field.name(), Values.read(field, field.start().equals("TODAY") ? today() : field.start()));
            } catch (Values.Wrong e) {
                throw new IllegalStateException(type.key() + "." + field.name() + " starts with a value it does not accept: " + e.getMessage());
            }
        }
        for (var field : fields) if (field.kind() == Kind.YES_NO && !field.custom()) draft.setIfEmpty(field.name(), false);
        draft.setIfEmpty("ownerId", actor.userId());
        check(type, fields, draft);

        var columns = new ArrayList<>(List.of("company_id", "created_by", "custom"));
        var marks = new ArrayList<>(List.of("?::uuid", "?::uuid", "?::jsonb"));
        var bound = new ArrayList<Object>(java.util.Arrays.asList(actor.companyId(), actor.userId(), custom(fields, draft.values())));
        for (var field : fields) {
            if (field.custom() || field.kind() == Kind.LINES || draft.get(field.name()) == null) continue;
            columns.add(field.column());
            marks.add("?::" + Values.sqlType(field));
            bound.add(draft.get(field.name()));
        }
        if (type.part() != null) {
            columns.add("type_key");
            marks.add("?");
            bound.add(type.part());
        }
        var id = unique(fields, () -> db.fetchSingle("INSERT INTO " + type.table() + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", marks) + ") RETURNING id", bound.toArray()).get(0, UUID.class));
        for (var field : fields) if (field.kind() == Kind.LINES) writeLines(field, id, draft.lines(field.name()));
        history.add(type.key(), id, "created");
        type.afterSave().accept(load(type, id, Scope.ALL, false, fields));
        events.publishEvent(new RecordChanged(type.key(), id, "created"));
        return id;
    }

    private String today() {
        return com.modulyard.platform.Today.in(java.time.ZoneId.of(db.fetchSingle("SELECT time_zone FROM platform.company WHERE id = ?::uuid", Actor.current().requireCompany()).get(0, String.class))).toString();
    }

    @Override
    @Transactional
    public void change(String typeKey, UUID id, int version, Map<String, Object> input) {
        var type = types.get(typeKey);
        var fields = types.fields(type);
        var before = one(type, id, ".edit", true, fields);
        if (before.archived()) throw Problem.invalid("Restore this record before you change it.");
        type.lockReason(before).ifPresent(reason -> { throw Problem.invalid(reason); });
        if (before.version() != version) throw Problem.conflict("Someone else changed this record. Reload to see their version.");
        var draft = new Draft(before, copy(fields, before));
        read(fields, input, draft, false);
        for (var field : fields) if (!field.custom() && draft.get(field.name()) == null) {
            if (field.kind() == Kind.YES_NO) draft.set(field.name(), false);
            // A choice that cannot be empty goes back to its usual one, so the rules of the module find a choice.
            var start = field.kind() == Kind.CHOICE && !field.required() ? usual(type.table()).get(field.column()) : null;
            if (start != null && start.matches("'[A-Z0-9_]+'::text")) draft.set(field.name(), start.substring(1, start.indexOf('\'', 1)));
        }
        check(type, fields, draft);
        save(type, fields, before, draft.values(), "changed");
    }

    @Override
    @Transactional
    public void set(String typeKey, UUID id, Map<String, Object> input, String action) {
        var type = types.get(typeKey);
        var fields = types.fields(type);
        var before = load(type, id, Scope.ALL, true, fields);
        if (before == null) throw Problem.notFound();
        var draft = new Draft(before, copy(fields, before));
        read(fields, input, draft, true);
        stopOnProblems(draft);
        save(type, fields, before, draft.values(), action);
    }

    @Override
    @Transactional
    public void moveLinks(String target, UUID from, UUID to) {
        var link = Field.link("link", "Link", target);
        var changed = Map.of("Merged record", new History.Change(linkName(link, from), linkName(link, to)));
        var fields = types.fieldsOfAll();
        for (var type : types.all()) {
            for (var field : fields.apply(type)) {
                List<UUID> ids = List.of();
                if (field.kind() == Kind.LINK && field.linkTo().equals(target)) {
                    var set = field.custom() ? "custom = t.custom || jsonb_build_object('" + field.name().substring("custom.".length()) + "', ?::text)" : field.column() + " = ?::uuid";
                    ids = db.fetch("UPDATE " + type.table() + " t SET " + set + ", version = t.version + 1, updated_at = now() WHERE "
                            + (type.part() == null ? "" : "t.type_key = '" + type.part() + "' AND ") + expression(field) + " = ?::uuid RETURNING t.id", field.custom() ? to.toString() : to, from).getValues(0, UUID.class);
                } else if (field.kind() == Kind.LINES) {
                    var found = new LinkedHashSet<UUID>();
                    for (var f : field.lines()) if (f.kind() == Kind.LINK && f.linkTo().equals(target)) {
                        found.addAll(db.fetch("UPDATE " + field.linesTable() + " SET " + f.column() + " = ?::uuid WHERE " + f.column()
                                + " = ?::uuid RETURNING parent_id", to, from).getValues(0, UUID.class));
                    }
                    ids = List.copyOf(found);
                }
                for (var id : ids) history.add(type.key(), id, "changed", changed);
            }
        }
    }

    /** The lines are copied too. A rule may change them, and saving compares them with what was there before. */
    private static Map<String, Object> copy(List<Field> fields, Rec before) {
        var values = new LinkedHashMap<>(before.values());
        for (var field : fields) if (field.kind() == Kind.LINES && values.get(field.name()) != null) {
            var lines = new ArrayList<Map<String, Object>>();
            for (var line : before.lines(field.name())) lines.add(new LinkedHashMap<>(line));
            values.put(field.name(), lines);
        }
        return values;
    }

    private void save(RecordType type, List<Field> fields, Rec before, Map<String, Object> next, String action) {
        var sets = new ArrayList<String>();
        var bound = new ArrayList<Object>();
        var changes = new LinkedHashMap<String, History.Change>();
        boolean customChanged = false;
        for (var field : fields) {
            var from = before.get(field.name());
            var to = next.get(field.name());
            if (field.kind() == Kind.LINES) {
                if (!sameLines(field, before.lines(field.name()), next)) {
                    writeLines(field, before.id(), lines(next, field.name()));
                    changes.put(field.title(), new History.Change(before.lines(field.name()).size() + " lines", lines(next, field.name()).size() + " lines"));
                }
                continue;
            }
            if (Values.same(from, to)) continue;
            boolean hidden = field.viewPermission() != null;
            changes.put(field.title(), hidden ? new History.Change("hidden", "hidden")
                    : new History.Change(before.labels().getOrDefault(field.name(), text(from)), field.kind() == Kind.LINK ? linkName(field, to) : text(to)));
            if (field.custom()) customChanged = true;
            else if (to == null && usual(type.table()).containsKey(field.column())) sets.add(field.column() + " = " + usual(type.table()).get(field.column()));
            else {
                sets.add(field.column() + " = ?::" + Values.sqlType(field));
                bound.add(to);
            }
        }
        if (changes.isEmpty()) {
            if (action.equals("changed")) return;
            history.add(type.key(), before.id(), action);
            events.publishEvent(new RecordChanged(type.key(), before.id(), action));
            return;
        }
        if (customChanged) {
            sets.add("custom = custom || ?::jsonb");
            bound.add(custom(fields, next));
        }
        sets.add("version = version + 1");
        sets.add("updated_at = now()");
        bound.add(before.id());
        unique(fields, () -> db.execute("UPDATE " + type.table() + " SET " + String.join(", ", sets) + " WHERE id = ?::uuid", bound.toArray()));
        history.add(type.key(), before.id(), action, changes);
        type.afterSave().accept(load(type, before.id(), Scope.ALL, false, fields));
        events.publishEvent(new RecordChanged(type.key(), before.id(), action));
    }

    /** Most modules check this themselves. This is for the rest, and for two people who save the same thing at the same moment. */
    private <T> T unique(List<Field> fields, java.util.function.Supplier<T> write) {
        var once = once();
        try {
            return write.get();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // PostgreSQL hides the values because of company separation, but its own index names end like "_company_id_name_key".
            var rule = e.getMostSpecificCause() instanceof org.postgresql.util.PSQLException p && p.getServerErrorMessage() != null ? String.valueOf(p.getServerErrorMessage().getConstraint()) : "";
            for (var field : fields) {
                if (rule.matches(".*_company_id_" + field.column() + "_(key|idx\\d*)") || field.column() != null && field.column().equals(once.get(rule))) throw Problem.invalidField(field.name(), "Another record already has this.");
            }
            throw Problem.conflict("Another record like this exists already.");
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // A rule of the table that its module did not check first. Its name ends like "_days_ahead_check".
            if (!(e.getMostSpecificCause() instanceof org.postgresql.util.PSQLException p) || p.getServerErrorMessage() == null) throw e;
            if ("23502".equals(p.getSQLState())) for (var field : fields) if (field.column() != null && field.column().equals(p.getServerErrorMessage().getColumn())) throw Problem.invalidField(field.name(), "Fill this in.");
            if (!"23514".equals(p.getSQLState())) throw e;
            var rule = String.valueOf(p.getServerErrorMessage().getConstraint());
            for (var field : fields) if (field.column() != null && rule.matches(".*_" + field.column() + "_check\\d*")) throw Problem.invalidField(field.name(), "This value is not possible here.");
            throw e;
        }
    }

    private volatile Map<String, String> once;

    /** Rules by which one column may hold each value once in a company, by their name. Read before writing, because nothing can be read after a refusal. */
    private Map<String, String> once() {
        if (once == null) {
            var found = new java.util.HashMap<String, String>();
            var one = java.util.regex.Pattern.compile("\\(company_id, (?:lower\\(|upper\\()?(\\w+)\\)+");
            for (var r : db.fetch("SELECT c.relname, pg_get_indexdef(i.indexrelid) FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid JOIN pg_namespace n ON n.oid = c.relnamespace WHERE i.indisunique AND n.nspname NOT LIKE 'pg\\_%'")) {
                var column = one.matcher(r.get(1, String.class));
                if (column.find()) found.put(r.get(0, String.class), column.group(1));
            }
            once = Map.copyOf(found);
        }
        return once;
    }

    private static String text(Object value) {
        return value instanceof String[] tags ? String.join(", ", tags) : value instanceof java.math.BigDecimal n ? n.stripTrailingZeros().toPlainString() : value == null ? null : value.toString();
    }

    private void read(List<Field> fields, Map<String, Object> input, Draft draft, boolean system) {
        var known = fields.stream().collect(Collectors.toMap(Field::name, f -> f));
        input.forEach((name, raw) -> {
            var field = known.get(name);
            if (field == null) {
                draft.problem(name, "This field does not exist.");
                return;
            }
            // A form may send read-only fields back. They are ignored, not trusted.
            if (!system && (field.readOnly() || (field.viewPermission() != null && !Actor.current().can(field.viewPermission())))) return;
            try {
                draft.set(name, field.kind() == Kind.LINES ? lines(field, raw, draft, system) : Values.read(field, raw));
            } catch (Values.Wrong e) {
                // What was saved before this was checked does not stop other changes.
                var old = draft.before() == null ? null : draft.before().get(name);
                if (old == null || !old.toString().equals(String.valueOf(raw))) draft.problem(name, e.getMessage());
            }
        });
    }

    private List<Map<String, Object>> lines(Field field, Object raw, Draft draft, boolean system) {
        var result = new ArrayList<Map<String, Object>>();
        if (raw == null) return result;
        if (!(raw instanceof Collection<?> rows) || rows.stream().anyMatch(r -> !(r instanceof Map))) {
            draft.problem(field.name(), "Send a list of lines.");
            return result;
        }
        if (rows.size() > MAX_LINES) draft.problem(field.name(), "Use at most " + MAX_LINES + " lines.");
        int number = 0;
        for (var row : rows) {
            var line = new LinkedHashMap<String, Object>();
            var old = row instanceof Map<?, ?> m && m.get("id") != null && draft.before() != null
                    ? draft.before().lines(field.name()).stream().filter(l -> l.get("id").toString().equals(m.get("id").toString())).findFirst().orElse(null) : null;
            if (old != null) line.put("id", old.get("id"));
            for (var f : field.lines()) {
                if (f.readOnly() && !system) {
                    line.put(f.name(), old == null ? null : old.get(f.name()));
                    continue;
                }
                var place = field.name() + "." + number + "." + f.name();
                try {
                    var value = row instanceof Map<?, ?> m ? Values.read(f, m.get(f.name())) : null;
                    if (value == null && f.required() && !f.readOnly()) draft.problem(place, "Fill this in.");
                    line.put(f.name(), value == null && f.kind() == Kind.YES_NO ? Boolean.FALSE : value);
                } catch (Values.Wrong e) {
                    draft.problem(place, e.getMessage());
                }
            }
            result.add(line);
            number++;
        }
        return result;
    }

    private void check(RecordType type, List<Field> fields, Draft draft) {
        stopOnProblems(draft);
        // Before the rules of the module, as these read the records behind the links.
        var checked = new java.util.HashSet<String>();
        checkLinks(fields, draft, checked);
        stopOnProblems(draft);
        try {
            type.beforeSave().accept(draft);
        } catch (RuntimeException e) {
            // Its rules may count on something that was left empty. Looking up an empty customer finds nothing, which helps nobody.
            if (e instanceof Problem p && p.status() != 404) throw e;
            missing(fields, draft);
            stopOnProblems(draft);
            throw e;
        }
        CustomFields.workOut(fields, draft);
        missing(fields, draft);
        checkLinks(fields, draft, checked);
        stopOnProblems(draft);
    }

    private static void missing(List<Field> fields, Draft draft) {
        for (var field : fields) {
            if (field.required() && draft.get(field.name()) == null && (field.only() == null || field.only().fits(draft.get(field.only().field())))) draft.problem(field.name(), "Fill this in.");
        }
    }

    /** @param checked what was found already, so nothing is asked twice */
    private void checkLinks(List<Field> fields, Draft draft, java.util.Set<String> checked) {
        for (var field : fields) {
            if (field.kind() == Kind.LINK) checkLinks(field, Map.of(field.name(), java.util.Optional.ofNullable(draft.link(field.name()))),
                    draft.before() == null ? null : draft.before().link(field.name()), draft, checked);
            if (field.kind() == Kind.LINES) for (var f : field.lines()) if (f.kind() == Kind.LINK) {
                var links = new LinkedHashMap<String, java.util.Optional<UUID>>();
                var lines = draft.lines(field.name());
                for (int i = 0; i < lines.size(); i++) links.put(field.name() + "." + i + "." + f.name(), java.util.Optional.ofNullable((UUID) lines.get(i).get(f.name())));
                checkLinks(f, links, null, draft, checked);
            }
        }
    }

    /** Row-level security hides other companies here, so a link can never point into one. */
    private void checkLinks(Field field, Map<String, java.util.Optional<UUID>> links, UUID unchanged, Draft draft, java.util.Set<String> checked) {
        var wanted = links.values().stream().flatMap(java.util.Optional::stream).filter(id -> !id.equals(unchanged) && !checked.contains(field.linkTo() + id)).collect(Collectors.toCollection(LinkedHashSet::new));
        if (wanted.isEmpty()) return;
        var ids = wanted.toArray(UUID[]::new);
        var found = field.linkTo().equals(Field.MEMBER)
                ? db.fetch("SELECT user_id FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ANY(?::uuid[])", (Object) ids)
                : db.fetch("SELECT id FROM " + (field.linkTo().equals(Field.ROLE) ? "platform.role" : types.get(field.linkTo()).source() + " l") + " WHERE id = ANY(?::uuid[])", (Object) ids);
        found.getValues(0, UUID.class).forEach(id -> checked.add(field.linkTo() + id));
        links.forEach((place, id) -> {
            if (id.isPresent() && !id.get().equals(unchanged) && !checked.contains(field.linkTo() + id.get())) draft.problem(place, "Choose one from the list.");
        });
    }

    private static void stopOnProblems(Draft draft) {
        if (!draft.problems().isEmpty()) throw Problem.invalidFields(draft.problems());
    }

    private String linkName(Field field, Object id) {
        if (id == null) return null;
        var sql = field.linkTo().equals(Field.MEMBER) ? "SELECT name FROM platform.app_user"
                : field.linkTo().equals(Field.ROLE) ? "SELECT name FROM platform.role"
                : "SELECT " + types.get(field.linkTo()).field(types.get(field.linkTo()).nameField()).column() + "::text FROM " + types.get(field.linkTo()).source() + " l";
        var row = db.fetchOne(sql + " WHERE id = ?::uuid", id);
        return row == null ? null : row.get(0, String.class);
    }

    private String custom(List<Field> fields, Map<String, Object> values) {
        var custom = new LinkedHashMap<String, Object>();
        for (var field : fields) if (field.custom()) custom.put(field.name().substring("custom.".length()), text(values.get(field.name())));
        return json.writeValueAsString(custom);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> lines(Map<String, Object> values, String name) {
        return (List<Map<String, Object>>) values.getOrDefault(name, List.of());
    }

    private static boolean sameLines(Field field, List<Map<String, Object>> before, Map<String, Object> next) {
        var after = lines(next, field.name());
        if (before.size() != after.size()) return false;
        for (int i = 0; i < before.size(); i++) for (var f : field.lines()) {
            if (!Values.same(before.get(i).get(f.name()), after.get(i).get(f.name()))) return false;
        }
        return true;
    }

    private final Map<String, Map<String, String>> usual = new java.util.concurrent.ConcurrentHashMap<>();

    /** Columns that cannot be empty, with the value the table gives them. A new record gets it for what was left empty, so a changed one does as well. */
    private Map<String, String> usual(String table) {
        return usual.computeIfAbsent(table, t -> db.fetch("SELECT a.attname, pg_get_expr(d.adbin, d.adrelid) FROM pg_attribute a JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum WHERE a.attrelid = ?::regclass AND a.attnotnull AND a.attgenerated = ''", t)
                .stream().collect(Collectors.toUnmodifiableMap(r -> r.get(0, String.class), r -> r.get(1, String.class))));
    }

    private void writeLines(Field field, UUID parent, List<Map<String, Object>> lines) {
        db.execute("DELETE FROM " + field.linesTable() + " WHERE parent_id = ?::uuid", parent);
        if (lines.isEmpty()) return;
        var columns = field.lines().stream().map(Field::column).collect(Collectors.joining(", "));
        var usual = usual(field.linesTable());
        var marks = field.lines().stream().map(f -> usual.containsKey(f.column()) ? "coalesce(?::" + Values.sqlType(f) + ", " + usual.get(f.column()) + ")" : "?::" + Values.sqlType(f)).collect(Collectors.joining(", "));
        var batch = db.batch("INSERT INTO " + field.linesTable() + " (id, company_id, parent_id, position, " + columns + ") VALUES (coalesce(?::uuid, uuidv7()), ?::uuid, ?::uuid, ?, " + marks + ")");
        int position = 0;
        for (var line : lines) {
            var bound = new ArrayList<Object>(java.util.Arrays.asList(line.get("id"), Actor.current().companyId(), parent, position++));
            for (var f : field.lines()) bound.add(line.get(f.name()));
            batch = batch.bind(bound.toArray());
        }
        batch.execute();
    }

    @Override
    @Transactional
    public void archive(String typeKey, UUID id, boolean archived) {
        var type = types.get(typeKey);
        var record = one(type, id, ".archive", true, types.fields(type));
        if (record.archived() == archived) return;
        if (type.lockReason(record).isPresent()) throw Problem.conflict(type.lockReason(record).get());
        if (archived) type.beforeArchive().accept(record);
        db.execute("UPDATE " + type.table() + " SET archived_at = CASE WHEN ? THEN now() END, version = version + 1, updated_at = now() WHERE id = ?::uuid", archived, id);
        history.add(type.key(), id, archived ? "archived" : "restored");
        events.publishEvent(new RecordChanged(type.key(), id, archived ? "archived" : "restored"));
    }

    @Override
    @Transactional
    public void act(String typeKey, UUID id, String actionKey) {
        var type = types.get(typeKey);
        var action = type.actions().stream().filter(a -> a.key().equals(actionKey)).findFirst().orElseThrow(Problem::notFound);
        Actor.current().require(action.permission());
        var record = lock(typeKey, id);
        if (!mayAct(typeKey, id, action)) throw Problem.notAllowed(Records.ONLY_OWN);
        if (record.archived() || !action.available().test(record)) throw Problem.conflict("This is no longer possible. Reload to see what changed.");
        action.run().accept(record);
    }

    /** Beside the right itself: whether it covers this record. A right for another kind of record says nothing about which. */
    boolean mayAct(String type, UUID id, RecordType.Action action) {
        if (action.startsNew() || !action.permission().startsWith(type + ".")) return true;
        var right = action.permission().substring(type.length());
        if (!right.equals(".create")) return reaches(type, id, right);
        // Adding has no limits of its own. What changes a record asks for the reach of changing, or at least that it is the own one.
        var scope = Actor.current().scopeOf(type + ".edit").orElse(Scope.OWN);
        return scope == Scope.ALL || load(types.get(type), id, scope, false, List.of()) != null;
    }
}
