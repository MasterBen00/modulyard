package com.modulyard.catalogue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Gift cards for modules that sell in their own way, such as the online store. The till provides them. Checks no permission. */
public interface GiftCards {

    record Card(String code, BigDecimal balance, LocalDate expiresOn) {}

    /** The item that stands for a gift card on orders, or null when they are not set up. Its variants are cards of other values. */
    UUID item();

    /** Locks the card. Stops with a problem in words for a customer when it is not known, blocked or too old. */
    Card look(String code);

    /**
     * Makes a card with a new code. The value moves from the sales account of the item to what is owed on cards, so an invoice with
     * the item on it comes out right.
     * @param source such as an order number
     */
    Card sell(BigDecimal value, UUID contact, String source);

    /** Pays with a card. The contact then has this much paid ahead, in the name of the document. @return the entry in the books */
    UUID pay(String code, BigDecimal amount, UUID contact, String type, UUID id, String number);

    /** Puts money back on a card, also when it is blocked or too old by now. @param entry what {@link #pay} answered */
    void giveBack(String code, BigDecimal amount, UUID entry, String source);

    /** The sale is off: what is left on the card is gone. */
    void withdraw(String code, String source);
}
