package com.modulyard.accounting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Costs that were promised but are not in the books yet, such as orders without a bill. Provide it as a bean, so budgets know. */
public interface MoneySetAside {

    /** @param amount before tax; @param day when the cost is expected */
    record Cost(UUID account, UUID costCentre, LocalDate day, BigDecimal amount) {}

    List<Cost> setAside();
}
