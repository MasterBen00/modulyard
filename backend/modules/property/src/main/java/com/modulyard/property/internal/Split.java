package com.modulyard.property.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/** Divides money so the parts add up exactly. What rounding leaves goes, one smallest coin each, to those who lost most by it. */
final class Split {

    private Split() {}

    static List<BigDecimal> of(BigDecimal amount, List<BigDecimal> weights, int decimals) {
        var all = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (all.signum() <= 0) throw new IllegalArgumentException("Nobody to share with");
        var parts = new ArrayList<BigDecimal>();
        var lost = new ArrayList<BigDecimal>();
        for (var w : weights) {
            var exact = amount.multiply(w).divide(all, decimals + 12, RoundingMode.HALF_UP);
            var part = exact.setScale(decimals, RoundingMode.DOWN);
            parts.add(part);
            lost.add(exact.subtract(part));
        }
        var coin = BigDecimal.ONE.movePointLeft(decimals);
        int left = amount.subtract(parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).divide(coin, 0, RoundingMode.HALF_UP).intValueExact();
        var order = new ArrayList<>(IntStream.range(0, parts.size()).filter(i -> weights.get(i).signum() > 0).boxed().toList());
        order.sort(Comparator.comparing((Integer i) -> lost.get(i), Collections.reverseOrder()).thenComparing(i -> i));
        for (int i = 0; i < left; i++) {
            int at = order.get(i % order.size());
            parts.set(at, parts.get(at).add(coin));
        }
        return parts;
    }
}
