package com.modulyard.inventory;

import java.math.BigDecimal;
import java.util.UUID;

/** Another module that will bring in or take out stock, such as production. Provide it as a bean. Amounts are in the item's own unit. */
public interface StockPlans {

    /** @param warehouse one warehouse, or null for all */
    BigDecimal incoming(UUID item, UUID warehouse);

    BigDecimal outgoing(UUID item, UUID warehouse);

    /** Whether we make this item ourselves, so nobody is asked to buy it. */
    boolean made(UUID item);
}
