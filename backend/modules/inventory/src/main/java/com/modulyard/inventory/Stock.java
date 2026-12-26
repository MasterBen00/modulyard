package com.modulyard.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** How much there is. All amounts are in the item's own unit. Checks no permission. */
@Component
public class Stock {

    /**
     * @param available on hand, less what is promised and what is held
     * @param incoming expected on receipts and transfers; @param outgoing asked for on deliveries, promised or not
     */
    public record Level(BigDecimal onHand, BigDecimal reserved, BigDecimal available, BigDecimal incoming, BigDecimal outgoing) {}

    /** @param projected what there will be once everything expected and asked for has happened; @param amount how much to get */
    public record Suggestion(UUID item, String itemName, UUID warehouse, String warehouseName, UUID supplier, String supplierName, BigDecimal projected, BigDecimal atLeast, BigDecimal amount) {}

    private final DSLContext db;
    private final ObjectProvider<StockPlans> plans;

    Stock(DSLContext db, ObjectProvider<StockPlans> plans) {
        this.db = db;
        this.plans = plans;
    }

    /** Everything to buy because it will fall below its lowest amount. What we make ourselves is left out. */
    @Transactional(readOnly = true)
    public List<Suggestion> toReorder() {
        var found = new ArrayList<Suggestion>();
        for (var r : db.fetch("""
                SELECT r.item_id, i.name, r.warehouse_id, w.name, r.supplier_id, c.name, r.at_least, r.fill_to FROM inventory.reorder_rule r JOIN catalogue.item i ON i.id = r.item_id JOIN inventory.warehouse w ON w.id = r.warehouse_id
                  LEFT JOIN contacts.contact c ON c.id = r.supplier_id WHERE r.archived_at IS NULL AND i.archived_at IS NULL AND i.state <> 'DISCONTINUED' ORDER BY c.name NULLS LAST, i.name, w.name""")) {
            var item = r.get(0, UUID.class);
            if (plans.stream().anyMatch(p -> p.made(item))) continue;
            var level = level(item, r.get(2, UUID.class));
            var projected = level.available().add(level.reserved()).add(level.incoming()).subtract(level.outgoing());
            if (projected.compareTo(r.get(6, BigDecimal.class)) < 0) found.add(new Suggestion(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, String.class),
                    projected, r.get(6, BigDecimal.class), r.get(7, BigDecimal.class).subtract(projected)));
        }
        return found;
    }

    /** @param warehouse one warehouse, or null for all */
    @Transactional(readOnly = true)
    public Level level(UUID item, UUID warehouse) {
        var level = db.resultQuery("""
                SELECT s.quantity, s.reserved, s.quantity - s.reserved - s.held,
                       (SELECT coalesce(sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)), 0) FROM inventory.receipt_line l JOIN inventory.receipt r ON r.id = l.parent_id
                         WHERE r.state = 'WAITING' AND r.archived_at IS NULL AND l.item_id = i.item AND (i.warehouse IS NULL OR r.warehouse_id = i.warehouse))
                       + (SELECT coalesce(sum(t.quantity), 0) FROM inventory.stock t JOIN inventory.location p ON p.id = t.location_id WHERE t.item_id = i.item AND p.kind = 'TRANSIT' AND (i.warehouse IS NULL OR p.warehouse_id = i.warehouse)),
                       (SELECT coalesce(sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)), 0) FROM inventory.delivery_line l JOIN inventory.delivery d ON d.id = l.parent_id
                         WHERE d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL AND l.item_id = i.item AND (i.warehouse IS NULL OR d.warehouse_id = i.warehouse))
                  FROM (SELECT ?::uuid AS item, ?::uuid AS warehouse) i CROSS JOIN LATERAL
                       (SELECT coalesce(sum(s.quantity), 0) AS quantity, coalesce(sum(s.reserved), 0) AS reserved,
                               coalesce(sum(s.quantity) FILTER (WHERE EXISTS (SELECT 1 FROM inventory.lot b WHERE b.id = s.lot_id AND b.state <> 'FINE')), 0) AS held
                          FROM inventory.stock s JOIN inventory.location p ON p.id = s.location_id
                         WHERE s.item_id = i.item AND p.kind = 'STORAGE' AND (i.warehouse IS NULL OR p.warehouse_id = i.warehouse)) s
                """, item, warehouse).fetchSingle(r -> new Level(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class)));
        for (var p : plans) level = new Level(level.onHand(), level.reserved(), level.available(), level.incoming().add(p.incoming(item, warehouse)), level.outgoing().add(p.outgoing(item, warehouse)));
        return level;
    }
}
