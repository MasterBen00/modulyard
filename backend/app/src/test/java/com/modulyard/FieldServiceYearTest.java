package com.modulyard;

import static com.modulyard.FieldDesk.VISIT;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Somebody drives out to broken boilers for a year, builds in pumps from the store, and sends bills that are paid sooner or later. */
class FieldServiceYearTest extends IntegrationTest {

    @Test
    void boilersAreRepaired() {
        var owner = signUp("A year of boilers");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(5000);
            var f = new FieldDesk(owner);
            var pumps = new BusinessYear.Goods();
            pumps.put(5, new BigDecimal(125));
            y.move("STOCK", "STOCK_RECEIVED", 125);
            var bills = new ArrayList<String>();
            y.live(day -> {
                if (y.day(1)) {
                    int quantity = y.some(4, 12), cost = y.some(20, 33);
                    f.stock.receive(Stockroom.line(f.pump, quantity, "cost", cost));
                    pumps.put(quantity, new BigDecimal(quantity * cost));
                    y.move("STOCK", "STOCK_RECEIVED", quantity * cost);
                }
                if (y.chance(65)) {
                    int used = Math.min(pumps.lie, y.some(0, 2));
                    var visit = f.visit();
                    f.plan(visit, 0, 23).ok();
                    f.post(visit, "arrive").ok();
                    if (used > 0) f.post(visit, "used", "itemId", f.pump, "quantity", used).ok();
                    f.post(visit, "yes", "by", "Ada").ok();
                    f.tick(visit);
                    f.finish(visit).ok();
                    if (used > 0) y.move("COST_OF_GOODS", "STOCK", pumps.take(used));
                    // 40 for coming, 60 for each pump, and an hour for 50.
                    int total = 90 + 60 * used;
                    assertThat(y.charged(VISIT, visit)).isEqualByComparingTo(new BigDecimal(total));
                    var bill = f.post(visit, "invoice").ok().body().get("id").asString();
                    y.invoice(bill, total);
                    y.move("1100", "4000", total);
                    bills.add(bill);
                }
                for (var bill : List.copyOf(bills)) if (y.chance(30)) {
                    y.paid(bill, y.open(bill));
                    bills.remove(bill);
                }
            }, day -> {
                assertThat(f.stock.value()).isEqualByComparingTo(pumps.worth);
                assertThat(f.onHand()).isEqualByComparingTo(new BigDecimal(pumps.lie));
            });
        }
    }
}
