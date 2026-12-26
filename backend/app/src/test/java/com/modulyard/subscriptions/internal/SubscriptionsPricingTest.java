package com.modulyard.subscriptions.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.subscriptions.internal.Pricing.Price;
import com.modulyard.subscriptions.internal.Pricing.Step;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SubscriptionsPricingTest {

    private static BigDecimal n(String n) { return new BigDecimal(n); }

    private static Price price(String stepping, String included, Step... steps) {
        return new Price(UUID.randomUUID(), UUID.randomUUID(), 1, "USAGE", BigDecimal.ZERO, n("2"), "GB", n(included), stepping, List.of(steps), BigDecimal.ZERO, "");
    }

    private static String cost(Price price, String quantity, long days, long of) {
        return Pricing.counted(price, n(quantity), days, of).stream().map(Pricing.Part::amount).reduce(BigDecimal.ZERO, BigDecimal::add).stripTrailingZeros().toPlainString();
    }

    @Test
    void aMonthThatIsTooShortDoesNotMoveTheDay() {
        assertThat(IntStream.range(0, 5).mapToObj(i -> Pricing.start(LocalDate.of(2026, 1, 31), "MONTH", 1, i).toString())).containsExactly("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30", "2026-05-31");
        assertThat(IntStream.range(0, 5).mapToObj(i -> Pricing.start(LocalDate.of(2024, 2, 29), "YEAR", 1, i).toString())).containsExactly("2024-02-29", "2025-02-28", "2026-02-28", "2027-02-28", "2028-02-29");
        assertThat(Pricing.start(LocalDate.of(2025, 11, 30), "MONTH", 3, 1)).isEqualTo("2026-02-28");
        assertThat(Pricing.start(LocalDate.of(2026, 1, 1), "WEEK", 2, 3)).isEqualTo("2026-02-12");
        assertThat(Pricing.start(LocalDate.of(2026, 1, 1), "DAY", 10, 3)).isEqualTo("2026-01-31");
    }

    @Test
    void stepsCountAsTheySay() {
        var steps = new Step[] {new Step(n("10"), n("5")), new Step(n("20"), n("4")), new Step(null, n("3"))};
        // Volume: the step that is reached counts for all of them.
        assertThat(cost(price("VOLUME", "0", steps), "10", 1, 1)).isEqualTo("50");
        assertThat(cost(price("VOLUME", "0", steps), "11", 1, 1)).isEqualTo("44");
        assertThat(cost(price("VOLUME", "0", steps), "21", 1, 1)).isEqualTo("63");
        // Graduated: each step has its own price.
        assertThat(cost(price("GRADUATED", "0", steps), "10", 1, 1)).isEqualTo("50");
        assertThat(cost(price("GRADUATED", "0", steps), "11", 1, 1)).isEqualTo("54");
        assertThat(cost(price("GRADUATED", "0", steps), "25", 1, 1)).isEqualTo("105");
        // The included ones come off first.
        assertThat(cost(price("GRADUATED", "5", steps), "16", 1, 1)).isEqualTo("54");
        assertThat(cost(price("NONE", "5"), "7.5", 1, 1)).isEqualTo("5");
        assertThat(cost(price("NONE", "5"), "5", 1, 1)).isEqualTo("0");
        // Half of the time has half of the included ones and half of each step.
        assertThat(cost(price("GRADUATED", "10", steps), "16", 15, 30)).isEqualTo("48");
    }

    @Test
    void monthlyIncomeSpreadsEveryPeriod() {
        assertThat(Pricing.monthly(n("1200"), "YEAR", 1, 2)).isEqualByComparingTo("100");
        assertThat(Pricing.monthly(n("300"), "MONTH", 3, 2)).isEqualByComparingTo("100");
        assertThat(Pricing.monthly(n("12"), "WEEK", 1, 2)).isEqualByComparingTo("52");
        assertThat(Pricing.monthly(n("12"), "DAY", 1, 2)).isEqualByComparingTo("365");
    }
}
