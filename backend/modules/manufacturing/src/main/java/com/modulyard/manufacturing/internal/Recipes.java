package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.INGREDIENT;
import static com.modulyard.manufacturing.Manufacturing.LIST;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What a label says about a product, worked out from its recipe on all levels: ingredients by weight, allergens and nutrition for 100 g.
 * Ingredients go by weight at the time of use, energy by the factors of Annex XIV: Regulation (EU) No 1169/2011, Articles 18 and 31, Annexes XIV and XV, text of 1 April 2025.
 */
@Component
class Recipes {

    private static final List<String> PARTS = List.of("fat", "saturates", "carbohydrate", "sugars", "fibre", "protein", "salt", "alcohol");
    /** Kilojoules and kilocalories in one gram. */
    private static final Map<String, int[]> ENERGY = Map.of("fat", new int[] {37, 9}, "carbohydrate", new int[] {17, 4}, "protein", new int[] {17, 4}, "fibre", new int[] {8, 2}, "alcohol", new int[] {29, 7});
    /** Large enough that rounding a small amount to its unit does not matter. */
    private static final BigDecimal MANY = BigDecimal.valueOf(1000);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** @param share its part of everything that goes in, in percent */
    record Part(UUID item, String label, BigDecimal share, List<String> allergens) {}
    /** @param missing what nobody wrote facts for; @param weight whether the weight of the product itself is known; @param nutrition for 100 g, null when something is missing */
    record Label(List<Part> parts, List<String> allergens, List<String> hazards, List<String> missing, List<String> withoutNutrition, boolean weight, Map<String, BigDecimal> nutrition) {}

    private record Facts(String label, BigDecimal grams, boolean packaging, List<String> allergens, List<String> hazards, Map<String, BigDecimal> parts) {}

    private final DSLContext db;
    private final MaterialLists lists;
    private final Company.Current companies;

    Recipes(DSLContext db, MaterialLists lists, Company.Current companies) {
        this.db = db;
        this.lists = lists;
        this.companies = companies;
    }

    static void check(Draft d) {
        if (d.link("itemId") == null) return;
        d.set("name", d.text("label"));
        if (d.number("grams") != null && d.number("grams").signum() <= 0) d.problem("grams", "Enter a weight above zero.");
        for (var p : PARTS) if (d.number(p) != null && (d.number(p).signum() < 0 || d.number(p).compareTo(HUNDRED) > 0)) d.problem(p, "Use between 0 and 100.");
        more(d, "saturates", "fat");
        more(d, "sugars", "carbohydrate");
        var all = BigDecimal.ZERO;
        for (var p : List.of("fat", "carbohydrate", "fibre", "protein", "salt", "alcohol")) if (d.number(p) != null) all = all.add(d.number(p));
        if (all.compareTo(BigDecimal.valueOf(101)) > 0) d.problem("fat", "Together these are more than 100 g in 100 g.");
    }

    private static void more(Draft d, String part, String of) {
        if (d.number(part) != null && (d.number(of) == null || d.number(part).compareTo(d.number(of)) > 0)) d.problem(part, "This is a part of the field before it, so it cannot be more.");
    }

    Label label(UUID list, UUID product, BigDecimal makes) {
        var weights = new LinkedHashMap<UUID, BigDecimal>();
        var facts = new HashMap<UUID, Facts>();
        var missing = new LinkedHashSet<String>();
        collect(list, makes.multiply(MANY), BigDecimal.ONE, weights, facts, missing, 0);
        var all = weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        var parts = new ArrayList<Part>();
        var allergens = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        var hazards = new TreeSet<String>();
        var without = new LinkedHashSet<String>();
        var sums = new LinkedHashMap<String, BigDecimal>();
        weights.entrySet().stream().sorted(Map.Entry.<UUID, BigDecimal>comparingByValue(Comparator.reverseOrder())).forEach(w -> {
            var f = facts.get(w.getKey());
            parts.add(new Part(w.getKey(), f.label(), w.getValue().multiply(HUNDRED).divide(all, 2, RoundingMode.HALF_UP), f.allergens()));
            allergens.addAll(f.allergens());
            hazards.addAll(f.hazards());
            // Water and salt have no fat, but somebody has to have said so.
            if (f.parts().isEmpty()) without.add(f.label());
            for (var p : PARTS) sums.merge(p, f.parts().getOrDefault(p, BigDecimal.ZERO).multiply(w.getValue()).divide(HUNDRED, 10, RoundingMode.HALF_UP), BigDecimal::add);
        });
        var own = facts(product);
        Map<String, BigDecimal> nutrition = null;
        if (own != null && missing.isEmpty() && without.isEmpty() && !parts.isEmpty()) {
            // What cooks off is only water, so everything else is in the weight that comes out.
            var out = own.grams().multiply(makes).multiply(MANY);
            nutrition = new LinkedHashMap<>();
            BigDecimal kj = BigDecimal.ZERO, kcal = BigDecimal.ZERO;
            for (var p : PARTS) {
                var in = sums.get(p).multiply(HUNDRED).divide(out, 10, RoundingMode.HALF_UP);
                if (ENERGY.containsKey(p)) {
                    kj = kj.add(in.multiply(BigDecimal.valueOf(ENERGY.get(p)[0])));
                    kcal = kcal.add(in.multiply(BigDecimal.valueOf(ENERGY.get(p)[1])));
                }
                nutrition.put(p, in.setScale(p.equals("salt") ? 2 : 1, RoundingMode.HALF_UP));
            }
            nutrition.put("kj", kj.setScale(0, RoundingMode.HALF_UP));
            nutrition.put("kcal", kcal.setScale(0, RoundingMode.HALF_UP));
        }
        return new Label(parts, List.copyOf(allergens), List.copyOf(hazards), List.copyOf(missing), List.copyOf(without), own != null, nutrition);
    }

    /** What we make ourselves is looked into; everything else needs its facts written down. */
    private void collect(UUID list, BigDecimal quantity, BigDecimal part, Map<UUID, BigDecimal> weights, Map<UUID, Facts> facts, Set<String> missing, int depth) {
        if (depth > 20 || weights.size() > 500) throw Problem.conflict("This recipe is too deep to work out a label.");
        for (var need : lists.needs(list, quantity)) {
            var known = facts.containsKey(need.item()) ? facts.get(need.item()) : facts(need.item());
            if (known != null && known.packaging()) continue;
            var inner = lists.listFor(need.item(), companies.get().today());
            if (inner.isPresent()) {
                // A large amount again, because the inner recipe may count a pinch of salt in kilos.
                collect(inner.get(), need.quantity().multiply(MANY), part.divide(MANY), weights, facts, missing, depth + 1);
                continue;
            }
            if (known == null) {
                missing.add(db.fetchSingle("SELECT name FROM catalogue.item WHERE id = ?::uuid", need.item()).get(0, String.class));
                continue;
            }
            facts.put(need.item(), known);
            weights.merge(need.item(), need.quantity().multiply(known.grams()).multiply(part), BigDecimal::add);
        }
    }

    private Facts facts(UUID item) {
        var r = db.fetchOne("SELECT label, grams, packaging, coalesce(allergens, '{}'), coalesce(hazards, '{}'), fat, saturates, carbohydrate, sugars, fibre, protein, salt, alcohol FROM manufacturing.ingredient WHERE item_id = ?::uuid AND archived_at IS NULL", item);
        if (r == null) return null;
        var parts = new HashMap<String, BigDecimal>();
        for (int i = 0; i < PARTS.size(); i++) if (r.get(5 + i) != null) parts.put(PARTS.get(i), r.get(5 + i, BigDecimal.class));
        return new Facts(r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, Boolean.class), List.of(r.get(3, String[].class)), List.of(r.get(4, String[].class)), parts);
    }

    @Configuration
    static class Types {
        @Bean
        RecordType ingredientFacts() {
            return RecordType.forSetUp(INGREDIENT, "Ingredient facts", "Ingredient facts", "manufacturing.ingredient", "name", Field.text("name", "Name").asReadOnly().hiddenInList().searchable(), Field.link("itemId", "Item", Catalogue.ITEM).choosingFrom("kind=GOODS").asRequired(),
                    Field.text("label", "Name on the label").asRequired(), Field.of("grams", "Grams in one unit", Kind.DECIMAL).asRequired(), Field.of("packaging", "Packaging, not part of the product", Kind.YES_NO), Field.of("allergens", "Allergens", Kind.TAGS), Field.of("hazards", "Hazard codes", Kind.TAGS).hiddenInList(),
                    in("fat", "Fat"), in("saturates", "of which saturates"), in("carbohydrate", "Carbohydrate"), in("sugars", "of which sugars"), in("fibre", "Fibre"), in("protein", "Protein"), in("salt", "Salt"), in("alcohol", "Alcohol")).beforeSave(Recipes::check);
        }

        private static Field in(String name, String title) { return Field.of(name, title + ", g in 100 g", Kind.DECIMAL).hiddenInList(); }
    }

    @RestController
    @RequestMapping("/api/manufacturing/lists/{id}/label")
    static class Web {
        private final Recipes recipes;
        private final Records records;

        Web(Recipes recipes, Records records) {
            this.recipes = recipes;
            this.records = records;
        }

        @GetMapping
        @Transactional(readOnly = true)
        public Label label(@PathVariable UUID id) {
            var list = records.get(LIST, id);
            return recipes.label(id, list.link("itemId"), list.number("makes"));
        }
    }
}
