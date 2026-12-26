package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** One material list with rules makes a list for every size and colour. */
class VariantListTest extends IntegrationTest {

    private static final String ITEM = "catalogue.item";

    private static String goods(Workshop w, String name, List<Map<String, Object>> options) {
        var id = w.add(ITEM, Map.of("name", name, "kind", "GOODS", "unitId", w.unit, "state", "ACTIVE", "options", options));
        w.owner.post("/api/catalogue/items/" + id + "/variants").ok();
        return id;
    }

    private static Map<String, Object> option(String name, String... choices) { return Map.of("name", name, "choices", List.of(choices)); }

    private static String variant(Workshop w, String of, String name) {
        for (var v : w.find(ITEM, "variantOfId", of)) if (v.get("values").get("variant").asString().equals(name)) return v.get("id").asString();
        throw new AssertionError(name);
    }

    private static JsonNode listOf(Workshop w, String item) {
        for (var l : w.find(Workshop.LIST, "itemId", item)) if (l.get("values").get("state").asString().equals("ACTIVE")) return w.get(Workshop.LIST, l.get("id").asString()).get("values");
        return null;
    }

    @Test
    void eachVariantGetsItsOwnList() {
        var owner = signUp("Variants");
        var w = new Workshop(owner);
        var shirt = goods(w, "Shirt", List.of(option("Size", "S", "XL"), option("Colour", "Red", "Blue")));
        var cloth = goods(w, "Cloth", List.of(option("Colour", "Red", "Blue")));
        String button = w.item("Button", 1), label = w.item("Big label", 1);
        var cut = new HashMap<String, Object>(Workshop.step("Cut", w.saw, 0, 5));
        var dye = new HashMap<String, Object>(Workshop.step("Wash blue", w.saw, 0, 3));
        dye.put("onlyFor", List.of("Colour: blue"));
        var sew = Workshop.step("Sew", w.saw, 0, 9);
        var lines = List.of(Stockroom.line(cloth, 1, "sameVariant", true, "step", 1, "onlyFor", List.of("S")), Stockroom.line(cloth, 2, "sameVariant", true, "step", 1, "onlyFor", List.of("XL")),
                Stockroom.line(button, 6, "step", 3), Stockroom.line(label, 1, "step", 2, "onlyFor", List.of("XL", "Blue")));

        w.draft(shirt, List.of(Stockroom.line(button, 1, "onlyFor", List.of("Green"))), List.of()).is(422);
        w.draft(shirt, List.of(Stockroom.line(button, 1, "sameVariant", true)), List.of()).is(422);
        w.draft(button, List.of(Stockroom.line(label, 1, "onlyFor", List.of("S"))), List.of()).is(422);
        // A list that leaves nothing for a variant cannot be used.
        var bad = w.draft(shirt, List.of(Stockroom.line(button, 1, "onlyFor", List.of("S"))), List.of()).ok().body().get("id").asString();
        w.act(Workshop.LIST, bad, "use").is(409);
        owner.post("/api/records/" + Workshop.LIST + "/" + bad + "/archive").ok();

        var list = w.list(shirt, lines, List.of(cut, dye, sew));
        var small = listOf(w, variant(w, shirt, "S, Red"));
        assertThat(small.get("steps").size()).isEqualTo(2);
        assertThat(small.get("lines").size()).isEqualTo(2);
        assertThat(small.get("lines").get(0).get("itemId").asString()).isEqualTo(variant(w, cloth, "Red"));
        assertThat(small.get("lines").get(1).get("step").asInt()).isEqualTo(2);
        var big = listOf(w, variant(w, shirt, "XL, Blue"));
        assertThat(big.get("steps").size()).isEqualTo(3);
        assertThat(big.get("lines").size()).isEqualTo(3);
        assertThat(big.get("lines").get(0).get("quantity").asDouble()).isEqualTo(2);

        // Only a variant can be made, and the list serves variants that come later.
        owner.post("/api/records/" + Workshop.ORDER, Map.of("itemId", shirt, "quantity", 1, "warehouseId", w.main)).is(422);
        w.order(variant(w, shirt, "S, Red"), 1);
        w.act(Workshop.LIST, list, "variants").is(409);
        for (var id : List.of(shirt, cloth)) {
            var record = w.get(ITEM, id);
            var options = id.equals(shirt) ? List.of(option("Size", "S", "XL"), option("Colour", "Red", "Blue", "Black")) : List.of(option("Colour", "Red", "Blue", "Black"));
            owner.put("/api/records/" + ITEM + "/" + id, Map.of("version", record.get("version").asInt(), "values", Map.of("options", options))).ok();
            owner.post("/api/catalogue/items/" + id + "/variants").ok();
        }
        var black = variant(w, shirt, "S, Black");
        assertThat(listOf(w, black)).isNull();
        w.act(Workshop.LIST, list, "variants").ok();
        assertThat(listOf(w, black).get("lines").get(0).get("itemId").asString()).isEqualTo(variant(w, cloth, "Black"));

        // A new version replaces the lists it made, but not one that somebody wrote.
        w.act(Workshop.LIST, w.find(Workshop.LIST, "itemId", black).get(0).get("id").asString(), "stop").ok();
        w.list(black, List.of(Stockroom.line(button, 9)), List.of());
        var next = owner.post("/api/manufacturing/lists/" + list + "/version").ok().body().get("id").asString();
        w.act(Workshop.LIST, next, "use").ok();
        assertThat(listOf(w, black).get("lines").get(0).get("quantity").asDouble()).isEqualTo(9);
        assertThat(listOf(w, variant(w, shirt, "S, Red")).get("fromListId").asString()).isEqualTo(next);
        w.act(Workshop.LIST, next, "stop").ok();
        assertThat(listOf(w, variant(w, shirt, "S, Red"))).isNull();
        assertThat(listOf(w, black)).isNotNull();
    }
}
