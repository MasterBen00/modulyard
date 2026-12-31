package com.modulyard.farm.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** How this farm measures, and what strangers may see. */
@Component
class Settings {

    /** @param warehouse where goods come from and the harvest goes, or null for the first one; @param hourCost what an hour of work costs us; @param showField whether the page of a harvest names the field; @param readyDays crops show up so many days before they are ready; @param dueDays and animals before they give birth */
    record Values(String areaUnit, String weightUnit, UUID warehouse, BigDecimal hourCost, boolean pageOpen, String note, boolean showField, int readyDays, int dueDays) {}

    static final Values USUAL = new Values("HA", "KG", null, BigDecimal.ZERO, false, null, true, 7, 14);
    private static final Map<String, String> AREAS = Map.of("HA", "ha", "ACRE", "acre", "SQM", "m²");

    private final DSLContext db;

    Settings(DSLContext db) { this.db = db; }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static String blank(String text) { return text == null || text.isBlank() ? null : text.strip(); }
    static String area(Values v) { return AREAS.get(v.areaUnit()); }
    static String weight(Values v) { return v.weightUnit().equals("KG") ? "kg" : "lb"; }

    Values get() {
        var r = db.fetchOne("SELECT area_unit, weight_unit, warehouse_id, hour_cost, page_open, note, show_field, ready_days, due_days FROM farm.settings");
        return r == null ? USUAL : new Values(r.get(0, String.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, BigDecimal.class), r.get(4, Boolean.class), r.get(5, String.class), r.get(6, Boolean.class), r.get(7, Integer.class), r.get(8, Integer.class));
    }

    UUID warehouse() {
        var chosen = get().warehouse();
        var r = db.fetchOne("SELECT id FROM inventory.warehouse WHERE archived_at IS NULL ORDER BY (id = ?::uuid) DESC NULLS LAST, created_at, id LIMIT 1", chosen);
        if (r == null) throw Problem.conflict("Add a warehouse first. It can be a barn or a cold store.");
        return r.get(0, UUID.class);
    }

    void save(Values v) {
        var wrong = new HashMap<String, String>();
        if (v.areaUnit() == null || !AREAS.containsKey(v.areaUnit())) wrong.put("areaUnit", "Choose one.");
        if (v.weightUnit() == null || !v.weightUnit().equals("KG") && !v.weightUnit().equals("LB")) wrong.put("weightUnit", "Choose one.");
        if (v.hourCost() == null || v.hourCost().signum() < 0) wrong.put("hourCost", "Use 0 or more.");
        if (v.readyDays() < 1 || v.readyDays() > 60) wrong.put("readyDays", "Use 1 to 60.");
        if (v.dueDays() < 1 || v.dueDays() > 90) wrong.put("dueDays", "Use 1 to 90.");
        if (v.note() != null && v.note().length() > 4000) wrong.put("note", "Use at most 4000 characters.");
        if (v.warehouse() != null && db.fetchOne("SELECT 1 FROM inventory.warehouse WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", v.warehouse()) == null) wrong.put("warehouse", "Choose one of the list.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        // Areas are kept in one unit. Changing its name would change every field.
        if (!v.areaUnit().equals(get().areaUnit()) && db.fetchOne("SELECT 1 FROM farm.field LIMIT 1") != null) throw Problem.invalidField("areaUnit", "There are fields already, measured in the old unit.");
        if (!v.weightUnit().equals(get().weightUnit()) && db.fetchOne("SELECT 1 FROM farm.event WHERE kind = 'WEIGHT' LIMIT 1") != null) throw Problem.invalidField("weightUnit", "Animals were weighed already, in the old unit.");
        db.execute("DELETE FROM farm.settings");
        db.execute("INSERT INTO farm.settings (company_id, area_unit, weight_unit, warehouse_id, hour_cost, page_open, note, show_field, ready_days, due_days) VALUES (?::uuid, ?, ?, ?::uuid, ?, ?, ?, ?, ?, ?)",
                Actor.current().requireCompany(), v.areaUnit(), v.weightUnit(), v.warehouse(), v.hourCost(), v.pageOpen(), blank(v.note()), v.showField(), v.readyDays(), v.dueDays());
    }
}
