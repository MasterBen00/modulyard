package com.modulyard.inventory.internal;

import com.modulyard.inventory.Inventory;
import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Goods that go from the incoming truck to an outgoing one, without a night on a shelf. */
@RestController
class CrossDock {

    /** @param order the customer's order, or null; @param quantity in the item's own unit */
    record Onward(UUID delivery, String contact, String order, LocalDate date, boolean urgent, UUID item, String name, String unit, BigDecimal quantity) {}

    private final DSLContext db;
    private final Records records;

    CrossDock(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    /** Before the goods are here: who gets them, in the order in which they will be given out. Afterwards: who has them and did not leave yet. */
    @GetMapping("/api/inventory/receipts/{id}/onward")
    @Transactional(readOnly = true)
    public List<Onward> onward(@PathVariable UUID id) {
        Actor.current().require(Inventory.DELIVERY + ".view");
        var receipt = records.get(Inventory.RECEIPT, id);
        var state = receipt.text("state");
        // Goods that belong to somebody else are never given to our customers.
        if (state.equals("CANCELLED") || receipt.yes("theirs") || receipt.get("warehouseId") == null) return List.of();
        boolean done = state.equals("DONE");
        var comes = new HashMap<UUID, BigDecimal>();
        db.fetch("SELECT item_id, sum(inventory.in_own_unit(item_id, unit_id, coalesce(received, quantity))) FROM inventory.receipt_line WHERE parent_id = ?::uuid GROUP BY 1", id).forEach(r -> comes.put(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
        var rows = db.fetch("""
                SELECT d.id, c.name, d.order_number, d.date, d.urgent, i.id, i.name, u.symbol, inventory.in_own_unit(l.item_id, l.unit_id, l.quantity) - coalesce(r.quantity, 0), coalesce(r.quantity, 0)
                  FROM inventory.delivery d JOIN inventory.delivery_line l ON l.parent_id = d.id JOIN catalogue.item i ON i.id = l.item_id JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN contacts.contact c ON c.id = d.contact_id
                  LEFT JOIN LATERAL (SELECT sum(quantity) AS quantity FROM inventory.reservation WHERE line_id = l.id) r ON true
                 WHERE d.warehouse_id = ?::uuid AND d.archived_at IS NULL AND l.item_id = ANY(?::uuid[]) AND (?::boolean AND d.state IN ('WAITING', 'READY') OR d.state = 'WAITING' AND d.reserving)
                 ORDER BY d.urgent DESC, d.date, d.id, l.position LIMIT 500""", receipt.get("warehouseId"), comes.keySet().toArray(UUID[]::new), done);
        var all = new ArrayList<Onward>();
        for (var r : rows) {
            var item = r.get(5, UUID.class);
            var quantity = r.get(done ? 9 : 8, BigDecimal.class).min(comes.get(item));
            if (quantity.signum() <= 0) continue;
            comes.merge(item, quantity, BigDecimal::subtract);
            all.add(new Onward(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, Boolean.class), item, r.get(6, String.class), r.get(7, String.class), quantity));
        }
        return all;
    }
}
