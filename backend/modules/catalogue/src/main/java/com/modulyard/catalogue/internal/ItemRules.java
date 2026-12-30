package com.modulyard.catalogue.internal;

import com.modulyard.catalogue.ItemUse;
import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class ItemRules {

    private final DSLContext db;
    private final ObjectProvider<ItemUse> uses;

    ItemRules(DSLContext db, ObjectProvider<ItemUse> uses) {
        this.db = db;
        this.uses = uses;
    }

    void check(Draft draft) {
        var id = draft.isNew() ? null : draft.before().id();
        for (var field : List.of("salesPrice", "cost")) {
            if (draft.number(field) != null && draft.number(field).signum() < 0) draft.problem(field, "This cannot be below zero.");
        }
        if (draft.get("code") != null && exists("SELECT EXISTS (SELECT 1 FROM catalogue.item WHERE lower(code) = lower(?) AND id IS DISTINCT FROM ?::uuid)", draft.text("code"), id)) {
            draft.problem("code", "Another item already has this code.");
        }
        if (draft.get("warrantyMonths") instanceof Integer n && (n < 0 || n > 1200)) draft.problem("warrantyMonths", "Enter between 0 and 1200 months.");
        if (draft.number("preorderMost") != null && draft.number("preorderMost").signum() <= 0) draft.problem("preorderMost", "Enter more than 0, or nothing for no limit.");
        if (id != null && id.equals(draft.link("replacedById"))) draft.problem("replacedById", "Choose another item.");
        checkPacks(draft, id);
        checkOptions(draft);
        checkParts(draft, id);
        if (id != null && unitsChanged(draft) && uses.stream().anyMatch(u -> u.used(id))) {
            draft.problem("unitId", "This item is already in use, so its unit and pack sizes cannot change. Add a new pack or a new item instead.");
        }
    }

    private void checkPacks(Draft draft, UUID id) {
        var codes = new HashMap<String, String>();
        if (draft.get("barcode") != null) codes.put(draft.text("barcode"), "barcode");
        var seen = new HashSet<Object>();
        var packs = draft.lines("packs");
        for (int i = 0; i < packs.size(); i++) {
            var pack = packs.get(i);
            var place = "packs." + i + ".";
            if (pack.get("unitId").equals(draft.get("unitId"))) draft.problem(place + "unitId", "This is already the unit the item is counted in.");
            if (!seen.add(pack.get("unitId"))) draft.problem(place + "unitId", "This unit is listed twice.");
            if (pack.get("quantity") == null) pack.put("quantity", factor((UUID) pack.get("unitId"), draft.link("unitId")));
            var quantity = (BigDecimal) pack.get("quantity");
            if (quantity == null) draft.problem(place + "quantity", "Say how many it holds.");
            else if (quantity.signum() <= 0) draft.problem(place + "quantity", "This must be more than zero.");
            var price = (BigDecimal) pack.get("price");
            if (price != null && price.signum() < 0) draft.problem(place + "price", "This cannot be below zero.");
            var code = (String) pack.get("barcode");
            if (code != null && codes.put(code, place + "barcode") != null) draft.problem(place + "barcode", "This barcode is used twice here.");
        }
        codes.forEach((code, place) -> {
            var other = db.fetchOne("SELECT i.name FROM catalogue.barcode b JOIN catalogue.item i ON i.id = b.item_id WHERE b.code = ? AND b.item_id IS DISTINCT FROM ?::uuid LIMIT 1", code, id);
            if (other != null) draft.problem(place, "This barcode already belongs to " + other.get(0, String.class) + ".");
        });
    }

    /** 12 when one unit is defined as twelve of the other, otherwise null. */
    private BigDecimal factor(UUID unit, UUID base) {
        var row = db.fetchOne("SELECT factor FROM catalogue.unit WHERE id = ?::uuid AND base_unit_id = ?::uuid", unit, base);
        return row == null ? null : row.get(0, BigDecimal.class);
    }

    private static void checkOptions(Draft draft) {
        var options = draft.lines("options");
        if (!options.isEmpty() && draft.get("variantOfId") != null) draft.problem("options", "A variant cannot have variants of its own.");
        if (options.size() > 4) draft.problem("options", "Use at most four options.");
        var names = new HashSet<String>();
        for (int i = 0; i < options.size(); i++) {
            if (!names.add(((String) options.get(i).get("name")).toLowerCase(java.util.Locale.ROOT))) draft.problem("options." + i + ".name", "This option is listed twice.");
        }
    }

    private void checkParts(Draft draft, UUID id) {
        var parts = draft.lines("parts");
        boolean bundle = "BUNDLE".equals(draft.text("kind"));
        if (bundle && parts.isEmpty()) draft.problem("parts", "Add what is in this bundle.");
        if (!bundle && !parts.isEmpty()) draft.problem("parts", "Only a bundle can hold other items.");
        for (int i = 0; i < parts.size(); i++) {
            var part = (UUID) parts.get(i).get("itemId");
            if (((BigDecimal) parts.get(i).get("quantity")).signum() <= 0) draft.problem("parts." + i + ".quantity", "This must be more than zero.");
            if (part.equals(id) || exists("SELECT EXISTS (SELECT 1 FROM catalogue.item WHERE id = ?::uuid AND kind = 'BUNDLE')", part)) {
                draft.problem("parts." + i + ".itemId", "A bundle cannot hold another bundle.");
            }
        }
        if (bundle && id != null && exists("SELECT EXISTS (SELECT 1 FROM catalogue.bundle_part WHERE item_id = ?::uuid)", id)) {
            draft.problem("kind", "This item is inside a bundle, so it cannot be one itself.");
        }
    }

    /** Adding a pack is fine. Changing or removing one is not. */
    private static boolean unitsChanged(Draft draft) {
        if (!draft.before().get("unitId").equals(draft.get("unitId"))) return true;
        var now = new HashMap<Object, BigDecimal>();
        for (Map<String, Object> pack : draft.lines("packs")) now.put(pack.get("unitId"), (BigDecimal) pack.get("quantity"));
        return draft.before().lines("packs").stream().anyMatch(p -> {
            var quantity = now.get(p.get("unitId"));
            return quantity == null || quantity.compareTo((BigDecimal) p.get("quantity")) != 0;
        });
    }

    void saveBarcodes(Rec item) {
        var company = Actor.current().requireCompany();
        db.execute("DELETE FROM catalogue.barcode WHERE item_id = ?::uuid", item.id());
        var insert = "INSERT INTO catalogue.barcode (company_id, code, item_id, unit_id, quantity) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?)";
        if (item.get("barcode") != null) db.execute(insert, company, item.get("barcode"), item.id(), item.get("unitId"), BigDecimal.ONE);
        for (var pack : item.lines("packs")) {
            if (pack.get("barcode") != null) db.execute(insert, company, pack.get("barcode"), item.id(), pack.get("unitId"), pack.get("quantity"));
        }
    }

    private boolean exists(String sql, Object... values) {
        return db.fetchSingle(sql, values).get(0, Boolean.class);
    }
}
