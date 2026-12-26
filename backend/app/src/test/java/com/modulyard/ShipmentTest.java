package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Goods from abroad: papers, letter of credit, customs and what they cost in the end. */
class ShipmentTest extends IntegrationTest {

    static final String SHIPMENT = "purchasing.shipment", RECEIPT = "inventory.receipt";

    @Test
    void theCostsOfBringingItInReachTheGoods() {
        var owner = signUp("Importer");
        new Books(owner);
        var stock = new Stockroom(owner);
        var buying = new PurchasingDesk(owner);
        var item = stock.item("Lamp from abroad", 20);
        var order = buying.order(Map.of("itemId", item, "quantity", 10, "price", 20));
        var draft = buying.draft(Map.of("itemId", item, "quantity", 1, "price", 20));
        var today = LocalDate.now();
        owner.post("/api/records/" + SHIPMENT, Map.of("way", "SEA", "orders", List.of(Map.of("orderId", draft)))).is(422);
        owner.post("/api/records/" + SHIPMENT, Map.of("way", "SEA", "orders", List.of(Map.of("orderId", order)), "shipBy", today.toString())).is(422);
        var id = Fill.add(owner, SHIPMENT, Map.of("way", "SEA", "orders", List.of(Map.of("orderId", order)), "expectedOn", today.plusDays(30).toString(), "creditNumber", "LC-77", "creditAmount", 200, "creditCurrency", "usd",
                "shipBy", today.plusDays(5).toString(), "creditEndsOn", today.plusDays(40).toString(), "costs", List.of(Map.of("kind", "FREIGHT", "planned", 40), Map.of("kind", "DUTY", "planned", 10))));
        var values = buying.get(SHIPMENT, id).get("values");
        assertThat(values.get("papers").size()).isEqualTo(4);
        assertThat(values.get("creditCurrency").asString()).isEqualTo("USD");
        assertThat(values.get("papersDays").asInt()).isEqualTo(21);
        assertThat(values.get("total").asDouble()).isEqualTo(50);
        assertThat(values.get("share").asDouble()).isEqualTo(25);
        // The order and the waiting receipt follow the ship.
        assertThat(buying.text(PurchasingDesk.ORDER, order, "expectedOn")).isEqualTo(today.plusDays(30).toString());
        var receipt = buying.find(RECEIPT, "state", "WAITING").get(0);
        assertThat(receipt.get("values").get("date").asString()).isEqualTo(today.plusDays(30).toString());

        var view = owner.get("/api/purchasing/shipments/" + id).ok().body();
        assertThat(view.get("warnings").size()).isEqualTo(1);
        assertThat(view.get("warnings").get(0).get("text").asString()).isEqualTo("Ship not later than");
        buying.act(SHIPMENT, id, "arrive").is(409);
        buying.act(SHIPMENT, id, "ship").ok();
        buying.act(SHIPMENT, id, "arrive").ok();
        buying.act(SHIPMENT, id, "clear").is(409);
        var now = buying.get(SHIPMENT, id);
        owner.put("/api/records/" + SHIPMENT + "/" + id, Map.of("version", now.get("version").asInt(), "values", Map.of("declarationNumber", "C-1234", "costs", List.of(Map.of("kind", "FREIGHT", "planned", 40, "amount", 45), Map.of("kind", "DUTY", "planned", 10))))).ok();
        buying.act(SHIPMENT, id, "clear").ok();
        // Every cost has to be real, and the goods have to be here.
        buying.act(SHIPMENT, id, "costs").is(409);
        now = buying.get(SHIPMENT, id);
        owner.put("/api/records/" + SHIPMENT + "/" + id, Map.of("version", now.get("version").asInt(), "values", Map.of("costs", List.of(Map.of("kind", "FREIGHT", "amount", 45), Map.of("kind", "DUTY", "amount", 5))))).ok();
        buying.act(SHIPMENT, id, "costs").is(409);
        var came = buying.get(RECEIPT, receipt.get("id").asString());
        owner.put("/api/records/" + RECEIPT + "/" + receipt.get("id").asString(), Map.of("version", came.get("version").asInt(), "values", Map.of("date", today.toString()))).ok();
        buying.act(RECEIPT, receipt.get("id").asString(), "receive").ok();
        buying.act(SHIPMENT, id, "costs").ok();
        var extra = buying.text(SHIPMENT, id, "costDocumentId");
        assertThat(buying.get("inventory.landed_cost", extra).get("values").get("total").asDouble()).isEqualTo(50);
        buying.act("inventory.landed_cost", extra, "post").ok();
        buying.act(SHIPMENT, id, "costs").is(409);
        assertThat(owner.get("/api/reports/purchasing.shipments").ok().body().get("result").get("rows").size()).isEqualTo(2);
        buying.act(SHIPMENT, id, "finish").ok();
        owner.put("/api/records/" + SHIPMENT + "/" + id, Map.of("version", buying.get(SHIPMENT, id).get("version").asInt(), "values", Map.of("note", "Late"))).is(422);
    }
}
