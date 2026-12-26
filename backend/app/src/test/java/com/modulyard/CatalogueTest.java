package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.mockito.Mockito;
import tools.jackson.databind.JsonNode;

class CatalogueTest extends IntegrationTest {

    @MockitoBean com.modulyard.catalogue.ItemUse use;

    private static String add(Browser owner, String type, Map<String, Object> values) {
        return owner.post("/api/records/" + type, values).ok().body().get("id").asString();
    }

    private static String item(Browser owner, String unit, String name, Map<String, Object> more) {
        var values = new HashMap<String, Object>(Map.of("name", name, "kind", "GOODS", "state", "ACTIVE", "unitId", unit));
        values.putAll(more);
        return add(owner, "catalogue.item", values);
    }

    private static JsonNode get(Browser owner, String id) {
        return owner.get("/api/records/catalogue.item/" + id).ok().body().get("record");
    }

    private static String price(Browser owner, Map<String, Object> ask) {
        var price = owner.post("/api/catalogue/price", ask).ok().body();
        assertThat(price.get("why")).isNotEmpty();
        return price.get("amount").asString();
    }

    @Test
    void oneBarcodeMeansOneItemAndPack() {
        var owner = signUp("Barcodes");
        var piece = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var dozen = add(owner, "catalogue.unit", Map.of("name", "Dozen", "symbol", "dz", "factor", 12, "baseUnitId", piece));
        var soap = item(owner, piece, "Soap", Map.of("barcode", "111", "code", "S-1", "packs", List.of(Map.of("unitId", dozen, "barcode", "222"))));
        assertThat(owner.get("/api/catalogue/barcode?code=222").ok().body().get("quantity").asString()).isEqualTo("12");
        var bad = owner.post("/api/records/catalogue.item", Map.of("name", "Copy", "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "barcode", "222", "code", "s-1")).is(422).body().get("fields");
        assertThat(bad.get("barcode").asString()).contains("Soap");
        assertThat(bad.has("code")).isTrue();
        owner.put("/api/records/catalogue.item/" + soap, Map.of("version", 1, "values", Map.of("barcode", "333"))).ok();
        owner.get("/api/catalogue/barcode?code=111").is(404);
        signUp("Other").get("/api/catalogue/barcode?code=333").is(404);
    }

    @Test
    void variantsAreCreatedOnceForEachCombination() {
        var owner = signUp("Variants");
        var piece = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var shirt = item(owner, piece, "Shirt", Map.of("code", "SH", "salesPrice", 500,
                "options", List.of(Map.of("name", "Colour", "choices", List.of("Red", "Blue")), Map.of("name", "Size", "choices", List.of("S", "M", "L")))));
        var path = "/api/catalogue/items/" + shirt + "/variants";
        assertThat(owner.post(path).ok().body().get("added").asInt()).isEqualTo(6);
        assertThat(owner.post(path).ok().body().get("added").asInt()).isZero();
        var red = owner.post("/api/records/catalogue.item/find", Map.of("search", "SH-RED-L")).ok().body().get("rows").get(0).get("values");
        assertThat(red.get("name").asString()).isEqualTo("Shirt, Red, L");
        assertThat(red.get("salesPrice").asString()).isEqualTo("500");
    }

    @Test
    void theMostPreciseCurrentPriceWinsAndExplainsItself() {
        var owner = signUp("Prices");
        var piece = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var carton = add(owner, "catalogue.unit", Map.of("name", "Carton", "symbol", "ct"));
        var food = add(owner, "catalogue.category", Map.of("name", "Food"));
        var snacks = add(owner, "catalogue.category", Map.of("name", "Snacks", "parentId", food));
        var chips = item(owner, piece, "Chips", Map.of("salesPrice", "33.33", "categoryId", snacks, "packs", List.of(Map.of("unitId", carton, "quantity", 10))));
        var vip = add(owner, "contacts.contact", Map.of("name", "Vip", "kind", "PERSON", "tags", List.of("vip")));
        var named = add(owner, "contacts.contact", Map.of("name", "Named", "kind", "PERSON", "tags", List.of("vip")));

        assertThat(price(owner, Map.of("item", chips))).isEqualTo("33.33");
        assertThat(price(owner, Map.of("item", chips, "unit", carton))).isEqualTo("333.30");
        add(owner, "catalogue.price_list", Map.of("name", "All", "everyone", true, "rules", List.of(Map.of("categoryId", food, "discount", 10), Map.of("itemId", chips, "minQuantity", 100, "price", 25))));
        add(owner, "catalogue.price_list", Map.of("name", "Vips", "customerTags", List.of("vip"), "rules", List.of(Map.of("discount", 20))));
        add(owner, "catalogue.price_list", Map.of("name", "One", "customers", List.of(Map.of("contactId", named)), "startsOn", "2026-01-01", "endsOn", "2026-01-31", "rules", List.of(Map.of("itemId", chips, "price", 20))));
        assertThat(price(owner, Map.of("item", chips))).isEqualTo("30.00");
        assertThat(price(owner, Map.of("item", chips, "quantity", 100))).isEqualTo("25");
        assertThat(price(owner, Map.of("item", chips, "quantity", 10, "unit", carton))).isEqualTo("250.00");
        assertThat(price(owner, Map.of("item", chips, "customer", vip))).isEqualTo("26.66");
        assertThat(price(owner, Map.of("item", chips, "customer", named, "date", "2026-01-31"))).isEqualTo("20");
        assertThat(price(owner, Map.of("item", chips, "customer", named, "date", "2026-02-01"))).isEqualTo("26.66");
        owner.post("/api/catalogue/price", Map.of("item", chips, "currency", "USD")).is(422);
    }

    @Test
    void manyPricesChangeTogetherOnlyIfNothingMovedSinceThePreview() {
        var owner = signUp("Price update");
        var piece = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var a = item(owner, piece, "A", Map.of("salesPrice", 101));
        item(owner, piece, "B", Map.of("salesPrice", 200));
        var preview = owner.post("/api/catalogue/price-update/preview", Map.of("percent", 10, "roundTo", 5)).ok().body().get("prices");
        assertThat(preview.valueStream().map(p -> p.get("to").asString())).containsExactly("110", "220");
        owner.put("/api/records/catalogue.item/" + a, Map.of("version", 1, "values", Map.of("name", "A2"))).ok();
        owner.post("/api/catalogue/price-update", Map.of("prices", preview)).is(409);
        assertThat(get(owner, a).get("values").get("salesPrice").asString()).isEqualTo("101");
        var again = owner.post("/api/catalogue/price-update/preview", Map.of("percent", 10, "roundTo", 5)).ok().body().get("prices");
        owner.post("/api/catalogue/price-update", Map.of("prices", again)).ok();
        assertThat(get(owner, a).get("values").get("salesPrice").asString()).isEqualTo("110");
    }

    @Test
    void costIsHiddenAndUsedUnitsStayAsTheyAre() {
        var owner = signUp("Careful catalogue");
        var piece = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var box = add(owner, "catalogue.unit", Map.of("name", "Box", "symbol", "bx"));
        var pen = item(owner, piece, "Pen", Map.of("cost", 7, "packs", List.of(Map.of("unitId", box, "quantity", 10))));
        owner.post("/api/roles", Map.of("name", "Seller", "permissions", Map.of("catalogue.item.view", "ALL"))).ok();
        var seller = addMember(owner, "Seller");
        assertThat(get(seller, pen).get("values").has("cost")).isFalse();
        seller.post("/api/records/catalogue.item/find", Map.of("filters", List.of(Map.of("field", "cost", "operator", "more", "value", 1)))).is(422);

        Mockito.when(use.used(java.util.UUID.fromString(pen))).thenReturn(true);
        var path = "/api/records/catalogue.item/" + pen;
        owner.put(path, Map.of("version", 1, "values", Map.of("packs", List.of(Map.of("unitId", box, "quantity", 12))))).is(422);
        owner.put(path, Map.of("version", 1, "values", Map.of("unitId", box, "packs", List.of()))).is(422);
        owner.put(path, Map.of("version", 1, "values", Map.of("name", "Blue pen"))).ok();
    }

    @Test
    void mistakesAreExplained() {
        var owner = signUp("Strict catalogue");
        var piece = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var a = add(owner, "catalogue.category", Map.of("name", "A"));
        var b = add(owner, "catalogue.category", Map.of("name", "B", "parentId", a));
        owner.put("/api/records/catalogue.category/" + a, Map.of("version", 1, "values", Map.of("parentId", b))).is(422);
        owner.post("/api/records/catalogue.item", Map.of("name", "Empty", "kind", "BUNDLE", "state", "ACTIVE", "unitId", piece)).is(422);
        owner.post("/api/records/catalogue.item", Map.of("name", "No unit", "kind", "GOODS", "state", "ACTIVE", "packs", List.of(Map.of("unitId", piece)))).is(422);
        owner.post("/api/records/catalogue.price_list", Map.of("name", "Nobody", "rules", List.of(Map.of("price", 1)))).is(422);
        owner.post("/api/records/catalogue.tax_group", Map.of("name", "Tax", "rates", List.of(Map.of("startsOn", "2026-01-01", "percent", -1)))).is(422);
    }

    @Test
    void anItemSaysWhatIsStillMissing() {
        var owner = signUp("Complete");
        var unit = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var item = add(owner, "catalogue.item", Map.of("name", "Drill", "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "code", "D1", "salesPrice", 10, "warrantyMonths", 24, "papers", List.of(Map.of("name", "CE", "validUntil", java.time.LocalDate.now().plusDays(10).toString()))));
        var score = owner.get("/api/catalogue/items/" + item + "/complete").ok().body();
        assertThat(score.get("percent").asInt()).isEqualTo(25);
        assertThat(score.get("missing").toString()).isEqualTo("[\"Category\",\"Description\",\"Tax\",\"Picture\",\"Barcode\",\"Cost\"]");
        assertThat(owner.get("/api/reports/catalogue.completeness").ok().body().get("result").get("rows").toString()).contains("Drill", "25");
        owner.post("/api/records/catalogue.item", Map.of("name", "Bad", "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "warrantyMonths", -1)).is(422);
        signUp("Other").get("/api/catalogue/items/" + item + "/complete").is(404);
    }

    @Test
    void pricesFollowTheCostAndKeepTheLeastMargin() {
        var owner = signUp("Margins");
        var piece = add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"));
        var food = add(owner, "catalogue.category", Map.of("name", "Food", "minMargin", 20));
        var snacks = add(owner, "catalogue.category", Map.of("name", "Snacks", "parentId", food));
        var chips = item(owner, piece, "Chips", Map.of("salesPrice", 20, "cost", 10, "categoryId", snacks));
        java.util.function.BiFunction<String, Map<String, Object>, java.util.UUID> list = (customer, more) -> {
            var values = new java.util.HashMap<String, Object>(Map.of("name", "List " + customer, "customers", List.of(Map.of("contactId", customer))));
            values.putAll(more);
            return java.util.UUID.fromString(add(owner, "catalogue.price_list", values));
        };
        String a = add(owner, "contacts.contact", Map.of("name", "A", "kind", "PERSON")), b = add(owner, "contacts.contact", Map.of("name", "B", "kind", "PERSON")), z = add(owner, "contacts.contact", Map.of("name", "Z", "kind", "PERSON"));
        list.apply(a, Map.of("roundTo", 0.5, "rules", List.of(Map.of("markup", 33))));
        assertThat(price(owner, Map.of("item", chips, "customer", a))).isEqualTo("13.50");
        // 10 is 80% of 12.50, so nothing below it.
        list.apply(b, Map.of("keepMargin", true, "rules", List.of(Map.of("discount", 50))));
        var answer = owner.post("/api/catalogue/price", Map.of("item", chips, "customer", b)).ok().body();
        assertThat(answer.get("amount").asString()).isEqualTo("12.50");
        assertThat(answer.get("why").toString()).contains("lowest price allowed");

        var boss = addMember(owner, "Manager");
        add(owner, "organisation.approval_rule", Map.of("name", "Low prices", "appliesTo", "catalogue.price_list", "approverId", boss.me().get("userId").asString()));
        var cheap = list.apply(z, Map.of("rules", List.of(Map.of("itemId", chips, "price", 11))));
        assertThat(price(owner, Map.of("item", chips, "customer", z))).as("not used before the yes").isEqualTo("20");
        assertThat(owner.get("/api/catalogue/price-lists/" + cheap + "/low").ok().body().get("count").asInt()).isEqualTo(1);
        addMember(owner, "Staff").get("/api/catalogue/price-lists/" + cheap + "/low").is(403);
        var waiting = boss.get("/api/my-approvals").ok().body();
        boss.post("/api/approvals/" + waiting.findValue("id").asString(), Map.of("approve", true)).ok();
        assertThat(price(owner, Map.of("item", chips, "customer", z))).isEqualTo("11");
    }
}
