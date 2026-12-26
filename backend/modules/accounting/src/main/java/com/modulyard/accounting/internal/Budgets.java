package com.modulyard.accounting.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

final class Budgets {

    private Budgets() {}

    /** How much of the time has passed: every month counts the same, and a day is a part of its month. */
    static BigDecimal part(LocalDate from, LocalDate end, LocalDate to) {
        return months(from, to.plusDays(1)).divide(months(from, end.plusDays(1)), MathContext.DECIMAL64);
    }

    private static BigDecimal months(LocalDate from, LocalDate until) {
        long whole = ChronoUnit.MONTHS.between(from, until);
        var at = from.plusMonths(whole);
        return BigDecimal.valueOf(whole).add(BigDecimal.valueOf(ChronoUnit.DAYS.between(at, until)).divide(BigDecimal.valueOf(ChronoUnit.DAYS.between(at, from.plusMonths(whole + 1))), MathContext.DECIMAL64));
    }
}
