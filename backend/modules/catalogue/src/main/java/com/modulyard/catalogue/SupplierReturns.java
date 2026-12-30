package com.modulyard.catalogue;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Sends received goods back on the order they came with. The purchasing module provides it. Checks no permission. */
public interface SupplierReturns {

    /**
     * Sends goods back at once and asks for the credit.
     * @param quantity in the item's own unit
     * @return false when these goods did not come on an order, or it does not have so many any more
     */
    boolean sendBack(UUID receipt, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots, String reference);
}
