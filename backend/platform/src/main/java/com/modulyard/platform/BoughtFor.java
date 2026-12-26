package com.modulyard.platform;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Something a purchase can be for, such as a project. A module gives one bean for each kind; the purchasing module, when there is one, adds a field for it. */
public interface BoughtFor {

    enum Kind { PROJECT, ASSET, SALES_ORDER }

    /** @param quantity what is still missing, in the item's own unit */
    record Need(UUID item, BigDecimal quantity) {}

    Kind kind();

    /** The key of the record type. */
    String type();

    String title();

    /** The budget label its costs go to, or null. */
    default UUID label(UUID id) { return null; }

    /** What it still needs, whether that is bought already or not. */
    default List<Need> needs(UUID id) { return List.of(); }

    /** Where a supplier can send goods for it without them passing by. @param place the warehouse that counts them, or null for the usual one */
    record Straight(UUID contact, String name, String address, UUID place) {}

    /** @param lots batch or serial numbers, or empty */
    record Brought(UUID item, BigDecimal quantity, List<String> lots) {}

    /** Null when goods for it always come to us first, or when it waits for none. */
    default Straight straight(UUID id) { return null; }

    /** A supplier brought these to the customer. They were just counted in, and are now to be counted out for it. @param document the receipt */
    default void brought(UUID id, String document, UUID documentId, List<Brought> goods) {}

    /** Who hears that everything bought for it is here, or null. */
    default UUID person(UUID id) { return null; }
}
