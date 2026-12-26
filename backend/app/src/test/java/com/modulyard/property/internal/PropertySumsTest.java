package com.modulyard.property.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PropertySumsTest {

    private static BigDecimal n(String text) { return new BigDecimal(text); }
    private static LocalDate d(String text) { return LocalDate.parse(text); }

    @Test
    void theRestOfRoundingGoesToThoseWhoLostMost() {
        assertThat(Split.of(n("100"), List.of(n("1"), n("1"), n("1")), 2)).containsExactly(n("33.34"), n("33.33"), n("33.33"));
        assertThat(Split.of(n("10"), List.of(n("1"), n("0"), n("2")), 2)).containsExactly(n("3.33"), n("0.00"), n("6.67"));
        assertThat(Split.of(n("1000"), List.of(n("55.5"), n("60"), n("84.5")), 0)).containsExactly(n("278"), n("300"), n("422"));
    }

    @Test
    void partsAlwaysAddUp() {
        var random = new Random(7);
        for (int round = 0; round < 2000; round++) {
            int decimals = random.nextInt(4);
            var amount = BigDecimal.valueOf(1 + random.nextInt(9_999_999), decimals);
            var weights = Stream.generate(() -> BigDecimal.valueOf(random.nextInt(5000), 2)).limit(1 + random.nextInt(40)).toList();
            if (weights.stream().allMatch(w -> w.signum() == 0)) continue;
            var parts = Split.of(amount, weights, decimals);
            assertThat(parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(amount);
            for (int i = 0; i < parts.size(); i++) assertThat(parts.get(i).signum()).isGreaterThanOrEqualTo(0).isLessThanOrEqualTo(weights.get(i).signum());
        }
    }

    @Test
    void aLeaseFromTheLastDayKeepsItsDay() {
        var found = Periods.of(d("2026-01-31"), 1, false, d("2026-01-31"), null, d("2026-04-30"));
        assertThat(found.stream().map(p -> p.from() + " " + p.to())).containsExactly("2026-01-31 2026-02-27", "2026-02-28 2026-03-30", "2026-03-31 2026-04-29", "2026-04-30 2026-05-30");
        assertThat(found).allMatch(p -> p.days() == p.of());
    }

    @Test
    void partMonthsAreBilledByDay() {
        var found = Periods.of(d("2026-04-11"), 1, true, d("2026-04-11"), d("2026-06-15"), d("2026-12-31"));
        assertThat(found.stream().map(p -> p.part(n("3000"), 2).toPlainString())).containsExactly("2000.00", "3000", "1500.00");
        // One that began before this app only bills from the day it was asked to.
        assertThat(Periods.of(d("2020-03-05"), 3, false, d("2026-06-05"), null, d("2026-07-01")).stream().map(p -> p.from() + " " + p.to())).containsExactly("2026-06-05 2026-09-04");
    }
}
