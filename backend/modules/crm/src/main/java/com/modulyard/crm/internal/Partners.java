package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Plans for big customers with the people who decide there, and partners who bring deals. */
@Configuration
class Partners {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);

    private final DSLContext db;
    private final Company.Current companies;

    Partners(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Bean
    RecordType crmAccountPlan() {
        return new RecordType(ACCOUNT_PLAN, "Account plan", "Account plans", "crm.account_plan", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(), Field.of("startsOn", "From", Kind.DATE).asRequired().startingWith("TODAY"), Field.of("endsOn", "Until", Kind.DATE).asRequired(),
                Field.of("goal", "What we want to sell in this time", Kind.MONEY), Field.of("wants", "What the customer wants to reach", Kind.LONG_TEXT).hiddenInList(), Field.of("ourSteps", "What we will do", Kind.LONG_TEXT).hiddenInList(), Field.of("dangers", "What can go wrong", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("people", "Who has a say there", "crm.plan_person", Field.link("contactId", "Person", Contacts.CONTACT).asRequired(), Field.choice("role", "Part they play", "DECIDES", "Decides", "PAYS", "Has the money", "ADVISES", "Gives advice", "USES", "Works with it", "OPENS", "Opens the door").asRequired(),
                        Field.choice("view", "What they think of us", "FOR", "For us", "NEUTRAL", "In between", "AGAINST", "Against us", "UNKNOWN", "Not known").asRequired().startingWith("UNKNOWN"), Field.text("nextStep", "Next step with them"))).sortedBy("-startsOn").beforeSave(d -> {
                    if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "The end has to be after the start.");
                    if (d.number("goal") != null && d.number("goal").signum() < 0) d.problem("goal", "This cannot be below zero.");
                    if (d.lines("people").stream().map(l -> l.get("contactId")).distinct().count() < d.lines("people").size()) d.problem("people", "Each person is needed once.");
                });
    }

    @Bean
    RecordType crmPartner() {
        return RecordType.forSetUp(PARTNER, "Partner", "Partners", "crm.partner", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Contact", Contacts.CONTACT).asRequired(), Field.of("percent", "Gets this part of a won deal, %", Kind.DECIMAL).asRequired(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList()).beforeSave(d -> {
            Pipelines.percent(d, "percent");
            if (d.link("contactId") == null) return;
            if (db.fetchOne("SELECT 1 FROM crm.partner WHERE contact_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("contactId"), d.before() == null ? null : d.before().id()) != null) d.problem("contactId", "This contact is a partner already.");
            d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0));
        });
    }

    @Bean
    Report crmPlans() {
        return new Report("crm.plans", "Account plans", "What was sold to each customer with a plan, next to what you wanted, and whether you know who decides there.", CrmTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Customer"), text("Plan"), date("Until"), money("Goal"), money("Won"), money("Open deals"), number("People for us"), number("People against us"), text("Who decides"));
            for (var r : db.fetch("""
                    SELECT p.id, c.name, p.name, p.ends_on, p.goal, (SELECT coalesce(sum(d.value), 0) FROM crm.deal d WHERE d.contact_id = p.contact_id AND d.state = 'WON' AND d.archived_at IS NULL AND d.closed_on BETWEEN p.starts_on AND p.ends_on),
                           (SELECT coalesce(sum(d.value), 0) FROM crm.deal d WHERE d.contact_id = p.contact_id AND d.state = 'OPEN' AND d.archived_at IS NULL), count(l.id) FILTER (WHERE l.view = 'FOR'), count(l.id) FILTER (WHERE l.view = 'AGAINST'),
                           string_agg(k.name, ', ' ORDER BY l.position) FILTER (WHERE l.role = 'DECIDES')
                      FROM crm.account_plan p JOIN contacts.contact c ON c.id = p.contact_id LEFT JOIN crm.plan_person l ON l.parent_id = p.id LEFT JOIN contacts.contact k ON k.id = l.contact_id
                     WHERE p.archived_at IS NULL AND p.ends_on >= ?::date GROUP BY p.id, c.name ORDER BY lower(c.name), p.starts_on""", companies.get().today()))
                sheet.row(0, "/r/" + ACCOUNT_PLAN + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), BigDecimal.valueOf(r.get(7, Long.class)), BigDecimal.valueOf(r.get(8, Long.class)), r.get(9) == null ? "Not known yet" : r.get(9));
            return sheet.done();
        });
    }

    @Bean
    Report crmPartners() {
        return new Report("crm.partners", "Partners", "Deals each partner brought that were won in these days, and what the partner gets for them. Nothing is paid or booked by this report.", CrmTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Partner"), text("Deal"), date("Won on"), money("Value"), number("Part %"), money("For the partner"));
            int decimals = Company.decimals(companies.get().currencyCode());
            var value = BigDecimal.ZERO;
            var due = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT d.id, p.name, d.name, d.closed_on, coalesce(d.value, 0), d.partner_percent FROM crm.deal d JOIN crm.partner p ON p.id = d.partner_id
                     WHERE d.state = 'WON' AND d.archived_at IS NULL AND d.closed_on BETWEEN ?::date AND ?::date ORDER BY lower(p.name), p.id, d.closed_on, d.id""", a.date("from"), a.date("to"))) {
                var part = r.get(4, BigDecimal.class).multiply(r.get(5, BigDecimal.class)).movePointLeft(2).setScale(decimals, RoundingMode.HALF_UP);
                sheet.row(0, "/r/" + DEAL + "/" + r.get(0, UUID.class), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), part);
                value = value.add(r.get(4, BigDecimal.class));
                due = due.add(part);
            }
            sheet.total("Total", null, null, value, null, due);
            return sheet.done();
        });
    }
}
