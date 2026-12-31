package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.construction.internal.Pages.blank;
import static com.modulyard.construction.internal.Pages.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.projects.Projects;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What happens on the building site: day sheets, machines, drawings, inspections and safety. */
@Component
class Site {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Pages pages;

    Site(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Pages pages) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.pages = pages;
    }

    static void stays(Draft d, String field, String text) { if (!d.isNew() && d.get(field) != null && !d.get(field).equals(d.before().get(field))) d.problem(field, text); }
    /** A drawing, work item or other record that must belong to the same project. */
    void sameProject(Draft d, String field, String table, Object id) {
        if (id != null && d.link("projectId") != null && db.fetchOne("SELECT 1 FROM " + table + " WHERE id = ?::uuid AND project_id = ?::uuid LIMIT 1", id, d.link("projectId")) == null) d.problem(field, "This belongs to another project.");
    }

    // ---- day sheets

    void checkSheet(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("DSH", d.date("date") == null ? companies.get().today() : d.date("date")));
        d.setIfEmpty("state", "OPEN");
        stays(d, "projectId", "This stays with its project.");
        if (d.date("date") != null && d.date("date").isAfter(companies.get().today())) d.problem("date", "This day is still to come.");
        BigDecimal hours = BigDecimal.ZERO, cost = BigDecimal.ZERO;
        var labour = d.lines("labour");
        for (int i = 0; i < labour.size(); i++) {
            var l = labour.get(i);
            sameProject(d, "labour." + i + ".workItemId", "projects.work_item", l.get("workItemId"));
            for (var f : List.of("people", "hours")) if (l.get(f) instanceof BigDecimal n && n.signum() <= 0) d.problem("labour." + i + "." + f, "Enter more than 0.");
            if (l.get("hours") instanceof BigDecimal n && n.compareTo(BigDecimal.valueOf(24)) > 0) d.problem("labour." + i + ".hours", "A day has 24 hours.");
            // The cost is that of the day. A new wage does not change old sheets.
            if (l.get("cost") == null) l.put("cost", l.get("resourceId") == null ? BigDecimal.ZERO : db.fetchSingle("SELECT cost FROM construction.resource WHERE id = ?::uuid", l.get("resourceId")).get(0, BigDecimal.class));
            if (l.get("people") instanceof BigDecimal p && l.get("hours") instanceof BigDecimal h) {
                hours = hours.add(p.multiply(h));
                cost = cost.add(p.multiply(h).multiply((BigDecimal) l.get("cost")));
            }
        }
        var machines = d.lines("machines");
        for (int i = 0; i < machines.size(); i++) {
            var l = machines.get(i);
            sameProject(d, "machines." + i + ".workItemId", "projects.work_item", l.get("workItemId"));
            for (var f : List.of("hours", "idle")) if (l.get(f) == null) l.put(f, BigDecimal.ZERO);
            BigDecimal ran = (BigDecimal) l.get("hours"), stood = (BigDecimal) l.get("idle");
            if (ran.signum() < 0 || stood.signum() < 0 || ran.add(stood).compareTo(BigDecimal.valueOf(24)) > 0) d.problem("machines." + i + ".hours", "Both together are between 0 and 24.");
            if (l.get("machineId") == null) continue;
            if (l.get("cost") == null || l.get("idleCost") == null) {
                var m = db.fetchSingle("SELECT hour_cost, idle_cost FROM construction.machine WHERE id = ?::uuid", l.get("machineId"));
                l.put("cost", m.get(0));
                l.put("idleCost", m.get(1));
            }
            cost = cost.add(ran.multiply((BigDecimal) l.get("cost"))).add(stood.multiply((BigDecimal) l.get("idleCost")));
        }
        var done = d.lines("done");
        for (int i = 0; i < done.size(); i++) {
            sameProject(d, "done." + i + ".workItemId", "projects.work_item", done.get(i).get("workItemId"));
            if (done.get(i).get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("done." + i + ".quantity", "Enter more than 0.");
        }
        if (labour.isEmpty() && machines.isEmpty() && done.isEmpty()) d.problem("labour", "Write down who was there, a machine, or what got done.");
        if (d.problems().isEmpty()) { d.set("labour", labour); d.set("machines", machines); }
        d.set("hours", hours.setScale(2, RoundingMode.HALF_UP));
        d.set("cost", pages.round(cost));
    }
    void approve(Rec sheet) {
        records.getObject().set(SHEET, sheet.id(), with("state", "APPROVED", "approvedBy", Actor.current().userId(), "approvedAt", OffsetDateTime.now()), "approved");
        // The site diary of Projects asks for the same people. A day that somebody wrote already stays as it is.
        if (sheet.lines("labour").isEmpty() || db.fetchOne("SELECT 1 FROM projects.site_day WHERE project_id = ?::uuid AND date = ?::date AND archived_at IS NULL LIMIT 1", sheet.link("projectId"), sheet.date("date")) != null) return;
        var crews = sheet.lines("labour").stream().map(l -> with("name", l.get("name"), "contactId", l.get("contactId"), "people", l.get("people"), "hours", l.get("hours"))).toList();
        var work = new StringBuilder();
        for (var l : sheet.lines("done")) work.append(db.fetchSingle("SELECT code || ' ' || name || ': ' || ? || ' ' || unit FROM projects.work_item WHERE id = ?::uuid", ((BigDecimal) l.get("quantity")).stripTrailingZeros().toPlainString(), l.get("workItemId")).get(0)).append('\n');
        Actor.withModuleRights(() -> records.getObject().make(Projects.SITE_DAY, with("projectId", sheet.link("projectId"), "date", sheet.date("date"), "crews", crews, "work", blank(work.toString()))));
    }
    void reopen(Rec sheet) {
        if (db.fetchOne("SELECT 1 FROM construction.sheet_done l JOIN projects.measurement m ON m.id = l.measurement_id AND m.archived_at IS NULL WHERE l.parent_id = ?::uuid LIMIT 1", sheet.id()) != null) throw Problem.conflict("A measurement was made from this sheet. Archive that measurement first.");
        records.getObject().set(SHEET, sheet.id(), with("state", "OPEN", "approvedBy", null, "approvedAt", null), "opened again");
    }
    void archiveSheet(Rec sheet) { if (sheet.is("state", "APPROVED")) throw Problem.conflict("This sheet was approved. Open it again first."); }

    /** A draft measurement of all that approved sheets say got done and nobody measured yet. */
    UUID measure(UUID project) {
        db.execute("SELECT 1 FROM projects.project WHERE id = ?::uuid FOR UPDATE", project);
        var open = db.fetch("SELECT l.id, l.work_item_id, l.quantity, coalesce(l.place, '') || ' (' || s.number || ')' FROM construction.sheet_done l JOIN construction.sheet s ON s.id = l.parent_id LEFT JOIN projects.measurement m ON m.id = l.measurement_id AND m.archived_at IS NULL"
                + " WHERE s.project_id = ?::uuid AND s.state = 'APPROVED' AND s.archived_at IS NULL AND m.id IS NULL ORDER BY s.date, s.number, l.position", project);
        if (open.isEmpty()) throw Problem.conflict("No approved day sheet has work that is not measured yet.");
        List<Map<String, Object>> lines = open.map(r -> with("workItemId", r.get(1), "pieces", r.get(2), "place", r.get(3, String.class).strip()));
        var id = records.getObject().create(Projects.MEASUREMENT, with("projectId", project, "date", companies.get().today(), "note", "From day sheets", "lines", lines));
        for (var r : open) db.execute("UPDATE construction.sheet_done SET measurement_id = ?::uuid WHERE id = ?::uuid", id, r.get(0));
        return id;
    }

    // ---- machines

    void checkMachine(Draft d) {
        d.setIfEmpty("ownership", "OWN");
        d.setIfEmpty("state", "READY");
        for (var f : List.of("hourCost", "idleCost")) {
            d.setIfEmpty(f, BigDecimal.ZERO);
            if (d.number(f).signum() < 0) d.problem(f, "Use 0 or more.");
        }
        if ("HIRED".equals(d.text("ownership")) && d.date("hiredFrom") == null) d.problem("hiredFrom", "Since when do you have it?");
        if (d.date("hiredFrom") != null && d.date("hiredUntil") != null && d.date("hiredUntil").isBefore(d.date("hiredFrom"))) d.problem("hiredUntil", "This is before the first day.");
        if ("BACK".equals(d.text("state"))) d.set("projectId", null);
    }

    // ---- drawings

    void checkDrawing(Draft d) {
        stays(d, "projectId", "This stays with its project.");
        stays(d, "code", "A new revision keeps this. Add another drawing for something else.");
        d.setIfEmpty("issuedOn", companies.get().today());
        if (d.link("projectId") == null || d.text("code") == null || d.text("revision") == null) return;
        if (db.fetchOne("SELECT 1 FROM construction.drawing WHERE project_id = ?::uuid AND lower(code) = lower(?) AND lower(revision) = lower(?) AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("projectId"), d.text("code"), d.text("revision"), d.isNew() ? null : d.before().id()) != null) d.problem("revision", "This revision is here already.");
        if (d.isNew() && d.problems().isEmpty()) {
            replace(d.link("projectId"), d.text("code"), "revision " + d.text("revision") + " came");
            d.set("state", "CURRENT");
        }
    }
    private void replace(UUID project, String code, String did) {
        for (var id : db.fetch("SELECT id FROM construction.drawing WHERE project_id = ?::uuid AND lower(code) = lower(?) AND state = 'CURRENT' AND archived_at IS NULL", project, code).getValues(0, UUID.class)) records.getObject().set(DRAWING, id, Map.of("state", "REPLACED"), "replaced, " + did);
    }
    void current(Rec drawing) {
        replace(drawing.link("projectId"), drawing.text("code"), "revision " + drawing.text("revision") + " is used again");
        records.getObject().set(DRAWING, drawing.id(), Map.of("state", "CURRENT"), "used again");
    }
    void archiveDrawing(Rec drawing) { if (drawing.is("state", "CURRENT") && db.fetchOne("SELECT 1 FROM construction.drawing WHERE project_id = ?::uuid AND lower(code) = lower(?) AND state = 'REPLACED' AND archived_at IS NULL LIMIT 1", drawing.link("projectId"), drawing.text("code")) != null) throw Problem.conflict("This is the newest revision. Say on an older one that it is used again first."); }

    // ---- inspections

    void checkList(Draft d) {
        d.setIfEmpty("kind", "QUALITY");
        if (d.lines("lines").isEmpty()) d.problem("lines", "Add what is checked.");
        for (var l : d.lines("lines")) if (l.get("must") == null) l.put("must", false);
    }
    void checkInspection(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("SCHK", companies.get().today()));
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("date", companies.get().today());
        stays(d, "projectId", "This stays with its project.");
        stays(d, "checklistId", "Add another inspection for another list.");
        if (d.isNew() && d.lines("lines").isEmpty() && d.link("checklistId") != null)
            d.set("lines", new ArrayList<>(db.fetch("SELECT text, must FROM construction.checklist_line WHERE parent_id = ?::uuid ORDER BY position", d.link("checklistId")).map(r -> with("text", r.get(0), "must", r.get(1)))));
        for (var l : d.lines("lines")) if (l.get("must") == null) l.put("must", false);
        d.set("bad", (int) d.lines("lines").stream().filter(l -> "BAD".equals(l.get("result"))).count());
    }
    /** What is not good becomes a defect, so somebody repairs it. */
    void finish(Rec inspection) {
        var open = inspection.lines("lines").stream().filter(l -> Boolean.TRUE.equals(l.get("must")) && l.get("result") == null).map(l -> (String) l.get("text")).toList();
        if (!open.isEmpty()) throw Problem.conflict("Still to answer: " + String.join(", ", open) + ".");
        if (inspection.lines("lines").stream().allMatch(l -> l.get("result") == null)) throw Problem.conflict("Nothing was answered yet.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : inspection.lines("lines")) {
            var l = new HashMap<>(line);
            if ("BAD".equals(l.get("result")) && l.get("defectId") == null)
                l.put("defectId", Actor.withModuleRights(() -> records.getObject().make(DEFECT, with("projectId", inspection.link("projectId"), "name", l.get("text"), "place", inspection.text("place"), "note", "From " + inspection.text("number") + (blank((String) l.get("note")) == null ? "" : ". " + l.get("note"))))));
            lines.add(l);
        }
        records.getObject().set(INSPECTION, inspection.id(), with("lines", lines, "state", "DONE", "doneBy", Actor.current().userId(), "doneAt", OffsetDateTime.now()), "finished");
    }
    void openInspection(Rec i) { records.getObject().set(INSPECTION, i.id(), with("state", "OPEN", "doneBy", null, "doneAt", null), "opened again"); }

    // ---- safety

    void checkIncident(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("SAF", companies.get().today()));
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("lostDays", 0);
        d.setIfEmpty("reported", false);
        d.setIfEmpty("date", companies.get().today());
        if (d.date("date").isAfter(companies.get().today()) && !"TALK".equals(d.text("kind"))) d.problem("date", "This day is still to come.");
        for (var f : List.of("lostDays", "count")) if (d.get(f) instanceof Integer n && n < 0) d.problem(f, "Use 0 or more.");
    }
    void closeIncident(Rec i) {
        if (!i.is("kind", "TALK") && blank(i.text("action")) == null) throw Problem.conflict("Write down what you change, so it does not happen again.");
        records.getObject().set(INCIDENT, i.id(), Map.of("state", "CLOSED"), "closed");
    }
    void openIncident(Rec i) { records.getObject().set(INCIDENT, i.id(), Map.of("state", "OPEN"), "opened again"); }
}
