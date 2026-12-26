package com.modulyard.accounting;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** The arithmetic of one document line. Each line is rounded once, and totals add up the rounded lines. */
public final class Sums {

    private Sums() {}

    /** @param shown what the line shows; @param net before tax */
    public record Line(BigDecimal shown, BigDecimal net, BigDecimal tax) {}

    public static Line line(BigDecimal quantity, BigDecimal price, BigDecimal discount, BigDecimal percent, boolean included, int decimals) {
        var full = quantity.multiply(price);
        if (discount != null) full = full.subtract(full.multiply(discount).movePointLeft(2));
        var shown = full.setScale(decimals, RoundingMode.HALF_UP);
        if (percent == null || percent.signum() == 0) return new Line(shown, shown, BigDecimal.ZERO.setScale(decimals));
        if (!included) return new Line(shown, shown, shown.multiply(percent).movePointLeft(2).setScale(decimals, RoundingMode.HALF_UP));
        var tax = shown.multiply(percent).divide(percent.add(BigDecimal.valueOf(100)), decimals, RoundingMode.HALF_UP);
        return new Line(shown, shown.subtract(tax), tax);
    }

    /** The difference that makes a total end on a whole step, such as 1 or 0.05. */
    public static BigDecimal rounding(BigDecimal total, BigDecimal step) {
        if (step == null) return BigDecimal.ZERO;
        return total.divide(step, 0, RoundingMode.HALF_UP).multiply(step).subtract(total);
    }
}
