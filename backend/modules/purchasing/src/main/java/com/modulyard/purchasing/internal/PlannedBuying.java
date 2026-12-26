package com.modulyard.purchasing.internal;

import com.modulyard.catalogue.Buying;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.purchasing.Purchasing;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What the material planning of the factory needs to know about buying, and its draft orders. */
@Component
class PlannedBuying implements Buying {

    private final DSLContext db;
    private final Orders orders;
    private final SupplierPrices prices;

    PlannedBuying(DSLContext db, Orders orders, SupplierPrices prices) {
        this.db = db;
        this.orders = orders;
        this.prices = prices;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Source> source(UUID item, UUID supplier, BigDecimal quantity, LocalDate day) {
        var found = prices.find(supplier, item, null, quantity, day);
        var who = supplier != null ? supplier : found.map(SupplierPrices.Found::contact).orElse(null);
        return who == null ? Optional.empty() : Optional.of(new Source(who, db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", who).get(0, String.class), found.map(SupplierPrices.Found::days).orElse(null)));
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal drafted(UUID item, UUID warehouse) {
        return db.fetchSingle("""
                SELECT coalesce(sum(l.quantity * coalesce((SELECT k.quantity FROM catalogue.item_pack k WHERE k.parent_id = l.item_id AND k.unit_id = l.unit_id), 1)), 0) FROM purchasing.purchase_order_line l JOIN purchasing.purchase_order o ON o.id = l.parent_id
                 WHERE l.item_id = ?::uuid AND (o.warehouse_id = ?::uuid OR o.warehouse_id IS NULL) AND o.state IN ('DRAFT', 'WAITING') AND o.archived_at IS NULL""", item, warehouse).get(0, BigDecimal.class);
    }

    @Override
    @Transactional
    public List<UUID> order(List<Ask> asks) {
        Actor.current().require(Purchasing.ORDER + ".create");
        var groups = new LinkedHashMap<List<UUID>, List<Ask>>();
        for (var ask : asks) {
            if (ask.supplier() == null) throw Problem.invalid("Choose a supplier for everything you want to buy.");
            groups.computeIfAbsent(Arrays.asList(ask.supplier(), ask.warehouse()), k -> new ArrayList<>()).add(ask);
        }
        var made = new ArrayList<UUID>();
        groups.forEach((key, rows) -> {
            var more = new HashMap<String, Object>();
            more.put("warehouseId", key.get(1));
            more.put("ownerId", Actor.current().userId());
            // Everything on one order comes together, so in time for what is needed first.
            more.put("expectedOn", rows.stream().map(Ask::neededOn).min(LocalDate::compareTo).filter(d -> !d.isBefore(orders.today())).orElse(orders.today()));
            made.add(orders.start(key.get(0), more, rows.stream().map(r -> Map.<String, Object>of("itemId", r.item(), "quantity", r.quantity())).toList()));
        });
        return made;
    }
}
