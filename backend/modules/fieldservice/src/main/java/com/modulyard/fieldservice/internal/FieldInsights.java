package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.*;
import static com.modulyard.fieldservice.internal.FieldReports.day;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class FieldInsights {

    private static final String LINE = "SELECT v.number || ', ' || s.name, v.id FROM fieldservice.visit v JOIN fieldservice.site s ON s.id = v.site_id WHERE v.archived_at IS NULL AND ";
    private static final String DONE = "FROM fieldservice.visit v WHERE v.archived_at IS NULL AND v.state = 'DONE' AND " + day("v.done_at") + " BETWEEN ?::date AND ?::date";

    @Bean
    Insights fieldServiceFigures(DSLContext db) {
        var see = FieldTypes.REPORTS;
        var look = VISIT + ".view";
        return new Insights("fieldservice", List.of(
                new Watch("fieldservice.unplanned", "Visits to plan", Watch.Kind.LATE, "They are urgent, or the day they have to be done by is a week away or less, and nobody goes yet.", look, day -> Watch.rows(db, VISIT, LINE + "v.state = 'ASKED' AND (v.priority = 'NOW' OR v.due_on <= ?::date + 7 OR v.wish_on <= ?::date + 2) ORDER BY v.due_on NULLS LAST, v.number", day, day)),
                new Watch("fieldservice.late", "Visits that did not begin", Watch.Kind.LATE, "The planned time is over for half an hour, and nobody is there.", look, day -> Watch.rows(db, VISIT, LINE + "v.state IN ('PLANNED', 'ON_WAY') AND v.starts_at < now() - interval '30 minutes' ORDER BY v.starts_at")),
                new Watch("fieldservice.words", "Messages from customers", Watch.Kind.CHECK, "They wrote on the page of their visit, and nobody read it yet.", look, day -> Watch.rows(db, VISIT, LINE + "EXISTS (SELECT 1 FROM fieldservice.event e WHERE e.visit_id = v.id AND e.kind = 'FROM' AND e.seen_at IS NULL) ORDER BY v.number")),
                new Watch("fieldservice.answer", "Prices without an answer", Watch.Kind.LATE, "The price was sent three days ago or more.", look, day -> Watch.rows(db, VISIT, LINE + "v.state IN ('ASKED', 'PLANNED', 'ON_WAY', 'WORKING') AND v.quoted_at < now() - interval '3 days' AND v.answered_at IS NULL ORDER BY v.quoted_at")),
                new Watch("fieldservice.open", "Visits that were never finished", Watch.Kind.UNUSUAL, "Somebody began more than ten hours ago and did not finish.", look, day -> Watch.rows(db, VISIT, LINE + "v.state = 'WORKING' AND v.arrived_at < now() - interval '10 hours' ORDER BY v.arrived_at")),
                new Watch("fieldservice.bad", "Something was not good", Watch.Kind.CHECK, "The checklist of a finished visit says so, and no other visit is open for this place.", look, day -> Watch.rows(db, VISIT, LINE + "v.state = 'DONE' AND v.done_at > now() - interval '30 days' AND EXISTS (SELECT 1 FROM fieldservice.visit_check c WHERE c.parent_id = v.id AND c.result = 'BAD') AND NOT EXISTS (SELECT 1 FROM fieldservice.visit o WHERE o.site_id = v.site_id AND o.archived_at IS NULL AND (o.state IN ('ASKED', 'PLANNED', 'ON_WAY', 'WORKING') OR o.done_at > v.done_at)) ORDER BY v.done_at DESC")),
                new Watch("fieldservice.bill", "Done without an invoice", Watch.Kind.CHECK, "The customer pays for these visits, and there are charges on no invoice.", see, day -> Watch.rows(db, VISIT, LINE + "v.state = 'DONE' AND v.done_at > now() - interval '60 days' AND " + unbilled(VISIT, "v") + " ORDER BY v.done_at")),
                new Watch("fieldservice.plan_bill", "Plans to invoice", Watch.Kind.CHECK, "These service plans were charged, and the charge is on no invoice.", see, day -> Watch.rows(db, PLAN, "SELECT p.number || ', ' || c.name, p.id FROM fieldservice.plan p JOIN contacts.contact c ON c.id = p.contact_id WHERE p.archived_at IS NULL AND " + unbilled(PLAN, "p") + " ORDER BY p.number")),
                new Watch("fieldservice.plan_end", "Plans that end soon", Watch.Kind.CHECK, "They end within 45 days. Offer a new one.", PLAN + ".view", day -> Watch.rows(db, PLAN, "SELECT p.number || ', ' || c.name, p.id FROM fieldservice.plan p JOIN contacts.contact c ON c.id = p.contact_id WHERE p.archived_at IS NULL AND p.state = 'ACTIVE' AND p.ends_on BETWEEN ?::date AND ?::date + 45 ORDER BY p.ends_on", day, day)),
                new Watch("fieldservice.stars", "Customers who were not happy", Watch.Kind.UNUSUAL, "They gave one or two stars in the last 30 days.", look, day -> Watch.rows(db, VISIT, LINE + "v.stars <= 2 AND v.done_at > now() - interval '30 days' ORDER BY v.done_at DESC"))),
                List.of(
                        new Figure("fieldservice.done", "Visits done", "Finished in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/fieldservice.kinds?from={from}&to={to}", between(db, "SELECT count(*) " + DONE)),
                        new Figure("fieldservice.money", "Worth of visits", "What customers pay for visits that were finished, with tax.", see, Kind.MONEY, Better.MORE, false, "/reports/fieldservice.kinds?from={from}&to={to}", between(db, "SELECT coalesce(sum(v.total), 0) " + DONE)),
                        new Figure("fieldservice.hours", "Hours at customers", "From the clock of the visits.", see, Kind.DECIMAL, Better.MORE, false, "/reports/fieldservice.people?from={from}&to={to}", between(db, "SELECT round(coalesce(sum(v.worked), 0) / 60.0, 1) " + DONE)),
                        new Figure("fieldservice.again", "Visits that needed another one", "We have to come again, or nobody was there.", see, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/fieldservice.people?from={from}&to={to}", between(db, "SELECT count(*) " + DONE + " AND v.outcome IN ('AGAIN', 'NOBODY')"))),
                List.of(new Undo(VISIT, r -> r.is("state", "DONE") ? r.is("outcome", "NOBODY") ? Step.never("Nobody was there. The new visit is planned instead.") : Step.by("reopen", "The visit is open again, and its charges are taken back.") : r.is("state", "CANCELLED") ? Step.by("restore", "The visit waits to be planned again.") : Step.never("Plan it for another time, or cancel it.")),
                        new Undo(PLAN, r -> r.is("state", "PAUSED") ? Step.by("resume", "The plan makes visits again.") : r.is("state", "ACTIVE") ? Step.by("pause", "The plan makes no visits and no charges.") : Step.never("Make a new plan."))),
                new Dashboard("Field service", List.of(number("fieldservice.done"), number("fieldservice.money"), number("fieldservice.hours"), number("fieldservice.again"), trend("fieldservice.done", "LINE"), report("fieldservice.people", "TABLE", Map.of()), report("fieldservice.kinds", "TABLE", Map.of()))));
    }
    private static String unbilled(String type, String table) { return "(SELECT coalesce(sum(k.amount), 0) FROM accounting.running_charge k JOIN accounting.running_bill b ON b.id = k.bill_id WHERE b.record_type = '" + type + "' AND b.record_id = " + table + ".id AND k.invoice_id IS NULL) > 0"; }
}
