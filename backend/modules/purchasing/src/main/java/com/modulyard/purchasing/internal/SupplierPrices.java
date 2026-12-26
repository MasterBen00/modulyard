package com.modulyard.purchasing.internal;

import com.modulyard.catalogue.ItemLookup;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What suppliers charge, by day and quantity. */
@Component
class SupplierPrices {

    /** @param price for the unit that was asked for */
    record Found(UUID contact, BigDecimal price, Integer days) {}

    private final DSLContext db;
    private final ItemLookup items;

    SupplierPrices(DSLContext db, ItemLookup items) {
        this.db = db;
        this.items = items;
    }

    /** @param contact one supplier, or null for the cheapest of all */
    Optional<Found> find(UUID contact, UUID item, UUID unit, BigDecimal quantity, LocalDate date) {
        var size = items.pack(items.get(item), unit).quantity();
        return db.resultQuery("""
                WITH prices AS (SELECT p.contact_id, p.price, p.days, p.min_quantity, p.starts_on, coalesce((SELECT k.quantity FROM catalogue.item_pack k WHERE k.parent_id = p.item_id AND k.unit_id = p.unit_id), 1) AS size
                                  FROM purchasing.supplier_price p JOIN contacts.contact c ON c.id = p.contact_id
                                 WHERE p.item_id = ?::uuid AND (?::uuid IS NULL OR p.contact_id = ?::uuid) AND p.archived_at IS NULL AND NOT c.blocked AND p.starts_on <= ?::date AND (p.ends_on IS NULL OR p.ends_on >= ?::date)),
                     best AS (SELECT DISTINCT ON (contact_id) contact_id, price / size AS price, days FROM prices WHERE min_quantity * size <= ? ORDER BY contact_id, size = ? DESC, min_quantity * size DESC, starts_on DESC)
                SELECT contact_id, price, days FROM best ORDER BY price LIMIT 1""", item, contact, contact, date, date, quantity.multiply(size), size)
                .fetchOptional(r -> new Found(r.get(0, UUID.class), r.get(1, BigDecimal.class).multiply(size).setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros(), r.get(2, Integer.class)));
    }

    Optional<BigDecimal> priceOf(UUID contact, Map<String, Object> line, LocalDate date) {
        return find(contact, (UUID) line.get("itemId"), (UUID) line.get("unitId"), (BigDecimal) line.get("quantity"), date).map(Found::price);
    }
}
