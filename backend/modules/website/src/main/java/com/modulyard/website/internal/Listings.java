package com.modulyard.website.internal;

import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.Prices;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps the table the store's lists and search read from up to date. The database notes which items changed. A small store catches
 * up as soon as somebody looks, a large one within seconds in the background, so no visitor waits for it.
 */
@Component
class Listings implements Daily {

    /** Items of one round, so other work gets its turn. */
    private static final int ROUND = 1000;
    /** A visitor waits for at most this many. */
    private static final int WHILE_LOOKING = 100;

    private record Part(UUID item, LocalDate comesOn, BigDecimal own, boolean goods) {}
    private record Line(UUID product, UUID seller, BigDecimal theirs, boolean withoutStock, List<Part> parts) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Prices prices;
    private final ObjectProvider<Goods> goods;
    private final Company.Current companies;

    Listings(DSLContext db, TransactionTemplate transaction, Prices prices, ObjectProvider<Goods> goods, Company.Current companies) {
        this.db = db;
        this.transaction = transaction;
        this.prices = prices;
        this.goods = goods;
        this.companies = companies;
    }

    /** Before somebody looks: does what is little, and leaves the rest to the background. */
    void fresh() {
        // A preview only reads.
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) return;
        newDay(companies.get().today());
        for (int n = 0; n < 3; n++) {
            var waiting = db.fetchSingle("SELECT count(*)::int, coalesce(bool_or(item_id IS NULL), false) FROM (SELECT item_id FROM catalogue.change ORDER BY slow, id LIMIT ?) w", WHILE_LOOKING + 1);
            int many = waiting.get(0, Integer.class);
            if (many == 0 || many > WHILE_LOOKING || waiting.get(1, Boolean.class) && large() || !round()) return;
        }
    }

    /** Offers begin and end at midnight, also when the app was off that day. */
    private void newDay(LocalDate today) {
        var before = db.fetchOne("UPDATE website.site SET prices_on = ?::date WHERE company_id = platform.current_company() AND prices_on IS DISTINCT FROM ?::date RETURNING old.prices_on", today, today);
        if (before == null) return;
        var last = before.get(0, LocalDate.class);
        db.execute("""
                INSERT INTO catalogue.change (company_id) SELECT f.company_id FROM catalogue.follow f
                 WHERE ?::date IS NULL OR ?::date > ?::date OR EXISTS (SELECT 1 FROM catalogue.price_list l WHERE l.archived_at IS NULL AND l.everyone AND (l.starts_on > ?::date AND l.starts_on <= ?::date OR l.ends_on >= ?::date AND l.ends_on < ?::date))""",
                last, last, today, last, today, last, today);
        db.execute("INSERT INTO catalogue.change (company_id, item_id) SELECT i.company_id, i.id FROM catalogue.item i WHERE i.comes_on > ?::date AND i.comes_on <= ?::date AND EXISTS (SELECT 1 FROM catalogue.follow)", last, today);
    }

    private boolean large() { return db.fetchSingle("SELECT count(*)::int FROM (SELECT 1 FROM website.product WHERE online LIMIT ?) p", WHILE_LOOKING + 1).get(0, Integer.class) > WHILE_LOOKING; }

    @Scheduled(initialDelayString = "${modulyard.jobs.delay:1s}", fixedDelayString = "${modulyard.jobs.delay:1s}")
    public void keepUp() {
        var waiting = transaction.execute(s -> {
            db.execute("SELECT set_config('modulyard.worker', 'on', true)");
            return db.fetch("SELECT DISTINCT company_id FROM catalogue.change").getValues(0, UUID.class);
        });
        for (var company : waiting) try (var ignored = Actor.enter(Actor.system(company))) {
            // After a while another company gets its turn. The rest follows a second later.
            var until = System.nanoTime() + 20_000_000_000L;
            while (System.nanoTime() < until && Boolean.TRUE.equals(transaction.execute(s -> round()))) { }
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(Listings.class).warn("The lists of a store could not be brought up to date", e);
        }
    }

    /** @return false when there was nothing to do, or somebody else is doing it */
    private boolean round() {
        if (!db.fetchSingle("SELECT pg_try_advisory_xact_lock(hashtextextended('website.listing ' || platform.current_company(), 0))").get(0, Boolean.class)) return false;
        var changed = db.fetch("DELETE FROM catalogue.change WHERE id IN (SELECT id FROM catalogue.change ORDER BY slow, id LIMIT ? FOR UPDATE SKIP LOCKED) RETURNING item_id", ROUND).getValues(0, UUID.class);
        if (changed.isEmpty()) return false;
        if (changed.contains(null)) {
            db.execute("DELETE FROM catalogue.change WHERE slow");
            db.execute("INSERT INTO catalogue.change (company_id, item_id, slow) SELECT company_id, item_id, true FROM website.product WHERE online OR id IN (SELECT product_id FROM website.listing)");
        }
        var items = changed.stream().filter(Objects::nonNull).distinct().toArray(UUID[]::new);
        if (items.length > 0) refresh(db.fetch("SELECT DISTINCT coalesce(variant_of_id, id) FROM catalogue.item WHERE id = ANY(?::uuid[])", (Object) items).getValues(0, UUID.class).toArray(UUID[]::new));
        return true;
    }

    /** One thing that can be bought, as somebody nobody knows sees it. @param own the price without any offer, or null */
    record Offer(UUID product, UUID item, BigDecimal price, BigDecimal own, Shop.Stock stock) {}

    /** Every single thing of these products that has a price, worked out now. */
    List<Offer> offers(UUID[] products) {
        var all = new ArrayList<UUID>();
        var lines = lines("p.id = ANY(?::uuid[])", products, all);
        if (lines.isEmpty()) return List.of();
        var today = companies.get().today();
        var amounts = prices.forEveryone(all);
        var free = free(all);
        return lines.values().stream().flatMap(line -> line.parts().stream().filter(part -> amounts.get(part.item()) != null)
                .map(part -> new Offer(line.product(), part.item(), amounts.get(part.item()), part.own(), stock(line, part, free, today)))).toList();
    }

    private Map<UUID, BigDecimal> free(List<UUID> items) {
        var place = db.fetchOne("SELECT warehouse_id FROM website.site WHERE company_id = platform.current_company()");
        return goods.getIfAvailable() == null ? null : goods.getObject().available(items, place == null ? null : place.get(0, UUID.class));
    }

    /** @param which a fixed condition; @param all gets every item of them */
    private Map<UUID, Line> lines(String which, UUID[] ids, List<UUID> all) {
        var lines = new LinkedHashMap<UUID, Line>();
        for (var r : db.fetch("""
                SELECT p.id, p.seller_id, p.seller_stock, p.without_stock, x.id, coalesce(x.comes_on, i.comes_on), x.sales_price, x.kind = 'GOODS'
                  FROM website.product p JOIN catalogue.item i ON i.id = p.item_id
                  JOIN catalogue.item x ON x.variant_of_id = i.id AND x.archived_at IS NULL AND x.state = 'ACTIVE'
                    OR x.id = i.id AND NOT EXISTS (SELECT 1 FROM catalogue.item v WHERE v.variant_of_id = i.id AND v.archived_at IS NULL AND v.state = 'ACTIVE')
                 WHERE \
                """ + which + " AND p.online AND p.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' ORDER BY p.id, x.id", (Object) ids)) {
            var line = lines.computeIfAbsent(r.get(0, UUID.class), id -> new Line(id, r.get(1, UUID.class), r.get(2, BigDecimal.class), r.get(3, Boolean.class), new ArrayList<>()));
            line.parts().add(new Part(r.get(4, UUID.class), r.get(5, LocalDate.class), r.get(6, BigDecimal.class), r.get(7, Boolean.class)));
            all.add(r.get(4, UUID.class));
        }
        return lines;
    }

    private void refresh(UUID[] items) {
        var today = companies.get().today();
        var all = new ArrayList<UUID>();
        var lines = lines("p.item_id = ANY(?::uuid[])", items, all);
        db.execute("DELETE FROM website.listing WHERE item_id = ANY(?::uuid[]) AND product_id <> ALL(?::uuid[])", items, lines.keySet().toArray(UUID[]::new));
        if (lines.isEmpty()) return;
        var amounts = prices.forEveryone(all);
        save(lines, amounts, free(all), today);
    }

    private void save(Map<UUID, Line> lines, Map<UUID, BigDecimal> amounts, Map<UUID, BigDecimal> free, LocalDate today) {
        int n = lines.size(), at = 0;
        var ids = lines.keySet().toArray(UUID[]::new);
        BigDecimal[] low = new BigDecimal[n], high = new BigDecimal[n], was = new BigDecimal[n], left = new BigDecimal[n];
        Boolean[] can = new Boolean[n], later = new Boolean[n];
        var comes = new LocalDate[n];
        for (var line : lines.values()) {
            can[at] = later[at] = false;
            Shop.Stock stock = null;
            for (var part : line.parts()) {
                var price = amounts.get(part.item());
                if (price == null) continue;
                if (low[at] == null || price.compareTo(low[at]) < 0) {
                    low[at] = price;
                    was[at] = part.own() != null && part.own().compareTo(price) > 0 ? part.own() : null;
                }
                if (high[at] == null || price.compareTo(high[at]) > 0) high[at] = price;
                var here = stock(line, part, free, today);
                if (stock == null || !stock.can() && here.can()) stock = here;
            }
            if (low[at] != null && high[at].compareTo(low[at]) > 0) was[at] = null;
            if (stock != null) {
                can[at] = stock.can();
                later[at] = stock.later();
                comes[at] = stock.comesOn();
                // "Only 2 left" of one size says little about the others.
                left[at] = line.parts().size() > 1 ? null : stock.left();
            }
            at++;
        }
        db.execute("""
                WITH RECURSIVE known AS MATERIALIZED (
                    SELECT p.*, i.category_id, i.brand_id, b.name AS brand, k.low, k.high, k.was, k.can, k.later, k.remaining, k.comes_on
                      FROM unnest(?::uuid[], ?::numeric[], ?::numeric[], ?::numeric[], ?::boolean[], ?::boolean[], ?::numeric[], ?::date[]) AS k (id, low, high, was, can, later, remaining, comes_on)
                      JOIN website.product p ON p.id = k.id JOIN catalogue.item i ON i.id = p.item_id LEFT JOIN catalogue.brand b ON b.id = i.brand_id),
                up AS (SELECT DISTINCT k.category_id AS start, k.category_id AS id, 0 AS steps FROM known k WHERE k.category_id IS NOT NULL
                    UNION ALL SELECT up.start, c.parent_id, up.steps + 1 FROM up JOIN catalogue.category c ON c.id = up.id WHERE c.parent_id IS NOT NULL AND up.steps < 20),
                paths AS (SELECT up.start, array_agg(up.id ORDER BY up.steps) AS ids, string_agg(c.name, ' ') AS names FROM up JOIN catalogue.category c ON c.id = up.id GROUP BY up.start)
                INSERT INTO website.listing (product_id, company_id, item_id, only_site_id, seller_id, brand_id, category_id, category_ids, address, name, summary, picture_id, featured, low, high, was, can, later, remaining, comes_on, stars, reviews, facts, line, words)
                SELECT k.id, k.company_id, k.item_id, k.only_site_id, k.seller_id, k.brand_id, k.category_id, coalesce(w.ids, '{}'), k.address, k.name, k.summary, k.pictures[1], k.featured, k.low, k.high, k.was, k.can, k.later, k.remaining, k.comes_on,
                       r.stars, r.reviews, f.facts, lower(k.name || ' ' || c.codes || ' ' || coalesce(k.brand, '')),
                       setweight(to_tsvector('english', k.name || ' ' || c.codes || ' ' || regexp_replace(c.codes, '[^[:alnum:]]+', ' ', 'g')), 'A') || setweight(to_tsvector('english', coalesce(k.brand, '') || ' ' || coalesce(w.names, '')), 'B')
                       || setweight(to_tsvector('english', coalesce(k.summary, '') || ' ' || array_to_string(f.facts, ' ')), 'C') || setweight(to_tsvector('english', left(coalesce(k.about, ''), 20000)), 'D')
                  FROM known k LEFT JOIN paths w ON w.start = k.category_id
                 CROSS JOIN LATERAL (SELECT round(avg(v.stars), 1) AS stars, count(*)::int AS reviews FROM website.review v WHERE v.product_id = k.id AND v.state = 'SHOWN' AND v.archived_at IS NULL) r
                 CROSS JOIN LATERAL (SELECT coalesce(array_agg(DISTINCT x.fact), '{}') AS facts FROM (
                       SELECT btrim(a.name) || E'\\t' || btrim(a.value) AS fact FROM website.product_fact a WHERE a.parent_id = k.id
                       UNION ALL SELECT btrim(o.name) || E'\\t' || btrim(o.choice) FROM (SELECT o.name, unnest(o.choices) AS choice FROM catalogue.item_option o WHERE o.parent_id = k.item_id) o) x) f
                 CROSS JOIN LATERAL (SELECT coalesce(string_agg(concat_ws(' ', v.code, v.variant), ' '), '') AS codes FROM (SELECT code, variant FROM catalogue.item WHERE id = k.item_id
                       UNION ALL (SELECT code, variant FROM catalogue.item WHERE variant_of_id = k.item_id AND archived_at IS NULL LIMIT 200)) v) c
                ON CONFLICT (product_id) DO UPDATE SET item_id = excluded.item_id, only_site_id = excluded.only_site_id, seller_id = excluded.seller_id, brand_id = excluded.brand_id, category_id = excluded.category_id, category_ids = excluded.category_ids,
                       address = excluded.address, name = excluded.name, summary = excluded.summary, picture_id = excluded.picture_id, featured = excluded.featured, low = excluded.low, high = excluded.high, was = excluded.was, can = excluded.can,
                       later = excluded.later, remaining = excluded.remaining, comes_on = excluded.comes_on, stars = excluded.stars, reviews = excluded.reviews, facts = excluded.facts, line = excluded.line, words = excluded.words
                """, ids, low, high, was, can, later, left, comes);
    }

    /** The same answer as {@link Shop#stock}, for one of it. */
    private static Shop.Stock stock(Line line, Part part, Map<UUID, BigDecimal> free, LocalDate today) {
        var few = BigDecimal.valueOf(5);
        if (line.seller() != null) {
            var left = line.theirs() == null ? BigDecimal.ZERO : line.theirs();
            return new Shop.Stock(left.compareTo(BigDecimal.ONE) >= 0, false, left.compareTo(few) <= 0 ? left : null);
        }
        if (free == null || !part.goods()) return new Shop.Stock(true, false, null);
        var left = free.getOrDefault(part.item(), BigDecimal.ZERO).max(BigDecimal.ZERO);
        if (left.compareTo(BigDecimal.ONE) >= 0) return new Shop.Stock(true, false, left.compareTo(few) <= 0 ? left : null);
        if (part.comesOn() != null && part.comesOn().isAfter(today)) return new Shop.Stock(true, true, null, part.comesOn());
        return new Shop.Stock(line.withoutStock(), line.withoutStock(), left);
    }

    /** What changes by itself when a day begins, and what sells well. */
    @Override
    public void run(LocalDate today) {
        newDay(today);
        db.execute("""
                UPDATE website.listing t SET sold = coalesce(s.sold, 0) FROM website.listing x LEFT JOIN (
                    SELECT coalesce(i.variant_of_id, i.id) AS item, sum(l.quantity) AS sold FROM website.store_order o JOIN sales.sales_order_line l ON l.parent_id = o.order_id JOIN catalogue.item i ON i.id = l.item_id
                     WHERE o.archived_at IS NULL AND o.state NOT IN ('EXPIRED', 'CANCELLED') AND o.date > ?::date - 90 GROUP BY 1) s ON s.item = x.item_id
                 WHERE t.product_id = x.product_id AND t.sold <> coalesce(s.sold, 0)""", today);
    }
}
