package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Who may open, change or manage folders and documents. The database holds the rules and hides what a person may not open,
 * see V1__documents.sql. This class explains the rules, changes them, and gives a clear message where the database would only say no.
 */
@Component
class Access {

    static final int OPEN = 1, CHANGE = 2, MANAGE = 3;
    private static final int MOST_LEVELS = 20;

    record Rule(UUID personId, UUID roleId, boolean everyone, int level) {}
    record Change(boolean ownRulesOnly, List<Rule> rules) {}
    record Named(UUID id, String name) {}
    /** @param from the folder the rule belongs to, or null when it belongs to this folder or document itself */
    record RuleView(UUID personId, UUID roleId, boolean everyone, String name, int level, String from) {}
    record Person(UUID id, String name, int level, List<String> why) {}
    record View(int level, boolean ownRulesOnly, String owner, List<RuleView> rules, List<Person> people, List<Named> roles) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final History history;
    private final TransactionTemplate transaction;

    Access(DSLContext db, ObjectProvider<Records> records, History history, TransactionTemplate transaction) {
        this.transaction = transaction;
        this.db = db;
        this.records = records;
        this.history = history;
    }

    /** 0 when the person may not open it. */
    int level(String type, UUID id) {
        // The database knows the person only inside a transaction.
        return transaction.execute(s -> db.fetchSingle("SELECT documents." + (type.equals(FOLDER) ? "folder" : "document") + "_level(?::uuid)", id).get(0, Integer.class));
    }

    void need(String type, UUID id, int level) {
        int mine = id == null ? 0 : level(type, id);
        if (mine == 0) throw Problem.notFound();
        var what = type.equals(FOLDER) ? "this folder" : "this document";
        if (mine < level) throw Problem.notAllowed(level == MANAGE ? "You need to manage " + what + " to do this." : "You can open " + what + ", but not change it.");
    }

    /** The rules of the folder and the limits of the role both have to allow it. */
    boolean mayEdit(String type, UUID id) {
        if (!Actor.current().can(type + ".edit") || level(type, id) < CHANGE) return false;
        var limit = Limit.of(type + ".edit");
        var values = new ArrayList<Object>(List.of(id));
        values.addAll(limit.values());
        return transaction.execute(s -> db.fetchOne("SELECT 1 FROM " + type + " t WHERE t.id = ?::uuid" + limit.sql() + " LIMIT 1", values.toArray())) != null;
    }

    /** For the buttons and pages of our own. Everything that goes through records is checked there. */
    void edit(String type, UUID id, int level) {
        Actor.current().require(type + ".edit");
        records.getObject().get(type, id);
        need(type, id, level);
        if (!mayEdit(type, id)) throw Problem.notAllowed("Your role lets you change only your own or your team's here.");
    }

    /** For our own work after the person was checked, such as finishing a review. Needs a transaction. */
    <T> T asModule(Supplier<T> work) {
        var before = db.fetchSingle("SELECT coalesce(current_setting('documents.everything', true), '')").get(0, String.class);
        db.execute("SELECT set_config('documents.everything', 'on', true)");
        // After a failure the whole transaction is undone, and this setting with it.
        var result = Actor.withModuleRights(work);
        db.execute("SELECT set_config('documents.everything', ?, true)", before);
        return result;
    }

    private boolean all() {
        return db.fetchSingle("SELECT documents.sees_all()").get(0, Boolean.class);
    }

    // Rules before saving

    void checkFolder(Draft folder) {
        var before = folder.before();
        var parent = folder.link("parentId");
        boolean moved = folder.isNew() ? parent != null : !Objects.equals(parent, before.link("parentId"));
        if (!folder.isNew() && (moved || !Objects.equals(folder.get("ownerId"), before.get("ownerId")))) need(FOLDER, before.id(), MANAGE);
        if (folder.isNew() && !Objects.equals(folder.get("ownerId"), Actor.current().userId()) && !(parent == null ? all() : level(FOLDER, parent) == MANAGE)) folder.problem("ownerId", "You can only make folders of your own here.");
        if (parent == null && folder.isNew() && !all() && db.fetchSingle("SELECT documents.me()").get(0) == null) folder.problem("parentId", "Choose the folder to put it in.");
        if (!folder.isNew() && !Objects.equals(folder.get("ownerId"), before.get("ownerId")) && !stays("NOT f.own_rules_only AND documents.folder_level(f.parent_id) >= 2 OR EXISTS (SELECT 1 FROM documents.access_rule r WHERE r.folder_id = f.id AND r.level >= 2 AND (r.everyone OR r.person_id = documents.me() OR r.role_id = ANY(documents.roles_of(documents.me()))))", FOLDER, before.id())) {
            folder.problem("ownerId", LOST);
        }
        if (parent != null && moved) {
            mayFill(folder, "parentId", parent);
            // One at a time, so two people cannot put two folders into each other.
            db.execute("SELECT pg_advisory_xact_lock(hashtextextended('documents.folder ' || ?::text, 0))", Actor.current().requireCompany().toString());
            var above = db.fetch("SELECT documents.folder_path(?::uuid)", parent).getValues(0, UUID.class);
            if (!folder.isNew() && above.contains(before.id())) folder.problem("parentId", "A folder cannot be inside itself.");
            if (above.size() >= MOST_LEVELS) folder.problem("parentId", "Folders can go " + MOST_LEVELS + " deep at most.");
        }
        if (folder.text("name") != null && (moved || folder.isNew() || !folder.text("name").equals(before.text("name")))
                && db.fetchOne("SELECT 1 FROM documents.folder WHERE parent_id IS NOT DISTINCT FROM ?::uuid AND lower(name) = lower(?) AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", parent, folder.text("name"), folder.isNew() ? null : before.id()) != null) {
            folder.problem("name", "There is already a folder with this name here.");
        }
    }

    void checkPlace(Draft document) {
        var before = document.before();
        var folder = document.link("folderId");
        if (folder != null && (document.isNew() || !folder.equals(before.link("folderId")))) mayFill(document, "folderId", folder);
        if (document.isNew() ? !Objects.equals(document.get("ownerId"), Actor.current().userId()) : !Objects.equals(document.get("ownerId"), before.get("ownerId"))) {
            if (document.isNew()) { if (folder != null && level(FOLDER, folder) < MANAGE) document.problem("ownerId", "You need to manage the folder to add documents for somebody else."); }
            else {
                need(DOCUMENT, before.id(), MANAGE);
                if ((folder == null || level(FOLDER, folder) < CHANGE) && !stays("f.id IN (SELECT documents.my_documents(2))", DOCUMENT, before.id())) document.problem("ownerId", LOST);
            }
        }
    }

    private static final String LOST = "You could not open this any more. Give yourself access with a rule first.";

    /** @param without what still lets the person change it, apart from being the owner */
    private boolean stays(String without, String type, UUID id) {
        return all() || db.fetchSingle("SELECT " + without + " FROM " + type + " f WHERE f.id = ?::uuid", id).get(0, Boolean.class);
    }

    private void mayFill(Draft draft, String field, UUID folder) {
        var found = db.fetchOne("SELECT archived_at IS NOT NULL FROM documents.folder WHERE id = ?::uuid", folder);
        if (found == null) draft.problem(field, "Choose one from the list.");
        else if (found.get(0, Boolean.class)) draft.problem(field, "This folder is in the recycle bin.");
        else if (level(FOLDER, folder) < CHANGE) draft.problem(field, "You can open this folder, but not add to it.");
    }

    void archiveFolder(Rec folder) {
        if (asModule(() -> db.fetchOne("SELECT 1 FROM documents.document WHERE folder_id = ?::uuid AND archived_at IS NULL UNION ALL SELECT 1 FROM documents.folder WHERE parent_id = ?::uuid AND archived_at IS NULL LIMIT 1", folder.id(), folder.id())) != null) {
            throw Problem.invalid("This folder is not empty. Move or archive what is in it first.");
        }
    }

    /** Nothing comes back into a folder that is still in the recycle bin itself. */
    @EventListener
    void restored(RecordChanged change) {
        var type = change.type();
        if (!change.action().equals("restored") || !(type.equals(FOLDER) || type.equals(DOCUMENT))) return;
        var gone = db.fetchOne("SELECT 1 FROM documents.folder f WHERE f.archived_at IS NOT NULL AND f.id = (SELECT " + (type.equals(FOLDER) ? "parent_id FROM documents.folder" : "folder_id FROM documents.document") + " WHERE id = ?::uuid) LIMIT 1", change.id());
        if (gone != null) throw Problem.invalid("Its folder is in the recycle bin too. Restore the folder first.");
    }

    Optional<String> locked(String type, Rec record) {
        return level(type, record.id()) >= CHANGE ? Optional.empty() : Optional.of("You can open this " + (type.equals(FOLDER) ? "folder" : "document") + ", but not change it.");
    }

    // Showing and changing the rules

    View view(String type, UUID id) {
        var record = records.getObject().get(type, id);
        boolean folder = type.equals(FOLDER);
        int mine = level(type, id);
        // A folder above can be closed to the person who asks. Its rules still count, but its name stays hidden.
        var names = db.fetch("SELECT id, name FROM documents.folder WHERE id IN (SELECT documents.folder_path(?::uuid))", folder ? id : record.link("folderId")).intoMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
        var roles = db.fetch("SELECT id, name FROM platform.role ORDER BY name").intoMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
        var people = new LinkedHashMap<UUID, Person>();
        db.fetch("SELECT w.person_id, u.name, w.level, w.why, w.role_id, w.folder_id FROM documents.who(?::uuid, ?::uuid) w JOIN platform.app_user u ON u.id = w.person_id ORDER BY u.name, w.person_id, w.level DESC, w.why", folder ? null : id, folder ? id : null).forEach(r -> {
            var place = r.get(5, UUID.class) == null ? "this document" : r.get(5, UUID.class).equals(id) ? "this folder" : place(names, r.get(5, UUID.class));
            var why = switch (r.get(3, String.class)) {
                case "COMPANY_OWNER" -> "Owner of the company, who can open everything";
                case "DOCUMENT_OWNER" -> "Owner of this document";
                case "FOLDER_OWNER" -> "Owner of " + place;
                case "APPROVER" -> "Was asked to approve this document";
                case "EVERYONE" -> "Rule for everyone on " + place;
                case "ROLE" -> "Rule for the role " + roles.get(r.get(4, UUID.class)) + " on " + place;
                default -> "Rule for this person on " + place;
            };
            var person = people.computeIfAbsent(r.get(0, UUID.class), k -> new Person(k, r.get(1, String.class), r.get(2, Integer.class), new ArrayList<>()));
            person.why().add(why + (r.get(2, Integer.class) < person.level() ? " (" + words(r.get(2, Integer.class)) + ")" : ""));
        });
        return new View(mine, folder && record.yes("ownRulesOnly"), record.labels().get("ownerId"), rules(folder, id, record, names, roles), List.copyOf(people.values()),
                mine < MANAGE ? List.of() : roles.entrySet().stream().map(r -> new Named(r.getKey(), r.getValue())).toList());
    }

    private static String place(Map<UUID, String> names, UUID folder) {
        return names.containsKey(folder) ? "the folder " + names.get(folder) : "a folder above that you cannot open";
    }

    static String words(int level) {
        return level == MANAGE ? "can manage" : level == CHANGE ? "can change" : "can open";
    }

    private List<RuleView> rules(boolean folder, UUID id, Rec record, Map<UUID, String> names, Map<UUID, String> roles) {
        // The rules above count until a folder that has only its own.
        return asModule(() -> db.fetch("""
                WITH RECURSIVE up AS (
                    SELECT id, parent_id, own_rules_only, 1 AS depth FROM documents.folder WHERE id = ?::uuid
                    UNION ALL SELECT f.id, f.parent_id, f.own_rules_only, u.depth + 1 FROM up u JOIN documents.folder f ON f.id = u.parent_id WHERE NOT u.own_rules_only AND u.depth < 50)
                SELECT r.person_id, r.role_id, r.everyone, r.level, r.folder_id, p.name FROM documents.access_rule r LEFT JOIN up ON up.id = r.folder_id LEFT JOIN platform.app_user p ON p.id = r.person_id
                 WHERE up.id IS NOT NULL OR r.document_id = ?::uuid ORDER BY up.depth NULLS FIRST, r.everyone DESC, r.role_id NULLS LAST, r.id
                """, folder ? id : record.link("folderId"), folder ? null : id)).map(r -> {
            var from = r.get(4, UUID.class);
            return new RuleView(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, Boolean.class), r.get(2, Boolean.class) ? "Everyone" : r.get(1) != null ? roles.get(r.get(1, UUID.class)) : r.get(5, String.class),
                    r.get(3, Integer.class), from == null || (folder && from.equals(id)) ? null : place(names, from));
        });
    }

    /** Replaces the rules of this folder or document itself. */
    void change(String type, UUID id, Change wish) {
        boolean folder = type.equals(FOLDER);
        edit(type, id, MANAGE);
        var record = records.getObject().lock(type, id);
        if (record.archived()) throw Problem.conflict("Restore this first.");
        var rules = wish.rules() == null ? List.<Rule>of() : wish.rules();
        if (rules.size() > 200) throw Problem.invalid("Use at most 200 rules. A role is easier to look after than many people.");
        var seen = new java.util.HashSet<Object>();
        for (var rule : rules) {
            if ((rule.personId() == null ? 0 : 1) + (rule.roleId() == null ? 0 : 1) + (rule.everyone() ? 1 : 0) != 1) throw Problem.invalid("Each rule is for one person, one role or everyone.");
            if (rule.level() < OPEN || rule.level() > MANAGE) throw Problem.invalid("Choose what the rule allows.");
            if (!seen.add(rule.everyone() ? "everyone" : rule.personId() != null ? rule.personId() : rule.roleId())) throw Problem.invalid("Somebody is here twice.");
            if (rule.personId() != null && db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid LIMIT 1", rule.personId()) == null
                    || rule.roleId() != null && db.fetchOne("SELECT 1 FROM platform.role WHERE id = ?::uuid LIMIT 1", rule.roleId()) == null) throw Problem.invalid("Choose people and roles from the list.");
        }
        var column = folder ? "folder_id" : "document_id";
        var before = own(column, id);
        // Checked above. While the rules are being replaced, the person may for a moment have no rule at all.
        asModule(() -> {
            db.execute("DELETE FROM documents.access_rule WHERE " + column + " = ?::uuid", id);
            for (var rule : rules) db.execute("INSERT INTO documents.access_rule (company_id, " + column + ", person_id, role_id, everyone, level) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?)", Actor.current().requireCompany(), id, rule.personId(), rule.roleId(), rule.everyone(), rule.level());
            if (folder && record.yes("ownRulesOnly") != wish.ownRulesOnly()) records.getObject().set(FOLDER, id, Map.of("ownRulesOnly", wish.ownRulesOnly()), "access changed");
            return null;
        });
        if (level(type, id) < MANAGE) throw Problem.invalid("Keep a rule that lets you manage this yourself.");
        var after = own(column, id);
        if (!before.equals(after)) history.add(type, id, "access changed", Map.of("Access", new History.Change(before, after)));
    }

    private String own(String column, UUID id) {
        return String.join(", ", db.fetch("SELECT CASE WHEN r.everyone THEN 'Everyone' ELSE coalesce(p.name, o.name) END, r.level FROM documents.access_rule r LEFT JOIN platform.app_user p ON p.id = r.person_id LEFT JOIN platform.role o ON o.id = r.role_id WHERE r." + column + " = ?::uuid ORDER BY 1, 2", id)
                .map(r -> r.get(0) + " " + words(r.get(1, Integer.class))));
    }
}
