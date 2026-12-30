package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;

import com.modulyard.hr.Hr;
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
class PayrollInsights {

    @Bean
    Insights payrollInsight(DSLContext db) {
        return new Insights("payroll", List.of(
                new Watch("payroll.not_approved", "Pay runs that are not approved", Watch.Kind.LATE, "The period has ended. Work them out, check them and have them approved.", RUN + ".view", day -> Watch.rows(db, RUN,
                        "SELECT name, id FROM payroll.run WHERE state IN ('DRAFT', 'WAITING') AND archived_at IS NULL AND ends_on < ?::date ORDER BY ends_on", day)),
                new Watch("payroll.not_paid", "Wages that are not paid in time", Watch.Kind.UNPAID, "The run is approved, and the day to pay has passed. Pay the wages and mark the run as paid.", RUN + ".view", day -> Watch.rows(db, RUN,
                        "SELECT name, id FROM payroll.run WHERE state = 'APPROVED' AND least(coalesce(pay_on, ends_on), ends_on + coalesce((SELECT pay_days FROM payroll.setting), 7)) < ?::date ORDER BY ends_on", day)),
                new Watch("payroll.no_payslip", "People without a payslip for last month", Watch.Kind.CHECK, "They were employed, but no approved pay run holds them. Work out a run, or say in the run why they were left out.", PAYSLIP + ".view", day -> Watch.rows(db, Hr.EMPLOYEE, """
                        SELECT e.name, e.id FROM hr.employee e, (SELECT (date_trunc('month', ?::date) - interval '1 month')::date AS first, date_trunc('month', ?::date)::date - 1 AS last) m
                         WHERE e.archived_at IS NULL AND e.joined_on <= m.last AND coalesce(e.left_on >= m.first, true) AND EXISTS (SELECT 1 FROM payroll.run WHERE state IN ('APPROVED', 'PAID'))
                           AND m.last >= (SELECT min(starts_on) FROM payroll.run WHERE state IN ('APPROVED', 'PAID'))
                           AND NOT EXISTS (SELECT 1 FROM payroll.payslip p JOIN payroll.run r ON r.id = p.run_id AND r.pays <> 'EXTRA' WHERE p.employee_id = e.id AND p.state <> 'DRAFT' AND p.ends_on BETWEEN m.first AND m.last)
                           AND NOT EXISTS (SELECT 1 FROM payroll.run_skip s JOIN payroll.run r ON r.id = s.run_id WHERE s.employee_id = e.id AND r.pays <> 'EXTRA' AND r.state IN ('APPROVED', 'PAID') AND r.ends_on BETWEEN m.first AND m.last) ORDER BY e.name""", day, day))),
                List.of(
                        figure(db, "payroll.cost", "Wage cost", "Earnings and employer costs of approved pay runs that end in these days, less deductions for time not worked. Expenses paid back are not in it.", "cost", Better.NEITHER, "/reports/payroll.departments?from={from}&to={to}"),
                        figure(db, "payroll.net", "Net pay", "What approved pay runs that end in these days pay to employees.", "net", Better.NEITHER, "/reports/payroll.register?from={from}&to={to}"),
                        figure(db, "payroll.overtime", "Overtime cost", "Overtime in approved pay runs that end in these days.", "overtime", Better.LESS, "/reports/payroll.departments?from={from}&to={to}")),
                List.of(new Undo(RUN, run -> switch (run.text("state")) {
                            case "DRAFT" -> null;
                            case "WAITING" -> Step.never("This waits for approval. Take it back on its page to change it.");
                            default -> Step.never("An approved pay run never changes. Correct the contract, the attendance or the leave: the next run pays or takes the difference by itself.");
                        }),
                        new Undo(PAYSLIP, slip -> Step.never("A payslip comes from its pay run. A correction goes into the next run.")),
                        new Undo(INPUT, input -> input.get("runId") == null ? null : Step.never("An approved pay run used this. Add another line with a kind that does the opposite.")),
                        new Undo(LOAN, loan -> loan.is("state", "DRAFT") ? null : Step.never("The money was paid out. Record what comes back on the page of the loan."))),
                new Dashboard("Payroll", List.of(number("payroll.cost"), number("payroll.net"), number("payroll.overtime"), trend("payroll.cost", "BAR"), report("payroll.departments", "BAR", Map.of()), report("payroll.loans", "TABLE", Map.of()))));
    }

    private static Figure figure(DSLContext db, String key, String title, String about, String column, Better better, String link) {
        return new Figure(key, title, about, Hr.SEE_SALARY, Kind.MONEY, better, false, link, Figure.between(db, "SELECT sum(" + column + ") FROM payroll.run WHERE state IN ('APPROVED', 'PAID') AND ends_on BETWEEN ?::date AND ?::date"));
    }
}
