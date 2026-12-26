package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.SERVICE_TARGET;
import static com.modulyard.helpdesk.Helpdesk.SUPPORT_CONTRACT;
import static com.modulyard.helpdesk.Helpdesk.SUPPORT_PLAN;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Plans that customers have with the help desk. A plan of an organisation covers its people. */
@Component
class SupportPlans {

    /** Tickets of a contact, or of the people of an organisation, that came in between two days. */
    private static final String USED = """
            (SELECT count(*) FROM helpdesk.ticket t JOIN contacts.contact k ON k.id = t.contact_id WHERE t.state <> 'MERGED' AND t.archived_at IS NULL AND (k.id = c.contact_id OR k.organisation_id = c.contact_id)
                AND NOT EXISTS (SELECT 1 FROM helpdesk.support_contract o WHERE k.id <> c.contact_id AND o.contact_id = k.id AND o.archived_at IS NULL AND (t.created_at AT TIME ZONE z.zone)::date BETWEEN o.starts_on AND coalesce(o.ends_on, 'infinity'))
                AND (t.created_at AT TIME ZONE z.zone)::date BETWEEN greatest(z.first, c.starts_on) AND least(z.last, c.ends_on))""";

    /** @param included tickets a month, or null for no limit; @param used in the month of the ticket, this one too */
    record Cover(UUID contract, String plan, Integer included, int used, LocalDate endsOn) {}

    private final DSLContext db;
    private final Company.Current companies;

    SupportPlans(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    /** What covered the customer on the day the ticket came in. */
    Cover of(Rec ticket) {
        var contact = ticket.link("contactId");
        if (contact == null) return null;
        var zone = companies.get().timeZone();
        var day = db.fetchSingle("SELECT (created_at AT TIME ZONE ?)::date FROM helpdesk.ticket WHERE id = ?::uuid", zone.getId(), ticket.id()).get(0, LocalDate.class);
        var first = day.withDayOfMonth(1);
        var r = db.fetchOne("SELECT c.id, p.name, p.tickets, " + USED + """
                , c.ends_on FROM helpdesk.support_contract c JOIN helpdesk.support_plan p ON p.id = c.plan_id, (SELECT ?::text AS zone, ?::date AS first, ?::date AS last) z
                 WHERE c.archived_at IS NULL AND c.contact_id IN (?::uuid, (SELECT organisation_id FROM contacts.contact WHERE id = ?::uuid)) AND ?::date BETWEEN c.starts_on AND coalesce(c.ends_on, 'infinity')
                 ORDER BY c.contact_id = ?::uuid DESC, c.id LIMIT 1""", zone.getId(), first, first.plusMonths(1).minusDays(1), contact, contact, day, contact);
        return r == null ? null : new Cover(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, LocalDate.class));
    }

    /** The service target a customer bought, or null when the one of the queue counts. */
    UUID target(UUID contact) {
        if (contact == null) return null;
        var today = companies.get().today();
        var r = db.fetchOne("""
                SELECT p.service_target_id FROM helpdesk.support_contract c JOIN helpdesk.support_plan p ON p.id = c.plan_id
                 WHERE c.archived_at IS NULL AND c.contact_id IN (?::uuid, (SELECT organisation_id FROM contacts.contact WHERE id = ?::uuid)) AND ?::date BETWEEN c.starts_on AND coalesce(c.ends_on, 'infinity')
                 ORDER BY c.contact_id = ?::uuid DESC, c.id LIMIT 1""", contact, contact, today, contact);
        return r == null ? null : r.get(0, UUID.class);
    }

    void check(Draft d) {
        if (d.get("contactId") == null || d.get("planId") == null) return;
        d.setIfEmpty("startsOn", companies.get().today());
        if (d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        // Two people adding one for the same customer wait for each other here.
        db.fetch("SELECT 1 FROM contacts.contact WHERE id = ?::uuid FOR NO KEY UPDATE", d.get("contactId"));
        if (db.fetchOne("SELECT 1 FROM helpdesk.support_contract WHERE archived_at IS NULL AND contact_id = ?::uuid AND id IS DISTINCT FROM ?::uuid AND starts_on <= coalesce(?::date, 'infinity') AND coalesce(ends_on, 'infinity') >= ?::date LIMIT 1",
                d.get("contactId"), d.isNew() ? null : d.before().id(), d.get("endsOn"), d.get("startsOn")) != null) d.problem("startsOn", "This customer has a plan in this time already. Give that one a last day first.");
        d.set("name", db.fetchSingle("SELECT (SELECT name FROM helpdesk.support_plan WHERE id = ?::uuid) || ', ' || (SELECT name FROM contacts.contact WHERE id = ?::uuid)", d.get("planId"), d.get("contactId")).get(0, String.class));
    }

    Watch ending() {
        return new Watch("helpdesk.plan_ends", "Support plans that end soon", Watch.Kind.CHECK, "They end within 30 days. Ask the customer about the next one.", SUPPORT_CONTRACT + ".view", day -> Watch.rows(db, SUPPORT_CONTRACT, """
                SELECT c.name || ', until ' || to_char(c.ends_on, 'FMDD Mon YYYY'), c.id FROM helpdesk.support_contract c WHERE c.archived_at IS NULL AND c.ends_on - ?::date BETWEEN 0 AND 30
                   AND NOT EXISTS (SELECT 1 FROM helpdesk.support_contract n WHERE n.contact_id = c.contact_id AND n.archived_at IS NULL AND n.starts_on > c.ends_on) ORDER BY c.ends_on, c.id""", day));
    }

    @Configuration
    static class Types {

        @Bean
        RecordType supportPlan() {
            return RecordType.forSetUp(SUPPORT_PLAN, "Support plan", "Support plans", "helpdesk.support_plan", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("tickets", "Tickets a month. Empty: as many as they like", Kind.WHOLE_NUMBER),
                    Field.link("serviceTargetId", "Service target, instead of the one of the queue", SERVICE_TARGET), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .beforeSave(d -> { if (d.get("tickets") instanceof Integer n && (n < 0 || n > 100_000)) d.problem("tickets", "Use between 0 and 100,000."); });
        }

        @Bean
        RecordType supportContract(SupportPlans plans) {
            return new RecordType(SUPPORT_CONTRACT, "Customer with a plan", "Customers with a plan", "helpdesk.support_contract", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired().hiddenInList(), Field.link("planId", "Plan", SUPPORT_PLAN).asRequired(),
                    Field.of("startsOn", "First day", Kind.DATE).startingWith("TODAY"), Field.of("endsOn", "Last day. Empty: no end", Kind.DATE), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList()).sortedBy("endsOn").beforeSave(plans::check);
        }

        @Bean
        Report helpdeskPlanUse(DSLContext db, Company.Current companies) {
            return new Report("helpdesk.plan_use", "Use of support plans", "Tickets each customer with a plan sent in one month, and how many were more than the plan includes.", HelpdeskTypes.REPORTS, List.of(Field.of("on", "Any day of the month", Kind.DATE)), a -> {
                var first = a.date("on").withDayOfMonth(1);
                var sheet = sheet(text("Customer"), text("Plan"), number("Included"), number("Came in"), number("Extra"));
                for (var r : db.fetch("SELECT c.id, k0.name, p.name, p.tickets, " + USED + """
                         FROM helpdesk.support_contract c JOIN helpdesk.support_plan p ON p.id = c.plan_id JOIN contacts.contact k0 ON k0.id = c.contact_id, (SELECT ?::text AS zone, ?::date AS first, ?::date AS last) z
                         WHERE c.archived_at IS NULL AND c.starts_on <= z.last AND coalesce(c.ends_on, 'infinity') >= z.first ORDER BY k0.name, c.starts_on""", companies.get().timeZone().getId(), first, first.plusMonths(1).minusDays(1))) {
                    var included = r.get(3, Integer.class);
                    int came = r.get(4, Integer.class);
                    sheet.row(0, "/r/" + SUPPORT_CONTRACT + "/" + r.get(0), r.get(1), r.get(2), included, came, included == null ? 0 : Math.max(0, came - included));
                }
                return sheet.note("Tickets of the people of an organisation count for its plan, unless they have a plan of their own. Merged tickets count once.").done();
            });
        }
    }
}
