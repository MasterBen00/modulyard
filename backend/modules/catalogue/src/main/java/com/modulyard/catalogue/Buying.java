package com.modulyard.catalogue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Lets another part of the app plan what to buy. Provided when the app has purchasing. */
public interface Buying {

    /** @param days from order to arrival, or null when nobody wrote it down */
    record Source(UUID supplier, String name, Integer days) {}
    record Ask(UUID item, UUID warehouse, UUID supplier, BigDecimal quantity, LocalDate neededOn) {}

    /** @param supplier the usual one, or null for the cheapest */
    Optional<Source> source(UUID item, UUID supplier, BigDecimal quantity, LocalDate day);

    /** On orders that nobody placed yet, in the item's own unit. */
    BigDecimal drafted(UUID item, UUID warehouse);

    /** One draft order for each supplier and warehouse. The right to make orders is checked. */
    List<UUID> order(List<Ask> asks);
}
