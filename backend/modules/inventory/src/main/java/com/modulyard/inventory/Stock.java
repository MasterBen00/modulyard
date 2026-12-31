package com.modulyard.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
        var rules = db.fetch("""
                SELECT r.item_id, i.name, r.warehouse_id, w.name, r.supplier_id, c.name, r.at_least, r.fill_to FROM inventory.reorder_rule r JOIN catalogue.item i ON i.id = r.item_id JOIN inventory.warehouse w ON w.id = r.warehouse_id
                  LEFT JOIN contacts.contact c ON c.id = r.supplier_id WHERE r.archived_at IS NULL AND i.archived_at IS NULL AND i.state <> 'DISCONTINUED' ORDER BY c.name NULLS LAST, i.name, w.name""");
        var levels = levelsByWarehouse(rules.intoGroups(r -> r.get(2, UUID.class), r -> r.get(0, UUID.class)));
        for (var r : rules) {
            var item = r.get(0, UUID.class);
            if (plans.stream().anyMatch(p -> p.made(item))) continue;
            var level = levels.get(r.get(2, UUID.class)).get(item);
            var projected = level.available().add(level.reserved()).add(level.incoming()).subtract(level.outgoing());
            if (projected.compareTo(r.get(6, BigDecimal.class)) < 0) found.add(new Suggestion(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, String.class),
                    projected, r.get(6, BigDecimal.class), r.get(7, BigDecimal.class).subtract(projected)));
        }
        return found;
    }

    /** @param warehouse one warehouse, or null for all */
    @Transactional(readOnly = true)
    public Level level(UUID item, UUID warehouse) {
        return levels(List.of(item), warehouse).get(item);
    }

    /** The same for many items at once, which is much faster than one after the other. Every item is in the answer. */
    @Transactional(readOnly = true)
    public Map<UUID, Level> levels(Collection<UUID> items, UUID warehouse) {
        var all = new HashMap<UUID, Level>();
        if (items.isEmpty()) return all;
        db.fetch("""
                WITH want AS MATERIALIZED (SELECT DISTINCT unnest(?::uuid[]) AS item), place AS (SELECT ?::uuid AS id),
                here AS (
                    SELECT s.item_id, coalesce(sum(s.quantity) FILTER (WHERE p.kind = 'STORAGE'), 0) AS quantity, coalesce(sum(s.reserved) FILTER (WHERE p.kind = 'STORAGE'), 0) AS reserved,
                           coalesce(sum(s.quantity) FILTER (WHERE p.kind = 'STORAGE' AND EXISTS (SELECT 1 FROM inventory.lot b WHERE b.id = s.lot_id AND b.state <> 'FINE')), 0) AS held,
                           coalesce(sum(s.quantity) FILTER (WHERE p.kind = 'TRANSIT'), 0) AS moving
                      FROM want JOIN inventory.stock s ON s.item_id = want.item JOIN inventory.location p ON p.id = s.location_id CROSS JOIN place
                     WHERE p.kind IN ('STORAGE', 'TRANSIT') AND (place.id IS NULL OR p.warehouse_id = place.id) GROUP BY s.item_id),
                coming AS (
                    SELECT l.item_id, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)) AS quantity FROM want JOIN inventory.receipt_line l ON l.item_id = want.item JOIN inventory.receipt r ON r.id = l.parent_id CROSS JOIN place
                     WHERE r.state = 'WAITING' AND r.archived_at IS NULL AND (place.id IS NULL OR r.warehouse_id = place.id) GROUP BY l.item_id),
                asked AS (
                    SELECT l.item_id, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)) AS quantity FROM want JOIN inventory.delivery_line l ON l.item_id = want.item JOIN inventory.delivery d ON d.id = l.parent_id CROSS JOIN place
                     WHERE d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL AND (place.id IS NULL OR d.warehouse_id = place.id) GROUP BY l.item_id)
                SELECT want.item, coalesce(here.quantity, 0), coalesce(here.reserved, 0), coalesce(here.quantity - here.reserved - here.held, 0), coalesce(coming.quantity, 0) + coalesce(here.moving, 0), coalesce(asked.quantity, 0)
                  FROM want LEFT JOIN here ON here.item_id = want.item LEFT JOIN coming ON coming.item_id = want.item LEFT JOIN asked ON asked.item_id = want.item
                """, items.toArray(UUID[]::new), warehouse)
                .forEach(r -> all.put(r.get(0, UUID.class), new Level(r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class))));
        for (var p : plans) all.replaceAll((item, level) -> new Level(level.onHand(), level.reserved(), level.available(), level.incoming().add(p.incoming(item, warehouse)), level.outgoing().add(p.outgoing(item, warehouse))));
        return all;
    }

    /** Levels of items in their warehouses, for lists with a line for each pair. */
    @Transactional(readOnly = true)
    public Map<UUID, Map<UUID, Level>> levelsByWarehouse(Map<UUID, ? extends Collection<UUID>> itemsByWarehouse) {
        var all = new HashMap<UUID, Map<UUID, Level>>();
        itemsByWarehouse.forEach((warehouse, items) -> all.put(warehouse, levels(items, warehouse)));
        return all;
    }
}
