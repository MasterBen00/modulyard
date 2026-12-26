package com.modulyard;

import static com.modulyard.DeliveryDesk.*;
import static com.modulyard.WebsiteDesk.ORDER;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** An online order from the shop to the door and into the books. */
class OnlineOrderToTheDoorTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static String text(String sql, Object... values) { return everything().sql(sql).params(java.util.List.of(values)).query(String.class).single(); }

    @Test
    void stockCashAndAccountsAgreeAfterAnOfflineDelivery() {
        var shop = new WebsiteDesk(signUp("To the door"), port, json);
        var owner = shop.owner;
        var room = new Stockroom(owner);
        var road = new DeliveryDesk(owner);
        road.settings("autoJobs", true).ok();
        var ann = addMember(owner, "Staff");
        var driver = road.driver("Ann Lee", ann);
        var item = room.item("Mug", 60);
        shop.edit("catalogue.item", item, "salesPrice", 100).ok();
        room.receive(Stockroom.line(item, 10));
        shop.product(item);

        shop.shopper().takes(item, 3).says(newEmail()).done("CASH");
        var order = shop.only();
        var total = new BigDecimal(order.get("values").get("total").asString());
        assertThat(total).isEqualByComparingTo("300");
        room.act(Stockroom.DELIVERY, text("SELECT DISTINCT document_id::text FROM accounting.order_link WHERE order_id = ?::uuid AND way = 'MOVED'", order.get("values").get("orderId").asString()), "deliver").ok();
        // The job knows by itself what the customer pays at the door.
        var job = text("SELECT id::text FROM delivery.job WHERE company_id = ?", owner.companyId());
        assertThat(road.values("delivery.job", job).get("cashDue").asString()).startsWith("300");

        // The phone had no connection: everything arrives later, with its own times, and some of it twice.
        var route = road.route(driver, job);
        var stop = road.stop(route, job);
        send(ann, "START", "routeId", route, "at", ago(90)).ok();
        send(ann, "ARRIVE", "stopId", stop, "at", ago(60)).ok();
        var done = act("DONE", "stopId", stop, "cash", 300, "receivedBy", "The customer", "at", ago(58));
        send(ann, done).ok();
        send(ann, done).ok();
        send(ann, "END", "routeId", route, "at", ago(30)).ok();
        assertThat(road.text(job, "state")).isEqualTo("DONE");
        assertThat(new BigDecimal(road.purse(driver).get("held").asString())).isEqualByComparingTo(total);
        owner.post("/api/delivery/handovers", Map.of("driver", driver, "amount", 300, "key", UUID.randomUUID())).ok();
        assertThat(new BigDecimal(road.purse(driver).get("held").asString())).isZero();

        everything().sql("UPDATE platform.job SET run_at = now() WHERE kind = 'website.bill' AND status = 'waiting'").update();
        worker.runWaiting();
        shop.act(ORDER, order.get("id").asString(), "paid").ok();
        assertThat(new BigDecimal(text("SELECT sum(balance)::text FROM accounting.invoice WHERE company_id = ?", owner.companyId()))).isZero();
        assertThat(new BigDecimal(text("SELECT sum(amount)::text FROM accounting.receipt WHERE company_id = ?", owner.companyId()))).isEqualByComparingTo(total);
        assertThat(new BigDecimal(room.stock(item).get("level").get("onHand").asString())).isEqualByComparingTo("7");
        shop.books.check();
    }
}
