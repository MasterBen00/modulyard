package com.modulyard.catalogue.internal;

import static com.modulyard.catalogue.Catalogue.ITEM;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.catalogue.Prices;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/catalogue")
class CatalogueController {

    private static final int MOST_VARIANTS = 200;
    private static final int MOST_PRICES = 500;
    /** Copied to each new variant. The rest, such as the barcode, belongs to one item only. */
    private static final List<String> SHARED = List.of("kind", "state", "categoryId", "brandId", "unitId", "salesPrice", "cost", "taxGroupId", "tags", "description");

    record Scanned(UUID itemId, String name, UUID unitId, BigDecimal quantity) {}
    record Made(int added, int existing) {}
    /** @param percent or amount, one of them; roundTo such as 0.50 or 10, or null */
    record Update(UUID categoryId, UUID brandId, BigDecimal percent, BigDecimal amount, BigDecimal roundTo) {}
    record NewPrice(UUID id, int version, String name, String code, BigDecimal from, BigDecimal to) {}
    record Preview(List<NewPrice> prices, long total) {}
    record Apply(List<NewPrice> prices) {}

    private final Records records;
    private final Prices prices;
    private final ItemLookup items;
    private final DSLContext db;

    CatalogueController(Records records, Prices prices, ItemLookup items, DSLContext db) {
        this.records = records;
        this.prices = prices;
        this.items = items;
        this.db = db;
    }

    @PostMapping("/price")
    Prices.Price price(@RequestBody Prices.Ask ask) {
        if (ask.quantity() != null && ask.quantity().signum() <= 0) throw Problem.invalid("Enter a quantity above zero.");
        records.get(ITEM, ask.item());
        if (ask.customer() != null) records.get("contacts.contact", ask.customer());
        return prices.find(ask);
    }

    @GetMapping("/barcode")
    Scanned scan(@RequestParam String code) {
        var pack = items.byBarcode(code.strip()).orElseThrow(Problem::notFound);
        return new Scanned(pack.item(), records.get(ITEM, pack.item()).text("name"), pack.unit(), pack.quantity());
    }

    /** Adds an item for each combination of choices that does not exist yet. */
    @PostMapping("/items/{id}/variants")
    @Transactional
    public Made variants(@PathVariable UUID id) {
        var item = records.lock(ITEM, id);
        Actor.current().require(ITEM + ".create");
        if (item.lines("options").isEmpty()) throw Problem.invalid("Add options such as size or colour first.");
        List<List<String>> combinations = List.of(List.of());
        for (var option : item.lines("options")) {
            var next = new ArrayList<List<String>>();
            for (var start : combinations) for (var choice : (String[]) option.get("choices")) {
                var longer = new ArrayList<>(start);
                longer.add(choice);
                next.add(longer);
            }
            combinations = next;
            if (combinations.size() > MOST_VARIANTS) throw Problem.invalid("This makes more than " + MOST_VARIANTS + " variants. Use fewer choices.");
        }
        var existing = db.fetch("SELECT variant FROM catalogue.item WHERE variant_of_id = ?::uuid", id).getValues(0, String.class);
        int added = 0;
        for (var choices : combinations) {
            var variant = String.join(", ", choices);
            if (existing.contains(variant)) continue;
            records.set(ITEM, records.create(ITEM, values(item, variant, choices)), Map.of("variantOfId", id, "variant", variant), "added as a variant");
            added++;
        }
        return new Made(added, combinations.size() - added);
    }

    private static Map<String, Object> values(Rec item, String variant, List<String> choices) {
        var values = new LinkedHashMap<String, Object>();
        for (var name : SHARED) values.put(name, item.get(name));
        values.put("name", item.text("name") + ", " + variant);
        if (item.get("code") != null) values.put("code", item.text("code") + "-" + String.join("-", choices).toUpperCase(java.util.Locale.ROOT).replace(' ', '-'));
        // A pack of a variant has its own barcode, so only the size is copied.
        values.put("packs", item.lines("packs").stream().map(p -> {
            var pack = new LinkedHashMap<String, Object>();
            for (var name : List.of("unitId", "quantity", "price")) pack.put(name, p.get(name));
            return pack;
        }).toList());
        return values;
    }

    @PostMapping("/price-update/preview")
    @Transactional(readOnly = true)
    public Preview preview(@RequestBody Update update) {
        if (Actor.current().require(ITEM + ".edit") != Scope.ALL) throw Problem.notAllowed("Changing many prices needs access to every item.");
        if ((update.percent() == null) == (update.amount() == null)) throw Problem.invalid("Enter a percentage or an amount.");
        if (update.percent() != null && update.percent().compareTo(BigDecimal.valueOf(-100)) < 0) throw Problem.invalidField("percent", "A price cannot fall by more than 100%.");
        if (update.roundTo() != null && update.roundTo().signum() <= 0) throw Problem.invalidField("roundTo", "This must be more than zero.");
        var rows = db.resultQuery("""
                WITH RECURSIVE down AS (SELECT id FROM catalogue.category WHERE id = ?::uuid UNION SELECT c.id FROM catalogue.category c JOIN down ON c.parent_id = down.id)
                SELECT id, version, name, code, sales_price, count(*) OVER () FROM catalogue.item
                 WHERE archived_at IS NULL AND sales_price IS NOT NULL AND (?::uuid IS NULL OR category_id IN (SELECT id FROM down)) AND (?::uuid IS NULL OR brand_id = ?::uuid)
                 ORDER BY name, id LIMIT ?
                """, update.categoryId(), update.categoryId(), update.brandId(), update.brandId(), MOST_PRICES);
        var total = new long[1];
        var found = rows.fetch(r -> {
            total[0] = r.get(5, Long.class);
            var from = r.get(4, BigDecimal.class);
            return new NewPrice(r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, String.class), r.get(3, String.class), from, next(from, update));
        });
        return new Preview(found, total[0]);
    }

    static BigDecimal next(BigDecimal from, Update update) {
        var to = update.percent() != null ? from.add(from.multiply(update.percent()).movePointLeft(2)) : from.add(update.amount());
        to = update.roundTo() == null ? to.setScale(2, RoundingMode.HALF_UP) : to.divide(update.roundTo(), 0, RoundingMode.HALF_UP).multiply(update.roundTo());
        return to.max(BigDecimal.ZERO);
    }

    /** Saves exactly what was previewed. If any item changed since, nothing is saved. */
    @PostMapping("/price-update")
    @Transactional
    public void apply(@RequestBody Apply body) {
        if (body.prices() == null || body.prices().isEmpty() || body.prices().size() > MOST_PRICES) throw Problem.invalid("Choose between 1 and " + MOST_PRICES + " prices.");
        if (body.prices().stream().anyMatch(p -> p.id() == null || p.to() == null)) throw Problem.invalid("Each row needs an item and a price.");
        body.prices().stream().sorted(Comparator.comparing(NewPrice::id)).forEach(p -> records.change(ITEM, p.id(), p.version(), Map.of("salesPrice", p.to())));
    }
}
