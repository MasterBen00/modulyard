package com.modulyard.catalogue;

import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What other modules may need to know about an item while they work. Checks no permission. */
@Component
public class ItemLookup {
    /** A deliberately scheduled item is unavailable until its approved release has run. */
    public boolean awaitingLaunch(UUID item) {
        return db.fetchOne("""
                SELECT 1 FROM catalogue.item WHERE id = ?::uuid AND launch_on IS NOT NULL AND launched_at IS NULL
                 LIMIT 1""", item) != null;
    }

    public record Info(UUID id, String name, String code, String kind, String state, UUID unit, UUID category, UUID taxGroup,
            BigDecimal salesPrice, BigDecimal cost, UUID variantOf) {
        public boolean stocked() { return kind.equals("GOODS"); }
    }
    /** @param quantity how many of the item's own unit are in one of these */
    public record Pack(UUID item, UUID unit, BigDecimal quantity, BigDecimal price) {}

    private final DSLContext db;

    ItemLookup(DSLContext db) {
        this.db = db;
    }

    // An item or a unit that is gone is a normal answer, so the caller may go on with the others.
    @Transactional(readOnly = true, noRollbackFor = Problem.class)
    public Info get(UUID id) {
        var item = db.resultQuery("SELECT id, name, code, kind, state, unit_id, category_id, tax_group_id, sales_price, cost, variant_of_id FROM catalogue.item WHERE id = ?::uuid", id)
                .fetchOne(r -> new Info(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class),
                        r.get(6, UUID.class), r.get(7, UUID.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class), r.get(10, UUID.class)));
        if (item == null) throw Problem.notFound();
        return item;
    }

    /** @param most how many may be ordered before it comes, or null */
    public record Ahead(java.time.LocalDate comesOn, BigDecimal most) {}

    /** When something comes for the first time later than today. A variant follows the item it belongs to, unless it has its own day. */
    @Transactional(readOnly = true)
    public java.util.Optional<Ahead> ahead(UUID item, java.time.LocalDate today) {
        return db.resultQuery("SELECT coalesce(i.comes_on, t.comes_on), i.preorder_most FROM catalogue.item i LEFT JOIN catalogue.item t ON t.id = i.variant_of_id WHERE i.id = ?::uuid AND coalesce(i.comes_on, t.comes_on) > ?::date", item, today)
                .fetchOptional(r -> new Ahead(r.get(0, java.time.LocalDate.class), r.get(1, BigDecimal.class)));
    }

    /** @param unit the item's own unit, one of its packs, or null for its own unit */
    @Transactional(readOnly = true, noRollbackFor = Problem.class)
    public Pack pack(Info item, UUID unit) {
        if (unit == null || unit.equals(item.unit())) return new Pack(item.id(), item.unit(), BigDecimal.ONE, null);
        var pack = db.resultQuery("SELECT quantity, price FROM catalogue.item_pack WHERE parent_id = ?::uuid AND unit_id = ?::uuid", item.id(), unit)
                .fetchOne(r -> new Pack(item.id(), unit, r.get(0, BigDecimal.class), r.get(1, BigDecimal.class)));
        if (pack == null) throw Problem.invalid(item.name() + " does not come in this unit. Add it to the item's packs first.");
        return pack;
    }

    @Transactional(readOnly = true)
    public Optional<Pack> byBarcode(String code) {
        return db.resultQuery("SELECT b.item_id, b.unit_id, b.quantity, p.price FROM catalogue.barcode b LEFT JOIN catalogue.item_pack p ON p.parent_id = b.item_id AND p.unit_id = b.unit_id WHERE b.code = ?", code)
                .fetchOptional(r -> new Pack(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class)));
    }

    /** The tax percentage that applies on a date. Empty when no rate has started yet. */
    @Transactional(readOnly = true)
    public Optional<BigDecimal> taxPercent(UUID taxGroup, LocalDate date) {
        return db.resultQuery("SELECT percent FROM catalogue.tax_rate WHERE parent_id = ?::uuid AND starts_on <= ?::date ORDER BY starts_on DESC LIMIT 1", taxGroup, date)
                .fetchOptional(r -> r.get(0, BigDecimal.class));
    }

    @Transactional(readOnly = true)
    public boolean taxClaimable(UUID taxGroup) {
        return !db.fetchSingle("SELECT not_claimable FROM catalogue.tax_group WHERE id = ?::uuid", taxGroup).get(0, Boolean.class);
    }

    /** The category itself, then the one it is inside, and so on. */
    @Transactional(readOnly = true)
    public java.util.List<UUID> categoryAndAbove(UUID category) {
        if (category == null) return java.util.List.of();
        return db.fetch("""
                WITH RECURSIVE up AS (SELECT id, parent_id, 0 AS steps FROM catalogue.category WHERE id = ?::uuid
                    UNION ALL SELECT c.id, c.parent_id, up.steps + 1 FROM catalogue.category c JOIN up ON c.id = up.parent_id WHERE up.steps < 20)
                SELECT id FROM up ORDER BY steps""", category).getValues(0, UUID.class);
    }
}
