package com.modulyard.website.internal;

import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.catalogue.Prices;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.website.internal.Sites.Site;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What the store sells, at which price, and whether it is there. */
@Component
class Shop {

    /** @param from there are variants at different prices, and this is the lowest */
    record Card(UUID id, UUID item, String address, String name, String summary, UUID picture, BigDecimal price, BigDecimal was, boolean from, Stock stock) {}
    /** @param left a small number worth telling, or null; @param comesOn the first day of something that is ordered ahead, or null */
    record Stock(boolean can, boolean later, BigDecimal left, LocalDate comesOn) {
        Stock(boolean can, boolean later, BigDecimal left) { this(can, later, left, null); }
    }
    record Choice(UUID item, String title, BigDecimal price, BigDecimal was, Stock stock) {}
    record Product(UUID id, UUID item, String address, String name, String summary, String about, String searchTitle, String searchText, List<UUID> pictures, UUID category, String brand, String code, boolean withoutStock, int decimals, String unit, List<Choice> choices) {}
    /** One thing that can be bought. */
    record Sold(UUID item, UUID product, String address, String name, UUID picture, boolean withoutStock, int decimals) {}
    record Category(UUID id, UUID parent, String name, String address, int products) {}
    record Ask(String search, UUID category, UUID brand, BigDecimal least, BigDecimal most, boolean inStock, String sort, int page) {}
    record Found(List<Card> cards, long total, List<Brand> brands) {}
    record Brand(UUID id, String name) {}

    static final int SIZE = 24;

    /** A product people can see: online, and its item is still sold. */
    private static final String SEEN = " website.product p JOIN catalogue.item i ON i.id = p.item_id WHERE p.online AND p.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' AND website.shown_here(p.only_site_id, i.category_id, i.brand_id) ";
    /** What the item costs without a price list, or its cheapest variant. */
    private static final String OWN_PRICE = "coalesce((SELECT min(v.sales_price) FROM catalogue.item v WHERE v.variant_of_id = i.id AND v.archived_at IS NULL AND v.state = 'ACTIVE'), i.sales_price)";

    private final DSLContext db;
    private final Prices prices;
    private final ItemLookup items;
    private final ObjectProvider<Goods> goods;
    private final Company.Current companies;

    Shop(DSLContext db, Prices prices, ItemLookup items, ObjectProvider<Goods> goods, Company.Current companies) {
        this.db = db;
        this.prices = prices;
        this.items = items;
        this.goods = goods;
        this.companies = companies;
    }

    /** @param buyer the contact of somebody who signed in, or null; @return null when it has no price, so it cannot be sold */
    Prices.Price price(UUID item, BigDecimal quantity, UUID buyer) {
        try {
            return prices.find(new Prices.Ask(item, null, quantity, buyer, null, null));
        } catch (Problem noPrice) {
            return null;
        }
    }

    Stock stock(Site site, UUID item, boolean withoutStock, BigDecimal wanted) {
        var theirs = db.fetchOne("SELECT p.seller_stock FROM website.product p JOIN catalogue.item i ON p.item_id = coalesce(i.variant_of_id, i.id) WHERE i.id = ?::uuid AND p.seller_id IS NOT NULL AND p.archived_at IS NULL", item);
        if (theirs != null) {
            var left = theirs.get(0) == null ? BigDecimal.ZERO : theirs.get(0, BigDecimal.class);
            return new Stock(left.compareTo(wanted) >= 0, false, left.compareTo(BigDecimal.valueOf(5)) <= 0 ? left : null);
        }
        if (goods.getIfAvailable() == null || !items.get(item).stocked()) return new Stock(true, false, null);
        var free = goods.getObject().level(item, site.warehouse()).available().max(BigDecimal.ZERO);
        if (free.compareTo(wanted) >= 0) return new Stock(true, false, free.compareTo(BigDecimal.valueOf(5)) <= 0 ? free : null);
        var ahead = items.ahead(item, today());
        if (ahead.isPresent()) return new Stock(true, true, null, ahead.get().comesOn());
        return new Stock(withoutStock, withoutStock, free);
    }

    private BigDecimal was(UUID item, BigDecimal price) {
        var own = items.get(item).salesPrice();
        return own != null && own.compareTo(price) > 0 ? own : null;
    }

    private List<UUID> variants(UUID item) {
        return db.fetch("SELECT id FROM catalogue.item WHERE variant_of_id = ?::uuid AND archived_at IS NULL AND state = 'ACTIVE' ORDER BY id", item).getValues(0, UUID.class);
    }

    private Card card(org.jooq.Record r, Site site, UUID buyer) {
        UUID item = r.get(1, UUID.class);
        var many = variants(item);
        boolean later = r.get(6, Boolean.class);
        BigDecimal lowest = null, highest = null;
        UUID cheapest = item;
        Stock stock = null;
        for (var one : many.isEmpty() ? List.of(item) : many) {
            var price = price(one, BigDecimal.ONE, buyer);
            if (price == null) continue;
            if (lowest == null || price.amount().compareTo(lowest) < 0) {
                lowest = price.amount();
                cheapest = one;
            }
            if (highest == null || price.amount().compareTo(highest) > 0) highest = price.amount();
            var here = stock(site, one, later, BigDecimal.ONE);
            if (stock == null || !stock.can() && here.can()) stock = here;
        }
        // "Only 2 left" of one size says little about the others.
        if (many.size() > 1 && stock != null) stock = new Stock(stock.can(), stock.later(), null, stock.comesOn());
        boolean from = lowest != null && highest.compareTo(lowest) > 0;
        return new Card(r.get(0, UUID.class), item, r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class), lowest, lowest == null || from ? null : was(cheapest, lowest), from, stock == null ? new Stock(false, false, null) : stock);
    }

    private static final String CARD = "SELECT p.id, p.item_id, p.address, p.name, p.summary, p.pictures[1], p.without_stock FROM";

    Found find(Ask ask, Site site, UUID buyer) {
        var where = new StringBuilder();
        var values = new ArrayList<Object>();
        if (ask.search() != null) {
            var like = "%" + ask.search().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            where.append("AND (p.name ILIKE ? OR p.summary ILIKE ? OR p.about ILIKE ? OR EXISTS (SELECT 1 FROM catalogue.item c WHERE (c.id = i.id OR c.variant_of_id = i.id) AND c.archived_at IS NULL AND (c.code ILIKE ? OR c.name ILIKE ?))) ");
            for (int n = 0; n < 5; n++) values.add(like);
        }
        if (ask.category() != null) {
            where.append("AND i.category_id = ANY(?::uuid[]) ");
            values.add(inside(ask.category()));
        }
        var beforeBrand = where.toString();
        var brandValues = values.toArray();
        if (ask.brand() != null) {
            where.append("AND i.brand_id = ?::uuid ");
            values.add(ask.brand());
        }
        if (ask.least() != null) {
            where.append("AND " + OWN_PRICE + " >= ? ");
            values.add(ask.least());
        }
        if (ask.most() != null) {
            where.append("AND " + OWN_PRICE + " <= ? ");
            values.add(ask.most());
        }
        var order = switch (String.valueOf(ask.sort())) {
            case "cheap" -> OWN_PRICE + " NULLS LAST, p.id";
            case "dear" -> OWN_PRICE + " DESC NULLS LAST, p.id";
            case "name" -> "lower(p.name), p.id";
            case "new" -> "p.id DESC";
            default -> "p.featured DESC, p.id DESC";
        };
        var brands = db.resultQuery("SELECT DISTINCT b.id, b.name FROM catalogue.brand b WHERE b.archived_at IS NULL AND b.id IN (SELECT i.brand_id FROM" + SEEN + beforeBrand + ") ORDER BY b.name, b.id LIMIT 30", brandValues)
                .fetch(r -> new Brand(r.get(0, UUID.class), r.get(1, String.class)));
        if (ask.inStock()) {
            // What is free is known only to the stock module, so these are looked at one by one.
            var all = db.fetch(CARD + SEEN + where + "ORDER BY " + order + " LIMIT 1000", values.toArray()).stream().filter(r -> available(site, r.get(1, UUID.class), r.get(6, Boolean.class))).toList();
            return new Found(all.stream().skip((long) ask.page() * SIZE).limit(SIZE).map(r -> card(r, site, buyer)).toList(), all.size(), brands);
        }
        long total = db.fetchSingle("SELECT count(*) FROM" + SEEN + where, values.toArray()).get(0, Long.class);
        values.add(SIZE);
        values.add(ask.page() * SIZE);
        return new Found(db.fetch(CARD + SEEN + where + "ORDER BY " + order + " LIMIT ? OFFSET ?", values.toArray()).map(r -> card(r, site, buyer)), total, brands);
    }

    private boolean available(Site site, UUID item, boolean later) {
        var many = variants(item);
        return (many.isEmpty() ? List.of(item) : many).stream().anyMatch(i -> stock(site, i, later, BigDecimal.ONE).can());
    }

    /** @param look FEATURED, NEWEST or CATEGORY */
    List<Card> some(String look, UUID category, int most, Site site) {
        var values = new ArrayList<Object>();
        if (look.equals("CATEGORY")) values.add(inside(category));
        values.add(most);
        return db.fetch(CARD + SEEN + (look.equals("CATEGORY") ? "AND i.category_id = ANY(?::uuid[]) " : look.equals("FEATURED") ? "AND p.featured " : "") + "ORDER BY p.id DESC LIMIT ?", values.toArray()).map(r -> card(r, site, null));
    }

    /** Everything one seller has in the store. */
    List<Card> of(UUID seller, Site site, UUID buyer) { return db.fetch(CARD + SEEN + "AND p.seller_id = ?::uuid ORDER BY p.featured DESC, p.name, p.id LIMIT 200", seller).map(r -> card(r, site, buyer)); }

    List<Card> related(Product product, Site site, UUID buyer) {
        var chosen = db.fetch(CARD + SEEN + "AND p.id IN (SELECT product_id FROM website.related_product WHERE parent_id = ?::uuid) ORDER BY (SELECT min(position) FROM website.related_product WHERE parent_id = ?::uuid AND product_id = p.id) LIMIT 4", product.id(), product.id());
        if (chosen.isEmpty()) chosen = db.fetch(CARD + SEEN + "AND p.item_id IN (SELECT other_id FROM catalogue.bought_together WHERE item_id = ?::uuid) ORDER BY (SELECT place FROM catalogue.bought_together WHERE item_id = ?::uuid AND other_id = p.item_id) LIMIT 4", product.item(), product.item());
        // Without chosen ones, others of the same category help people who look around.
        if (chosen.isEmpty() && product.category() != null) chosen = db.fetch(CARD + SEEN + "AND i.category_id = ?::uuid AND p.id <> ?::uuid ORDER BY p.featured DESC, p.id DESC LIMIT 4", product.category(), product.id());
        return chosen.map(r -> card(r, site, buyer));
    }

    private UUID[] inside(UUID category) {
        return db.fetch("WITH RECURSIVE down AS (SELECT id, 0 AS steps FROM catalogue.category WHERE id = ?::uuid UNION ALL SELECT c.id, d.steps + 1 FROM catalogue.category c JOIN down d ON c.parent_id = d.id WHERE d.steps < 20) SELECT id FROM down", category)
                .getValues(0, UUID.class).toArray(UUID[]::new);
    }

    /** Categories that have something to sell, inside them or further down. */
    List<Category> categories() {
        return db.resultQuery("""
                WITH RECURSIVE up AS (
                    SELECT p.id AS product, i.category_id AS id, 0 AS steps FROM website.product p JOIN catalogue.item i ON i.id = p.item_id WHERE p.online AND p.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' AND website.shown_here(p.only_site_id, i.category_id, i.brand_id) AND i.category_id IS NOT NULL
                    UNION SELECT up.product, c.parent_id, up.steps + 1 FROM up JOIN catalogue.category c ON c.id = up.id WHERE c.parent_id IS NOT NULL AND up.steps < 20)
                SELECT c.id, c.parent_id, c.name, a.address, count(DISTINCT up.product)::int FROM up JOIN catalogue.category c ON c.id = up.id JOIN website.category_address a ON a.category_id = c.id
                 WHERE c.archived_at IS NULL GROUP BY c.id, c.parent_id, c.name, a.address ORDER BY c.name, c.id""")
                .fetch(r -> new Category(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class)));
    }

    /** Every category gets a web address the first time one of its products is online. It stays the same when the name changes. */
    void addresses(UUID category) {
        for (var id : items.categoryAndAbove(category)) {
            if (db.fetchOne("SELECT 1 FROM website.category_address WHERE category_id = ?::uuid", id) != null) continue;
            var plain = Words.address(db.fetchSingle("SELECT name FROM catalogue.category WHERE id = ?::uuid", id).get(0, String.class));
            var address = plain.isEmpty() ? "category" : plain;
            for (int n = 2; db.execute("INSERT INTO website.category_address (company_id, category_id, address) VALUES (?::uuid, ?::uuid, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), id, address) == 0; n++) {
                if (db.fetchOne("SELECT 1 FROM website.category_address WHERE category_id = ?::uuid", id) != null) break;
                address = plain + "-" + n;
            }
        }
    }

    Product product(String address, Site site, UUID buyer) {
        var r = db.fetchOne("SELECT p.id, p.item_id, p.address, p.name, p.summary, p.about, p.search_title, p.search_text, p.pictures, i.category_id, b.name, i.code, p.without_stock, u.decimals, u.symbol "
                + "FROM website.product p JOIN catalogue.item i ON i.id = p.item_id JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN catalogue.brand b ON b.id = i.brand_id WHERE p.address = ? AND p.online AND p.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' AND website.shown_here(p.only_site_id, i.category_id, i.brand_id)", address);
        if (r == null) return null;
        UUID item = r.get(1, UUID.class);
        var many = db.fetch("SELECT id, coalesce(variant, name) FROM catalogue.item WHERE variant_of_id = ?::uuid AND archived_at IS NULL AND state = 'ACTIVE' ORDER BY id", item);
        var choices = new ArrayList<Choice>();
        if (many.isEmpty()) choice(choices, site, item, null, r.get(12, Boolean.class), buyer);
        else for (var v : many) choice(choices, site, v.get(0, UUID.class), v.get(1, String.class), r.get(12, Boolean.class), buyer);
        return new Product(r.get(0, UUID.class), item, r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), Arrays.asList(r.get(8, UUID[].class)),
                r.get(9, UUID.class), r.get(10, String.class), r.get(11, String.class), r.get(12, Boolean.class), r.get(13, Integer.class), r.get(14, String.class), choices);
    }

    private void choice(List<Choice> to, Site site, UUID item, String title, boolean later, UUID buyer) {
        var price = price(item, BigDecimal.ONE, buyer);
        if (price != null) to.add(new Choice(item, title, price.amount(), was(item, price.amount()), stock(site, item, later, BigDecimal.ONE)));
    }

    /** @return null when this cannot be bought in the store, or not any more */
    Sold sold(UUID item) {
        return db.resultQuery("""
                SELECT i.id, p.id, p.address, p.name || CASE WHEN i.id <> p.item_id THEN ', ' || coalesce(i.variant, i.name) ELSE '' END, p.pictures[1], p.without_stock, u.decimals
                  FROM catalogue.item i JOIN website.product p ON p.item_id = coalesce(i.variant_of_id, i.id) JOIN catalogue.item t ON t.id = p.item_id JOIN catalogue.unit u ON u.id = i.unit_id
                 WHERE i.id = ?::uuid AND p.online AND p.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' AND t.archived_at IS NULL AND t.state = 'ACTIVE' AND website.shown_here(p.only_site_id, t.category_id, t.brand_id)
                   AND NOT EXISTS (SELECT 1 FROM catalogue.item v WHERE v.variant_of_id = i.id AND v.archived_at IS NULL AND v.state = 'ACTIVE')""", item)
                .fetchOne(r -> new Sold(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, Boolean.class), r.get(6, Integer.class)));
    }

    String money(BigDecimal amount) {
        var company = companies.get();
        return company.currencyCode() + " " + company.money(amount);
    }

    String date(LocalDate day) { return companies.get().date(day); }
    boolean ahead(UUID item) { return items.ahead(item, today()).isPresent(); }

    LocalDate today() { return companies.get().today(); }
}
