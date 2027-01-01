package com.modulyard;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class PosShopRulesTest extends IntegrationTest {

    @Test
    void headOfficeGivesOneShopItsOwnPricesAndRules() {
        var owner = signUp("Two shops");
        new Books(owner);
        var p = new PosDesk(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var tea = Fill.add(owner, "catalogue.item", Map.of("name", "Tea", "kind", "SERVICE", "unitId", unit, "salesPrice", 10, "state", "ACTIVE"));
        Fill.add(owner, "catalogue.price_list", Map.of("name", "Everyone", "everyone", true, "rules", List.of(Map.of("itemId", tea, "price", 9))));
        owner.post("/api/records/catalogue.price_list", Map.of("name", "Nobody", "rules", List.of(Map.of("discount", 5)))).is(422);
        // A rule for all items, so only the order of the lists can make it win.
        var airport = Fill.add(owner, "catalogue.price_list", Map.of("name", "Airport", "chosenOnly", true, "rules", List.of(Map.of("discount", 5, "minQuantity", 1), Map.of("price", 12, "itemId", tea, "minQuantity", 3))));
        var rules = Fill.add(owner, "pos.shop_rules", Map.of("name", "Airport", "priceListId", airport, "maxDiscount", 0, "receiptNote", "Have a good flight",
                "buttons", List.of(Map.of("itemId", tea, "name", "Hot tea")), "methods", List.of(Map.of("methodId", p.card))));
        assertThat(price(owner, tea, null, 1)).isEqualTo(9);
        assertThat(price(owner, tea, p.till, 1)).as("a till without rules").isEqualTo(9);
        assertThat(breaks(owner, tea, p.till)).containsExactly("0=10", "1=9");
        var basket = owner.post("/api/pos/prices", Map.of("lines", List.of(Map.of("itemId", java.util.UUID.randomUUID(), "quantity", 1), Map.of("itemId", tea, "quantity", 1)))).ok().body();
        assertThat(basket.get(0).isNull()).as("an item that is gone has no price").isTrue();
        assertThat(basket.get(1).asDouble()).as("and does not spoil the others").isEqualTo(9);

        var till = owner.get("/api/records/pos.till/" + p.till).ok().body().get("record");
        assertThat(till.get("values").get("pricesAt").isNull()).isFalse();
        owner.put("/api/records/pos.till/" + p.till, Map.of("version", till.get("version").asInt(), "values", Map.of("rulesId", rules))).ok();
        assertThat(price(owner, tea, null, 1)).as("others keep their price").isEqualTo(9);
        assertThat(price(owner, tea, p.till, 1)).isEqualTo(9.5);
        assertThat(price(owner, tea, p.till, 3)).isEqualTo(12);
        assertThat(breaks(owner, tea, p.till)).containsExactly("0=10", "1=9.5", "3=12");
        var shop = p.start().get("tills").get(0).get("shop");
        assertThat(shop.get("buttons").get(0).get("name").asString()).isEqualTo("Hot tea");
        assertThat(shop.get("returnsByManagers").isNull()).isTrue();
        assertThat(shop.get("methods").get(0).asString()).isEqualTo(p.card);

        // The price of the shop is the usual price here, no discount goes without a manager, and cash gets a mark.
        p.open(0);
        var sold = p.sell(9.5, PosDesk.line(tea, 1, 9.5)).get("id").asString();
        assertThat(owner.get("/api/records/pos.sale/" + sold).ok().body().toString()).contains("This shop does not take Cash").doesNotContain("its price is");
        assertThat(owner.post("/api/pos/sales", p.sale(9, List.of(PosDesk.line(tea, 1, 9.5, "discount", 5.2632)), List.of(PosDesk.pay(p.card, 9)))).status()).isGreaterThanOrEqualTo(400);

        assertThat(owner.post("/api/records/pos.shop_rules/" + rules + "/archive").status()).isEqualTo(409);
    }

    @Test
    void aListForEveryoneIsNoShopList() {
        var owner = signUp("One shop");
        new Books(owner);
        new PosDesk(owner);
        var list = Fill.add(owner, "catalogue.price_list", Map.of("name", "Everyone", "everyone", true, "rules", List.of(Map.of("discount", 5))));
        assertThat(owner.post("/api/records/pos.shop_rules", Map.of("name", "Airport", "priceListId", list)).status()).isEqualTo(422);
    }

    @Test
    void reviewedAssortmentsPublishTogetherAndOfflineSalesKeepTheirOriginalItems() {
        var owner = signUp("Assortment publishing");
        new Books(owner);
        var p = new PosDesk(owner);
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var tea = Fill.add(owner, "catalogue.item", Map.of("name", "Tea", "kind", "SERVICE", "unitId", unit, "salesPrice", 10, "state", "ACTIVE"));
        var coffee = Fill.add(owner, "catalogue.item", Map.of("name", "Coffee", "kind", "SERVICE", "unitId", unit, "salesPrice", 10, "state", "ACTIVE"));
        var east = Fill.add(owner, "pos.shop_rules", Map.of("name", "East"));
        var west = Fill.add(owner, "pos.shop_rules", Map.of("name", "West"));
        var till = owner.get("/api/records/pos.till/" + p.till).ok().body().get("record");
        owner.put("/api/records/pos.till/" + p.till, Map.of("version", till.get("version").asInt(), "values", Map.of("rulesId", east))).ok();
        var secondTill = Fill.add(owner, "pos.till", Map.of("name", "West till", "code", "WEST", "rulesId", west,
                "accountId", till.get("values").get("accountId").asString()));
        var first = assortment(owner, "Summer", List.of(east, west), tea);
        var older = assortment(owner, "Early draft", List.of(east), tea);
        var next = assortment(owner, "Autumn", List.of(east), coffee);
        owner.post("/api/roles", Map.of("name", "Assortment buyer", "permissions",
                Map.of("pos.assortment.view", "ALL", "pos.assortment.create", "ALL", "pos.assortment.edit", "ALL"))).ok();
        var buyer = addMember(owner, "Assortment buyer");
        buyer.post(first + "/actions/review").is(403);
        buyer.post(first + "/actions/publish").is(403);
        owner.post(first + "/actions/publish").is(409);
        owner.post(first + "/actions/review").ok();
        assertThat(assortmentItems(owner, p.till)).contains(tea, coffee);
        owner.post(first + "/actions/publish").ok();
        assertThat(assortmentItems(owner, p.till)).containsExactly(tea);
        assertThat(assortmentItems(owner, secondTill)).containsExactly(tea);
        assertThat(owner.get("/api/pos/items").ok().body().get("items").valueStream().map(i -> i.get("id").asString())).contains(tea, coffee);
        owner.post(older + "/actions/review").ok();
        owner.post(next + "/actions/review").ok();
        owner.post(next + "/actions/publish").ok();
        owner.post(older + "/actions/publish").is(409);
        assertThat(assortmentItems(owner, p.till)).containsExactly(coffee);
        assertThat(assortmentItems(owner, secondTill)).containsExactly(tea);
        p.open(0);
        var fromOldSnapshot = p.sale(10, List.of(PosDesk.line(tea, 1, 10)), List.of(PosDesk.pay(p.cash, 10)),
                "assortmentId", first.substring(first.lastIndexOf('/') + 1));
        p.send(fromOldSnapshot).is(409);
        fromOldSnapshot.put("offline", true);
        var saved = p.send(fromOldSnapshot).ok().body().get("id").asString();
        assertThat(p.record(PosDesk.SALE, saved).get("toCheck").asString()).contains("current assortment");
        assertThat(p.sell(10, PosDesk.line(coffee, 1, 10)).get("total").asDouble()).isEqualTo(10);
    }

    private String assortment(Browser owner, String name, List<String> shops, String item) {
        return "/api/records/pos.assortment/" + Fill.add(owner, "pos.assortment", Map.of("name", name,
                "shops", shops.stream().map(shop -> Map.of("rulesId", shop)).toList(), "items", List.of(Map.of("itemId", item))));
    }

    private static List<String> assortmentItems(Browser owner, String till) {
        return owner.get("/api/pos/items?till=" + till).ok().body().get("items").valueStream().map(i -> i.get("id").asString()).toList();
    }

    private static double price(Browser owner, String item, String till, int quantity) {
        var ask = new java.util.HashMap<String, Object>(Map.of("lines", List.of(Map.of("itemId", item, "quantity", quantity))));
        ask.put("tillId", till);
        return owner.post("/api/pos/prices", ask).ok().body().get(0).asDouble();
    }

    /** What the till keeps for when it has no connection. */
    private static List<String> breaks(Browser owner, String item, String till) {
        return owner.get("/api/pos/items?till=" + till).ok().body().get("items").valueStream().filter(i -> i.get("id").asString().equals(item)).flatMap(i -> i.get("prices").valueStream())
                .map(b -> plain(b.get("from")) + "=" + plain(b.get("price"))).toList();
    }

    private static String plain(JsonNode n) { return new java.math.BigDecimal(n.asString()).stripTrailingZeros().toPlainString(); }
}
