package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Today;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Three people over fifteen months: leave is earned each month or each year, used, carried over and lost, and the balance is right every time. */
class HrYearTest extends IntegrationTest {

    private static final class Person {
        String id;
        /** Days left of the leave of the year, of the part that came from last year, and how much monthly leave was used. */
        int yearly = 12, carried, used;
        LocalDate free;
    }

    @Test
    void leaveIsEarnedAndUsed() throws Exception {
        var owner = signUp("A year of leave");
        var start = LocalDate.of(2025, 1, 1);
        var random = new Random(7);
        var all = new ArrayList<Person>();
        HrDesk d;
        String yearly, monthly;
        try (var ignored = Today.pretend(start)) {
            d = new HrDesk(owner);
            yearly = d.leaveType("Yearly");
            d.make("hr.leave_rule", "leaveTypeId", yearly, "startsOn", "2025-01-01", "how", "YEARLY", "daysAYear", 12, "carryOver", 4, "carryMonths", 3);
            monthly = d.leaveType("Monthly");
            d.make("hr.leave_rule", "leaveTypeId", monthly, "startsOn", "2025-01-01", "how", "MONTHLY", "daysAYear", 12);
            for (var name : new String[] {"Ann", "Bob", "Cleo"}) {
                var p = new Person();
                p.id = d.person(name);
                p.free = start;
                all.add(p);
            }
        }
        Mornings.live(owner, start, LocalDate.of(2026, 4, 2), 5, day -> {
            if (day.getDayOfMonth() == 1 && day.isAfter(start)) for (var p : all) {
                if (day.getMonthValue() == 1) {
                    p.carried = Math.min(4, p.yearly);
                    p.yearly = p.carried + 12;
                }
                if (day.getYear() == 2026 && day.getMonthValue() == 4) {
                    p.yearly -= p.carried;
                    p.carried = 0;
                }
            }
            // A day is earned on the last day of each month.
            int months = (int) java.time.temporal.ChronoUnit.MONTHS.between(start, day.plusDays(1));
            for (var p : all) {
                assertThat(d.left(p.id, yearly)).isEqualByComparingTo("" + p.yearly);
                assertThat(d.left(p.id, monthly)).isEqualByComparingTo("" + (months - p.used));
                if (day.isBefore(p.free) || random.nextInt(100) >= 20) continue;
                // Away for one to three days that begin today; Friday and Saturday are free anyway.
                var last = day.plusDays(random.nextInt(3));
                int days = (int) day.datesUntil(last.plusDays(1)).filter(x -> x.getDayOfWeek() != DayOfWeek.FRIDAY && x.getDayOfWeek() != DayOfWeek.SATURDAY).count();
                boolean ofYear = random.nextBoolean();
                // Leave that ends in another month would touch two rules at once.
                if (days == 0 || last.getMonthValue() != day.getMonthValue()) continue;
                var asked = d.tryMake(HrDesk.LEAVE, "employeeId", p.id, "leaveTypeId", ofYear ? yearly : monthly, "startsOn", day, "endsOn", last);
                if (days > (ofYear ? p.yearly : months - p.used)) {
                    asked.is(422);
                    continue;
                }
                asked.ok();
                p.free = last.plusDays(1);
                if (ofYear) {
                    p.yearly -= days;
                    p.carried = Math.max(0, p.carried - days);
                } else p.used += days;
            }
        });
    }
}
