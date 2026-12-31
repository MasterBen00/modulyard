package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Work that comes back, by date, by meter, or whichever comes first. Each time it is due is a round, and a round has one work order.
 * Locks go from the meter to the plan to the asset. Finishing a work order goes from the order to its plan.
 */
@Component
class Plans {

    private static final String DUE = """
            p.archived_at IS NULL AND a.archived_at IS NULL AND a.state <> 'DISPOSED'
            AND NOT EXISTS (SELECT 1 FROM assets.work_order w WHERE w.plan_id = p.id AND w.state IN ('OPEN', 'STARTED') AND w.archived_at IS NULL)
            AND ((p.due_by <> 'METER' AND p.next_on - p.days_before <= ?::date) OR (p.due_by <> 'DATE' AND (SELECT m.total FROM assets.meter m WHERE m.id = p.meter_id) >= p.next_at))""";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Holding holding;

    Plans(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Holding holding) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.holding = holding;
    }

    void check(Draft d) {
        d.setIfEmpty("countFrom", "DONE");
        d.setIfEmpty("priority", "NORMAL");
        d.setIfEmpty("daysBefore", 0);
        for (int i = 0; i < d.lines("parts").size(); i++) if (d.lines("parts").get(i).get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("parts." + i + ".quantity", "Enter an amount above zero.");
        if (d.isNew() || !d.before().link("assetId").equals(d.get("assetId"))) holding.ours(d);
        var by = d.text("dueBy");
        if (by == null) return;
        int ahead = (Integer) d.get("daysBefore");
        if (ahead < 0 || ahead > 365) d.problem("daysBefore", "Enter between 0 and 365.");
        if (by.equals("METER")) for (var name : List.of("every", "everyUnit", "nextOn")) d.set(name, null);
        else {
            if (d.get("every") == null || (Integer) d.get("every") < 1 || (Integer) d.get("every") > 1000) d.problem("every", "Enter between 1 and 1000.");
            if (d.get("everyUnit") == null) d.problem("everyUnit", "Fill this in.");
            if (d.get("nextOn") == null) d.problem("nextOn", "Enter the first day it is due.");
        }
        if (by.equals("DATE")) for (var name : List.of("meterId", "everyUse", "nextAt")) d.set(name, null);
        else {
            var meter = d.get("meterId") == null ? null : db.fetchOne("SELECT asset_id, total FROM assets.meter WHERE id = ?::uuid AND archived_at IS NULL", d.link("meterId"));
            if (meter == null || !meter.get(0, UUID.class).equals(d.get("assetId"))) d.problem("meterId", "Choose a meter of this asset. Add one first when there is none.");
            if (d.number("everyUse") == null || d.number("everyUse").signum() <= 0) d.problem("everyUse", "Enter an amount above zero, such as 5000.");
            else if (d.get("nextAt") == null && meter != null) d.set("nextAt", meter.get(1, BigDecimal.class).add(d.number("everyUse")));
            if (d.get("nextAt") != null && d.number("nextAt").signum() < 0) d.problem("nextAt", "This cannot be below zero.");
        }
    }

    void archive(Rec r) {
        var open = open(r.id());
        if (open != null) throw Problem.conflict("Finish or cancel " + open + " first.");
    }

    private String open(UUID plan) {
        var row = db.fetchOne("SELECT number FROM assets.work_order WHERE plan_id = ?::uuid AND state IN ('OPEN', 'STARTED') AND archived_at IS NULL LIMIT 1", plan);
        return row == null ? null : row.get(0, String.class);
    }

    /** Makes a work order for each plan that is due. Running it again, or twice at once, makes no more. @param meter only plans of this meter, or null for all */
    List<String> makeDue(LocalDate today, UUID meter) {
        var ids = db.fetch("SELECT p.id FROM assets.plan p JOIN assets.asset a ON a.id = p.asset_id WHERE (?::uuid IS NULL OR p.meter_id = ?::uuid) AND " + DUE + " ORDER BY p.id FOR UPDATE OF p", meter, meter, today).getValues(0, UUID.class);
        if (ids.isEmpty()) return List.of();
        // Before the first number is taken, so nobody waits for us while we wait for them.
        db.execute("SELECT 1 FROM assets.asset WHERE id IN (SELECT asset_id FROM assets.plan WHERE id = ANY(?::uuid[])) ORDER BY id FOR SHARE", (Object) ids.toArray(UUID[]::new));
        var made = new ArrayList<String>();
        for (var id : ids) {
            // Again, now that the plan is ours: someone we waited for may have made the order.
            if (db.fetchOne("SELECT 1 FROM assets.plan p JOIN assets.asset a ON a.id = p.asset_id WHERE p.id = ?::uuid AND " + DUE + " LIMIT 1", id, today) != null) made.add(order(id, today));
        }
        return made;
    }

    /** A work order before the plan is due, because someone asks for it. */
    void now(Rec plan) {
        var open = open(plan.id());
        if (open != null) throw Problem.conflict(open + " is still open for this plan.");
        order(plan.id(), companies.get().today());
    }

    private String order(UUID id, LocalDate today) {
        var plan = db.fetchSingle("SELECT name, asset_id, round, next_on, days_before, checklist_id, assignee_id, priority, instructions FROM assets.plan WHERE id = ?::uuid", id);
        var values = new HashMap<String, Object>();
        values.put("title", plan.get(0));
        values.put("assetId", plan.get(1));
        values.put("kind", "PLANNED");
        values.put("planId", id);
        values.put("round", plan.get(2));
        var next = plan.get(3, LocalDate.class);
        values.put("dueOn", next != null && !next.minusDays(plan.get(4, Integer.class)).isAfter(today) ? next : today);
        values.put("checklistId", plan.get(5));
        values.put("assigneeId", plan.get(6));
        values.put("priority", plan.get(7));
        values.put("instructions", plan.get(8));
        values.put("parts", SpareParts.of(db, id));
        db.execute("UPDATE assets.plan SET round = round + 1 WHERE id = ?::uuid", id);
        return Actor.withModuleRights(() -> records.getObject().get(WORK_ORDER, records.getObject().make(WORK_ORDER, values)).text("number"));
    }

    /** Sets when the plan is due the next time, after its order was finished or cancelled. */
    void next(UUID plan, LocalDate done) {
        var p = records.getObject().lock(PLAN, plan);
        var values = new HashMap<String, Object>();
        boolean fixed = p.is("countFrom", "FIXED");
        if (!p.is("dueBy", "METER")) {
            var next = plus(p, fixed ? p.date("nextOn") : done);
            while (fixed && !next.isAfter(done)) next = plus(p, next);
            values.put("nextOn", next);
        }
        if (!p.is("dueBy", "DATE")) {
            var total = db.fetchSingle("SELECT total FROM assets.meter WHERE id = ?::uuid", p.link("meterId")).get(0, BigDecimal.class);
            var every = p.number("everyUse");
            var next = fixed ? p.number("nextAt").add(every) : total.add(every);
            if (fixed && next.compareTo(total) <= 0) next = next.add(total.subtract(next).divide(every, 0, RoundingMode.FLOOR).add(BigDecimal.ONE).multiply(every));
            values.put("nextAt", next);
        }
        records.getObject().set(PLAN, plan, values, "next time set");
    }

    private static LocalDate plus(Rec p, LocalDate day) {
        int n = (Integer) p.get("every");
        return switch (p.text("everyUnit")) { case "DAY" -> day.plusDays(n); case "WEEK" -> day.plusWeeks(n); case "MONTH" -> day.plusMonths(n); default -> day.plusYears(n); };
    }

}
