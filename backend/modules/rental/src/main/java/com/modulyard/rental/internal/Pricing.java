package com.modulyard.rental.internal;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One rule for every price. The rented time is covered from its start with blocks of a month, a week, a day or an hour, laid end to end.
 * A block that has started counts in full. Of all the ways to cover the time, the cheapest is charged.
 * A block has the price of the season on the day it starts. Days, weeks and months end at the same clock time, so a day is a day
 * when the clocks change too; hours are real hours, and a run of them keeps the season it started in for up to a day. Nothing here is rounded, and nothing here reads or writes the database.
 */
final class Pricing {

    /** The longest time that can be priced. */
    static final int MOST_DAYS = 1830;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);

    enum Per { MONTH("month"), WEEK("week"), DAY("day"), HOUR("hour");
        final String word;
        Per(String word) { this.word = word; }
        String count(long n) { return n + " " + word + (n == 1 ? "" : "s"); }
    }

    record Season(String name, LocalDate from, LocalDate to, boolean everyYear) {
        boolean on(LocalDate day) {
            if (!everyYear) return !day.isBefore(from) && !day.isAfter(to);
            if (ChronoUnit.DAYS.between(from, to) >= 365) return true;
            MonthDay a = MonthDay.from(from), b = MonthDay.from(to), d = MonthDay.from(day);
            return a.isAfter(b) ? !d.isBefore(a) || !d.isAfter(b) : !d.isBefore(a) && !d.isAfter(b);
        }
    }
    /** @param season null for the normal price */
    record Price(Per per, BigDecimal price, Season season) {}

    /** One or more blocks of the same length and price that follow each other. */
    record Block(Per per, long count, BigDecimal price, String season, ZonedDateTime from, ZonedDateTime to) {
        BigDecimal amount() { return price.multiply(BigDecimal.valueOf(count)); }
        String text() { return per.count(count) + (season == null ? "" : " (" + season + ")") + ", " + from.format(WHEN) + " to " + to.format(WHEN); }
    }

    private record Step(Per per, long count, Price price, int next) {}

    private Pricing() {}

    static BigDecimal total(List<Block> blocks) { return blocks.stream().map(Block::amount).reduce(BigDecimal.ZERO, BigDecimal::add); }

    /** Hours that have started. */
    static long hours(ZonedDateTime from, ZonedDateTime to) { return Math.ceilDiv(Duration.between(from, to).toSeconds(), 3600L); }

    /** Days that have started, each ending at the clock time it began. */
    static int days(ZonedDateTime from, ZonedDateTime to) {
        int days = (int) ChronoUnit.DAYS.between(from.toLocalDate(), to.toLocalDate());
        return from.plusDays(days).toInstant().isBefore(to.toInstant()) ? days + 1 : days;
    }

    /** The price of a season that has one for this length; the first in the list when seasons overlap; else the normal one. */
    static Price on(List<Price> prices, Per per, LocalDate day) {
        Price normal = null;
        for (var p : prices) {
            if (p.per() != per) continue;
            if (p.season() == null) { if (normal == null) normal = p; }
            else if (p.season().on(day)) return p;
        }
        return normal;
    }

    /** @return the blocks in order, or null when the prices cannot cover this time */
    static List<Block> cheapest(List<Price> prices, ZonedDateTime from, ZonedDateTime to) {
        int days = days(from, to);
        if (!to.toInstant().isAfter(from.toInstant()) || days > MOST_DAYS) throw new IllegalArgumentException("Between one moment and " + MOST_DAYS + " days");
        var cost = new BigDecimal[days + 1];
        var blocks = new long[days + 1];
        var steps = new Step[days + 1];
        cost[days] = BigDecimal.ZERO;
        for (int i = days - 1; i >= 0; i--) {
            var at = from.plusDays(i);
            for (var per : Per.values()) {
                var price = on(prices, per, at.toLocalDate());
                if (price == null) continue;
                int next = Math.min(days, switch (per) {
                    case MONTH -> i + month(from.toLocalDate(), at.toLocalDate());
                    case WEEK -> i + 7;
                    default -> i + 1;
                });
                if (cost[next] == null) continue;
                long count = per == Per.HOUR ? hours(at, next == days ? to : from.plusDays(next)) : 1;
                var sum = cost[next].add(price.price().multiply(BigDecimal.valueOf(count)));
                // The same price with fewer blocks reads better. Longer lengths are tried first.
                int better = cost[i] == null ? -1 : sum.compareTo(cost[i]);
                if (better > 0 || better == 0 && blocks[next] + count >= blocks[i]) continue;
                cost[i] = sum;
                blocks[i] = blocks[next] + count;
                steps[i] = new Step(per, count, price, next);
            }
        }
        if (cost[0] == null) return null;
        var found = new ArrayList<Block>();
        for (int i = 0; i < days; i = steps[i].next()) {
            var s = steps[i];
            var start = from.plusDays(i);
            var end = switch (s.per()) {
                case MONTH -> from.plusDays(i + month(from.toLocalDate(), start.toLocalDate()));
                case WEEK -> from.plusDays(i + 7);
                case DAY -> from.plusDays(i + 1);
                case HOUR -> start.plusHours(s.count());
            };
            var season = s.price().season() == null ? null : s.price().season().name();
            var last = found.isEmpty() ? null : found.getLast();
            if (last != null && last.per() == s.per() && last.price().compareTo(s.price().price()) == 0 && java.util.Objects.equals(last.season(), season)) {
                found.set(found.size() - 1, new Block(s.per(), last.count() + s.count(), last.price(), season, last.from(), end));
            } else found.add(new Block(s.per(), s.count(), s.price().price(), season, start, end));
        }
        return found;
    }

    /** The days in a month that starts here. Months that follow each other from the 31st keep to the end of each month. */
    private static int month(LocalDate first, LocalDate at) {
        long months = ChronoUnit.MONTHS.between(first.withDayOfMonth(1), at.withDayOfMonth(1));
        var next = first.plusMonths(months).equals(at) ? first.plusMonths(months + 1) : at.plusMonths(1);
        return (int) ChronoUnit.DAYS.between(at, next);
    }
}
