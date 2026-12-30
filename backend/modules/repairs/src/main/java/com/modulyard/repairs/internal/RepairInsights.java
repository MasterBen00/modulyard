package com.modulyard.repairs.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.repairs.Repairs.*;
import static com.modulyard.repairs.internal.RepairReports.day;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Records;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RepairInsights {

    private static final String LINE = "SELECT j.number || ', ' || d.name, j.id FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id WHERE j.archived_at IS NULL AND ";

    @Bean
    Insights shopRepairFigures(DSLContext db, Parts parts, ObjectProvider<Records> records) {
        var see = RepairTypes.REPORTS;
        return new Insights("repairs", List.of(
                new Watch("repairs.late", "Repairs that are late", Watch.Kind.LATE, "The promised time is over, and they are not ready.", JOB + ".view", day -> Watch.rows(db, JOB, LINE + "j.promised_at < now() AND j.state NOT IN ('READY', 'RETURNED', 'CANCELLED') ORDER BY j.promised_at")),
                new Watch("repairs.words", "Messages from customers", Watch.Kind.CHECK, "They wrote on the page of their repair, and nobody read it yet.", JOB + ".view", day -> Watch.rows(db, JOB, LINE + "EXISTS (SELECT 1 FROM repairs.event e WHERE e.job_id = j.id AND e.kind = 'FROM' AND e.seen_at IS NULL) ORDER BY j.number")),
                new Watch("repairs.asked", "Requests from the page", Watch.Kind.CHECK, "They asked for a repair online more than three days ago and did not come.", JOB + ".view", day -> Watch.rows(db, JOB, LINE + "j.state = 'BOOKED' AND coalesce(j.comes_at, j.created_at) < now() - interval '3 days' ORDER BY j.number")),
                new Watch("repairs.nobody", "Repairs nobody looks at", Watch.Kind.UNUSUAL, "They came in more than a day ago, and nobody has them.", JOB + ".view", day -> Watch.rows(db, JOB, LINE + "j.state = 'RECEIVED' AND j.technician_id IS NULL AND j.received_at < now() - interval '1 day' ORDER BY j.received_at")),
                new Watch("repairs.answer", "Prices without an answer", Watch.Kind.LATE, "The price was sent three days ago or more.", JOB + ".view", day -> Watch.rows(db, JOB, LINE + "j.state = 'QUOTED' AND j.quoted_at < now() - interval '3 days' ORDER BY j.quoted_at")),
                new Watch("repairs.over", "Work without a yes", Watch.Kind.CHECK, "The price went over what the customer agreed to. Ask them before you go on.", JOB + ".view", day -> Watch.rows(db, JOB, LINE + "j.state IN ('AGREED', 'PARTS', 'WORKING', 'TESTING') AND " + RepairsController.NEEDS + " ORDER BY j.number")),
                new Watch("repairs.parts_here", "Parts are here", Watch.Kind.CHECK, "These repairs wait for parts, and all of them are in the warehouse.", JOB + ".view", day -> parts.stock() == null ? List.of() : db.fetch(LINE + "j.state = 'PARTS' ORDER BY j.number").stream()
                        .filter(r -> parts.here(com.modulyard.platform.Actor.withModuleRights(() -> records.getObject().get(JOB, r.get(1, java.util.UUID.class))))).map(r -> new Watch.Finding(r.get(0, String.class), "/r/" + JOB + "/" + r.get(1), r.get(1, java.util.UUID.class), null)).toList()),
                new Watch("repairs.collect", "Not collected", Watch.Kind.LATE, "They are ready since two weeks or more.", JOB + ".view", day -> Watch.rows(db, JOB, LINE + "j.state = 'READY' AND j.ready_at < now() - interval '14 days' ORDER BY j.ready_at")),
                new Watch("repairs.clock", "Clocks that still run", Watch.Kind.UNUSUAL, "Somebody forgot to stop the clock. It runs for more than ten hours.", WORK + ".view", day -> Watch.rows(db, WORK, "SELECT w.name || ', ' || u.name, w.id FROM repairs.work w JOIN platform.app_user u ON u.id = w.person_id WHERE w.archived_at IS NULL AND w.ended_at IS NULL AND w.started_at < now() - interval '10 hours' ORDER BY w.started_at")),
                new Watch("repairs.lent", "Lent things to get back", Watch.Kind.LATE, "The day they should be back is over.", LOAN + ".view", day -> Watch.rows(db, LOAN, "SELECT name, id FROM repairs.loan WHERE state = 'OUT' AND archived_at IS NULL AND due_on < ?::date ORDER BY due_on", day)),
                new Watch("repairs.bill", "Given back without an invoice", Watch.Kind.CHECK, "The customer pays for these repairs, and there are charges on no invoice.", see, day -> Watch.rows(db, JOB, LINE + "j.state = 'RETURNED' AND j.returned_at > now() - interval '60 days' AND (SELECT coalesce(sum(k.amount), 0) FROM accounting.running_charge k JOIN accounting.running_bill b ON b.id = k.bill_id WHERE b.record_type = 'repairs.job' AND b.record_id = j.id AND k.invoice_id IS NULL) > 0 ORDER BY j.returned_at")),
                new Watch("repairs.stars", "Customers who were not happy", Watch.Kind.UNUSUAL, "They gave one or two stars in the last 14 days.", JOB + ".view", day -> Watch.rows(db, JOB, LINE + "j.stars <= 2 AND j.returned_at > now() - interval '30 days' ORDER BY j.returned_at DESC"))),
                List.of(
                        new Figure("repairs.in", "Repairs that came in", "Things customers brought in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/r/" + JOB, between(db, "SELECT count(*) FROM repairs.job j WHERE j.archived_at IS NULL AND " + day("j.received_at") + " BETWEEN ?::date AND ?::date")),
                        new Figure("repairs.done", "Repairs finished", "Ready in this time, repaired or not.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/repairs.kinds?from={from}&to={to}", between(db, "SELECT count(*) FROM repairs.job j WHERE j.archived_at IS NULL AND j.state IN ('READY', 'RETURNED') AND " + day("j.ready_at") + " BETWEEN ?::date AND ?::date")),
                        new Figure("repairs.money", "Worth of finished repairs", "What customers pay for repairs that got ready, with tax.", see, Kind.MONEY, Better.MORE, false, "/reports/repairs.kinds?from={from}&to={to}", between(db, "SELECT coalesce(sum(j.total), 0) FROM repairs.job j WHERE j.archived_at IS NULL AND j.state IN ('READY', 'RETURNED') AND " + day("j.ready_at") + " BETWEEN ?::date AND ?::date")),
                        new Figure("repairs.came_back", "Repairs that came back", "Repairs our own warranty pays for.", see, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/repairs.back?from={from}&to={to}", between(db, "SELECT count(*) FROM repairs.job j WHERE j.archived_at IS NULL AND j.warranty = 'OURS' AND " + day("j.received_at") + " BETWEEN ?::date AND ?::date")),
                        new Figure("repairs.hours", "Hours at the bench", "From the clock.", see, Kind.DECIMAL, Better.MORE, false, "/reports/repairs.people?from={from}&to={to}", between(db, "SELECT round(coalesce(sum(w.minutes), 0) / 60.0, 1) FROM repairs.work w WHERE w.archived_at IS NULL AND " + day("w.started_at") + " BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(JOB, r -> r.is("state", "READY") ? Step.by("reopen", "The repair is open again, and its charges are taken back.") : r.is("state", "RETURNED") ? Step.never("When it comes back, press It came back. That makes a new repair.") : Step.never("Move it on the board. What is not wanted any more is said no to.")),
                        new Undo(LOAN, r -> r.is("state", "OUT") ? Step.by("back", "The thing is free again.") : Step.never("Lend it again with a new loan."))),
                new Dashboard("Repair shop", List.of(number("repairs.in"), number("repairs.done"), number("repairs.money"), number("repairs.came_back"), trend("repairs.done", "LINE"), report("repairs.kinds", "TABLE", Map.of()), report("repairs.shelf", "TABLE", Map.of()))));
    }
}
