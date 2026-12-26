package com.modulyard.accounting;

import com.modulyard.catalogue.ItemLookup;
import java.util.Optional;
import java.util.UUID;

/** Lets another module choose where the cost of a bought item goes, such as stock. Provide it as a bean. */
public interface PurchaseAccounts {
    Optional<UUID> accountFor(ItemLookup.Info item);
}
