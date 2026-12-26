package com.modulyard;

import static com.modulyard.DeliveryDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Jobs that come from stock deliveries, transfers, orders and returns, when those modules are in the app. */
class DeliveryWithStockTest extends IntegrationTest {

    private static final String SOURCES = "/api/delivery/sources/";

    @Test
    void aStockDeliveryBecomesOneJob() {
        var s = new Stockroom(signUp("Stock jobs"));
        var d = new DeliveryDesk(s.owner);
        var item = s.item("Tea", 5);
        s.receive(Stockroom.line(item, 100));
        var by = s.add("inventory.delivery", Map.of("contactId", s.contact, "warehouseId", s.main, "address", "Road 5, Banani", "lines", java.util.List.of(Stockroom.line(item, 3))));
        // Off until the company switches it on.
        s.act("inventory.delivery", by, "deliver").ok();
        assertThat(d.count("job", "true")).isZero();
        var made = d.owner.post(SOURCES + "inventory.delivery/" + by, Map.of("parcels", 2, "cashDue", 70)).ok().body().get("id").asString();
        assertThat(d.text(made, "address")).isEqualTo("Road 5, Banani");
        assertThat(d.text(made, "goods")).contains("3 × Tea");
        assertThat(d.text(made, "sourceNumber")).isEqualTo(s.get("inventory.delivery", by).get("values").get("number").asString());
        d.owner.post(SOURCES + "inventory.delivery/" + by, Map.of()).is(409);
        d.step(JOB, made, "cancel").ok();
        d.owner.post(SOURCES + "inventory.delivery/" + by, Map.of()).ok();
        assertThat(d.owner.get(SOURCES + "inventory.delivery/" + by).ok().body()).hasSize(2);
        addMember(d.owner, "Staff").post(SOURCES + "inventory.delivery/" + by, Map.of()).is(403);

        d.settings("autoJobs", true).ok();
        var auto = s.add("inventory.delivery", Map.of("contactId", s.contact, "warehouseId", s.main, "address", "Road 6", "lines", java.util.List.of(Stockroom.line(item, 1))));
        s.act("inventory.delivery", auto, "deliver").ok();
        assertThat(d.count("job", "source_id = ?::uuid AND state = 'NEW'", auto)).isEqualTo(1);
        // Without an address there is no job, but the goods leave all the same.
        var none = s.delivery(Stockroom.line(item, 1));
        s.act("inventory.delivery", none, "deliver").ok();
        assertThat(d.count("job", "source_id = ?::uuid", none)).isZero();
        d.owner.post(SOURCES + "inventory.delivery/" + none, Map.of()).is(422);

        var second = s.add("inventory.warehouse", Map.of("name", "Shop", "address", "Shop Street 1"));
        var move = s.add("inventory.transfer", Map.of("fromId", s.place(s.main), "toId", s.place(second), "lines", java.util.List.of(Stockroom.line(item, 2))));
        var job = d.owner.post(SOURCES + "inventory.transfer/" + move, Map.of()).ok().body().get("id").asString();
        assertThat(d.text(job, "kind")).isEqualTo("TRANSFER");
        assertThat(d.text(job, "address")).isEqualTo("Shop Street 1");
        // Cancelled there, cancelled here.
        s.act("inventory.transfer", move, "cancel").ok();
        assertThat(d.text(job, "state")).isEqualTo("CANCELLED");
    }
}
