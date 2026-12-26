package com.modulyard.accounting.internal;

import com.modulyard.accounting.Sums;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AccountingSumsTest {

    private static BigDecimal n(String text) { return new BigDecimal(text); }

    @Test
    void taxIsAddedOrTakenOutAndRoundedOnce() {
        assertThat(Sums.line(n("3"), n("33.33"), n("10"), n("15"), false, 2)).isEqualTo(new Sums.Line(n("89.99"), n("89.99"), n("13.50")));
        assertThat(Sums.line(n("1"), n("115"), null, n("15"), true, 2)).isEqualTo(new Sums.Line(n("115.00"), n("100.00"), n("15.00")));
        assertThat(Sums.line(n("1"), n("99.99"), null, n("7.5"), true, 2)).isEqualTo(new Sums.Line(n("99.99"), n("93.01"), n("6.98")));
        assertThat(Sums.line(n("1"), n("100"), null, null, true, 0).tax()).isEqualTo(n("0"));
        assertThat(Sums.rounding(n("103.48"), n("1"))).isEqualByComparingTo("-0.48");
        assertThat(Sums.rounding(n("103.48"), n("0.05"))).isEqualByComparingTo("0.02");
        assertThat(Sums.rounding(n("103.48"), null)).isEqualByComparingTo("0");
    }

    @Test
    void amountsAreWrittenInWords() {
        assertThat(Words.amount(n("12345678.50"), "BDT", true)).isEqualTo("BDT One crore twenty-three lakh forty-five thousand six hundred seventy-eight and 50/100 only");
        assertThat(Words.amount(n("12345678"), "GBP", false)).isEqualTo("GBP Twelve million three hundred forty-five thousand six hundred seventy-eight only");
        assertThat(Words.amount(n("0.05"), "GBP", false)).isEqualTo("GBP Zero and 5/100 only");
        assertThat(Words.amount(n("100000"), "BDT", true)).isEqualTo("BDT One lakh only");
        assertThat(Words.amount(n("1200000000"), "BDT", true)).isEqualTo("BDT One hundred twenty crore only");
        assertThat(Words.amount(n("1000019"), "JPY", false)).isEqualTo("JPY One million nineteen only");
    }
}
