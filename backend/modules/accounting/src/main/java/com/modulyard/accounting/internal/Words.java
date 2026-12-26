package com.modulyard.accounting.internal;

import com.modulyard.platform.Company;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Writes an amount in words, in thousands and millions or in lakh and crore. */
final class Words {

    private static final String[] SMALL = {"", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen",
        "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};

    private Words() {}

    static String amount(BigDecimal amount, String currency, boolean southAsian) {
        int decimals = Company.decimals(currency);
        var rounded = amount.abs().setScale(decimals, RoundingMode.HALF_UP);
        long whole = rounded.longValue();
        int part = rounded.subtract(BigDecimal.valueOf(whole)).movePointRight(decimals).intValue();
        var text = whole == 0 ? "zero" : southAsian ? southAsian(whole) : international(whole);
        return currency + " " + Character.toUpperCase(text.charAt(0)) + text.substring(1) + (part == 0 ? "" : " and %d/%d".formatted(part, BigDecimal.TEN.pow(decimals).intValue())) + " only";
    }

    private static String southAsian(long n) {
        var text = new StringBuilder();
        if (n >= 10_000_000) add(text, southAsian(n / 10_000_000) + " crore");
        n %= 10_000_000;
        if (n >= 100_000) add(text, hundreds((int) (n / 100_000)) + " lakh");
        n %= 100_000;
        if (n >= 1000) add(text, hundreds((int) (n / 1000)) + " thousand");
        add(text, hundreds((int) (n % 1000)));
        return text.toString();
    }

    private static String international(long n) {
        var text = new StringBuilder();
        String[] names = {" trillion", " billion", " million", " thousand", ""};
        long size = 1_000_000_000_000L;
        for (var name : names) {
            if (n >= size) add(text, (size == 1_000_000_000_000L ? n / size >= 1000 ? international(n / size) : hundreds((int) (n / size)) : hundreds((int) (n / size))) + name);
            n %= size;
            size /= 1000;
        }
        return text.toString();
    }

    private static String hundreds(int n) {
        var text = new StringBuilder();
        if (n >= 100) add(text, SMALL[n / 100] + " hundred");
        n %= 100;
        if (n >= 20) add(text, TENS[n / 10] + (n % 10 == 0 ? "" : "-" + SMALL[n % 10]));
        else add(text, SMALL[n]);
        return text.toString();
    }

    private static void add(StringBuilder text, String more) {
        if (more.isEmpty()) return;
        if (!text.isEmpty()) text.append(' ');
        text.append(more);
    }
}
