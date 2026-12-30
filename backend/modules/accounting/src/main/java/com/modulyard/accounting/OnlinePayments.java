package com.modulyard.accounting;

import java.math.BigDecimal;
import java.util.UUID;

/** Lets customers pay on the page of the payment service the company connected. Checks no permission. */
public interface OnlinePayments {

    /**
     * @param subject see {@link OnlineSubject#key}; @param id which one of them; @param amount in the company's own currency
     * @param about what the customer reads on the page, such as "Invoice INV-1"
     * @param back the full address of ours where the customer returns to, whether they paid or not
     * @param minutes how long the page may be used, or null for a day; @param save whether later payments may be taken from the same card
     */
    record Ask(String subject, UUID id, UUID contact, BigDecimal amount, String about, String email, String back, Integer minutes, boolean save) {}

    /** Whether a payment service is connected and customers may use it. */
    boolean ready();

    /** Opens a page, or gives the open one for the same amount. Waits for the service, so not inside a transaction. @return its address */
    String start(Ask ask);

    /** OPEN while a page may still be paid, PENDING while a bank works on it, which can take days, and NONE otherwise. */
    enum State { NONE, OPEN, PENDING }

    State state(String subject, UUID id);

    /** Asks the service again soon what became of the pages for this. The subject hears when it was paid. */
    void ask(String subject, UUID id);

    /** Something was paid with a card that was saved before. Keeps it, so that it is found again in what the service sends to the bank. */
    void charged(String subject, UUID id, UUID contact, BigDecimal amount, String about, String payment, UUID receipt);

    /** Asks the service to give back what this receipt brought in. The subject hears when it is done. @return false when it was not paid online */
    boolean refund(UUID receipt, BigDecimal amount, String reason);
}
