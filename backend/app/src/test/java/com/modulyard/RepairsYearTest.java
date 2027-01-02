package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.RepairsDesk.JOB;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A repair shop for a year: screens are bought and built into phones, some customers say no and pay for the look, and every phone goes back. */
class RepairsYearTest extends IntegrationTest {

    @Test
    void phonesAreRepaired() {
        var owner = signUp("A year of phones");
        try (var y = new BusinessYear(owner).everyDays(3)) {
            y.capital(5000);
            var r = new RepairsDesk(owner);
            var screens = new BusinessYear.Goods();
            screens.put(5, new BigDecimal(150));
            y.move("STOCK", "STOCK_RECEIVED", 150);
            var here = new ArrayList<String>();
            int[] number = {1000};
            y.live(day -> {
                if (y.day(1)) {
                    int quantity = y.some(5, 15), cost = y.some(25, 40);
                    r.stock.receive(Stockroom.line(r.screen, quantity, "cost", cost));
                    screens.put(quantity, new BigDecimal(quantity * cost));
                    y.move("STOCK", "STOCK_RECEIVED", quantity * cost);
                }
                for (var job : List.copyOf(here)) if (y.chance(50)) {
                    // 40 for the work and 60 for the screen.
                    y.pays(JOB, job, 100);
                    var invoice = r.post(job, "return", "to", "Ada", "invoice", true, "serviced", false, "unpaid", false).ok().body().get("invoice").asString();
                    y.invoice(invoice, 100);
                    y.move("1100", "4000", 100);
                    here.remove(job);
                }
                if (screens.lie > 0 && y.chance(70)) {
                    var job = r.take("" + number[0]++);
                    if (y.chance(20)) {
                        r.post(job, "no", "by", "Ada").ok();
                        int fee = y.charged(JOB, job).intValue();
                        assertThat(fee).as("15 for having looked at it").isEqualTo(15);
                        y.pays(JOB, job, fee);
                        y.invoice(r.post(job, "return", "to", "Ada", "invoice", true, "serviced", false, "unpaid", false).ok().body().get("invoice").asString(), fee);
                        y.move("1100", "4000", fee);
                        return;
                    }
                    r.post(job, "yes", "by", "Ada").ok();
                    r.post(job, "ready", "outcome", "FIXED").ok();
                    y.move("COST_OF_GOODS", "STOCK", screens.take(1));
                    here.add(job);
                }
            }, day -> {
                assertThat(r.stock.value()).isEqualByComparingTo(screens.worth);
                assertThat(r.onHand()).isEqualByComparingTo(new BigDecimal(screens.lie));
            });
        }
    }
}
