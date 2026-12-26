package com.modulyard.catalogue.internal;

import static com.modulyard.catalogue.Catalogue.PRICE_LIST;

import com.modulyard.platform.Actor;
import com.modulyard.platform.ApprovalDecided;
import com.modulyard.platform.Approvable;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** A price list that goes below the least margin of a category waits for a yes, when the company has a rule that asks somebody. */
@Configuration
class MarginLimits {

    /** @param margin what is left of the price after the cost, in percent */
    record Low(UUID item, String name, BigDecimal quantity, BigDecimal price, BigDecimal cost, BigDecimal margin, BigDecimal least) {}
    record Lows(int count, List<Low> items) {}

    private static final int SHOWN = 100;

    private final DSLContext db;
    private final Company.Current companies;
    private final Approvals approvals;
    private final History history;
    private final ObjectProvider<Records> records;

    MarginLimits(DSLContext db, Company.Current companies, Approvals approvals, History history, ObjectProvider<Records> records) {
        this.db = db;
        this.companies = companies;
        this.approvals = approvals;
        this.history = history;
        this.records = records;
    }

    @Bean
    static Approvable approvePriceLists() { return new Approvable(PRICE_LIST, "Price lists below the least margin"); }

    /** Every item whose own rule in this list, the one that counts at that quantity, leaves too little. */
    private Lows low(UUID list) {
        var own = companies.get().currencyCode();
        var rows = db.fetch("""
                WITH RECURSIVE up AS (SELECT id AS leaf, id, parent_id, 0 AS steps FROM catalogue.category
                    UNION ALL SELECT up.leaf, c.id, c.parent_id, up.steps + 1 FROM catalogue.category c JOIN up ON c.id = up.parent_id WHERE up.steps < 20),
                fits AS (SELECT i.id, i.name, i.cost, r.min_quantity, catalogue.least_margin(i.category_id) AS least,
                           catalogue.rule_price(r.price, r.discount, r.markup, i.sales_price, i.cost, l.round_to, ?::int, CASE WHEN l.keep_margin THEN catalogue.least_margin(i.category_id) END) AS price,
                           row_number() OVER (PARTITION BY i.id, r.min_quantity ORDER BY CASE WHEN r.item_id = i.id THEN 0 WHEN r.item_id IS NOT NULL THEN 1 WHEN r.category_id IS NOT NULL THEN 2 ELSE 3 END, up.steps, r.position) AS n
                      FROM catalogue.price_list l JOIN catalogue.price_rule r ON r.parent_id = l.id JOIN catalogue.item i ON (r.item_id IS NULL OR r.item_id IN (i.id, i.variant_of_id))
                      LEFT JOIN up ON up.leaf = i.category_id AND up.id = r.category_id
                     WHERE l.id = ?::uuid AND l.currency_code = ? AND i.archived_at IS NULL AND i.cost > 0 AND (r.category_id IS NULL OR up.id IS NOT NULL))
                SELECT id, name, min_quantity, price, cost, CASE WHEN price > 0 THEN round((price - cost) * 100 / price, 1) ELSE -100 END AS margin, least, count(*) OVER ()::int
                  FROM fits WHERE n = 1 AND least IS NOT NULL AND price * (100 - least) < cost * 100 ORDER BY CASE WHEN price > 0 THEN (price - cost) * 100 / price ELSE -100 END - least, name, id LIMIT ?""", Company.decimals(own), list, own, SHOWN);
        return new Lows(rows.isEmpty() ? 0 : rows.getFirst().get(7, Integer.class), rows.map(r -> new Low(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class))));
    }

    void saved(Rec list) {
        var low = low(list.id());
        boolean free = true;
        if (low.count() == 0) approvals.drop(PRICE_LIST, list.id());
        else {
            var worst = low.items().getFirst();
            free = approvals.ask(PRICE_LIST, list.id(), "Price list " + list.text("name") + ": " + (low.count() == 1 ? worst.name() + " is" : low.count() + " items are") + " below the least margin",
                    new Approvals.Facts(null, worst.least().subtract(worst.margin()), null, List.of()));
        }
        state(list.id(), free ? "ACTIVE" : "WAITING");
    }

    /** Written directly, as this runs while the list itself is being saved. */
    private void state(UUID list, String state) { db.execute("UPDATE catalogue.price_list SET state = ? WHERE id = ?::uuid AND state <> ?", state, list, state); }

    @EventListener
    void decided(ApprovalDecided decided) {
        if (!decided.type().equals(PRICE_LIST)) return;
        var list = records.getObject().lock(PRICE_LIST, decided.id());
        if (!list.is("state", "WAITING")) return;
        // Not through the record engine, as saving it would ask again.
        state(list.id(), decided.approved() ? "ACTIVE" : "REFUSED");
        history.add(PRICE_LIST, list.id(), decided.approved() ? "approved" : "not approved");
    }

    @RestController
    static class Web {

        private final Records records;
        private final MarginLimits limits;

        Web(Records records, MarginLimits limits) {
            this.records = records;
            this.limits = limits;
        }

        @GetMapping("/api/catalogue/price-lists/{id}/low")
        @Transactional(readOnly = true)
        public Lows low(@PathVariable UUID id) {
            Actor.current().require(CatalogueTypes.SEE_COST);
            records.get(PRICE_LIST, id);
            return limits.low(id);
        }
    }
}
