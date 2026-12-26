package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.SUGGESTION;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What else to offer beside a quote or order that is still a draft. */
@RestController
@RequestMapping("/api/sales/suggestions/{type}/{id}")
class Suggestions {

    /** @param instead the line it can replace, or null for something extra; @param available what is free in stock, or null when it is not counted */
    record Idea(UUID item, String name, String why, BigDecimal price, BigDecimal available, UUID instead, String insteadOf) {}
    record Choice(UUID item, UUID instead, int version) {}

    private static final List<String> KEPT = List.of("id", "section", "itemId", "description", "quantity", "unitId", "price", "discount", "taxGroupId", "optional", "chosen");
    private static final int MOST = 5;

    private final DSLContext db;
    private final Records records;
    private final SalesRules rules;
    private final ItemLookup items;
    private final ObjectProvider<Goods> goods;
    private final Company.Current companies;

    Suggestions(DSLContext db, Records records, SalesRules rules, ItemLookup items, ObjectProvider<Goods> goods, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.rules = rules;
        this.items = items;
        this.goods = goods;
        this.companies = companies;
    }

    private Rec draft(String type, UUID id) {
        if (!type.equals(Sales.QUOTE) && !type.equals(Sales.ORDER)) throw Problem.notFound();
        return records.get(type, id);
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Idea> find(@PathVariable String type, @PathVariable UUID id) {
        var doc = draft(type, id);
        if (!doc.is("state", "DRAFT")) return List.of();
        var lines = new HashMap<UUID, Map<String, Object>>();
        for (var line : doc.lines("lines")) if (line.get("itemId") != null) lines.putIfAbsent((UUID) line.get("itemId"), line);
        if (lines.isEmpty()) return List.of();
        var here = lines.keySet().toArray(UUID[]::new);
        var ideas = new ArrayList<Idea>();
        var seen = new HashSet<>(lines.keySet());
        for (var r : db.fetch("SELECT s.item_id, s.other_id, s.kind, s.why FROM sales.suggestion s JOIN catalogue.item i ON i.id = s.other_id AND i.archived_at IS NULL WHERE s.archived_at IS NULL AND s.item_id = ANY(?::uuid[]) ORDER BY s.kind, s.id", (Object) here)) {
            if (!seen.add(r.get(1, UUID.class))) continue;
            var line = lines.get(r.get(0, UUID.class));
            boolean instead = "INSTEAD".equals(r.get(2));
            ideas.add(idea(doc, r.get(1, UUID.class), r.get(3) != null ? r.get(3, String.class) : (instead ? "Can replace " : "Goes with ") + line.get("description"), instead ? line : null));
        }
        for (var r : db.fetch("""
                WITH bought AS (SELECT DISTINCT o.id, l.item_id FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id WHERE o.state IN ('CONFIRMED', 'DONE') AND o.archived_at IS NULL AND o.date > ?::date - 365 AND l.item_id IS NOT NULL),
                     alike AS (SELECT DISTINCT id FROM bought WHERE item_id = ANY(?::uuid[]))
                SELECT b.item_id, round(count(*) * 100.0 / (SELECT count(*) FROM alike))::int FROM bought b JOIN alike USING (id) JOIN catalogue.item i ON i.id = b.item_id AND i.archived_at IS NULL WHERE NOT b.item_id = ANY(?::uuid[])
                 GROUP BY b.item_id HAVING count(*) >= 3 AND count(*) * 5 >= (SELECT count(*) FROM alike) ORDER BY count(*) DESC, b.item_id LIMIT 10""", companies.get().today(), here, here)) {
            if (ideas.size() >= MOST) break;
            if (seen.add(r.get(0, UUID.class))) ideas.add(idea(doc, r.get(0, UUID.class), r.get(1) + "% of orders like this had it too", null));
        }
        return ideas;
    }

    private Idea idea(Rec doc, UUID id, String why, Map<String, Object> instead) {
        var item = items.get(id);
        var line = new HashMap<String, Object>(Map.of("itemId", id, "quantity", BigDecimal.ONE));
        var price = rules.list(line, doc.link("contactId"), doc.date("date")).map(p -> p.amount()).orElse(null);
        var stock = item.stocked() && goods.getIfAvailable() != null ? goods.getObject().level(id, doc.values().containsKey("warehouseId") ? doc.link("warehouseId") : null).available() : null;
        return new Idea(id, item.name(), why, price, stock, instead == null ? null : (UUID) instead.get("id"), instead == null ? null : (String) instead.get("description"));
    }

    /** Puts it on the quote or order, with the price this customer pays. */
    @PostMapping
    @Transactional
    public void use(@PathVariable String type, @PathVariable UUID id, @RequestBody Choice choice) {
        var doc = draft(type, id);
        var idea = find(type, id).stream().filter(i -> i.item().equals(choice.item()) && java.util.Objects.equals(i.instead(), choice.instead())).findFirst().orElseThrow(() -> Problem.conflict("This does not fit any more. Reload the page."));
        if (idea.price() == null) throw Problem.conflict(idea.name() + " has no price yet. Add it by hand and type the price.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : doc.lines("lines")) {
            // What an offer gave for free is worked out again.
            var copy = new HashMap<String, Object>();
            if (line.get("id").equals(choice.instead())) {
                copy.put("itemId", choice.item());
                copy.put("quantity", line.get("quantity"));
                if (line.get("section") != null) copy.put("section", line.get("section"));
            } else for (var name : KEPT) if (line.get(name) != null) copy.put(name, line.get(name));
            lines.add(copy);
        }
        if (choice.instead() == null) lines.add(new HashMap<>(Map.of("itemId", choice.item(), "quantity", BigDecimal.ONE)));
        records.change(type, id, choice.version(), Map.of("lines", lines));
    }

    @Configuration
    static class Types {
        @Bean
        RecordType suggestion(DSLContext db) {
            return RecordType.forSetUp(SUGGESTION, "Suggestion for sellers", "Suggestions for sellers", "sales.suggestion", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("itemId", "When this is sold", Catalogue.ITEM).asRequired(),
                    Field.choice("kind", "Suggest", "ADD", "Something to add", "INSTEAD", "Something instead of it").startingWith("ADD").asRequired(), Field.link("otherId", "This item", Catalogue.ITEM).asRequired(), Field.text("why", "What the seller can say"))
                    .beforeSave(d -> {
                        if (d.get("itemId") == null || d.get("otherId") == null) return;
                        if (d.get("itemId").equals(d.get("otherId"))) d.problem("otherId", "Choose another item.");
                        else if (db.fetchOne("SELECT 1 FROM sales.suggestion WHERE archived_at IS NULL AND item_id = ?::uuid AND other_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.get("itemId"), d.get("otherId"), d.isNew() ? null : d.before().id()) != null) d.problem("otherId", "This suggestion is there already.");
                        var names = db.fetch("SELECT id, name FROM catalogue.item WHERE id IN (?::uuid, ?::uuid)", d.get("itemId"), d.get("otherId")).intoMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
                        d.set("name", names.get(d.get("otherId")) + ("INSTEAD".equals(d.text("kind")) ? " instead of " : " with ") + names.get(d.get("itemId")));
                    });
        }
    }
}
