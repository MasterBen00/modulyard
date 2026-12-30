package com.modulyard.accounting;

import java.math.BigDecimal;
import java.util.UUID;

/** Something a customer can pay for on the page of the payment service, such as an invoice or an order in the store. Provide it as a bean. */
public interface OnlineSubject {

    /** @param account where the money is until the service sends it to the bank; post the receipt there; @param payRef the card that was saved, or null */
    record Money(UUID payment, UUID contact, BigDecimal amount, UUID account, String number, String payRef) {}

    /** The name given in {@link OnlinePayments.Ask}. */
    String key();

    /**
     * The money is here. Runs once, in the transaction that saves the payment.
     *
     * @return the receipt that was posted, or null when this can no longer be paid; the money is then kept as paid ahead and somebody is told
     */
    UUID paid(UUID id, Money money);

    /** Money was given back through the service. @param receipt the refund that was posted */
    default void refunded(UUID id, UUID receipt, BigDecimal amount) {}

    /** The service said that money could not be given back. */
    default void notRefunded(UUID id, String why) {}
}
