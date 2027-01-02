package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.StoreroomsDesk.CONTRACT;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Two rooms for a year: one is rented all the time, the other changes hands. Rent comes every month, and a deposit pays for a dent in the door. */
class StoreroomsYearTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void roomsAreRented() {
        var owner = signUp("A year of rooms");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var s = new StoreroomsDesk(owner);
            var rented = new String[2];
            var debts = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO};
            var deposit = new boolean[2];
            y.live(day -> {
                // Whoever said that they leave today is not charged for this month.
                boolean leaving = day.getMonthValue() % 4 == 0;
                worker.runWaiting();
                for (int i = 0; i < 2; i++) {
                    if (rented[i] != null && y.day(1) && !(leaving && i == 1)) {
                        y.move("1100", "4000", 310);
                        debts[i] = debts[i].add(new BigDecimal(310));
                    }
                    // A new tenant comes now and then, and pays for the rest of the month.
                    if (rented[i] == null && (i == 0 || day.getDayOfMonth() == 9 && day.getMonthValue() % 4 == 1)) {
                        rented[i] = s.rented(i == 0 ? s.a : s.b, day, "contactId", s.person("Tenant " + day, newEmail()));
                        var rent = StoreroomsDesk.part("310", day);
                        y.move("1100", "4000", rent);
                        debts[i] = rent;
                        deposit[i] = false;
                        assertThat(s.charged(rented[i])).isEqualByComparingTo(rent);
                    }
                    if (rented[i] != null && debts[i].signum() > 0 && y.chance(40)) {
                        // The first time the deposit is paid as well.
                        var much = deposit[i] ? debts[i] : debts[i].add(new BigDecimal(100));
                        y.pays(CONTRACT, rented[i], much);
                        if (!deposit[i]) y.move("1100", "STORAGE_DEPOSITS", 100);
                        deposit[i] = true;
                        debts[i] = BigDecimal.ZERO;
                        assertThat(BusinessYear.money(s.info(rented[i]).get("held"))).isEqualByComparingTo(new BigDecimal(100));
                    }
                }
                if (day.getDayOfMonth() == 21 && day.getMonthValue() % 4 == 3 && rented[1] != null) s.act(rented[1], "notice", "until", day.plusMonths(1).withDayOfMonth(1)).ok();
                if (y.day(1) && day.getMonthValue() % 4 == 0 && rented[1] != null) {
                    if (debts[1].signum() > 0) y.pays(CONTRACT, rented[1], debts[1]);
                    s.act(rented[1], "finish", "inspection", "One dent", "deductions", List.of(with("text", "Dent in the door", "amount", 30))).ok();
                    y.move("1100", "4000", 30);
                    y.move("STORAGE_DEPOSITS", "1100", 30);
                    s.act(rented[1], "deposit", "accountId", y.books.account("1020")).ok();
                    y.move("STORAGE_DEPOSITS", "1020", 70);
                    rented[1] = null;
                }
            });
        }
    }
}
