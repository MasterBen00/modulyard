package com.modulyard.catalogue.internal;

import static com.modulyard.catalogue.Catalogue.CATEGORY;
import static com.modulyard.catalogue.Catalogue.ITEM;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What an item still needs before it can be sold well. Every point counts the same, so the number is easy to check. */
@RestController
@RequestMapping("/api/catalogue")
class Completeness {

    record Score(int percent, List<String> missing) {}

    /** One row for each item: how many points apply to it, and which are missing. Never says what it costs, only that nobody filled it in. */
    private static final String POINTS = """
            SELECT i.id, i.name, i.category_id, cardinality(array_remove(p.asked, NULL)) AS asked, array_remove(p.gaps, NULL) AS gaps FROM catalogue.item i CROSS JOIN LATERAL (SELECT
                ARRAY['a', 'b', 'c', 'd', 'e', 'f', CASE WHEN i.kind = 'GOODS' THEN 'g' END, CASE WHEN i.kind <> 'BUNDLE' THEN 'h' END] AS asked,
                ARRAY[CASE WHEN i.code IS NULL THEN 'Code' END, CASE WHEN i.category_id IS NULL THEN 'Category' END, CASE WHEN coalesce(btrim(i.description), '') = '' THEN 'Description' END, CASE WHEN coalesce(i.sales_price, 0) = 0 THEN 'Sales price' END,
                      CASE WHEN i.tax_group_id IS NULL THEN 'Tax' END, CASE WHEN NOT EXISTS (SELECT 1 FROM platform.stored_file f WHERE f.record_type = 'catalogue.item' AND f.record_id IN (i.id, i.variant_of_id) AND f.content_type LIKE 'image/%') THEN 'Picture' END,
                      CASE WHEN i.kind = 'GOODS' AND i.barcode IS NULL THEN 'Barcode' END, CASE WHEN i.kind <> 'BUNDLE' AND i.cost IS NULL THEN 'Cost' END] AS gaps) p WHERE\s""";

    private final DSLContext db;
    private final Records records;

    Completeness(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    private static int percent(int asked, int missing) { return Math.round(100f * (asked - missing) / asked); }

    @GetMapping("/items/{id}/complete")
    @Transactional(readOnly = true)
    public Score score(@PathVariable UUID id) {
        records.get(ITEM, id);
        var r = db.fetchSingle(POINTS + "i.id = ?::uuid", id);
        var gaps = List.of(r.get(4, String[].class));
        return new Score(percent(r.get(3, Integer.class), gaps.size()), gaps);
    }

    @Configuration
    static class Parts {

        @Bean
        Report catalogueCompleteness(DSLContext db) {
            return new Report("catalogue.completeness", "Complete items", "How much is filled in for each active item: code, category, description, price, tax, picture, barcode and cost. The least complete come first.", ITEM + ".view", List.of(Field.link("categoryId", "Category", CATEGORY)), a -> {
                var sheet = sheet(text("Item"), number("Complete %"), text("Still missing"));
                long all = 0, count = 0;
                for (var r : db.fetch("SELECT * FROM (" + POINTS + "i.state = 'ACTIVE' AND i.archived_at IS NULL AND (?::uuid IS NULL OR i.category_id = ?::uuid)) x ORDER BY 1.0 * cardinality(gaps) / asked DESC, name, id LIMIT 5000", a.link("categoryId"), a.link("categoryId"))) {
                    var gaps = r.get(4, String[].class);
                    int percent = percent(r.get(3, Integer.class), gaps.length);
                    sheet.row(0, "/r/" + ITEM + "/" + r.get(0), r.get(1, String.class), BigDecimal.valueOf(percent), String.join(", ", gaps));
                    all += percent;
                    count++;
                }
                return sheet.total("On average", count == 0 ? null : BigDecimal.valueOf(Math.round((double) all / count)), null).done();
            });
        }

        @Bean
        Insights catalogueInsights(DSLContext db) {
            return new Insights("catalogue", List.of(
                    new Watch("catalogue.papers", "Certificates that run out", Watch.Kind.CHECK, "The paper of an item is out of date, or will be within 30 days. Ask for a new one and change the date on the item.", ITEM + ".view", day -> Watch.rows(db, ITEM,
                            "SELECT i.name || ': ' || p.name || ', ' || to_char(p.valid_until, 'FMDD Mon YYYY'), i.id FROM catalogue.item_paper p JOIN catalogue.item i ON i.id = p.parent_id WHERE i.archived_at IS NULL AND i.state <> 'DISCONTINUED' AND p.valid_until <= ?::date + 30 ORDER BY p.valid_until, i.name", day)),
                    new Watch("catalogue.no_price", "Active items without a price", Watch.Kind.CHECK, "Someone may sell them for nothing. Enter a sales price, or set them back to draft.", ITEM + ".view", day -> Watch.rows(db, ITEM,
                            "SELECT i.name, i.id FROM catalogue.item i WHERE i.archived_at IS NULL AND i.state = 'ACTIVE' AND i.sales_price IS NULL AND i.kind <> 'NON_STOCK' ORDER BY i.name"))),
                    List.of(), List.of(), null);
        }
    }
}
