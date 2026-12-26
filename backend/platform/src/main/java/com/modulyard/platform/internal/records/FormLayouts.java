package com.modulyard.platform.internal.records;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Where fields stand on a form. This is only about looks: hiding a field here does not keep it from anybody. */
@RestController
class FormLayouts {

    /** Either a heading or a field. */
    record Place(String heading, String field, boolean wide, boolean hidden) {}

    private static final TypeReference<List<Place>> PLACES = new TypeReference<>() {};

    private final DSLContext db;
    private final Types types;
    private final JsonMapper json;

    FormLayouts(DSLContext db, Types types, JsonMapper json) {
        this.db = db;
        this.types = types;
        this.json = json;
    }

    Map<String, List<Place>> all() {
        var all = new HashMap<String, List<Place>>();
        db.fetch("SELECT record_type, places FROM platform.form_layout").forEach(r -> all.put(r.get(0, String.class), json.readValue(r.get(1, JSONB.class).data(), PLACES)));
        return all;
    }

    @PutMapping("/api/form-layouts/{type}")
    @Transactional
    public void save(@PathVariable String type, @RequestBody List<Place> places) {
        Actor.current().require(CustomFields.MANAGE);
        var known = new HashMap<String, Field>();
        types.fields(types.get(type)).forEach(f -> known.put(f.name(), f));
        if (places.size() > 500) throw Problem.invalid("This form has too many parts.");
        var clean = new ArrayList<Place>();
        var used = new HashSet<String>();
        for (var p : places) {
            if (p.field() == null) {
                var heading = p.heading() == null ? "" : p.heading().strip();
                if (heading.isEmpty() || heading.length() > 80) throw Problem.invalid("Give each heading a text of up to 80 characters.");
                clean.add(new Place(heading, null, false, false));
                continue;
            }
            var field = known.get(p.field());
            // A field may have been removed while the page was open.
            if (field == null || !used.add(p.field())) continue;
            if (p.hidden() && field.required()) throw Problem.invalid("\"" + field.title() + "\" has to be filled in, so it cannot be left out.");
            clean.add(new Place(null, p.field(), p.wide(), p.hidden()));
        }
        db.execute("INSERT INTO platform.form_layout (company_id, record_type, places) VALUES (?::uuid, ?, ?::jsonb) ON CONFLICT (company_id, record_type) DO UPDATE SET places = excluded.places, updated_at = now()", Actor.current().requireCompany(), type, json.writeValueAsString(clean));
    }

    @DeleteMapping("/api/form-layouts/{type}")
    @Transactional
    public void usual(@PathVariable String type) {
        Actor.current().require(CustomFields.MANAGE);
        db.execute("DELETE FROM platform.form_layout WHERE record_type = ?", type);
    }
}
