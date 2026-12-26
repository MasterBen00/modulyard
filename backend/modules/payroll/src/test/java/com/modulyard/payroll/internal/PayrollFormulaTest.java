package com.modulyard.payroll.internal;

import com.modulyard.platform.Formula;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.payroll.internal.Structure.Line;
import com.modulyard.payroll.internal.Tax.Band;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PayrollFormulaTest {

    private static final Map<String, BigDecimal> GIVEN = Map.of("wage", n("30000"), "days", n("30"), "period_days", n("30"), "absent_days", n("0"), "daily", n("0"));

    private static BigDecimal n(String text) { return new BigDecimal(text); }
    private static BigDecimal value(String formula) { return new Formula(formula).value(GIVEN::get); }
    private static void is(String formula, String expected) { assertThat(value(formula)).as(formula).isEqualByComparingTo(expected); }
    private static void wrong(String formula, String part) { assertThatThrownBy(() -> value(formula)).as(formula).isInstanceOf(Formula.Wrong.class).hasMessageContaining(part); }

    @Test
    void calculatesInTheUsualOrder() {
        is("1 + 2 * 3", "7");
        is("(1 + 2) * 3", "9");
        is("10 - 2 - 3", "5");
        is("100 / 10 / 2", "5");
        is("-2 * -3", "6");
        is("2 - -3", "5");
        is("--4", "4");
        is("WAGE * 0.6", "18000");
        is("min(3, 1, 2) + max(4, 9)", "10");
        is("round(2.5)", "3");
        is("round(-2.5)", "-3");
        is("round(10 / 3, 2)", "3.33");
        is("if(wage > 20000, wage * 10 / 100, 0)", "3000");
        is("if(wage >= 30000 and not (days < 30) or 0, 1, 2)", "1");
        is("1 = 1.0", "1");
        is("3 <> 3", "0");
        is("not not 5", "1");
    }

    @Test
    void decimalsAreExact() {
        is("0.1 + 0.2", "0.3");
        is("(0.1 + 0.2 - 0.3) * 1000000000000", "0");
        is("round(wage / 7 * 7, 10)", "30000");
    }

    @Test
    void saysWhatIsWrong() {
        wrong("", "Write a formula");
        wrong("1 +", "stops too early");
        wrong("(1 + 2", "is missing");
        wrong("1 2", "does not fit");
        wrong("1.2.3", "is not a number");
        wrong("1e5", "does not fit");
        wrong("salary * 2", "nothing called salary");
        wrong("if(1, 2)", "three parts");
        wrong("max(1)", "at least two");
        wrong("round(1, 1.5)", "between 0 and 10");
        wrong("1 < 2 < 3", "does not fit");
        wrong("(".repeat(100) + "1" + ")".repeat(100), "too many brackets");
        wrong("1+".repeat(600) + "1", "at most 1000");
    }

    @Test
    void neverDividesByZeroOrGrowsWithoutEnd() {
        wrong("wage / 0", "divides by zero");
        wrong("wage / (3 - 3)", "divides by zero");
        wrong("wage / absent_days", "absent_days is 0");
        is("if(absent_days > 0, wage / absent_days, 0)", "0");
        assertThatThrownBy(() -> new Formula("wage / (1 - 1)")).isInstanceOf(Formula.Wrong.class);
        wrong("999999999999999" + " * 999999999999999".repeat(20), "too large");
        wrong("round(1 / 0.0000000001" + " / 0.0000000001".repeat(30) + ")", "too large");
    }

    @Test
    void canDoNothingButCalculate() {
        for (var text : List.of("java.lang.Runtime", "T(java.lang.System).exit(0)", "wage; wage", "wage = 1; 2", "\"text\"", "'a'", "#{1}", "${wage}", "exit()", "system(1)", "wage[0]", "a -> b", "wage\\n", "1 & 1", "\u0967"))
            assertThatThrownBy(() -> value(text)).as(text).isInstanceOf(Formula.Wrong.class);
    }

    private static Line line(String code, String kind, String formula) { return new Line(code, code, kind, "FORMULA", null, null, formula, false, true, null); }

    @Test
    void linesUseEachOtherInAnyOrderButNotInACircle() {
        var lines = List.of(line("tax", "DEDUCTION", "gross / 10"), line("gross", "STEP", "basic + rent"), line("basic", "EARNING", "wage * 0.6"), new Line("rent", "Rent", "EARNING", "PERCENT", n("50"), "basic", null, false, true, null), new Line("bus", "Bus", "EARNING", "FIXED", n("600"), null, null, false, false, null));
        assertThat(Structure.problems(lines, Set.of())).isEmpty();
        var given = new java.util.HashMap<>(GIVEN);
        given.put("days", n("10"));
        var results = new Structure(lines).work(given, true, 2);
        assertThat(results.stream().map(r -> r.amount().stripTrailingZeros().toPlainString()).toList()).containsExactly("2700", "27000", "18000", "9000", "200");
        assertThat(results.get(3).uses()).containsOnlyKeys("basic");

        assertThat(Structure.problems(List.of(line("a", "STEP", "b"), line("b", "STEP", "c + 1"), line("c", "STEP", "a")), Set.of()).get("0.formula")).contains("circle").contains("a uses b uses c uses a");
        assertThat(Structure.problems(List.of(line("a", "STEP", "a + 1")), Set.of())).containsKey("0.formula");
        assertThat(Structure.problems(List.of(line("a", "STEP", "own_rate"), line("a", "STEP", "1"), line("wage", "STEP", "1"), line("if", "STEP", "nothing")), Set.of("own_rate"))).containsOnlyKeys("1.code", "2.code", "3.code", "3.formula");
        assertThatThrownBy(() -> new Structure(List.of(line("less", "EARNING", "0 - 5"))).work(GIVEN, true, 2)).hasMessageContaining("less than zero");
    }

    @Test
    void wholeAmountsAreGivenOnceAndOthersByDays() {
        var given = new java.util.HashMap<>(GIVEN);
        given.put("days", n("15"));
        var whole = new Structure(List.of(new Line("a", "A", "EARNING", "FIXED", n("100"), null, null, true, false, null)));
        assertThat(whole.work(given, true, 2).getFirst().amount()).isEqualByComparingTo("100");
        assertThat(whole.work(given, false, 2).getFirst().amount()).isEqualByComparingTo("0");
        assertThat(new Structure(List.of(new Line("a", "A", "EARNING", "FIXED", n("100"), null, null, false, false, null))).work(given, true, 0).getFirst().amount()).isEqualByComparingTo("50");
    }

    // ---- income tax

    static final Tax.Rule BANGLADESH = new Tax.Rule(n("3"), n("500000"), List.of(new Band(n("300000"), n("10")), new Band(n("400000"), n("15")), new Band(n("500000"), n("20")), new Band(n("2000000"), n("25")), new Band(null, n("30"))), n("5000"), n("1000"), n("3"), n("10"), n("750000"));

    @Test
    void agreesWithTheExampleOfPwc() {
        // taxsummaries.pwc.com, Bangladesh, sample personal income tax calculation. It also has income from a house.
        var pay = n("1625600");
        var exempt = Tax.exempt(BANGLADESH, pay);
        assertThat(exempt).isEqualByComparingTo("500000");
        var year = Tax.of(BANGLADESH, pay, exempt, pay.subtract(exempt).add(n("350346")), n("450000"), n("465000"), false, 0);
        assertThat(year.gross()).isEqualByComparingTo("155189.20");
        assertThat(year.rebate()).isEqualByComparingTo("44278.38");
        assertThat(year.tax()).isEqualByComparingTo("110911");
    }

    @Test
    void everyBandHoldsItsOwnPartAndTheLowestTaxHolds() {
        assertThat(Tax.year(BANGLADESH, n("600000"), n("400000"), null, false, 2).tax()).isEqualByComparingTo("0");
        assertThat(Tax.year(BANGLADESH, n("600003"), n("400000"), null, false, 2).tax()).isEqualByComparingTo("5000");
        assertThat(Tax.year(BANGLADESH, n("600003"), n("400000"), null, true, 2).tax()).isEqualByComparingTo("1000");
        // 4,600,000 taxable: 400,000 free, then 30,000 + 60,000 + 100,000 + 500,000 + 30% of 1,000,000.
        assertThat(Tax.year(BANGLADESH, n("5100000"), n("400000"), null, false, 2).tax()).isEqualByComparingTo("990000");
        assertThat(Tax.year(BANGLADESH, n("-5"), n("400000"), null, false, 2).tax()).isEqualByComparingTo("0");
    }

    @Test
    void whatIsWithheldAddsUpToTheYear() {
        for (var yearly : List.of("100000", "0.01", "12345.67", "5000")) {
            var withheld = BigDecimal.ZERO;
            for (int left = 12; left > 0; left--) withheld = withheld.add(Tax.now(n(yearly), withheld, left, 2));
            assertThat(withheld).isEqualByComparingTo(yearly);
        }
        var none = new ArrayList<BigDecimal>();
        none.add(Tax.now(n("100"), n("160"), 3, 2));
        assertThat(none).containsExactly(n("-20.00"));
    }
}
