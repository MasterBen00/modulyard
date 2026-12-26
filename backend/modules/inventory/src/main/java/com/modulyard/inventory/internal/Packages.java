package com.modulyard.inventory.internal;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.inventory.Inventory;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Boxes, pallets and what is in them, with weights, volumes and a label for each. */
@Component
class Packages {

    static final String PACKAGE = "inventory.package";
    private static final int DEEPEST = 10;

    record Content(UUID itemId, String item, BigDecimal quantity, UUID unitId, String unit) {}
    record Pack(UUID id, String number, String kind, String state, UUID insideId, BigDecimal weight, BigDecimal volume, String size, List<Content> contents) {}
    /** @param left what is not in a package yet */
    record View(String from, String to, String contact, String number, String order, String reference, List<Pack> packages, List<Content> left) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Numbers numbers;
    private final ObjectProvider<Records> records;

    Packages(DSLContext db, Company.Current companies, Numbers numbers, ObjectProvider<Records> records) {
        this.db = db;
        this.companies = companies;
        this.numbers = numbers;
        this.records = records;
    }

    private void check(Draft d) {
        d.setIfEmpty("state", "OPEN");
        if (d.isNew()) d.set("number", numbers.next("PKG", companies.get().today()));
        else if (!d.before().get("deliveryId").equals(d.get("deliveryId"))) d.problem("deliveryId", "A package stays with its delivery.");
        for (var name : List.of("emptyWeight", "mostWeight", "weighed", "length", "width", "height")) if (d.number(name) != null && d.number(name).signum() < 0) d.problem(name, "This cannot be below zero.");
        if (d.get("deliveryId") == null) return;
        var delivery = db.fetchOne("SELECT state FROM inventory.delivery WHERE id = ?::uuid", d.get("deliveryId"));
        if (delivery == null || delivery.get(0, String.class).equals("CANCELLED")) d.problem("deliveryId", "This delivery is cancelled.");
        var id = d.isNew() ? null : d.before().id();
        if (d.get("insideId") != null) outer(d, id);
        var here = new HashMap<UUID, BigDecimal>();
        var lines = d.lines("lines");
        var left = left(d.link("deliveryId"), id);
        for (int i = 0; i < lines.size(); i++) {
            var item = (UUID) lines.get(i).get("itemId");
            var quantity = (BigDecimal) lines.get(i).get("quantity");
            if (item == null || quantity == null) continue;
            if (quantity.signum() <= 0) {
                d.problem("lines." + i + ".quantity", "Enter a quantity above zero.");
                continue;
            }
            var own = db.fetchSingle("SELECT inventory.in_own_unit(?::uuid, ?::uuid, ?::numeric)", item, lines.get(i).get("unitId"), quantity).get(0, BigDecimal.class);
            var sum = here.merge(item, own, BigDecimal::add);
            var most = left.get(item);
            if (most == null) d.problem("lines." + i + ".itemId", "This is not on the delivery.");
            else if (sum.compareTo(most) > 0) d.problem("lines." + i + ".quantity", most.signum() <= 0 ? "All of it is already in other packages." : "Only " + companies.get().number(most) + " is not in another package yet.");
        }
    }

    private void outer(Draft d, UUID id) {
        var at = d.link("insideId");
        for (int deep = 0; at != null; deep++) {
            if (at.equals(id) || deep >= DEEPEST) {
                d.problem("insideId", at.equals(id) ? "A package cannot stand in itself." : "Use at most " + DEEPEST + " packages inside each other.");
                return;
            }
            var row = db.fetchOne("SELECT inside_id, delivery_id, state, archived_at IS NOT NULL FROM inventory.package WHERE id = ?::uuid", at);
            if (row == null || row.get(3, Boolean.class) || !row.get(1, UUID.class).equals(d.get("deliveryId"))) {
                d.problem("insideId", "Choose a package of the same delivery.");
                return;
            }
            boolean already = !d.isNew() && at.equals(d.before().get("insideId"));
            if (deep == 0 && !already && row.get(2, String.class).equals("CLOSED")) d.problem("insideId", "This package is closed. Open it first.");
            at = row.get(0, UUID.class);
        }
    }

    /** What the delivery holds of each item less what is in its packages, in the unit the item is counted in. */
    private Map<UUID, BigDecimal> left(UUID delivery, UUID except) {
        var left = new LinkedHashMap<UUID, BigDecimal>();
        db.fetch("""
                SELECT d.item_id, d.quantity - coalesce(p.quantity, 0) FROM
                    (SELECT item_id, min(position) AS position, sum(inventory.in_own_unit(item_id, unit_id, quantity)) AS quantity FROM inventory.delivery_line WHERE parent_id = ?::uuid GROUP BY 1) d
                    LEFT JOIN (SELECT l.item_id, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)) AS quantity FROM inventory.package_line l JOIN inventory.package p ON p.id = l.parent_id
                                WHERE p.delivery_id = ?::uuid AND p.archived_at IS NULL AND p.id IS DISTINCT FROM ?::uuid GROUP BY 1) p ON p.item_id = d.item_id
                 ORDER BY d.position""", delivery, delivery, except).forEach(r -> left.put(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
        return left;
    }

    private final ThreadLocal<Boolean> weighing = ThreadLocal.withInitial(() -> false);

    /** Works out every package of the delivery, the innermost first, so one that lost a box is right too. */
    private void refresh(UUID delivery) {
        // Writing a weight saves the package, which would start this again.
        if (weighing.get()) return;
        weighing.set(true);
        try {
            for (var id : db.fetch("""
                    WITH RECURSIVE deep AS (SELECT id, 0 AS level FROM inventory.package WHERE delivery_id = ?::uuid AND inside_id IS NULL AND archived_at IS NULL
                        UNION ALL SELECT p.id, d.level + 1 FROM inventory.package p JOIN deep d ON p.inside_id = d.id WHERE p.archived_at IS NULL AND d.level < 20) SELECT id FROM deep ORDER BY level DESC, id""", delivery).getValues(0, UUID.class)) weigh(id);
        } finally {
            weighing.remove();
        }
    }

    private void weigh(UUID id) {
            var row = db.fetchSingle("""
                    SELECT coalesce(p.weighed, coalesce(p.empty_weight, 0) + coalesce(l.weight, 0) + coalesce(i.weight, 0)), p.weighed IS NULL AND (coalesce(l.unknown, false) OR coalesce(i.unknown, false)),
                           coalesce(p.length * p.width * p.height / 1000, coalesce(l.volume, 0) + coalesce(i.volume, 0)), p.weight, p.volume, p.most_weight, p.number
                      FROM inventory.package p
                      LEFT JOIN LATERAL (SELECT sum(c.weight * inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)) AS weight, bool_or(c.weight IS NULL) AS unknown, sum(c.volume * inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)) AS volume
                                           FROM inventory.package_line l JOIN catalogue.item c ON c.id = l.item_id WHERE l.parent_id = p.id) l ON true
                      LEFT JOIN LATERAL (SELECT sum(weight) AS weight, bool_or(weight IS NULL) AS unknown, sum(volume) AS volume FROM inventory.package WHERE inside_id = p.id AND archived_at IS NULL) i ON true
                     WHERE p.id = ?::uuid""", id);
            var weight = row.get(1, Boolean.class) ? null : row.get(0, BigDecimal.class).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
            var volume = row.get(2, BigDecimal.class).signum() == 0 ? null : row.get(2, BigDecimal.class).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
            var most = row.get(5, BigDecimal.class);
            if (most != null && weight != null && weight.compareTo(most) > 0)
                throw Problem.invalid(row.get(6, String.class) + " would weigh " + companies.get().number(weight) + " kg, and it can carry " + companies.get().number(most) + " kg.");
            if (!same(weight, row.get(3, BigDecimal.class)) || !same(volume, row.get(4, BigDecimal.class))) {
                var values = new HashMap<String, Object>();
                values.put("weight", weight);
                values.put("volume", volume);
                records.getObject().set(PACKAGE, id, values, "weighed");
            }
    }

    private static boolean same(BigDecimal a, BigDecimal b) { return a == null || b == null ? a == b : a.compareTo(b) == 0; }

    private static String size(BigDecimal length, BigDecimal width, BigDecimal height) {
        return length == null || width == null || height == null ? null : length.stripTrailingZeros().toPlainString() + " x " + width.stripTrailingZeros().toPlainString() + " x " + height.stripTrailingZeros().toPlainString() + " cm";
    }

    View view(UUID delivery) {
        var doc = records.getObject().get(Inventory.DELIVERY, delivery);
        Actor.current().require(PACKAGE + ".view");
        var contents = new HashMap<UUID, List<Content>>();
        db.fetch("""
                SELECT l.parent_id, l.item_id, c.name, l.quantity, l.unit_id, u.symbol FROM inventory.package_line l JOIN inventory.package p ON p.id = l.parent_id JOIN catalogue.item c ON c.id = l.item_id
                  JOIN catalogue.unit u ON u.id = coalesce(l.unit_id, c.unit_id) WHERE p.delivery_id = ?::uuid ORDER BY l.position""", delivery)
                .forEach(r -> contents.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(new Content(r.get(1, UUID.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, UUID.class), r.get(5, String.class))));
        var packages = db.fetch("SELECT id, number, kind, state, inside_id, weight, volume, length, width, height FROM inventory.package WHERE delivery_id = ?::uuid AND archived_at IS NULL ORDER BY number", delivery)
                .map(r -> new Pack(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class),
                        size(r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class)), contents.getOrDefault(r.get(0, UUID.class), List.of())));
        var left = new ArrayList<Content>();
        left(delivery, null).forEach((item, quantity) -> {
            if (quantity.signum() <= 0) return;
            var row = db.fetchSingle("SELECT c.name, u.symbol FROM catalogue.item c JOIN catalogue.unit u ON u.id = c.unit_id WHERE c.id = ?::uuid", item);
            left.add(new Content(item, row.get(0, String.class), quantity, null, row.get(1, String.class)));
        });
        return new View(companies.get().name(), doc.text("address"), doc.labels().get("contactId"), doc.text("number"), doc.text("orderNumber"), doc.text("reference"), packages, left);
    }

    /** One more package with everything that is not in one yet. */
    UUID packRest(UUID delivery, String kind) {
        records.getObject().get(Inventory.DELIVERY, delivery);
        var lines = new ArrayList<Map<String, Object>>();
        left(delivery, null).forEach((item, quantity) -> { if (quantity.signum() > 0) lines.add(new HashMap<>(Map.of("itemId", item, "quantity", quantity))); });
        if (lines.isEmpty()) throw Problem.conflict("Everything is already in a package.");
        return records.getObject().create(PACKAGE, new HashMap<>(Map.of("deliveryId", delivery, "kind", kind == null ? "BOX" : kind, "lines", lines)));
    }

    @Configuration
    static class Types {

        @Bean NumberSeries packageNumbers() { return new NumberSeries("PKG", "Packages"); }

        @Bean
        RecordType stockPackage(Packages packages, DSLContext db) {
            return new RecordType(PACKAGE, "Package", "Packages", "inventory.package", "number",
                    Field.text("number", "Number").asReadOnly().searchable(), Field.choice("kind", "Kind", "BOX", "Box", "BAG", "Bag", "CRATE", "Crate", "ROLL", "Roll", "PALLET", "Pallet", "CONTAINER", "Container", "OTHER", "Other").startingWith("BOX").asRequired(),
                    Field.choice("state", "State", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(), Field.link("deliveryId", "Delivery", Inventory.DELIVERY).asRequired(), Field.link("insideId", "Stands in", PACKAGE),
                    Field.lines("lines", "What is in it", "inventory.package_line", Field.link("itemId", "Item", Catalogue.ITEM).choosingFrom("kind=GOODS").asRequired(), Field.link("unitId", "Unit", Catalogue.UNIT), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired()),
                    Field.of("emptyWeight", "Weight when empty, in kg", Kind.DECIMAL).hiddenInList(), Field.of("mostWeight", "Carries at most, in kg", Kind.DECIMAL).hiddenInList(), Field.of("weighed", "Weight on the scale, in kg", Kind.DECIMAL).hiddenInList(),
                    Field.of("length", "Length in cm", Kind.DECIMAL).hiddenInList(), Field.of("width", "Width in cm", Kind.DECIMAL).hiddenInList(), Field.of("height", "Height in cm", Kind.DECIMAL).hiddenInList(),
                    Field.of("weight", "Weight in kg", Kind.DECIMAL).asReadOnly(), Field.of("volume", "Volume in litres", Kind.DECIMAL).asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-number").beforeSave(packages::check).afterSave(r -> packages.refresh(r.link("deliveryId")))
                    .lockedWhen(r -> "CLOSED".equals(r.text("state")) ? Optional.of("This package is closed. Open it to change it.") : Optional.empty())
                    .beforeArchive(r -> {
                        if (db.fetchOne("SELECT 1 FROM inventory.package WHERE inside_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.invalid("Take out the packages that stand in it first.");
                        if (r.get("insideId") != null) throw Problem.invalid("Take it out of the package it stands in first.");
                    })
                    .action(new Action("close", "Close", PACKAGE + ".edit", false, r -> "OPEN".equals(r.text("state")), r -> packages.state(r, "CLOSED")))
                    .action(new Action("open", "Open again", PACKAGE + ".edit", false, r -> "CLOSED".equals(r.text("state")), r -> packages.state(r, "OPEN")));
        }
    }

    void state(Rec r, String state) {
        if (state.equals("CLOSED") && r.lines("lines").isEmpty() && db.fetchOne("SELECT 1 FROM inventory.package WHERE inside_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) == null) throw Problem.invalid("There is nothing in it.");
        records.getObject().set(PACKAGE, r.id(), Map.of("state", state), state.equals("CLOSED") ? "closed" : "opened");
    }

    @RestController
    static class Web {
        record Rest(String kind) {}
        record Made(UUID id) {}

        private final Packages packages;

        Web(Packages packages) { this.packages = packages; }

        @GetMapping("/api/inventory/deliveries/{id}/packages")
        @Transactional(readOnly = true)
        public View view(@PathVariable UUID id) { return packages.view(id); }

        @PostMapping("/api/inventory/deliveries/{id}/packages")
        @Transactional
        public Made rest(@PathVariable UUID id, @RequestBody Rest rest) { return new Made(packages.packRest(id, rest.kind())); }
    }
}
