package com.modulyard.sales.internal;

import com.modulyard.platform.CashAhead;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What customers will pay for orders that are not billed yet: after the promised day and the days they get to pay. */
@Component
class OrdersAhead implements CashAhead {

    private final DSLContext db;

    OrdersAhead(DSLContext db) { this.db = db; }

    @Override public String title() { return "Sales orders to bill"; }
    @Override public String permission() { return SalesTypes.REPORTS; }

    @Override
    public List<Expected> until(LocalDate today, LocalDate last) {
        return db.fetch("""
                SELECT day, round(sum(amount), 2) FROM (
                    SELECT greatest(coalesce(o.promised_on, o.date), ?::date) + coalesce(c.payment_days, (SELECT payment_days FROM accounting.settings), 0) AS day,
                           greatest(l.quantity - coalesce(l.returned, 0) - coalesce(l.billed, 0), 0) * (l.amount + CASE WHEN o.tax_included THEN 0 ELSE l.tax END) / l.quantity AS amount
                      FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id JOIN contacts.contact c ON c.id = o.contact_id
                     WHERE o.state = 'CONFIRMED' AND o.archived_at IS NULL AND l.quantity > 0) x
                 WHERE amount > 0 AND day <= ?::date GROUP BY day""", today, last).map(r -> new Expected(r.get(0, LocalDate.class), r.get(1, BigDecimal.class)));
    }
}
