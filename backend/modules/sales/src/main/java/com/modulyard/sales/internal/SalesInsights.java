package com.modulyard.sales.internal;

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
import com.modulyard.sales.Sales;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SalesInsights {

    private static final String SEE = Sales.ORDER + ".view";

    /** For the CRM: what may make a customer leave. */
    @Bean
    static com.modulyard.contacts.CustomerSign noNewOrders(org.jooq.DSLContext db) {
        return new com.modulyard.contacts.CustomerSign("sales.order.view", (today, contact) -> db.resultQuery("""
                SELECT contact_id, 20, 'No order for ' || (?::date - max(date)) || ' days' FROM sales.sales_order
                 WHERE state IN ('CONFIRMED', 'DONE') AND archived_at IS NULL AND (?::uuid IS NULL OR contact_id = ?::uuid) GROUP BY contact_id HAVING count(*) > 1 AND max(date) < ?::date - 90""", today, contact, contact, today).fetch(r -> new com.modulyard.contacts.CustomerSign.Found(r.get(0, java.util.UUID.class), r.get(1, Integer.class), r.get(2, String.class))));
    }

    @Bean
    Insights sellingInsights(DSLContext db) {
        return new Insights("sales", List.of(
                Watch.forRecords("sales.late", "Orders that are late", Watch.Kind.LATE, "The promised day has passed and not everything is delivered. Deliver it, or tell the customer a new day.", Sales.ORDER, day -> Watch.scopedRows(db, Sales.ORDER, "o", """
                        SELECT o.number || ', ' || c.name || ': ' || (?::date - o.promised_on) || CASE WHEN ?::date - o.promised_on = 1 THEN ' day' ELSE ' days' END || ' late', o.id FROM sales.sales_order o JOIN contacts.contact c ON c.id = o.contact_id
                         WHERE o.state = 'CONFIRMED' AND o.archived_at IS NULL AND o.promised_on < ?::date AND EXISTS (SELECT 1 FROM sales.sales_order_line l WHERE l.parent_id = o.id AND l.quantity > coalesce(l.delivered, 0))""", "o.promised_on, o.id", day, day, day)),
                Watch.forRecords("sales.contract_ends", "Customer contracts that end soon", Watch.Kind.UNUSUAL, "They end within 30 days. Talk with the customer about a new one.", Sales.CONTRACT, day -> Watch.scopedRows(db, Sales.CONTRACT, "a",
                        "SELECT a.name || ', ' || c.name || ': until ' || a.ends_on, a.id FROM sales.contract a JOIN contacts.contact c ON c.id = a.contact_id WHERE a.state = 'ACTIVE' AND a.archived_at IS NULL AND a.ends_on < ?::date + 30", "a.ends_on, a.id", day)),
                Watch.forRecords("sales.contract_obligations", "Overdue contract obligations", Watch.Kind.LATE, "Add evidence when the promised work is complete.", ContractObligations.OBLIGATION, day -> Watch.scopedRows(db, ContractObligations.OBLIGATION, "o",
                        "SELECT o.name || ': due ' || o.due_on, o.id FROM sales.contract_obligation o WHERE o.archived_at IS NULL AND o.completed_at IS NULL AND o.due_on < ?::date", "o.due_on, o.id", day)),
                new Watch("sales.quotes_ending", "Quotes that end soon", Watch.Kind.LATE, "The customer has not answered and the price ends within 3 days. Call them.", Sales.QUOTE + ".view", day -> Watch.rows(db, Sales.QUOTE, """
                        SELECT q.number || ', ' || c.name || ': ' || q.total, q.id FROM sales.quote q JOIN contacts.contact c ON c.id = q.contact_id WHERE q.state = 'READY' AND q.archived_at IS NULL AND q.valid_until BETWEEN ?::date AND ?::date + 3 ORDER BY q.valid_until, q.total DESC""", day, day)),
                Watch.forRecords("sales.held", "Orders on hold", Watch.Kind.UNUSUAL, "The customer would owe more than their limit. Ask for a payment, or let someone allow it.", Sales.ORDER, day -> Watch.scopedRows(db, Sales.ORDER, "o", """
                        SELECT o.number || ', ' || c.name, o.id FROM sales.sales_order o JOIN contacts.contact c ON c.id = o.contact_id WHERE o.state = 'HELD' AND o.archived_at IS NULL""", "o.date, o.id")),
                Watch.forRecords("sales.not_billed", "Delivered but not billed", Watch.Kind.UNPAID, "The customer has the goods and no invoice for all of it. Open the order and start an invoice.", Sales.ORDER, day -> Watch.scopedRows(db, Sales.ORDER, "o", """
                        SELECT o.number || ', ' || c.name, o.id FROM sales.sales_order o JOIN contacts.contact c ON c.id = o.contact_id
                         WHERE o.state IN ('CONFIRMED', 'DONE') AND o.archived_at IS NULL AND o.billing = 'DELIVERY' AND EXISTS (SELECT 1 FROM sales.sales_order_line l WHERE l.parent_id = o.id AND l.price > 0 AND coalesce(l.delivered, 0) - coalesce(l.returned, 0) > coalesce(l.billed, 0))""", "o.date, o.id")),
                new Watch("sales.below_cost", "Sold for less than it costs", Watch.Kind.CHECK, "The price on an order of the last 30 days is below what the item costs. Check the price and the cost.", SalesTypes.MARGIN, day -> Watch.rows(db, Sales.ORDER, """
                        SELECT o.number || ', ' || i.name, o.id FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id JOIN catalogue.item i ON i.id = l.item_id
                         WHERE o.state IN ('CONFIRMED', 'DONE') AND o.archived_at IS NULL AND o.date > ?::date - 30 AND l.quantity > 0 AND l.amount > 0 AND (l.amount - CASE WHEN o.tax_included THEN l.tax ELSE 0 END) / l.quantity
                               < i.cost * coalesce((SELECT q.quantity FROM catalogue.item_pack q WHERE q.parent_id = l.item_id AND q.unit_id = l.unit_id), 1) ORDER BY o.date DESC, o.id""", day))),
                List.of(
                        new Figure("sales.sold", "Sales", "What confirmed orders of these days are worth, before tax and less what came back.", SalesTypes.REPORTS, Kind.MONEY, Better.MORE, false, "/reports/sales.sales?from={from}&to={to}", between(db, SalesReports.SOLD + "SELECT sum(net) FROM sold")),
                        new Figure("sales.orders", "Orders", "Confirmed orders with a date in these days.", SalesTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/sales.sales?from={from}&to={to}", between(db, SalesReports.SOLD + "SELECT count(DISTINCT id) FROM sold")),
                        new Figure("sales.margin", "Margin", "Sales less the cost of the goods. An item without a cost counts as all margin.", SalesTypes.MARGIN, Kind.MONEY, Better.MORE, false, "/reports/sales.margin?from={from}&to={to}", between(db, SalesReports.SOLD + "SELECT sum(net) - sum(coalesce(cost, 0)) FROM sold")),
                        new Figure("sales.won", "Quotes won %", "Of the quotes made in these days that have an answer or have ended, how many were accepted.", SalesTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/sales.conversion?from={from}&to={to}", between(db, """
                                SELECT round(100.0 * count(*) FILTER (WHERE state = 'ACCEPTED') / nullif(count(*), 0), 1) FROM sales.quote WHERE archived_at IS NULL AND state IN ('ACCEPTED', 'DECLINED', 'EXPIRED') AND date BETWEEN ?::date AND ?::date""")).asAverage()),
                List.of(
                        new Undo(Sales.QUOTE, r -> r.is("state", "ACCEPTED") ? Step.never("It became an order. Cancel the order instead.") : Step.by("cancel", "The quote is cancelled and its number is kept.")),
                        new Undo(Sales.ORDER, r -> r.is("state", "DONE") ? Step.never("Everything was delivered. Start a return from the order instead.") : Step.by("cancel", "The order is cancelled. It is not possible once something was delivered or billed.", "Goods kept for this order are free again")),
                        new Undo(Sales.RETURN, r -> r.is("state", "DONE") ? Step.never("The goods are back in stock. Sell them again with a new order.") : Step.by("cancel", "The return is cancelled."))),
                new Dashboard("Sales", List.of(number("sales.sold"), number("sales.orders"), number("sales.margin"), number("sales.won"), trend("sales.sold", "BAR"), report("sales.sales", "BAR", Map.of("by", "CUSTOMER")),
                        report("sales.sales", "BAR", Map.of("by", "ITEM")), report("sales.open_orders", "TABLE", Map.of()))));
    }
}
