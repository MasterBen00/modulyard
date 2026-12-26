package com.modulyard;

import static com.modulyard.DeliveryDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Jobs for sales orders and returns, when sales is in the app. */
class DeliveryWithSalesTest extends IntegrationTest {

    private static final String SOURCES = "/api/delivery/sources/";

    @Test
    void anOrderBecomesAJobAndIsCancelledWithIt() {
        var owner = signUp("Order jobs");
        var s = new SalesDesk(owner, Map.of("addresses", List.of(Map.of("purpose", "DELIVERY", "line1", "Green Road 3", "city", "Dhaka"))));
        var d = new DeliveryDesk(owner);
        var draft = s.draft("sales.order", Map.of(), List.of(SalesDesk.work("Table", 500)));
        owner.post(SOURCES + "sales.order/" + draft, Map.of()).is(409);
        var order = s.order(Map.of(), SalesDesk.work("Table", 500));
        var job = owner.post(SOURCES + "sales.order/" + order, Map.of("cashDue", 500)).ok().body().get("id").asString();
        assertThat(d.text(job, "address")).isEqualTo("Green Road 3, Dhaka");
        assertThat(d.text(job, "goods")).contains("Table");
        assertThat(d.text(job, "goodsValue")).startsWith("5");
        s.act("sales.order", order, "cancel").ok();
        assertThat(d.text(job, "state")).isEqualTo("CANCELLED");

        // Without stock in this company, a confirmed order is what starts a job by itself.
        d.settings("autoJobs", true).ok();
        var quiet = s.order(Map.of(), SalesDesk.work("Chair", 100));
        assertThat(d.count("job", "source_id = ?::uuid", quiet)).isZero();
        everything().sql("UPDATE platform.company SET modules_off = '{inventory}' WHERE id = ?").param(owner.companyId()).update();
        var auto = s.order(Map.of(), SalesDesk.work("Chair", 100));
        assertThat(d.count("job", "source_id = ?::uuid AND state = 'NEW'", auto)).isEqualTo(1);
    }
}
