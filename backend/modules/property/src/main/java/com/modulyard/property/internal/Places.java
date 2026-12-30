package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Units and who lives there, repairs, checks of a home, notices and visitors. */
@Component
class Places {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Numbers numbers;
    private final OpenLinks links;
    private final Jobs jobs;
    private final Company.Current companies;

    Places(DSLContext db, ObjectProvider<Records> records, Numbers numbers, OpenLinks links, Jobs jobs, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.numbers = numbers;
        this.links = links;
        this.jobs = jobs;
        this.companies = companies;
    }

    private boolean there(String sql, Object... values) { return db.fetchOne("SELECT 1 WHERE EXISTS (" + sql + ") LIMIT 1", values) != null; }
    private LocalDate today() { return companies.get().today(); }

    // ---- units

    void checkUnit(Draft d) {
        if (d.link("buildingId") != null && d.link("propertyId") != null && !there("SELECT 1 FROM property.building WHERE id = ?::uuid AND property_id = ?::uuid", d.link("buildingId"), d.link("propertyId"))) d.problem("buildingId", "This belongs to another property.");
        if (d.text("name") != null && there("SELECT 1 FROM property.unit WHERE property_id = ?::uuid AND building_id IS NOT DISTINCT FROM ?::uuid AND name = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid", d.link("propertyId"), d.link("buildingId"), d.text("name"), d.before() == null ? null : d.before().id())) d.problem("name", "There is a unit with this name already.");
        checkBed(d);
        if (d.number("size") != null && d.number("size").signum() <= 0) d.problem("size", "Enter a size above zero.");
        if (d.number("rent") != null && d.number("rent").signum() < 0) d.problem("rent", "This cannot be below zero.");
        var seen = new HashSet<Object>();
        var total = BigDecimal.ZERO;
        for (int i = 0; i < d.lines("owners").size(); i++) {
            var o = d.lines("owners").get(i);
            if (o.get("contactId") != null && !seen.add(o.get("contactId"))) d.problem("owners." + i + ".contactId", "This owner is in the list twice.");
            if (o.get("share") instanceof BigDecimal s) {
                if (s.signum() <= 0) d.problem("owners." + i + ".share", "Enter a share above zero.");
                total = total.add(s);
            }
        }
        if (!d.lines("owners").isEmpty() && d.problems().isEmpty() && total.compareTo(BigDecimal.valueOf(100)) != 0) d.problem("owners", "The shares add up to " + total.stripTrailingZeros().toPlainString() + ". They have to be 100 together.");
    }
    private void checkBed(Draft d) {
        var room = d.link("roomId");
        if (!"BED".equals(d.text("kind"))) {
            if (room != null) d.problem("roomId", "Only a bed is in a room.");
        } else if (room == null) d.problem("roomId", "Choose the room of this bed.");
        else {
            // A lease of the whole room waits here, and the other way round.
            var r = db.fetchSingle("SELECT property_id, building_id, floor, kind, archived_at IS NOT NULL FROM property.unit WHERE id = ?::uuid FOR UPDATE", room);
            if (!r.get(0).equals(d.link("propertyId"))) d.problem("roomId", "This room is in another property.");
            else if (List.of("BED", "SHARED").contains(r.get(3, String.class)) || r.get(4, Boolean.class)) d.problem("roomId", "Beds cannot be added here.");
            if ((d.isNew() || !room.equals(d.before().link("roomId"))) && there("SELECT 1 FROM property.lease WHERE unit_id = ?::uuid AND state IN ('ACTIVE', 'NOTICE')", room)) d.problem("roomId", "The whole room has a lease. End that first.");
            d.set("buildingId", r.get(1, UUID.class));
            d.set("floor", r.get(2, String.class));
        }
        if (d.isNew()) return;
        boolean moved = !d.before().link("propertyId").equals(d.link("propertyId")), other = !d.before().text("kind").equals(d.text("kind"));
        if ((moved || other && List.of("BED", "SHARED").contains(d.text("kind"))) && there("SELECT 1 FROM property.unit WHERE room_id = ?::uuid AND archived_at IS NULL", d.before().id())) d.problem(moved ? "propertyId" : "kind", "There are beds in this room.");
    }

    /** Makes the next beds of a room, with the next numbers. */
    void addBeds(Rec room, int count, BigDecimal rent) {
        if (count < 1 || count > 50) throw Problem.invalidField("count", "Enter 1 to 50 beds.");
        int number = 0;
        for (int made = 0; made < count; ) {
            var name = room.text("name") + ", bed " + ++number;
            if (there("SELECT 1 FROM property.unit WHERE property_id = ?::uuid AND building_id IS NOT DISTINCT FROM ?::uuid AND name = ? AND archived_at IS NULL", room.link("propertyId"), room.link("buildingId"), name)) continue;
            var values = new java.util.HashMap<String, Object>(java.util.Map.of("name", name, "propertyId", room.link("propertyId"), "kind", "BED", "roomId", room.id()));
            values.put("rent", rent);
            records.getObject().create(com.modulyard.property.Property.UNIT, values);
            made++;
        }
    }

    void archiveUnit(Rec r) {
        if (there("SELECT 1 FROM property.unit WHERE room_id = ?::uuid AND archived_at IS NULL", r.id())) throw Problem.conflict("There are beds in this room. Archive those first.");
        if (there("SELECT 1 FROM property.lease WHERE unit_id = ?::uuid AND state IN ('ACTIVE', 'NOTICE')", r.id())) throw Problem.conflict("This unit has a lease. End that first.");
    }
    void archiveProperty(Rec r) {
        if (there("SELECT 1 FROM property.unit WHERE property_id = ?::uuid AND archived_at IS NULL", r.id())) throw Problem.conflict("There are units in it. Archive those first.");
    }
    void archiveBuilding(Rec r) {
        if (there("SELECT 1 FROM property.unit WHERE building_id = ?::uuid AND archived_at IS NULL", r.id())) throw Problem.conflict("There are units in it. Archive those first.");
    }

    void checkResident(Draft d) {
        if (d.get("people") == null) d.set("people", 1);
        if (((Number) d.get("people")).intValue() < 1) d.problem("people", "Enter 1 or more.");
        if (d.date("endsOn") != null && d.date("startsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        if (d.link("contactId") != null && d.link("unitId") != null) d.set("name", db.fetchSingle("SELECT (SELECT name FROM contacts.contact WHERE id = ?::uuid) || ', ' || (SELECT name FROM property.unit WHERE id = ?::uuid)", d.link("contactId"), d.link("unitId")).get(0));
    }

    void checkRule(Draft d) {
        if ("METER".equals(d.text("by")) && d.text("meterKind") == null) d.problem("meterKind", "Choose which meters count.");
        if (!"METER".equals(d.text("by"))) d.set("meterKind", null);
        var seen = new HashSet<Object>();
        for (int i = 0; i < d.lines("weights").size(); i++) {
            var w = d.lines("weights").get(i);
            if (w.get("unitId") != null && !seen.add(w.get("unitId"))) d.problem("weights." + i + ".unitId", "This unit is in the list twice.");
            if (w.get("weight") instanceof BigDecimal n && n.signum() < 0) d.problem("weights." + i + ".weight", "This cannot be below zero.");
        }
    }

    // ---- enquiries

    void checkEnquiry(Draft d) {
        if (d.isNew()) d.setIfEmpty("state", "NEW");
        if (d.link("unitId") != null) d.set("propertyId", db.fetchSingle("SELECT property_id FROM property.unit WHERE id = ?::uuid", d.link("unitId")).get(0));
        if (d.text("phone") == null && d.text("email") == null && d.link("contactId") == null) d.problem("phone", "Add a phone number or an email address.");
    }

    /** Makes the person a contact and starts a lease with them. */
    UUID lease(Rec e) {
        if (e.link("unitId") == null) throw Problem.conflict("Choose the unit first.");
        if (e.is("state", "WON")) throw Problem.conflict("There is a lease from this already.");
        var unit = db.fetchSingle("SELECT rent, name FROM property.unit WHERE id = ?::uuid", e.link("unitId"));
        if (unit.get(0) == null) throw Problem.conflict("Add the usual rent to " + unit.get(1) + " first.");
        var contact = e.link("contactId");
        if (contact == null) {
            var values = new HashMap<String, Object>(Map.of("name", e.text("name"), "kind", "PERSON", "customer", true));
            values.put("phone", e.text("phone"));
            values.put("email", e.text("email"));
            contact = records.getObject().create(Contacts.CONTACT, values);
        }
        // A home that is rented now starts on the day after.
        var after = db.fetchOne("SELECT max(coalesce(last_on, ends_on)) FROM property.lease WHERE unit_id = ?::uuid AND state IN ('ACTIVE', 'NOTICE')", e.link("unitId")).get(0, LocalDate.class);
        var lease = records.getObject().create(LEASE, Map.of("contactId", contact, "unitId", e.link("unitId"), "startsOn", after == null || after.isBefore(today()) ? today() : after.plusDays(1), "rent", unit.get(0)));
        records.getObject().set(ENQUIRY, e.id(), Map.of("state", "WON", "contactId", contact), "lease started");
        return lease;
    }

    // ---- checks of a home

    void checkInspection(Draft d) {
        if (d.link("leaseId") == null) return;
        var lease = db.fetchSingle("SELECT u.name, c.name FROM property.lease l JOIN property.unit u ON u.id = l.unit_id JOIN contacts.contact c ON c.id = l.contact_id WHERE l.id = ?::uuid", d.link("leaseId"));
        d.set("name", ("OUT".equals(d.text("kind")) ? "Move-out, " : "Move-in, ") + lease.get(0) + ", " + lease.get(1));
        if (!d.isNew()) return;
        d.set("state", "OPEN");
        if (!d.lines("points").isEmpty()) return;
        // Moving out asks what was there when they moved in, with how it was then.
        var points = !"OUT".equals(d.text("kind")) ? List.<Map<String, Object>>of() : db.resultQuery("SELECT p.room, p.text, p.condition, p.note FROM property.inspection i JOIN property.inspection_point p ON p.parent_id = i.id WHERE i.id = (SELECT id FROM property.inspection WHERE lease_id = ?::uuid AND kind = 'IN' AND state = 'DONE' ORDER BY date DESC, id DESC LIMIT 1) ORDER BY p.position", d.link("leaseId"))
                .fetch(p -> point(p.get(0, String.class), p.get(1, String.class), "At move-in: " + CONDITIONS.get(p.get(2, String.class)) + (p.get(3) == null ? "" : ", " + p.get(3))));
        if (points.isEmpty() && d.link("checklistId") != null) points = db.resultQuery("SELECT room, text FROM property.checklist_point WHERE parent_id = ?::uuid ORDER BY position", d.link("checklistId")).fetch(p -> point(p.get(0, String.class), p.get(1, String.class), null));
        if (points.isEmpty()) d.problem(d.link("checklistId") == null ? "checklistId" : "points", "Choose a list of points, or add some.");
        d.set("points", new java.util.ArrayList<>(points));
    }
    private static final Map<String, String> CONDITIONS = Map.of("GOOD", "good", "WORN", "worn", "BAD", "broken", "MISSING", "missing");
    private static Map<String, Object> point(String room, String text, String note) {
        var line = new LinkedHashMap<String, Object>();
        line.put("room", room);
        line.put("text", text);
        line.put("condition", null);
        line.put("note", note);
        return line;
    }
    void finish(Rec r) {
        for (var p : r.lines("points")) if (p.get("condition") == null) throw Problem.conflict("Fill in how “" + p.get("text") + "” is.");
        if (r.text("person") == null) throw Problem.conflict("Fill in who was there.");
        records.getObject().set(INSPECTION, r.id(), Map.of("state", "DONE"), "finished");
    }

    // ---- repairs

    void checkRepair(Draft d) {
        if (d.link("unitId") != null) d.set("propertyId", db.fetchSingle("SELECT property_id FROM property.unit WHERE id = ?::uuid", d.link("unitId")).get(0));
        else if (d.link("propertyId") == null) d.problem("propertyId", "Choose the property or the unit.");
        d.setIfEmpty("reportedOn", today());
        if (d.number("cost") != null && d.number("cost").signum() < 0) d.problem("cost", "This cannot be below zero.");
        if (d.isNew()) {
            d.set("state", "NEW");
            if (d.problems().isEmpty()) d.set("number", numbers.next("REPAIR", today()));
        }
        if ("NEW".equals(d.text("state")) && d.date("plannedOn") != null) d.set("state", "PLANNED");
        if (d.link("assigneeId") != null) d.set("ownerId", d.link("assigneeId"));
    }
    void savedRepair(Rec r) {
        if (r.is("state", "PLANNED") && r.date("plannedOn") != null) tell(r, "planned " + r.date("plannedOn"), "is planned for " + companies.get().date(r.date("plannedOn")) + ".");
    }
    /** Tells the person who reported it, once for each step. */
    private void tell(Rec r, String step, String text) {
        if (r.link("contactId") == null) return;
        var to = db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        if (to.get(1) == null) return;
        var subject = "Repair " + r.text("number") + ": " + r.text("name") + (step.startsWith("planned") ? " (" + step.substring(8) + ")" : step.equals("done") ? " (done)" : "");
        if (there("SELECT 1 FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? AND payload->>'subject' = ?", to.get(1), subject)) return;
        jobs.add(Email.KIND, new Email(to.get(1, String.class), subject, "Hello " + to.get(0) + ",\n\nYour repair “" + r.text("name") + "” " + text + "\n\n" + companies.get().name()));
    }
    void startRepair(Rec r) { records.getObject().set(REPAIR, r.id(), Map.of("state", "WORKING"), "work started"); }
    void doneRepair(Rec r) {
        records.getObject().set(REPAIR, r.id(), Map.of("state", "DONE", "doneOn", today()), "done");
        tell(r, "done", "is done. Answer this email if something is still wrong.");
        links.stop(REPAIR, r.id());
    }
    void cancelRepair(Rec r) { records.getObject().set(REPAIR, r.id(), Map.of("state", "CANCELLED"), "cancelled"); }
    void againRepair(Rec r) {
        var values = new HashMap<String, Object>(Map.of("state", r.get("plannedOn") == null ? "NEW" : "PLANNED"));
        values.put("doneOn", null);
        records.getObject().set(REPAIR, r.id(), values, "opened again");
    }
    void linkRepair(Rec r) {
        if (r.link("contactId") == null) throw Problem.conflict("Choose who reported it first.");
        var to = db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        links.send(REPAIR, r.id(), Duration.ofDays(90), to.get(1, String.class), "Repair " + r.text("number") + ": " + r.text("name"), "Hello " + to.get(0) + ",\n\nHere you can see how far your repair is, and write to us about it:");
    }

    // ---- notices

    void send(Rec r) {
        var people = db.fetch("""
                WITH u AS (SELECT id FROM property.unit WHERE property_id = ?::uuid AND (?::uuid IS NULL OR building_id = ?::uuid) AND archived_at IS NULL),
                     p AS (SELECT l.contact_id, 'TENANTS' AS who FROM property.lease l JOIN u ON u.id = l.unit_id WHERE l.state IN ('ACTIVE', 'NOTICE')
                           UNION ALL SELECT s.contact_id, CASE s.role WHEN 'TENANT' THEN 'TENANTS' WHEN 'OWNER' THEN 'OWNERS' ELSE 'ALL' END FROM property.resident s JOIN u ON u.id = s.unit_id WHERE s.role <> 'STAFF' AND s.archived_at IS NULL AND s.starts_on <= ?::date AND (s.ends_on IS NULL OR s.ends_on >= ?::date)
                           UNION ALL SELECT o.contact_id, 'OWNERS' FROM property.unit_owner o JOIN u ON u.id = o.parent_id)
                SELECT DISTINCT c.id, c.name, c.email FROM p JOIN contacts.contact c ON c.id = p.contact_id WHERE c.archived_at IS NULL AND (? = 'ALL' OR p.who = ?) ORDER BY c.name, c.id""",
                r.link("propertyId"), r.link("buildingId"), r.link("buildingId"), today(), today(), r.text("audience"), r.text("audience"));
        if (people.isEmpty()) throw Problem.conflict("Nobody lives there yet.");
        int reached = 0;
        for (var p : people) {
            db.execute("INSERT INTO property.notice_person (company_id, notice_id, contact_id, email) VALUES (?::uuid, ?::uuid, ?::uuid, ?)", Actor.current().requireCompany(), r.id(), p.get(0), p.get(2));
            if (p.get(2) == null) continue;
            reached++;
            jobs.add(Email.KIND, new Email(p.get(2, String.class), r.text("name").replaceAll("\\s+", " "), "Hello " + p.get(1) + ",\n\n" + r.text("body") + "\n\n" + companies.get().name()));
        }
        records.getObject().set(NOTICE, r.id(), Map.of("state", "SENT", "sentAt", OffsetDateTime.now(), "reached", reached), "sent to " + reached + " of " + people.size());
    }

    // ---- visitors

    void checkVisitor(Draft d) {
        d.setIfEmpty("expectedOn", today());
        if (d.get("people") == null) d.set("people", 1);
        if (((Number) d.get("people")).intValue() < 1) d.problem("people", "Enter 1 or more.");
        if (d.isNew()) d.set("state", "WAITING");
    }

    /** Name and email of up to five people who live in or own a unit now. */
    org.jooq.Result<org.jooq.Record> reachable(UUID unit) {
        return db.fetch("SELECT DISTINCT c.name, c.email FROM property.resident s JOIN contacts.contact c ON c.id = s.contact_id WHERE s.unit_id = ?::uuid AND s.role IN ('TENANT', 'OWNER') AND s.archived_at IS NULL AND s.starts_on <= ?::date AND (s.ends_on IS NULL OR s.ends_on >= ?::date) AND c.email IS NOT NULL ORDER BY 1 LIMIT 5", unit, today(), today());
    }

    /** Asks those who live there. The first answer counts. */
    void ask(Rec r) {
        var people = reachable(r.link("unitId"));
        if (people.isEmpty()) throw Problem.conflict("Nobody in this unit has an email address. Call them, and choose Approve or Refuse.");
        var url = links.make(VISITOR, r.id(), Duration.ofDays(2));
        for (var p : people) jobs.add(Email.KIND, new Email(p.get(1, String.class), "Visitor at the gate: " + r.text("name"), "Hello " + p.get(0) + ",\n\n" + r.text("name") + (r.text("why") == null ? "" : " (" + r.text("why") + ")") + " would like to visit you. Let them in or not:\n\n" + url + "\n\n" + companies.get().name()));
    }
    void approve(Rec r) { answer(r, true, db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", Actor.current().userId()).get(0, String.class)); }
    void refuse(Rec r) { answer(r, false, null); }
    void approved(OpenDocument.Given g) { answer(g.record(), true, g.name()); }
    void refused(OpenDocument.Given g) { answer(g.record(), false, g.name()); }
    private void answer(Rec r, boolean yes, String who) {
        var values = new HashMap<String, Object>(Map.of("state", yes ? "APPROVED" : "REFUSED"));
        values.put("approvedBy", yes ? who : null);
        records.getObject().set(VISITOR, r.id(), values, (yes ? "approved" : "refused") + (who == null ? "" : " by " + who));
        links.stop(VISITOR, r.id());
    }
    void in(Rec r) { records.getObject().set(VISITOR, r.id(), Map.of("state", "INSIDE", "cameAt", OffsetDateTime.now()), "came in"); }
    void out(Rec r) { records.getObject().set(VISITOR, r.id(), Map.of("state", "LEFT", "leftAt", OffsetDateTime.now()), "left"); }
}
