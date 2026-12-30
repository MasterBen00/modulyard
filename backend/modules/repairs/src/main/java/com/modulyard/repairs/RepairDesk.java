package com.modulyard.repairs;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** What other modules may ask of the repair shop. */
public interface RepairDesk {

    /** Something the customer agreed to. @param price with tax and with the parts; @param fault from the price list, so its parts are taken from the stock, or null */
    record Extra(String text, BigDecimal price, UUID fault) {}

    /** Writes down a repair that comes later. Nobody gets a mail about it. */
    UUID book(UUID contact, UUID device, List<UUID> faults, String problem, OffsetDateTime comesAt, boolean online);

    /** Moves the time it comes. Does nothing once it is here. */
    void comesAt(UUID job, OffsetDateTime at);

    /** Adds work the customer said yes to, on top of what was agreed before. */
    void add(UUID job, List<Extra> extras, String by);

    /** @return whether work can still be added */
    boolean open(UUID job);

    /** @return the address of the page of this repair for the customer */
    String page(UUID job);

    /** @return KM or MI */
    String distanceUnit();
}
