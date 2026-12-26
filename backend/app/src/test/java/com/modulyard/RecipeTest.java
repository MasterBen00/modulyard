package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Batches that fit the kettle, a best-before day, and a label worked out from the recipe. */
class RecipeTest extends IntegrationTest {

    private static final String FACTS = "manufacturing.ingredient";

    @Test
    void aLabelFromTheRecipe() {
        var owner = signUp("Bakery");
        var w = new Workshop(owner);
        String flour = w.item("Wheat 550", 1), water = w.item("Tap water", 1), bag = w.item("Paper bag", 1), bread = w.item("Bread", 4), toast = w.item("Toast box", 9);
        var list = w.list(bread, List.of(Stockroom.line(water, 4), Stockroom.line(flour, 6), Stockroom.line(bag, 10)), List.of());
        owner.post("/api/records/" + Workshop.LIST + "/" + list + "/actions/stop").ok();
        list = owner.post("/api/manufacturing/lists/" + list + "/version").ok().body().get("id").asString();
        var version = w.get(Workshop.LIST, list).get("version").asInt();
        owner.put("/api/records/" + Workshop.LIST + "/" + list, Map.of("version", version, "values", Map.of("makes", 10, "batchLeast", 5, "batchMost", 4))).is(422);
        owner.put("/api/records/" + Workshop.LIST + "/" + list, Map.of("version", version, "values", Map.of("makes", 10, "batchLeast", 5, "batchMost", 20, "keepsDays", 3))).ok();
        w.act(Workshop.LIST, list, "use").ok();
        var url = "/api/manufacturing/lists/" + list + "/label";
        assertThat(owner.get(url).ok().body().get("missing").size()).isEqualTo(3);

        owner.post("/api/records/" + FACTS, Map.of("itemId", flour, "label", "Wheat flour", "grams", 1000, "carbohydrate", 5, "sugars", 9)).is(422);
        w.add(FACTS, Map.of("itemId", flour, "label", "Wheat flour", "grams", 1000, "allergens", List.of("Gluten"), "fat", 1, "carbohydrate", 70, "sugars", 1, "protein", 10));
        w.add(FACTS, Map.of("itemId", water, "label", "Water", "grams", 1000, "salt", 0));
        w.add(FACTS, Map.of("itemId", bag, "label", "Bag", "grams", 5, "packaging", true));
        assertThat(owner.get(url).ok().body().get("nutrition").isNull()).isTrue();
        w.add(FACTS, Map.of("itemId", bread, "label", "Bread", "grams", 900));
        var label = owner.get(url).ok().body();
        assertThat(label.get("parts").get(0).get("label").asString()).isEqualTo("Wheat flour");
        assertThat(label.get("parts").get(0).get("share").asDouble()).isEqualTo(60);
        assertThat(label.get("allergens").get(0).asString()).isEqualTo("Gluten");
        // 4,200 g of carbohydrate in 9,000 g of bread, 17 kJ each, and so on.
        assertThat(label.get("nutrition").get("carbohydrate").asDouble()).isEqualTo(46.7);
        assertThat(label.get("nutrition").get("kj").asInt()).isEqualTo(931);
        assertThat(label.get("nutrition").get("kcal").asInt()).isEqualTo(219);

        // A box with bread in it says what is in the bread.
        var box = w.list(toast, List.of(Stockroom.line(bread, 1), Stockroom.line(water, 1)), List.of());
        var parts = owner.get("/api/manufacturing/lists/" + box + "/label").ok().body().get("parts");
        assertThat(parts.size()).isEqualTo(2);
        assertThat(parts.get(0).get("label").asString()).isEqualTo("Water");
        assertThat(parts.get(1).get("share").asDouble()).isEqualTo(30);

        // The oven holds 20 and is not started for less than 5.
        for (int wrong : List.of(4, 21)) owner.post("/api/records/" + Workshop.ORDER, Map.of("itemId", bread, "quantity", wrong, "warehouseId", w.main)).is(422);
        var made = owner.post("/api/manufacturing/to-make", Map.of("rows", List.of(Map.of("item", bread, "warehouse", w.main, "quantity", 41), Map.of("item", bread, "warehouse", w.main, "quantity", 2)))).ok().body();
        assertThat(made.size()).isEqualTo(4);
        assertThat(w.get(Workshop.ORDER, made.get(0).asString()).get("values").get("quantity").asDouble()).isEqualTo(14);
        assertThat(w.get(Workshop.ORDER, made.get(3).asString()).get("values").get("quantity").asDouble()).isEqualTo(5);

        w.rule(bread, "BATCH");
        w.receive(Stockroom.line(flour, 50, "cost", 1), Stockroom.line(water, 50, "cost", 1), Stockroom.line(bag, 50, "cost", 1));
        var order = w.order(bread, 10);
        w.report(order, 0, 10, 0, "B-1").ok();
        assertThat(w.find("inventory.lot", "itemId", bread).toString()).contains(LocalDate.now(java.time.ZoneId.of("Asia/Dhaka")).plusDays(3).toString());
    }
}
