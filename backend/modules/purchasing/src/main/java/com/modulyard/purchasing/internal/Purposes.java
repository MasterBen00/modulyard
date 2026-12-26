package com.modulyard.purchasing.internal;

import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.BoughtFor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.purchasing.Purchasing;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Buying for a project, an asset or a customer order. */
@Component
class Purposes {

    private final List<BoughtFor> all;
    private final DSLContext db;
    private final Notifications notifications;

    Purposes(ObjectProvider<BoughtFor> all, DSLContext db, Notifications notifications) {
        this.all = all.stream().sorted(java.util.Comparator.comparing(BoughtFor::kind)).toList();
        this.db = db;
        this.notifications = notifications;
    }

    static String field(BoughtFor.Kind kind) {
        return switch (kind) { case PROJECT -> "projectId"; case ASSET -> "assetId"; case SALES_ORDER -> "salesOrderId"; };
    }

    static String column(BoughtFor.Kind kind) {
        return switch (kind) { case PROJECT -> "project_id"; case ASSET -> "asset_id"; case SALES_ORDER -> "sales_order_id"; };
    }

    List<Field> fields() { return all.stream().map(b -> Field.link(field(b.kind()), "For " + b.title().toLowerCase(java.util.Locale.ROOT), b.type()).hiddenInList()).toList(); }

    BoughtFor of(String type) { return all.stream().filter(b -> b.type().equals(type)).findFirst().orElseThrow(Problem::notFound); }

    void check(Draft draft) {
        var used = all.stream().filter(b -> draft.get(field(b.kind())) != null).toList();
        if (used.size() > 1) draft.problem(field(used.get(1).kind()), "Choose one thing this is for. Make another order for the rest.");
        // Its budget label comes along, so the costs land where they belong.
        if (used.size() == 1) draft.setIfEmpty("costCentreId", used.getFirst().label(draft.link(field(used.getFirst().kind()))));
    }

    /** Whether a supplier can bring goods to a customer in this app. */
    boolean straight() { return all.stream().anyMatch(b -> b.kind() == BoughtFor.Kind.SALES_ORDER); }

    void checkStraight(Draft draft) {
        if (!straight()) return;
        if (draft.get("salesOrderId") == null || !Boolean.TRUE.equals(draft.get("straight"))) {
            draft.set("straight", false);
            draft.set("shipTo", null);
            return;
        }
        var where = sales().straight(draft.link("salesOrderId"));
        if (where == null) {
            draft.problem("straight", "This customer order waits for no goods. Confirm it first.");
            return;
        }
        draft.set("warehouseId", where.place());
        draft.setIfEmpty("shipTo", where.address() == null || where.address().isBlank() ? where.name() : where.name() + "\n" + where.address());
    }

    BoughtFor sales() { return all.stream().filter(b -> b.kind() == BoughtFor.Kind.SALES_ORDER).findFirst().orElseThrow(); }

    void copy(Rec from, Map<String, Object> to) {
        for (var b : all) if (from.get(field(b.kind())) != null) to.put(field(b.kind()), from.get(field(b.kind())));
    }

    /** Whoever waits for these goods hears it once the last open order for them is here. */
    void arrived(Rec order) {
        for (var b : all) {
            if (order.get(field(b.kind())) == null) continue;
            var id = order.link(field(b.kind()));
            var person = b.person(id);
            if (person == null || db.fetchOne("SELECT 1 FROM purchasing.purchase_order WHERE " + column(b.kind()) + " = ?::uuid AND id <> ?::uuid AND state IN ('DRAFT', 'WAITING', 'ORDERED') AND archived_at IS NULL LIMIT 1", id, order.id()) != null) continue;
            notifications.send(Notifications.Kind.ALERT, List.of(person), "Everything bought for this is here. The last order was " + order.text("number") + ".", b.type(), id);
        }
    }

    @RestController
    static class Web {

        /** @param total before tax */
        record Bought(UUID id, String number, String supplier, String state, LocalDate date, LocalDate expectedOn, BigDecimal total) {}
        /** @param missing what nobody ordered yet; @param free what is in stock and promised to nobody, or null without a stock module */
        record Need(UUID item, String name, String unit, BigDecimal needed, BigDecimal ordered, BigDecimal missing, BigDecimal free, UUID supplier, String supplierName, BigDecimal price) {}
        record View(List<Bought> orders, BigDecimal total, List<Need> needs, boolean straight) {}
        record Take(UUID item, UUID supplier, BigDecimal amount) {}
        record TakeAll(List<Take> rows, Boolean straight) {}
        /** @param straight a supplier may send goods to the customer */
        record Made(int orders) {}

        private final Purposes purposes;
        private final DSLContext db;
        private final Records records;
        private final Orders orders;
        private final SupplierPrices prices;
        private final ItemLookup items;
        private final ObjectProvider<Goods> goods;
        private final Company.Current companies;

        Web(Purposes purposes, DSLContext db, Records records, Orders orders, SupplierPrices prices, ItemLookup items, ObjectProvider<Goods> goods, Company.Current companies) {
            this.purposes = purposes;
            this.db = db;
            this.records = records;
            this.orders = orders;
            this.prices = prices;
            this.items = items;
            this.goods = goods;
            this.companies = companies;
        }

        @GetMapping("/api/purchasing/bought-for/{type}/{id}")
        @Transactional(readOnly = true)
        public View view(@PathVariable String type, @PathVariable UUID id) {
            // Showing every order for it takes the right to see every order.
            if (!Actor.current().scopeOf(Purchasing.ORDER + ".view").filter(s -> s == com.modulyard.platform.Scope.ALL).isPresent() && !Actor.current().everything()) throw Problem.notAllowed("You may not see all purchase orders.");
            var what = purposes.of(type);
            records.get(type, id);
            var column = column(what.kind());
            var bought = db.resultQuery("SELECT o.id, o.number, c.name, o.state, o.date, o.expected_on, o.net FROM purchasing.purchase_order o JOIN contacts.contact c ON c.id = o.contact_id WHERE o." + column + " = ?::uuid AND o.archived_at IS NULL AND o.state <> 'CANCELLED' ORDER BY o.date DESC, o.number DESC LIMIT 200", id)
                    .fetch(r -> new Bought(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, LocalDate.class), r.get(6, BigDecimal.class)));
            var needs = new ArrayList<Need>();
            for (var need : what.needs(id)) {
                var item = items.get(need.item());
                // Goods that came in for it are still missing at the customer, so all that was ordered counts, less what went back.
                var ordered = db.fetchSingle("""
                        SELECT coalesce(sum((l.quantity - coalesce(l.returned, 0)) * coalesce(p.quantity, 1)), 0) FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id LEFT JOIN catalogue.item_pack p ON p.parent_id = l.item_id AND p.unit_id = l.unit_id
                         WHERE o.archived_at IS NULL AND o.state <> 'CANCELLED' AND l.item_id = ?::uuid AND o.""" + column + " = ?::uuid", need.item(), id).get(0, BigDecimal.class);
                var missing = need.quantity().subtract(ordered).max(BigDecimal.ZERO);
                var found = prices.find(null, need.item(), null, missing.signum() == 0 ? need.quantity() : missing, companies.get().today());
                var supplier = found.map(SupplierPrices.Found::contact).orElse(null);
                needs.add(new Need(need.item(), item.name(), db.fetchSingle("SELECT name FROM catalogue.unit WHERE id = ?::uuid", item.unit()).get(0, String.class), need.quantity(), ordered, missing,
                        goods.getIfAvailable() == null ? null : goods.getObject().level(need.item(), null).available(), supplier, supplier == null ? null : db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", supplier).get(0, String.class), found.map(SupplierPrices.Found::price).orElse(null)));
            }
            return new View(bought, bought.stream().map(Bought::total).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add), needs, goods.getIfAvailable() != null && what.straight(id) != null);
        }

        /** One draft order for each supplier. */
        @PostMapping("/api/purchasing/bought-for/{type}/{id}")
        @Transactional
        public Made buy(@PathVariable String type, @PathVariable UUID id, @RequestBody TakeAll all) {
            Actor.current().require(Purchasing.ORDER + ".create");
            var what = purposes.of(type);
            records.get(type, id);
            if (all.rows() == null || all.rows().isEmpty()) throw Problem.invalid("Choose what to order first.");
            var bySupplier = new LinkedHashMap<UUID, List<Map<String, Object>>>();
            for (var row : all.rows()) {
                if (row.supplier() == null) throw Problem.invalid("Choose a supplier for everything you want to order.");
                if (row.item() == null || row.amount() == null || row.amount().signum() <= 0) throw Problem.invalid("Each amount must be more than zero.");
                bySupplier.computeIfAbsent(row.supplier(), s -> new ArrayList<>()).add(Map.of("itemId", row.item(), "quantity", row.amount()));
            }
            bySupplier.forEach((supplier, lines) -> orders.start(supplier, Boolean.TRUE.equals(all.straight()) ? Map.of(field(what.kind()), id, "ownerId", Actor.current().userId(), "straight", true) : Map.of(field(what.kind()), id, "ownerId", Actor.current().userId()), lines));
            return new Made(bySupplier.size());
        }
    }
}
