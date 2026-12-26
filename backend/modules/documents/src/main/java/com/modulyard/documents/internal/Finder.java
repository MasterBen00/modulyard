package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The folder tree, and search by name, tag and text inside files. The database leaves out what the person may not open. */
@Component
class Finder {

    record Folder(UUID id, UUID parentId, String name, int level, boolean ownRulesOnly, boolean mayEdit) {}
    record Search(String text, String tag, UUID folder) {}
    /** @param where NAME, TAG or TEXT; @param snippet the words around the found text */
    record Hit(UUID id, String name, String kind, String state, UUID folderId, String folder, String where, String snippet) {}
    record Tag(String name, long count) {}

    private static final int MOST = 50;
    private static final int AROUND = 80;

    private final DSLContext db;

    Finder(DSLContext db) {
        this.db = db;
    }

    /** A folder whose parent is hidden from this person has no parent here, so it shows at the top. */
    List<Folder> folders() {
        var limit = Limit.of(FOLDER + ".view");
        boolean edit = Actor.current().can(FOLDER + ".edit");
        var values = new ArrayList<Object>();
        String mayEdit = "false";
        if (edit) {
            var own = Limit.of(FOLDER + ".edit");
            mayEdit = "true" + own.sql();
            values.addAll(own.values());
        }
        values.addAll(limit.values());
        return db.resultQuery("SELECT t.id, p.id, t.name, coalesce(l.level, 3), t.own_rules_only, " + mayEdit + " FROM documents.folder t LEFT JOIN documents.folder p ON p.id = t.parent_id LEFT JOIN documents.my_folder_levels() l ON l.folder_id = t.id WHERE t.archived_at IS NULL" + limit.sql()
                + " ORDER BY lower(t.name), t.id LIMIT 5000", values.toArray()).fetch(r -> new Folder(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Boolean.class), r.get(5, Boolean.class)));
    }

    /** Documents this person may open in folders they may not. */
    List<Hit> loose() {
        var limit = Limit.now();
        return db.resultQuery("SELECT t.id, t.name, t.kind, t.state, t.folder_id FROM documents.document t WHERE t.archived_at IS NULL AND t.folder_id NOT IN (SELECT f.id FROM documents.folder f)" + limit.sql() + " ORDER BY t.name, t.id LIMIT 200", limit.values().toArray())
                .fetch(r -> new Hit(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), null, null, null));
    }

    List<Tag> tags() {
        var limit = Limit.now();
        return db.resultQuery("SELECT g.tag, count(*) FROM documents.document t CROSS JOIN unnest(t.tags) AS g(tag) WHERE t.archived_at IS NULL" + limit.sql() + " GROUP BY 1 ORDER BY 2 DESC, 1 LIMIT 100", limit.values().toArray())
                .fetch(r -> new Tag(r.get(0, String.class), r.get(1, Long.class)));
    }

    List<Hit> search(Search wish) {
        var limit = Limit.now();
        var text = wish.text() == null ? "" : wish.text().strip();
        boolean tagged = wish.tag() != null && !wish.tag().isBlank();
        if (text.length() < 2 && !tagged) throw Problem.invalidField("text", "Type at least 2 letters.");
        if (text.length() > 200) throw Problem.invalidField("text", "Use at most 200 letters.");
        var pattern = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var values = new ArrayList<Object>(java.util.Arrays.asList(pattern, pattern, pattern, pattern, pattern));
        var sql = new StringBuilder("""
                WITH inside AS MATERIALIZED (SELECT v AS id FROM documents.versions_saying(?) v)
                SELECT t.id, t.name, t.kind, t.state, t.folder_id, f.name,
                       CASE WHEN t.name ILIKE ? OR t.file_name ILIKE ? THEN 1 WHEN EXISTS (SELECT 1 FROM unnest(t.tags) g WHERE g ILIKE ?) THEN 2 ELSE 3 END AS place, t.version_id
                  FROM documents.document t LEFT JOIN documents.folder f ON f.id = t.folder_id
                 WHERE t.archived_at IS NULL AND (t.name ILIKE ? OR t.file_name ILIKE ? OR EXISTS (SELECT 1 FROM unnest(t.tags) g WHERE g ILIKE ?) OR t.version_id IN (SELECT id FROM inside))""");
        values.addAll(List.of(pattern, pattern));
        if (tagged) { sql.append(" AND ? = ANY(t.tags)"); values.add(wish.tag().strip()); }
        if (wish.folder() != null) {
            sql.append(" AND t.folder_id IN (WITH RECURSIVE down AS (SELECT id FROM documents.folder WHERE id = ?::uuid UNION SELECT c.id FROM documents.folder c JOIN down ON c.parent_id = down.id) SELECT id FROM down)");
            values.add(wish.folder());
        }
        values.addAll(limit.values());
        return db.fetch(sql + limit.sql() + " ORDER BY place, lower(t.name), t.id LIMIT " + MOST, values.toArray()).map(r -> {
            int place = r.get(6, Integer.class);
            return new Hit(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, String.class),
                    place == 1 ? "NAME" : place == 2 ? "TAG" : "TEXT", place == 3 ? snippet(r.get(7, UUID.class), text) : null);
        });
    }

    private String snippet(UUID version, String text) {
        var found = db.fetchOne("SELECT substr(t.text, greatest(x.at - ?::int, 1), ?::int), x.at > ?::int + 1, length(t.text) > x.at + ?::int FROM documents.version_text t CROSS JOIN LATERAL (SELECT position(lower(?) IN lower(t.text)) AS at) x WHERE t.version_id = ?::uuid AND x.at > 0",
                AROUND, 2 * AROUND + text.length(), AROUND, AROUND + text.length(), text, version);
        return found == null ? null : (found.get(1, Boolean.class) ? "…" : "") + found.get(0, String.class).replaceAll("\\s+", " ").strip() + (found.get(2, Boolean.class) ? "…" : "");
    }
}
