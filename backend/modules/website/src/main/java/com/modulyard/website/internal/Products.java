package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Rules for products, coupons and ways of delivery. */
@Component
class Products {

    private final DSLContext db;
    private final ItemLookup items;
    private final Pages pages;
    private final Shop shop;
    private final History history;
    private final ObjectProvider<Records> records;

    Products(DSLContext db, ItemLookup items, Pages pages, Shop shop, History history, ObjectProvider<Records> records) {
        this.db = db;
        this.items = items;
        this.pages = pages;
        this.shop = shop;
        this.history = history;
        this.records = records;
    }

    void check(Draft d) {
        if (d.get("itemId") == null) return;
        var item = items.get(d.link("itemId"));
        if (item.variantOf() != null) d.problem("itemId", "This is a variant. Choose the item it belongs to, and customers can choose the variant.");
        UUID self = d.isNew() ? null : d.before().id();
        if (!d.isNew() && !d.before().link("itemId").equals(d.link("itemId"))) d.problem("itemId", "Make a new product for another item.");
        if (db.fetchOne("SELECT 1 FROM website.product WHERE item_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", item.id(), self) != null) d.problem("itemId", "This item is in the store already, or in the store's archive.");
        if (d.link("sellerId") != null) {
            if (item.stocked()) d.problem("itemId", "We do not have the goods of a seller in stock. Choose an item of the kind Not counted in stock.");
            d.setIfEmpty("sellerStock", BigDecimal.ZERO);
            if (d.number("sellerStock").signum() < 0) d.problem("sellerStock", "This cannot be below zero.");
            if (d.yes("online") && db.fetchOne("SELECT 1 FROM website.seller WHERE id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL LIMIT 1", d.link("sellerId")) == null) d.problem("online", "This seller may not sell now.");
        } else d.set("sellerStock", null);
        if (!d.isNew() && !java.util.Objects.equals(d.before().link("sellerId"), d.link("sellerId")) && db.fetchOne("SELECT 1 FROM website.seller_order_item WHERE product_id = ?::uuid LIMIT 1", self) != null) d.problem("sellerId", "This was sold already. Make a new product instead.");
        d.setIfEmpty("name", item.name());
        var address = Words.address(d.text("address") == null ? d.text("name") : d.text("address"));
        if (address.isEmpty()) {
            d.problem("address", "Give this an address, such as blue-cup.");
            return;
        }
        if (d.text("address") == null) {
            var plain = address;
            for (int n = 2; taken(address, self); n++) address = plain + "-" + n;
        } else if (taken(address, self)) d.problem("address", "Another product has this address.");
        d.set("address", address);
        if (d.yes("online")) {
            if (!item.state().equals("ACTIVE")) d.problem("online", "The item is not active in the catalogue.");
            else if (noPrice(item.id())) d.problem("online", "Give the item a sales price first.");
        }
        var seen = new HashSet<Object>();
        for (int i = 0; i < d.lines("related").size(); i++) {
            var other = d.lines("related").get(i).get("productId");
            if (other != null && (other.equals(self) || !seen.add(other))) d.problem("related." + i + ".productId", other.equals(self) ? "This is the product itself." : "This is here twice.");
        }
        if (!d.isNew() && !d.before().text("address").equals(address) && d.before().yes("online")) {
            pages.moved("/product/" + d.before().text("address"), "/product/" + address, null);
            for (var site : db.fetch("SELECT id FROM website.other_site WHERE archived_at IS NULL").getValues(0, UUID.class)) pages.moved("/product/" + d.before().text("address"), "/product/" + address, site);
        }
    }

    private boolean taken(String address, UUID self) { return db.fetchOne("SELECT 1 FROM website.product WHERE address = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", address, self) != null; }

    private boolean noPrice(UUID item) {
        var many = db.fetch("SELECT id FROM catalogue.item WHERE variant_of_id = ?::uuid AND archived_at IS NULL AND state = 'ACTIVE'", item).getValues(0, UUID.class);
        return (many.isEmpty() ? List.of(item) : many).stream().allMatch(i -> shop.price(i, BigDecimal.ONE, null) == null);
    }

    void saved(Rec product) {
        var category = items.get(product.link("itemId")).category();
        if (product.yes("online") && category != null) shop.addresses(category);
    }

    List<UUID> pictures(UUID product) {
        records.getObject().get(PRODUCT, product);
        return Arrays.asList(db.fetchSingle("SELECT pictures FROM website.product WHERE id = ?::uuid", product).get(0, UUID[].class));
    }

    /** @param pictures in the order they are shown; the first one is also on the cards */
    void pictures(UUID product, List<UUID> pictures) {
        records.getObject().lock(PRODUCT, product);
        if (pictures.size() > 12) throw Problem.invalid("Use at most 12 pictures.");
        var all = pictures.stream().distinct().toArray(UUID[]::new);
        if (db.fetchSingle("SELECT count(*)::int FROM website.picture WHERE id = ANY(?::uuid[])", (Object) all).get(0, Integer.class) != all.length) throw Problem.invalid("Upload the picture again.");
        db.execute("UPDATE website.product SET pictures = ?::uuid[], updated_at = now() WHERE id = ?::uuid", all, product);
        history.add(PRODUCT, product, "pictures changed");
    }

    void checkCoupon(Draft d) {
        if (d.text("code") != null) d.set("code", d.text("code").strip().toUpperCase(Locale.ROOT));
        if (d.text("code") != null && !d.text("code").matches("[A-Z0-9-]{3,30}")) d.problem("code", "Use 3 to 30 letters, digits and dashes.");
        else if (d.text("code") != null && db.fetchOne("SELECT 1 FROM website.coupon WHERE code = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("code"), d.isNew() ? null : d.before().id()) != null) d.problem("code", "There is a coupon with this code already, maybe in the archive.");
        d.setIfEmpty("used", 0);
        var value = d.number("value");
        if ("DELIVERY".equals(d.text("kind"))) d.set("value", null);
        else if (value == null || value.signum() <= 0) d.problem("value", "Enter how much it takes off.");
        else if ("PERCENT".equals(d.text("kind")) && value.compareTo(BigDecimal.valueOf(100)) > 0) d.problem("value", "This cannot be more than 100%.");
        if (d.number("least") != null && d.number("least").signum() < 0) d.problem("least", "This cannot be below zero.");
        if (d.get("mostUses") instanceof Integer n && n < 1) d.problem("mostUses", "Enter at least 1, or leave it empty.");
        LocalDate from = d.date("startsOn"), to = d.date("endsOn");
        if (from != null && to != null && to.isBefore(from)) d.problem("endsOn", "This is before the first day.");
    }

    void checkWay(Draft d) {
        d.setIfEmpty("charge", BigDecimal.ZERO);
        d.setIfEmpty("sort", 0);
        if (d.number("charge").signum() < 0) d.problem("charge", "This cannot be below zero.");
        if (d.number("freeFrom") != null && d.number("freeFrom").signum() < 0) d.problem("freeFrom", "This cannot be below zero.");
        if ("COLLECT".equals(d.text("kind"))) {
            d.set("places", null);
            d.set("byDrivers", false);
            if (d.text("place") == null) d.problem("place", "Say where customers collect their order.");
        } else d.set("place", null);
        PickUp.check(d);
    }

    /** Puts many items in the store at once. @return how many were new */
    int addAll(List<UUID> chosen, boolean online) {
        if (chosen == null || chosen.isEmpty() || chosen.size() > 500) throw Problem.invalid("Choose between 1 and 500 items.");
        int added = 0;
        for (var item : new java.util.LinkedHashSet<>(chosen)) {
            var info = items.get(item);
            if (info.variantOf() != null || db.fetchOne("SELECT 1 FROM website.product WHERE item_id = ?::uuid LIMIT 1", item) != null) continue;
            records.getObject().create(PRODUCT, Map.of("itemId", item, "online", online && info.state().equals("ACTIVE") && !noPrice(item)));
            added++;
        }
        return added;
    }
}
