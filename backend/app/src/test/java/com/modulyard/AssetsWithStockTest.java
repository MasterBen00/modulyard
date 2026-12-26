package com.modulyard;

import static com.modulyard.AssetsDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Parts of a work order come out of the stock when there is one. */
class AssetsWithStockTest extends IntegrationTest {

    @Test
    void partsLeaveTheStockWithTheirRealCostWhenTheWorkIsFinished() {
        var a = new AssetsDesk(signUp("Spare parts"));
        var s = new Stockroom(a.owner);
        var belt = s.item("Belt", 10);
        s.receive(Stockroom.line(belt, 2, "cost", 12), Stockroom.line(belt, 2, "cost", 12));
        var asset = a.asset("Conveyor");
        var order = a.add(ORDER, "title", "New belts", "assetId", asset, "kind", "OTHER", "warehouseId", s.main, "parts", List.of(Map.of("itemId", belt, "quantity", 5)));
        a.start(order).ok();
        // More than there is: nothing happens at all.
        assertThat(a.finish(order).status()).isIn(409, 422);
        assertThat(a.text(ORDER, order, "state")).isEqualTo("STARTED");
        a.edit(ORDER, order, "parts", List.of(Map.of("itemId", belt, "quantity", 3))).ok();
        a.finish(order).ok();
        assertThat(Books.number(a.get(ORDER, order).get("partsCost"))).isEqualByComparingTo("36");
        assertThat(Books.number(a.get(ORDER, order).get("totalCost"))).isEqualByComparingTo("36");
        assertThat(s.value()).isEqualByComparingTo("12");
        assertThat(a.owner.get("/api/assets/orders/" + order).ok().body().get("deliveryId").isNull()).isFalse();
        // We used them ourselves, so they are a repair and not goods we sold.
        var trial = a.books.report("trial_balance", "on=2099-12-31");
        assertThat(repairs(trial)).isEqualByComparingTo("36");
        a.books.check();
    }

    private static java.math.BigDecimal repairs(tools.jackson.databind.JsonNode trial) {
        for (var r : trial.get("rows")) if (r.get("values").get(0) != null && r.get("values").get(0).asString("").contains("epair")) return Books.number(r.get("values").get(1));
        return java.math.BigDecimal.ZERO;
    }
}
