package com.modulyard.platform;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Money a module expects to come in or go out, for the cash forecast. A module with such money has a bean of this. */
public interface CashAhead {

    /**
     * @param day   when the money moves
     * @param amount with tax. Above zero comes in, below zero goes out
     */
    record Expected(LocalDate day, BigDecimal amount) {}

    /** For example "Orders to bill". */
    String title();

    /** Without this right the person sees that this part is left out, and no amounts. */
    String permission();

    /** Everything from today to the last day. What should have happened already is given with today. */
    List<Expected> until(LocalDate today, LocalDate last);
}
