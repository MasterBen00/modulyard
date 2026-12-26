package com.modulyard.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Sales orders for modules that sell in their own way, such as the online store. Checks no permission. */
public interface OrderDesk {

    /** @param item or null for something like a delivery charge; @param unit null for the item's own unit; @param discount in percent, or null */
    record Line(UUID item, UUID unit, String description, BigDecimal quantity, BigDecimal price, BigDecimal discount, UUID taxGroup) {}
    /** @param warehouse or null for the usual one */
    record Ask(UUID contact, LocalDate date, boolean taxIncluded, UUID warehouse, String address, String reference, String note, List<Line> lines, LocalDate promisedOn) {}
    /** @param byStock some of it is delivered by the stock module; @param missing items that are not in stock in full */
    record Placed(UUID id, String number, BigDecimal total, boolean byStock, Set<UUID> missing) {}
    /** @param left how many the customer has and could send back */
    record Bought(UUID line, UUID item, String description, BigDecimal quantity, BigDecimal price, BigDecimal discount, BigDecimal amount, BigDecimal tax, BigDecimal delivered, BigDecimal returned, BigDecimal left) {}

    /**
     * Makes and confirms an order at exactly these prices. The seller already decided about credit and discounts, so nobody is asked
     * to approve. Stock is put aside before this returns, so whoever looks at {@code missing} in the same transaction can trust it.
     */
    Placed place(Ask ask);

    /** Gives back the stock. Stops with a problem when something was delivered already. */
    void cancel(UUID order);

    /** Posts an invoice for everything that may be billed now. @return null when there is nothing */
    UUID bill(UUID order);

    List<Bought> lines(UUID order);

    /** Asks for a return, which the staff receive and check. @param quantities by order line; @param reason BROKEN, WRONG, LATE, NOT_NEEDED or OTHER */
    UUID askReturn(UUID order, Map<UUID, BigDecimal> quantities, String reason, String note);
}
