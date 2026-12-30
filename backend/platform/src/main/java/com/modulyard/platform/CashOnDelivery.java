package com.modulyard.platform;

import java.math.BigDecimal;
import java.util.UUID;

/** Says what a customer still has to pay at the door. Provided by modules that sell with cash on delivery. */
public interface CashOnDelivery {

    /** For the paper that goes with the goods, such as an order or a stock delivery. Zero when nothing is paid at the door. */
    BigDecimal due(String recordType, UUID recordId);

    /** Whether the money for this paper was written down already, so it must not be booked a second time. */
    default boolean settled(String recordType, UUID recordId) { return false; }

    /**
     * The money arrived at the office. Runs with the rights of the module.
     * @param account where it is now; @return the payment that was booked, or null when this is not about a sale of this module
     */
    default UUID received(String recordType, UUID recordId, BigDecimal amount, UUID account) { return null; }
}
