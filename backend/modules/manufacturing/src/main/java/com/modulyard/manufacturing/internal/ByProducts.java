package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.ORDER;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** What comes out next to the product. */
@Component
class ByProducts {

    /** @param expected for the whole order, by its list; @param got so far */
    record Line(UUID item, String name, String unit, String tracking, BigDecimal expected, BigDecimal got) {}
    record Got(UUID item, BigDecimal quantity, List<String> lots) {}

    private final DSLContext db;
    private final ItemLookup items;

    ByProducts(DSLContext db, ItemLookup items) {
        this.db = db;
        this.items = items;
    }

    void check(Draft list) {
        var seen = new HashSet<UUID>();
        for (int i = 0; i < list.lines("byProducts").size(); i++) {
            var line = list.lines("byProducts").get(i);
            var place = "byProducts." + i + ".";
            if (line.get("value") == null) line.put("value", BigDecimal.ZERO);
            if (((BigDecimal) line.get("value")).signum() < 0) list.problem(place + "value", "This cannot be below zero.");
            if (line.get("quantity") instanceof BigDecimal q && q.signum() <= 0) list.problem(place + "quantity", "Enter an amount above zero.");
            if (!(line.get("itemId") instanceof UUID id)) continue;
            if (!seen.add(id)) list.problem(place + "itemId", "This is in the list already.");
            if (id.equals(list.link("itemId"))) list.problem(place + "itemId", "This is the product itself.");
            else if (!items.get(id).stocked()) list.problem(place + "itemId", "This item is not counted in stock.");
        }
    }

    /** What the by-products of so many products are worth. */
    BigDecimal worth(UUID list, BigDecimal quantity, int decimals) {
        return db.fetchSingle("SELECT coalesce(sum(b.quantity * b.value * ? / m.makes), 0) FROM manufacturing.list_by_product b JOIN manufacturing.material_list m ON m.id = b.parent_id WHERE m.id = ?::uuid", quantity, list)
                .get(0, BigDecimal.class).setScale(decimals, RoundingMode.HALF_UP);
    }

    /** The value of one from the list, or nothing when the list does not name it. */
    BigDecimal value(UUID list, UUID item) {
        var r = list == null ? null : db.fetchOne("SELECT value FROM manufacturing.list_by_product WHERE parent_id = ?::uuid AND item_id = ?::uuid LIMIT 1", list, item);
        return r == null ? null : r.get(0, BigDecimal.class);
    }

    List<Line> of(UUID order) {
        return db.resultQuery("""
                SELECT i.id, i.name, u.symbol, coalesce(k.tracking, 'NONE'), round(coalesce(x.expected, 0), coalesce(u.decimals, 0)), coalesce(x.got, 0)
                  FROM (SELECT item_id, sum(expected) AS expected, sum(got) AS got FROM (
                          SELECT b.item_id, b.quantity * o.quantity / m.makes AS expected, 0 AS got FROM manufacturing.production_order o JOIN manufacturing.material_list m ON m.id = o.list_id JOIN manufacturing.list_by_product b ON b.parent_id = m.id WHERE o.id = ?::uuid
                          UNION ALL SELECT item_id, 0, quantity FROM manufacturing.by_product WHERE order_id = ?::uuid) y GROUP BY item_id) x
                  JOIN catalogue.item i ON i.id = x.item_id JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN inventory.item_rule k ON k.item_id = i.id ORDER BY i.name, i.id""", order, order)
                .fetch(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class)));
    }

    @RestController
    static class Web {

        private final ByProducts byProducts;
        private final Production production;
        private final Records records;

        Web(ByProducts byProducts, Production production, Records records) {
            this.byProducts = byProducts;
            this.production = production;
            this.records = records;
        }

        @GetMapping("/api/manufacturing/orders/{id}/by-products") @Transactional(readOnly = true)
        public List<Line> byProducts(@PathVariable UUID id) {
            records.get(ORDER, id);
            return byProducts.of(id);
        }

        @PostMapping("/api/manufacturing/orders/{id}/by-products") @Transactional
        public void bringIn(@PathVariable UUID id, @RequestBody Got got) {
            records.get(ORDER, id);
            Actor.current().require(ManufacturingTypes.RUN);
            if (got.item() == null) throw Problem.invalidField("item", "Choose an item.");
            production.byProduct(production.working(id), got);
        }
    }
}
