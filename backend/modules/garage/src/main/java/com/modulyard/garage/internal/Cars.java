package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
import static com.modulyard.garage.internal.Settings.blank;
import static com.modulyard.garage.internal.Settings.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The file of each car: its technical details, the days that must not be missed, and what was put off. */
@Component
class Cars {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Settings settings;
    private final Letters letters;

    Cars(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Settings settings, Letters letters) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.settings = settings;
        this.letters = letters;
    }

    private String name(UUID device) { return db.fetchSingle("SELECT name || CASE WHEN plate IS NULL OR position(lower(plate) IN lower(name)) > 0 THEN '' ELSE ', ' || plate END FROM repairs.device WHERE id = ?::uuid", device).get(0, String.class); }
    /** The file of this car, started when there is none yet. */
    UUID of(UUID device) {
        // Two people who open the same car at once get the same file.
        db.fetch("SELECT 1 FROM repairs.device WHERE id = ?::uuid FOR UPDATE", device);
        var known = db.fetchOne("SELECT id FROM garage.vehicle WHERE device_id = ?::uuid", device);
        if (known != null) {
            db.execute("UPDATE garage.vehicle SET name = ? WHERE id = ?::uuid AND name <> ?", name(device), known.get(0), name(device));
            return known.get(0, UUID.class);
        }
        return Actor.withModuleRights(() -> records.getObject().make(VEHICLE, with("deviceId", device)));
    }

    void check(Draft d) {
        if (d.link("deviceId") == null) return;
        var id = d.isNew() ? null : d.before().id();
        if (db.fetchOne("SELECT 1 FROM garage.vehicle WHERE device_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("deviceId"), id) != null) d.problem("deviceId", "This car has a file already.");
        d.set("name", name(d.link("deviceId")));
        for (var f : List.of("powerKw", "wheelTorque")) if (d.get(f) instanceof Integer n && n < 1) d.problem(f, "Use more than 0.");
        for (var f : List.of("oilLitres", "pressureFront", "pressureRear")) if (d.number(f) != null && d.number(f).signum() <= 0) d.problem(f, "Use more than 0.");
        var lines = d.lines("dates");
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            for (var f : List.of("everyMonths", "atMeter", "everyMeter")) if (l.get(f) instanceof Integer n && n < 1) d.problem("dates." + i + "." + f, "Use 1 or more.");
            if (l.get("onDate") == null && l.get("atMeter") == null) d.problem("dates." + i + ".onDate", "Enter a day or a distance.");
        }
    }
    /** It was done, so the next time moves on. What does not come back disappears from the list. */
    void done(Rec car, UUID line, LocalDate on, Integer meter) {
        var day = on == null ? companies.get().today() : on;
        if (day.isAfter(companies.get().today())) throw Problem.invalidField("on", "This day has not come yet.");
        var lines = new ArrayList<Map<String, Object>>();
        String what = null;
        for (var l : car.lines("dates")) {
            var next = new HashMap<>(l);
            if (l.get("id").equals(line)) {
                what = (String) l.get("text");
                next.put("onDate", l.get("everyMonths") instanceof Integer n ? day.plusMonths(n) : null);
                next.put("atMeter", l.get("everyMeter") instanceof Integer n && meter != null ? Integer.valueOf(meter + n) : null);
                if (next.get("onDate") == null && next.get("atMeter") == null) continue;
            }
            lines.add(next);
        }
        if (what == null) throw Problem.notFound();
        records.getObject().set(VEHICLE, car.id(), with("dates", lines), what + " done");
    }

    // ---- what was put off

    void checkLater(Draft d) {
        if (d.isNew()) { d.setIfEmpty("foundOn", companies.get().today()); d.setIfEmpty("state", "OPEN"); }
        if (d.number("price") != null && d.number("price").signum() < 0) d.problem("price", "Use 0 or more.");
    }
    void drop(Rec later, String state, String did) {
        if (!later.is("state", "OPEN")) throw Problem.conflict("This is not open any more.");
        records.getObject().set(LATER, later.id(), with("state", state), did);
    }

    // ---- every morning

    /** One letter for each car, whatever is due on it. */
    void daily(LocalDate today) {
        var s = settings.get();
        db.execute("UPDATE garage.drive SET licence = NULL, licence_until = NULL WHERE state = 'BACK' AND licence IS NOT NULL AND back_at < now() - interval '180 days'");
        if (!s.dueMail()) return;
        record Due(UUID line, UUID later, String text) {}
        var all = new java.util.LinkedHashMap<UUID, List<Due>>();
        for (var r : db.fetch("""
                SELECT v.device_id, l.id, NULL::uuid, l.text, l.on_date FROM garage.vehicle_date l JOIN garage.vehicle v ON v.id = l.parent_id AND v.archived_at IS NULL WHERE l.on_date BETWEEN ?::date - 7 AND ?::date + ? AND l.told_for IS DISTINCT FROM l.on_date
                UNION ALL SELECT t.device_id, NULL, t.id, t.name, NULL FROM garage.later t WHERE t.state = 'OPEN' AND t.archived_at IS NULL AND t.remind_on <= ?::date AND t.reminded_on IS NULL ORDER BY 1, 5""", today, today, s.dueDays(), today))
            all.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(new Due(r.get(1, UUID.class), r.get(2, UUID.class), r.get(3) + (r.get(4) == null ? "" : ": " + companies.get().date(r.get(4, LocalDate.class)))));
        all.forEach((device, dues) -> {
            // Nobody is asked to come while the car is here, or when they do not want these letters.
            if (db.fetchOne("SELECT 1 FROM repairs.device d WHERE d.id = ?::uuid AND d.reminders AND d.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM repairs.job j WHERE j.device_id = d.id AND j.state NOT IN ('RETURNED', 'CANCELLED') AND j.archived_at IS NULL) LIMIT 1", device) == null) return;
            of(device);
            if (!letters.due(device, dues.stream().map(Due::text).toList())) return;
            for (var due : dues) {
                if (due.line() != null) db.execute("UPDATE garage.vehicle_date SET told_for = on_date WHERE id = ?::uuid", due.line());
                else db.execute("UPDATE garage.later SET reminded_on = ?::date WHERE id = ?::uuid", today, due.later());
            }
        });
    }
}
