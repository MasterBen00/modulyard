package com.modulyard.platform;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Writes in the books what people paid for the company, and that they got it back. Accounting gives the one bean. Without Accounting nothing is written. */
public interface StaffCosts {

    /** @param account the cost account, or null for the usual one; @param label the budget label, or null; @param group used as the label when there is one with this name, or null */
    record Cost(String what, BigDecimal amount, UUID account, UUID label, String group) {}

    /** The key of the record type of accounts. */
    String accountType();

    /** Whether this company keeps its books here. */
    boolean ready();

    /** What is wrong with this account for costs, or null. */
    String problem(UUID account);

    /** The company owes this from now on. It happens in the transaction of the caller, and stops with a clear message when the month is closed. */
    void owe(String type, UUID id, String number, LocalDate on, List<Cost> costs);

    /** What is still owed for this document, or zero when it was never written down. */
    BigDecimal owed(String type, UUID id);

    /** @param from the cash or bank account it was paid from, or null for the usual one; @param cash whether it was paid in cash */
    void paid(String type, UUID id, String number, LocalDate on, UUID from, boolean cash);
}
