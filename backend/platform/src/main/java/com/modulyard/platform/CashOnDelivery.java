package com.modulyard.platform;

import java.math.BigDecimal;
import java.util.UUID;

/** Says what a customer still has to pay at the door. Provided by modules that sell with cash on delivery. */
public interface CashOnDelivery {

    /** For the paper that goes with the goods, such as an order or a stock delivery. Zero when nothing is paid at the door. */
    BigDecimal due(String recordType, UUID recordId);
}
