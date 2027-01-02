package com.modulyard;

import static com.modulyard.WebsiteDesk.ORDER;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** An online shop for a year: orders are paid in advance or at the door, parcels go out, invoices are made by themselves, and a few orders are cancelled. */
class WebsiteYearTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @Test
    void ordersForAWholeYear() {
        var owner = signUp("A year of parcels to customers");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(5000);
            var d = new WebsiteDesk(owner, port, json);
            var room = new Stockroom(owner);
            var item = room.item("Mug", 60);
            d.edit("catalogue.item", item, "salesPrice", 100).ok();
            d.product(item);
            var shelf = new BusinessYear.Goods();
            int[] sent = {0}, visitors = {0};
            y.live(day -> {
                if (shelf.lie < 10) {
                    int many = y.some(20, 40), cost = y.some(50, 70);
                    room.receive(Stockroom.line(item, many, "cost", cost));
                    shelf.put(many, new BigDecimal(many * cost));
                    y.move("STOCK", "STOCK_RECEIVED", many * cost);
                }
                if (y.chance(80)) {
                    int many = y.some(1, 3);
                    boolean before = y.chance(50);
                    var s = d.shopper();
                    // Everybody has an address of their own, as the store slows down who orders too often.
                    s.headers = java.util.Map.of("X-Forwarded-For", "203.0.113." + ++visitors[0]);
                    s.takes(item, many).says(newEmail());
                    var path = s.done(before ? "TEST" : "CASH");
                    var order = everything().sql("SELECT id::text FROM website.store_order WHERE company_id = ? ORDER BY created_at DESC LIMIT 1").param(owner.companyId()).query(String.class).single();
                    if (!before && y.chance(20)) {
                        // Changed their mind before it was sent: nothing happened in the books.
                        s.press(path + "/cancel").is(303);
                        assertThat(d.get(ORDER, order).get("state").asString()).isEqualTo("CANCELLED");
                        return;
                    }
                    if (before) {
                        s.press(path + "/pay", "result", "paid").is(303);
                        y.move("1000", "1100", 100 * many);
                    }
                    var delivery = everything().sql("SELECT document_id::text FROM accounting.order_link WHERE order_id = ?::uuid AND way = 'MOVED' LIMIT 1").param(d.get(ORDER, order).get("orderId").asString()).query(String.class).single();
                    room.act(Stockroom.DELIVERY, delivery, "deliver").ok();
                    y.move("COST_OF_GOODS", "STOCK", shelf.take(many));
                    everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'website.bill' AND status = 'waiting'").update();
                    worker.runWaiting();
                    y.move("1100", "4000", 100 * many);
                    if (!before) {
                        d.act(ORDER, order, "paid").ok();
                        y.move("1000", "1100", 100 * many);
                    }
                    assertThat(d.get(ORDER, order).get("state").asString()).isEqualTo("SENT");
                    sent[0]++;
                }
            }, day -> {
                assertThat(room.value()).isEqualByComparingTo(shelf.worth);
                assertThat(everything().sql("SELECT count(*) FROM accounting.invoice WHERE company_id = ? AND state = 'PAID' AND balance = 0").param(owner.companyId()).query(Integer.class).single()).isEqualTo(sent[0]);
            });
        }
    }
}
