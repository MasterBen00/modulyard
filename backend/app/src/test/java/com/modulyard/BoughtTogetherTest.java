package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class BoughtTogetherTest extends IntegrationTest {

    @Test
    void theStoreShowsWhatOthersTookToo() {
        var d = new WebsiteDesk(signUp("Together"), port, json);
        var unit = Fill.add(d.owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        String tea = item(d, unit, "Tea", 5), cup = item(d, unit, "Cup", 8), rope = item(d, unit, "Rope", 9);
        for (var item : new String[] {tea, cup, rope}) d.product(item);
        var till = new PosDesk(d.owner).open(0);
        for (int i = 0; i < 3; i++) till.sell(13, PosDesk.line(tea, 1, 5), PosDesk.line(cup, 1, 8));
        till.sell(14, PosDesk.line(tea, 1, 5), PosDesk.line(rope, 1, 9));
        assertThat(d.owner.get("/api/catalogue/items/" + tea + "/together").ok().body()).isEmpty();
        d.owner.daily();
        var others = d.owner.get("/api/catalogue/items/" + tea + "/together").ok().body();
        // Once is no habit.
        assertThat(others).hasSize(1);
        assertThat(others.get(0).get("id").asString()).isEqualTo(cup);
        assertThat(others.get(0).get("times").asInt()).isEqualTo(3);
        assertThat(others.get(0).get("of").asInt()).isEqualTo(4);
        assertThat(d.shopper().see("/product/tea").is(200).text()).contains("You may also like").contains("/product/cup").doesNotContain("/product/rope");
        assertThat(signUp("Others").get("/api/catalogue/items/" + tea + "/together").status()).isEqualTo(404);
    }

    private static String item(WebsiteDesk d, String unit, String name, int price) { return Fill.add(d.owner, "catalogue.item", Map.of("name", name, "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "salesPrice", price)); }
}
