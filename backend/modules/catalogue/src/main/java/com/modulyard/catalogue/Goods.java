package com.modulyard.catalogue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Moves goods for orders. The stock module provides it. An app without that module has none, and then orders treat goods like any
 * other work. Checks no permission: whoever may confirm an order may cause its delivery.
 */
public interface Goods {

    enum Way { RECEIVE, CUSTOMER_RETURN, DELIVER, SUPPLIER_RETURN }

    /** @param unit a pack of the item, or null for its own unit; @param cost of one of that unit, for goods that come in, or null; @param lots batch or serial numbers, or empty for any */
    record Line(UUID item, UUID unit, BigDecimal quantity, BigDecimal cost, List<String> lots) {
        public Line(UUID item, UUID unit, BigDecimal quantity, BigDecimal cost) { this(item, unit, quantity, cost, List.of()); }
    }
    /** Goods with a batch or serial number. @param expiresOn or null; @param free in the item's own unit; @param held must not be sold, whatever the date */
    record Numbered(UUID itemId, String number, LocalDate expiresOn, BigDecimal free, boolean held) {}
    /** @param warehouse or null for the usual one */
    record Order(Way way, UUID contact, LocalDate date, UUID warehouse, String orderNumber, String reference, String address, boolean urgent, List<Line> lines) {}
    /** @param lines the id of each line, in the same order */
    record Started(String type, UUID id, List<UUID> lines) {}
    /** @param nextOn when more is expected, or null */
    record Level(BigDecimal onHand, BigDecimal available, BigDecimal incoming, LocalDate nextOn) {}
    record Reorder(UUID item, String itemName, UUID warehouse, String warehouseName, UUID supplier, String supplierName, BigDecimal amount) {}

    /** The record type of a warehouse, for a field on an order. */
    String placeType();

    /** Waits until nobody else moves these items, until the end of this transaction. For work with several receipts and deliveries, so that two of them never wait for each other. */
    default void hold(java.util.Collection<UUID> items) {}

    /** Makes a receipt or delivery that still has to be done, and reserves what is there. */
    Started start(Order order);

    /** The items of a delivery that could not be put aside in full, as others have them already. */
    java.util.Set<UUID> missing(String type, UUID id);

    /** Does it at once, exactly as asked. */
    void finish(String type, UUID id);

    /**
     * Does part of a waiting delivery, with goods that came in on this receipt. What is left gets a delivery of its own.
     * @param lines the item, the quantity in its own unit and the numbers
     */
    default void sendOn(UUID receipt, String type, UUID id, List<Line> lines) { throw new UnsupportedOperationException(); }

    /** Gives back what was reserved. Stops with a problem when it was already done. */
    void cancel(String type, UUID id);

    Level level(UUID item, UUID warehouse);

    /** The same for many items at once, for lists. */
    default java.util.Map<UUID, Level> levels(java.util.Collection<UUID> items, UUID warehouse) {
        var all = new java.util.HashMap<UUID, Level>();
        for (var item : items) all.put(item, level(item, warehouse));
        return all;
    }

    /** What is free of many items at once. An item that is not there may be left out. */
    default java.util.Map<UUID, BigDecimal> available(java.util.Collection<UUID> items, UUID warehouse) {
        var all = new java.util.HashMap<UUID, BigDecimal>();
        for (var item : items) all.put(item, level(item, warehouse).available());
        return all;
    }

    /** The items that are followed by batch or serial number: BATCH or SERIAL for each. */
    java.util.Map<UUID, String> tracked();

    /** What is free of an item, or everything with this number. One of both may be null. */
    List<Numbered> numbered(UUID item, String number, UUID warehouse);

    /** The numbers that a finished receipt or delivery moved of an item. */
    List<String> moved(UUID document, UUID item);

    /** Asks one warehouse to send goods to another. Nothing moves before somebody there sends it. @return the transfer */
    UUID ask(UUID from, UUID to, String note, List<Line> lines);

    record ExtraCost(String text, BigDecimal amount) {}

    /** Goods that are still waited for come on another day. */
    default void expect(UUID receipt, LocalDate on) {}

    /**
     * Starts a document that adds freight, duty and the like to the cost of goods. Somebody still looks at it before it counts.
     * @param since leaves out receipts from before this day; @return null when none is left
     */
    default UUID addCosts(List<UUID> receipts, LocalDate since, List<ExtraCost> costs, String note) { return null; }

    List<Reorder> toReorder();

    /** Takes goods out as damaged. */
    void writeOff(UUID warehouse, String note, List<Line> lines);

    /**
     * Published when a receipt or delivery was done or cancelled, inside the same transaction. A listener that fails undoes it.
     * @param restId a new document for what is left, or null
     */
    record Done(String type, UUID id, String number, LocalDate date, boolean cancelled, UUID restId, List<DoneLine> lines) {}
    /** @param quantity in the item's own unit; @param value what these goods cost; @param restLine the line for what is left, or null */
    record DoneLine(UUID line, UUID item, BigDecimal quantity, BigDecimal value, UUID restLine) {}

    /**
     * Published when a courier has a parcel and its number is known, inside the same transaction.
     * @param type and id of the delivery or the order that is inside
     */
    record Sent(String type, UUID id, String courier, String number) {}

    /** A second, still-open delivery is being created inside the same transaction. */
    record Split(String type, UUID original, UUID shipment, List<SplitLine> lines) {}
    /** @param quantity how many moved to the new line, in stock units; @param remaining what stays on the original line */
    record SplitLine(UUID original, UUID line, BigDecimal quantity, BigDecimal remaining) {}
}
