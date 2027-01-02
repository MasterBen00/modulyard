package com.modulyard;

import static com.modulyard.SalesDesk.INVOICE;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A wholesaler lives through a year: goods come in at changing prices, go out in parts, come back, get lost, and are paid late or not at all. */
class SalesYearTest extends IntegrationTest {

    private static final class Sale {
        String order, invoice;
        int quantity;
        BigDecimal price, cost, open;
        int age;
    }

    @Test
    void aWholesalerBuysSellsTakesBackAndCounts() {
        var owner = signUp("A year of trade");
        try (var y = new BusinessYear(owner)) {
            var stock = new Stockroom(owner);
            var s = new SalesGoodsDesk(owner);
            var p = new PurchasingDesk(owner);
            owner.put("/api/purchasing/settings", Map.of("over", 0, "under", 0, "price", 20)).ok();
            var item = stock.item("Chair", 40);
            String bank = y.books.account("1020"), vat = y.books.tax("VAT 15%");
            var goods = new BusinessYear.Goods();
            var sales = new ArrayList<Sale>();
            var bills = new ArrayDeque<String>();
            y.capital(100000);
            y.live(day -> {
                if (y.day(2) || y.day(16)) {
                    // Goods come, sometimes fewer than ordered, and sometimes the bill has another price.
                    int ordered = y.some(40, 90), cost = y.some(35, 48), came = y.chance(25) ? ordered - y.some(1, 9) : ordered;
                    var order = p.order(Stockroom.line(item, ordered, "price", cost, "taxGroupId", vat));
                    var receipt = stock.find("inventory.receipt", "state", "WAITING").get(0).get("id").asString();
                    p.edit("inventory.receipt", receipt, Map.of("closeRest", true), Map.of(0, Map.of("received", came))).ok();
                    p.act("inventory.receipt", receipt, "receive").ok();
                    goods.put(came, BusinessYear.money(came * cost));
                    y.move("1300", "2210", came * cost);
                    p.act(PurchasingDesk.ORDER, order, "bill").ok();
                    var bill = p.bill();
                    int billed = y.chance(30) ? cost + 2 : cost;
                    p.edit(PurchasingDesk.BILL, bill, Map.of("reference", "S-" + day), Map.of(0, Map.of("price", billed))).ok();
                    p.act(PurchasingDesk.BILL, bill, "post").ok();
                    y.move("2210", "2000", came * cost);
                    y.move("5020", "2000", came * (billed - cost));
                    y.move("1210", "2000", BusinessYear.money(came * billed * 0.15));
                    bills.add(bill);
                }
                if (y.day(25)) while (!bills.isEmpty()) {
                    var bill = bills.poll();
                    var total = BusinessYear.money(p.get(PurchasingDesk.BILL, bill).get("values").get("total"));
                    y.books.post("accounting.supplier_payment", Map.of("contactId", p.supplier, "accountId", bank, "amount", total, "lines", List.of(Map.of("documentId", bill, "amount", total))));
                    y.move("2000", "1020", total);
                }
                if (y.weekday() && y.chance(35) && goods.lie > 12) {
                    var sale = new Sale();
                    sale.quantity = y.some(1, 12);
                    sale.price = BusinessYear.money(y.some(5500, 7999) / 100.0);
                    // Who owes for too long gets nothing more, until somebody says so.
                    sale.order = s.order(Map.of(), Stockroom.line(item, sale.quantity, "price", sale.price, "taxGroupId", vat));
                    if (s.text(SalesDesk.ORDER, sale.order, "state").equals("HELD")) s.act(SalesDesk.ORDER, sale.order, "release").ok();
                    s.deliver(sale.quantity);
                    sale.cost = goods.take(sale.quantity);
                    y.move("5010", "1300", sale.cost);
                    sale.invoice = s.bill(sale.order);
                    var net = sale.price.multiply(BigDecimal.valueOf(sale.quantity));
                    var tax = BusinessYear.money(net.multiply(new BigDecimal("0.15")));
                    y.move("1100", "4000", net);
                    y.move("1100", "2100", tax);
                    sale.open = net.add(tax);
                    assertThat(s.number(INVOICE, sale.invoice, "total")).isEqualByComparingTo(sale.open);
                    sales.add(sale);
                }
                for (var sale : List.copyOf(sales)) {
                    sale.age++;
                    if (sale.age == 5 && sale.quantity > 2 && y.chance(20)) {
                        // Some comes back before it was paid.
                        int back = y.some(1, sale.quantity - 1);
                        s.giveBack(sale.order, back, Map.of("outcome", "CREDIT"), "GOOD");
                        var cost = BusinessYear.share(sale.cost, back, sale.quantity);
                        goods.put(back, cost);
                        y.move("1300", "5010", cost);
                        var net = sale.price.multiply(BigDecimal.valueOf(back));
                        var tax = BusinessYear.money(net.multiply(new BigDecimal("0.15")));
                        y.move("4000", "1100", net);
                        y.move("2100", "1100", tax);
                        sale.open = sale.open.subtract(net).subtract(tax);
                    }
                    if (sale.age > 10 && y.chance(8)) {
                        var part = y.chance(25) ? BusinessYear.money(sale.open.divide(BigDecimal.TWO, 2, RoundingMode.DOWN)) : sale.open;
                        s.pay(bank, sale.invoice, part);
                        y.move("1020", "1100", part);
                        sale.open = sale.open.subtract(part);
                        if (sale.open.signum() == 0) sales.remove(sale);
                    }
                }
            }, day -> {
                // What lies there is counted on the last evening. Something is always missing, or found again.
                if (day.getMonthValue() % 3 == 0) {
                    int counted = goods.lie + y.some(-3, 1);
                    var count = stock.run(Stockroom.COUNT, Map.of("warehouseId", stock.main), "start");
                    s.edit(Stockroom.COUNT, count, Map.of(), Map.of(0, Map.of("counted", counted))).ok();
                    stock.act(Stockroom.COUNT, count, "finish").ok();
                    stock.act(Stockroom.COUNT, count, "approve").ok();
                    if (counted < goods.lie) y.move("5900", "1300", goods.take(goods.lie - counted));
                    if (counted > goods.lie) {
                        var found = BusinessYear.share(goods.worth, counted - goods.lie, goods.lie);
                        goods.put(counted - goods.lie, found);
                        y.move("1300", "5900", found);
                    }
                }
                assertThat(new BigDecimal(stock.stock(item).get("level").get("onHand").asString())).isEqualByComparingTo(BigDecimal.valueOf(goods.lie));
                assertThat(stock.value()).isEqualByComparingTo(goods.worth);
            });
        }
    }
}
