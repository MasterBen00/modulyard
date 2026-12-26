package com.modulyard;

import static com.modulyard.PosDesk.line;
import static com.modulyard.PosDesk.pay;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Offer codes from Sales at the till. */
class PosOffersTest extends IntegrationTest {

    @Test
    void anOfferCodeFromSalesWorksAtTheTill() {
        var owner = signUp("Shared code");
        new Books(owner);
        var p = new PosDesk(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Reward piece", "symbol", "rp", "decimals", 0));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Lamp", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", 100));
        p.open(0);
        var today = LocalDate.now().toString();
        Fill.add(owner, "sales.offer", Map.of("name", "Summer", "kind", "PERCENT", "startsOn", today, "code", "summer15", "percent", 15, "leastTotal", 50));
        Fill.add(owner, "sales.offer", Map.of("name", "Only friends", "kind", "PERCENT", "startsOn", today, "code", "FRIENDS", "percent", 30, "customerTag", "friend"));
        p.send(p.sale(70, List.of(line(item, 1, 100, "discount", 30)), List.of(pay(p.cash, 70)), "coupon", "FRIENDS")).is(422);
        var sale = p.sale(85, List.of(line(item, 1, 100, "discount", 15)), List.of(pay(p.cash, 85)), "coupon", "SUMMER15");
        p.send(sale).ok();
        assertThat(everything().sql("SELECT shared_code FROM pos.sale WHERE company_id = ?::uuid AND shared_code IS NOT NULL").param(owner.companyId()).query(String.class).list()).containsExactly("SUMMER15");
        assertThat(p.start().toString()).contains("SUMMER15").doesNotContain("FRIENDS");
    }
}
