package com.modulyard.platform.internal.connections;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.internal.access.PlatformModule;
import com.modulyard.platform.internal.access.Secrets;
import com.modulyard.platform.internal.records.RecordFields;
import com.modulyard.platform.internal.transfer.ByName;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps records here the same as a list of an outside service. When a value changed on both sides, ours stays and the item says so,
 * unless the company chose that theirs wins.
 */
@Component
class Syncs implements Jobs.Handler<Syncs.Payload>, Daily {

    static final String KIND = "connection.sync";
    private static final int MOST_PAGES = 1_000;

    /** @param runId a run that was started, or null for the planned one at this time; @param items only these, or null for all */
    record Payload(UUID syncId, UUID runId, OffsetDateTime planned, List<UUID> items) {}
    /** One rule. @param from the name of their value; @param fixed a text used when there is no value; @param words their words and ours */
    record Rule(String field, String from, String fixed, Map<String, String> words) {}
    /** An item comes in only when all of these are true. @param from the name of their value */
    record Condition(String from, String way, String value) {}
    record Setup(String feed, String recordType, List<Rule> mapping, String matchField, Integer everyMinutes, Integer version, List<Condition> conditions, Boolean theirsWin) {
        Setup { conditions = conditions == null ? List.of() : conditions; }
    }
    record Run(UUID id, String status, int added, int changed, int same, int failed, int leftOut, String error, OffsetDateTime startedAt, OffsetDateTime finishedAt) {}
    record View(UUID id, UUID connectionId, String service, String feed, String feedTitle, String recordType, List<Rule> mapping, String matchField, Integer everyMinutes, OffsetDateTime nextAt, int version, Run last, int failed, List<Condition> conditions, boolean theirsWin) {}
    record Item(UUID id, String outsideId, UUID recordId, String status, String error, List<String> kept, OffsetDateTime syncedAt) {}
    record Detail(View sync, List<Run> runs, List<Item> items) {}
    record Column(String name, List<String> examples) {}
    record Previewed(String outsideId, String result, Map<String, String> values, String problem) {}
    /** Where a value of a record came from. */
    record Origin(String field, String service, String from, String rule, OffsetDateTime at, boolean ours) {}
    private record Sync(UUID id, UUID connectionId, String feed, String recordType, List<Rule> mapping, String matchField, Integer everyMinutes, OffsetDateTime nextAt, String cursor, boolean active, List<Condition> conditions, boolean theirsWin) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ConnectionService connections;
    private final Records records;
    private final RecordFields fields;
    private final ByName names;
    private final Secrets secrets;
    private final JsonMapper json;
    private final Jobs jobs;
    private final History history;

    Syncs(DSLContext db, TransactionTemplate transaction, ConnectionService connections, Records records, RecordFields fields, ByName names, Secrets secrets, JsonMapper json, Jobs jobs, History history) {
        this.db = db;
        this.transaction = transaction;
        this.connections = connections;
        this.records = records;
        this.fields = fields;
        this.names = names;
        this.secrets = secrets;
        this.json = json;
        this.jobs = jobs;
        this.history = history;
    }

    // Setting up

    /** The names of their values with a few examples, to match them with our fields. */
    List<Column> columns(UUID connection, String feed) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        var examples = new LinkedHashMap<String, List<String>>();
        for (var item : first(connection, feed)) flat(item).forEach((name, value) -> {
            var some = examples.computeIfAbsent(name, k -> new ArrayList<>());
            if (!value.isEmpty() && some.size() < 3 && !some.contains(value)) some.add(value.length() > 80 ? value.substring(0, 80) : value);
        });
        return examples.entrySet().stream().map(e -> new Column(e.getKey(), e.getValue())).toList();
    }

    private List<Connector.Item> first(UUID connection, String feed) {
        feed(connection, feed);
        var items = connections.pull(connection, feed, null).items();
        return items.subList(0, Math.min(20, items.size()));
    }

    private Connector.Feed feed(UUID connection, String key) {
        var found = transaction.execute(s -> connections.byId(connection));
        if (!found.active()) throw Problem.notFound();
        return found.connector().feeds().stream().filter(f -> f.key().equals(key)).findFirst().orElseThrow(() -> Problem.invalidField("feed", "Choose a list."));
    }

    /** Tries the first items for real and then forgets everything, so problems show before anything is saved. */
    List<Previewed> preview(UUID connection, Setup setup) {
        check(setup);
        var result = new ArrayList<Previewed>();
        for (var item : first(connection, setup.feed()).stream().limit(5).toList()) {
            var shown = new LinkedHashMap<String, String>();
            var given = given(setup.mapping(), flat(item));
            fields.visible(setup.recordType()).stream().filter(f -> given.get(f.name()) != null).forEach(f -> shown.put(f.title(), given.get(f.name())));
            var state = new String[2];
            if (!fits(setup.conditions(), flat(item))) {
                result.add(new Previewed(item.id(), "left out", shown, null));
                continue;
            }
            try {
                transaction.executeWithoutResult(s -> {
                    s.setRollbackOnly();
                    var there = match(setup.recordType(), setup.matchField(), given);
                    state[0] = there == null ? "new" : "change";
                    var values = values(setup.recordType(), given, there == null);
                    if (there == null) records.create(setup.recordType(), values);
                    else records.change(setup.recordType(), there.id(), there.version(), values);
                });
            } catch (Problem e) {
                state[1] = reason(setup.recordType(), e);
            }
            result.add(new Previewed(item.id(), state[0], shown, state[1]));
        }
        return result;
    }

    UUID save(UUID connection, UUID id, Setup setup) {
        check(setup);
        if (id == null) feed(connection, setup.feed());
        return transaction.execute(s -> {
            var mapping = json.writeValueAsString(setup.mapping());
            var conditions = json.writeValueAsString(setup.conditions());
            boolean theirsWin = Boolean.TRUE.equals(setup.theirsWin());
            UUID saved;
            if (id == null) {
                saved = db.fetchSingle("""
                        INSERT INTO platform.connection_sync (company_id, connection_id, feed, record_type, mapping, match_field, every_minutes, conditions, theirs_win) VALUES (?::uuid, ?::uuid, ?, ?, ?::jsonb, ?, ?, ?::jsonb, ?) RETURNING id
                        """, Actor.current().companyId(), connection, setup.feed(), setup.recordType(), mapping, setup.matchField(), setup.everyMinutes(), conditions, theirsWin).get(0, UUID.class);
            } else {
                var before = sync(id, true);
                if (!before.recordType().equals(setup.recordType()) || !before.feed().equals(setup.feed())) throw Problem.invalid("Make a new one to use another list or another kind of record.");
                saved = id;
                // Rules changed, so every item is looked at again from the start.
                if (db.execute("UPDATE platform.connection_sync SET mapping = ?::jsonb, match_field = ?, every_minutes = ?, conditions = ?::jsonb, theirs_win = ?, cursor = NULL, version = version + 1 WHERE id = ?::uuid AND version = ?",
                        mapping, setup.matchField(), setup.everyMinutes(), conditions, theirsWin, id, setup.version()) == 0) throw Problem.conflict("Somebody else changed this. Open it again.");
            }
            plan(saved, setup.everyMinutes());
            history.add("connection.sync", saved, id == null ? "created" : "changed");
            return saved;
        });
    }

    /** The records stay. They only stop following the service. */
    void stop(UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        transaction.executeWithoutResult(s -> {
            sync(id, true);
            db.execute("UPDATE platform.connection_sync SET active = false, next_at = NULL WHERE id = ?::uuid", id);
            history.add("connection.sync", id, "stopped");
        });
    }

    private void check(Setup setup) {
        var actor = Actor.current();
        actor.require(PlatformModule.MANAGE_CONNECTIONS);
        if (setup.recordType() == null) throw Problem.invalidField("recordType", "Choose what the items become here.");
        // The sync works by itself later, so whoever sets it up must be allowed to do all of it now.
        if (actor.require(setup.recordType() + ".create") != Scope.ALL || actor.require(setup.recordType() + ".edit") != Scope.ALL) throw Problem.notAllowed("You need full access to these records to fill them from outside.");
        if (!fields.type(setup.recordType()).creatable()) throw Problem.invalidField("recordType", "These records are made by the system.");
        var known = fields.visible(setup.recordType()).stream().filter(Syncs::usable).collect(Collectors.toMap(Field::name, f -> f));
        if (setup.mapping() == null || setup.mapping().isEmpty()) throw Problem.invalid("Match at least one field.");
        var used = new HashSet<String>();
        for (var rule : setup.mapping()) {
            if (!known.containsKey(rule.field()) || !used.add(rule.field())) throw Problem.invalid("Match each field once.");
            if (empty(rule.from()) && empty(rule.fixed())) throw Problem.invalidField("mapping." + rule.field(), "Choose a value.");
        }
        if (setup.conditions().size() > 20) throw Problem.invalid("Use at most 20 conditions.");
        for (var c : setup.conditions()) {
            if (empty(c.from()) || c.way() == null || !WAYS.contains(c.way())) throw Problem.invalid("Choose a value and a rule for each condition.");
            if (empty(c.value()) && !c.way().equals("filled") && !c.way().equals("empty")) throw Problem.invalid("Say what \"" + c.from() + "\" is compared with.");
            if ((c.way().equals("more") || c.way().equals("less")) && number(c.value()) == null) throw Problem.invalid("Compare \"" + c.from() + "\" with a number.");
        }
        if (setup.matchField() != null && !used.contains(setup.matchField())) throw Problem.invalidField("matchField", "Match this field with a value first.");
        if (setup.everyMinutes() != null && (setup.everyMinutes() < 15 || setup.everyMinutes() > 10_080)) throw Problem.invalidField("everyMinutes", "Choose between 15 minutes and a week.");
    }

    private static boolean usable(Field f) { return !f.readOnly() && f.kind() != Field.Kind.LINES; }
    private static boolean empty(String text) { return text == null || text.isBlank(); }

    // Conditions

    private static final Set<String> WAYS = Set.of("is", "not", "contains", "more", "less", "filled", "empty");

    static boolean fits(List<Condition> conditions, Map<String, String> theirs) {
        return conditions.stream().allMatch(c -> {
            var value = Objects.toString(theirs.get(c.from()), "").strip();
            var wanted = Objects.toString(c.value(), "").strip();
            return switch (c.way()) {
                case "is" -> value.equalsIgnoreCase(wanted) || number(value) != null && number(wanted) != null && number(value).compareTo(number(wanted)) == 0;
                case "not" -> !fits(List.of(new Condition(c.from(), "is", c.value())), theirs);
                case "contains" -> value.toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT));
                case "more" -> number(value) != null && number(value).compareTo(number(wanted)) > 0;
                case "less" -> number(value) != null && number(value).compareTo(number(wanted)) < 0;
                case "filled" -> !value.isEmpty();
                default -> value.isEmpty();
            };
        });
    }

    private static BigDecimal number(String text) {
        try {
            return text == null || text.length() > 40 ? null : new BigDecimal(text.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // Reading values

    /** Their nested values get names such as "address.town". */
    private static Map<String, String> flat(Connector.Item item) {
        var flat = new LinkedHashMap<String, String>();
        flat("", item.values(), flat);
        return flat;
    }

    private static void flat(String name, Object value, Map<String, String> into) {
        switch (value) {
            case Map<?, ?> map -> map.forEach((k, v) -> flat(name.isEmpty() ? String.valueOf(k) : name + "." + k, v, into));
            case List<?> list -> into.put(name, list.stream().filter(v -> !(v instanceof Map) && !(v instanceof List) && v != null).map(String::valueOf).collect(Collectors.joining(", ")));
            case java.math.BigDecimal number -> into.put(name, number.toPlainString());
            case null -> into.put(name, "");
            default -> into.put(name, String.valueOf(value).strip());
        }
    }

    /** What each of our fields should get, as text. An empty text clears the field. */
    private static Map<String, String> given(List<Rule> mapping, Map<String, String> theirs) {
        var given = new LinkedHashMap<String, String>();
        for (var rule : mapping) {
            var value = empty(rule.from()) ? "" : theirs.getOrDefault(rule.from(), "");
            if (rule.words() != null && rule.words().containsKey(value)) value = Objects.requireNonNullElse(rule.words().get(value), "");
            given.put(rule.field(), value.isEmpty() ? Objects.requireNonNullElse(rule.fixed(), "") : value);
        }
        return given;
    }

    private Map<String, Object> values(String type, Map<String, String> given, boolean creating) {
        var values = new LinkedHashMap<String, Object>();
        for (var field : fields.visible(type)) {
            if (!usable(field) || !given.containsKey(field.name())) continue;
            var text = given.get(field.name());
            if (!text.isEmpty()) values.put(field.name(), field.kind() == Field.Kind.LINK ? names.link(field, text, field.name()) : text);
            else if (!creating) values.put(field.name(), null);
        }
        return values;
    }

    private Rec match(String type, String field, Map<String, String> given) {
        if (field == null || empty(given.get(field))) return null;
        var found = records.find(type, Records.Query.all().where(field, "is", given.get(field))).rows();
        if (found.size() > 1) throw Problem.invalidField(field, "More than one record here has \"" + given.get(field) + "\".");
        return found.isEmpty() ? null : records.lock(type, found.getFirst().id());
    }

    private String reason(String type, Problem problem) {
        if (problem.fields().isEmpty()) return problem.getMessage();
        var titles = fields.visible(type).stream().collect(Collectors.toMap(Field::name, Field::title));
        return problem.fields().entrySet().stream().map(e -> titles.getOrDefault(e.getKey(), e.getKey()) + ": " + e.getValue()).distinct().sorted().collect(Collectors.joining(" "));
    }

    // Running

    private Sync sync(UUID id, boolean lock) {
        var sync = db.resultQuery("SELECT id, connection_id, feed, record_type, mapping::text, match_field, every_minutes, next_at, cursor, active, conditions::text, theirs_win FROM platform.connection_sync WHERE id = ?::uuid" + (lock ? " FOR UPDATE" : ""), id)
                .fetchOne(r -> new Sync(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), json.readValue(r.get(4, String.class), new TypeReference<>() {}),
                        r.get(5, String.class), r.get(6, Integer.class), r.get(7, OffsetDateTime.class), r.get(8, String.class), r.get(9, Boolean.class),
                        json.readValue(r.get(10, String.class), new TypeReference<>() {}), r.get(11, Boolean.class)));
        if (sync == null || lock && !sync.active()) throw Problem.notFound();
        return sync;
    }

    private void plan(UUID id, Integer every) {
        var next = every == null ? null : OffsetDateTime.now().plusMinutes(every).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        db.execute("UPDATE platform.connection_sync SET next_at = ?::timestamptz WHERE id = ?::uuid", next, id);
        if (next != null) add(new Payload(id, null, next, null), next);
    }

    /** It works for the company, not for one person who may leave. */
    private void add(Payload payload, OffsetDateTime when) {
        db.execute("INSERT INTO platform.job (company_id, kind, payload, run_at) VALUES (?::uuid, ?, ?::jsonb, ?::timestamptz)", Actor.current().requireCompany(), KIND, json.writeValueAsString(payload), when);
    }

    /** @return the run, which may have started already */
    UUID now(UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return transaction.execute(s -> begin(sync(id, true).id(), null));
    }

    private UUID begin(UUID sync, List<UUID> items) {
        var row = db.fetchOne("INSERT INTO platform.connection_sync_run (company_id, sync_id) VALUES (?::uuid, ?::uuid) ON CONFLICT DO NOTHING RETURNING id", Actor.current().requireCompany(), sync);
        if (row == null) return db.fetchSingle("SELECT id FROM platform.connection_sync_run WHERE sync_id = ?::uuid AND status = 'running'", sync).get(0, UUID.class);
        add(new Payload(sync, row.get(0, UUID.class), null, items), OffsetDateTime.now());
        return row.get(0, UUID.class);
    }

    private boolean busy(UUID sync) {
        return db.fetchOne("SELECT 1 FROM platform.connection_sync_run WHERE sync_id = ?::uuid AND status = 'running'", sync) != null;
    }

    /** The service said that this list changed. */
    void changed(UUID connection, String feed) {
        for (var sync : db.fetch("SELECT id FROM platform.connection_sync WHERE connection_id = ?::uuid AND feed = ? AND active FOR UPDATE", connection, feed)) {
            // A run that is busy may have read the list before the change, so look once more afterwards.
            if (busy(sync.get(0, UUID.class))) {
                var soon = OffsetDateTime.now().plusMinutes(1).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
                db.execute("UPDATE platform.connection_sync SET next_at = ?::timestamptz WHERE id = ?::uuid", soon, sync.get(0));
                add(new Payload(sync.get(0, UUID.class), null, soon, null), soon);
            } else begin(sync.get(0, UUID.class), null);
        }
    }

    /** Puts back a plan that was lost, for example when a job failed for good. */
    @Override
    public void run(LocalDate today) {
        db.execute("UPDATE platform.connection_sync_run SET status = 'failed', error = 'It never finished.', finished_at = now() WHERE status = 'running' AND started_at < now() - interval '12 hours'");
        for (var sync : db.fetch("SELECT id, every_minutes FROM platform.connection_sync WHERE active AND every_minutes IS NOT NULL AND next_at < now() - interval '1 hour' FOR UPDATE")) plan(sync.get(0, UUID.class), sync.get(1, Integer.class));
        db.execute("DELETE FROM platform.connection_sync_run WHERE status <> 'running' AND started_at < now() - interval '90 days'");
        db.execute("DELETE FROM platform.connection_message WHERE status = 'done' AND received_at < now() - interval '90 days'");
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Payload> payloadType() { return Payload.class; }

    @Override
    public void run(Payload payload) {
        var runId = transaction.execute(s -> {
            if (payload.runId() != null) return payload.runId();
            var sync = sync(payload.syncId(), false);
            // Only the newest plan counts. An older one was replaced.
            if (!sync.active() || sync.nextAt() == null || !sync.nextAt().isEqual(payload.planned())) return null;
            plan(sync.id(), sync.everyMinutes());
            begin(sync.id(), null);
            return null;
        });
        if (runId == null) return;
        var sync = transaction.execute(s -> sync(payload.syncId(), false));
        var state = transaction.execute(s -> db.fetchSingle("SELECT status, cursor FROM platform.connection_sync_run WHERE id = ?::uuid", runId));
        if (!state.get(0, String.class).equals("running")) return;
        String error = null;
        String cursor = state.get(1, String.class) == null ? sync.cursor() : state.get(1, String.class);
        try {
            if (!sync.active()) throw Problem.invalid("This was stopped.");
            if (payload.items() != null) {
                for (var item : payload.items()) again(sync, runId, item);
                cursor = sync.cursor();
            } else {
                for (int pages = 0; ; pages++) {
                    var page = connections.pull(sync.connectionId(), sync.feed(), cursor);
                    for (var item : page.items()) take(sync, runId, item.id(), flat(item));
                    cursor = page.cursor();
                    if (!page.more()) break;
                    if (pages >= MOST_PAGES) throw Problem.invalid("The list never ends.");
                    var at = cursor;
                    transaction.executeWithoutResult(s -> db.execute("UPDATE platform.connection_sync_run SET cursor = ? WHERE id = ?::uuid", at, runId));
                }
            }
        } catch (Problem e) {
            error = e.getMessage();
        }
        var problem = error;
        var end = cursor;
        transaction.executeWithoutResult(s -> {
            db.execute("UPDATE platform.connection_sync_run SET status = ?, error = ?, finished_at = now() WHERE id = ?::uuid", problem == null ? "done" : "failed", problem, runId);
            if (problem == null) db.execute("UPDATE platform.connection_sync SET cursor = ? WHERE id = ?::uuid", end, sync.id());
        });
    }

    private void again(Sync sync, UUID run, UUID id) {
        var row = transaction.execute(s -> db.fetchOne("SELECT outside_id, source FROM platform.connection_item WHERE id = ?::uuid AND sync_id = ?::uuid AND source IS NOT NULL", id, sync.id()));
        if (row != null) take(sync, run, row.get(0, String.class), json.readValue(secrets.decrypt(row.get(1, byte[].class)), new TypeReference<>() {}));
    }

    private void take(Sync sync, UUID run, String outsideId, Map<String, String> theirs) {
        if (!fits(sync.conditions(), theirs)) {
            transaction.executeWithoutResult(s -> {
                // A record that came in before stays. Only a problem that nobody needs to solve any more goes.
                db.execute("DELETE FROM platform.connection_item WHERE sync_id = ?::uuid AND outside_id = ? AND status = 'failed' AND record_id IS NULL", sync.id(), outsideId);
                count(run, "left_out");
            });
            return;
        }
        var given = given(sync.mapping(), theirs);
        var source = secrets.encrypt(json.writeValueAsString(theirs).getBytes(StandardCharsets.UTF_8));
        try {
            transaction.executeWithoutResult(s -> count(run, save(sync, outsideId, given, source)));
        } catch (Problem e) {
            transaction.executeWithoutResult(s -> {
                db.execute("""
                        INSERT INTO platform.connection_item (company_id, sync_id, outside_id, record_type, status, error, source) VALUES (?::uuid, ?::uuid, ?, ?, 'failed', ?, ?)
                        ON CONFLICT (company_id, sync_id, outside_id) DO UPDATE SET status = 'failed', error = EXCLUDED.error, source = EXCLUDED.source
                        """, Actor.current().companyId(), sync.id(), outsideId, sync.recordType(), reason(sync.recordType(), e), source);
                count(run, "failed");
            });
        }
    }

    private void count(UUID run, String what) {
        db.execute("UPDATE platform.connection_sync_run SET " + what + " = " + what + " + 1 WHERE id = ?::uuid", run);
    }

    private String save(Sync sync, String outsideId, Map<String, String> given, byte[] source) {
        // The row is there first, so two runs cannot both make the same record.
        db.execute("INSERT INTO platform.connection_item (company_id, sync_id, outside_id, record_type) VALUES (?::uuid, ?::uuid, ?, ?) ON CONFLICT DO NOTHING", Actor.current().companyId(), sync.id(), outsideId, sync.recordType());
        var item = db.fetchSingle("SELECT id, record_id, given::text, stored::text, status, kept FROM platform.connection_item WHERE sync_id = ?::uuid AND outside_id = ? FOR UPDATE", sync.id(), outsideId);
        var id = item.get(1, UUID.class);
        var before = id == null ? null : json.readTree(item.get(2, String.class));
        var type = sync.recordType();
        String what;
        var kept = new TreeSet<String>();
        var wanted = new LinkedHashMap<>(given);
        if (id == null) {
            var there = match(type, sync.matchField(), given);
            what = there == null ? "added" : "changed";
            if (there == null) id = records.create(type, values(type, given, true));
            else {
                id = there.id();
                records.change(type, id, there.version(), values(type, given, false));
            }
        } else if (item.get(4, String.class).equals("done") && !(sync.theirsWin() && item.get(5, String[].class).length > 0) && before.equals(json.valueToTree(given))) {
            db.execute("UPDATE platform.connection_item SET synced_at = now() WHERE id = ?::uuid", item.get(0));
            return "same";
        } else {
            var record = records.lock(type, id);
            if (record.archived()) throw Problem.invalid("The record here is archived. Restore it to go on.");
            var stored = json.readTree(item.get(3, String.class));
            var keptBefore = List.of(item.get(5, String[].class));
            for (var name : given.keySet()) {
                if (sync.theirsWin() && keptBefore.contains(name)) continue;
                boolean theirsChanged = !before.has(name) || !before.get(name).asString().equals(given.get(name));
                if (!theirsChanged) {
                    wanted.remove(name);
                    if (keptBefore.contains(name)) kept.add(name);
                } else if (!sync.theirsWin() && stored.has(name) && !stored.get(name).equals(node(record.get(name)))) {
                    wanted.remove(name);
                    kept.add(name);
                }
            }
            what = wanted.isEmpty() ? "same" : "changed";
            if (!wanted.isEmpty()) records.change(type, id, record.version(), values(type, wanted, false));
        }
        var after = records.get(type, id);
        var stored = new LinkedHashMap<String, JsonNode>();
        if (before != null) json.readTree(item.get(3, String.class)).properties().forEach(e -> stored.put(e.getKey(), e.getValue()));
        for (var name : wanted.keySet()) stored.put(name, node(after.get(name)));
        db.execute("UPDATE platform.connection_item SET record_id = ?::uuid, status = 'done', error = NULL, source = ?, given = ?::jsonb, stored = ?::jsonb, kept = ?::text[], synced_at = now() WHERE id = ?::uuid",
                id, source, json.writeValueAsString(given), json.writeValueAsString(stored), kept.toArray(String[]::new), item.get(0));
        return what;
    }

    /** Read back the way the database keeps it, so 1.50 and 1.5 are the same. */
    private JsonNode node(Object value) {
        return json.readTree(json.writeValueAsString(value instanceof java.math.BigDecimal n ? n.stripTrailingZeros().toPlainString() : value));
    }

    /** Somebody looked at both values and wants theirs, only for this item. */
    void useTheirs(UUID id, UUID itemId) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        transaction.executeWithoutResult(s -> {
            var sync = sync(id, true);
            var item = db.fetchOne("SELECT record_id, given::text, stored::text, kept FROM platform.connection_item WHERE id = ?::uuid AND sync_id = ?::uuid AND record_id IS NOT NULL FOR UPDATE", itemId, id);
            if (item == null || item.get(3, String[].class).length == 0) throw Problem.conflict("This was settled already.");
            Map<String, String> given = json.readValue(item.get(1, String.class), new TypeReference<>() {});
            var wanted = new LinkedHashMap<String, String>();
            for (var name : item.get(3, String[].class)) if (given.containsKey(name)) wanted.put(name, given.get(name));
            var record = records.lock(sync.recordType(), item.get(0, UUID.class));
            if (record.archived()) throw Problem.invalid("The record here is archived. Restore it to go on.");
            if (!wanted.isEmpty()) records.change(sync.recordType(), item.get(0, UUID.class), record.version(), values(sync.recordType(), wanted, false));
            var after = records.get(sync.recordType(), item.get(0, UUID.class));
            Map<String, JsonNode> stored = json.readValue(item.get(2, String.class), new TypeReference<LinkedHashMap<String, JsonNode>>() {});
            for (var name : wanted.keySet()) stored.put(name, node(after.get(name)));
            db.execute("UPDATE platform.connection_item SET stored = ?::jsonb, kept = '{}' WHERE id = ?::uuid", json.writeValueAsString(stored), itemId);
        });
    }

    // Looking back

    List<View> list() {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return transaction.execute(s -> db.fetch("SELECT id FROM platform.connection_sync WHERE active ORDER BY id").map(r -> view(r.get(0, UUID.class))));
    }

    private View view(UUID id) {
        var sync = sync(id, false);
        var runs = runs(id, 1);
        var connection = connections.byId(sync.connectionId());
        var feed = connection.connector().feeds().stream().filter(f -> f.key().equals(sync.feed())).map(Connector.Feed::title).findFirst().orElse(sync.feed());
        return new View(id, sync.connectionId(), connection.connector().title(), sync.feed(), feed, sync.recordType(), sync.mapping(), sync.matchField(), sync.everyMinutes(), sync.nextAt(),
                db.fetchSingle("SELECT version FROM platform.connection_sync WHERE id = ?::uuid", id).get(0, Integer.class), runs.isEmpty() ? null : runs.getFirst(),
                db.fetchSingle("SELECT count(*)::int FROM platform.connection_item WHERE sync_id = ?::uuid AND status = 'failed'", id).get(0, Integer.class), sync.conditions(), sync.theirsWin());
    }

    private List<Run> runs(UUID sync, int most) {
        return db.resultQuery("SELECT id, status, added, changed, same, failed, left_out, error, started_at, finished_at FROM platform.connection_sync_run WHERE sync_id = ?::uuid ORDER BY id DESC LIMIT ?", sync, most)
                .fetch(r -> new Run(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, String.class),
                        r.get(8, OffsetDateTime.class), r.get(9, OffsetDateTime.class)));
    }

    Detail detail(UUID id) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return transaction.execute(s -> new Detail(view(id), runs(id, 20), db.resultQuery("""
                SELECT id, outside_id, record_id, status, error, kept, synced_at FROM platform.connection_item WHERE sync_id = ?::uuid AND (status = 'failed' OR cardinality(kept) > 0) ORDER BY status = 'failed' DESC, id LIMIT 200
                """, id).fetch(r -> new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), List.of(r.get(5, String[].class)), r.get(6, OffsetDateTime.class)))));
    }

    /** @param items those to try again, or null for every failed one of this sync */
    UUID replay(UUID id, List<UUID> items) {
        Actor.current().require(PlatformModule.MANAGE_CONNECTIONS);
        return transaction.execute(s -> {
            sync(id, true);
            if (busy(id)) throw Problem.conflict("It is busy right now. Try again in a moment.");
            var failed = db.fetch("SELECT id FROM platform.connection_item WHERE sync_id = ?::uuid AND status = 'failed' ORDER BY id LIMIT 5000", id).getValues(0, UUID.class);
            var chosen = items == null ? failed : failed.stream().filter(items::contains).toList();
            if (chosen.isEmpty()) throw Problem.invalid("Nothing here needs another try.");
            return begin(id, chosen);
        });
    }

    /** For everybody who may open the record: which of its values came from outside, when, and by which rule. */
    List<Origin> origin(String type, UUID record) {
        return transaction.execute(s -> {
            var now = records.get(type, record);
            var titles = fields.visible(type).stream().collect(Collectors.toMap(Field::name, Field::title));
            var all = new ArrayList<Origin>();
            for (var row : db.fetch("SELECT i.sync_id, i.stored::text, i.synced_at FROM platform.connection_item i JOIN platform.connection_sync y ON y.id = i.sync_id WHERE i.record_type = ? AND i.record_id = ?::uuid AND y.active", type, record)) {
                var sync = sync(row.get(0, UUID.class), false);
                var stored = json.readTree(row.get(1, String.class));
                var service = connections.byId(sync.connectionId()).connector().title();
                for (var rule : sync.mapping()) {
                    if (!titles.containsKey(rule.field()) || !stored.has(rule.field())) continue;
                    var how = empty(rule.from()) ? "Always \"" + rule.fixed() + "\"" : rule.words() != null && !rule.words().isEmpty() ? "Their words changed into ours" : "Taken over as it is";
                    all.add(new Origin(titles.get(rule.field()), service, rule.from(), how, row.get(2, OffsetDateTime.class), !stored.get(rule.field()).equals(node(now.get(rule.field())))));
                }
            }
            return all;
        });
    }
}
