package com.modulyard.projects.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.projects.Projects;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ProjectReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field PROJECT = Field.link("project", "Project", Projects.PROJECT);
    private static final Field PERSON = Field.link("person", "Person", Field.MEMBER);

    private final DSLContext db;
    private final Company.Current companies;
    private final ProjectMoney money;
    private final ProjectTime time;

    ProjectReports(DSLContext db, Company.Current companies, ProjectMoney money, ProjectTime time) {
        this.db = db;
        this.companies = companies;
        this.money = money;
        this.time = time;
    }

    @Bean
    Report projectWorkload() {
        return new Report("projects.workload", "Workload", "Planned hours still to be worked on open tasks, for each person. Hours of a task are shared equally by its people.", ProjectsTypes.REPORTS, List.of(Field.of("on", "Due until", Kind.DATE)), a -> {
            var today = companies.get().today();
            var until = a.date("on") == null || !a.date("on").isAfter(today) ? today.plusWeeks(4) : a.date("on");
            // Five working days a week, so a part of a week counts for its working days only.
            var days = today.datesUntil(until.plusDays(1)).filter(d -> d.getDayOfWeek().getValue() < 6).count();
            var room = time.settings().weekHours().multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(5), 2, RoundingMode.HALF_UP);
            var sheet = sheet(text("Person"), number("Open tasks"), number("Late tasks"), number("Hours to do"), number("Hours there are"), number("Filled %"));
            for (var r : db.fetch("""
                    WITH open AS (SELECT k.id, k.due_on, greatest(coalesce(k.planned_hours, 0) - coalesce((SELECT sum(t.hours) FROM projects.time_entry t WHERE t.task_id = k.id AND t.archived_at IS NULL AND t.state <> 'CORRECTED' AND (t.state = 'APPROVED' OR t.corrects_id IS NULL)), 0), 0) AS hours
                                    FROM projects.task k JOIN projects.project p ON p.id = k.project_id AND p.archived_at IS NULL AND p.state IN ('PLANNED', 'ACTIVE') WHERE k.state <> 'DONE' AND k.archived_at IS NULL AND (k.due_on IS NULL OR k.due_on <= ?::date))
                    SELECT u.name, count(*), count(*) FILTER (WHERE o.due_on < ?::date), round(sum(o.hours / (SELECT count(*) FROM projects.task_person n WHERE n.parent_id = o.id)), 2) FROM open o JOIN projects.task_person h ON h.parent_id = o.id JOIN platform.app_user u ON u.id = h.user_id
                     GROUP BY u.id, u.name ORDER BY 4 DESC, u.name""", until, today)) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), room, ProjectMoney.percent(r.get(3, BigDecimal.class), room));
            }
            return sheet.note("Open tasks due by " + companies.get().date(until) + ", or without a due date. A week has " + companies.get().number(time.settings().weekHours()) + " hours.").done();
        });
    }

    @Bean
    Report projectLateTasks() {
        return new Report("projects.late", "Late tasks", "Open tasks that should be done by now.", ProjectsTypes.REPORTS, List.of(PROJECT, PERSON), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Task"), text("Project"), text("People"), date("Due"), number("Days late"));
            for (var r : db.fetch("""
                    SELECT k.id, k.name, p.name, (SELECT string_agg(u.name, ', ' ORDER BY h.position) FROM projects.task_person h JOIN platform.app_user u ON u.id = h.user_id WHERE h.parent_id = k.id), k.due_on FROM projects.task k JOIN projects.project p ON p.id = k.project_id
                     WHERE k.state <> 'DONE' AND k.archived_at IS NULL AND p.archived_at IS NULL AND p.state NOT IN ('DONE', 'CANCELLED') AND k.due_on < ?::date AND (?::uuid IS NULL OR p.id = ?::uuid) AND (?::uuid IS NULL OR EXISTS (SELECT 1 FROM projects.task_person h WHERE h.parent_id = k.id AND h.user_id = ?::uuid))
                     ORDER BY k.due_on, k.id LIMIT 5000""", today, a.link("project"), a.link("project"), a.link("person"), a.link("person"))) {
                sheet.row(0, "/r/" + Projects.TASK + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), ChronoUnit.DAYS.between(r.get(4, LocalDate.class), today));
            }
            return sheet.done();
        });
    }

    @Bean
    Report projectHours() {
        return new Report("projects.hours", "Time worked", "Hours that were entered, by person, project, task or month.", ProjectsTypes.REPORTS, List.of(FROM, TO, PROJECT, PERSON,
                Field.choice("by", "Add up by", "PERSON", "Person", "PROJECT", "Project", "TASK", "Task", "MONTH", "Month").startingWith("PERSON")), a -> {
            var by = a.text("by") == null ? "PERSON" : a.text("by");
            var name = switch (by) { case "PROJECT" -> "p.name"; case "TASK" -> "p.name || ': ' || coalesce(k.name, 'no task')"; case "MONTH" -> "to_char(t.date, 'YYYY-MM')"; default -> "u.name"; };
            var sheet = sheet(text(switch (by) { case "PROJECT" -> "Project"; case "TASK" -> "Task"; case "MONTH" -> "Month"; default -> "Person"; }), number("Hours"), number("Billable"), number("Not billable"), number("Approved"), number("Not approved yet"));
            BigDecimal[] total = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT " + name + ", sum(t.hours), coalesce(sum(t.hours) FILTER (WHERE NOT t.not_billable), 0), coalesce(sum(t.hours) FILTER (WHERE t.not_billable), 0), coalesce(sum(t.hours) FILTER (WHERE t.state = 'APPROVED'), 0), coalesce(sum(t.hours) FILTER (WHERE t.state <> 'APPROVED'), 0) " + """
                     FROM projects.time_entry t JOIN projects.project p ON p.id = t.project_id JOIN platform.app_user u ON u.id = t.user_id LEFT JOIN projects.task k ON k.id = t.task_id
                      WHERE t.archived_at IS NULL AND t.state <> 'CORRECTED' AND (t.state = 'APPROVED' OR t.corrects_id IS NULL) AND t.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR p.id = ?::uuid) AND (?::uuid IS NULL OR u.id = ?::uuid) GROUP BY 1 ORDER BY\s""" + (by.equals("MONTH") ? "1" : "2 DESC, 1"),
                    a.date("from"), a.date("to"), a.link("project"), a.link("project"), a.link("person"), a.link("person"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
                for (int i = 0; i < total.length; i++) total[i] = total[i].add(r.get(i + 1, BigDecimal.class));
            }
            return sheet.total("Total", total[0], total[1], total[2], total[3], total[4]).done();
        });
    }

    @Bean
    Report projectProfit() {
        return new Report("projects.profit", "Project profit", "What each project earned and cost since it started, and what finishing it may still cost. Open a project to see every hour, cost and invoice.", ProjectsTypes.MONEY, List.of(), a -> {
            var sheet = sheet(text("Project"), text("Client"), money("Invoiced"), money("Hours"), money("Other costs"), money("Profit"), number("Profit %"), number("Budget used %"), money("Cost to finish"));
            BigDecimal income = BigDecimal.ZERO, hours = income, costs = income, profit = income, noCost = income;
            for (var f : money.figures(null)) {
                sheet.row(0, "/reports/projects.profit_detail?project=" + f.project(), f.name(), f.client(), f.income(), f.hoursCost(), f.otherCosts(), f.profit(), f.margin(), f.budgetUsed(), f.toFinish());
                income = income.add(f.income());
                hours = hours.add(f.hoursCost());
                costs = costs.add(f.otherCosts());
                profit = profit.add(f.profit());
                noCost = noCost.add(f.noCostHours());
            }
            sheet.total("Total", null, income, hours, costs, profit, ProjectMoney.percent(profit, income), null, null);
            return (noCost.signum() > 0 ? sheet.problem(noCost(noCost)) : sheet).done();
        });
    }

    private String noCost(BigDecimal hours) { return companies.get().number(hours) + " approved hours have no cost per hour, so the profit looks too high. Correct them after you add a cost under Rates."; }

    /** Money before tax. Each line can be opened, and the sums are the ones the project page shows. */
    @Bean
    Report projectProfitDetail() {
        return new Report("projects.profit_detail", "Profit of one project", "Every invoice, hour and cost behind the profit, with the rate that was used.", ProjectsTypes.MONEY, List.of(PROJECT.asRequired()), a -> {
            if (a.link("project") == null) throw Problem.invalidField("project", "Choose a project.");
            var all = money.figures(a.link("project"));
            if (all.isEmpty()) throw Problem.notFound();
            var f = all.getFirst();
            int decimals = Company.decimals(companies.get().currencyCode());
            var sheet = sheet(text("What"), text("Who or number"), date("Date"), number("Hours"), money("Price per hour"), money("Cost per hour"), text("Rates used"), text("On invoice"), money("Amount"));
            sheet.heading("Invoiced");
            ledger(sheet, f, true);
            sheet.total("Invoiced", null, null, null, null, null, null, null, f.income());
            sheet.heading("Hours");
            for (var r : db.fetch("SELECT t.id, coalesce(k.name, t.note, 'No task'), u.name, t.date, t.hours, CASE WHEN NOT t.not_billable THEN t.rate END, t.cost_rate, t.rate_from, t.cost_from, (SELECT i.number FROM " + ProjectBilling.LIVE + " WHERE c.time_id = t.id LIMIT 1), -round(t.hours * coalesce(t.cost_rate, 0), ?), t.not_billable " + """
                     FROM projects.time_entry t JOIN platform.app_user u ON u.id = t.user_id LEFT JOIN projects.task k ON k.id = t.task_id WHERE t.project_id = ?::uuid AND t.state = 'APPROVED' AND t.archived_at IS NULL ORDER BY t.date, u.name, t.id""", decimals, f.project())) {
                String price = r.get(11, Boolean.class) ? "Not billable" : r.get(7, String.class), cost = r.get(8, String.class);
                sheet.row(0, "/r/" + Projects.TIME + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), price == null ? cost : cost == null || cost.equals(price) ? price : "Price: " + price + ". Cost: " + cost, r.get(9), r.get(10));
            }
            sheet.total("Hours", null, null, f.hours(), null, null, null, null, f.hoursCost().negate());
            sheet.heading("Bills and expenses");
            ledger(sheet, f, false);
            sheet.total("Bills and expenses", null, null, null, null, null, null, null, f.otherCosts().negate());
            sheet.total("Profit", null, null, null, null, null, null, null, f.profit());
            sheet.note(f.number() + " " + f.name() + ". Amounts are before tax. Costs have a minus sign." + (f.waitingHours().signum() == 0 ? "" : " " + companies.get().number(f.waitingHours()) + " hours are not approved yet and not counted."));
            return (f.noCostHours().signum() > 0 ? sheet.problem(noCost(f.noCostHours())) : sheet).done();
        });
    }

    private void ledger(Report.Sheet sheet, ProjectMoney.Figures f, boolean income) {
        for (var r : db.fetch("WITH ledger AS (" + ProjectMoney.LEDGER + " WHERE p.id = ?::uuid) SELECT source_type, source_id, entry_id, min(description), number, date, sum(amount) FROM ledger WHERE income = ? GROUP BY source_type, source_id, entry_id, number, date ORDER BY date, number", f.project(), income)) {
            var link = r.get(0) == null || r.get(1) == null ? "/r/accounting.entry/" + r.get(2) : "/r/" + r.get(0) + "/" + r.get(1);
            sheet.row(0, link, r.get(3), r.get(4), r.get(5), null, null, null, null, null, r.get(6));
        }
    }
}
