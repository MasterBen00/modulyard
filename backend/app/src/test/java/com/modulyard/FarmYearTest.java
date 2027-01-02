package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.FarmDesk.HARVEST;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** A farm for a year: wheat is sown, sprayed, harvested in two goes and sometimes lost to hail, and the cows eat hay and give milk. */
class FarmYearTest extends IntegrationTest {

    @Test
    void aYearOnTheFields() {
        var owner = signUp("A year on the farm");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(1000);
            var f = new FarmDesk(owner);
            y.move("STOCK", "STOCK_RECEIVED", 3500);
            var growing = new String[1];
            var eaten = new BigDecimal[] {BigDecimal.ZERO};
            var milk = new BusinessYear.Goods();
            // What no milk carried is a cost when the next month begins.
            Runnable month = () -> {
                y.move("FARM_COST", "WORK_IN_PROGRESS", eaten[0]);
                eaten[0] = BigDecimal.ZERO;
            };
            var put = new BigDecimal[] {BigDecimal.ZERO};
            y.inTheNewYear(month).live(day -> {
                int of = day.getDayOfMonth();
                if (of == 1 && day.getMonthValue() % 2 == 1) {
                    int kilos = y.some(20, 50);
                    growing[0] = f.growing(0, 5);
                    f.work("SOW", growing[0], null, 0, "at", day + "T08:00:00+06:00", "hours", 2, "otherCost", 30, "lines", FarmDesk.used(f.seed, kilos)).ok();
                    put[0] = new BigDecimal(2 * kilos);
                    y.move("WORK_IN_PROGRESS", "STOCK", put[0]);
                }
                if (of == 5 && growing[0] != null && y.chance(50)) {
                    f.work("SPRAY", growing[0], null, 0, "at", day + "T08:00:00+06:00", "lines", FarmDesk.used(f.spray, 2)).ok();
                    put[0] = put[0].add(new BigDecimal(20));
                    y.move("WORK_IN_PROGRESS", "STOCK", 20);
                }
                if (of == 21 && growing[0] != null) {
                    if (y.chance(25)) {
                        owner.post("/api/farm/plantings/" + growing[0] + "/finish", with("state", "FAILED", "day", day, "why", "Hail")).ok();
                        y.move("FARM_COST", "WORK_IN_PROGRESS", put[0]);
                    } else {
                        // Half of what was expected carries half of what was put in.
                        var half = f.harvest(growing[0], 0, 250).ok().body().get("id").asString();
                        assertThat(BusinessYear.money(f.values(HARVEST, half).get("value"))).isEqualByComparingTo(BusinessYear.share(put[0], 1, 2));
                        f.harvest(growing[0], 0, y.some(50, 300), "last", true).ok();
                        y.move("STOCK", "WORK_IN_PROGRESS", put[0]);
                    }
                    growing[0] = null;
                }
                if (of == 1) month.run();
                if (of == 17) {
                    // Milk takes as much of the feed with it as milk is worth, at first 0.40 a litre, as long as there is some.
                    int litres = y.some(1, 14) * 5;
                    f.gather(f.cows, 0, litres).ok();
                    var carried = (milk.lie == 0 ? BusinessYear.money(litres * 0.4) : BusinessYear.share(milk.worth, litres, milk.lie)).min(eaten[0]);
                    milk.put(litres, carried);
                    y.move("STOCK", "WORK_IN_PROGRESS", carried);
                    eaten[0] = eaten[0].subtract(carried);
                }
                if (of == 13) {
                    f.work("FEED", null, f.cows, 0, "at", day + "T08:00:00+06:00", "lines", FarmDesk.used(f.feed, 40)).ok();
                    y.move("WORK_IN_PROGRESS", "STOCK", 20);
                    eaten[0] = new BigDecimal(20);
                }
            });
        }
    }
}
