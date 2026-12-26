package com.modulyard.rental.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.rental.internal.Pricing.Per;
import com.modulyard.rental.internal.Pricing.Price;
import com.modulyard.rental.internal.Pricing.Season;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Every number here was worked out by hand. */
class RentalPricingTest {

    private static final ZoneId DHAKA = ZoneId.of("Asia/Dhaka"), LONDON = ZoneId.of("Europe/London");
    private static final List<Price> USUAL = List.of(price(Per.HOUR, "100"), price(Per.DAY, "600"), price(Per.WEEK, "3000"), price(Per.MONTH, "9000"));

    private static BigDecimal n(String n) { return new BigDecimal(n); }
    private static Price price(Per per, String price) { return new Price(per, n(price), null); }
    private static ZonedDateTime at(ZoneId zone, String local) { return ZonedDateTime.of(LocalDateTime.parse(local), zone); }

    /** Such as "3600: 1 week, 1 day". */
    private static String cost(List<Price> prices, ZonedDateTime from, ZonedDateTime to) {
        var blocks = Pricing.cheapest(prices, from, to);
        return Pricing.total(blocks).stripTrailingZeros().toPlainString() + ": " + String.join(", ", blocks.stream().map(b -> b.per().count(b.count()) + (b.season() == null ? "" : " " + b.season())).toList());
    }
    private static String usual(String from, String to) { return cost(USUAL, at(DHAKA, from), at(DHAKA, to)); }

    @Test
    void theCheapestWayToCoverTheTimeIsCharged() {
        assertThat(usual("2026-03-02T10:00", "2026-03-02T13:00")).isEqualTo("300: 3 hours");
        assertThat(usual("2026-03-02T10:00", "2026-03-02T10:01")).isEqualTo("100: 1 hour");
        assertThat(usual("2026-03-02T10:00", "2026-03-02T17:00")).as("7 hours are 700, a day is 600").isEqualTo("600: 1 day");
        assertThat(usual("2026-03-02T10:00", "2026-03-03T10:00")).isEqualTo("600: 1 day");
        assertThat(usual("2026-03-02T10:00", "2026-03-03T10:30")).isEqualTo("700: 1 day, 1 hour");
        assertThat(usual("2026-03-02T10:00", "2026-03-06T10:00")).isEqualTo("2400: 4 days");
        assertThat(usual("2026-03-02T10:00", "2026-03-07T10:00")).as("5 days cost the same as a week").isEqualTo("3000: 1 week");
        assertThat(usual("2026-03-02T10:00", "2026-03-10T10:00")).isEqualTo("3600: 1 week, 1 day");
        assertThat(usual("2026-03-02T10:00", "2026-03-24T10:00")).as("3 weeks and a day are 9600, a month is 9000").isEqualTo("9000: 1 month");
        assertThat(usual("2026-03-02T10:00", "2026-04-04T12:00")).as("a month, 2 days, 2 hours").isEqualTo("10400: 1 month, 2 days, 2 hours");
    }

    @Test
    void monthsFollowTheCalendar() {
        assertThat(usual("2026-01-31T10:00", "2026-02-28T10:00")).isEqualTo("9000: 1 month");
        assertThat(usual("2026-01-31T10:00", "2026-03-31T10:00")).isEqualTo("18000: 2 months");
        assertThat(usual("2024-01-31T10:00", "2024-02-29T10:00")).isEqualTo("9000: 1 month");
        assertThat(usual("2026-01-15T10:00", "2027-01-15T10:00")).isEqualTo("108000: 12 months");
    }

    @Test
    void aBlockHasThePriceOfTheSeasonItStartsIn() {
        var high = new Season("High season", LocalDate.of(2025, 12, 20), LocalDate.of(2026, 1, 5), true);
        var prices = new ArrayList<>(USUAL);
        prices.add(new Price(Per.DAY, n("900"), high));
        assertThat(cost(prices, at(DHAKA, "2026-12-18T10:00"), at(DHAKA, "2026-12-21T10:00"))).as("600 + 600 + 900").isEqualTo("2100: 2 days, 1 day High season");
        assertThat(cost(prices, at(DHAKA, "2027-01-04T10:00"), at(DHAKA, "2027-01-07T10:00"))).as("900 + 900 + 600").isEqualTo("2400: 2 days High season, 1 day");
        assertThat(cost(prices, at(DHAKA, "2026-12-21T10:00"), at(DHAKA, "2026-12-25T10:00"))).as("4 days are 3600. The season has no week price, so the normal one of 3000 counts").isEqualTo("3000: 1 week");
        var once = new Season("Fair", LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 2), false);
        assertThat(once.on(LocalDate.of(2026, 5, 2))).isTrue();
        assertThat(once.on(LocalDate.of(2027, 5, 2))).isFalse();
    }

    @Test
    void aDayIsADayWhenTheClocksChangeAndHoursAreRealHours() {
        // In London 29 March 2026 has 23 hours and 25 October 2026 has 25.
        assertThat(cost(USUAL, at(LONDON, "2026-03-28T10:00"), at(LONDON, "2026-03-29T10:00"))).isEqualTo("600: 1 day");
        assertThat(cost(USUAL, at(LONDON, "2026-10-24T10:00"), at(LONDON, "2026-10-25T10:00"))).isEqualTo("600: 1 day");
        var hours = List.of(price(Per.HOUR, "20"));
        assertThat(cost(hours, at(LONDON, "2026-03-28T10:00"), at(LONDON, "2026-03-29T10:00"))).isEqualTo("460: 23 hours");
        assertThat(cost(hours, at(LONDON, "2026-10-24T10:00"), at(LONDON, "2026-10-25T10:00"))).isEqualTo("500: 25 hours");
        assertThat(cost(hours, at(DHAKA, "2026-03-01T10:00"), at(DHAKA, "2026-03-03T11:00"))).isEqualTo("980: 49 hours");
    }

    @Test
    void withoutAPriceThatFitsThereIsNoPrice() {
        var high = new Season("High season", LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31), false);
        var only = List.of(new Price(Per.DAY, n("900"), high));
        assertThat(Pricing.cheapest(List.of(), at(DHAKA, "2026-03-02T10:00"), at(DHAKA, "2026-03-03T10:00"))).isNull();
        assertThat(Pricing.cheapest(only, at(DHAKA, "2026-07-31T10:00"), at(DHAKA, "2026-08-02T10:00"))).isNull();
        assertThat(cost(only, at(DHAKA, "2026-07-30T10:00"), at(DHAKA, "2026-08-01T10:00"))).isEqualTo("1800: 2 days High season");
    }

    @Test
    void aShorterTimeNeverCostsMoreAndBlocksAlwaysCoverIt() {
        var random = new Random(22);
        var from = at(LONDON, "2026-01-31T10:00");
        var before = BigDecimal.ZERO;
        for (var to = from.plusHours(1); to.isBefore(from.plusDays(120)); to = to.plusHours(1 + random.nextInt(9))) {
            var blocks = Pricing.cheapest(USUAL, from, to);
            assertThat(Pricing.total(blocks)).as(to.toString()).isGreaterThanOrEqualTo(before);
            assertThat(blocks.getFirst().from()).isEqualTo(from);
            for (int i = 1; i < blocks.size(); i++) assertThat(blocks.get(i).from().toInstant()).isEqualTo(blocks.get(i - 1).to().toInstant());
            assertThat(blocks.getLast().to().toInstant()).isAfterOrEqualTo(to.toInstant());
            before = Pricing.total(blocks);
        }
    }

    private static String late(LateFee.Rule rule, String end, String back) { return LateFee.of(rule, at(DHAKA, end), at(DHAKA, back)).amount().stripTrailingZeros().toPlainString(); }

    @Test
    void lateFeesHaveLimits() {
        var hourly = new LateFee.Rule(60, Per.HOUR, n("150"), n("600"), n("1500"));
        assertThat(late(hourly, "2026-03-02T10:00", "2026-03-02T09:00")).isEqualTo("0");
        assertThat(late(hourly, "2026-03-02T10:00", "2026-03-02T11:00")).as("an hour is free").isEqualTo("0");
        assertThat(late(hourly, "2026-03-02T10:00", "2026-03-02T11:01")).as("2 hours have started").isEqualTo("300");
        assertThat(late(hourly, "2026-03-02T10:00", "2026-03-02T15:00")).as("5 hours are 750, a day at most 600").isEqualTo("600");
        assertThat(late(hourly, "2026-03-02T10:00", "2026-03-03T12:00")).as("600 and 2 hours").isEqualTo("900");
        assertThat(late(hourly, "2026-03-02T10:00", "2026-03-06T10:00")).as("4 days are 2400, at most 1500").isEqualTo("1500");
        var fee = LateFee.of(hourly, at(DHAKA, "2026-03-02T10:00"), at(DHAKA, "2026-03-06T10:00"));
        assertThat(fee.steps().stream().map(LateFee.Step::amount).reduce(BigDecimal.ZERO, BigDecimal::add)).as("the steps add up").isEqualByComparingTo(fee.amount());
        var daily = new LateFee.Rule(0, Per.DAY, n("800"), null, null);
        assertThat(late(daily, "2026-03-02T10:00", "2026-03-03T10:01")).isEqualTo("1600");
    }
}
