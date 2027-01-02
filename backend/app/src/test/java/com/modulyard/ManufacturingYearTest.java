package com.modulyard;

import static com.modulyard.Stockroom.line;
import static com.modulyard.Workshop.step;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A workshop makes chairs for a year: wood at changing prices, pieces that go wrong, and work that lies half finished when a month ends. */
class ManufacturingYearTest extends IntegrationTest {

    private static final class Job {
        String id;
        int quantity;
        BigDecimal inside;
    }

    @Test
    void aWorkshopMakesChairs() {
        var owner = signUp("A year of chairs");
        try (var y = new BusinessYear(owner)) {
            y.capital(50000);
            var w = new Workshop(owner);
            owner.put("/api/manufacturing/settings", Map.of("overhead", 10, "plannedTime", true)).ok();
            var wood = w.item("Wood", 5);
            var chair = w.item("Chair", 0);
            w.list(chair, List.of(line(wood, 4, "step", 1)), List.of(step("Cut", w.saw, 0, 10), step("Paint", w.saw, 0, 20)));
            BusinessYear.Goods woods = new BusinessYear.Goods(), chairs = new BusinessYear.Goods();
            var job = new Job();
            y.live(day -> {
                if (y.day(1)) {
                    int quantity = y.some(200, 400);
                    var cost = BusinessYear.money(y.some(450, 620) / 100.0);
                    w.receive(line(wood, quantity, "cost", cost));
                    woods.put(quantity, cost.multiply(BigDecimal.valueOf(quantity)));
                    y.move("STOCK", "STOCK_RECEIVED", cost.multiply(BigDecimal.valueOf(quantity)));
                }
                // Cut on one day, painted three days later. The last ones of a month wait for the next.
                if (day.getDayOfMonth() % 7 == 2) {
                    job.quantity = y.some(5, 15);
                    job.id = w.order(chair, job.quantity);
                    w.report(job.id, 1, job.quantity, 0).ok();
                    var used = woods.take(4 * job.quantity);
                    // 10 minutes each at 30 for the person and 12 for the machine an hour, and 10% on that.
                    var work = BusinessYear.money(job.quantity * 7 * 1.1);
                    job.inside = used.add(work);
                    y.move("WORK_IN_PROGRESS", "STOCK", used);
                    y.move("WORK_IN_PROGRESS", "5920", work);
                }
                if (day.getDayOfMonth() % 7 == 5 && job.id != null) {
                    int bad = y.chance(40) ? y.some(1, 2) : 0;
                    w.report(job.id, 2, job.quantity - bad, bad).ok();
                    w.act(Workshop.ORDER, job.id, "finish").ok();
                    var work = BusinessYear.money(job.quantity * 14 * 1.1);
                    y.move("WORK_IN_PROGRESS", "5920", work);
                    var all = job.inside.add(work);
                    var scrap = BusinessYear.share(all, bad, job.quantity);
                    y.move("5910", "WORK_IN_PROGRESS", scrap);
                    y.move("STOCK", "WORK_IN_PROGRESS", all.subtract(scrap));
                    chairs.put(job.quantity - bad, all.subtract(scrap));
                    var cost = w.cost(job.id);
                    assertThat(Workshop.sum(cost, "materials", "labour", "machine", "overhead")).isEqualByComparingTo(all);
                    job.id = null;
                }
                if (day.getDayOfMonth() % 7 == 6 && chairs.lie > 3) {
                    int sold = y.some(1, chairs.lie - 1);
                    w.act(Stockroom.DELIVERY, w.delivery(line(chair, sold)), "deliver").ok();
                    y.move("COST_OF_GOODS", "STOCK", chairs.take(sold));
                }
            }, day -> {
                assertThat(w.value()).isEqualByComparingTo(woods.worth.add(chairs.worth));
                assertThat(BusinessYear.money(w.stock(chair).get("level").get("onHand"))).isEqualByComparingTo(BigDecimal.valueOf(chairs.lie));
            });
        }
    }
}
