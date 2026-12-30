package com.modulyard.accounting;

import com.modulyard.catalogue.ItemLookup;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Which account the sales or purchases of an item belong to. The item's own choice comes first, then its parent's, then its category's. */
@Component
public class ItemAccounts {

    private final DSLContext db;
    private final ItemLookup items;
    private final Ledger ledger;
    private final org.springframework.beans.factory.ObjectProvider<PurchaseAccounts> choosers;

    ItemAccounts(DSLContext db, ItemLookup items, Ledger ledger, org.springframework.beans.factory.ObjectProvider<PurchaseAccounts> choosers) {
        this.choosers = choosers;
        this.db = db;
        this.items = items;
        this.ledger = ledger;
    }

    @Transactional(readOnly = true)
    public Optional<UUID> chosen(ItemLookup.Info item, boolean sales) {
        var column = sales ? "sales_account_id" : "purchase_account_id";
        var ids = new ArrayList<UUID>(List.of(item.id()));
        if (item.variantOf() != null) ids.add(item.variantOf());
        ids.addAll(items.categoryAndAbove(item.category()));
        return Optional.ofNullable(db.fetchOne("SELECT " + column + " FROM accounting.item_accounts WHERE archived_at IS NULL AND " + column + " IS NOT NULL AND coalesce(item_id, category_id) = ANY(?::uuid[])"
                + " ORDER BY array_position(?::uuid[], coalesce(item_id, category_id)) LIMIT 1", ids.toArray(UUID[]::new), ids.toArray(UUID[]::new))).map(r -> r.get(0, UUID.class));
    }

    /** @param item null for a line of text */
    @Transactional(readOnly = true)
    public UUID purchase(ItemLookup.Info item) {
        if (item == null) return ledger.account("PURCHASES");
        return chosen(item, false).or(() -> choosers.orderedStream().map(c -> c.accountFor(item)).flatMap(Optional::stream).findFirst()).orElseGet(() -> ledger.account("PURCHASES"));
    }

    @Transactional(readOnly = true)
    public UUID sales(ItemLookup.Info item) {
        return item == null ? ledger.account("SALES") : chosen(item, true).orElseGet(() -> ledger.account("SALES"));
    }
}
