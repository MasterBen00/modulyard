package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.construction.internal.BuildReports.day;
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
class BuildInsights {

    private static String line(String table) { return "SELECT t.number || ', ' || t.name, t.id FROM construction." + table + " t WHERE t.archived_at IS NULL AND "; }

    @Bean
    Insights constructionFigures(DSLContext db) {
        var see = BuildTypes.REPORTS;
        return new Insights("construction", List.of(
                new Watch("construction.estimate_due", "Estimates to send", Watch.Kind.LATE, "They have to be sent within three days.", ESTIMATE + ".view", d -> Watch.rows(db, ESTIMATE, line("estimate") + "t.state = 'DRAFT' AND t.due_on <= ?::date + 3 ORDER BY t.due_on", d)),
                new Watch("construction.estimate_wait", "Estimates without an answer", Watch.Kind.CHECK, "Sent two weeks ago or more, or the price is not valid any more. Call the client.", ESTIMATE + ".view", d -> Watch.rows(db, ESTIMATE, line("estimate") + "t.state = 'SENT' AND (t.sent_at < now() - interval '14 days' OR t.valid_until < ?::date) ORDER BY t.sent_at", d)),
                new Watch("construction.estimate_start", "Won, but not started", Watch.Kind.CHECK, "The client said yes, and there is no project yet.", ESTIMATE + ".view", d -> Watch.rows(db, ESTIMATE, line("estimate") + "t.state = 'WON' AND t.project_id IS NULL ORDER BY t.answered_at")),
                new Watch("construction.question_late", "Questions without an answer", Watch.Kind.LATE, "The day the answer was needed is over.", QUESTION + ".view", d -> Watch.rows(db, QUESTION, line("question") + "t.state = 'SENT' AND t.needed_by < ?::date ORDER BY t.needed_by", d)),
                new Watch("construction.question_new", "Answers to read", Watch.Kind.CHECK, "Somebody answered. Pass it on to the site, then close the question.", QUESTION + ".view", d -> Watch.rows(db, QUESTION, line("question") + "t.state = 'ANSWERED' ORDER BY t.answered_at")),
                new Watch("construction.variation_wait", "Variations without an answer", Watch.Kind.LATE, "Sent a week ago or more. Work that nobody agreed to may never be paid.", VARIATION + ".view", d -> Watch.rows(db, VARIATION, line("variation") + "t.state = 'SENT' AND t.sent_at < now() - interval '7 days' ORDER BY t.sent_at")),
                new Watch("construction.defect_late", "Defects that are late", Watch.Kind.LATE, "The day until which they had to be repaired is over.", DEFECT + ".view", d -> Watch.rows(db, DEFECT, line("defect") + "t.state = 'OPEN' AND t.due_on < ?::date ORDER BY t.due_on", d)),
                new Watch("construction.defect_look", "Repaired, please look", Watch.Kind.CHECK, "Somebody says that it is repaired. Look at it, and say whether it is good.", DEFECT + ".view", d -> Watch.rows(db, DEFECT, line("defect") + "t.state = 'FIXED' ORDER BY t.fixed_at")),
                new Watch("construction.sheets", "Day sheets to approve", Watch.Kind.CHECK, "Older than two days.", BuildTypes.APPROVE, d -> Watch.rows(db, SHEET, "SELECT s.number || ', ' || p.name, s.id FROM construction.sheet s JOIN projects.project p ON p.id = s.project_id WHERE s.archived_at IS NULL AND s.state = 'OPEN' AND s.date < ?::date - 2 ORDER BY s.date", d)),
                new Watch("construction.hire", "Hired machines to give back", Watch.Kind.LATE, "The hire ends within three days, or it is over.", MACHINE + ".view", d -> Watch.rows(db, MACHINE, "SELECT m.name, m.id FROM construction.machine m WHERE m.archived_at IS NULL AND m.ownership = 'HIRED' AND m.state <> 'BACK' AND m.hired_until <= ?::date + 3 ORDER BY m.hired_until", d)),
                new Watch("construction.machine_check", "Machines that need a safety check", Watch.Kind.LATE, "Due within two weeks, or late.", MACHINE + ".view", d -> Watch.rows(db, MACHINE, "SELECT m.name, m.id FROM construction.machine m WHERE m.archived_at IS NULL AND m.state <> 'BACK' AND m.check_on <= ?::date + 14 ORDER BY m.check_on", d)),
                new Watch("construction.incident_open", "Safety: what we said we would change", Watch.Kind.LATE, "The day is over, and the report is still open.", INCIDENT + ".view", d -> Watch.rows(db, INCIDENT, line("incident") + "t.state = 'OPEN' AND t.due_on < ?::date ORDER BY t.due_on", d))),
                List.of(
                        new Figure("construction.won", "Estimates won", "Price of the estimates that clients said yes to in this time, without tax.", BuildTypes.MONEY, Kind.MONEY, Better.MORE, false, "/reports/construction.estimates?from={from}&to={to}", between(db, "SELECT coalesce(sum(e.total), 0) FROM construction.estimate e WHERE e.archived_at IS NULL AND e.state = 'WON' AND " + day("e.answered_at") + " BETWEEN ?::date AND ?::date")),
                        new Figure("construction.hours", "Hours on site", "From approved day sheets.", see, Kind.DECIMAL, Better.MORE, false, "/reports/construction.output?from={from}&to={to}", between(db, "SELECT coalesce(sum(s.hours), 0) FROM construction.sheet s WHERE s.archived_at IS NULL AND s.state = 'APPROVED' AND s.date BETWEEN ?::date AND ?::date")),
                        new Figure("construction.found", "Defects found", "Written down in this time.", see, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/construction.defects?from={from}&to={to}", between(db, "SELECT count(*) FROM construction.defect f WHERE f.archived_at IS NULL AND " + day("f.created_at") + " BETWEEN ?::date AND ?::date")),
                        new Figure("construction.lost", "Working days lost by accidents", "From the safety reports.", see, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/construction.safety?from={from}&to={to}", between(db, "SELECT coalesce(sum(i.lost_days), 0) FROM construction.incident i WHERE i.archived_at IS NULL AND i.date BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(ESTIMATE, r -> r.link("projectId") != null ? Step.never("A project was started. Write a variation there.") : r.is("state", "DRAFT") ? Step.never("Change it, or archive it.") : Step.by("open", "The estimate can be changed again. The client sees that you are working on it.")),
                        new Undo(SHEET, r -> r.is("state", "APPROVED") ? Step.by("open", "The sheet can be changed again.") : Step.never("Change it, or archive it.")),
                        new Undo(QUESTION, r -> r.is("state", "CLOSED") ? Step.by("open", "The question is open again.") : r.is("state", "DRAFT") ? Step.never("Change it, or archive it.") : Step.by("close", "Nobody has to answer any more.")),
                        new Undo(VARIATION, r -> r.is("state", "AGREED") ? Step.never("The project was changed. Write another variation that takes it back.") : r.is("state", "DRAFT") ? Step.never("Change it, or archive it.") : Step.by("open", "It can be changed again. The client sees that you are working on it.")),
                        new Undo(DEFECT, r -> r.is("state", "OPEN") ? Step.never("Change it, or archive it.") : Step.by("back", "The defect is open again.")),
                        new Undo(INSPECTION, r -> r.is("state", "DONE") ? Step.by("open", "It can be changed again. Defects that were made stay.") : Step.never("Change it, or archive it.")),
                        new Undo(INCIDENT, r -> r.is("state", "CLOSED") ? Step.by("open", "The report is open again.") : Step.never("Change it, or archive it."))),
                new Dashboard("Construction", List.of(number("construction.won"), number("construction.hours"), number("construction.found"), number("construction.lost"), trend("construction.hours", "BAR"), report("construction.costs", "TABLE", Map.of()), report("construction.defects", "TABLE", Map.of()))));
    }
}
