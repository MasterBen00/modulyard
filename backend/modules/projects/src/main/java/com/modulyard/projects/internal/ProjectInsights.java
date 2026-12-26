package com.modulyard.projects.internal;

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
import com.modulyard.platform.insight.Watch.Finding;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.projects.Projects;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ProjectInsights {

    /** An approved entry counts until its correction is approved too. */
    private static final String HOURS = "FROM projects.time_entry WHERE archived_at IS NULL AND state <> 'CORRECTED' AND (state = 'APPROVED' OR corrects_id IS NULL) AND date BETWEEN ?::date AND ?::date";

    @Bean
    Insights workInsights(DSLContext db, ProjectMoney money, PrepaidHours prepaid) {
        return new Insights("projects", List.of(prepaid.low(),
                new Watch("projects.late", "Late tasks", Watch.Kind.LATE, "They should be done by now. Finish them, or give them a new day.", Projects.TASK + ".view", day -> Watch.rows(db, Projects.TASK, """
                        SELECT p.name || ': ' || t.name, t.id FROM projects.task t JOIN projects.project p ON p.id = t.project_id WHERE t.state <> 'DONE' AND t.archived_at IS NULL AND p.archived_at IS NULL AND p.state IN ('PLANNED', 'ACTIVE') AND t.due_on < ?::date ORDER BY t.due_on, t.id""", day)),
                new Watch("projects.risks", "Risks, issues and changes that wait", Watch.Kind.LATE, "Somebody was to deal with them by now.", Projects.LOG + ".view", day -> Watch.rows(db, Projects.LOG, """
                        SELECT p.name || ': ' || l.name, l.id FROM projects.log l JOIN projects.project p ON p.id = l.project_id WHERE l.state = 'OPEN' AND l.archived_at IS NULL AND p.archived_at IS NULL AND p.state IN ('PLANNED', 'ACTIVE') AND l.due_on < ?::date ORDER BY l.weight DESC NULLS LAST, l.due_on, l.id""", day)),
                new Watch("projects.waiting", "Hours waiting for approval", Watch.Kind.UNUSUAL, "They were sent more than a week ago, and cannot be billed before somebody approves them.", ProjectsTypes.REPORTS, day -> Watch.rows(db, Projects.TIME, """
                        SELECT u.name || ', ' || p.name || ': ' || trim_scale(t.hours) || ' hours', t.id FROM projects.time_entry t JOIN projects.project p ON p.id = t.project_id JOIN platform.app_user u ON u.id = t.user_id WHERE t.state = 'SENT' AND t.archived_at IS NULL AND t.date < ?::date - 7 ORDER BY t.date, t.id""", day)),
                new Watch("projects.budget", "Projects near or over budget", Watch.Kind.UNUSUAL, "They used 90% or more of the budget. Talk with the client before more work is done.", ProjectsTypes.MONEY, day -> money.figures(null).stream()
                        .filter(f -> f.budget() != null && f.budget().signum() > 0 && f.state().equals("ACTIVE") && f.hoursCost().add(f.otherCosts()).compareTo(f.budget().multiply(new BigDecimal("0.9"))) >= 0)
                        .limit(Watch.MOST).map(f -> new Finding(f.name() + ": " + f.hoursCost().add(f.otherCosts()).multiply(BigDecimal.valueOf(100)).divide(f.budget(), 0, java.math.RoundingMode.HALF_UP) + "% used", "/r/" + Projects.PROJECT + "/" + f.project())).toList()),
                new Watch("projects.no_cost", "Approved hours without a cost", Watch.Kind.CHECK, "Nobody gave these people a cost per hour, so projects look more profitable than they are. Add a rate, or a usual cost in the settings.", ProjectsTypes.MONEY, day -> money.figures(null).stream()
                        .filter(f -> f.noCostHours().signum() > 0).limit(Watch.MOST).map(f -> new Finding(f.name() + ": " + f.noCostHours().stripTrailingZeros().toPlainString() + " hours", "/r/" + Projects.PROJECT + "/" + f.project())).toList())),
                List.of(
                        new Figure("projects.hours", "Hours worked", "Hours entered for these days, approved or not.", ProjectsTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/projects.hours?from={from}&to={to}", between(db, "SELECT sum(hours) " + HOURS)),
                        new Figure("projects.billable", "Billable hours %", "The part of the hours that a client can pay for.", ProjectsTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/projects.hours?from={from}&to={to}", between(db, "SELECT round(100 * coalesce(sum(hours) FILTER (WHERE NOT not_billable), 0) / nullif(sum(hours), 0), 1) " + HOURS)).asAverage(),
                        new Figure("projects.done", "Tasks done", "Tasks that were finished in these days.", ProjectsTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, null, between(db, "SELECT count(*) FROM projects.task WHERE archived_at IS NULL AND state = 'DONE' AND done_on BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(Projects.TIME, r -> r.is("state", "APPROVED") || r.is("state", "CORRECTED") ? Step.never("The hours are approved. Correct them on the time sheet instead.") : Step.by("back", "The hours are yours to change again."))),
                new Dashboard("Projects", List.of(number("projects.hours"), number("projects.billable"), number("projects.done"), trend("projects.hours", "BAR"), report("projects.workload", "TABLE", Map.of()), report("projects.late", "TABLE", Map.of()), report("projects.profit", "TABLE", Map.of()))));
    }
}
