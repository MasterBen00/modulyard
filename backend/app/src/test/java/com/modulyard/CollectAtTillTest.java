package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CollectAtTillTest extends IntegrationTest {

    @Test
    void anOnlineOrderIsPaidAndHandedOutAtTheTill() {
        var d = new WebsiteDesk(signUp("Collects"), port, json);
        var room = new Stockroom(d.owner);
        var item = room.item("Vase", 60);
        d.edit("catalogue.item", item, "salesPrice", 100).ok();
        room.receive(Stockroom.line(item, 3));
        d.product(item);
        d.add("website.delivery_way", Map.of("name", "At the shop", "kind", "COLLECT", "place", "1 Main Road"));
        d.shopper().takes(item, 2).says(newEmail(), "kind", "COLLECT").done("CASH");
        var till = new PosDesk(d.owner);
        assertThat(till.start().get("collects").asBoolean()).isTrue();
        till.open(50);

        assertThat(d.owner.get("/api/pos/collect?find=nobody").ok().body().size()).isZero();
        var order = d.owner.get("/api/pos/collect?find=rina").ok().body().get(0);
        assertThat(order.get("goods").get(0).asString()).isEqualTo("2 × Vase");
        assertThat(Books.number(order.get("toPay"))).isEqualByComparingTo("200");
        String id = order.get("id").asString(), path = "/api/pos/collect/website.store_order/" + id;
        var hand = new HashMap<String, Object>(Map.of("key", UUID.randomUUID().toString(), "shiftId", till.shift, "cashierId", till.cashier));
        d.owner.post(path, hand).is(422);
        hand.put("methodId", till.credit);
        d.owner.post(path, hand).is(422);
        hand.put("methodId", till.cash);
        d.owner.post(path, hand).ok();
        // The answer got lost and the till asks again: nothing is taken twice.
        d.owner.post(path, hand).ok();
        hand.put("key", UUID.randomUUID().toString());
        d.owner.post(path, hand).is(409);

        assertThat(d.get("website.store_order", id).get("state").asString()).isEqualTo("SENT");
        assertThat(d.get("website.store_order", id).get("paidOn").isNull()).isFalse();
        assertThat(Books.number(room.stock(item).findValue("onHand"))).isEqualByComparingTo("1");
        assertThat(Books.number(till.sums().get("cash"))).isEqualByComparingTo("250");
        till.close(250).ok();
        assertThat(d.owner.get("/api/pos/collect").ok().body().size()).isZero();
        assertThat(d.owner.get("/api/records/pos.shift/" + till.shift).ok().body().get("record").get("values").get("state").asString()).isEqualTo("CLOSED");
    }
}
