package com.modulyard.purchasing.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.purchasing.Purchasing;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PurchasingInsights {

    private static final String SEE = Purchasing.ORDER + ".view";

    @Bean
    Insights buyingInsights(DSLContext db, Matching matching) {
        return new Insights("purchasing", List.of(Shipments.datesWatch(db),
                Watch.forQueue("purchasing.held_bills", "Bills held for a mismatch", Watch.Kind.UNPAID, "Open the bill to compare quantities and prices, record a missing receipt, or approve a difference.", Accounting.BILL, day -> matching.heldBills()),
                Watch.forQueue("purchasing.awaiting_credit", "Awaiting supplier credit", Watch.Kind.UNPAID, "Returned goods still need a posted credit. Open the purchase order and check its linked credit notes.", Purchasing.ORDER,
                        day -> Watch.scopedRows(db, Purchasing.ORDER, "o", """
                                SELECT o.number || ', ' || c.name, o.id FROM purchasing.purchase_order o JOIN contacts.contact c ON c.id = o.contact_id
                                 WHERE o.archived_at IS NULL AND EXISTS (SELECT 1 FROM purchasing.purchase_order_line l
                                     WHERE l.parent_id = o.id AND l.returned > 0 AND coalesce(l.billed, 0) > coalesce(l.received, 0) - l.returned)
                                """, "o.date, o.id")),
                Watch.forQueue("purchasing.unused_credit", "Supplier return credits to apply", Watch.Kind.UNPAID, "Open the credit note to apply the remaining balance to a supplier bill.", Accounting.BILL,
                        day -> Watch.scopedRows(db, Accounting.BILL, "b", """
                                SELECT b.number || ', ' || c.name || ' · ' || trim_scale(coalesce(i.foreign_balance, i.balance)) ||
                                       ' ' || coalesce(i.currency, (SELECT currency_code FROM platform.company WHERE id = platform.current_company())) || ' left to apply', b.id
                                  FROM accounting.bill b JOIN contacts.contact c ON c.id = b.contact_id
                                  JOIN accounting.open_item i ON i.source_id = b.id AND i.source_type = 'accounting.bill' AND i.side = 'SUPPLIER' AND NOT i.owed
                                 WHERE b.kind = 'CREDIT' AND b.state = 'OPEN' AND b.archived_at IS NULL AND coalesce(i.foreign_balance, i.balance) > 0
                                   AND EXISTS (SELECT 1 FROM accounting.order_link l WHERE l.document_id = b.id AND l.order_type = 'purchasing.order'
                                     AND l.way = 'CREDITED' AND l.state = 'DONE' AND EXISTS (SELECT 1 FROM accounting.order_link r
                                       WHERE r.order_id = l.order_id AND r.order_line_id = l.order_line_id AND r.way = 'BACK' AND r.state = 'DONE'))
                                """, "b.date, b.id")),
                new Watch("purchasing.papers", "Papers of suppliers that end soon", Watch.Kind.LATE, "They end within 30 days or have ended. Ask for a new one, check it and accept it.", Purchasing.SUPPLIER_PAPER + ".view", day -> Watch.rows(db, Purchasing.SUPPLIER_PAPER, """
                        SELECT c.name || ', ' || p.name || ', until ' || p.expires_on, p.id FROM purchasing.supplier_paper p JOIN contacts.contact c ON c.id = p.contact_id WHERE p.archived_at IS NULL AND p.state = 'ACCEPTED' AND p.expires_on <= ?::date + 30
                           AND NOT EXISTS (SELECT 1 FROM purchasing.supplier_paper n WHERE n.contact_id = p.contact_id AND n.kind = p.kind AND n.id <> p.id AND n.archived_at IS NULL AND n.state = 'ACCEPTED' AND (n.expires_on IS NULL OR n.expires_on > p.expires_on)) ORDER BY p.expires_on, p.id""", day)),
                new Watch("purchasing.late", "Suppliers who are late", Watch.Kind.LATE, "The goods should be here by now. Ask the supplier for a new day.", SEE, day -> Watch.rows(db, Purchasing.ORDER, """
                        SELECT o.number || ', ' || c.name || ': ' || (?::date - o.expected_on) || CASE WHEN ?::date - o.expected_on = 1 THEN ' day' ELSE ' days' END || ' late', o.id FROM purchasing.purchase_order o JOIN contacts.contact c ON c.id = o.contact_id
                         WHERE o.state = 'ORDERED' AND o.archived_at IS NULL AND o.expected_on < ?::date AND EXISTS (SELECT 1 FROM purchasing.purchase_order_line l WHERE l.parent_id = o.id AND l.quantity > coalesce(l.received, 0)) ORDER BY o.expected_on, o.id""", day, day, day)),
                new Watch("purchasing.agreement_ends", "Purchase agreements that end soon", Watch.Kind.UNUSUAL, "They end within 30 days. Order what is left, or talk about a new one.", Purchasing.AGREEMENT + ".view", day -> Watch.rows(db, Purchasing.AGREEMENT,
                        "SELECT a.name || ', ' || c.name || ': until ' || a.ends_on, a.id FROM purchasing.agreement a JOIN contacts.contact c ON c.id = a.contact_id WHERE a.state = 'ACTIVE' AND a.archived_at IS NULL AND a.ends_on < ?::date + 30 ORDER BY a.ends_on, a.id", day)),
                new Watch("purchasing.not_confirmed", "Orders the supplier has not confirmed", Watch.Kind.UNUSUAL, "It is more than 3 days old. Ask whether they have it.", SEE, day -> Watch.rows(db, Purchasing.ORDER, """
                        SELECT o.number || ', ' || c.name, o.id FROM purchasing.purchase_order o JOIN contacts.contact c ON c.id = o.contact_id WHERE o.state = 'ORDERED' AND o.archived_at IS NULL AND o.confirmed_on IS NULL AND o.date < ?::date - 3
                           AND NOT EXISTS (SELECT 1 FROM purchasing.purchase_order_line l WHERE l.parent_id = o.id AND l.received > 0) ORDER BY o.date, o.id""", day)),
                new Watch("purchasing.split", "Orders that may have been split", Watch.Kind.UNUSUAL, "One person placed several orders with one supplier within a week. Each needs no approval, but together they would.", SEE, day -> Watch.rows(db, Purchasing.ORDER, """
                        SELECT c.name || ': ' || x.n || ' orders, together ' || x.total || '. Approval is needed above ' || x.above, x.id FROM (
                            SELECT DISTINCT ON (o.contact_id) o.id, o.contact_id, r.above_amount AS above, w.n, w.total FROM purchasing.purchase_order o JOIN platform.approval_rule r ON r.applies_to = 'purchasing.order' AND r.archived_at IS NULL AND r.above_amount > 0 AND o.total <= r.above_amount
                             CROSS JOIN LATERAL (SELECT count(*) AS n, sum(p.total) AS total FROM purchasing.purchase_order p WHERE p.contact_id = o.contact_id AND p.created_by = o.created_by AND p.state IN ('ORDERED', 'DONE') AND p.archived_at IS NULL AND p.total <= r.above_amount AND p.date BETWEEN o.date - 6 AND o.date) w
                             WHERE o.state IN ('ORDERED', 'DONE') AND o.archived_at IS NULL AND o.date > ?::date - 30 AND w.n > 1 AND w.total > r.above_amount ORDER BY o.contact_id, o.date DESC, o.id DESC) x JOIN contacts.contact c ON c.id = x.contact_id ORDER BY c.name""", day)),
                new Watch("purchasing.price_jump", "Prices that went up a lot", Watch.Kind.UNUSUAL, "The last order pays at least a fifth more than the order before it. Ask the supplier why, or compare with others.", SEE, day -> Watch.rows(db, Purchasing.ORDER, """
                        WITH bought AS (SELECT o.id, o.number, o.date, l.item_id, l.unit_id, (l.amount - CASE WHEN o.tax_included THEN l.tax ELSE 0 END) / l.quantity AS each FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id
                                         WHERE o.state IN ('ORDERED', 'DONE') AND o.archived_at IS NULL AND l.item_id IS NOT NULL),
                             beside AS (SELECT b.*, lag(each) OVER w AS before, row_number() OVER (PARTITION BY item_id, unit_id ORDER BY date DESC, id DESC) AS last FROM bought b WINDOW w AS (PARTITION BY item_id, unit_id ORDER BY date, id))
                        SELECT i.name || ' in ' || b.number || ': ' || round((b.each / b.before - 1) * 100) || '% more', b.id FROM beside b JOIN catalogue.item i ON i.id = b.item_id
                         WHERE b.last = 1 AND b.date > ?::date - 30 AND b.before > 0 AND b.each >= b.before * 1.2 ORDER BY b.each / b.before DESC, b.id""", day)),
                new Watch("purchasing.new_supplier", "First orders to a supplier the buyer added", Watch.Kind.UNUSUAL, "The same person added the supplier and ordered from them, and nobody approved it. Check that the supplier is real.", SEE, day -> Watch.rows(db, Purchasing.ORDER, """
                        SELECT o.number || ', ' || c.name, o.id FROM purchasing.purchase_order o JOIN contacts.contact c ON c.id = o.contact_id WHERE o.state IN ('ORDERED', 'DONE') AND o.archived_at IS NULL AND o.date > ?::date - 30 AND c.created_by = o.created_by AND o.date - c.created_at::date BETWEEN 0 AND 7
                           AND NOT EXISTS (SELECT 1 FROM platform.approval a WHERE a.record_type = 'purchasing.order' AND a.record_id = o.id AND a.state = 'APPROVED') AND (SELECT count(*) FROM platform.membership m WHERE m.active) > 1
                           AND NOT EXISTS (SELECT 1 FROM purchasing.purchase_order p WHERE p.contact_id = o.contact_id AND p.id < o.id AND p.state IN ('ORDERED', 'DONE')) ORDER BY o.date, o.id""", day)),
                new Watch("purchasing.billed_early", "Billed but not received", Watch.Kind.CHECK, "A bill was posted for more than what came. Check it before you pay.", SEE, day -> Watch.rows(db, Purchasing.ORDER, """
                        SELECT o.number || ', ' || c.name, o.id FROM purchasing.purchase_order o JOIN contacts.contact c ON c.id = o.contact_id WHERE o.state IN ('ORDERED', 'DONE') AND o.archived_at IS NULL
                           AND EXISTS (SELECT 1 FROM purchasing.purchase_order_line l WHERE l.parent_id = o.id AND coalesce(l.billed, 0) > coalesce(l.received, 0)) ORDER BY o.date, o.id"""))),
                List.of(
                        new Figure("purchasing.spend", "Spend", "Posted bills with a date in these days, before tax and less supplier credits.", PurchasingTypes.REPORTS, Kind.MONEY, Better.NEITHER, false, "/reports/purchasing.spend?from={from}&to={to}", between(db, """
                                SELECT sum((l.amount - CASE WHEN b.tax_included THEN l.tax ELSE 0 END) * CASE WHEN b.kind = 'CREDIT' THEN -1 ELSE 1 END) FROM accounting.bill b JOIN accounting.bill_line l ON l.parent_id = b.id
                                 WHERE b.state <> 'DRAFT' AND b.archived_at IS NULL AND b.date BETWEEN ?::date AND ?::date""")),
                        new Figure("purchasing.ordered", "Ordered", "Placed orders with a date in these days, before tax.", PurchasingTypes.REPORTS, Kind.MONEY, Better.NEITHER, false, null, between(db, """
                                SELECT sum(net) FROM purchasing.purchase_order WHERE state IN ('ORDERED', 'DONE') AND archived_at IS NULL AND date BETWEEN ?::date AND ?::date"""))),
                List.of(
                        new Undo(Purchasing.REQUEST, r -> Step.by("cancel", "The request is cancelled.")),
                        new Undo(Purchasing.QUOTE_REQUEST, r -> Step.by("cancel", "The question to suppliers is cancelled. Mails that were sent stay sent.")),
                        new Undo(Purchasing.ORDER, r -> r.is("state", "DONE") ? Step.never("Everything came in. Send the goods back from the order instead.") : Step.by("cancel", "The order is cancelled. It is not possible once something came in or was billed. Tell the supplier too.", "Goods that were expected"))),
                new Dashboard("Purchasing", List.of(number("purchasing.spend"), number("purchasing.ordered"), trend("purchasing.spend", "BAR"), report("purchasing.spend", "BAR", Map.of("by", "SUPPLIER")), report("purchasing.open_orders", "TABLE", Map.of()), report("purchasing.price_changes", "TABLE", Map.of()))));
    }
}
