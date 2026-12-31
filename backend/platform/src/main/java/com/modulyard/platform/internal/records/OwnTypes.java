package com.modulyard.platform.internal.records;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Kinds of records a company makes itself, such as "Vehicle" or "Complaint". They work like every other kind, with custom fields. */
@Component
public class OwnTypes {

    static final String MANAGE = "platform.own_types.manage";
    static final String START = "own.";
    private static final int MOST = 100;
    private static final String SELECT = "SELECT key, title, plural_title, icon, archived_at IS NOT NULL FROM platform.own_type";

    private final DSLContext db;

    OwnTypes(DSLContext db) { this.db = db; }

    private static RecordType type(Record r) {
        return new RecordType(START + r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), "platform.own_record", "name", Field.text("name", "Name").asRequired().searchable())
                .ownPart(r.get(0, String.class), r.get(3, String.class));
    }

    @Transactional(readOnly = true)
    public List<RecordType> all() { return db.fetch(SELECT + " WHERE archived_at IS NULL ORDER BY plural_title, key").map(OwnTypes::type); }

    /** Also one that was put away, as other records may still link to it. */
    @Transactional(readOnly = true)
    public Optional<RecordType> find(String key) { return key.startsWith(START) ? db.resultQuery(SELECT + " WHERE key = ?", key.substring(START.length())).fetchOptional(OwnTypes::type) : Optional.empty(); }

    @Transactional(readOnly = true)
    public boolean exists(String key) { return key.startsWith(START) && db.fetchOne("SELECT 1 FROM platform.own_type WHERE key = ? AND archived_at IS NULL LIMIT 1", key.substring(START.length())) != null; }

    /** The rights for these records, next to those of the modules. Empty when the company made no kinds of its own. */
    @Transactional(readOnly = true)
    public Optional<ModuleManifest> manifest() {
        var all = all();
        return all.isEmpty() ? Optional.empty() : Optional.of(new ModuleManifest("own", "Your own records", List.of(), all.stream().flatMap(t -> t.permissions().stream()).toList()));
    }

    /** @param everyone gives every role the right to see, add and change them; otherwise only roles of the person who makes it */
    record Wish(String title, String pluralTitle, String icon, Boolean everyone) {}
    record Own(String key, String title, String pluralTitle, String icon, boolean archived, int records) {}

    @RestController
    static class Web {

        private final DSLContext db;
        private final History history;

        Web(DSLContext db, History history) {
            this.db = db;
            this.history = history;
        }

        @GetMapping("/api/own-types")
        @Transactional(readOnly = true)
        public List<Own> list() {
            Actor.current().require(MANAGE);
            return db.fetch("SELECT key, title, plural_title, icon, archived_at IS NOT NULL, (SELECT count(*)::int FROM platform.own_record r WHERE r.type_key = t.key AND r.archived_at IS NULL) FROM platform.own_type t ORDER BY archived_at IS NOT NULL, plural_title")
                    .map(r -> new Own(START + r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Boolean.class), r.get(5, Integer.class)));
        }

        private static void check(Wish wish) {
            if (wish.title() == null || wish.title().isBlank() || wish.title().length() > 60) throw Problem.invalidField("title", "Enter a name of up to 60 characters.");
            if (wish.pluralTitle() == null || wish.pluralTitle().isBlank() || wish.pluralTitle().length() > 60) throw Problem.invalidField("pluralTitle", "Enter a name of up to 60 characters.");
            if (wish.icon() == null || !wish.icon().matches("[a-z0-9-]{1,40}")) throw Problem.invalidField("icon", "Choose a picture from the list.");
        }

        @PostMapping("/api/own-types")
        @Transactional
        public Map<String, String> add(@RequestBody Wish wish) {
            var actor = Actor.current();
            actor.require(MANAGE);
            check(wish);
            // One at a time, so two people cannot take the same key.
            db.execute("SELECT 1 FROM platform.company WHERE id = ?::uuid FOR UPDATE", actor.requireCompany());
            var used = db.fetch("SELECT key FROM platform.own_type").getValues(0, String.class);
            if (used.size() >= MOST) throw Problem.invalid("A company can have up to 100 kinds of its own.");
            var base = wish.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^[^a-z]+|_+$", "");
            var start = base.isEmpty() ? "record" : base.length() > 34 ? base.substring(0, 34) : base;
            var key = start;
            for (int i = 2; used.contains(key); i++) key = start + "_" + i;
            var id = db.fetchSingle("INSERT INTO platform.own_type (company_id, key, title, plural_title, icon) VALUES (?::uuid, ?, ?, ?, ?) RETURNING id", actor.companyId(), key, wish.title().strip(), wish.pluralTitle().strip(), wish.icon()).get(0, UUID.class);
            var made = START + key;
            boolean everyone = Boolean.TRUE.equals(wish.everyone());
            for (var right : List.of("view", "create", "edit", "archive", "export")) {
                boolean usual = everyone && !right.equals("archive") && !right.equals("export");
                db.execute("""
                        INSERT INTO platform.role_permission (company_id, role_id, permission, scope) SELECT r.company_id, r.id, ?, ? FROM platform.role r
                         WHERE NOT r.owner AND NOT r.guest AND (r.ready_made IS DISTINCT FROM 'AUDITOR' OR ?) AND (? OR r.id IN (SELECT mr.role_id FROM platform.membership_role mr JOIN platform.membership m ON m.id = mr.membership_id WHERE m.user_id = ?::uuid))""",
                        made + "." + right, Scope.ALL.name(), right.equals("view"), usual, actor.userId());
            }
            history.add("own_type", id, "created", Map.of("title", new History.Change(null, wish.title())));
            return Map.of("key", made);
        }

        private UUID change(String key, String sql, Object... values) {
            Actor.current().require(MANAGE);
            if (!key.startsWith(START)) throw Problem.notFound();
            var all = new java.util.ArrayList<Object>(List.of(values));
            all.add(key.substring(START.length()));
            var row = db.fetchOne("UPDATE platform.own_type SET " + sql + " WHERE key = ? RETURNING id", all.toArray());
            if (row == null) throw Problem.notFound();
            return row.get(0, UUID.class);
        }

        @PutMapping("/api/own-types/{key}")
        @Transactional
        public void rename(@PathVariable String key, @RequestBody Wish wish) {
            check(wish);
            history.add("own_type", change(key, "title = ?, plural_title = ?, icon = ?", wish.title().strip(), wish.pluralTitle().strip(), wish.icon()), "changed");
        }

        /** The records stay, and come back with it. */
        @DeleteMapping("/api/own-types/{key}")
        @Transactional
        public void putAway(@PathVariable String key) { history.add("own_type", change(key, "archived_at = coalesce(archived_at, now())"), "archived"); }

        @PostMapping("/api/own-types/{key}/restore")
        @Transactional
        public void restore(@PathVariable String key) { history.add("own_type", change(key, "archived_at = NULL"), "restored"); }
    }
}
