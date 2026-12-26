package com.modulyard.purchasing.internal;

import static java.math.BigDecimal.ZERO;

import com.modulyard.accounting.BudgetCheck;
import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.MoneySetAside;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** An order uses up its budget at once, long before the bill comes. */
@Component
class OrderBudgets implements MoneySetAside {

    private final DSLContext db;
    private final ObjectProvider<ItemAccounts> accounts;
    private final ObjectProvider<BudgetCheck> budgets;
    private final ItemLookup items;
    private final Company.Current companies;

    OrderBudgets(DSLContext db, ObjectProvider<ItemAccounts> accounts, ObjectProvider<BudgetCheck> budgets, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.accounts = accounts;
        this.budgets = budgets;
        this.items = items;
        this.companies = companies;
    }

    @Override
    public List<Cost> setAside() {
        var known = new HashMap<UUID, UUID>();
        return db.fetch("""
                SELECT l.item_id, o.cost_centre_id, coalesce(l.expected_on, o.expected_on, o.date), sum((l.amount - CASE WHEN o.tax_included THEN l.tax ELSE 0 END) * greatest(l.quantity - coalesce(l.billed, 0), 0) / l.quantity)
                  FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id WHERE o.state IN ('WAITING', 'ORDERED') AND o.archived_at IS NULL AND l.quantity > coalesce(l.billed, 0) GROUP BY 1, 2, 3""")
                .map(r -> new Cost(known.computeIfAbsent(r.get(0, UUID.class), this::account), r.get(1, UUID.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class)));
    }

    private UUID account(UUID item) {
        return accounts.getObject().purchase(item == null ? null : items.get(item));
    }

    /** What is not in the budget, in words, or null when all fits. */
    String missing(Rec order) {
        var costs = new ArrayList<Cost>();
        for (var line : order.lines("lines")) {
            var quantity = (BigDecimal) line.get("quantity");
            var billed = line.get("billed") instanceof BigDecimal b ? b : ZERO;
            var amount = ((BigDecimal) line.get("amount")).subtract(order.yes("taxIncluded") ? (BigDecimal) line.get("tax") : ZERO).multiply(quantity.subtract(billed).max(ZERO)).divide(quantity, MathContext.DECIMAL64);
            var day = line.get("expectedOn") instanceof LocalDate d ? d : order.date("expectedOn") == null ? order.date("date") : order.date("expectedOn");
            if (amount.signum() > 0) costs.add(new Cost(account((UUID) line.get("itemId")), order.link("costCentreId"), day, amount));
        }
        var found = budgets.getObject().missing(costs);
        return found.isEmpty() ? null : found.stream().map(s -> companies.get().money(s.missing()) + " more than " + s.budget() + " has for " + s.account()).collect(Collectors.joining(", "));
    }
}
