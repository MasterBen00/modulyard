package com.modulyard.rental.internal;

import com.modulyard.rental.internal.Pricing.Per;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * What a late return costs for one piece. Within the free minutes it costs nothing. After them, time counts from the agreed end.
 * An hour or day that has started counts in full. A day never costs more than the most for a day, and everything together never more than the most in total.
 */
final class LateFee {

    /** @param per HOUR or DAY; @param mostDay null for no limit; @param most null for no limit */
    record Rule(int graceMinutes, Per per, BigDecimal price, BigDecimal mostDay, BigDecimal most) {}
    record Step(String text, BigDecimal amount) {}
    record Fee(BigDecimal amount, List<Step> steps) {}

    private LateFee() {}

    static boolean late(int graceMinutes, ZonedDateTime end, ZonedDateTime back) { return back.toInstant().isAfter(end.toInstant().plus(Duration.ofMinutes(graceMinutes))); }

    static Fee of(Rule rule, ZonedDateTime end, ZonedDateTime back) {
        if (!late(rule.graceMinutes(), end, back)) return new Fee(BigDecimal.ZERO, List.of());
        var steps = new ArrayList<Step>();
        var sum = BigDecimal.ZERO;
        int days = Pricing.days(end, back);
        for (int i = 0; i < days; i++) {
            var from = end.plusDays(i);
            var to = end.plusDays(i + 1);
            long count = rule.per() == Per.DAY ? 1 : Pricing.hours(from, back.toInstant().isBefore(to.toInstant()) ? back : to);
            var amount = rule.price().multiply(BigDecimal.valueOf(count));
            boolean limited = rule.mostDay() != null && amount.compareTo(rule.mostDay()) > 0;
            if (limited) amount = rule.mostDay();
            steps.add(new Step("Late day " + (i + 1) + ": " + (rule.per() == Per.DAY ? "a day" : rule.per().count(count)) + " at " + rule.price().toPlainString() + (limited ? ", at most " + rule.mostDay().toPlainString() + " a day" : ""), amount));
            sum = sum.add(amount);
        }
        if (rule.most() != null && sum.compareTo(rule.most()) > 0) {
            steps.add(new Step("Late fees are at most " + rule.most().toPlainString() + " in total", rule.most().subtract(sum)));
            sum = rule.most();
        }
        return new Fee(sum, steps);
    }
}
