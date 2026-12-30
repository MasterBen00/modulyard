package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.EMPLOYEE;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Insurance and other things the company gives beside wages, who has them and whom they cover. */
@Configuration
class Benefits {

    static final String BENEFIT = "hr.benefit", HOLDER = "hr.benefit_holder";

    @Bean
    RecordType hrBenefit() {
        return RecordType.forSetUp(BENEFIT, "Benefit", "Benefits", "hr.benefit", "name", Field.text("name", "Name").asRequired().searchable(),
                Field.choice("kind", "Kind", "HEALTH", "Health insurance", "LIFE", "Life insurance", "ACCIDENT", "Accident insurance", "MEAL", "Meals", "TRANSPORT", "Transport", "PHONE", "Phone", "HOUSING", "Housing", "OTHER", "Other").startingWith("OTHER").asRequired(),
                Field.text("provider", "Given by, such as the insurer").searchable(), Field.text("policyNo", "Policy number").hiddenInList(), Field.of("endsOn", "Agreement runs until", Kind.DATE),
                Field.of("companyPays", "We pay a month for each person", Kind.MONEY), Field.of("employeePays", "The person pays a month", Kind.MONEY), Field.of("inPayFrom", "Take it from pay, from this day on", Kind.DATE).hiddenInList(), Field.of("family", "Family can be covered too", Kind.YES_NO).startingWith("false").hiddenInList(),
                Field.of("about", "What it covers, and how to use it", Kind.LONG_TEXT).hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> {
                    for (var f : List.of("companyPays", "employeePays")) if (d.get(f) instanceof BigDecimal b && b.signum() < 0) d.problem(f, "This cannot be below zero.");
                });
    }

    @Bean
    RecordType hrBenefitHolder(ObjectProvider<Records> records, ObjectProvider<People> people, Company.Current companies, DSLContext db) {
        return new RecordType(HOLDER, "Person with a benefit", "People with benefits", "hr.benefit_holder", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("employeeId", "Employee", EMPLOYEE).asRequired(),
                Field.link("benefitId", "Benefit", BENEFIT).asRequired(), Field.of("startsOn", "From", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("endsOn", "Until", Kind.DATE), Field.text("memberNo", "Member number").hiddenInList(),
                Field.lines("family", "Family who are covered", "hr.benefit_family", Field.text("person", "Name").asRequired(), Field.choice("relation", "Relation", "PARTNER", "Partner", "CHILD", "Child", "PARENT", "Parent", "OTHER", "Other").asRequired(), Field.of("bornOn", "Born on", Kind.DATE)),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-startsOn").beforeSave(d -> {
                    if (d.get("employeeId") == null || d.get("benefitId") == null || d.get("startsOn") == null) return;
                    var person = people.getObject().get(d.link("employeeId"));
                    var benefit = records.getObject().get(BENEFIT, d.link("benefitId"));
                    d.set("name", person.name() + ", " + benefit.text("name"));
                    d.set("ownerId", person.userId());
                    if (d.get("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
                    if (!benefit.yes("family") && !d.lines("family").isEmpty()) d.problem("family", "This benefit does not cover family.");
                    if (db.fetchOne("""
                            SELECT 1 FROM hr.benefit_holder WHERE employee_id = ?::uuid AND benefit_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid
                               AND daterange(starts_on, ends_on, '[]') && daterange(?::date, ?::date, '[]') LIMIT 1""", person.id(), benefit.id(), d.isNew() ? null : d.before().id(), d.date("startsOn"), d.date("endsOn")) != null)
                        d.problem("benefitId", person.name() + " has this benefit in that time already.");
                })
                .action(new Action("end", "End it today", HOLDER + ".edit", true, r -> r.get("endsOn") == null, r -> {
                    var today = companies.get().today();
                    records.getObject().set(HOLDER, r.id(), Map.of("endsOn", today.isBefore(r.date("startsOn")) ? r.date("startsOn") : today), "ended");
                }));
    }

    @Bean
    Report hrBenefitCosts(DSLContext db, Company.Current companies) {
        return new Report("hr.benefits", "Benefits", "Who has which benefit today, how many of their family it covers, and what it costs in a month.", HrTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Person"), text("Benefit"), text("Given by"), number("Family covered"), money("We pay"), money("The person pays"));
            var today = companies.get().today();
            BigDecimal ours = BigDecimal.ZERO, theirs = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT e.name, b.name, b.provider, (SELECT count(*) FROM hr.benefit_family f WHERE f.parent_id = h.id), coalesce(b.company_pays, 0), coalesce(b.employee_pays, 0), h.id
                      FROM hr.benefit_holder h JOIN hr.benefit b ON b.id = h.benefit_id JOIN hr.employee e ON e.id = h.employee_id
                     WHERE h.archived_at IS NULL AND h.starts_on <= ?::date AND (h.ends_on IS NULL OR h.ends_on >= ?::date) ORDER BY b.name, e.name, h.id""", today, today)) {
                sheet.row(0, "/r/" + HOLDER + "/" + r.get(6), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
                ours = ours.add(r.get(4, BigDecimal.class));
                theirs = theirs.add(r.get(5, BigDecimal.class));
            }
            sheet.total("Total", null, null, null, ours, theirs);
            return sheet.note("A month, with the amounts written on each benefit. They are for planning: nothing is posted or taken from wages.").done();
        });
    }
}
