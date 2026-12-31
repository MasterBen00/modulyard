package com.modulyard.inventory.internal;

import static com.modulyard.inventory.Inventory.LOCATION;
import static com.modulyard.inventory.Inventory.PUT_RULE;
import static com.modulyard.inventory.Inventory.TRANSFER;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Proposes a shelf for goods that lie where they came in. A person moves them and may choose another shelf. */
@Configuration
class PutAway {

    @Bean
    RecordType putRule(DSLContext db) {
        return RecordType.forSetUp(PUT_RULE, "Put-away rule", "Put-away rules", "inventory.put_rule", "name", Field.text("name", "Goods").asReadOnly().searchable(),
                Field.link("itemId", "Item", Catalogue.ITEM).choosingFrom("kind=GOODS").hiddenInList(), Field.link("categoryId", "Or every item in this category", Catalogue.CATEGORY).hiddenInList(),
                Field.link("locationId", "Goes to this place, or a free one inside it", LOCATION).choosingFrom("kind=STORAGE").asRequired(), Field.of("most", "Most of one item in one place", Kind.DECIMAL)).beforeSave(d -> check(db, d));
    }

    private static void check(DSLContext db, Draft d) {
        if ((d.get("itemId") == null) == (d.get("categoryId") == null)) {
            d.problem("itemId", "Choose an item or a category, not both.");
            return;
        }
        boolean item = d.get("itemId") != null;
        d.set("name", db.fetchSingle("SELECT name FROM " + (item ? "catalogue.item" : "catalogue.category") + " WHERE id = ?::uuid", d.get(item ? "itemId" : "categoryId")).get(0, String.class));
        if (d.number("most") != null && d.number("most").signum() <= 0) d.problem("most", "This must be more than zero.");
        if (d.get("locationId") == null) return;
        var place = db.fetchSingle("SELECT warehouse_id, kind, is_main FROM inventory.location WHERE id = ?::uuid", d.get("locationId"));
        if (!"STORAGE".equals(place.get(1)) || place.get(2, Boolean.class)) d.problem("locationId", "Choose a shelf or another place to keep goods, not the one where they come in.");
        else if (db.fetchOne("SELECT 1 FROM inventory.put_rule r JOIN inventory.location l ON l.id = r.location_id WHERE (r.item_id = ?::uuid OR r.category_id = ?::uuid) AND l.warehouse_id = ?::uuid AND r.archived_at IS NULL AND r.id IS DISTINCT FROM ?::uuid LIMIT 1",
                d.get("itemId"), d.get("categoryId"), place.get(0), d.isNew() ? null : d.before().id()) != null) d.problem(item ? "itemId" : "categoryId", "There is already a rule for this in this warehouse.");
    }

    @RestController
    static class Web {

        record Place(UUID id, String name) {}
        /** @param quantity what is there and not kept for a delivery; @param why RULE, SAME when the item lies there already, or null without a proposal */
        record Waiting(UUID item, String name, String unit, BigDecimal quantity, String lot, UUID warehouse, UUID from, String fromName, Place to, String why) {}
        record Move(UUID item, UUID from, UUID to, BigDecimal quantity, String lot) {}
        record Moved(UUID transfer) {}

        private static final int MOST = 300;
        private final DSLContext db;
        private final Records records;

        Web(DSLContext db, Records records) {
            this.db = db;
            this.records = records;
        }

        @GetMapping("/api/inventory/put-away")
        @Transactional(readOnly = true)
        public List<Waiting> waiting(@RequestParam(required = false) UUID warehouse) {
            Actor.current().require(InventoryTypes.SEE);
            // A warehouse with one place only has nowhere to put things.
            return db.resultQuery("""
                    SELECT i.id, i.name, u.name, s.quantity - s.reserved, b.number, l.warehouse_id, l.id, l.name FROM inventory.stock s JOIN inventory.location l ON l.id = s.location_id JOIN catalogue.item i ON i.id = s.item_id JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN inventory.lot b ON b.id = s.lot_id
                     WHERE l.is_main AND s.quantity - s.reserved > 0 AND s.owner_contact_id IS NULL AND (?::uuid IS NULL OR l.warehouse_id = ?::uuid)
                       AND EXISTS (SELECT 1 FROM inventory.location o WHERE o.warehouse_id = l.warehouse_id AND o.kind = 'STORAGE' AND NOT o.is_main AND o.archived_at IS NULL)
                     ORDER BY l.name, i.name, b.number, s.id LIMIT\s""" + MOST, warehouse, warehouse).fetch(r -> {
                        var item = r.get(0, UUID.class);
                        var quantity = r.get(3, BigDecimal.class);
                        var by = byRule(item, r.get(5, UUID.class), quantity);
                        var to = by != null ? by : same(item, r.get(5, UUID.class));
                        return new Waiting(item, r.get(1, String.class), r.get(2, String.class), quantity, r.get(4, String.class), r.get(5, UUID.class), r.get(6, UUID.class), r.get(7, String.class), to, by != null ? "RULE" : to != null ? "SAME" : null);
                    });
        }

        /** The rule of the item goes before one of its category, and that before one of the category above. */
        private Place byRule(UUID item, UUID warehouse, BigDecimal quantity) {
            var rule = db.fetchOne("""
                    WITH RECURSIVE up (id, far) AS (SELECT category_id, 1 FROM catalogue.item WHERE id = ?::uuid UNION ALL SELECT c.parent_id, far + 1 FROM catalogue.category c JOIN up ON up.id = c.id WHERE c.parent_id IS NOT NULL AND far < 20)
                    SELECT r.location_id, r.most FROM inventory.put_rule r JOIN inventory.location l ON l.id = r.location_id LEFT JOIN up ON up.id = r.category_id
                     WHERE r.archived_at IS NULL AND l.archived_at IS NULL AND l.warehouse_id = ?::uuid AND (r.item_id = ?::uuid OR up.id IS NOT NULL) ORDER BY r.item_id IS NULL, up.far LIMIT 1""", item, warehouse, item);
            if (rule == null) return null;
            // Beside its own kind first, then an empty place. A place with other places inside it is only a name for them.
            return place(db.fetchOne("""
                    WITH RECURSIVE inside (id) AS (SELECT ?::uuid UNION SELECT l.id FROM inventory.location l JOIN inside ON l.parent_id = inside.id WHERE l.archived_at IS NULL AND l.kind = 'STORAGE'),
                         free AS (SELECT l.id, l.name, coalesce(sum(s.quantity) FILTER (WHERE s.item_id = ?::uuid), 0) AS same, coalesce(sum(s.quantity) FILTER (WHERE s.item_id <> ?::uuid), 0) AS other
                                    FROM inside JOIN inventory.location l ON l.id = inside.id LEFT JOIN inventory.stock s ON s.location_id = l.id
                                   WHERE NOT EXISTS (SELECT 1 FROM inventory.location c WHERE c.parent_id = l.id AND c.archived_at IS NULL) GROUP BY l.id)
                    SELECT id, name FROM free WHERE (same > 0 OR other = 0) AND (?::numeric IS NULL OR same + ?::numeric <= ?::numeric) ORDER BY same = 0, name, id LIMIT 1""", rule.get(0), item, item, rule.get(1), quantity, rule.get(1)));
        }

        private Place same(UUID item, UUID warehouse) {
            return place(db.fetchOne("SELECT l.id, l.name FROM inventory.stock s JOIN inventory.location l ON l.id = s.location_id WHERE s.item_id = ?::uuid AND l.warehouse_id = ?::uuid AND l.kind = 'STORAGE' AND NOT l.is_main AND l.archived_at IS NULL AND s.quantity > 0 GROUP BY l.id ORDER BY sum(s.quantity) DESC, l.name LIMIT 1", item, warehouse));
        }

        private static Place place(org.jooq.Record r) { return r == null ? null : new Place(r.get(0, UUID.class), r.get(1, String.class)); }

        @PostMapping("/api/inventory/put-away")
        @Transactional
        public Moved move(@RequestBody Move m) {
            Actor.current().require(TRANSFER + ".post");
            if (m.item() == null || m.from() == null || m.quantity() == null) throw Problem.invalid("Choose the goods first.");
            if (m.to() == null) throw Problem.invalidField("to", "Choose a place.");
            if (db.fetchOne("SELECT 1 FROM inventory.location a JOIN inventory.location b ON b.warehouse_id = a.warehouse_id WHERE a.id = ?::uuid AND b.id = ?::uuid LIMIT 1", m.from(), m.to()) == null) throw Problem.invalidField("to", "Choose a place in the same warehouse.");
            var line = new HashMap<String, Object>(Map.of("itemId", m.item(), "quantity", m.quantity()));
            if (m.lot() != null) line.put("lots", List.of(m.lot()));
            var id = records.create(TRANSFER, Map.of("fromId", m.from(), "toId", m.to(), "reference", "Put away", "lines", List.of(line)));
            records.act(TRANSFER, id, "send");
            return new Moved(id);
        }
    }
}
