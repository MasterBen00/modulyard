package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

/** An office pays its people for a year. Some come and go in the middle of a month, one gets a raise, one pays back a loan, and some get a bonus. */
class PayrollYearTest extends IntegrationTest {

    @Test
    void anOfficePaysItsPeople() {
        var owner = signUp("A year of wages");
        try (var y = new BusinessYear(owner, LocalDate.of(2026, 5, 1))) {
            y.capital(5000000);
            var d = new PayrollDesk(owner);
            String ada = d.paid("Ada", "24000"), bob = d.paid("Bob", "21000"), cleo = d.paid("Cleo", "15000");
            d.contract(d.hr.person("Dan", "joinedOn", "2026-08-16"), "MONTHLY", "18000", "2026-08-16", null);
            var loan = new String[1];
            var owed = new BigDecimal[] {BigDecimal.ZERO};
            var runs = new ArrayList<String>();
            y.live(day -> {
                if (day.equals(LocalDate.of(2026, 7, 10))) {
                    loan[0] = d.hr.make(PayrollDesk.LOAN, "employeeId", bob, "kind", "LOAN", "amount", "10000", "instalment", "3000", "startsOn", "2026-07-10");
                    owner.post("/api/payroll/loans/" + loan[0] + "/pay-out", java.util.Map.of("on", day.toString(), "bankId", d.bank())).ok();
                    y.move("STAFF_LOANS", "1020", 10000);
                    owed[0] = new BigDecimal(10000);
                }
                if (day.equals(LocalDate.of(2026, 10, 15))) owner.post("/api/hr/people/" + cleo + "/leaves", java.util.Map.of("on", "2026-10-15", "reason", "New job", "checklist", false)).ok();
                if (y.day(3) && !runs.isEmpty()) {
                    var run = runs.removeFirst();
                    var net = PayrollDesk.n(d.values(run).get("net"));
                    d.step(run, "pay", "on", day.toString(), "bankId", d.bank()).ok();
                    y.move("WAGES_OWED", "1020", net);
                }
            }, day -> {
                var month = day.withDayOfMonth(1);
                int bonus = y.chance(50) ? y.some(1, 9) * 500 : 0;
                if (bonus > 0) d.extra(ada, "Bonus", "" + bonus, day.toString());
                var wages = new BigDecimal(24000 + 21000 + bonus);
                if (month.isBefore(LocalDate.of(2026, 10, 1))) wages = wages.add(new BigDecimal(15000));
                // Fifteen of 31 days, and sixteen of 31.
                if (month.equals(LocalDate.of(2026, 10, 1))) wages = wages.add(BusinessYear.share(new BigDecimal(15000), 15, 31));
                if (month.equals(LocalDate.of(2026, 8, 1))) wages = wages.add(BusinessYear.share(new BigDecimal(18000), 16, 31));
                if (month.isAfter(LocalDate.of(2026, 8, 1))) wages = wages.add(new BigDecimal(18000));
                var back = owed[0].min(new BigDecimal(3000));
                owed[0] = owed[0].subtract(back);
                var run = d.approved(month.toString());
                runs.add(run);
                assertThat(PayrollDesk.n(d.values(run).get("net"))).as("wages of " + month + " " + d.overview(run)).isEqualByComparingTo(wages.subtract(back));
                y.move("6000", "WAGES_OWED", wages);
                y.move("WAGES_OWED", "STAFF_LOANS", back);
                d.check();
            });
        }
    }
}
