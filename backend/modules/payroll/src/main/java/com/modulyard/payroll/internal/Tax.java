package com.modulyard.payroll.internal;

import com.modulyard.platform.Formula;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Income tax of one person for one year. Only arithmetic; the figures come from a dated tax rule. */
final class Tax {

    /** @param width how much income the band holds, or null for the rest */
    record Band(BigDecimal width, BigDecimal percent) {}
    /**
     * @param exemptDivisor 3 makes one third of the pay tax-free, or null for nothing
     * @param minimum least tax of anybody who has to pay tax
     * @param rebateIncome percent of the taxable income, and rebateInvested percent of what was invested; the lowest of these and rebateMost is taken off
     */
    record Rule(BigDecimal exemptDivisor, BigDecimal exemptMost, List<Band> bands, BigDecimal minimum, BigDecimal minimumNew, BigDecimal rebateIncome, BigDecimal rebateInvested, BigDecimal rebateMost) {}
    record InBand(BigDecimal income, BigDecimal percent, BigDecimal tax) {}
    /** @param rebate already limited to the tax there is */
    record Year(BigDecimal pay, BigDecimal exempt, BigDecimal taxable, BigDecimal free, List<InBand> bands, BigDecimal gross, BigDecimal rebate, BigDecimal minimum, BigDecimal tax) {}

    private Tax() {}

    static BigDecimal exempt(Rule rule, BigDecimal pay) {
        if (rule.exemptDivisor() == null) return BigDecimal.ZERO;
        var part = pay.divide(rule.exemptDivisor(), Formula.EXACT);
        return (rule.exemptMost() == null ? part : part.min(rule.exemptMost())).setScale(6, RoundingMode.HALF_UP);
    }

    /** @param pay all taxable pay of the year; @param free the first part of the taxable income without tax */
    static Year year(Rule rule, BigDecimal pay, BigDecimal free, BigDecimal invested, boolean newTaxpayer, int decimals) {
        pay = pay.max(BigDecimal.ZERO);
        var exempt = exempt(rule, pay);
        return of(rule, pay, exempt, pay.subtract(exempt), free, invested, newTaxpayer, decimals);
    }

    static Year of(Rule rule, BigDecimal pay, BigDecimal exempt, BigDecimal taxable, BigDecimal free, BigDecimal invested, boolean newTaxpayer, int decimals) {
        var left = taxable.subtract(free).max(BigDecimal.ZERO);
        var bands = new ArrayList<InBand>();
        var gross = BigDecimal.ZERO;
        boolean pays = left.signum() > 0;
        for (var band : rule.bands()) {
            if (left.signum() <= 0) break;
            var income = band.width() == null ? left : left.min(band.width());
            var tax = income.multiply(band.percent()).movePointLeft(2);
            bands.add(new InBand(income, band.percent(), tax));
            gross = gross.add(tax);
            left = left.subtract(income);
        }
        var rebate = BigDecimal.ZERO;
        if (rule.rebateInvested() != null && invested != null) {
            rebate = invested.multiply(rule.rebateInvested()).movePointLeft(2);
            if (rule.rebateIncome() != null) rebate = rebate.min(taxable.multiply(rule.rebateIncome()).movePointLeft(2));
            if (rule.rebateMost() != null) rebate = rebate.min(rule.rebateMost());
            rebate = rebate.min(gross);
        }
        var least = newTaxpayer && rule.minimumNew() != null ? rule.minimumNew() : rule.minimum();
        var minimum = pays && least != null ? least : BigDecimal.ZERO;
        return new Year(pay, exempt, taxable, free, bands, gross, rebate, minimum, gross.subtract(rebate).max(minimum).setScale(decimals, RoundingMode.HALF_UP));
    }

    /** What to withhold now, so that the rest is spread evenly and the last pay of the year brings it to exactly the yearly tax. Below zero gives tax back. */
    static BigDecimal now(BigDecimal yearly, BigDecimal withheld, int periodsLeft, int decimals) {
        return yearly.subtract(withheld).divide(BigDecimal.valueOf(periodsLeft), decimals, RoundingMode.HALF_UP);
    }
}
