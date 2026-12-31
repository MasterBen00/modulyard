package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.internal.Visits.blank;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Kinds of visits, the people who go, and where they go. */
@Component
class Places {

    static final List<String> DAYS = List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
    private static final String OPEN = " AND state NOT IN ('DONE', 'CANCELLED') AND archived_at IS NULL";

    private final DSLContext db;

    Places(DSLContext db) { this.db = db; }

    void checkKind(Draft d) {
        if (d.get("minutes") instanceof Integer n && (n < 5 || n > 1440)) d.problem("minutes", "Use 5 to 1440.");
        for (var f : List.of("price", "hourPrice")) if (d.get(f) instanceof BigDecimal n && n.signum() < 0) d.problem(f, "Use 0 or more.");
    }
    void checkWorker(Draft d) {
        if (blank(d.text("name")) == null && d.link("personId") != null) d.set("name", db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", d.link("personId")).get(0));
        for (var f : List.of("starts", "ends")) if (d.text(f) != null && !d.text(f).matches("([01]\\d|2[0-3]):[0-5]\\d")) d.problem(f, "Write the time like 08:00.");
        if (d.problems().isEmpty() && d.text("starts") != null && d.text("ends") != null && d.text("ends").compareTo(d.text("starts")) <= 0) d.problem("ends", "This must be after the start.");
        var days = Visits.tags(d.get("days")).stream().map(String::toUpperCase).toList();
        if (!Set.copyOf(DAYS).containsAll(days)) d.problem("days", "Write MON, TUE, WED, THU, FRI, SAT or SUN.");
        else d.set("days", days.toArray(String[]::new));
        if (d.link("personId") != null && db.fetchOne("SELECT 1 FROM fieldservice.worker WHERE person_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("personId"), id(d)) != null) d.problem("personId", "This person is a technician already.");
    }
    void archiveWorker(Rec r) { if (db.fetchOne("SELECT 1 FROM fieldservice.visit WHERE worker_id = ?::uuid" + OPEN + " LIMIT 1", r.id()) != null) throw Problem.conflict("Give the open visits to somebody else first."); }

    void checkSite(Draft d) {
        if (d.link("contactId") != null) {
            if (blank(d.text("name")) == null) d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0));
            if (blank(d.text("address")) == null) {
                var a = db.fetchOne("SELECT concat_ws(', ', line1, line2, nullif(concat_ws(' ', postcode, city), '')), lat, lng, city FROM contacts.address WHERE parent_id = ?::uuid ORDER BY position LIMIT 1", d.link("contactId"));
                if (a == null || blank(a.get(0, String.class)) == null) d.problem("address", "Write the address. The customer has none.");
                else {
                    d.set("address", a.get(0));
                    d.setIfEmpty("area", a.get(3));
                    if (d.get("lat") == null && a.get(1) != null && a.get(2) != null) { d.set("lat", a.get(1, BigDecimal.class)); d.set("lng", a.get(2, BigDecimal.class)); }
                }
            }
        }
        if ((d.get("lat") == null) != (d.get("lng") == null)) d.problem("lng", "Enter both numbers, or none.");
        if (d.get("lat") != null && d.number("lat").abs().compareTo(new BigDecimal(90)) > 0) d.problem("lat", "Use -90 to 90.");
        if (d.get("lng") != null && d.number("lng").abs().compareTo(new BigDecimal(180)) > 0) d.problem("lng", "Use -180 to 180.");
        if (!d.isNew() && !d.link("contactId").equals(d.before().link("contactId")) && db.fetchOne("SELECT 1 FROM fieldservice.visit WHERE site_id = ?::uuid" + OPEN + " LIMIT 1", id(d)) != null) d.problem("contactId", "There is an open visit to this place. Finish it first.");
    }
    void archiveSite(Rec r) {
        if (db.fetchOne("SELECT 1 FROM fieldservice.visit WHERE site_id = ?::uuid" + OPEN + " LIMIT 1", r.id()) != null) throw Problem.conflict("There is an open visit to this place.");
        if (db.fetchOne("SELECT 1 FROM fieldservice.plan WHERE site_id = ?::uuid AND state <> 'ENDED' AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("This place has a service plan. End it first.");
    }
    void archiveEquipment(Rec r) { if (db.fetchOne("SELECT 1 FROM fieldservice.visit WHERE equipment_id = ?::uuid" + OPEN + " LIMIT 1", r.id()) != null) throw Problem.conflict("There is an open visit for this."); }

    static java.util.UUID id(Draft d) { return d.isNew() ? null : d.before().id(); }
}
