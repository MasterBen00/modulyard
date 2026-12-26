package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PosMenuTest extends IntegrationTest {

    @Test
    void guestsOrderFromTheirTableAndTheStaffDecide() {
        var owner = signUp("Menu");
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh")).ok();
        var p = new PosDesk(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Cup", "symbol", "cup", "decimals", 0));
        var tea = Fill.add(owner, "catalogue.item", Map.of("name", "Tea", "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "salesPrice", 3));
        var cake = Fill.add(owner, "catalogue.item", Map.of("name", "Cake", "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "salesPrice", 5));
        var free = Fill.add(owner, "catalogue.item", Map.of("name", "No price", "kind", "GOODS", "state", "ACTIVE", "unitId", unit));
        var secret = Fill.add(owner, "catalogue.item", Map.of("name", "Kitchen towel", "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "salesPrice", 2));
        Fill.add(owner, "pos.table", Map.of("name", "Table 1"));
        var two = Fill.add(owner, "pos.table", Map.of("name", "Table 2"));
        Fill.add(owner, "pos.menu_part", Map.of("name", "Drinks", "dishes", List.of(Map.of("itemId", tea, "contains", "Milk"), Map.of("itemId", cake, "soldOut", true), Map.of("itemId", free))));
        var cards = owner.get("/api/pos/menu-cards").ok().body();
        var one = "/api/open/menu/" + cards.get(0).get("key").asString();
        var other = "/api/open/menu/" + cards.get(1).get("key").asString();
        var guest = new Browser();
        guest.get(one).is(404);
        settings(owner, "READ");
        var menu = guest.get(one).ok().body();
        assertThat(menu.get("table").asString()).isEqualTo("Table 1");
        assertThat(menu.toString()).contains("Tea", "3.00", "Milk", "Cake").doesNotContain("No price", "towel");
        guest.post(one + "/asks", ask(tea, 1)).is(409);
        settings(owner, "ORDER");
        guest.post(one + "/asks", ask(cake, 1)).is(409);
        guest.post(one + "/asks", ask(secret, 1)).is(409);
        guest.post(one + "/asks", ask(tea, 0)).is(422);
        var asked = ask(tea, 2);
        guest.post(one + "/asks", asked).ok();
        guest.post(one + "/asks", asked).ok();
        var waiting = owner.get("/api/pos/asks").ok().body();
        assertThat(waiting).hasSize(1);
        assertThat(waiting.get(0).get("dishes").get(0).get("name").asString()).isEqualTo("Tea");
        var state = "/asks/" + asked.get("id");
        assertThat(guest.get(one + state).ok().body().get("state").asString()).isEqualTo("NEW");
        guest.get(other + state).is(404);
        guest.post("/api/pos/asks/" + asked.get("id"), Map.of("take", true)).is(401);
        owner.post("/api/pos/asks/" + asked.get("id"), Map.of("take", true)).ok();
        owner.post("/api/pos/asks/" + asked.get("id"), Map.of("take", false)).is(409);
        assertThat(guest.get(one + state).ok().body().get("state").asString()).isEqualTo("TAKEN");
        for (int i = 0; i < 5; i++) guest.post(one + "/asks", Map.of("id", UUID.randomUUID(), "kind", "HELP")).ok();
        guest.post(one + "/asks", Map.of("id", UUID.randomUUID(), "kind", "HELP")).is(409);
        guest.post(other + "/asks", Map.of("id", UUID.randomUUID(), "kind", "BILL")).ok();
        // A code that got into the wrong hands.
        owner.post("/api/records/pos.table/" + two + "/actions/new_code").ok();
        guest.get(other).is(404);
        guest.get("/api/open/menu/nonsense").is(404);
        assertThat(p.till).isNotBlank();
    }

    private static Map<String, Object> ask(String item, int quantity) { return Map.of("id", UUID.randomUUID(), "kind", "ORDER", "dishes", List.of(Map.of("item", item, "quantity", quantity, "note", "Hot"))); }
    private static void settings(Browser owner, String menu) { owner.put("/api/pos/settings", Map.of("taxIncluded", true, "maxDiscount", 10, "returnsByManagers", true, "menu", menu)).ok(); }
}
