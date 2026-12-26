package com.modulyard.platform.internal.together;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Named filters, sorting and columns for a list. Sharing a view shares its settings, never extra access. */
@RestController
@RequestMapping("/api/views/{type}")
class SavedViews {

    record View(UUID id, String name, boolean shared, boolean mine, JsonNode settings) {}
    record NewView(String name, boolean shared, JsonNode settings) {}

    private final DSLContext db;
    private final JsonMapper json;

    SavedViews(DSLContext db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<View> list(@PathVariable String type) {
        var me = Actor.current().require(type + ".view") == null ? null : Actor.current().userId();
        return db.resultQuery("SELECT id, name, shared, user_id = ?::uuid, settings::text FROM platform.saved_view WHERE record_type = ? AND (shared OR user_id = ?::uuid) ORDER BY name, id",
                me, type, me).fetch(r -> new View(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, Boolean.class), json.readTree(r.get(4, String.class))));
    }

    /** Saving under a name you already use replaces that view. */
    @PostMapping
    @Transactional
    public void save(@PathVariable String type, @RequestBody NewView view) {
        var actor = Actor.current();
        actor.require(type + ".view");
        if (view.name() == null || view.name().isBlank() || view.name().length() > 80) throw Problem.invalidField("name", "Enter a name of up to 80 characters.");
        if (view.settings() == null || view.settings().toString().length() > 20_000) throw Problem.invalid("This view cannot be saved.");
        db.execute("""
                INSERT INTO platform.saved_view (company_id, user_id, record_type, name, shared, settings) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?::jsonb)
                ON CONFLICT (company_id, user_id, record_type, name) DO UPDATE SET shared = excluded.shared, settings = excluded.settings
                """, actor.companyId(), actor.userId(), type, view.name().strip(), view.shared(), view.settings().toString());
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void remove(@PathVariable String type, @PathVariable UUID id) {
        if (db.execute("DELETE FROM platform.saved_view WHERE id = ?::uuid AND record_type = ? AND user_id = ?::uuid", id, type, Actor.current().userId()) == 0) throw Problem.notFound();
    }
}
