package com.modulyard.inventory.internal;

import com.modulyard.catalogue.Goods;
import com.modulyard.inventory.Inventory;
import com.modulyard.inventory.Stock;
import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Receipts and deliveries for orders of other modules. */
@Component
class StockGoods implements Goods {

    private final ObjectProvider<Records> records;
    private final Stock stock;
    private final StockDocuments documents;
    private final DSLContext db;

    StockGoods(ObjectProvider<Records> records, Stock stock, StockDocuments documents, DSLContext db) {
        this.records = records;
        this.stock = stock;
        this.documents = documents;
        this.db = db;
    }

    @Override public String placeType() { return Inventory.WAREHOUSE; }

    @Override
    @Transactional
    public Started start(Order order) {
        boolean in = order.way() == Way.RECEIVE || order.way() == Way.CUSTOMER_RETURN;
        var type = in ? Inventory.RECEIPT : Inventory.DELIVERY;
        var values = new HashMap<String, Object>();
        values.put("kind", switch (order.way()) { case RECEIVE -> "SUPPLIER"; case CUSTOMER_RETURN -> "CUSTOMER_RETURN"; case DELIVER -> "CUSTOMER"; case SUPPLIER_RETURN -> "SUPPLIER_RETURN"; });
        values.put("contactId", order.contact());
        values.put("date", order.date());
        values.put("expectedOn", order.date());
        values.put("warehouseId", order.warehouse() != null ? order.warehouse() : usual());
        values.put("orderNumber", order.orderNumber());
        values.put("reference", order.reference());
        if (!in) {
            values.put("address", order.address());
            values.put("urgent", order.urgent());
        }
        values.put("lines", order.lines().stream().map(l -> {
            var line = new HashMap<String, Object>(Map.of("itemId", l.item(), "quantity", l.quantity()));
            line.put("unitId", l.unit());
            // A cost that was divided goes on forever. A record takes six decimals.
            if (in && l.cost() != null) line.put("cost", l.cost().setScale(6, java.math.RoundingMode.HALF_UP));
            if (!l.lots().isEmpty()) line.put("lots", l.lots());
            return line;
        }).toList());
        return Actor.withModuleRights(() -> {
            documents.hold(order.lines().stream().map(Line::item).toList());
            var id = records.getObject().make(type, values);
            if (order.way() == Way.DELIVER) documents.reserve(records.getObject().lock(type, id));
            return new Started(type, id, records.getObject().get(type, id).lines("lines").stream().map(l -> (UUID) l.get("id")).toList());
        });
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void hold(java.util.Collection<UUID> items) { documents.hold(items); }

    /** Someone who sells before setting up a warehouse gets one, instead of a question they cannot answer. */
    private UUID usual() {
        var all = db.fetch("SELECT id FROM inventory.warehouse WHERE archived_at IS NULL ORDER BY id LIMIT 1").getValues(0, UUID.class);
        return all.isEmpty() ? Actor.withModuleRights((Supplier<UUID>) () -> records.getObject().make(Inventory.WAREHOUSE, Map.of("name", "Main store"))) : all.getFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Set<UUID> missing(String type, UUID id) {
        return new java.util.HashSet<>(db.fetch("""
                SELECT l.item_id FROM inventory.delivery_line l WHERE l.parent_id = ?::uuid
                   AND inventory.in_own_unit(l.item_id, l.unit_id, l.quantity) > (SELECT coalesce(sum(r.quantity), 0) FROM inventory.reservation r WHERE r.line_id = l.id)""", id).getValues(0, UUID.class));
    }

    @Override
    @Transactional
    public void finish(String type, UUID id) {
        Actor.withModuleRights(() -> {
            records.getObject().act(type, id, type.equals(Inventory.RECEIPT) ? "receive" : "deliver");
            return null;
        });
    }

    @Override
    @Transactional
    public void cancel(String type, UUID id) {
        Actor.withModuleRights(() -> {
            records.getObject().act(type, id, "cancel");
            return null;
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Level level(UUID item, UUID warehouse) {
        return levels(List.of(item), warehouse).get(item);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Level> levels(java.util.Collection<UUID> items, UUID warehouse) {
        var next = db.fetch("""
                SELECT l.item_id, min(r.date) FROM inventory.receipt r JOIN inventory.receipt_line l ON l.parent_id = r.id
                 WHERE r.state = 'WAITING' AND r.archived_at IS NULL AND l.item_id = ANY(?::uuid[]) AND (?::uuid IS NULL OR r.warehouse_id = ?::uuid) GROUP BY l.item_id""", items.toArray(UUID[]::new), warehouse, warehouse)
                .intoMap(r -> r.get(0, UUID.class), r -> r.get(1, LocalDate.class));
        var all = new java.util.HashMap<UUID, Level>();
        stock.levels(items, warehouse).forEach((item, level) -> all.put(item, new Level(level.onHand(), level.available(), level.incoming(), next.get(item))));
        return all;
    }

    @Override
    public Map<UUID, java.math.BigDecimal> available(java.util.Collection<UUID> items, UUID warehouse) {
        return db.fetch("""
                SELECT s.item_id, sum(s.quantity - s.reserved) - coalesce(sum(s.quantity) FILTER (WHERE EXISTS (SELECT 1 FROM inventory.lot b WHERE b.id = s.lot_id AND b.state <> 'FINE')), 0)
                  FROM inventory.stock s JOIN inventory.location p ON p.id = s.location_id
                 WHERE s.item_id = ANY(?::uuid[]) AND p.kind = 'STORAGE' AND (?::uuid IS NULL OR p.warehouse_id = ?::uuid) GROUP BY s.item_id""", items.toArray(UUID[]::new), warehouse, warehouse)
                .intoMap(r -> r.get(0, UUID.class), r -> r.get(1, java.math.BigDecimal.class));
    }

    @Override
    @Transactional
    public void sendOn(UUID receipt, String type, UUID id, List<Line> lines) {
        Actor.withModuleRights(() -> {
            documents.sendOn(records.getObject().get(Inventory.RECEIPT, receipt).link("warehouseId"), records.getObject().lock(type, id), lines);
            return null;
        });
    }

    @Override
    @Transactional
    public void expect(UUID receipt, LocalDate on) {
        if (db.fetchOne("SELECT 1 FROM inventory.receipt WHERE id = ?::uuid AND state = 'WAITING' LIMIT 1", receipt) != null) Actor.withModuleRights(() -> { records.getObject().set(Inventory.RECEIPT, receipt, Map.of("date", on), "comes on another day"); return null; });
    }

    @Override
    @Transactional
    public UUID addCosts(List<UUID> receipts, LocalDate since, List<ExtraCost> costs, String note) {
        var ids = db.fetch("SELECT id FROM inventory.receipt WHERE id = ANY(?::uuid[]) AND state = 'DONE' AND date >= greatest(?::date, date '1900-01-01') ORDER BY date, id", receipts.toArray(UUID[]::new), since.equals(LocalDate.MIN) ? null : since).getValues(0, UUID.class);
        if (ids.isEmpty()) return null;
        return Actor.withModuleRights((Supplier<UUID>) () -> records.getObject().make(Inventory.LANDED_COST, Map.of("splitBy", "VALUE", "note", note, "receipts", ids.stream().map(i -> new HashMap<String, Object>(Map.of("receiptId", i))).toList(),
                "costs", costs.stream().map(c -> new HashMap<String, Object>(Map.of("description", c.text(), "amount", c.amount()))).toList())));
    }

    @Override
    @Transactional
    public UUID ask(UUID from, UUID to, String note, List<Line> lines) {
        return Actor.withModuleRights((Supplier<UUID>) () -> records.getObject().make(Inventory.TRANSFER, Map.of("fromId", documents.mainPlace(from), "toId", documents.mainPlace(to), "reference", note, "lines", lines.stream().map(l -> {
            var line = new HashMap<String, Object>(Map.of("itemId", l.item(), "quantity", l.quantity()));
            line.put("unitId", l.unit());
            return line;
        }).toList())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Reorder> toReorder() {
        return stock.toReorder().stream().map(s -> new Reorder(s.item(), s.itemName(), s.warehouse(), s.warehouseName(), s.supplier(), s.supplierName(), s.amount())).toList();
    }

    @Override
    public java.util.Map<UUID, String> tracked() {
        return db.fetch("SELECT item_id, tracking FROM inventory.item_rule WHERE tracking <> 'NONE' AND archived_at IS NULL").intoMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
    }

    @Override
    public List<Numbered> numbered(UUID item, String number, UUID warehouse) {
        return db.fetch("""
                SELECT s.item_id, b.number, b.expires_on, sum(s.quantity - s.reserved), b.state <> 'FINE'
                  FROM inventory.stock s JOIN inventory.location p ON p.id = s.location_id JOIN inventory.lot b ON b.id = s.lot_id
                 WHERE p.warehouse_id = ?::uuid AND p.kind = 'STORAGE' AND (?::uuid IS NULL OR s.item_id = ?::uuid) AND (?::text IS NULL OR lower(b.number) = lower(?::text))
                 GROUP BY s.item_id, b.id, b.number, b.expires_on, b.state HAVING sum(s.quantity - s.reserved) > 0 ORDER BY b.expires_on NULLS LAST, b.number LIMIT 200""",
                warehouse != null ? warehouse : usual(), item, item, number, number).map(r -> new Numbered(r.get(0, UUID.class), r.get(1, String.class), r.get(2, java.time.LocalDate.class), r.get(3, BigDecimal.class), r.get(4, Boolean.class)));
    }

    @Override
    public List<String> moved(UUID document, UUID item) {
        return db.fetch("SELECT DISTINCT b.number FROM inventory.move m JOIN inventory.lot b ON b.id = m.lot_id WHERE m.source_id = ?::uuid AND m.item_id = ?::uuid ORDER BY b.number", document, item).getValues(0, String.class);
    }

    @Override
    @Transactional
    public void writeOff(UUID warehouse, String note, List<Line> lines) {
        if (lines.isEmpty()) return;
        Actor.withModuleRights(() -> {
            var id = records.getObject().make(Inventory.ADJUSTMENT, Map.of("reason", "DAMAGED", "locationId", documents.mainPlace(warehouse != null ? warehouse : usual()), "note", note, "lines", lines.stream().map(l -> {
                var line = new HashMap<String, Object>(Map.of("itemId", l.item(), "quantity", l.quantity()));
                line.put("unitId", l.unit());
                if (!l.lots().isEmpty()) line.put("lots", l.lots());
                return line;
            }).toList()));
            records.getObject().act(Inventory.ADJUSTMENT, id, "post");
            return null;
        });
    }
}
