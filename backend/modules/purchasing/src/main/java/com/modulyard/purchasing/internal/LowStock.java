package com.modulyard.purchasing.internal;

import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.purchasing.Purchasing;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Orders for what runs low: chosen by a person, or made as drafts each morning. */
@Component
class LowStock implements Daily {

    /** @param price of one of the item's own unit from this supplier, or null */
    record Low(UUID item, String itemName, UUID warehouse, String warehouseName, UUID supplier, String supplierName, BigDecimal amount, BigDecimal price) {}
    record Take(UUID item, UUID warehouse, UUID supplier, BigDecimal amount) {}

    private final DSLContext db;
    private final Orders orders;
    private final SupplierPrices prices;
    private final ObjectProvider<Goods> goods;
    private final Notifications notifications;

    LowStock(DSLContext db, Orders orders, SupplierPrices prices, ObjectProvider<Goods> goods, Notifications notifications) {
        this.db = db;
        this.orders = orders;
        this.prices = prices;
        this.goods = goods;
        this.notifications = notifications;
    }

    List<Low> find() {
        if (goods.getIfAvailable() == null) return List.of();
        return goods.getObject().toReorder().stream().map(s -> {
            var found = prices.find(s.supplier(), s.item(), null, s.amount(), orders.today());
            var supplier = s.supplier() != null ? s.supplier() : found.map(SupplierPrices.Found::contact).orElse(null);
            var name = s.supplierName() != null || supplier == null ? s.supplierName() : db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", supplier).get(0, String.class);
            return new Low(s.item(), s.itemName(), s.warehouse(), s.warehouseName(), supplier, name, s.amount(), found.map(SupplierPrices.Found::price).orElse(null));
        }).toList();
    }

    /** One draft order for each supplier and warehouse. Gives how many. */
    int order(List<Take> rows, UUID owner) {
        var groups = new LinkedHashMap<List<UUID>, List<Map<String, Object>>>();
        for (var row : rows) {
            if (row.item() == null) throw Problem.invalid("Choose an item in each row.");
            if (row.supplier() == null) throw Problem.invalid("Choose a supplier for everything you want to order.");
            if (row.amount() == null || row.amount().signum() <= 0) throw Problem.invalid("Each amount must be more than zero.");
            groups.computeIfAbsent(java.util.Arrays.asList(row.supplier(), row.warehouse()), k -> new ArrayList<>()).add(Map.of("itemId", row.item(), "quantity", row.amount()));
        }
        groups.forEach((key, lines) -> {
            var more = new HashMap<String, Object>();
            if (key.get(1) != null) more.put("warehouseId", key.get(1));
            if (owner != null) more.put("ownerId", owner);
            var id = orders.start(key.get(0), more, lines);
            if (owner != null) notifications.remind(Notifications.Kind.ALERT, List.of(owner), "A draft order for what runs low: check it and place it.", Purchasing.ORDER, id);
        });
        return groups.size();
    }

    /** What is on a draft already is not ordered twice. Without a known supplier a person has to choose one. */
    @Override
    public void run(LocalDate today) {
        var owner = orders.limits().morningOrdersFor();
        if (owner == null) return;
        var rows = find().stream().filter(l -> l.supplier() != null && !waiting(l.item(), l.warehouse())).map(l -> new Take(l.item(), l.warehouse(), l.supplier(), l.amount())).toList();
        order(rows, owner);
    }

    private boolean waiting(UUID item, UUID warehouse) {
        return db.fetchOne("SELECT 1 FROM purchasing.purchase_order_line l JOIN purchasing.purchase_order o ON o.id = l.parent_id WHERE l.item_id = ?::uuid AND o.warehouse_id IS NOT DISTINCT FROM ?::uuid AND o.state IN ('DRAFT', 'WAITING') AND o.archived_at IS NULL LIMIT 1", item, warehouse) != null;
    }
}
