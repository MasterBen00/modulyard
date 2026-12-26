package com.modulyard.projects.internal;

import com.modulyard.platform.Company;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What projects earn and cost. Invoices, bills and cash come from the ledger by the project's label; hours from the rate kept at approval. */
@Component
class ProjectMoney {

    /** The ledger lines of projects: income above zero, cost below. */
    static final String LEDGER = """
            SELECT p.id AS project_id, e.id AS entry_id, e.date, e.source_type, e.source_id, coalesce(e.source_number, e.number) AS number, coalesce(l.description, e.description) AS description,
                   a.kind IN ('INCOME', 'OTHER_INCOME') AS income, coalesce(l.credit, 0) - coalesce(l.debit, 0) AS amount
              FROM projects.project p JOIN accounting.entry_line l ON l.cost_centre_id = p.cost_centre_id JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED'
              JOIN accounting.account a ON a.id = l.account_id AND a.kind IN ('INCOME', 'OTHER_INCOME', 'COST_OF_SALES', 'EXPENSE')""";

    /**
     * @param hoursCost approved hours at their cost rate; @param otherCosts bills and expenses; @param noCostHours approved hours nobody gave a cost
     * @param toFinishHours planned hours not worked yet, or null when nothing was planned; @param toFinish the same in money, or null when no cost per hour is known
     */
    record Figures(UUID project, String name, String number, String client, String state, BigDecimal income, BigDecimal hoursCost, BigDecimal otherCosts, BigDecimal profit, BigDecimal margin,
            BigDecimal hours, BigDecimal waitingHours, BigDecimal noCostHours, BigDecimal budget, BigDecimal budgetUsed, BigDecimal budgetHours, BigDecimal toFinishHours, BigDecimal toFinish, BigDecimal expectedCost) {}

    private final DSLContext db;
    private final Company.Current companies;

    ProjectMoney(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    /** @param project only this one, or null for all */
    List<Figures> figures(UUID project) {
        int decimals = Company.decimals(companies.get().currencyCode());
        return db.resultQuery("WITH ledger AS (" + LEDGER + """
                 WHERE ?::uuid IS NULL OR p.id = ?::uuid),
                     money AS (SELECT project_id, coalesce(sum(amount) FILTER (WHERE income), 0) AS income, -coalesce(sum(amount) FILTER (WHERE NOT income), 0) AS costs FROM ledger GROUP BY 1),
                     entries AS (SELECT * FROM projects.time_entry WHERE archived_at IS NULL AND state <> 'CORRECTED' AND (state = 'APPROVED' OR corrects_id IS NULL) AND (?::uuid IS NULL OR project_id = ?::uuid)),
                     worked AS (SELECT project_id, coalesce(sum(hours) FILTER (WHERE state = 'APPROVED'), 0) AS hours, coalesce(sum(hours) FILTER (WHERE state <> 'APPROVED'), 0) AS waiting,
                                       coalesce(sum(round(hours * cost_rate, ?)) FILTER (WHERE state = 'APPROVED'), 0) AS cost, coalesce(sum(hours) FILTER (WHERE state = 'APPROVED' AND cost_rate IS NOT NULL), 0) AS costed FROM entries GROUP BY 1),
                     by_task AS (SELECT task_id, sum(hours) AS hours FROM entries WHERE task_id IS NOT NULL GROUP BY 1),
                     plan AS (SELECT k.project_id, count(k.planned_hours) AS planned, coalesce(sum(greatest(k.planned_hours - coalesce(b.hours, 0), 0)) FILTER (WHERE k.state <> 'DONE'), 0) AS left_hours
                                FROM projects.task k LEFT JOIN by_task b ON b.task_id = k.id WHERE k.archived_at IS NULL AND (?::uuid IS NULL OR k.project_id = ?::uuid) GROUP BY 1)
                SELECT p.id, p.name, p.number, c.name, p.state, coalesce(m.income, 0), coalesce(m.costs, 0), coalesce(w.hours, 0), coalesce(w.waiting, 0), coalesce(w.cost, 0), coalesce(w.costed, 0), p.budget, p.budget_hours, coalesce(n.planned, 0), coalesce(n.left_hours, 0),
                       (SELECT cost_rate FROM projects.settings)
                  FROM projects.project p LEFT JOIN contacts.contact c ON c.id = p.contact_id LEFT JOIN money m ON m.project_id = p.id LEFT JOIN worked w ON w.project_id = p.id LEFT JOIN plan n ON n.project_id = p.id
                 WHERE (?::uuid IS NULL AND p.archived_at IS NULL) OR p.id = ?::uuid ORDER BY p.name, p.id""", project, project, project, project, decimals, project, project, project, project).fetch(r -> {
            var income = r.get(5, BigDecimal.class);
            var other = r.get(6, BigDecimal.class);
            var hours = r.get(7, BigDecimal.class);
            var waiting = r.get(8, BigDecimal.class);
            var hoursCost = r.get(9, BigDecimal.class);
            var costed = r.get(10, BigDecimal.class);
            var budget = r.get(11, BigDecimal.class);
            var budgetHours = r.get(12, BigDecimal.class);
            var cost = hoursCost.add(other);
            var profit = income.subtract(cost);
            boolean over = List.of("DONE", "CANCELLED").contains(r.get(4, String.class));
            var left = over ? BigDecimal.ZERO : r.get(13, Integer.class) > 0 ? r.get(14, BigDecimal.class) : budgetHours == null ? null : budgetHours.subtract(hours).subtract(waiting).max(BigDecimal.ZERO);
            // What an hour cost so far says more than a company-wide guess.
            var each = costed.signum() > 0 ? hoursCost.divide(costed, 10, RoundingMode.HALF_UP) : r.get(15, BigDecimal.class);
            var toFinish = left == null || each == null && left.signum() > 0 ? null : left.signum() == 0 ? BigDecimal.ZERO : left.multiply(each).setScale(decimals, RoundingMode.HALF_UP);
            return new Figures(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), income, hoursCost, other, profit, percent(profit, income),
                    hours, waiting, hours.subtract(costed), budget, percent(cost, budget), budgetHours, left, toFinish, toFinish == null ? null : cost.add(toFinish));
        });
    }

    static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return whole == null || whole.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
    }
}
