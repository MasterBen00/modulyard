package com.modulyard;

import static com.modulyard.PosDesk.line;
import static com.modulyard.PosDesk.pay;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A shop opens its till for a year. People pay in cash and by card, get money off, bring things back, and at night the cash is never quite right. */
class PosYearTest extends IntegrationTest {

    private record Sold(JsonNode receipt, int quantity, BigDecimal each, BigDecimal cost) {}

    /** The server knows when a sale without connection was made, so its day is the day of the story. */
    private static Object[] at(java.time.LocalDate day, Object... more) { return java.util.stream.Stream.concat(java.util.stream.Stream.of("offline", true, "soldAt", day + "T12:00:00+06:00"), java.util.Arrays.stream(more)).toArray(); }
    private static BigDecimal taxInside(BigDecimal total) { return total.multiply(BigDecimal.valueOf(15)).divide(BigDecimal.valueOf(115), 2, RoundingMode.HALF_UP); }

    @Test
    void aShopKeepsItsTillForAYear() {
        var owner = signUp("A year at the till");
        try (var y = new BusinessYear(owner)) {
            y.everyDays(2).capital(50000);
            var stock = new Stockroom(owner);
            var item = stock.add("catalogue.item", Map.of("name", "Mug", "kind", "GOODS", "state", "ACTIVE", "unitId", stock.unit, "cost", 3, "salesPrice", "7.99"));
            var vat = y.books.tax("VAT 15%");
            var p = new PosDesk(owner);
            var goods = new BusinessYear.Goods();
            y.live(day -> {
                if (y.day(1)) {
                    int quantity = y.some(150, 250);
                    var cost = BusinessYear.money(y.some(280, 345) / 100.0);
                    stock.receive(Stockroom.line(item, quantity, "cost", cost));
                    goods.put(quantity, cost.multiply(BigDecimal.valueOf(quantity)));
                    y.move("STOCK", "STOCK_RECEIVED", cost.multiply(BigDecimal.valueOf(quantity)));
                }
                if (!y.weekday()) return;
                p.open(200);
                everything().sql("UPDATE pos.shift SET opened_at = ?::timestamptz WHERE id = ?::uuid").params(day + "T08:00:00+06:00", p.shift).update();
                var cash = new BigDecimal(200);
                var today = new ArrayList<Sold>();
                for (int i = y.some(1, 4); i > 0 && goods.lie > 10; i--) {
                    int quantity = y.some(1, 5), off = y.chance(20) ? 10 : 0;
                    var each = BusinessYear.money(y.some(650, 999) / 100.0);
                    var total = each.multiply(BigDecimal.valueOf(quantity * (100 - off))).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
                    var goodsLine = off == 0 ? line(item, quantity, each, "taxGroupId", vat, "taxPercent", 15) : line(item, quantity, each, "taxGroupId", vat, "taxPercent", 15, "discount", off);
                    boolean card = y.chance(40);
                    var id = p.send(p.sale(total, List.of(goodsLine), List.of(pay(card ? p.card : p.cash, total)), at(day))).ok().body().get("id").asString();
                    var cost = goods.take(quantity);
                    y.move("COST_OF_GOODS", "STOCK", cost);
                    y.move(card ? "Card payments on their way" : "Cash in till 1", "4000", total.subtract(taxInside(total)));
                    y.move(card ? "Card payments on their way" : "Cash in till 1", "TAX_OUT", taxInside(total));
                    if (!card) cash = cash.add(total);
                    if (off == 0) today.add(new Sold(p.receipt(id), quantity, each, cost));
                }
                if (!today.isEmpty() && y.chance(15)) {
                    // One piece comes back for cash, whatever it was paid with.
                    var sold = today.getFirst();
                    p.send(p.sale(sold.each.negate(), List.of(p.back(sold.receipt, 0, 1)), List.of(pay(p.cash, sold.each.negate())), at(day, "approvalId", p.approval()))).ok();
                    var cost = BusinessYear.share(sold.cost, 1, sold.quantity);
                    goods.put(1, cost);
                    y.move("STOCK", "COST_OF_GOODS", cost);
                    y.move("4000", "Cash in till 1", sold.each.subtract(taxInside(sold.each)));
                    y.move("TAX_OUT", "Cash in till 1", taxInside(sold.each));
                    cash = cash.subtract(sold.each);
                }
                assertThat(BusinessYear.money(p.sums().get("cash"))).isEqualByComparingTo(cash);
                int wrong = y.chance(25) ? y.some(-3, 2) : 0;
                p.close(cash.add(BigDecimal.valueOf(wrong))).ok();
                y.move("Cash in till 1", "Cash differences", wrong);
            }, day -> {
                assertThat(stock.value()).isEqualByComparingTo(goods.worth);
                assertThat(BusinessYear.money(stock.stock(item).get("level").get("onHand"))).isEqualByComparingTo(BigDecimal.valueOf(goods.lie));
            });
        }
    }
}
