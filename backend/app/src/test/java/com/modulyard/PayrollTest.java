package com.modulyard;

import static com.modulyard.HrDesk.with;
import static com.modulyard.PayrollDesk.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.Today;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** November 2026 starts on a Sunday and has 30 days. Everybody works Sunday to Thursday, 7 hours a day. */
class PayrollTest extends IntegrationTest {

    private static void money(BigDecimal amount, String expected) { assertThat(amount).isEqualByComparingTo(expected); }

    private static int atOnce(List<Callable<Answer>> calls) throws Exception {
        try (var threads = Executors.newFixedThreadPool(calls.size())) {
            int fine = 0;
            for (var done : threads.invokeAll(calls)) {
                assertThat(done.get().status()).as("%s", done.get().body()).isIn(200, 409, 422);
                if (done.get().status() == 200) fine++;
            }
            return fine;
        }
    }

    private void leave(PayrollDesk d, String person, String type, String from, String to) {
        var id = d.hr.make(HrDesk.LEAVE, "employeeId", person, "leaveTypeId", type, "startsOn", from, "endsOn", to);
        if (d.hr.text(HrDesk.LEAVE, id, "state").equals("WAITING")) HrDesk.decide(d.owner, HrDesk.LEAVE, id, true).ok();
        assertThat(d.hr.text(HrDesk.LEAVE, id, "state")).isEqualTo("APPROVED");
    }

    private void left(PayrollDesk d, String person, String on) { d.owner.post("/api/hr/people/" + person + "/leaves", Map.of("on", on, "reason", "New job", "checklist", false)).ok(); }

    // ---- what is earned

    @Test
    void aMonthlyWageIsSplitIntoItsLinesAndEachLineExplainsItself() {
        var d = new PayrollDesk(signUp("Lines"));
        var ada = d.paid("Ada", "30000");
        var run = d.run("2026-11-10");
        assertThat(d.values(run).get("name").asString()).isEqualTo("Pay run November 2026");
        assertThat(d.values(run).get("startsOn").asString()).isEqualTo("2026-11-01");
        var slip = d.slip(run, ada);
        money(line(slip, "basic"), "18000");
        money(line(slip, "house_rent"), "9000");
        money(line(slip, "medical"), "1800");
        money(line(slip, "other_allowances"), "1200");
        money(net(slip), "30000");

        var rent = slip.get("lines").valueStream().filter(l -> l.get("code").asString().equals("house_rent")).findFirst().orElseThrow().get("why").get(0);
        assertThat(rent.get("formula").asString()).isEqualTo("basic * house_rent_percent / 100");
        money(n(rent.get("uses").get("basic")), "18000");
        assertThat(rent.get("since").asString()).isEqualTo("2026-05-01");
        assertThat(rent.get("rates").get(0).get("source").asString()).contains("company");
        money(n(slip.get("parts").get(0).get("values").get("planned_days")), "22");
        d.check();
    }

    @Test
    void aPartMonthIsPaidByItsDaysAndARaiseGivesTwoParts() {
        var d = new PayrollDesk(signUp("Parts"));
        var joins = d.hr.person("Joins", "joinedOn", "2026-11-16");
        d.contract(joins, "MONTHLY", "30000", "2026-11-16", null);
        var leaves = d.paid("Leaves", "30000");
        left(d, leaves, "2026-11-10");
        var raise = d.hr.person("Raise");
        d.contract(raise, "MONTHLY", "30000", "2025-01-01", "2026-11-15");
        d.contract(raise, "MONTHLY", "45000", "2026-11-16", null);
        var run = d.run("2026-11-01");
        money(net(d.slip(run, joins)), "15000");
        money(net(d.slip(run, leaves)), "10000");
        var slip = d.slip(run, raise);
        money(net(slip), "37500");
        assertThat(slip.get("parts").size()).isEqualTo(2);
        assertThat(slip.get("lines").valueStream().filter(l -> l.get("code").asString().equals("basic")).findFirst().orElseThrow().get("why").size()).isEqualTo(2);
        // The next month they are gone, and nobody is paid for it.
        d.approve(run);
        assertThat(d.has(d.run("2026-12-01"), leaves)).isFalse();
        d.check();
    }

    @Test
    void weeklyDailyAndHourlyWages() {
        var d = new PayrollDesk(signUp("Kinds"));
        d.settings("attendanceFrom", "2026-11-01");
        String weekly = d.hr.person("Weekly"), daily = d.hr.person("Daily"), hourly = d.hr.person("Hourly");
        d.contract(weekly, "WEEKLY", "7000", "2025-01-01", null);
        d.contract(daily, "DAILY", "1000", "2025-01-01", null);
        d.contract(hourly, "HOURLY", "100", "2025-01-01", null);
        for (var person : List.of(weekly, daily, hourly)) for (var day : List.of("2026-11-01", "2026-11-02", "2026-11-03", "2026-11-04", "2026-11-05")) d.hr.came(person, day, "09:00", "17:00");
        var type = d.hr.leaveType("Holiday", "mayOverdraw", true);
        leave(d, daily, type, "2026-11-08", "2026-11-08");
        leave(d, hourly, type, "2026-11-08", "2026-11-08");

        var month = d.run("2026-11-01");
        assertThat(d.has(month, weekly)).isFalse();
        money(line(d.slip(month, daily), "basic").add(line(d.slip(month, daily), "house_rent")).add(line(d.slip(month, daily), "medical")).add(line(d.slip(month, daily), "other_allowances")), "6000");
        money(sum(d.slip(month, hourly), "earnings"), "4200");
        var week = d.run("2026-11-01", "pays", "WEEK");
        assertThat(d.values(week).get("endsOn").asString()).isEqualTo("2026-11-07");
        money(net(d.slip(week, weekly)), "7000");
        assertThat(d.has(week, daily)).isFalse();
        d.owner.post("/api/records/" + RUN, Map.of("pays", "WEEK", "startsOn", "2026-11-07")).is(422);
        d.owner.post("/api/records/" + RUN, Map.of("pays", "WEEK", "startsOn", "2026-11-08")).ok();
        d.check();
    }

    @Test
    void overtimeIsPaidAtTwiceTheOrdinaryRate() {
        var d = new PayrollDesk(signUp("Overtime"));
        d.settings("attendanceFrom", "2026-11-01");
        var ada = d.paid("Ada", "26000");
        // Everybody came each day; on two days for two hours longer.
        for (var day = LocalDate.of(2026, 11, 1); day.getMonthValue() == 11; day = day.plusDays(1)) if (day.getDayOfWeek().getValue() % 7 < 5) d.hr.came(ada, day.toString(), "09:00", day.getDayOfMonth() < 3 ? "19:00" : "17:00");
        var slip = d.slip(d.run("2026-11-01"), ada);
        money(n(slip.get("parts").get(0).get("values").get("overtime_hours")), "4");
        // 15,600 basic in 208 hours is 75 an hour: 4 hours at 150.
        money(line(slip, "overtime"), "600");
        money(sum(slip, "overtime"), "600");
        money(net(slip), "26600");
    }

    @Test
    void absenceAndUnpaidLeaveLowerPayAndMissingAttendanceIsSaid() {
        var d = new PayrollDesk(signUp("Absence"));
        d.settings("attendanceFrom", "2026-11-01");
        var ada = d.paid("Ada", "30000");
        var unpaid = d.hr.leaveType("Unpaid", "paid", false, "mayOverdraw", true);
        leave(d, ada, unpaid, "2026-11-03", "2026-11-03");
        for (var day = LocalDate.of(2026, 11, 1); day.getMonthValue() == 11; day = day.plusDays(1)) if (day.getDayOfWeek().getValue() % 7 < 5 && day.getDayOfMonth() > 3) d.hr.came(ada, day.toString(), "09:00", day.getDayOfMonth() == 5 ? null : "17:00");
        var run = d.run("2026-11-01");
        var slip = d.slip(run, ada);
        // Absent on the 1st and 2nd: two thirtieths of the basic 18,000. One day of unpaid leave: a thirtieth of the wage.
        money(line(slip, "absence"), "1200");
        money(line(slip, "unpaid_leave_days"), "1000");
        money(net(slip), "27800");
        money(sum(slip, "cost"), "27800");
        assertThat(d.warnings(run, "LOOK")).contains("attendance", "bank");
        d.step(run, "submit", "looked", false).is(422);
    }

    @Test
    void aFestivalBonusNeedsAYearOfServiceAndIsAtMostOneMonthOfBasicPay() {
        var d = new PayrollDesk(signUp("Festival"));
        var old = d.paid("Old", "30000");
        var young = d.hr.person("Young", "joinedOn", "2026-01-01");
        d.contract(young, "MONTHLY", "30000", "2026-01-01", null);
        var run = d.run("2026-11-01", "festivalPercent", 150);
        money(line(d.slip(run, old), "festival_bonus"), "18000");
        money(line(d.slip(run, young), "festival_bonus"), "0");
        d.approve(run);
        // The bonus of November is not taken back or given again in December.
        money(net(d.slip(d.run("2026-12-01"), old)), "30000");
    }

    @Test
    void anExtraRunPaysTheBonusOnlyAndTheMonthGoesOnAsBefore() {
        var d = new PayrollDesk(signUp("Extra bonus"));
        var old = d.paid("Old", "30000");
        var young = d.hr.person("Young", "joinedOn", "2026-06-01");
        d.contract(young, "MONTHLY", "30000", "2026-06-01", null);
        assertThat(d.owner.post("/api/records/" + PayrollDesk.RUN, Map.of("values", Map.of("pays", "EXTRA", "startsOn", "2026-11-10"))).status()).isEqualTo(422);
        var eid = d.run("2026-11-10", "pays", "EXTRA", "reason", "Eid bonus", "festivalPercent", 100);
        assertThat(d.values(eid).get("name").asString()).contains("Eid bonus");
        assertThat(d.has(eid, young)).isFalse();
        money(line(d.slip(eid, old), "festival_bonus"), "18000");
        money(net(d.slip(eid, old)), "18000");
        d.approve(eid);
        // A month that starts before the extra day is no overlap, and the wage of the month is whole.
        money(net(d.slip(d.approved("2026-11-01"), old)), "30000");
        var second = d.approved("2026-12-01", "festivalPercent", 100);
        assertThat(d.warnings(second, "LOOK")).doesNotContain("festival");
        // Two are in this year, which is what the law asks for.
        var third = d.run("2026-12-31", "pays", "EXTRA", "reason", "One more", "festivalPercent", 100);
        assertThat(d.overview(third).get("warnings").toString()).contains("2 runs with a festival bonus");
        d.check();
    }

    @Test
    void anExtraRunCarriesTheTaxItAddsAndPaysWhatWasForgotten() {
        var d = new PayrollDesk(signUp("Extra tax"));
        var ada = d.paid("Ada", "100000");
        var bob = d.paid("Bob", "20000");
        for (var month : List.of("2026-07-01", "2026-08-01", "2026-09-01", "2026-10-01")) d.approved(month);
        d.extra(ada, "Bonus", "50000", "2026-11-05");
        d.extra(ada, "Bonus", "700", "2026-11-20");
        var run = d.run("2026-11-05", "pays", "EXTRA", "reason", "Project bonus");
        assertThat(d.has(run, bob)).isFalse();
        var slip = d.slip(run, ada);
        // 1,250,000 a year less a third is 833,333.33: 50,000 instead of 45,000.
        money(line(slip, "TAX", "income_tax"), "5000");
        money(net(slip), "45000");
        d.approve(run);
        d.check();
        // November still has the later bonus of 700, and goes on at 3,750 a month and the little that adds.
        var november = d.slip(d.run("2026-11-01"), ada);
        money(line(november, "TAX", "income_tax"), "3758.75");
        money(sum(november, "taxable"), "100700");
        d.check();
    }

    @Test
    void anExtraRunCanPayACorrectionThatCannotWait() {
        var d = new PayrollDesk(signUp("Extra correction"));
        var ada = d.hr.person("Ada");
        var first = d.contract(ada, "MONTHLY", "30000", "2025-01-01", null);
        d.approved("2026-10-01");
        d.hr.edit(HrDesk.CONTRACT, first, "endsOn", "2026-10-15").ok();
        d.contract(ada, "MONTHLY", "36200", "2026-10-16", null);
        assertThat(d.warnings(d.run("2026-11-03", "pays", "EXTRA", "reason", "Nothing in it"), "STOP")).contains("nobody");
        var run = d.run("2026-11-03", "pays", "EXTRA", "reason", "Late raise", "corrections", true);
        // 30,000 * 15/31 + 36,200 * 16/31 is 33,200.
        money(net(d.slip(run, ada)), "3200");
        d.approve(run);
        money(net(d.slip(d.run("2026-11-01"), ada)), "36200");
        d.check();
    }

    @Test
    void aBenefitTakesThePersonsPartAndBooksOurs() {
        var d = new PayrollDesk(signUp("Benefit in pay"));
        var ada = d.paid("Ada", "30000");
        var plan = d.hr.make("hr.benefit", "name", "Health cover", "kind", "HEALTH", "companyPays", "1500", "employeePays", "600", "inPayFrom", "2026-11-01");
        d.hr.make("hr.benefit_holder", "employeeId", ada, "benefitId", plan, "startsOn", "2026-10-01");
        money(net(d.slip(d.approved("2026-10-01"), ada)), "30000");
        var november = d.approved("2026-11-01");
        money(net(d.slip(november, ada)), "29400");
        money(sum(d.slip(november, ada), "employer"), "1500");
        assertThat(d.books.report("trial_balance", "on=2099-12-31").toString()).contains("Benefits to pay to their providers");
        // It ends halfway through December: 15 of 31 days.
        d.hr.edit("hr.benefit_holder", d.owner.post("/api/records/hr.benefit_holder/find", Map.of()).ok().body().get("rows").get(0).get("id").asString(), "endsOn", "2026-12-15").ok();
        money(net(d.slip(d.run("2026-12-01"), ada)), "29709.68");
        d.check();
    }

    // ---- extras, loans, claims

    @Test
    void extrasAreUsedOnceAndQuantitiesFeedFormulas() {
        var d = new PayrollDesk(signUp("Extras"));
        var ada = d.paid("Ada", "30000");
        d.hr.make(KIND, "name", "Sales visits", "what", "QUANTITY", "code", "sales_visits");
        d.structure("2026-05-02", formula("pay", "EARNING", "wage"), formula("visits", "EARNING", "sales_visits * 50"), formula("fund", "EMPLOYER", "wage / 10"));
        var bonus = d.extra(ada, "Bonus", "2000", "2026-11-05");
        d.extra(ada, "Other deduction", "300", "2026-11-05");
        d.extra(ada, "Sales visits", "12", "2026-11-05");
        d.extra(ada, "Bonus", "999", "2026-12-01");
        var run = d.run("2026-11-01");
        var slip = d.slip(run, ada);
        money(net(slip), "32300");
        money(sum(slip, "employer"), "3000");
        money(sum(slip, "cost"), "35300");
        // A change after working out is noticed at approval.
        d.hr.edit(INPUT, bonus, "amount", "2500").ok();
        d.step(run, "submit", "looked", true).ok();
        d.step(run, "approve").is(409);
        d.step(run, "take-back").ok();
        d.workOut(run).ok();
        d.approve(run);
        d.hr.edit(INPUT, bonus, "amount", "1").is(422);
        money(net(d.slip(d.run("2026-12-01"), ada)), "30999");
        d.check();
    }

    @Test
    void aLoanTakesItsInstalmentsAndNeverGoesBelowZeroOrTakesTooMuch() {
        var d = new PayrollDesk(signUp("Loans"));
        var ada = d.paid("Ada", "30000");
        var loan = d.hr.make(LOAN, "employeeId", ada, "kind", "LOAN", "amount", "25000", "instalment", "12000", "startsOn", "2026-10-01");
        d.owner.post("/api/payroll/loans/" + loan + "/pay-out", Map.of("on", "2026-09-20", "bankId", d.books.account("6100"))).is(422);
        d.owner.post("/api/payroll/loans/" + loan + "/pay-out", Map.of("on", "2026-09-20", "bankId", d.bank())).ok();
        d.owner.post("/api/payroll/loans/" + loan + "/pay-out", Map.of("on", "2026-09-20", "bankId", d.bank())).is(409);
        d.hr.edit(LOAN, loan, "amount", "1").is(422);
        // One third of 30,000 is the most: 9,999 with 33.33%.
        var october = d.run("2026-10-01");
        money(line(d.slip(october, ada), "LOAN", "loan"), "9999");
        assertThat(d.warnings(october, "LOOK")).contains("loan");
        d.approve(october);
        money(n(d.hr.values(LOAN, loan).get("balance")), "15001");
        d.approved("2026-11-01");
        var back = Map.of("on", "2026-12-01", "bankId", d.bank(), "amount", "5000");
        d.owner.post("/api/payroll/loans/" + loan + "/pay-back", Map.of("on", "2026-12-01", "bankId", d.bank(), "amount", "5003")).is(422);
        var december = d.run("2026-12-01");
        d.owner.post("/api/payroll/loans/" + loan + "/pay-back", back).ok();
        // The payslip was worked out with more owed, so it no longer fits.
        d.step(december, "submit", "looked", true).ok();
        d.step(december, "approve").is(409);
        d.step(december, "take-back").ok();
        d.workOut(december).ok();
        money(line(d.slip(december, ada), "LOAN", "loan"), "2");
        d.approve(december);
        assertThat(d.hr.text(LOAN, loan, "state")).isEqualTo("CLOSED");
        money(n(d.hr.values(LOAN, loan).get("balance")), "0");
        assertThat(d.owner.post("/api/payroll/loans/" + loan + "/entries").ok().body().size()).isEqualTo(4);
        assertThatThrownBy(() -> everything().sql("UPDATE payroll.loan SET balance = -1, state = 'OPEN' WHERE id = ?::uuid").param(loan).update());
        d.check();
    }

    @Test
    void approvedExpensesArePaidBackWithTheWagesOnce() {
        var d = new PayrollDesk(signUp("Claims"));
        var ada = d.paid("Ada", "30000");
        var kind = d.hr.make("hr.claim_kind", "name", "Travel");
        var claim = d.hr.make(HrDesk.CLAIM, "name", "Trip", "employeeId", ada, "lines", List.of(Map.of("date", "2026-11-03", "kindId", kind, "description", "Bus", "amount", "450")));
        d.hr.act(HrDesk.CLAIM, claim, "submit").ok();
        if (d.hr.text(HrDesk.CLAIM, claim, "state").equals("WAITING")) HrDesk.decide(d.owner, HrDesk.CLAIM, claim, true).ok();
        var approvedOn = LocalDate.parse(d.hr.text(HrDesk.CLAIM, claim, "approvedOn"));
        var run = d.run(approvedOn.withDayOfMonth(1).toString());
        var slip = d.slip(run, ada);
        money(net(slip), "30450");
        money(sum(slip, "paidBack"), "450");
        money(sum(slip, "cost"), "30000");
        d.approve(run);
        assertThat(d.hr.text(HrDesk.CLAIM, claim, "state")).isEqualTo("REPAID");
        assertThat(d.hr.text(HrDesk.CLAIM, claim, "paidHow")).isEqualTo("PAYROLL");
        // A cost once, and nothing is owed to her twice.
        for (var expected : Map.of("STAFF_EXPENSES", "450", "STAFF_OWED", "0").entrySet())
            money(everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.account a ON a.id = l.account_id WHERE a.role = ? AND a.company_id = ?::uuid")
                    .param(expected.getKey()).param(d.owner.companyId()).query(java.math.BigDecimal.class).single(), expected.getValue());
        money(net(d.slip(d.run(approvedOn.withDayOfMonth(1).plusMonths(1).toString()), ada)), "30000");
        d.check();
    }

    // ---- corrections

    @Test
    void aCorrectionAfterApprovalIsPaidInTheNextRunAndOnlyOnce() {
        var d = new PayrollDesk(signUp("Arrears"));
        d.settings("attendanceFrom", "2026-10-01");
        var ada = d.hr.person("Ada");
        var first = d.contract(ada, "MONTHLY", "30000", "2025-01-01", null);
        for (var day = LocalDate.of(2026, 10, 1); day.getMonthValue() < 12; day = day.plusDays(1)) if (day.getDayOfWeek().getValue() % 7 < 5 && !day.equals(LocalDate.of(2026, 10, 6))) d.hr.came(ada, day.toString(), "09:00", "17:00");
        var october = d.approved("2026-10-01");
        money(net(d.slip(october, ada)), "29400");
        var frozen = d.slip(october, ada).toString();

        // She did come on the 6th, and her raise from 16 October was typed in late.
        d.hr.came(ada, "2026-10-06", "09:00", "17:00");
        d.hr.edit(HrDesk.CONTRACT, first, "endsOn", "2026-10-15").ok();
        d.contract(ada, "MONTHLY", "36200", "2026-10-16", null);
        assertThat(d.slip(october, ada).toString()).isEqualTo(frozen);
        var november = d.run("2026-11-01");
        var slip = d.slip(november, ada);
        // October should be 30,000 * 15/31 + 36,200 * 16/31 = 33,200. 600 of absence comes back too.
        money(line(slip, "ARREARS", "absence"), "-600");
        money(net(slip), "40000");
        assertThat(slip.get("lines").toString()).contains("correction for October 2026");
        var again = d.run("2026-12-01");
        d.approve(november);
        var december = again;
        d.settings("attendanceFrom", null);
        d.workOut(december).ok();
        money(net(d.slip(december, ada)), "36200");
        d.check();
    }

    @Test
    void whoWasLeftOutIsPaidLaterOrNeverAsWasSaid() {
        var d = new PayrollDesk(signUp("Skipped"));
        String later = d.paid("Later", "30000"), other = d.paid("Other way", "20000");
        d.paid("Usual", "10000");
        var october = d.run("2026-10-01");
        d.step(october, "skip", "employeeId", later, "reason", "", "later", true).is(422);
        d.step(october, "skip", "employeeId", later, "reason", "Contract unclear", "later", true).ok();
        d.step(october, "skip", "employeeId", other, "reason", "Paid in cash", "later", false).ok();
        d.step(october, "submit", "looked", true).is(409);
        d.workOut(october).ok();
        d.approve(october);
        assertThat(d.values(october).get("people").asInt()).isEqualTo(1);
        var november = d.run("2026-11-01");
        money(net(d.slip(november, later)), "60000");
        money(net(d.slip(november, other)), "20000");
    }

    // ---- income tax

    @Test
    void theTaxOfTwelveMonthsIsTheTaxOfTheYear() {
        var d = new PayrollDesk(signUp("Tax"));
        var ada = d.hr.person("Ada");
        var first = d.contract(ada, "MONTHLY", "100000", "2025-01-01", null);
        var bob = d.paid("Bob", "20000");
        BigDecimal withheld = BigDecimal.ZERO, taxable = BigDecimal.ZERO;
        JsonNode slip = null;
        for (var month = LocalDate.of(2026, 7, 1); month.isBefore(LocalDate.of(2027, 7, 1)); month = month.plusMonths(1)) {
            if (month.getMonthValue() == 1) {
                d.hr.edit(HrDesk.CONTRACT, first, "endsOn", "2026-12-31").ok();
                d.contract(ada, "MONTHLY", "133333.33", "2027-01-01", null);
            }
            if (month.getMonthValue() == 3) d.extra(ada, "Bonus", "50000", "2027-03-10");
            var run = d.run(month.toString(), "bookOn", "2026-12-20");
            slip = d.slip(run, ada);
            if (month.getMonthValue() == 7) {
                // 1,200,000 a year less 400,000 exempt, 400,000 free: 30,000 + 15,000 over twelve months.
                money(line(slip, "TAX", "income_tax"), "3750");
                money(net(slip), "96250");
            }
            money(line(d.slip(run, bob), "TAX", "income_tax"), "0");
            withheld = withheld.add(sum(slip, "tax"));
            taxable = taxable.add(sum(slip, "taxable"));
            d.approve(run);
        }
        money(taxable, "1449999.98");
        // 1,449,999.98 less a third is 966,666.65; above 400,000 that is 30,000 and 15% of 266,666.65.
        money(withheld, "70000.00");
        money(n(slip.get("tax").get("year").get("tax")), "70000.00");
        // Nobody added the rule of the next year. That is said, not passed over.
        assertThat(d.warnings(d.run("2027-07-01", "bookOn", "2026-12-20"), "LOOK")).contains("tax_rule");
        d.check();
    }

    @Test
    void aTaxProfileChangesTheYearAndACertificateStopsIt() {
        var d = new PayrollDesk(signUp("Profiles"));
        String ada = d.paid("Ada", "100000"), eve = d.paid("Eve", "100000"), max = d.paid("Max", "100000");
        var women = d.owner.post("/api/records/payroll.tax_group/find", Map.of("search", "Women")).ok().body().get("rows").get(0).get("id").asString();
        d.hr.make(PROFILE, "employeeId", ada, "startsOn", "2026-07-01", "groupId", women, "invested", "200000", "earnedBefore", "400000", "withheldBefore", "10000");
        d.hr.make(PROFILE, "employeeId", eve, "startsOn", "2026-07-01", "exempt", true);
        d.hr.make(PROFILE, "employeeId", max, "startsOn", "2026-07-01", "groupId", women, "extra", true);
        // The company starts in November: 8 pays are left in the tax year.
        var run = d.run("2026-11-01");
        // Ada: 1,200,000 - 400,000 = 800,000; above 450,000: 30,000 + 7,500 - rebate 20,000 = 17,500; 10,000 is withheld already.
        money(sum(d.slip(run, ada), "tax"), "937.50");
        money(sum(d.slip(run, eve), "tax"), "0");
        // Max: 800,000 less a third leaves 533,333.33; above 500,000 is little, so the lowest tax of 5,000 holds.
        money(sum(d.slip(run, max), "tax"), "625");
    }

    // ---- the run

    @Test
    void theSameRunWorkedOutTwiceGivesTheSamePayslips() {
        var d = new PayrollDesk(signUp("Twice"));
        d.settings("attendanceFrom", "2026-11-01");
        String ada = d.paid("Ada", "33333.33"), bob = d.paid("Bob", "77777.77");
        d.hr.came(ada, "2026-11-03", "09:00", "18:20");
        d.extra(bob, "Bonus", "123.45", "2026-11-03");
        var run = d.run("2026-11-01");
        String one = d.slip(run, ada).toString(), two = d.slip(run, bob).toString(), id = d.slipId(run, ada);
        d.workOut(run).ok();
        assertThat(d.slip(run, ada).toString()).isEqualTo(one);
        assertThat(d.slip(run, bob).toString()).isEqualTo(two);
        assertThat(d.slipId(run, ada)).isEqualTo(id);
        money(net(d.slip(run, ada)).add(net(d.slip(run, bob))), n(d.values(run).get("net")).toPlainString());
    }

    @Test
    void anApprovedRunNeverChanges() {
        var d = new PayrollDesk(signUp("Frozen"));
        var ada = d.paid("Ada", "30000");
        var input = d.extra(ada, "Bonus", "100", "2026-11-03");
        var run = d.approved("2026-11-01");
        var slip = d.slipId(run, ada);
        for (var step : List.of("work-out", "take-back", "approve")) d.step(run, step).is(409);
        d.step(run, "submit", "looked", true).is(409);
        d.step(run, "skip", "employeeId", ada, "reason", "x", "later", true).is(409);
        d.hr.edit(RUN, run, "note", "x").is(422);
        for (var sql : List.of("UPDATE payroll.run SET net = net + 1, earnings = earnings + 1 WHERE id = '" + run + "'", "UPDATE payroll.run SET state = 'DRAFT' WHERE id = '" + run + "'", "DELETE FROM payroll.run WHERE id = '" + run + "'", "UPDATE payroll.run SET archived_at = now() WHERE id = '" + run + "'",
                "UPDATE payroll.payslip SET sealed = '\\x00' WHERE id = '" + slip + "'", "UPDATE payroll.payslip SET run_id = (SELECT id FROM payroll.run WHERE id <> '" + run + "' LIMIT 1) WHERE id = '" + slip + "'", "DELETE FROM payroll.payslip WHERE id = '" + slip + "'",
                "UPDATE payroll.input SET amount = 5 WHERE id = '" + input + "'", "INSERT INTO payroll.run_skip (company_id, run_id, employee_id, reason, later) SELECT company_id, id, '" + ada + "', 'x', true FROM payroll.run WHERE id = '" + run + "'"))
            assertThatThrownBy(() -> everything().sql(sql).update()).as(sql).hasMessageContaining("never changes");
        // The structure it used stays too; a copy can be changed.
        var structure = d.owner.post("/api/records/" + STRUCTURE + "/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        d.hr.edit(STRUCTURE, structure, "note", "x").is(422);
        assertThat(d.owner.get("/api/records/" + STRUCTURE + "/" + structure).ok().body().get("lockReason").asString()).contains("Copy it");
        d.hr.act(STRUCTURE, structure, "copy").ok();
        d.owner.post("/api/records/" + RUN, Map.of("pays", "MONTH", "startsOn", "2026-10-01")).is(422);

        d.step(run, "pay", "on", "2026-12-01").is(422);
        d.step(run, "pay", "on", "2026-12-01", "bankId", d.books.account("6100")).is(422);
        d.step(run, "pay", "on", "2099-12-01", "bankId", d.bank()).is(422);
        d.check();
        d.step(run, "pay", "on", "2026-12-01", "bankId", d.bank(), "reference", "TT 5").ok();
        d.step(run, "pay", "on", "2026-12-01", "bankId", d.bank()).is(409);
        assertThat(d.values(run).get("state").asString()).isEqualTo("PAID");
        assertThatThrownBy(() -> everything().sql("UPDATE payroll.run SET paid_on = '2026-12-02' WHERE id = '" + run + "'").update()).hasMessageContaining("never changes");
        d.check();
    }

    @Test
    void netBelowZeroOrAMissingContractStopsTheRun() {
        var d = new PayrollDesk(signUp("Stops"));
        String poor = d.paid("Poor", "1000"), none = d.hr.person("No contract"), noWage = d.hr.person("No wage");
        d.hr.make(HrDesk.CONTRACT, "employeeId", noWage, "wageKind", "MONTHLY", "startsOn", "2025-01-01");
        d.extra(poor, "Other deduction", "5000", "2026-11-03");
        var run = d.run("2026-11-01");
        assertThat(d.warnings(run, "STOP")).containsExactlyInAnyOrder("below_zero", "contract", "wage");
        d.step(run, "submit", "looked", true).is(409);
        for (var person : List.of(poor, none, noWage)) d.step(run, "skip", "employeeId", person, "reason", "Later", "later", true).ok();
        d.workOut(run).ok();
        assertThat(d.warnings(run, "STOP")).containsExactly("nobody");
    }

    @Test
    void unusualChangesAreShown() {
        var d = new PayrollDesk(signUp("Unusual"));
        String same = d.paid("Same", "30000"), more = d.paid("More", "30000");
        d.approved("2026-10-01");
        d.extra(more, "Bonus", "9000", "2026-11-03");
        var run = d.run("2026-11-01");
        var found = d.overview(run).get("warnings").valueStream().filter(w -> w.get("code").asString().equals("unusual")).toList();
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().get("employeeId").asString()).isEqualTo(more);
        assertThat(found.getFirst().get("text").asString()).contains("30% higher").contains("October 2026");
        var compared = d.step(run, "amounts").ok().body();
        for (var row : compared.get("people")) money(n(row.get("net")).subtract(n(row.get("before"))), row.get("employeeId").asString().equals(same) ? "0" : "9000");
        d.settings("unusualPercent", 40);
        d.workOut(run).ok();
        assertThat(d.warnings(run, "LOOK")).doesNotContain("unusual");
    }

    @Test
    void theBankFileIsTheNetPayAndIsSafeToOpen() {
        var d = new PayrollDesk(signUp("Bank file"));
        String ada = d.paid("Ada", "30000.25"), bob = d.paid("=1+1", "20000"), eve = d.paid("Eve", "10000");
        d.owner.put("/api/hr/people/" + ada + "/details/BANK", Map.of("bank", "Example Bank", "accountNumber", "00123", "accountName", "Ada")).ok();
        d.owner.put("/api/hr/people/" + bob + "/details/BANK", Map.of("wallet", "Example Pay", "walletNumber", "+880170")).ok();
        var run = d.run("2026-11-01");
        d.step(run, "bank-file").is(409);
        d.approve(run);
        var file = d.owner.download("POST", "/api/payroll/runs/" + run + "/bank-file", Map.of());
        assertThat(file.statusCode()).isEqualTo(200);
        var lines = new String(file.body(), java.nio.charset.StandardCharsets.UTF_8).strip().split("\r?\n");
        assertThat(lines).hasSize(4);
        var total = java.util.Arrays.stream(lines).skip(1).map(l -> new BigDecimal(l.substring(l.lastIndexOf(',') + 1).replace("\"", ""))).reduce(BigDecimal.ZERO, BigDecimal::add);
        money(total, n(d.values(run).get("net")).toPlainString());
        money(total, "60000.25");
        assertThat(String.join("\n", lines)).contains("00123", "Mobile wallet", "Cash").doesNotContain(",=1+1").doesNotContain("\n=1+1");
        assertThat(d.has(run, eve)).isTrue();
    }

    @Test
    void theBooksBalanceAndShowTotalsWithoutNames() {
        var d = new PayrollDesk(signUp("Books"));
        String office = d.hr.make("organisation.department", "name", "Office"), sales = d.hr.make("organisation.department", "name", "Sales"), store = d.hr.make("organisation.department", "name", "Store");
        for (var name : List.of("Office", "Sales", "Store")) d.hr.make("accounting.cost_centre", "name", name);
        for (var one : List.of(List.of("Quentin", office, "100000"), List.of("Rosalind", office, "20000"), List.of("Septimus", sales, "30000"), List.of("Theodora", store, "40000"), List.of("Ursula", store, "50000"))) {
            var person = d.hr.person(one.get(0), "departmentId", one.get(1));
            d.contract(person, "MONTHLY", one.get(2), "2025-01-01", null);
        }
        var run = d.approved("2026-11-01");
        var entry = d.books.get("accounting.entry", d.values(run).get("entryId").asString());
        assertThat(entry.toString()).doesNotContain("Quentin", "Rosalind", "Septimus", "Theodora", "Ursula").contains("Pay run November 2026");
        // Septimus is alone in Sales, and one more group joins, so nobody can be worked out from what is left.
        var costs = entry.get("lines").valueStream().filter(l -> n(l.get("debit")).signum() > 0).map(l -> n(l.get("debit")).stripTrailingZeros().toPlainString()).sorted().toList();
        assertThat(costs).containsExactly("150000", "90000");
        // Eight pays are left in the tax year: 800,000 less a third is 533,333; 10% above 400,000, over eight pays. What was earned before is not known, and the run says so.
        money(n(d.values(run).get("tax")), "1666.67");
        assertThat(d.warnings(run, "LOOK")).containsOnlyOnce("tax");
        d.check();
        d.step(run, "pay", "on", "2026-12-01", "bankId", d.bank()).ok();
        d.check();
        var balance = d.books.report("trial_balance", "on=2099-12-31").toString();
        assertThat(balance).contains("Income tax withheld from employees").contains("Salaries");
    }

    // ---- who may do and see what

    private PayrollDesk withRoles() {
        var d = new PayrollDesk(signUp("Secrets"));
        d.owner.post("/api/roles", Map.of("name", "Payroll", "permissions", Map.ofEntries(Map.entry("payroll.run.view", "ALL"), Map.entry("payroll.run.create", "ALL"), Map.entry("payroll.run.edit", "ALL"), Map.entry("payroll.payslip.view", "ALL"), Map.entry("payroll.run.approve", "ALL"), Map.entry("payroll.run.pay", "ALL"),
                Map.entry("hr.salary.view", "ALL"), Map.entry("hr.bank.view", "ALL"), Map.entry("hr.employee.view", "ALL"), Map.entry("payroll.self.create", "ALL")))).ok();
        // Sees runs and payslips as records, may even export them, but not what anybody earns.
        d.owner.post("/api/roles", Map.of("name", "Clerk", "permissions", Map.ofEntries(Map.entry("payroll.run.view", "ALL"), Map.entry("payroll.run.export", "ALL"), Map.entry("payroll.run.edit", "ALL"), Map.entry("payroll.run.pay", "ALL"), Map.entry("payroll.payslip.view", "ALL"), Map.entry("payroll.payslip.export", "ALL"), Map.entry("payroll.loan.view", "ALL"),
                Map.entry("payroll.loan.export", "ALL"), Map.entry("payroll.input.view", "ALL"), Map.entry("payroll.input.export", "ALL"), Map.entry("payroll.tax_profile.view", "ALL"), Map.entry("hr.employee.view", "ALL")))).ok();
        return d;
    }

    @Test
    void whoeverMadeTheRunDoesNotApproveIt() {
        var d = withRoles();
        d.paid("Ada", "30000");
        Browser one = addMember(d.owner, "Payroll"), two = addMember(d.owner, "Payroll"), clerk = addMember(d.owner, "Clerk");
        var run = one.post("/api/records/" + RUN, Map.of("pays", "MONTH", "startsOn", "2026-11-01")).ok().body().get("id").asString();
        one.post("/api/payroll/runs/" + run + "/work-out").ok();
        one.post("/api/payroll/runs/" + run + "/submit", Map.of("looked", true)).ok();
        assertThat(one.get("/api/payroll/runs/" + run).ok().body().get("mayApprove").asBoolean()).isFalse();
        one.post("/api/payroll/runs/" + run + "/approve").is(403);
        clerk.post("/api/payroll/runs/" + run + "/approve").is(403);
        two.post("/api/payroll/runs/" + run + "/refuse", Map.of("note", "")).is(422);
        two.post("/api/payroll/runs/" + run + "/refuse", Map.of("note", "Check Ada")).ok();
        assertThat(d.values(run).get("state").asString()).isEqualTo("DRAFT");
        one.post("/api/payroll/runs/" + run + "/submit", Map.of("looked", true)).ok();
        two.post("/api/payroll/runs/" + run + "/approve").ok();
        d.check();
    }

    @Test
    void theApprovalRulesOfTheCompanyDecideWhoApproves() {
        var d = withRoles();
        d.paid("Ada", "30000");
        Browser one = addMember(d.owner, "Payroll"), two = addMember(d.owner, "Payroll");
        d.hr.make("organisation.approval_rule", "name", "Pay", "appliesTo", RUN, "approverId", two.me().get("userId").asString());
        var run = one.post("/api/records/" + RUN, Map.of("pays", "MONTH", "startsOn", "2026-11-01")).ok().body().get("id").asString();
        one.post("/api/payroll/runs/" + run + "/work-out").ok();
        one.post("/api/payroll/runs/" + run + "/submit", Map.of("looked", true)).ok();
        d.step(run, "approve").is(409);
        var asked = two.get("/api/my-approvals").ok().body();
        assertThat(asked.toString()).contains("Pay run November 2026").doesNotContain("30,000", "30000");
        var id = everything().sql("SELECT id FROM platform.approval WHERE company_id = ? AND state = 'WAITING'").param(d.owner.companyId()).query(java.util.UUID.class).single();
        two.post("/api/approvals/" + id, with("approve", true, "note", null)).ok();
        assertThat(d.values(run).get("state").asString()).isEqualTo("APPROVED");
        d.check();
    }

    @Test
    void twoPeopleAtTheSameMomentApproveAndPayOnce() throws Exception {
        var d = withRoles();
        var ada = d.paid("Ada", "30000");
        var loan = d.hr.make(LOAN, "employeeId", ada, "kind", "ADVANCE", "amount", "5000", "instalment", "1000", "startsOn", "2026-11-01");
        d.owner.post("/api/payroll/loans/" + loan + "/pay-out", Map.of("on", "2026-11-01", "bankId", d.bank())).ok();
        Browser one = addMember(d.owner, "Payroll"), two = addMember(d.owner, "Payroll"), three = addMember(d.owner, "Payroll");
        var run = d.run("2026-11-01");
        d.step(run, "submit", "looked", true).ok();
        assertThat(atOnce(List.of(() -> one.post("/api/payroll/runs/" + run + "/approve"), () -> two.post("/api/payroll/runs/" + run + "/approve"), () -> three.post("/api/payroll/runs/" + run + "/approve")))).isEqualTo(1);
        var body = Map.of("on", "2026-12-01", "bankId", d.bank());
        assertThat(atOnce(List.of(() -> one.post("/api/payroll/runs/" + run + "/pay", body), () -> two.post("/api/payroll/runs/" + run + "/pay", body), () -> three.post("/api/payroll/runs/" + run + "/pay", body)))).isEqualTo(1);
        money(n(d.hr.values(LOAN, loan).get("balance")), "4000");
        assertThat(d.hr.count("SELECT count(*) FROM accounting.entry WHERE company_id = ? AND source_type = 'payroll.run'", d.owner.companyId())).isEqualTo(2);
        // Two people make the same month at once: one of them gets it.
        assertThat(atOnce(List.of(() -> one.post("/api/records/" + RUN, Map.of("pays", "MONTH", "startsOn", "2026-12-01")), () -> two.post("/api/records/" + RUN, Map.of("pays", "MONTH", "startsOn", "2026-12-05"))))).isEqualTo(1);
        d.check();
    }

    @Test
    void peopleSeeOnlyTheirOwnPayslipsAndWhoLookedAtThem() {
        var d = withRoles();
        Browser ada = addMember(d.owner, "Staff"), bob = addMember(d.owner, "Staff"), payroll = addMember(d.owner, "Payroll");
        String adaId = d.hr.person("Ada", ada), bobId = d.hr.person("Bob", bob);
        d.contract(adaId, "MONTHLY", "71234.5", "2025-01-01", null);
        d.contract(bobId, "MONTHLY", "20000", "2025-01-01", null);
        var run = d.run("2026-11-01");
        String hers = d.slipId(run, adaId), his = d.slipId(run, bobId);
        // A trial is nobody's payslip yet.
        assertThat(ada.get("/api/payroll/me/slips").ok().body().get("slips").size()).isEqualTo(0);
        ada.get("/api/payroll/me/slips/" + hers).is(404);
        d.step(run, "submit", "looked", true).ok();
        d.step(run, "approve").is(403);
        payroll.post("/api/payroll/runs/" + run + "/approve").ok();
        assertThat(ada.get("/api/payroll/me/slips").ok().body().get("slips").size()).isEqualTo(1);
        money(sum(ada.get("/api/payroll/me/slips/" + hers).ok().body().get("slip"), "earnings"), "71234.5");
        ada.get("/api/payroll/me/slips/" + his).is(404);
        ada.post("/api/payroll/slips/" + his).is(403);
        ada.post("/api/payroll/slips/" + his + "/pdf").is(403);
        ada.get("/api/payroll/runs/" + run).is(403);
        ada.get("/api/records/payroll.payslip/" + hers).is(403);
        assertThat(ada.get("/api/notifications").ok().body().toString()).contains("payslip for November 2026").doesNotContain("71234", "71,234");

        payroll.post("/api/payroll/slips/" + hers).ok();
        payroll.get("/api/reports/payroll.register?from=2026-11-01&to=2026-11-30").ok();
        var looks = ada.get("/api/payroll/me/slips").ok().body().get("looks").toString();
        assertThat(looks).contains("Payroll person", "Payslip opened", "Report: Payroll register");
        assertThatThrownBy(() -> everything().sql("SET ROLE modulyard_app; UPDATE payroll.look SET reason = 'x'").update());
    }

    /** The parts of a second can look like any amount. */
    private static final String TIMES = "(?<=T\\d\\d:\\d\\d:\\d\\d)\\.\\d+";

    @Test
    void nobodyWithoutTheRightSeesWhatOnePersonEarns() throws Exception {
        var d = withRoles();
        var clerk = addMember(d.owner, "Clerk");
        var ada = d.paid("Ada", "71234");
        d.extra(ada, "Bonus", "61111", "2026-11-03");
        var loan = d.hr.make(LOAN, "employeeId", ada, "kind", "LOAN", "amount", "51111", "instalment", "4111", "startsOn", "2026-11-01");
        d.owner.post("/api/payroll/loans/" + loan + "/pay-out", Map.of("on", "2026-11-01", "bankId", d.bank())).ok();
        d.hr.make(PROFILE, "employeeId", ada, "startsOn", "2026-07-01", "invested", "41111");
        d.approved("2026-10-01");
        var run = d.approved("2026-11-01");
        var slip = d.slipId(run, ada);
        var key = d.owner.post("/api/api-keys", Map.of("name", "Clerk", "roleId", d.owner.roleId("Clerk"))).ok().body().get("key").asString();
        var strong = d.owner.post("/api/api-keys", Map.of("name", "Payroll", "roleId", d.owner.roleId("Payroll"))).ok().body().get("key").asString();

        var secrets = List.of("71234", "71,234", "61111", "61,111", "51111", "51,111", "4111", "41111", "132345", "132,345", "85.79");
        var pages = List.of("GET /api/records/payroll.run/" + run, "POST /api/records/payroll.run/find", "POST /api/records/payroll.payslip/find", "GET /api/records/payroll.payslip/" + slip, "POST /api/records/payroll.loan/find", "GET /api/records/payroll.loan/" + loan, "POST /api/records/payroll.input/find", "POST /api/records/payroll.tax_profile/find",
                "GET /api/records/payroll.run/" + run + "/history", "GET /api/records/payroll.loan/" + loan + "/history", "POST /api/search");
        for (var page : pages) {
            var parts = page.split(" ");
            var body = parts[0].equals("GET") ? null : page.endsWith("search") ? "{\"text\":\"Ada\"}" : "{}";
            assertThat(clerk.send(parts[0], parts[1], body == null ? null : page.endsWith("search") ? Map.of("text", "Ada") : Map.of()).body().toString().replaceAll(TIMES, "")).as(page).doesNotContain(secrets);
            for (var k : List.of(key, strong)) if (!k.equals(strong) || page.contains("payslip")) assertThat(call(k, parts[0], parts[1], body).body().replaceAll(TIMES, "")).as("key " + page).doesNotContain(secrets);
        }
        assertThat(clerk.get("/api/payroll/runs/" + run).ok().body().get("warnings").isNull()).isTrue();
        for (var step : List.of("amounts", "work-out", "bank-file")) clerk.post("/api/payroll/runs/" + run + "/" + step).is(403);
        clerk.post("/api/payroll/slips/" + slip).is(403);
        clerk.post("/api/payroll/loans/" + loan + "/entries").is(403);
        for (var report : List.of("register", "departments", "tax", "loans", "comparison")) clerk.get("/api/reports/payroll." + report).is(403);
        for (var type : List.of("payroll.run", "payroll.payslip", "payroll.loan", "payroll.input")) assertThat(new String(clerk.download("POST", "/api/records/" + type + "/export", Map.of("excel", false)).body())).as(type).doesNotContain(secrets);
        clerk.post("/api/records/payroll.loan/find", Map.of("filters", List.of(Map.of("field", "amount", "operator", "is", "value", "51111")))).is(422);

        // Nothing under /api/payroll works with a key, however much its role may do.
        for (var path : List.of("/api/payroll/slips/" + slip, "/api/payroll/runs/" + run + "/amounts", "/api/payroll/runs/" + run + "/approve")) assertThat(call(strong, "POST", path, "{}").statusCode()).isIn(401, 403, 404);
        // The database holds no readable pay on the payslip, and names stay out of the log lines of the books.
        assertThat(everything().sql("SELECT encode(sealed, 'escape') FROM payroll.payslip WHERE id = ?::uuid").param(slip).query(String.class).single()).doesNotContain("71234", "Ada", "basic");
    }

    private HttpResponse<String> call(String key, String method, String path, String body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json").header("Authorization", "Bearer " + key)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    // ---- setting up

    @Test
    void structuresRatesAndTaxRulesAreChecked() {
        var d = new PayrollDesk(signUp("Set up"));
        assertThat(d.hr.tryMake(STRUCTURE, "name", "A", "lines", List.of(formula("a", "EARNING", "b"), formula("b", "STEP", "a"))).is(422).body().toString()).contains("circle");
        assertThat(d.hr.tryMake(STRUCTURE, "name", "A", "lines", List.of(formula("a", "EARNING", "salary"))).is(422).body().toString()).contains("nothing called salary");
        assertThat(d.hr.tryMake(STRUCTURE, "name", "A", "lines", List.of(formula("a", "EARNING", "wage / 0"))).is(422).body().toString()).contains("divides by zero");
        d.hr.tryMake(STRUCTURE, "name", "A", "lines", List.of()).is(422);
        d.hr.tryMake(RATE, "name", "Wage", "code", "wage", "startsOn", "2026-01-01", "value", "1").is(422);
        d.hr.tryMake(RATE, "name", "Twice", "code", "overtime_times", "startsOn", "2026-04-10", "value", "1").is(422);
        d.hr.tryMake("payroll.tax_rule", "name", "T", "startsOn", "2028-01-01", "yearMonth", 13, "bands", List.of(), "free", List.of()).is(422);
        d.owner.post("/api/payroll/start", Map.of("startsOn", "2026-05-01", "basicPercent", "60", "housePercent", "50", "medicalPercent", "10")).is(409);

        // A new value of a rate holds from its day.
        var ada = d.paid("Ada", "30000");
        d.hr.make(RATE, "name", "Basic", "code", "basic_percent", "startsOn", "2026-12-01", "value", "50");
        money(line(d.slip(d.approved("2026-11-01"), ada), "basic"), "18000");
        money(line(d.slip(d.run("2026-12-01"), ada), "basic"), "15000");

        var answer = d.owner.post("/api/payroll/try", Map.of("lines", List.of(formula("a", "EARNING", "wage + basic_percent"), formula("b", "DEDUCTION", "a / 10")), "values", Map.of("wage", "1000"), "on", "2026-11-05")).ok().body();
        money(n(answer.get("net")), "954");
        assertThat(d.owner.post("/api/payroll/try", Map.of("lines", List.of(formula("a", "EARNING", "wage / days")), "values", Map.of("wage", "1000"))).ok().body().get("problem").asString()).contains("days is 0");
    }

    @Test
    void aCompanyElsewhereStartsWithOneLine() throws Exception {
        var browser = new Browser();
        browser.post("/api/auth/sign-up", Map.of("name", "Owner", "email", newEmail(), "password", PASSWORD, "companyName", "Elsewhere", "countryCode", "GB", "currencyCode", "GBP")).ok();
        browser.post("/api/accounting/setup", Map.of("template", "simple")).status();
        browser.post("/api/payroll/start", Map.of("startsOn", "2026-01-01")).ok();
        var found = browser.post("/api/records/" + STRUCTURE + "/find", Map.of()).ok().body().get("rows");
        assertThat(found.size()).isEqualTo(1);
        assertThat(browser.post("/api/records/payroll.tax_rule/find", Map.of()).ok().body().get("rows").size()).isEqualTo(0);
        assertThat(browser.post("/api/records/payroll.rate/find", Map.of()).ok().body().get("rows").size()).isEqualTo(0);
    }

    @Test
    void runsThatAreLateAreFoundAndFiguresNeedTheRight() throws Exception {
        var d = withRoles();
        var clerk = addMember(d.owner, "Clerk");
        d.paid("Ada", "30000");
        try (var ignored = Today.pretend(LocalDate.of(2026, 12, 20))) {
            d.approved("2026-10-01");
            d.run("2026-11-01");
            var found = d.owner.get("/api/morning").ok().body().toString() + d.owner.get("/api/health-check").ok().body();
            assertThat(found).contains("Pay run November 2026", "Pay run October 2026", "Ada");
        }
        assertThat(clerk.get("/api/figures").ok().body().toString()).doesNotContain("payroll.cost");
    }

    private static JsonNode leaving(PayrollDesk d, String person, Object... wish) { return d.owner.post("/api/payroll/leaving/" + person, HrDesk.with(wish)).ok().body(); }
    private static BigDecimal amount(JsonNode answer, String kind) { return answer.get("lines").valueStream().filter(l -> l.get("kind").asString().equals(kind)).map(l -> PayrollDesk.n(l.get("amount"))).findFirst().orElse(BigDecimal.ZERO); }

    @Test
    void whoLeavesGetsWhatTheLawSaysInTheirLastPay() {
        var d = new PayrollDesk(signUp("Goodbye"));
        // 60,000 a month: a day is 2,000 of the whole wage and 1,200 of the basic pay.
        String[][] cases = {{"2023-06-01", "RESIGNED", "25200"}, {"2023-05-31", "RESIGNED", "54000"}, {"2016-06-01", "RESIGNED", "360000"}, {"2016-06-02", "RESIGNED", "162000"}, {"2023-06-01", "ENDED", "108000"}, {"2025-11-01", "REDUNDANT", "0"},
                {"2024-11-01", "DIED", "72000"}, {"2024-12-01", "DIED", "36000"}, {"2020-06-01", "SERIOUS", "0"}, {"2020-06-01", "MISCONDUCT", "108000"}};
        for (var c : cases) {
            var person = d.hr.person("Leaver " + c[0] + c[1], "joinedOn", c[0]);
            d.contract(person, "MONTHLY", "60000", c[0], null);
            d.owner.post("/api/hr/people/" + person + "/leaves", Map.of("on", "2026-05-31")).ok();
            assertThat(amount(leaving(d, person, "reason", c[1]), "Leaving pay")).as(c[0] + " " + c[1]).isEqualByComparingTo(c[2]);
        }

        var person = d.hr.person("Rina Leaves", "joinedOn", "2024-01-01");
        d.contract(person, "MONTHLY", "60000", "2024-01-01", null);
        d.owner.post("/api/payroll/leaving/" + person, Map.of("reason", "RESIGNED")).is(409);
        d.owner.post("/api/hr/people/" + person + "/leaves", Map.of("on", "2026-05-31")).ok();
        var loan = Fill.add(d.owner, PayrollDesk.LOAN, Map.of("employeeId", person, "kind", "LOAN", "amount", "9000", "instalment", "1000", "startsOn", "2026-05-01"));
        d.owner.post("/api/payroll/loans/" + loan + "/pay-out", Map.of("on", "2026-05-01", "before", true)).ok();
        var answer = leaving(d, person, "reason", "RESIGNED", "noticeMissing", 10, "leaveDays", 5);
        assertThat(answer.get("noticeDays").asInt()).isEqualTo(60);
        // 2 full years at 7 days, 5 days of leave, 10 days of notice.
        assertThat(PayrollDesk.n(answer.get("total"))).isEqualByComparingTo("14800");
        addMember(d.owner, "Staff").post("/api/payroll/leaving/" + person, Map.of("reason", "RESIGNED")).is(403);
        var wish = HrDesk.with("reason", "RESIGNED", "noticeMissing", 10, "leaveDays", 5);
        d.owner.post("/api/payroll/leaving/" + person + "/add", wish).ok();
        d.owner.post("/api/payroll/leaving/" + person + "/add", wish).is(409);

        var slip = d.slip(d.run("2026-05-01"), person);
        // The whole loan goes with the last pay, not one instalment.
        assertThat(PayrollDesk.net(slip)).isEqualByComparingTo("65800");
    }

    @Test
    void theHelperNeverReadsWages() {
        var owner = signUp("Private wages");
        owner.post("/api/connections", Map.of("connector", "fake-ai", "settings", Map.of("account", "a", "key", "k", "monthlyLimit", "5"))).ok();
        assertThat(HelperTest.ask(owner, null, "use find {\"type\": \"payroll.payslip\"}").toString()).contains("This is private");
        assertThat(HelperTest.ask(owner, null, "use report {\"key\": \"payroll.register\"}").toString()).contains("This is private");
        assertThat(HelperTest.ask(owner, null, "use list_reports {}").toString()).contains("accounting.").doesNotContain("payroll.");
        var one = HelperTest.ask(owner, null, "use list_reports {\"search\": \"Trial balance\"}").toString();
        assertThat(one).contains("questions").doesNotContain("payroll.").doesNotContain("This answer was cut");
        assertThat(HelperTest.ask(owner, null, "use list_reports {}").toString()).doesNotContain("This answer was cut");
    }

    @Test
    void aProvidentFundGrowsWithEachPayslipAndIsPaidOutOnce() {
        var d = new PayrollDesk(signUp("Saver"));
        var ann = d.paid("Ann", "10000");
        d.hr.make("accounting.account", "code", "2340", "name", "Provident fund", "kind", "CURRENT_LIABILITY");
        var account = d.books.account("2340");
        // A line that pays into another account would make the fund and the books differ.
        d.owner.post("/api/records/payroll.fund", Map.of("name", "Fund", "ownCode", "pf_own", "accountId", account)).is(422);
        var own = new java.util.HashMap<>(formula("pf_own", "DEDUCTION", "wage * 8 / 100"));
        var company = new java.util.HashMap<>(formula("pf_company", "EMPLOYER", "wage * 7 / 100"));
        own.put("accountId", account);
        company.put("accountId", account);
        d.structure("2026-01-01", formula("pay", "EARNING", "wage"), own, company);
        var fund = d.hr.make("payroll.fund", "name", "Fund", "ownCode", "pf_own", "companyCode", "pf_company", "accountId", account, "leastYears", 100 / 2);
        d.approved("2026-01-01");
        d.approved("2026-02-01");
        d.run("2026-03-01");
        var move = d.hr.make("payroll.fund_move", "fundId", fund, "employeeId", ann, "kind", "PROFIT", "date", "2026-03-05", "own", 40, "companyPart", 30);
        d.owner.post("/api/records/payroll.fund_move/" + move + "/actions/book").ok();
        // Two approved months: 2 × 800 and 2 × 700, and 70 profit. The trial run does not count.
        java.util.function.Function<Integer, java.math.BigDecimal> seen = column -> d.books.figure(d.owner.get("/api/reports/payroll.funds").ok().body().get("result"), "Total", column);
        for (var x : List.of(List.of(1, "1600"), List.of(2, "1400"), List.of(3, "70"), List.of(5, "1640"), List.of(6, "1430"), List.of(7, "3070"))) assertThat(seen.apply((Integer) x.get(0))).isEqualByComparingTo((String) x.get(1));

        // The company's part is not theirs yet, and nobody gets more than there is.
        var out = d.hr.make("payroll.fund_move", "fundId", fund, "employeeId", ann, "kind", "PAID", "date", "2026-03-31", "own", 1640, "companyPart", 1430, "bankId", d.bank());
        d.owner.post("/api/records/payroll.fund_move/" + out + "/actions/book").is(422);
        var much = d.hr.make("payroll.fund_move", "fundId", fund, "employeeId", ann, "kind", "PAID", "date", "2026-03-31", "own", 1641, "bankId", d.bank());
        d.owner.post("/api/records/payroll.fund_move/" + much + "/actions/book").is(422);
        var right = d.hr.make("payroll.fund_move", "fundId", fund, "employeeId", ann, "kind", "PAID", "date", "2026-03-31", "own", 1640, "bankId", d.bank());
        d.owner.post("/api/records/payroll.fund_move/" + right + "/actions/book").ok();
        d.owner.post("/api/records/payroll.fund_move/" + right + "/actions/book").is(409);
        var back = d.hr.make("payroll.fund_move", "fundId", fund, "employeeId", ann, "kind", "KEPT", "date", "2026-03-31", "companyPart", 1430);
        d.owner.post("/api/records/payroll.fund_move/" + back + "/actions/book").ok();
        assertThat(seen.apply(7)).isEqualByComparingTo("0");
        // The books agree: nothing is left on the fund's account.
        assertThat(everything().sql("SELECT sum(coalesce(debit, 0) - coalesce(credit, 0)) FROM accounting.entry_line WHERE account_id = ?::uuid").param(account).query(java.math.BigDecimal.class).single()).isEqualByComparingTo("0");
        d.check();
    }
}
