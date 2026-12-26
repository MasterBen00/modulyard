package com.modulyard.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PlanSumsTest {

    private static LocalDate day(String text) { return text == null ? null : LocalDate.parse(text); }
    private static String next(String start, String every, String last, String end) { return String.valueOf(Repeats.next(day(start), every, day(last), day(end))); }

    @Test
    void theLastDayOfAMonthComesBackAfterAShortMonth() {
        assertThat(next("2026-01-31", "MONTH", null, null)).isEqualTo("2026-01-31");
        assertThat(next("2026-01-31", "MONTH", "2026-01-31", null)).isEqualTo("2026-02-28");
        assertThat(next("2026-01-31", "MONTH", "2026-02-28", null)).isEqualTo("2026-03-31");
        assertThat(next("2026-01-31", "QUARTER", "2026-01-31", null)).isEqualTo("2026-04-30");
        assertThat(next("2024-02-29", "YEAR", "2024-02-29", null)).isEqualTo("2025-02-28");
        assertThat(next("2026-01-31", "MONTH", "2026-02-28", "2026-03-30")).isEqualTo("null");
    }

    @Test
    void everyMonthOfABudgetCountsTheSame() {
        var from = day("2026-01-01");
        var end = day("2026-12-31");
        assertThat(Budgets.part(from, end, day("2026-02-28"))).isCloseTo(Budgets.part(from, end, day("2026-01-31")).multiply(java.math.BigDecimal.TWO), org.assertj.core.data.Offset.offset(new java.math.BigDecimal("0.000000001")));
        assertThat(Budgets.part(from, end, end)).isEqualByComparingTo("1");
        assertThat(Budgets.part(from, end, day("2026-04-15"))).isBetween(new java.math.BigDecimal("0.29"), new java.math.BigDecimal("0.292"));
    }
}
