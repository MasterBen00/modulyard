package com.modulyard.assets.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/** The sums behind depreciation. Nothing here reads or saves. */
final class Depreciation {

    /**
     * @param value what the asset is worth when depreciation starts; @param residual it never goes below this
     * @param days true to count the first and last month by days, false to count the first month in full
     */
    record Plan(String method, BigDecimal value, BigDecimal residual, LocalDate from, boolean days, int months, BigDecimal ratePercent, int decimals) {}
    /** @param left the book value after it */
    record Entry(YearMonth month, BigDecimal amount, BigDecimal left) {}

    private static final BigDecimal YEAR = BigDecimal.valueOf(12), HUNDRED = BigDecimal.valueOf(100);
    private static final MathContext EXACT = MathContext.DECIMAL128;

    private Depreciation() {}

    /** Every month from the first to the last. The last one is what is left, so the end is exactly the residual value. */
    static List<Entry> schedule(Plan p) {
        var found = new ArrayList<Entry>();
        var rest = p.value().subtract(p.residual());
        if (rest.signum() <= 0) return found;
        var full = p.method().equals("DECLINING") ? declining(p) : straight(rest, p.months());
        var month = YearMonth.from(p.from());
        // By days, a month of the asset's life lies in two calendar months: this part of it in the first.
        var part = p.days() ? BigDecimal.valueOf(month.lengthOfMonth() - p.from().getDayOfMonth() + 1).divide(BigDecimal.valueOf(month.lengthOfMonth()), EXACT) : BigDecimal.ONE;
        int count = full.size() + (part.compareTo(BigDecimal.ONE) < 0 ? 1 : 0);
        for (int i = 0; i < count && rest.signum() > 0; i++) {
            var amount = i < full.size() ? full.get(i).multiply(part, EXACT) : BigDecimal.ZERO;
            if (i > 0) amount = amount.add(full.get(i - 1).multiply(BigDecimal.ONE.subtract(part), EXACT), EXACT);
            amount = i == count - 1 ? rest : amount.setScale(p.decimals(), RoundingMode.HALF_UP).min(rest);
            rest = rest.subtract(amount);
            found.add(new Entry(month.plusMonths(i), amount, p.residual().add(rest)));
        }
        return found;
    }

    private static List<BigDecimal> straight(BigDecimal all, int months) {
        var one = all.divide(BigDecimal.valueOf(months), EXACT);
        return new ArrayList<>(java.util.Collections.nCopies(months, one));
    }

    /** Each year takes the rate of the book value at its start. Once spreading the rest evenly takes at least as much, it stays with that. */
    private static List<BigDecimal> declining(Plan p) {
        var all = new ArrayList<BigDecimal>();
        var book = p.value();
        while (all.size() < p.months()) {
            int left = p.months() - all.size();
            var even = book.subtract(p.residual()).divide(BigDecimal.valueOf(left), EXACT);
            var byRate = book.multiply(p.ratePercent()).divide(HUNDRED, EXACT).divide(YEAR, EXACT);
            if (even.compareTo(byRate) >= 0) {
                all.addAll(java.util.Collections.nCopies(left, even));
                break;
            }
            for (int i = 0; i < Math.min(12, left); i++) all.add(byRate);
            book = book.subtract(byRate.multiply(BigDecimal.valueOf(Math.min(12, left))));
            if (book.compareTo(p.residual()) <= 0) break;
        }
        return all;
    }

    /** All depreciation there should be after this much use. */
    static BigDecimal byUse(BigDecimal all, BigDecimal used, BigDecimal life, int decimals) {
        if (used.compareTo(life) >= 0) return all;
        return used.signum() <= 0 ? BigDecimal.ZERO : all.multiply(used).divide(life, decimals, RoundingMode.HALF_UP).min(all);
    }

    /** The part of a month's amount that belongs to the days before the asset left. */
    static BigDecimal until(BigDecimal amount, LocalDate from, LocalDate left, int decimals) {
        var month = YearMonth.from(left);
        int first = YearMonth.from(from).equals(month) ? from.getDayOfMonth() : 1;
        int days = month.lengthOfMonth() - first + 1, used = Math.max(0, left.getDayOfMonth() - first);
        return amount.multiply(BigDecimal.valueOf(used)).divide(BigDecimal.valueOf(days), decimals, RoundingMode.HALF_UP);
    }
}
