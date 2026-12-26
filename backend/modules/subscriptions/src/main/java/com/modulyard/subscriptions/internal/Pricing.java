package com.modulyard.subscriptions.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The arithmetic of periods and prices. It reads and writes nothing. */
final class Pricing {

    /** @param upTo the last one this price is for, or null for all the rest */
    record Step(BigDecimal upTo, BigDecimal price) {}
    /** @param base for every period; @param each for one person or unit, unless there are steps; @param unit what is counted */
    record Price(UUID id, UUID plan, int number, String kind, BigDecimal base, BigDecimal each, String unit, BigDecimal included, String stepping, List<Step> steps, BigDecimal setup, String why) {
        /** @param reason why it is another price, such as "with the agreed yearly increase" */
        Price times(BigDecimal factor, int decimals, String reason) {
            if (factor.compareTo(BigDecimal.ONE) == 0) return this;
            return new Price(id, plan, number, kind, grow(base, factor, decimals), grow(each, factor, decimals), unit, included, stepping, steps.stream().map(s -> new Step(s.upTo(), grow(s.price(), factor, decimals))).toList(), setup, why + ", " + reason);
        }
        /** Very small prices, such as for one message, keep more digits than money has. */
        private static BigDecimal grow(BigDecimal price, BigDecimal factor, int decimals) {
            int digits = price.stripTrailingZeros().scale();
            return price.multiply(factor).setScale(digits > decimals ? digits + 1 : decimals, RoundingMode.HALF_UP);
        }
        boolean usage() { return kind.equals("USAGE"); }
        boolean person() { return kind.equals("PERSON"); }
    }
    /** @param from the first one at this price, when there are steps */
    record Part(BigDecimal quantity, BigDecimal price, BigDecimal from, BigDecimal to) {
        BigDecimal amount() { return quantity.multiply(price); }
    }

    private Pricing() {}

    /** Always counted from the first day: 31 January, 28 February, 31 March. */
    static LocalDate start(LocalDate anchor, String unit, int every, int periods) {
        long steps = (long) every * periods;
        return switch (unit) {
            case "DAY" -> anchor.plusDays(steps);
            case "WEEK" -> anchor.plusWeeks(steps);
            case "MONTH" -> anchor.plusMonths(steps);
            case "YEAR" -> anchor.plusYears(steps);
            default -> throw new IllegalArgumentException(unit);
        };
    }

    /** Both days count. */
    static long days(LocalDate from, LocalDate to) { return ChronoUnit.DAYS.between(from, to) + 1; }

    static BigDecimal share(BigDecimal amount, long days, long of, int decimals) {
        return amount.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(of), decimals, RoundingMode.HALF_UP);
    }

    /**
     * What the counted people or units cost. The included ones are taken off first; steps count what is left.
     *
     * @param days how much of the period was used, of how many days. The included ones and the steps shrink with it, rounded up.
     */
    static List<Part> counted(Price price, BigDecimal quantity, long days, long of) {
        var left = quantity.subtract(shrink(price.included(), days, of)).max(BigDecimal.ZERO);
        if (left.signum() == 0) return List.of();
        if (price.stepping().equals("NONE")) return List.of(new Part(left, price.each(), null, null));
        var parts = new ArrayList<Part>();
        var done = BigDecimal.ZERO;
        for (var step : price.steps()) {
            var end = step.upTo() == null ? null : shrink(step.upTo(), days, of);
            boolean last = end == null || left.compareTo(end) <= 0;
            var from = done.add(BigDecimal.ONE);
            if (price.stepping().equals("VOLUME")) {
                if (last) return List.of(new Part(left, step.price(), from, end));
            } else {
                var part = (last ? left : end).subtract(done);
                if (part.signum() > 0) parts.add(new Part(part, step.price(), from, end));
                if (last) return parts;
            }
            done = end;
        }
        return parts;
    }

    static BigDecimal shrink(BigDecimal number, long days, long of) {
        return days >= of ? number : number.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(of), 0, RoundingMode.CEILING);
    }

    /** One period's worth of money, spread over months: a year has 12 months, 52 weeks and 365 days. */
    static BigDecimal monthly(BigDecimal period, String unit, int every, int decimals) {
        var perYear = switch (unit) { case "DAY" -> 365; case "WEEK" -> 52; case "MONTH" -> 12; default -> 1; };
        return period.multiply(BigDecimal.valueOf(perYear)).divide(BigDecimal.valueOf(12L * every), decimals, RoundingMode.HALF_UP);
    }
}
