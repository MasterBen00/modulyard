package com.modulyard;

import static com.modulyard.PharmacyDesk.FILL;
import static com.modulyard.PharmacyDesk.line;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A pharmacy for a year: pills are bought at changing prices, prescriptions are prepared, checked and given, and some patients pay later. */
class PharmacyYearTest extends IntegrationTest {

    private record Given(String fill, BigDecimal price) {}

    @Test
    void prescriptionsForAWholeYear() {
        var owner = signUp("A year of pills");
        try (var y = new BusinessYear(owner).everyDays(4)) {
            y.capital(5000);
            var p = new PharmacyDesk(owner);
            var pills = p.medicine("Warfarin 5", p.warfarin, "0.50");
            var item = p.text(PharmacyDesk.MEDICINE, pills, "itemId");
            var shelf = new BusinessYear.Goods();
            shelf.put(100, new BigDecimal(100));
            y.move("STOCK", "STOCK_RECEIVED", 100);
            var open = new ArrayList<Given>();
            int[] patient = {0};
            y.live(day -> {
                if (shelf.lie < 100) {
                    int quantity = y.some(300, 500);
                    var cost = BusinessYear.money(y.some(15, 30) / 100.0);
                    p.room.receive(Stockroom.line(item, quantity, "cost", cost));
                    shelf.put(quantity, cost.multiply(BigDecimal.valueOf(quantity)));
                    y.move("STOCK", "STOCK_RECEIVED", cost.multiply(BigDecimal.valueOf(quantity)));
                }
                if (y.chance(75)) {
                    int many = y.some(10, 90);
                    var fill = p.ready(p.rx(p.patient("Patient " + patient[0]++), line(pills, many, many, 1)));
                    y.move("COST_OF_GOODS", "STOCK", shelf.take(many));
                    var price = BusinessYear.money(many * 0.5);
                    boolean later = y.chance(25);
                    if (!later) y.pays(FILL, fill, price);
                    p.give(fill, "later", later).ok();
                    y.invoiced(FILL, fill, price);
                    if (later) open.add(new Given(fill, price));
                }
                for (var g : List.copyOf(open)) if (y.chance(25)) {
                    y.pays(FILL, g.fill, g.price);
                    open.remove(g);
                }
            }, day -> {
                assertThat(p.room.value()).isEqualByComparingTo(shelf.worth);
                assertThat(p.shelf(pills)).isEqualByComparingTo(new BigDecimal(shelf.lie));
            });
        }
    }
}
