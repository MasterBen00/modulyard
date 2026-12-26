package com.modulyard.accounting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Is there still money in the budgets for a new cost? What is in the books and what others already ordered is taken off first. */
@Component
public class BudgetCheck {

    /** @param missing how much is not in the budget */
    public record Short(String budget, String account, BigDecimal missing) {}

    private final DSLContext db;
    private final ObjectProvider<MoneySetAside> aside;

    BudgetCheck(DSLContext db, ObjectProvider<MoneySetAside> aside) {
        this.db = db;
        this.aside = aside;
    }

    /** Until the transaction ends nobody else can use the same money. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Short> missing(List<MoneySetAside.Cost> costs) {
        if (costs.isEmpty()) return List.of();
        var budgets = db.fetch("SELECT id, name, starts_on, ends_on, cost_centre_id FROM accounting.budget WHERE archived_at IS NULL AND ends_on >= ?::date AND starts_on <= ?::date ORDER BY id FOR UPDATE",
                costs.stream().map(MoneySetAside.Cost::day).min(LocalDate::compareTo).orElseThrow(), costs.stream().map(MoneySetAside.Cost::day).max(LocalDate::compareTo).orElseThrow());
        if (budgets.isEmpty()) return List.of();
        var promised = promised();
        var found = new ArrayList<Short>();
        for (var b : budgets) for (var line : db.fetch("""
                SELECT a.id, a.name, l.amount - coalesce((SELECT sum(coalesce(x.debit, 0) - coalesce(x.credit, 0)) FROM accounting.entry_line x JOIN accounting.entry e ON e.id = x.parent_id
                         WHERE x.account_id = a.id AND e.state = 'POSTED' AND e.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR x.cost_centre_id = ?::uuid)), 0)
                  FROM accounting.budget_line l JOIN accounting.account a ON a.id = l.account_id WHERE l.parent_id = ?::uuid AND a.kind IN ('COST_OF_SALES', 'EXPENSE') ORDER BY l.position""", b.get(2), b.get(3), b.get(4), b.get(4), b.get(0))) {
            var wanted = sum(costs, line.get(0, UUID.class), b.get(4, UUID.class), b.get(2, LocalDate.class), b.get(3, LocalDate.class));
            if (wanted.signum() <= 0) continue;
            var missing = wanted.add(sum(promised, line.get(0, UUID.class), b.get(4, UUID.class), b.get(2, LocalDate.class), b.get(3, LocalDate.class))).subtract(line.get(2, BigDecimal.class));
            if (missing.signum() > 0) found.add(new Short(b.get(1, String.class), line.get(1, String.class), missing));
        }
        return found;
    }

    public List<MoneySetAside.Cost> promised() {
        return aside.orderedStream().flatMap(a -> a.setAside().stream()).toList();
    }

    public static BigDecimal sum(List<MoneySetAside.Cost> costs, UUID account, UUID costCentre, LocalDate from, LocalDate to) {
        return costs.stream().filter(c -> c.account().equals(account) && (costCentre == null || costCentre.equals(c.costCentre())) && !c.day().isBefore(from) && !c.day().isAfter(to)).map(MoneySetAside.Cost::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
