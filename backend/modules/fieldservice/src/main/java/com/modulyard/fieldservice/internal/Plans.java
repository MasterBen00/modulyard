package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.*;
import static com.modulyard.fieldservice.internal.Visits.with;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Plans that make their visits and charges by themselves. */
@Component
class Plans {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final RunningBills bills;
    private final Settings settings;

    Plans(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, RunningBills bills, Settings settings) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.bills = bills;
        this.settings = settings;
    }

    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("PLAN", companies.get().today()));
            d.set("state", "ACTIVE");
        }
        if (d.link("siteId") != null) {
            var owner = db.fetchSingle("SELECT contact_id FROM fieldservice.site WHERE id = ?::uuid", d.link("siteId")).get(0, UUID.class);
            // Somebody else may pay, such as whoever manages the building.
            d.setIfEmpty("contactId", owner);
            if (d.link("equipmentId") != null && db.fetchOne("SELECT 1 FROM fieldservice.equipment WHERE id = ?::uuid AND site_id = ?::uuid LIMIT 1", d.link("equipmentId"), d.link("siteId")) == null) d.problem("equipmentId", "This stands at another place.");
        }
        for (var f : new String[] {"everyMonths", "billMonths"}) if (d.get(f) instanceof Integer n && (n < 1 || n > 60)) d.problem(f, "Use 1 to 60.");
        if (d.get("price") != null && d.number("price").signum() < 0) d.problem("price", "Use 0 or more.");
        var from = d.date("startsOn");
        if (from == null) return;
        if (d.date("endsOn") != null && d.date("endsOn").isBefore(from)) d.problem("endsOn", "This is before the first day.");
        d.setIfEmpty("nextOn", from);
        if (d.date("nextOn").isBefore(from)) d.problem("nextOn", "This is before the first day.");
        if (d.isNew()) d.set("billOn", from);
        else if (!from.equals(d.before().date("startsOn"))) {
            if (!bills.charges(PLAN, d.before().id()).isEmpty()) d.problem("startsOn", "This plan was charged already, so its first day stays.");
            else d.set("billOn", from);
        }
    }
    void saved(Rec plan) { bills.open(PLAN, plan.id(), plan.link("contactId"), plan.text("number"), null); }

    void turn(Rec plan, String state) {
        if (plan.is("state", "ENDED")) throw Problem.conflict("This plan has ended.");
        var today = companies.get().today();
        var values = with("state", state);
        if (state.equals("ENDED")) values.put("endsOn", today.isBefore(plan.date("startsOn")) ? plan.date("startsOn") : today);
        // Nothing is made up for the time it was paused.
        if (state.equals("ACTIVE")) {
            values.put("nextOn", later(plan.date("nextOn"), plan, "everyMonths", today));
            values.put("billOn", later(plan.date("billOn"), plan, "billMonths", today));
        }
        records.getObject().set(PLAN, plan.id(), values, state.equals("ENDED") ? "ended" : state.equals("PAUSED") ? "paused" : "goes on");
    }
    private static LocalDate later(LocalDate day, Rec plan, String months, LocalDate today) {
        for (int i = 1; day != null && day.isBefore(today); i++) day = day.plusMonths((Integer) plan.get(months));
        return day;
    }

    /** The visits that are near, and what has to be charged today. */
    void daily(LocalDate today) {
        for (var id : db.fetch("SELECT id FROM fieldservice.plan WHERE state = 'ACTIVE' AND archived_at IS NULL ORDER BY number").getValues(0, UUID.class)) run(records.getObject().get(PLAN, id), today);
    }
    void run(Rec plan, LocalDate today) {
        if (plan.date("endsOn") != null && plan.date("endsOn").isBefore(today)) {
            records.getObject().set(PLAN, plan.id(), with("state", "ENDED"), "ended by itself");
            return;
        }
        var until = today.plusDays(settings.get().aheadDays());
        var next = plan.date("nextOn");
        var made = next;
        for (int i = 0; i < 24 && inside(plan, made) && !made.isAfter(until); i++) {
            var due = made;
            records.getObject().make(VISIT, with("contactId", plan.link("contactId"), "siteId", plan.link("siteId"), "equipmentId", plan.link("equipmentId"), "kindId", plan.link("kindId"), "planId", plan.id(), "pays", "PLAN", "priority", "NORMAL", "dueOn", due, "wishOn", due, "problem", "Regular visit of " + plan.text("number")));
            made = made.plusMonths((Integer) plan.get("everyMonths"));
        }
        var bill = plan.date("billOn");
        var billed = bill;
        for (int i = 0; i < 60 && inside(plan, billed) && !billed.isAfter(today); i++) {
            var to = billed.plusMonths((Integer) plan.get("billMonths"));
            if (plan.number("price").signum() > 0)
                bills.charge(PLAN, plan.id(), Charge.of("plan:" + billed, "Service plan " + plan.text("number") + ", " + companies.get().date(billed) + " to " + companies.get().date(to.minusDays(1)), billed, plan.number("price")).times(BigDecimal.ONE).item(item(plan)).tax(plan.link("taxGroupId")));
            billed = to;
        }
        if (made != next || billed != bill) records.getObject().set(PLAN, plan.id(), with("nextOn", made, "billOn", billed), "visits and charges made");
    }
    private UUID item(Rec plan) { return db.fetchSingle("SELECT item_id FROM fieldservice.kind WHERE id = ?::uuid", plan.link("kindId")).get(0, UUID.class); }
    private static boolean inside(Rec plan, LocalDate day) { return day != null && (plan.date("endsOn") == null || !day.isAfter(plan.date("endsOn"))); }
}
