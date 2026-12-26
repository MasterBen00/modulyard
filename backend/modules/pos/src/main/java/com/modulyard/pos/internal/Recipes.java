package com.modulyard.pos.internal;

import static com.modulyard.platform.reports.Report.*;
import static com.modulyard.pos.Pos.RECIPE;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What goes into something that is made when it is sold, such as a coffee. */
@Configuration
class Recipes {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** @param quantity in the own unit of the item, as fine as that unit is counted */
    record Part(UUID item, BigDecimal quantity) {}

    private final DSLContext db;
    private final ItemLookup items;
    private final Company.Current companies;

    Recipes(DSLContext db, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.items = items;
        this.companies = companies;
    }

    @Bean
    RecordType posRecipe() {
        return RecordType.forSetUp(RECIPE, "Recipe", "Recipes", "pos.recipe", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("itemId", "What you sell", Catalogue.ITEM).asRequired().hiddenInList(),
                Field.of("makes", "This recipe makes so many", Kind.DECIMAL).asRequired().startingWith("1"),
                Field.lines("parts", "Ingredients", "pos.recipe_part", Field.link("itemId", "Ingredient", Catalogue.ITEM).choosingFrom("kind=GOODS").asRequired(), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(),
                        Field.link("unitId", "Unit, empty for its own", Catalogue.UNIT), Field.of("waste", "Lost while making, %", Kind.DECIMAL)), Field.of("note", "How it is made", Kind.LONG_TEXT).hiddenInList()).beforeSave(this::check);
    }

    private void check(Draft d) {
        if (d.number("makes") != null && d.number("makes").signum() <= 0) d.problem("makes", "Enter more than 0.");
        if (d.lines("parts").isEmpty()) d.problem("parts", "Add at least one ingredient.");
        if (d.link("itemId") == null) return;
        var sold = items.get(d.link("itemId"));
        d.set("name", sold.name());
        if (sold.stocked()) d.problem("itemId", "This is counted in stock itself. Choose something that is made when it is sold, with the kind Service.");
        if (sold.kind().equals("BUNDLE")) d.problem("itemId", "A bundle leaves as what is in it, so it needs no recipe.");
        if (db.fetchOne("SELECT 1 FROM pos.recipe WHERE item_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", sold.id(), d.isNew() ? null : d.before().id()) != null) d.problem("itemId", "There is a recipe for this already.");
        var seen = new HashSet<UUID>();
        for (int i = 0; i < d.lines("parts").size(); i++) {
            var line = d.lines("parts").get(i);
            var at = "parts." + i + ".";
            if (!(line.get("itemId") instanceof UUID id) || !(line.get("quantity") instanceof BigDecimal quantity)) continue;
            var waste = line.get("waste") instanceof BigDecimal w ? w : BigDecimal.ZERO;
            if (quantity.signum() <= 0) d.problem(at + "quantity", "Enter more than 0.");
            if (waste.signum() < 0 || waste.compareTo(BigDecimal.valueOf(500)) > 0) d.problem(at + "waste", "Enter a number from 0 to 500.");
            if (!seen.add(id)) d.problem(at + "itemId", "This is in the list already.");
            var item = items.get(id);
            if (!item.stocked()) d.problem(at + "itemId", "Choose something that is counted in stock.");
            if (d.number("makes") == null || !d.problems().isEmpty()) continue;
            // For one portion the stock must be able to show it, or the count drifts away.
            var one = each(item, (UUID) line.get("unitId"), quantity, waste, d.number("makes"));
            var shown = one.setScale(digits(item), RoundingMode.HALF_UP);
            if (shown.subtract(one).abs().multiply(BigDecimal.TEN).compareTo(one) > 0) d.problem(at + "quantity", "One portion is less than this item can be counted in. Count it in a smaller unit, such as grams, or give its unit more digits.");
        }
    }

    private int digits(ItemLookup.Info item) { return db.fetchSingle("SELECT coalesce(decimals, 0) FROM catalogue.unit WHERE id = ?::uuid", item.unit()).get(0, Integer.class); }

    private BigDecimal each(ItemLookup.Info item, UUID unit, BigDecimal quantity, BigDecimal waste, BigDecimal makes) {
        return quantity.multiply(items.pack(item, unit).quantity()).multiply(HUNDRED.add(waste)).divide(HUNDRED.multiply(makes), 12, RoundingMode.HALF_UP);
    }

    /** The ingredients of so many portions. Empty without a recipe. */
    List<Part> of(UUID sold, BigDecimal portions) {
        var parts = new ArrayList<Part>();
        for (var r : db.fetch("SELECT p.item_id, p.unit_id, p.quantity, coalesce(p.waste, 0), r.makes FROM pos.recipe r JOIN pos.recipe_part p ON p.parent_id = r.id WHERE r.item_id = ?::uuid AND r.archived_at IS NULL ORDER BY p.position", sold)) {
            var item = items.get(r.get(0, UUID.class));
            if (!item.stocked()) continue;
            int digits = digits(item);
            var quantity = each(item, r.get(1, UUID.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class)).multiply(portions).setScale(digits, RoundingMode.HALF_UP);
            parts.add(new Part(item.id(), quantity.max(BigDecimal.ONE.movePointLeft(digits))));
        }
        return parts;
    }

    @Bean
    Report recipeCosts() {
        return new Report("pos.recipes", "What dishes cost", "The ingredients of one portion at their cost now, next to the usual price. An ingredient without a cost counts as nothing.", PosTypes.MARGIN, List.of(), a -> {
            int decimals = Company.decimals(companies.get().currencyCode());
            var sheet = sheet(text("Dish"), money("Price"), money("Ingredients"), number("Ingredients, % of the price"), number("Ingredients without a cost"));
            for (var r : db.fetch("SELECT id, item_id FROM pos.recipe WHERE archived_at IS NULL ORDER BY name, id LIMIT 2000")) {
                var sold = items.get(r.get(1, UUID.class));
                var cost = BigDecimal.ZERO;
                int without = 0;
                for (var p : db.fetch("SELECT p.item_id, p.unit_id, p.quantity, coalesce(p.waste, 0), r.makes FROM pos.recipe r JOIN pos.recipe_part p ON p.parent_id = r.id WHERE r.id = ?::uuid", r.get(0))) {
                    var item = items.get(p.get(0, UUID.class));
                    if (item.cost() == null) without++;
                    else cost = cost.add(each(item, p.get(1, UUID.class), p.get(2, BigDecimal.class), p.get(3, BigDecimal.class), p.get(4, BigDecimal.class)).multiply(item.cost()));
                }
                var price = sold.salesPrice();
                sheet.row(0, "/r/" + RECIPE + "/" + r.get(0), sold.name(), price, cost.setScale(decimals, RoundingMode.HALF_UP), price == null || price.signum() == 0 ? null : cost.multiply(HUNDRED).divide(price, 1, RoundingMode.HALF_UP), without);
            }
            return sheet.done();
        });
    }
}
