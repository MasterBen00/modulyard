package com.modulyard.payroll.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Everything on one payslip and everything it was worked out from, copied at that moment. It explains itself without looking anything
 * up, so it still says the same after a contract, a rate or an attendance was changed.
 */
record Slip(Person person, String currency, LocalDate from, LocalDate to, List<Part> parts, List<Item> lines, TaxNote tax, List<Loan> loans, List<Claim> claims, List<Input> inputs, Sums sums) {

    static final String EARNING = "EARNING", DEDUCTION = "DEDUCTION", EMPLOYER = "EMPLOYER", STEP = "STEP";
    /** Where a line comes from. */
    static final String PAY = "PAY", ARREARS = "ARREARS", INPUT = "INPUT", TAX = "TAX", LOAN = "LOAN", CLAIM = "CLAIM";

    record Person(String code, String name, String position, String department, LocalDate joinedOn, LocalDate leftOn) {}
    /** One contract in the period. @param values every figure its formulas could use */
    record Part(LocalDate from, LocalDate to, UUID contract, String kind, String wageKind, BigDecimal amount, UUID structure, String structureName, LocalDate since, Map<String, BigDecimal> values) {}
    record Rate(String name, BigDecimal value, LocalDate since, String source) {}
    /** How a line was worked out for some days. @param since the day the rule holds from */
    record Why(LocalDate from, LocalDate to, String formula, Map<String, BigDecimal> uses, BigDecimal amount, LocalDate since, String source, List<Rate> rates) {}
    /**
     * @param forRun the earlier run that a correction belongs to
     * @param overtime whether the line pays overtime
     */
    record Item(String code, String title, String kind, String section, BigDecimal amount, boolean taxable, UUID account, UUID forRun, boolean overtime, List<Why> why) {}
    /**
     * @param paysLeft how many pays of the tax year are left, with this one
     * @param without in an extra run, the tax of the year if this pay did not happen; otherwise null
     */
    record TaxNote(String rule, LocalDate since, String source, String group, LocalDate yearFrom, LocalDate yearTo, BigDecimal paidBefore, BigDecimal now, BigDecimal expected, Tax.Year year, BigDecimal withheldBefore, int paysLeft, BigDecimal amount, boolean exempt, BigDecimal without) {}
    record Loan(UUID id, String number, BigDecimal before, BigDecimal amount) {}
    record Claim(UUID id, String number, LocalDate approvedOn, BigDecimal amount) {}
    record Input(UUID id, String kind, String what, String code, LocalDate date, BigDecimal amount) {}
    /** @param earnings without expenses paid back; @param cost what the company spends, without the expenses */
    record Sums(BigDecimal earnings, BigDecimal paidBack, BigDecimal deductions, BigDecimal net, BigDecimal employer, BigDecimal cost, BigDecimal taxable, BigDecimal tax, BigDecimal overtime) {}

    static BigDecimal sum(List<Item> lines, Predicate<Item> which) { return lines.stream().filter(which).map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add); }

    static Sums add(List<Item> lines) {
        var earnings = sum(lines, l -> l.kind().equals(EARNING) && !l.section().equals(CLAIM));
        var paidBack = sum(lines, l -> l.section().equals(CLAIM));
        var deductions = sum(lines, l -> l.kind().equals(DEDUCTION));
        var employer = sum(lines, l -> l.kind().equals(EMPLOYER));
        return new Sums(earnings, paidBack, deductions, earnings.add(paidBack).subtract(deductions), employer, earnings.subtract(sum(lines, Slip::lowersCost)).add(employer), taxable(lines), sum(lines, l -> l.section().equals(TAX)), sum(lines, Item::overtime));
    }

    /** A deduction that is owed to nobody, such as for absence: the company simply pays less. */
    static boolean lowersCost(Item line) { return line.kind().equals(DEDUCTION) && line.account() == null && !line.section().equals(TAX) && !line.section().equals(LOAN); }

    /** Taxable earnings less the deductions that lower them, such as for absence. */
    static BigDecimal taxable(List<Item> lines) { return sum(lines, l -> l.taxable() && l.kind().equals(EARNING)).subtract(sum(lines, l -> l.taxable() && l.kind().equals(DEDUCTION))); }
}
