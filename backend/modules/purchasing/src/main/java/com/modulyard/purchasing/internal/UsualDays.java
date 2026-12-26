package com.modulyard.purchasing.internal;

import com.modulyard.catalogue.DeliveryDays;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Learned from what really came in the last two years. The middle value, so one very late order does not change it. */
@Component
class UsualDays implements DeliveryDays {

    private final DSLContext db;

    UsualDays(DSLContext db) { this.db = db; }

    @Override
    public Map<UUID, Integer> usual() {
        return db.fetch("""
                SELECT l.item_id, ceil(percentile_cont(0.5) WITHIN GROUP (ORDER BY greatest(k.moved_on - o.date, 0)))::int FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id
                  JOIN accounting.order_link k ON k.order_type = 'purchasing.order' AND k.order_line_id = l.id AND k.way = 'MOVED' AND k.state = 'DONE' WHERE l.item_id IS NOT NULL AND o.date > current_date - 730 GROUP BY l.item_id""")
                .intoMap(r -> r.get(0, UUID.class), r -> r.get(1, Integer.class));
    }
}
