package com.modulyard;

import static com.modulyard.AssetsDesk.ASSET;
import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

/** Machines of a company over a year: they lose value every month, one is sold with a gain, and one is lost. */
class AssetsYearTest extends IntegrationTest {

    private static final class Machine {
        String id;
        int each, months, worth, cost;
    }

    @Test
    void machinesLoseTheirValue() {
        var owner = signUp("A year of machines");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var a = new AssetsDesk(owner);
            var all = new ArrayList<Machine>();
            // The morning of the first has posted what the last month took.
            Runnable month = () -> {
                for (var m : all) if (m.months > 0) {
                    m.months--;
                    m.worth -= m.each;
                    y.move("6950", "1590", m.each);
                }
            };
            y.inTheNewYear(month).live(day -> {
                if (y.day(1)) month.run();
                if (y.day(5) && day.getMonthValue() % 2 == 1) {
                    var m = new Machine();
                    m.each = y.some(1, 20) * 10;
                    m.months = y.some(5, 30);
                    m.cost = m.worth = m.each * m.months;
                    m.id = a.asset("Machine " + day);
                    a.value(m.id, m.cost, day, "lifeMonths", m.months).ok();
                    y.move("1500", "3900", m.cost);
                    all.add(m);
                }
                if (day.getDayOfMonth() == 17 && day.getMonthValue() % 4 == 0) {
                    var m = all.removeFirst();
                    boolean sold = day.getMonthValue() != 8;
                    if (sold) owner.post("/api/assets/" + m.id + "/leave", with("kind", "SOLD", "amount", m.worth + 100, "accountId", a.books.account("1020"))).ok();
                    else owner.post("/api/assets/" + m.id + "/leave", with("kind", "LOST")).ok();
                    y.move("1590", "1500", m.cost - m.worth);
                    if (sold) {
                        y.move("1020", "1500", m.worth);
                        y.move("1020", "ASSET_GAINS", 100);
                    } else y.move("ASSET_GAINS", "1500", m.worth);
                }
            }, day -> {
                a.check();
                for (var m : all) assertThat(a.money(m.id, "bookValue")).isEqualByComparingTo(new BigDecimal(m.worth));
            });
        }
    }
}
