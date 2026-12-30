package com.modulyard.risk.internal;

import static com.modulyard.platform.reports.Report.*;
import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Emergency plans and drills, dangerous substances, safety equipment, allowed exceptions, and what the company uses and throws away. */
@Configuration
class Safety {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Safety(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    private void past(Draft d, String name) { if (d.get(name) != null && d.date(name).isAfter(companies.get().today())) d.problem(name, "This day has not come yet."); }

    @Bean
    RecordType riskPlan() {
        return RecordType.forSetUp(PLAN, "Emergency plan", "Emergency plans", "risk.plan", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("kind", "For", "FIRE", "Fire", "QUAKE", "Earthquake", "FLOOD", "Flood or storm", "INJURY", "Injury or illness", "SPILL", "Spill or gas", "POWER", "No power", "DATA", "Lost or stolen data", "OTHER", "Something else").asRequired(),
                Field.of("steps", "What to do, step by step", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.text("meeting", "Where to meet"), Field.lines("contacts", "Whom to call", "risk.plan_contact", Field.text("name", "Name").asRequired(), Field.text("phone", "Phone").asRequired(), Field.text("what", "For what")),
                Field.of("drillMonths", "Practise every how many months", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("lastDrill", "Practised last on", Kind.DATE).asReadOnly(), Field.link("personId", "Who looks after it", Field.MEMBER))
                .beforeSave(d -> { if (d.get("drillMonths") instanceof Integer n && (n < 1 || n > 60)) d.problem("drillMonths", "Use 1 to 60 months."); });
    }

    @Bean
    RecordType riskDrill() {
        return new RecordType(DRILL, "Emergency drill", "Emergency drills", "risk.drill", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("planId", "Plan", PLAN).asRequired(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("people", "People who took part", Kind.WHOLE_NUMBER), Field.of("minutes", "Minutes it took", Kind.DECIMAL),
                Field.choice("went", "How it went", "WELL", "Well", "PARTLY", "Partly well", "BADLY", "Badly").asRequired(), Field.of("learned", "What to do better", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-date").beforeSave(d -> {
                    past(d, "date");
                    if (d.get("people") instanceof Integer n && n < 0) d.problem("people", "This cannot be below zero.");
                    if (d.get("minutes") != null && d.number("minutes").signum() < 0) d.problem("minutes", "This cannot be below zero.");
                    if (d.get("planId") != null && d.get("date") != null) d.set("name", db.fetchOne("SELECT name FROM risk.plan WHERE id = ?::uuid", d.get("planId")).get(0, String.class) + ", " + companies.get().date(d.date("date")));
                }).afterSave(r -> db.execute("UPDATE risk.plan SET last_drill = (SELECT max(date) FROM risk.drill WHERE plan_id = ?::uuid AND archived_at IS NULL) WHERE id = ?::uuid", r.get("planId"), r.get("planId")));
    }

    @Bean
    RecordType riskSubstance() {
        return RecordType.forSetUp(SUBSTANCE, "Dangerous substance", "Dangerous substances", "risk.substance", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("maker", "Maker").hiddenInList(), Field.of("dangers", "Dangers, such as flammable", Kind.TAGS), Field.text("place", "Where it is kept").asRequired().searchable(), Field.text("amount", "How much at most"),
                Field.of("wear", "What to wear and how to handle it", Kind.LONG_TEXT).hiddenInList(), Field.of("firstAid", "First aid", Kind.LONG_TEXT).hiddenInList(), Field.of("sheetFile", "Safety data sheet", Kind.FILE).hiddenInList(), Field.of("sheetOn", "Date of the sheet", Kind.DATE));
    }

    @Bean
    RecordType riskGear() {
        return new RecordType(GEAR, "Safety equipment", "Safety equipment", "risk.gear", "name", Field.text("name", "What, such as helmet or boots").asRequired().searchable(), Field.link("personId", "Given to", Field.MEMBER).asRequired(), Field.of("givenOn", "Given on", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("replaceOn", "Replace on", Kind.DATE), Field.of("returnedOn", "Given back on", Kind.DATE), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-givenOn").beforeSave(d -> {
                    past(d, "givenOn");
                    if (d.get("givenOn") != null && d.get("returnedOn") != null && d.date("returnedOn").isBefore(d.date("givenOn"))) d.problem("returnedOn", "This is before it was given.");
                    d.set("ownerId", d.get("personId"));
                });
    }

    private void decide(Rec r, String state) { records.getObject().set(EXCEPTION, r.id(), Map.of("state", state, "decidedById", Actor.current().userId(), "decidedOn", companies.get().today()), state.equals("ALLOWED") ? "allowed" : "refused"); }

    private static boolean others(Rec r) { return r.is("state", "ASKED") && !Actor.current().userId().equals(r.get("askedById")); }

    @Bean
    RecordType riskException() {
        return new RecordType(EXCEPTION, "Exception to a rule", "Exceptions to rules", "risk.exception", "name", Field.text("name", "What is done differently").asRequired().searchable(), Field.link("requirementId", "Rule", REQUIREMENT), Field.link("transactionHoldId", "Transaction hold", TransactionHolds.HOLD).hiddenInList(), Field.of("why", "Why", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.of("instead", "What keeps it safe meanwhile", Kind.LONG_TEXT).hiddenInList(),
                Field.of("untilOn", "Until", Kind.DATE).asRequired(), Field.choice("state", "State", "ASKED", "Asked", "ALLOWED", "Allowed", "REFUSED", "Refused", "ENDED", "Ended").asReadOnly(), Field.link("askedById", "Asked by", Field.MEMBER).asReadOnly(), Field.link("decidedById", "Decided by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("decidedOn", "Decided on", Kind.DATE).asReadOnly().hiddenInList())
                .sortedBy("-untilOn").beforeSave(d -> {
                    d.setIfEmpty("state", "ASKED");
                    if (d.isNew()) d.set("askedById", Actor.current().userId());
                    if (d.get("untilOn") != null && d.date("untilOn").isBefore(companies.get().today())) d.problem("untilOn", "This day has passed.");
                }).lockedWhen(r -> r.is("state", "ASKED") ? Optional.empty() : Optional.of("This was decided. Ask for a new exception instead."))
                .action(new Action("allow", "Allow", Cases.CONFIRM, true, Safety::others, r -> decide(r, "ALLOWED")))
                .action(new Action("refuse", "Refuse", Cases.CONFIRM, true, Safety::others, r -> decide(r, "REFUSED")));
    }

    @Bean
    RecordType riskReading() {
        return new RecordType(READING, "Use or waste", "Use and waste", "risk.reading", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.choice("kind", "What", "ELECTRICITY", "Electricity", "GAS", "Gas", "FUEL", "Fuel", "WATER", "Water", "WASTE", "Waste", "RECYCLED", "Waste that is used again", "OTHER", "Something else").asRequired(), Field.of("date", "Date of the bill or reading", Kind.DATE).startingWith("TODAY").asRequired(), Field.text("place", "Place").searchable(),
                Field.of("amount", "How much", Kind.DECIMAL).asRequired(), Field.text("unit", "Unit, such as kWh").asRequired(), Field.of("factor", "Kilograms of CO2 for one unit", Kind.DECIMAL).hiddenInList(), Field.text("source", "Where this number comes from").hiddenInList())
                .sortedBy("-date").beforeSave(d -> {
                    past(d, "date");
                    for (var name : List.of("amount", "factor")) if (d.get(name) != null && d.number(name).signum() < 0) d.problem(name, "This cannot be below zero.");
                    if (d.get("factor") != null && d.get("source") == null) d.problem("source", "Say where the number comes from, such as the report of your power company.");
                    if (d.get("kind") != null && d.get("date") != null) d.set("name", d.text("kind").charAt(0) + d.text("kind").substring(1).toLowerCase(java.util.Locale.ROOT) + ", " + companies.get().date(d.date("date")) + (d.get("place") == null ? "" : ", " + d.text("place")));
                });
    }

    @Bean
    Daily safetyMorning() {
        return today -> db.fetch("SELECT id FROM risk.exception WHERE state = 'ALLOWED' AND archived_at IS NULL AND until_on < ?::date ORDER BY id", today).forEach(r -> records.getObject().set(EXCEPTION, r.get(0, UUID.class), Map.of("state", "ENDED"), "ended"));
    }

    @Bean
    Report riskUse() {
        return new Report("risk.use", "Use and waste", "What was used and thrown away, against the same days a year before. CO2 counts only where a factor was entered.", RiskTypes.REPORTS, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE), Field.text("place", "Place")), a -> {
            var sheet = sheet(text("What"), text("Unit"), number("These days"), number("A year before"), number("Change %"), number("Kg of CO2"), number("Entries without a factor"));
            var sum = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT CASE x.kind WHEN 'RECYCLED' THEN 'Waste that is used again' WHEN 'OTHER' THEN 'Something else' ELSE initcap(x.kind) END, x.unit, coalesce(sum(x.amount) FILTER (WHERE x.now), 0) AS a, coalesce(sum(x.amount) FILTER (WHERE NOT x.now), 0) AS b, coalesce(round(sum(x.amount * x.factor) FILTER (WHERE x.now), 1), 0), count(*) FILTER (WHERE x.now AND x.factor IS NULL AND x.kind IN ('ELECTRICITY', 'GAS', 'FUEL', 'WASTE'))
                      FROM (SELECT *, date BETWEEN ?::date AND ?::date AS now FROM risk.reading WHERE archived_at IS NULL AND (?::text IS NULL OR place ILIKE ?) AND (date BETWEEN ?::date AND ?::date OR date BETWEEN (?::date - interval '1 year')::date AND (?::date - interval '1 year')::date)) x
                     GROUP BY x.kind, x.unit ORDER BY 1, 2""", a.date("from"), a.date("to"), a.text("place"), a.text("place"), a.date("from"), a.date("to"), a.date("from"), a.date("to"))) {
                BigDecimal now = r.get(2, BigDecimal.class), before = r.get(3, BigDecimal.class);
                sum = sum.add(r.get(4, BigDecimal.class));
                sheet.row(0, null, r.get(0), r.get(1), now, before, before.signum() == 0 ? null : now.subtract(before).multiply(BigDecimal.valueOf(100)).divide(before, 1, java.math.RoundingMode.HALF_UP), r.get(4), r.get(5));
            }
            return sheet.total("Total", null, null, null, null, sum, null).done();
        });
    }
}
