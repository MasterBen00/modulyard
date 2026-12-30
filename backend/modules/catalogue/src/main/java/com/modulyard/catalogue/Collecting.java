package com.modulyard.catalogue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Orders from elsewhere that customers pick up in the shop. A module with such orders provides one, and the till uses it. */
public interface Collecting {

    /** @param ready since when the goods lie ready, or null; @param toPay zero when it is paid already; @param comes the time the customer chose, or null */
    record Order(UUID id, String type, String number, String customer, String phone, LocalDate date, LocalDate ready, BigDecimal total, BigDecimal toPay, List<String> goods, String note, java.time.OffsetDateTime comes) {}

    /** The record type of its orders. */
    String type();

    /** @param text a part of the number or name, or empty for all; those with a time first, then those that are ready */
    List<Order> waiting(String text);

    /** Locks the order. Fails when it cannot be collected any more. */
    Order need(UUID id);

    /** The customer has the goods. @param account where the money went, or null when nothing was left to pay */
    void collected(UUID id, UUID account, String method);
}
