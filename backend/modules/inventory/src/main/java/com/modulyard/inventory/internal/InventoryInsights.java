package com.modulyard.inventory.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.platform.insight.Figure.on;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.inventory.Inventory;
import com.modulyard.inventory.Stock;
import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.insight.Watch.Finding;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class InventoryInsights {

    @Bean
    Insights stockInsights(DSLContext db, Stock stock) {
        return new Insights("inventory", List.of(
                new Watch("inventory.low", "Items to buy", Watch.Kind.LOW, "They will fall below their lowest amount, also counting what is on the way.", InventoryTypes.SEE, day -> stock.toReorder().stream().limit(Watch.MOST)
                        .map(s -> new Finding(s.itemName() + " in " + s.warehouseName() + ": get " + s.amount().stripTrailingZeros().toPlainString(), "/r/" + Catalogue.ITEM + "/" + s.item())).toList()),
                new Watch("inventory.expiring", "Stock that expires soon", Watch.Kind.LOW, "It expires within 30 days, or has expired. Sell it first, or write it off.", InventoryTypes.SEE, day -> Watch.rows(db, Inventory.LOT, """
                        SELECT i.name || ', ' || l.number || ': ' || CASE WHEN l.expires_on < ?::date THEN 'expired' ELSE (l.expires_on - ?::date) || ' days left' END, l.id FROM inventory.lot l JOIN catalogue.item i ON i.id = l.item_id
                         WHERE l.expires_on <= ?::date + 30 AND EXISTS (SELECT 1 FROM inventory.stock s WHERE s.lot_id = l.id AND s.quantity > 0) ORDER BY l.expires_on, i.name""", day, day, day)),
                new Watch("inventory.held", "Batches that are held", Watch.Kind.CHECK, "They stay in stock and cannot be sent. Set them to fine, or write them off.", InventoryTypes.SEE, day -> Watch.rows(db, Inventory.LOT, """
                        SELECT i.name || ', ' || l.number || ': ' || l.hold_reason, l.id FROM inventory.lot l JOIN catalogue.item i ON i.id = l.item_id
                         WHERE l.state <> 'FINE' AND EXISTS (SELECT 1 FROM inventory.stock s WHERE s.lot_id = l.id AND s.quantity > 0) ORDER BY i.name, l.number""")),
                new Watch("inventory.late", "Deliveries that are late", Watch.Kind.LATE, "The day has passed and the goods are still here.", Inventory.DELIVERY + ".view", day -> Watch.rows(db, Inventory.DELIVERY, """
                        SELECT d.number || ', ' || c.name, d.id FROM inventory.delivery d JOIN contacts.contact c ON c.id = d.contact_id WHERE d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL AND coalesce(d.expected_on, d.date) < ?::date ORDER BY coalesce(d.expected_on, d.date), d.id""", day)),
                Watch.forRecords("inventory.short_picks", "Short picks", Watch.Kind.LOW, "The warehouse picked fewer items than the delivery calls for. Open it to complete the pick or ship what was picked.", Inventory.DELIVERY, day -> Watch.scopedRows(db, Inventory.DELIVERY, "d", """
                        SELECT coalesce(nullif(d.number, 'Draft'), d.order_number, 'Draft delivery') || ', ' || c.name || coalesce(' · ' || w.name, ''), d.id
                          FROM inventory.delivery d JOIN contacts.contact c ON c.id = d.contact_id LEFT JOIN inventory.warehouse w ON w.id = d.warehouse_id
                         WHERE d.kind = 'CUSTOMER' AND d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL
                           AND EXISTS (SELECT 1 FROM inventory.delivery_line l WHERE l.parent_id = d.id AND l.picked < l.quantity)
                         """, "coalesce(d.expected_on, d.date), d.id")),
                new Watch("inventory.below_zero", "Stock below zero", Watch.Kind.CHECK, "More went out than came in, so a receipt is missing. Add it, or count the item.", InventoryTypes.SEE, day -> Watch.rows(db, Catalogue.ITEM, """
                        SELECT i.name || ': ' || trim_scale(sum(s.quantity)), i.id FROM inventory.stock s JOIN catalogue.item i ON i.id = s.item_id WHERE s.quantity < 0 GROUP BY i.id ORDER BY i.name""")),
                new Watch("inventory.no_cost", "Stock without a value", Watch.Kind.CHECK, "These items are in stock at a cost of nothing, so profit looks too high. Correct the cost with a stock adjustment, or on the receipt.", InventoryTypes.REPORTS, day -> Watch.rows(db, Catalogue.ITEM, """
                        SELECT i.name, i.id FROM inventory.item_value v JOIN catalogue.item i ON i.id = v.item_id WHERE v.quantity > 0 AND v.value = 0 ORDER BY i.name""")),
                new Watch("inventory.books", "The stock value differs from the books", Watch.Kind.CHECK, "Someone made an entry by hand on the stock account. Reverse it and correct the stock instead.", InventoryTypes.REPORTS, day -> db.fetch("""
                        SELECT b.booked, v.value FROM (SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) AS booked FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id WHERE e.state = 'POSTED' AND a.role = 'STOCK') b,
                               (SELECT coalesce(sum(value), 0) AS value FROM inventory.item_value) v WHERE b.booked <> v.value""").map(r -> new Finding("Books: " + r.get(0) + ", stock: " + r.get(1), "/reports/inventory.value")))),
                List.of(
                        new Figure("inventory.value", "Stock value", "What our own stock was worth on that day. Goods that belong to others are left out.", InventoryTypes.REPORTS, Kind.MONEY, Better.NEITHER, true, "/reports/inventory.value?on={to}", on(db, "SELECT sum(value) FROM inventory.move WHERE owner_contact_id IS NULL AND date <= ?::date")),
                        new Figure("inventory.losses", "Stock losses", "The value of what was damaged, lost, used or missing in a count, less what was found.", InventoryTypes.REPORTS, Kind.MONEY, Better.LESS, false, "/reports/inventory.losses?from={from}&to={to}", between(db,
                                "SELECT -sum(value) FROM inventory.move WHERE source_type IN ('" + Inventory.ADJUSTMENT + "', '" + Inventory.COUNT + "') AND date BETWEEN ?::date AND ?::date")),
                        new Figure("inventory.delivered", "Deliveries", "Deliveries to customers that left in these days.", InventoryTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, null, between(db, """
                                SELECT count(DISTINCT m.source_id) FROM inventory.move m JOIN inventory.delivery d ON d.id = m.source_id AND d.kind = 'CUSTOMER' WHERE m.date BETWEEN ?::date AND ?::date"""))),
                List.of(
                        new Undo(Inventory.RECEIPT, r -> r.is("state", "DONE") ? Step.never("The goods are in stock. Send them back to the supplier, or correct the amount with a stock adjustment.") : Step.by("cancel", "The receipt is cancelled. Nothing came in yet.")),
                        new Undo(Inventory.DELIVERY, r -> r.is("state", "DONE") ? Step.never("The goods have left. When they come back, start a return.") : Step.by("cancel", "The delivery is cancelled. Nothing left yet.", "Goods kept for it are free again")),
                        new Undo(Inventory.TRANSFER, r -> r.is("state", "DONE") ? Step.never("The goods arrived. Make a transfer the other way.") : Step.by("cancel", "The transfer is cancelled.")),
                        new Undo(Inventory.ADJUSTMENT, r -> r.is("state", "DONE") ? Step.never("Make a second adjustment with the reason \"Found\" to put the goods back.") : null),
                        new Undo(Inventory.COUNT, r -> r.is("state", "DONE") ? Step.never("The stock was already corrected. Count again to correct it once more.") : Step.by("cancel", "The count is cancelled. The stock stays as it is."))),
                new Dashboard("Stock", List.of(number("inventory.value"), number("inventory.delivered"), number("inventory.losses"), trend("inventory.value", "LINE"), report("inventory.reorder", "TABLE", Map.of()), report("inventory.ageing", "TABLE", Map.of()), report("inventory.slow", "TABLE", Map.of()))));
    }
}
