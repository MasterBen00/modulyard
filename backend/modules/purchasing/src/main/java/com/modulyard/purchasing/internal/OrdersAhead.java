package com.modulyard.purchasing.internal;

import com.modulyard.platform.CashAhead;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What suppliers will be paid for orders that are not billed yet: after the expected day and the days they give. */
@Component("purchaseOrdersAhead")
class OrdersAhead implements CashAhead {

    private final DSLContext db;

    OrdersAhead(DSLContext db) { this.db = db; }

    @Override public String title() { return "Purchase orders to be billed"; }
    @Override public String permission() { return PurchasingTypes.REPORTS; }

    @Override
    public List<Expected> until(LocalDate today, LocalDate last) {
        return db.fetch("""
                SELECT day, -round(sum(amount), 2) FROM (
                    SELECT greatest(coalesce(l.expected_on, o.expected_on, o.date), ?::date) + coalesce(c.payment_days, (SELECT payment_days FROM accounting.settings), 0) AS day,
                           greatest(l.quantity - coalesce(l.returned, 0) - coalesce(l.billed, 0), 0) * (l.amount + CASE WHEN o.tax_included THEN 0 ELSE l.tax END) / l.quantity AS amount
                      FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id JOIN contacts.contact c ON c.id = o.contact_id
                     WHERE o.state = 'ORDERED' AND o.archived_at IS NULL AND l.quantity > 0) x
                 WHERE amount > 0 AND day <= ?::date GROUP BY day""", today, last).map(r -> new Expected(r.get(0, LocalDate.class), r.get(1, BigDecimal.class)));
    }
}
