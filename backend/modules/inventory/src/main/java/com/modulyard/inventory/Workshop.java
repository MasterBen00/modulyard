package com.modulyard.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Stock for making things: materials go into work, and products come out of it. The value of goods in work stands on its own
 * account until it leaves again. Call it inside a transaction, after locking your own record. It checks no permission. All amounts
 * are in the item's own unit.
 */
public interface Workshop {

    /** What the movements and the journal entry point to. */
    record Doc(String type, UUID id, String number, LocalDate date) {}
    /** @param lots only these batches or serial numbers, or empty for any */
    record Need(UUID line, UUID item, BigDecimal quantity, List<String> lots) {}
    /** @param owner set for goods that belong to somebody else, which have no value here */
    record Moved(UUID line, UUID item, UUID lot, String lotNumber, UUID owner, BigDecimal quantity, BigDecimal value) {}

    /** Waits until nobody else works on these items. */
    void lock(Collection<UUID> items);

    /** Keeps free stock for these lines, on top of what is kept already, up to each quantity. @return what is still missing, for each line */
    Map<UUID, BigDecimal> reserve(Doc holder, UUID warehouse, List<Need> needs);

    /** Gives everything free that is kept for this holder. */
    void release(UUID holder, UUID warehouse);

    /** Takes materials into work: what was kept for the line first. Stops with a problem when there is not enough. */
    List<Moved> use(Doc doc, UUID warehouse, List<Need> needs);

    /** Puts materials that were not needed back, at the value given. */
    void giveBack(Doc doc, UUID warehouse, List<Moved> goods);

    /**
     * Brings products out of work.
     * @param lots one number for a batch, one for each piece with serial numbers. A batch without a number gets the document's
     * @param hold whether they wait for a quality check
     */
    List<Moved> make(Doc doc, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots, LocalDate expiresOn, BigDecimal value, boolean hold);

    /** Takes what a receipt just brought to the place where goods wait for a check. */
    List<Moved> holdReceived(Doc receipt, UUID item);

    /** Goods that waited for a check can be sold and used again. */
    void accept(Doc doc, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots);

    /** Throws goods away that waited for a check. */
    void scrap(Doc doc, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots);

    /** Takes goods that waited for a check back into work. */
    List<Moved> rework(Doc doc, UUID warehouse, UUID line, UUID item, BigDecimal quantity, List<String> lots);

    /** Keeps free stock apart until somebody checked it. */
    List<Moved> hold(Doc doc, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots);

    /**
     * Adds to what products cost after they were made, or takes it off. The part that belongs to products that left already goes to
     * the cost of sales.
     * @param made how many this document made in all
     */
    void correctCost(Doc doc, UUID item, BigDecimal made, BigDecimal amount);

    String tracking(UUID item);

    /** What one costs today. */
    BigDecimal unitCost(UUID item);

    /** The account with the value of goods in work, or null when the company does not do its accounting here. */
    UUID workAccount();
}
