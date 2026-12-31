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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What the store sells, at which price, and whether it is there. */
@Component
class Shop {

    /** @param from there are variants at different prices, and this is the lowest */
    record Card(UUID id, UUID item, String address, String name, String summary, UUID picture, BigDecimal price, BigDecimal was, boolean from, Stock stock, BigDecimal stars, int reviews) {}
    /** @param left a small number worth telling, or null; @param comesOn the first day of something that is ordered ahead, or null */
    record Stock(boolean can, boolean later, BigDecimal left, LocalDate comesOn) {
        Stock(boolean can, boolean later, BigDecimal left) { this(can, later, left, null); }
    }
    record Choice(UUID item, String title, BigDecimal price, BigDecimal was, Stock stock) {}
    record Product(UUID id, UUID item, String address, String name, String summary, String about, String searchTitle, String searchText, List<UUID> pictures, UUID category, String brand, String code, boolean withoutStock, int decimals, String unit, List<Choice> choices) {}
    /** One thing that can be bought. */
    record Sold(UUID item, UUID product, String address, String name, UUID picture, boolean withoutStock, int decimals) {}
    record Category(UUID id, UUID parent, String name, String address, int products) {}
    /** @param facts chosen ones, each a name, a tab and a value, such as "Colour\tRed". Two values of one name mean either of them */
    record Ask(String search, UUID category, List<UUID> brands, List<String> facts, BigDecimal least, BigDecimal most, boolean inStock, String sort, int page) {
        boolean narrowed() { return search != null || !brands.isEmpty() || !facts.isEmpty() || least != null || most != null || inStock; }
    }
    /** @param total at most {@link #MOST}, unless it is the whole store or a category; @param close nothing was exactly what was asked, and these come near; @param more there are more than the total says */
    record Found(List<Card> cards, long total, boolean more, boolean close, List<Brand> brands, List<Group> facts) {
        /** Nobody turns more pages than this. Filters help more. */
        long pages() { return (Math.min(total, MOST) + SIZE - 1) / SIZE; }
    }
    record Brand(UUID id, String name, int products) {}
    record Value(String name, int products) {}
    /** One fact that can be chosen, such as the colour, and the values it has here. */
    record Group(String name, List<Value> values) {}
    /** @param products how many the store sells; @param categories with something in them */
    record Range(long products, List<Category> categories) {}

    static final String SORTS = "sold|new|cheap|dear|stars|name";
    static final int SIZE = 24, MOST = 10_000;
    /** From here on, what takes long to count is remembered for a minute. */
    private static final int LARGE = 2000;

    private static final String CARD = "SELECT l.product_id, l.item_id, l.address, l.name, l.summary, l.picture_id, l.low, l.high, l.was, l.can, l.later, l.remaining, l.comes_on, l.stars, l.reviews FROM website.listing_here l WHERE ";

    private record Kept(long until, Object value) {}
    private final Map<String, Kept> kept = new ConcurrentHashMap<>();

    private final Listings listings;
    private final DSLContext db;
    private final Prices prices;
    private final ItemLookup items;
    private final ObjectProvider<Goods> goods;
    private final Company.Current companies;

    Shop(Listings listings, DSLContext db, Prices prices, ItemLookup items, ObjectProvider<Goods> goods, Company.Current companies) {
        this.listings = listings;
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

    /** Somebody who signed in may have prices of their own, so theirs are looked up now. */
    private Card card(org.jooq.Record r, UUID buyer) {
        BigDecimal low = r.get(6, BigDecimal.class), high = r.get(7, BigDecimal.class), was = r.get(8, BigDecimal.class);
        UUID item = r.get(1, UUID.class);
        if (buyer != null) {
            low = high = was = null;
            var many = variants(item);
            for (var one : many.isEmpty() ? List.of(item) : many) {
                var price = price(one, BigDecimal.ONE, buyer);
                if (price == null) continue;
                if (low == null || price.amount().compareTo(low) < 0) {
                    low = price.amount();
                    was = was(one, low);
                }
                if (high == null || price.amount().compareTo(high) > 0) high = price.amount();
            }
        }
        boolean from = low != null && high.compareTo(low) > 0;
        return new Card(r.get(0, UUID.class), item, r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class), low, from ? null : was, from,
                new Stock(r.get(9, Boolean.class), r.get(10, Boolean.class), r.get(11, BigDecimal.class), r.get(12, LocalDate.class)), r.get(13, BigDecimal.class), r.get(14, Integer.class));
    }

    /** A part of a query with the values that belong to it. */
    private record Where(String sql, List<Object> values) {
        Where and(String more, Object... with) {
            var all = new ArrayList<>(values);
            all.addAll(Arrays.asList(with));
            return new Where(more.isEmpty() ? sql : sql + " AND " + more, all);
        }
        Object[] with(Object... more) { return and("", more).values().toArray(); }
    }

    /** What the website of this visit sells. */
    private Where here() {
        var other = db.fetchOne("SELECT id, brand_id, category_id FROM website.other_site WHERE id = website.this_site()");
        if (other == null) return new Where("l.only_site_id IS NULL", List.of());
        var where = new Where("(l.only_site_id IS NULL OR l.only_site_id = ?::uuid)", List.of(other.get(0)));
        if (other.get(1) != null) where = where.and("l.brand_id = ?::uuid", other.get(1));
        return other.get(2) == null ? where : where.and("l.category_ids @> ARRAY[?::uuid]", other.get(2));
    }

    /** All words must be there. The last one may still be being typed, so each may go on. */
    private static String words(String search) {
        return Arrays.stream(search.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+")).filter(w -> !w.isEmpty()).limit(10).map(w -> "'" + w + "':*").collect(java.util.stream.Collectors.joining(" & "));
    }

    /** The products nearest to words that are not exactly there. Comparing is slow, so in a large store only some thousands are compared, and only once. */
    private UUID[] near(Where base, String typed, String words) {
        boolean large = range().products() > LARGE;
        return keep(large, "near " + base.sql() + base.values() + typed, () -> {
            var with = new ArrayList<Object>();
            // Those with one of the words come first: in a large store that is mostly what was meant.
            var any = words.replace(" & ", " | ");
            var some = base.and("l.words @@ to_tsquery('english', ?)", any);
            boolean one = !words.isEmpty() && db.fetchOne("SELECT 1 FROM website.listing_here l WHERE " + some.sql() + " LIMIT 1", some.values().toArray()) != null;
            var sql = new ArrayList<String>();
            if (one) {
                sql.add("(SELECT l.product_id, l.line FROM website.listing_here l WHERE " + some.sql() + " LIMIT 4000)");
                with.addAll(some.values());
            }
            if (!one || !large) {
                db.execute("SELECT set_config('pg_trgm.word_similarity_threshold', '0.4', true)");
                var alike = base.and("(l.line LIKE ? OR ? OPERATOR(platform.<%) l.line)", "%" + typed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%", typed);
                sql.add("(SELECT l.product_id, l.line FROM website.listing_here l WHERE " + alike.sql() + " LIMIT 4000)");
                with.addAll(alike.values());
            }
            with.add(typed);
            return db.resultQuery("SELECT product_id FROM (" + String.join(" UNION ", sql) + ") x ORDER BY platform.word_similarity(?, line) DESC, product_id DESC LIMIT 240", with.toArray()).fetchArray(0, UUID.class);
        });
    }

    private static Where narrow(Where where, Ask ask, String without) {
        if (!ask.brands().isEmpty() && !"".equals(without)) where = where.and("l.brand_id = ANY(?::uuid[])", (Object) ask.brands().toArray(UUID[]::new));
        for (var name : ask.facts().stream().map(Shop::nameOf).distinct().toList())
            if (!name.equals(without)) where = where.and("l.facts && ?::text[]", (Object) ask.facts().stream().filter(f -> nameOf(f).equals(name)).toArray(String[]::new));
        if (ask.least() != null) where = where.and("l.low >= ?", ask.least());
        if (ask.most() != null) where = where.and("l.low <= ?", ask.most());
        return ask.inStock() ? where.and("l.can") : where;
    }

    private static String nameOf(String fact) { return fact.substring(0, Math.max(0, fact.indexOf('\t'))); }

    Found find(Ask ask, UUID buyer) {
        listings.fresh();
        var base = here();
        if (ask.category() != null) base = base.and("l.category_ids @> ARRAY[?::uuid]", ask.category());
        var searched = base;
        var words = ask.search() == null ? null : words(ask.search());
        boolean close = false;
        if (words != null) {
            searched = base.and("l.words @@ to_tsquery('english', ?)", words);
            // A part of a code, or a typing mistake: show what comes nearest instead of an empty page.
            if (words.isEmpty() || db.fetchOne("SELECT 1 FROM website.listing_here l WHERE " + searched.sql() + " LIMIT 1", searched.values().toArray()) == null) {
                close = true;
                searched = base.and("l.product_id = ANY(?::uuid[])", (Object) near(base, ask.search().toLowerCase(java.util.Locale.ROOT), words));
            }
        }
        var where = narrow(searched, ask, null);
        var range = range();
        boolean large = range.products() > LARGE;
        var from = searched;
        // What there is to choose stays the same on each page of a list and in each order.
        var choice = keep(large, "choice " + where.sql() + where.values().stream().map(v -> v instanceof Object[] a ? Arrays.toString(a) : String.valueOf(v)).toList(), () -> choice(from, where, ask));
        long total = choice.total();
        boolean more = total > MOST;
        if (more && !ask.narrowed()) {
            total = ask.category() == null ? range.products() : range.categories().stream().filter(c -> c.id().equals(ask.category())).mapToLong(Category::products).findFirst().orElse(total);
            more = false;
        }
        var order = switch (String.valueOf(ask.sort())) {
            case "cheap" -> "l.low, l.product_id";
            case "dear" -> "l.low DESC NULLS LAST, l.product_id";
            case "name" -> "lower(l.name), l.product_id";
            case "new" -> "l.product_id DESC";
            case "stars" -> "l.stars DESC NULLS LAST, l.reviews DESC, l.product_id DESC";
            case "sold" -> "l.sold DESC, l.product_id DESC";
            default -> words == null ? "l.featured DESC, l.sold DESC, l.product_id DESC" : null;
        };
        int page = (int) Math.clamp(ask.page(), 0, Math.max(0, (Math.min(total, MOST) - 1) / SIZE));
        var rows = order != null ? db.fetch(CARD + where.sql() + " ORDER BY " + order + " LIMIT ? OFFSET ?", where.with(SIZE, page * SIZE)) : best(where, words, close ? ask.search().toLowerCase(java.util.Locale.ROOT) : null, SIZE, page * SIZE);
        return new Found(rows.map(r -> card(r, buyer)), Math.min(total, more ? MOST : total), more, close, choice.brands(), choice.facts());
    }

    /** The nearest first, and what sells well before what does not. Of a word that is almost everywhere, only the first thousands are compared. */
    private org.jooq.Result<org.jooq.Record> best(Where where, String words, String near, int most, int skip) {
        var score = near == null ? "ts_rank(l.words, to_tsquery('english', ?)) * (1 + ln(1 + l.sold) / 10) * CASE WHEN l.featured THEN 1.2 ELSE 1 END" : "platform.word_similarity(?, l.line)";
        var values = new ArrayList<Object>();
        values.add(near == null ? words : near);
        values.addAll(where.values());
        values.addAll(List.of(MOST, most, skip));
        return db.fetch("WITH best AS (SELECT l.product_id AS id, " + score + " AS score FROM website.listing_here l WHERE " + where.sql() + " LIMIT ?) "
                + CARD.replace("WHERE ", "JOIN (SELECT id, score FROM best ORDER BY score DESC, id DESC LIMIT ? OFFSET ?) b ON b.id = l.product_id ORDER BY b.score DESC, b.id DESC"), values.toArray());
    }

    private record Choices(long total, List<Brand> brands, List<Group> facts) {}

    private Choices choice(Where searched, Where where, Ask ask) {
        long total = db.fetchSingle("SELECT count(*) FROM (SELECT 1 FROM website.listing_here l WHERE " + where.sql() + " LIMIT ?) x", where.with(MOST + 1)).get(0, Long.class);
        var brands = new ArrayList<Brand>();
        var facts = new LinkedHashMap<String, List<Value>>();
        count(where, null, brands, facts);
        // Whoever chose one brand may want a second, so its list is counted as if none was chosen. The same for each fact.
        if (!ask.brands().isEmpty()) {
            brands.clear();
            count(narrow(searched, ask, ""), "", brands, facts);
        }
        for (var name : ask.facts().stream().map(Shop::nameOf).distinct().toList()) count(narrow(searched, ask, name), name, brands, facts);
        // A fact that is different for each product, such as a number of its own, is no help.
        var groups = facts.entrySet().stream().filter(g -> ask.facts().stream().anyMatch(f -> nameOf(f).equals(g.getKey())) || g.getValue().size() > 1 && g.getValue().stream().anyMatch(v -> v.products() > 1)).limit(6)
                .map(g -> new Group(g.getKey(), g.getValue().stream().limit(12).toList())).toList();
        return new Choices(total, List.copyOf(brands), groups);
    }

    /** @param only "" for the brands, a name for that fact, or null for everything */
    private void count(Where where, String only, List<Brand> brands, Map<String, List<Value>> facts) {
        var found = db.fetch("WITH hit AS MATERIALIZED (SELECT l.brand_id, l.facts FROM website.listing_here l WHERE " + where.sql() + " LIMIT ?), "
                + "b AS (SELECT brand_id, count(*)::int AS n FROM hit WHERE brand_id IS NOT NULL GROUP BY 1 ORDER BY 2 DESC, 1 LIMIT 30), f AS (SELECT fact, count(*)::int AS n FROM hit, unnest(hit.facts) fact GROUP BY 1 ORDER BY 2 DESC, 1 LIMIT 300) "
                + "SELECT b.brand_id, c.name, b.n FROM b JOIN catalogue.brand c ON c.id = b.brand_id AND c.archived_at IS NULL UNION ALL SELECT NULL, fact, n FROM f ORDER BY 3 DESC, 2", where.with(MOST));
        if (only != null && !only.isEmpty()) facts.remove(only);
        for (var r : found) {
            var name = r.get(1, String.class);
            int n = r.get(2, Integer.class);
            if (r.get(0) != null) {
                if (only == null || only.isEmpty()) brands.add(new Brand(r.get(0, UUID.class), name, n));
            } else if (only == null || nameOf(name).equals(only)) facts.computeIfAbsent(nameOf(name), x -> new ArrayList<>()).add(new Value(name.substring(name.indexOf('\t') + 1), n));
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T keep(boolean large, String about, java.util.function.Supplier<T> work) {
        if (!large) return work.get();
        var key = Actor.current().requireCompany() + " " + db.fetchSingle("SELECT website.this_site()").get(0) + " " + about;
        long now = System.nanoTime();
        var known = kept.get(key);
        if (known != null && known.until() - now > 0) return (T) known.value();
        var made = work.get();
        if (kept.size() > 5000) kept.clear();
        kept.put(key, new Kept(now + 60_000_000_000L, made));
        return made;
    }

    /** @param look FEATURED, NEWEST, POPULAR or CATEGORY */
    List<Card> some(String look, UUID category, int most) {
        listings.fresh();
        var where = here();
        if (look.equals("CATEGORY")) where = where.and("l.category_ids @> ARRAY[?::uuid]", category);
        if (look.equals("FEATURED")) where = where.and("l.featured");
        return db.fetch(CARD + where.sql() + " ORDER BY " + (look.equals("POPULAR") ? "l.sold DESC, " : "") + "l.product_id DESC LIMIT ?", where.with(most)).map(r -> card(r, null));
    }

    /** @param picture of what sells best in it */
    record Door(Category category, UUID picture) {}

    /** The categories at the top, those with the most first. */
    List<Door> doors(int most) {
        var all = categories();
        var ids = all.stream().map(Category::id).collect(java.util.stream.Collectors.toSet());
        var here = here();
        return all.stream().filter(c -> c.parent() == null || !ids.contains(c.parent())).sorted(java.util.Comparator.comparingInt(Category::products).reversed()).limit(most).map(c -> {
            var best = db.fetchOne("SELECT l.picture_id FROM website.listing_here l WHERE " + here.sql() + " AND l.category_ids @> ARRAY[?::uuid] AND l.picture_id IS NOT NULL ORDER BY l.featured DESC, l.sold DESC, l.product_id DESC LIMIT 1", here.with(c.id()));
            return new Door(c, best == null ? null : best.get(0, UUID.class));
        }).toList();
    }

    record Way(String name, boolean collect, BigDecimal charge, BigDecimal freeFrom, String takes) {}
    /** How things come to people, without looking at an address yet. */
    List<Way> ways() {
        return db.resultQuery("SELECT name, kind = 'COLLECT', charge, free_from, takes FROM website.delivery_way WHERE archived_at IS NULL ORDER BY sort, id LIMIT 3")
                .fetch(r -> new Way(r.get(0, String.class), r.get(1, Boolean.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, String.class)));
    }

    /** What somebody may mean who is still typing. */
    List<Card> guess(String search, int most) {
        var words = words(search);
        if (words.isEmpty()) return List.of();
        return best(here().and("l.words @@ to_tsquery('english', ?)", words), words, null, most, 0).map(r -> card(r, null));
    }

    /** Everything one seller has in the store. */
    List<Card> of(UUID seller, UUID buyer) {
        listings.fresh();
        var where = here().and("l.seller_id = ?::uuid", seller);
        return db.fetch(CARD + where.sql() + " ORDER BY l.featured DESC, l.name, l.product_id LIMIT 200", where.values().toArray()).map(r -> card(r, buyer));
    }

    List<Card> related(Product product, UUID buyer) {
        listings.fresh();
        var here = here();
        var chosen = db.fetch(CARD + here.sql() + " AND l.product_id IN (SELECT product_id FROM website.related_product WHERE parent_id = ?::uuid) ORDER BY (SELECT min(position) FROM website.related_product WHERE parent_id = ?::uuid AND product_id = l.product_id) LIMIT 4", here.with(product.id(), product.id()));
        if (chosen.isEmpty()) chosen = db.fetch(CARD + here.sql() + " AND l.item_id IN (SELECT other_id FROM catalogue.bought_together WHERE item_id = ?::uuid) ORDER BY (SELECT place FROM catalogue.bought_together WHERE item_id = ?::uuid AND other_id = l.item_id) LIMIT 4", here.with(product.item(), product.item()));
        // Without chosen ones, others of the same category help people who look around, then those of the category around it.
        if (chosen.isEmpty() && product.category() != null) {
            chosen = beside(here, product, product.category(), List.of(), 4);
            var up = db.fetchOne("SELECT parent_id FROM catalogue.category WHERE id = ?::uuid AND parent_id IS NOT NULL", product.category());
            if (chosen.size() < 4 && up != null) chosen.addAll(beside(here, product, up.get(0, UUID.class), chosen.getValues(0, UUID.class), 4 - chosen.size()));
        }
        return chosen.map(r -> card(r, buyer));
    }

    private org.jooq.Result<org.jooq.Record> beside(Where here, Product product, UUID category, List<UUID> not, int most) {
        return db.fetch(CARD + here.sql() + " AND l.category_ids @> ARRAY[?::uuid] AND l.product_id <> ALL(?::uuid[]) ORDER BY l.featured DESC, l.sold DESC, l.product_id DESC LIMIT ?", here.with(category, java.util.stream.Stream.concat(not.stream(), java.util.stream.Stream.of(product.id())).toArray(UUID[]::new), most));
    }

    /** How much there is, and the categories that have something to sell, inside them or further down. */
    Range range() {
        listings.fresh();
        return keep(db.fetchSingle("SELECT count(*)::int FROM (SELECT 1 FROM website.listing_here LIMIT ?) x", LARGE + 1).get(0, Integer.class) > LARGE, "range", () -> {
            var here = here();
            var all = db.resultQuery("WITH n AS MATERIALIZED (SELECT l.category_ids, count(*)::int AS n FROM website.listing_here l WHERE " + here.sql() + " GROUP BY 1) "
                    + "SELECT c.id, c.parent_id, c.name, a.address, sum(n.n)::int FROM n CROSS JOIN unnest(n.category_ids) x JOIN catalogue.category c ON c.id = x JOIN website.category_address a ON a.category_id = c.id WHERE c.archived_at IS NULL GROUP BY 1, 2, 3, 4 ORDER BY c.name, c.id", here.values().toArray())
                    .fetch(r -> new Category(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class)));
            return new Range(db.fetchSingle("SELECT count(*) FROM website.listing_here l WHERE " + here.sql(), here.values().toArray()).get(0, Long.class), List.copyOf(all));
        });
    }

    List<Category> categories() { return range().categories(); }

    /** The products for search engines, a part of them at a time. */
    org.jooq.Result<org.jooq.Record> addresses(int most, int skip) {
        var here = here();
        return db.fetch("SELECT x.address, p.updated_at::date FROM (SELECT l.product_id, l.address FROM website.listing_here l WHERE " + here.sql() + " ORDER BY l.product_id LIMIT ? OFFSET ?) x JOIN website.product p ON p.id = x.product_id", here.with(most, skip));
    }

    /** Google and Facebook refuse a product without a picture or a price. */
    private static final String FOR_OTHERS = "l.picture_id IS NOT NULL AND l.low > 0";

    long forOthers() {
        listings.fresh();
        var where = here().and(FOR_OTHERS);
        return db.fetchSingle("SELECT count(*) FROM website.listing_here l WHERE " + where.sql(), where.values().toArray()).get(0, Long.class);
    }

    UUID[] forOthers(int most, int skip) {
        listings.fresh();
        var where = here().and(FOR_OTHERS);
        return db.fetch("SELECT l.product_id FROM website.listing_here l WHERE " + where.sql() + " ORDER BY l.product_id LIMIT ? OFFSET ?", where.with(most, skip)).getValues(0, UUID.class).toArray(UUID[]::new);
    }

    /** Every category gets a web address the first time one of its products is online. It stays the same when the name changes. */
    void addresses(UUID category) {
        for (var id : items.categoryAndAbove(category)) {
            if (db.fetchOne("SELECT 1 FROM website.category_address WHERE category_id = ?::uuid LIMIT 1", id) != null) continue;
            var plain = Words.address(db.fetchSingle("SELECT name FROM catalogue.category WHERE id = ?::uuid", id).get(0, String.class));
            var address = plain.isEmpty() ? "category" : plain;
            for (int n = 2; db.execute("INSERT INTO website.category_address (company_id, category_id, address) VALUES (?::uuid, ?::uuid, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), id, address) == 0; n++) {
                if (db.fetchOne("SELECT 1 FROM website.category_address WHERE category_id = ?::uuid LIMIT 1", id) != null) break;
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
