package com.modulyard.platform.internal.records;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/records")
public class RecordController {

    record TypeView(String key, String title, String pluralTitle, String icon, String nameField, String sort, List<Field> fields,
            boolean canCreate, boolean canEdit, boolean canArchive, boolean canExport, List<FormLayouts.Place> layout) {}
    public record ActionView(String key, String title, boolean confirm) {}
    public record One(Rec record, String lockReason, List<ActionView> actions, boolean canEdit, boolean canArchive) {}
    record Change(int version, Map<String, Object> values) {}
    record Bulk(List<UUID> ids, Map<String, Object> values, Boolean archived) {}
    public record Option(UUID id, String label) {}
    public record Moment(String kind, String title, String text, String person, OffsetDateTime at, String link) {}
    record Event(String action, JsonNode changes, String person, OffsetDateTime at) {}

    private final RecordStore records;
    private final Types types;
    private final FormLayouts layouts;
    private final DSLContext db;
    private final tools.jackson.databind.json.JsonMapper json;

    RecordController(RecordStore records, Types types, FormLayouts layouts, DSLContext db, tools.jackson.databind.json.JsonMapper json) {
        this.records = records;
        this.types = types;
        this.layouts = layouts;
        this.db = db;
        this.json = json;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<TypeView> types() {
        var actor = Actor.current();
        actor.requireCompany();
        var arranged = layouts.all();
        var fields = types.fieldsOfAll();
        return types.all().stream().filter(t -> actor.can(t.key() + ".view")).map(t -> new TypeView(t.key(), t.title(), t.pluralTitle(), t.icon(),
                t.nameField(), t.sort(), fields.apply(t).stream().filter(f -> f.viewPermission() == null || actor.can(f.viewPermission())).toList(),
                t.creatable() && actor.can(t.key() + ".create"), actor.can(t.key() + ".edit"), actor.can(t.key() + ".archive"), actor.can(t.key() + ".export"), arranged.get(t.key()))).toList();
    }

    /** POST, so long filters fit and private search words stay out of web addresses and logs. */
    @PostMapping("/{type}/find")
    Records.Page find(@PathVariable String type, @RequestBody Records.Query query) {
        return records.find(type, clean(query));
    }

    record Grouping(Records.Query query, String field) {}

    @PostMapping("/{type}/groups")
    List<Records.Group> groups(@PathVariable String type, @RequestBody Grouping body) {
        return records.groups(type, clean(body.query()), body.field());
    }

    static Records.Query clean(Records.Query q) {
        if (q == null) q = new Records.Query(null, null, null, false, 0, 0);
        if (q.page() < 0 || q.page() > 1_000_000) throw Problem.invalid("This page does not exist.");
        return new Records.Query(q.search(), q.filters() == null ? List.of() : q.filters(), q.sort(), q.archived(), q.page(), q.size() <= 0 ? 50 : Math.min(q.size(), 200));
    }

    /** Short suggestions for a link field. */
    @GetMapping("/{type}/options")
    @Transactional(readOnly = true)
    public List<Option> options(@PathVariable String type, @RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "") String where) {
        if (type.equals(Field.MEMBER)) {
            Actor.current().requireCompany();
            return db.resultQuery("""
                    SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id
                     WHERE m.company_id = platform.current_company() AND m.active AND position(lower(?) in lower(u.name)) > 0
                     ORDER BY u.name LIMIT 20""", search).fetch(r -> new Option(r.get(0, UUID.class), r.get(1, String.class)));
        }
        if (type.equals(Field.ROLE)) {
            Actor.current().requireCompany();
            return db.resultQuery("SELECT id, name FROM platform.role WHERE position(lower(?) in lower(name)) > 0 ORDER BY name LIMIT 20", search).fetch(r -> new Option(r.get(0, UUID.class), r.get(1, String.class)));
        }
        var found = types.get(type);
        // Either kind=ROOM or kind!=ROOM.
        boolean not = where.indexOf('!') == where.indexOf('=') - 1 && where.indexOf('!') > 0;
        List<Records.Filter> filters = where.contains("=") ? List.of(new Records.Filter(where.substring(0, where.indexOf('=') - (not ? 1 : 0)), not ? "not" : "is", where.substring(where.indexOf('=') + 1))) : List.of();
        return records.find(type, new Records.Query(search, filters, found.nameField(), false, 0, 20)).rows().stream()
                .map(r -> new Option(r.id(), String.valueOf(r.get(found.nameField())))).toList();
    }

    /** In a transaction, as the rules for buttons and locks may ask the database, and without one it shows no rows of any company. */
    @GetMapping("/{type}/{id}")
    @Transactional(readOnly = true)
    public One get(@PathVariable String type, @PathVariable UUID id) {
        var record = records.get(type, id);
        var found = types.get(type);
        return new One(record, found.lockReason(record).orElse(null), record.archived() ? List.of() : available(found, record), records.reaches(type, id, ".edit"), records.reaches(type, id, ".archive"));
    }

    private List<ActionView> available(RecordType type, Rec record) {
        return type.actions().stream().filter(a -> Actor.current().can(a.permission()) && a.available().test(record))
                .filter(a -> records.mayAct(type.key(), record.id(), a))
                .map(a -> new ActionView(a.key(), a.title(), a.confirm())).toList();
    }

    @PostMapping("/{type}")
    Map<String, UUID> create(@PathVariable String type, @RequestBody Map<String, Object> values) {
        if (!types.get(type).creatable()) throw Problem.notAllowed("These records are created by the system.");
        return Map.of("id", records.create(type, values));
    }

    @PutMapping("/{type}/{id}")
    void change(@PathVariable String type, @PathVariable UUID id, @RequestBody Change change) {
        if (change.values() == null) throw Problem.invalid("Send what changes under values, and the version that you read.");
        records.change(type, id, change.version(), change.values());
    }

    @PostMapping("/{type}/{id}/archive")
    void archive(@PathVariable String type, @PathVariable UUID id) {
        records.archive(type, id, true);
    }

    @PostMapping("/{type}/{id}/restore")
    void restore(@PathVariable String type, @PathVariable UUID id) {
        records.archive(type, id, false);
    }

    /** What is being done at this moment. */
    private final java.util.Set<String> doing = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** A double click asks twice at once. The second one would make a second quote, or move a date twice. */
    @PostMapping("/{type}/{id}/actions/{action}")
    void act(@PathVariable String type, @PathVariable UUID id, @PathVariable String action) {
        var what = Actor.current().companyId() + " " + id + " " + action;
        if (!doing.add(what)) throw Problem.conflict("This is being done already.");
        try {
            records.act(type, id, action);
        } finally {
            doing.remove(what);
        }
    }

    /** All or nothing: if one record cannot be changed, none are. */
    @PostMapping("/{type}/bulk")
    @Transactional
    public void bulk(@PathVariable String type, @RequestBody Bulk bulk) {
        if (bulk.ids() == null || bulk.ids().isEmpty() || bulk.ids().size() > 500) throw Problem.invalid("Choose between 1 and 500 records.");
        for (var id : bulk.ids().stream().distinct().sorted().toList()) {
            if (bulk.archived() != null) records.archive(type, id, bulk.archived());
            if (bulk.values() != null && !bulk.values().isEmpty()) records.change(type, id, records.get(type, id).version(), bulk.values());
        }
    }

    public record Linked(String type, String title, String field, long total, List<Option> latest) {}

    /** What points at this record, from every module the person may see. */
    @GetMapping("/{type}/{id}/linked")
    @Transactional(readOnly = true)
    public List<Linked> linked(@PathVariable String type, @PathVariable UUID id) {
        records.get(type, id);
        var found = new java.util.ArrayList<Linked>();
        var fields = types.fieldsOfAll();
        for (var other : types.all()) {
            if (!Actor.current().can(other.key() + ".view")) continue;
            for (var field : fields.apply(other)) {
                if (field.linkTo() == null || !field.linkTo().equals(type) || (field.viewPermission() != null && !Actor.current().can(field.viewPermission()))) continue;
                var page = records.find(other.key(), new Records.Query(null, List.of(new Records.Filter(field.name(), "is", id)), "-createdAt", false, 0, 10));
                if (page.total() > 0) found.add(new Linked(other.key(), other.pluralTitle(), field.title(), page.total(),
                        page.rows().stream().map(r -> new Option(r.id(), String.valueOf(r.get(other.nameField())))).toList()));
            }
        }
        return found;
    }

    /** Everything about this record in one list: what was changed, said, planned and attached, and which records were made for it. */
    @GetMapping("/{type}/{id}/timeline")
    @Transactional(readOnly = true)
    public List<Moment> timeline(@PathVariable String type, @PathVariable UUID id) {
        records.get(type, id);
        var all = new java.util.ArrayList<Moment>(db.resultQuery("""
                (SELECT 'CHANGE', h.action, NULL, u.name, h.created_at, NULL FROM platform.record_history h LEFT JOIN platform.app_user u ON u.id = h.user_id
                  WHERE h.record_type = ? AND h.record_id = ?::uuid AND h.action NOT LIKE 'file %' ORDER BY h.id DESC LIMIT 100)
                UNION ALL (SELECT 'COMMENT', 'wrote', c.text, coalesce(u.name, c.guest), c.created_at, NULL FROM platform.record_comment c LEFT JOIN platform.app_user u ON u.id = c.user_id
                  WHERE c.record_type = ? AND c.record_id = ?::uuid AND c.deleted_at IS NULL ORDER BY c.id DESC LIMIT 100)
                UNION ALL (SELECT 'TASK', CASE WHEN k.done_at IS NULL THEN 'planned a task' ELSE 'planned a task that is done' END, k.title, u.name, k.created_at, NULL FROM platform.record_task k LEFT JOIN platform.app_user u ON u.id = k.created_by
                  WHERE k.record_type = ? AND k.record_id = ?::uuid ORDER BY k.id DESC LIMIT 100)
                UNION ALL (SELECT 'FILE', 'added a file', f.name, u.name, f.created_at, '/api/files/' || f.id FROM platform.stored_file f LEFT JOIN platform.app_user u ON u.id = f.user_id
                  WHERE f.record_type = ? AND f.record_id = ?::uuid ORDER BY f.id DESC LIMIT 100)""", type, id, type, id, type, id, type, id)
                .fetch(r -> new Moment(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, String.class))));
        var titles = types.all().stream().collect(java.util.stream.Collectors.toMap(t -> t.key(), t -> t.title(), (a, b) -> a));
        var seen = new java.util.HashSet<UUID>();
        for (var l : linked(type, id)) for (var o : l.latest()) {
            // Ids of version 7 hold the moment they were made.
            if (o.id().version() == 7 && seen.add(o.id())) all.add(new Moment("RECORD", titles.get(l.type()), o.label(), null, java.time.Instant.ofEpochMilli(o.id().getMostSignificantBits() >>> 16).atOffset(java.time.ZoneOffset.UTC), "/r/" + l.type() + "/" + o.id()));
        }
        return all.stream().sorted(java.util.Comparator.comparing(Moment::at).reversed()).limit(200).toList();
    }

    @GetMapping("/{type}/{id}/history")
    @Transactional(readOnly = true)
    public List<Event> history(@PathVariable String type, @PathVariable UUID id) {
        records.get(type, id);
        return db.resultQuery("""
                SELECT h.action, h.changes::text, u.name, h.created_at FROM platform.record_history h
                  LEFT JOIN platform.app_user u ON u.id = h.user_id
                 WHERE h.record_type = ? AND h.record_id = ?::uuid ORDER BY h.id DESC LIMIT 200
                """, type, id).fetch(r -> new Event(r.get(0, String.class), json.readTree(r.get(1, String.class)), r.get(2, String.class), r.get(3, OffsetDateTime.class)));
    }
}
