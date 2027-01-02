package com.modulyard.platform.internal.helper;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.KeptPrivate;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.records.RecordController;
import com.modulyard.platform.internal.records.SearchController;
import com.modulyard.platform.internal.records.Shown;
import com.modulyard.platform.internal.records.Types;
import com.modulyard.platform.internal.records.Values;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.ReportDrafts;
import com.modulyard.platform.reports.ReportRunner;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the AI helper can do: look things up as the person who asks, and suggest a change. It can change nothing by itself. */
@Component
class HelperTools {

    /** @param before null for a new record */
    record Line(String title, String before, String after) {}
    /** Whose suggestion it is: of a conversation in the app, or of the person's own assistant. */
    record From(UUID talk, UUID person, String assistant) {
        static From talk(UUID id) { return new From(id, null, null); }
    }

    private static final int LONGEST = 30_000, LONG_TEXT = 4_000;

    private final Records records;
    private final RecordController pages;
    private final SearchController search;
    private final Types types;
    private final ReportRunner reports;
    private final Company.Current companies;
    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final List<KeptPrivate> kept;
    private final ReportDrafts drafts;
    private final String webUrl;

    HelperTools(Records records, RecordController pages, SearchController search, Types types, ReportRunner reports, Company.Current companies, DSLContext db, TransactionTemplate transaction, JsonMapper json, List<KeptPrivate> kept, ObjectProvider<ReportDrafts> drafts, @org.springframework.beans.factory.annotation.Value("${modulyard.web-url}") String webUrl) {
        this.webUrl = webUrl.replaceAll("/+$", "");
        this.drafts = drafts.getIfAvailable();
        this.kept = kept;
        this.records = records;
        this.pages = pages;
        this.search = search;
        this.types = types;
        this.reports = reports;
        this.companies = companies;
        this.db = db;
        this.transaction = transaction;
        this.json = json;
    }

    // What it is told

    private static Map<String, Object> text(String about) { return Map.of("type", "string", "description", about); }
    private static Map<String, Object> list(Map<String, Object> of, String about) { return Map.of("type", "array", "items", of, "description", about); }
    private static Map<String, Object> object(String about) { return Map.of("type", "object", "description", about); }

    private static Map<String, Object> tool(String name, String about, Map<String, Object> properties, String... required) {
        return Map.of("name", name, "description", about, "properties", properties, "required", List.of(required));
    }

    /** Without the reports module nobody could open what it builds. */
    List<Map<String, Object>> all() {
        if (drafts == null) return always();
        var all = new ArrayList<>(always());
        all.add(tool("build_report", "Shows the person a report that they can keep under Reports, with its columns, groups, period and filters. Use it when they want a report that no finished one gives, or one to look at again. "
                + "You hear only which columns it has and how many rows. For an answer now, use add_up. " + drafts.howTo(), Map.of("name", text("What the report is called, in a few words."), "definition", object("The report.")), "name", "definition"));
        return all;
    }

    private static List<Map<String, Object>> always() {
        var filters = list(object("{\"field\", \"operator\", \"value\"}. Operators: is, not, contains, more, less, at_least, at_most, empty, filled, one_of. Dates are 2026-12-31. The value of a link is the id of the record."), "Only records that match all of these.");
        var type = text("The key of a record type, such as contacts.contact.");
        return List.of(
                tool("search", "Finds records of every type by words in their name or number. Use it when you do not know which type something is.", Map.of("text", text("At least two letters.")), "text"),
                tool("describe", "The fields and actions of one record type. Use it before you filter, add up or suggest a change, to know the field names.", Map.of("type", type), "type"),
                tool("find", "Lists records of one type, 50 at a time, with the number of all that match.", Map.of("type", type, "search", text("Words to look for."), "filters", filters,
                        "sort", text("A field name, with a minus sign in front for the highest or newest first."), "page", Map.of("type", "integer", "description", "Starts at 0."), "fields", list(text("A field name."), "Which fields to give. When left out, those of the list on the screen.")), "type"),
                tool("read", "Everything about one record: its fields, what was written and done, what belongs to it, and the actions that are possible now.", Map.of("type", type, "id", text("The id of the record.")), "type", "id"),
                tool("add_up", "Counts or adds up all matching records. Always use it for totals, not a list that you add up yourself.", Map.of("type", type, "filters", filters,
                        "by", list(object("{\"field\", \"step\"}. The step is for dates only: DAY, WEEK, MONTH, QUARTER or YEAR."), "One row for each value of these fields. Fields of lines are written like lines.itemId."),
                        "measures", list(object("{\"how\", \"field\"}. How is COUNT, SUM, AVERAGE, LOWEST or HIGHEST. COUNT has no field."), "What to work out.")), "type", "measures"),
                tool("list_reports", "The finished reports, such as profit and loss or stock value. Without a search it gives all keys and titles. With a search it also tells what each report found is about and which questions it asks.", Map.of("search", text("A word from the title, or the key of a report."))),
                tool("report", "Makes one report. For money and stock figures a report is more reliable than adding up records.", Map.of("key", text("The key of the report."), "answers", object("The answers by name of the question. A date that is left out is the start of this financial year, or today.")), "key"),
                tool("suggest_change", "Shows the person a change that they can accept or refuse. Nothing is changed before they accept it, and you hear in their next message what they chose. Use it only when they asked for something to be made or changed. For several changes, use it several times.",
                        Map.of("kind", Map.of("type", "string", "enum", List.of("CREATE", "CHANGE", "ACTION")), "type", type, "id", text("The record to change. Not for CREATE."), "action", text("The key of the action. Only for ACTION."),
                                "values", object("The fields to fill in or change, by name. Lines are a list of objects and replace all lines there are; give a line its id to keep it."), "title", text("What happens, in a few words, such as: Move the visit of Ms Lee to Friday.")), "kind", "type", "title"));
    }

    /** The lists this person may open. */
    String typeList() {
        return types.all().stream().filter(t -> !kept(t.key()) && Actor.current().can(t.key() + ".view")).map(t -> t.key() + ": " + t.pluralTitle()).collect(Collectors.joining("\n"));
    }

    // Looking things up

    /** Not inside a transaction. @return the answer as JSON; a problem says what was wrong */
    String use(From from, String tool, JsonNode in) {
        Object answer = switch (tool) {
            case "search" -> search.search(Map.of("text", need(in, "text"))).stream().filter(h -> !kept(h.type())).toList();
            case "describe" -> describe(type(in));
            case "find" -> find(type(in), in);
            case "read" -> read(type(in), id(in));
            case "add_up" -> records.totals(type(in).key(), new Records.Query(null, filters(type(in), in), null, false, 0, 50), by(type(in), in), measures(type(in), in));
            case "list_reports" -> listReports(in);
            case "report" -> report(in);
            case "suggest_change" -> suggest(from, in);
            case "build_report" -> build(from, in);
            default -> throw Problem.invalid("There is no tool called " + tool + ".");
        };
        var text = json.writeValueAsString(answer);
        return text.length() <= LONGEST ? text : text.substring(0, LONGEST) + " … This answer was cut. Ask for less, or for fewer fields.";
    }

    /** Said while it works. */
    static String doing(String tool, JsonNode in, Types types) {
        var type = in.path("type").asString("");
        var title = types.all().stream().filter(t -> t.key().equals(type)).map(t -> t.pluralTitle().toLowerCase(java.util.Locale.ROOT)).findFirst().orElse("the lists");
        return switch (tool) {
            case "search" -> "Searching";
            case "list_reports", "report" -> "Reading a report";
            case "add_up" -> "Adding up " + title;
            case "suggest_change" -> "Preparing a suggestion";
            case "build_report" -> "Building a report";
            default -> "Looking at " + title;
        };
    }

    private static String need(JsonNode in, String name) {
        var text = in.path(name).asString("").strip();
        if (text.isEmpty()) throw Problem.invalid("Give \"" + name + "\".");
        return text;
    }

    private static UUID id(JsonNode in) {
        try {
            return UUID.fromString(need(in, "id"));
        } catch (IllegalArgumentException e) {
            throw Problem.invalid("The id is not right. Find the record first.");
        }
    }

    private boolean kept(String key) { return kept.stream().anyMatch(k -> k.holds(key)); }

    private void open(String key) {
        if (kept(key)) throw Problem.notAllowed("This is private, so the app does not send it to you. The person can open it in the app.");
    }

    private RecordType type(JsonNode in) {
        var type = types.get(need(in, "type"));
        open(type.key());
        Actor.current().require(type.key() + ".view");
        return type;
    }

    /** Private fields, such as wages, are left out even for people who may see them: what the helper reads leaves the app. */
    private List<Field> open(RecordType type) {
        return transaction.execute(s -> types.fields(type).stream().filter(f -> f.viewPermission() == null).toList());
    }

    private Field field(RecordType type, String name) {
        int dot = name.startsWith("custom.") ? -1 : name.indexOf('.');
        var own = dot < 0 ? name : name.substring(0, dot);
        var found = open(type).stream().filter(f -> f.name().equals(own)).findFirst();
        if (dot >= 0) found = found.flatMap(f -> f.lines().stream().filter(l -> l.viewPermission() == null && l.name().equals(name.substring(dot + 1))).findFirst());
        return found.orElseThrow(() -> Problem.invalid("There is no field called " + name + ". Use \"describe\" to see the fields."));
    }

    private Map<String, Object> shown(Field f) {
        var one = new LinkedHashMap<String, Object>();
        one.put("name", f.name());
        one.put("title", f.title());
        one.put("kind", f.kind());
        if (f.required()) one.put("required", true);
        if (f.readOnly()) one.put("readOnly", true);
        if (f.linkTo() != null) one.put("linkTo", f.linkTo());
        if (!f.choices().isEmpty()) one.put("choices", f.choices().stream().collect(Collectors.toMap(Field.Choice::value, Field.Choice::title, (a, b) -> a, LinkedHashMap::new)));
        if (!f.lines().isEmpty()) one.put("fields", f.lines().stream().filter(l -> l.viewPermission() == null).map(this::shown).toList());
        return one;
    }

    private Object describe(RecordType type) {
        var actor = Actor.current();
        return Map.of("type", type.key(), "title", type.title(), "nameField", type.nameField(), "canCreate", type.creatable() && actor.can(type.key() + ".create"), "canChange", actor.can(type.key() + ".edit"),
                "fields", open(type).stream().map(this::shown).toList(), "actions", type.actions().stream().filter(a -> actor.can(a.permission())).map(a -> Map.of("key", a.key(), "title", a.title())).toList());
    }

    private List<Records.Filter> filters(RecordType type, JsonNode in) {
        var all = new ArrayList<Records.Filter>();
        for (var f : in.path("filters")) {
            field(type, need(f, "field"));
            all.add(new Records.Filter(need(f, "field"), need(f, "operator"), f.has("value") ? json.convertValue(f.get("value"), Object.class) : null));
        }
        return all;
    }

    private List<Records.By> by(RecordType type, JsonNode in) {
        var all = new ArrayList<Records.By>();
        for (var b : in.path("by")) {
            field(type, need(b, "field"));
            all.add(new Records.By(need(b, "field"), b.path("step").asString(null)));
        }
        return all;
    }

    private List<Records.Measure> measures(RecordType type, JsonNode in) {
        var all = new ArrayList<Records.Measure>();
        for (var m : in.path("measures")) {
            var of = m.path("field").asString(null);
            if (of != null) field(type, of);
            all.add(new Records.Measure(need(m, "how"), of));
        }
        return all;
    }

    private Object find(RecordType type, JsonNode in) {
        var open = open(type);
        var wanted = new java.util.LinkedHashSet<String>();
        for (var f : in.path("fields")) wanted.add(field(type, f.asString("")).name());
        var fields = open.stream().filter(f -> f.kind() != Kind.LINES && (wanted.isEmpty() ? f.inList() || f.name().equals(type.nameField()) : wanted.contains(f.name()))).toList();
        var sort = in.path("sort").asString(null);
        if (sort != null) field(type, sort.replaceFirst("^-", ""));
        var page = records.find(type.key(), new Records.Query(in.path("search").asString(null), filters(type, in), sort, false, Math.clamp(in.path("page").asInt(0), 0, 1_000), 50));
        return Map.of("total", page.total(), "records", page.rows().stream().map(r -> values(r, fields)).toList());
    }

    private Object read(RecordType type, UUID id) {
        var one = pages.get(type.key(), id);
        var all = new LinkedHashMap<String, Object>();
        all.put("record", values(one.record(), open(type)));
        if (one.lockReason() != null) all.put("cannotBeChangedBecause", one.lockReason());
        all.put("actions", one.actions());
        all.put("belongsToIt", transaction.execute(s -> pages.linked(type.key(), id)).stream().filter(l -> !kept(l.type())).toList());
        all.put("happened", transaction.execute(s -> pages.timeline(type.key(), id)).stream().filter(m -> !"RECORD".equals(m.kind()) || !kept(m.link().split("/")[2])).limit(60).toList());
        return all;
    }

    private static Map<String, Object> values(Rec record, List<Field> fields) {
        var all = new LinkedHashMap<String, Object>();
        all.put("id", record.id());
        if (record.archived()) all.put("archived", true);
        for (var f : fields) {
            var value = record.get(f.name());
            if (value == null || Boolean.FALSE.equals(value)) continue;
            if (f.kind() == Kind.LINES) {
                var hidden = f.lines().stream().filter(l -> l.viewPermission() != null).flatMap(l -> java.util.stream.Stream.of(l.name(), l.name() + "Label")).collect(Collectors.toSet());
                all.put(f.name(), record.lines(f.name()).stream().map(line -> line.entrySet().stream().filter(e -> e.getValue() != null && !hidden.contains(e.getKey())).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new))).toList());
            } else if (f.kind() == Kind.LINK) all.put(f.name(), Map.of("id", value, "name", String.valueOf(record.labels().get(f.name()))));
            else all.put(f.name(), value instanceof String text && text.length() > LONG_TEXT ? text.substring(0, LONG_TEXT) + " …" : value);
        }
        return all;
    }

    /** Everything about all reports together is longer than one answer may be, so the details come only for the ones searched for. */
    private Object listReports(JsonNode in) {
        var asked = in.path("search").asString("").strip().toLowerCase(java.util.Locale.ROOT);
        var words = asked.isEmpty() ? null : asked;
        var open = reports.all().stream().filter(r -> !kept(r.key()));
        if (words == null) return open.map(r -> Map.of("key", r.key(), "title", r.title())).toList();
        return open.filter(r -> (r.key() + " " + r.title() + " " + r.about()).toLowerCase(java.util.Locale.ROOT).contains(words))
                .map(r -> Map.of("key", r.key(), "title", r.title(), "about", r.about(), "questions", r.questions().stream().map(this::shown).toList())).toList();
    }

    private Object report(JsonNode in) {
        open(need(in, "key"));
        var given = new LinkedHashMap<String, String>();
        in.path("answers").properties().forEach(e -> given.put(e.getKey(), e.getValue().asString("")));
        var made = reports.make(need(in, "key"), given);
        var all = new LinkedHashMap<String, Object>();
        all.put("title", made.title());
        all.put("answers", made.answers());
        all.put("columns", made.result().columns().stream().map(Report.Column::title).toList());
        all.put("rows", made.result().rows().stream().limit(300).map(Report.Row::values).toList());
        if (made.result().rows().size() > 300) all.put("cut", "Only the first 300 of " + made.result().rows().size() + " rows are here.");
        if (made.result().note() != null) all.put("note", made.result().note());
        if (made.result().problem() != null) all.put("problem", made.result().problem());
        return all;
    }

    // Suggesting

    UUID saveReport(String name, String definition) { return drafts.save(name, json.readTree(definition)); }

    private Object build(From from, JsonNode in) {
        if (drafts == null) throw Problem.invalid("This app has no reports.");
        var name = need(in, "name");
        if (name.length() > 120) throw Problem.invalid("Make the name shorter.");
        var definition = in.path("definition");
        open(type(definition.path("source").isMissingNode() ? json.createObjectNode() : json.createObjectNode().put("type", definition.path("source").asString(""))).key());
        var draft = drafts.tryOut(definition);
        var id = transaction.execute(s -> db.fetchSingle("INSERT INTO platform.helper_suggestion (company_id, talk_id, user_id, assistant, kind, record_type, title, given, shown) VALUES (?::uuid, ?::uuid, ?::uuid, ?, 'REPORT', 'reports.saved', ?, ?::jsonb, ?::jsonb) RETURNING id",
                Actor.current().requireCompany(), from.talk(), from.person(), from.assistant(), name, json.writeValueAsString(definition), json.writeValueAsString(draft.parts().stream().map(p -> new Line(p.title(), null, p.text())).toList())).get(0, UUID.class));
        return shown(from, id, Map.of("columns", draft.columns(), "rows", draft.rows()));
    }

    /** Tries a new or changed record and takes it back at once, so that the person only sees what will work. */
    private Object suggest(From from, JsonNode in) {
        var type = type(in);
        var kind = need(in, "kind");
        var title = need(in, "title");
        if (title.length() > 200) throw Problem.invalid("Make the title shorter.");
        Map<String, Object> values = in.path("values").isObject() ? json.convertValue(in.get("values"), new TypeReference<LinkedHashMap<String, Object>>() {}) : Map.of();
        for (var name : values.keySet()) if (field(type, name).readOnly()) throw Problem.invalid(name + " is set by the app and cannot be filled in.");
        UUID id = kind.equals("CREATE") ? null : id(in);
        var action = kind.equals("ACTION") ? need(in, "action") : null;
        var now = id == null ? null : pages.get(type.key(), id);
        var lines = new ArrayList<Line>();
        switch (kind) {
            case "CREATE" -> {
                if (!type.creatable()) throw Problem.notAllowed("These records are made by the app itself.");
                Actor.current().require(type.key() + ".create");
            }
            case "CHANGE" -> { if (values.isEmpty()) throw Problem.invalid("Say in \"values\" what to change."); }
            case "ACTION" -> {
                var found = now.actions().stream().filter(a -> a.key().equals(action)).findFirst().orElseThrow(() -> Problem.invalid("This action is not possible now. Possible: " + now.actions().stream().map(RecordController.ActionView::key).toList()));
                lines.add(new Line("Action", null, found.title()));
                if (!values.isEmpty()) throw Problem.invalid("An action takes no values. Suggest the change first.");
            }
            default -> throw Problem.invalid("The kind is CREATE, CHANGE or ACTION.");
        }
        for (var e : values.entrySet()) lines.add(line(type, field(type, e.getKey()), e.getValue(), now == null ? null : now.record()));
        if (action == null) tryOut(type, id, now, values);
        var made = transaction.execute(s -> db.fetchSingle("""
                INSERT INTO platform.helper_suggestion (company_id, talk_id, user_id, assistant, kind, record_type, record_id, version, action, title, given, shown)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?::uuid, ?, ?, ?, ?::jsonb, ?::jsonb) RETURNING id""",
                Actor.current().requireCompany(), from.talk(), from.person(), from.assistant(), kind, type.key(), id, now == null ? null : now.record().version(), action, title, json.writeValueAsString(values), json.writeValueAsString(lines)).get(0, UUID.class));
        return shown(from, made, Map.of());
    }

    /** In the app the person sees it at once. Somebody who talks to their own assistant has to open it. */
    private Map<String, Object> shown(From from, UUID id, Map<String, Object> more) {
        var all = new LinkedHashMap<String, Object>(more);
        if (from.talk() != null) all.put("shown", "The person sees the suggestion now and has not decided yet.");
        else {
            all.put("suggestion", id);
            all.put("link", webUrl + "/assistants?open=" + id);
            all.put("next", "Nothing has changed yet. Give the person this link. There they see exactly what will happen and accept or refuse it. Use suggestion_status to learn what they chose.");
        }
        return all;
    }

    private void tryOut(RecordType type, UUID id, RecordController.One now, Map<String, Object> values) {
        try {
            transaction.executeWithoutResult(s -> {
                s.setRollbackOnly();
                if (id == null) records.create(type.key(), values);
                else records.change(type.key(), id, now.record().version(), values);
            });
        } catch (Problem p) {
            throw p.fields().isEmpty() ? p : Problem.invalid(p.fields().entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining(" ")));
        } catch (DataAccessException | org.jooq.exception.DataAccessException e) {
            throw Problem.invalid("This cannot be saved. Check the values.");
        }
    }

    private Line line(RecordType type, Field f, Object raw, Rec before) {
        if (f.kind() != Kind.LINES) return new Line(f.title(), before == null ? null : Shown.text(companies.get(), f, before.get(f.name()), before.labels().get(f.name())), text(f, raw));
        if (!(raw instanceof List<?> rows)) throw Problem.invalid(f.name() + " must be a list.");
        return new Line(f.title(), before == null ? null : before.lines(f.name()).stream().map(l -> lineText(f, l)).collect(Collectors.joining("\n")), rows.stream().map(l -> {
            if (!(l instanceof Map<?, ?> row)) throw Problem.invalid(f.name() + " must be a list of objects.");
            return lineText(f, row);
        }).collect(Collectors.joining("\n")));
    }

    private String lineText(Field f, Map<?, ?> row) {
        for (var key : row.keySet()) {
            if (!key.equals("id") && !String.valueOf(key).endsWith("Label") && f.lines().stream().noneMatch(l -> l.name().equals(key) && l.viewPermission() == null)) throw Problem.invalid("Lines have no field called " + key + ".");
        }
        return f.lines().stream().filter(l -> l.viewPermission() == null && row.get(l.name()) != null).map(l -> l.title() + ": " + text(l, row.get(l.name()))).collect(Collectors.joining(", "));
    }

    private String text(Field f, Object raw) {
        try {
            var value = Values.read(f, raw);
            return Shown.text(companies.get(), f, value, value instanceof UUID id ? name(f.linkTo(), id) : null);
        } catch (Values.Wrong e) {
            throw Problem.invalid(f.name() + ": " + e.getMessage());
        }
    }

    private String name(String linkTo, UUID id) {
        var sql = switch (linkTo) {
            case Field.MEMBER -> "SELECT u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND m.active AND u.id = ?::uuid";
            case Field.ROLE -> "SELECT name FROM platform.role WHERE id = ?::uuid";
            default -> null;
        };
        if (sql == null) return String.valueOf(records.get(linkTo, id).get(types.get(linkTo).nameField()));
        var row = transaction.execute(s -> db.fetchOne(sql, id));
        if (row == null) throw Problem.notFound();
        return row.get(0, String.class);
    }
}
