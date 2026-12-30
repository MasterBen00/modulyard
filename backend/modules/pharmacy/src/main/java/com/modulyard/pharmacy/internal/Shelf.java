package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.internal.Care.plain;

import com.modulyard.catalogue.SaleGuard;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What may be sold without a prescription, and how much of it at once. */
@Component
class Shelf implements SaleGuard {

    private final DSLContext db;

    Shelf(DSLContext db) { this.db = db; }

    @Override
    public Map<UUID, String> refuse(Map<UUID, BigDecimal> items, Where where) {
        var no = new HashMap<UUID, String>();
        if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND 'pharmacy' = ANY(modules_off) LIMIT 1") != null) return no;
        for (var r : db.fetch("SELECT m.item_id, i.name, m.supply, m.most FROM pharmacy.medicine m JOIN catalogue.item i ON i.id = m.item_id WHERE m.archived_at IS NULL AND m.item_id = ANY(?::uuid[]) ORDER BY i.name", (Object) items.keySet().toArray(UUID[]::new))) {
            var item = r.get(0, UUID.class);
            if (r.get(2).equals("PRESCRIPTION")) no.put(item, r.get(1) + " needs a prescription. The pharmacy hands it out.");
            else if (r.get(2).equals("PHARMACIST") && where == Where.STORE) no.put(item, r.get(1) + " is sold only after a word with the pharmacist. Please come to the pharmacy.");
            else if (r.get(3) != null && items.get(item).compareTo(r.get(3, BigDecimal.class)) > 0) no.put(item, "At most " + plain(r.get(3, BigDecimal.class)) + " of " + r.get(1) + " may be sold at once.");
        }
        return no;
    }
}
