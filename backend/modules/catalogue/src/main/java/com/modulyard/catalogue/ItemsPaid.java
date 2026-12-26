package com.modulyard.catalogue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Told whenever it changes what a customer has paid in full on one invoice or till receipt. It says how things are now, not what changed:
 * an invoice whose payment was undone is told again with no lines, and one with a part credited with the rest. Listen without throwing,
 * as the payment happens in the same transaction.
 *
 * @param source the first receipt when goods came back
 */
public record ItemsPaid(UUID contact, String type, UUID source, String number, LocalDate date, List<Line> lines) {

    public record Line(UUID item, BigDecimal quantity) {}
}
