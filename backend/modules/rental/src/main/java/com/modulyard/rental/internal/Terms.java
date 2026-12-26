package com.modulyard.rental.internal;

import com.modulyard.rental.internal.Pricing.Block;
import com.modulyard.rental.internal.Pricing.Per;
import com.modulyard.rental.internal.Pricing.Price;
import com.modulyard.rental.internal.Pricing.Season;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

/**
 * The prices and rules of one line as they were when the contract was made. They are stored with the contract, so later changes of the price list do not touch it.
 *
 * @param free comes with something else and costs nothing by itself; @param early what happens to the price when it comes back early
 */
record Terms(String item, List<Rate> prices, boolean free, BigDecimal deposit, BigDecimal worth, int prepare, int grace, Per latePer, BigDecimal latePrice, BigDecimal lateMostDay, BigDecimal lateMost, String early, UUID taxGroup, Meter meter, Integer meterFree, BigDecimal meterPrice, BigDecimal fuelPrice, BigDecimal buyPrice, BigDecimal rentCounts) {

    enum Meter {
        KM("km"), MILE("miles"), HOUR("machine hours");
        final String word;
        Meter(String word) { this.word = word; }
    }

    /** Whether we write down what it shows when it leaves and comes back. */
    boolean metered() { return !free && (meter != null || fuelPrice != null); }

    record Rate(Per per, BigDecimal price, String season, LocalDate from, LocalDate to, boolean everyYear) {}

    static boolean clock(String text) { return text != null && text.matches("([01][0-9]|2[0-3]):[0-5][0-9]"); }

    /** @return the blocks for one piece, none when it is free, or null when no price covers this time */
    List<Block> blocks(ZonedDateTime from, ZonedDateTime to) {
        if (free) return List.of();
        return Pricing.cheapest(prices.stream().map(r -> new Price(r.per(), r.price(), r.season() == null ? null : new Season(r.season(), r.from(), r.to(), r.everyYear()))).toList(), from, to);
    }

    LateFee.Fee late(ZonedDateTime end, ZonedDateTime back) {
        return free || latePer == null ? new LateFee.Fee(BigDecimal.ZERO, List.of()) : LateFee.of(new LateFee.Rule(grace, latePer, latePrice, lateMostDay, lateMost), end, back);
    }
}
