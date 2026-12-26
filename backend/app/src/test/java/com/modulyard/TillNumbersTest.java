package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TillNumbersTest extends IntegrationTest {

    @Test
    void serialNumbersAndBatchesAreSoldAndComeBack() {
        var owner = signUp("Numbers");
        new Books(owner);
        var room = new Stockroom(owner);
        String phone = room.item("Phone", 100), milk = room.item("Milk", 1);
        room.rule(phone, "SERIAL");
        room.rule(milk, "BATCH");
        room.receive(with(Stockroom.line(phone, 2), List.of("SN-1", "SN-2"), null));
        room.receive(with(Stockroom.line(milk, 10), List.of("OLD"), LocalDate.now().minusDays(3)));
        room.receive(with(Stockroom.line(milk, 10), List.of("NEW"), LocalDate.now().plusDays(30)));
        var till = new PosDesk(owner).open(0);

        assertThat(owner.get("/api/pos/lots?till=" + till.till + "&number=sn-2").ok().body().get(0).get("itemId").asString()).isEqualTo(phone);
        assertThat(owner.get("/api/pos/lots?till=" + till.till + "&item=" + milk).ok().body()).hasSize(2);

        assertThat(sell(till, 200, PosDesk.line(phone, 1, 200)).is(422).body().toString()).contains("Enter the serial number of Phone");
        till.sequence = 0;
        assertThat(sell(till, 200, PosDesk.line(phone, 1, 200, "lots", List.of("SN-9"))).is(422).body().toString()).contains("not in stock here");
        till.sequence = 0;
        assertThat(sell(till, 5, PosDesk.line(milk, 1, 5, "lots", List.of("OLD"))).is(422).body().toString()).contains("past its date");
        till.sequence = 0;
        var sold = till.sell(210, PosDesk.line(phone, 1, 200, "lots", List.of("sn-2")), PosDesk.line(milk, 2, 5));
        assertThat(sold.get("lines").get(0).get("lots").get(0).asString()).isEqualTo("sn-2");
        // Nobody named the batch, so the till remembers what left.
        assertThat(sold.get("lines").get(1).get("lots").get(0).asString()).isEqualTo("NEW");
        assertThat(owner.get("/api/pos/lots?till=" + till.till + "&item=" + phone).ok().body().get(0).get("number").asString()).isEqualTo("SN-1");

        var wrong = till.back(sold, 0, 1);
        wrong.put("lots", List.of("SN-1"));
        var approval = till.approval();
        owner.post("/api/pos/sales", till.sale(-200, List.of(wrong), List.of(PosDesk.pay(till.cash, -200)), "approvalId", approval)).is(422);
        till.sequence--;
        wrong.put("lots", List.of("SN-2"));
        var back = till.send(till.sale(-200, List.of(wrong), List.of(PosDesk.pay(till.cash, -200)), "approvalId", approval)).ok().body().get("id").asString();
        assertThat(till.record("pos.sale", back).get("goods").asString()).isEqualTo("DONE");
        assertThat(owner.get("/api/pos/lots?till=" + till.till + "&item=" + phone).ok().body()).hasSize(2);

        // Without a connection the sale has happened, so it is kept and somebody looks at it.
        var late = till.send(till.sale(200, List.of(PosDesk.line(phone, 1, 200)), List.of(PosDesk.pay(till.cash, 200)), "offline", true)).ok().body().get("id").asString();
        assertThat(till.record("pos.sale", late).get("toCheck").asString()).contains("Enter the serial number of Phone");
        assertThat(till.receipt(late).get("lines").get(0).get("lots")).hasSize(1);
    }

    private static Answer sell(PosDesk till, Object total, Map<String, Object> line) { return till.send(till.sale(total, List.of(line), List.of(PosDesk.pay(till.cash, total)))); }

    private static Map<String, Object> with(Map<String, Object> line, List<String> lots, LocalDate expires) {
        var all = new java.util.HashMap<>(line);
        all.put("lots", lots);
        if (expires != null) all.put("expiresOn", expires);
        return all;
    }
}
