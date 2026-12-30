package com.modulyard.website.internal;

import com.modulyard.platform.Company;
import com.modulyard.website.internal.Sites.Site;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** All products in the form that Google Merchant Center reads, and Facebook, Instagram and others too. It says only what the store itself shows. */
@Component
class ProductList {

    /** Products in one file. A large store gets several, so none becomes too big to make. */
    static final int IN_ONE = 10_000;

    private record Text(UUID product, String address, String name, String about, UUID[] pictures, String brand, String category, String[] facts, String[] options, String variant, String barcode, boolean many) {}

    private final DSLContext db;
    private final Shop shop;
    private final Listings listings;
    private final Sites sites;
    private final Company.Current companies;

    ProductList(DSLContext db, Shop shop, Listings listings, Sites sites, Company.Current companies) {
        this.db = db;
        this.shop = shop;
        this.listings = listings;
        this.sites = sites;
        this.companies = companies;
    }

    static boolean open(Site site) { return site.feed() && site.shop() && !site.closed(); }

    int files() { return (int) Math.max(1, (shop.forOthers() + IN_ONE - 1) / IN_ONE); }

    /** How many products are in the store but not in the list, as they have no picture or no price. */
    long leftOut() { return Math.max(0, shop.range().products() - shop.forOthers()); }

    List<String> addresses(Site site) {
        var all = new ArrayList<String>();
        for (int n = 1; n <= files(); n++) all.add(sites.url(site) + (n == 1 ? "/products.xml" : "/products-" + n + ".xml"));
        return all;
    }

    /** @param file from 1 */
    Html make(Site site, int file) {
        var url = sites.url(site);
        var currency = companies.get().currencyCode();
        var offers = listings.offers(shop.forOthers(IN_ONE, (file - 1) * IN_ONE));
        var texts = texts(offers.stream().map(Listings.Offer::item).toArray(UUID[]::new));
        var all = new ArrayList<Html>();
        for (var o : offers) {
            var t = texts.get(o.item());
            if (t != null && o.price().signum() > 0) all.add(one(o, t, url, currency));
        }
        return Html.of("<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\" xmlns:g=\"http://base.google.com/ns/1.0\"><channel><title>{}</title><link>{}</link><description>{}</description>{}</channel></rss>", clean(site.name(), 150), url,
                clean(site.description() == null ? "Products of " + site.name() : site.description(), 1000), all);
    }

    private Map<UUID, Text> texts(UUID[] items) {
        var found = new HashMap<UUID, Text>();
        for (var r : db.fetch("""
                SELECT x.id, l.product_id, l.address, l.name, coalesce(nullif(p.about, ''), p.summary), p.pictures, b.name,
                       (SELECT string_agg(c.name, ' > ' ORDER BY k.n DESC) FROM unnest(l.category_ids) WITH ORDINALITY k (id, n) JOIN catalogue.category c ON c.id = k.id),
                       l.facts, (SELECT array_agg(o.name ORDER BY o.position) FROM catalogue.item_option o WHERE o.parent_id = l.item_id), x.variant, x.barcode, x.id <> l.item_id
                  FROM catalogue.item x JOIN website.listing_here l ON l.item_id = coalesce(x.variant_of_id, x.id) JOIN website.product p ON p.id = l.product_id LEFT JOIN catalogue.brand b ON b.id = l.brand_id
                 WHERE x.id = ANY(?::uuid[])""", (Object) items))
            found.put(r.get(0, UUID.class), new Text(r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID[].class), r.get(6, String.class), r.get(7, String.class), r.get(8, String[].class), r.get(9, String[].class),
                    r.get(10, String.class), r.get(11, String.class), r.get(12, Boolean.class)));
        return found;
    }

    private static Html one(Listings.Offer o, Text t, String url, String currency) {
        var facts = new HashMap<String, String>();
        // Facts of the product count for all its variants, unless there are several values of one.
        for (var fact : t.facts()) {
            int tab = fact.indexOf('\t');
            facts.merge(fact.substring(0, tab).toLowerCase(Locale.ROOT), fact.substring(tab + 1), (a, b) -> "");
        }
        var chosen = t.many() && t.options() != null && t.variant() != null ? t.variant().split(", ") : new String[0];
        // A choice with a comma in it would move the others, so then nothing is said.
        if (chosen.length > 0 && chosen.length == t.options().length) for (int i = 0; i < chosen.length; i++) facts.put(t.options()[i].strip().toLowerCase(Locale.ROOT), chosen[i]);
        var gtin = gtin(t.barcode());
        var stock = o.stock();
        // A thing on order without a day cannot be told as such, and "in stock" would not be true.
        var there = stock.comesOn() != null ? "preorder" : stock.can() && !stock.later() ? "in_stock" : "out_of_stock";
        boolean less = o.own() != null && o.own().compareTo(o.price()) > 0;
        var name = t.many() && t.variant() != null ? t.name() + ", " + t.variant() : t.name();
        var more = new ArrayList<Html>();
        for (int i = 1; i < t.pictures().length && i <= 10; i++) more.add(Html.of("<g:additional_image_link>{}/picture/{}</g:additional_image_link>", url, t.pictures()[i]));
        return Html.of("""
                <item><g:id>{}</g:id><g:title>{}</g:title><g:description>{}</g:description><g:link>{}/product/{}{}</g:link><g:image_link>{}/picture/{}</g:image_link>{}<g:availability>{}</g:availability>{}<g:price>{}</g:price>{}<g:condition>{}</g:condition>{}{}{}{}{}{}{}</item>""",
                o.item(), clean(name, 150), clean(t.about() == null ? name : t.about(), 5000), url, t.address(), t.many() ? "?item=" + o.item() : "", url, t.pictures()[0], more, there,
                stock.comesOn() == null ? Html.NONE : Html.of("<g:availability_date>{}T00:00Z</g:availability_date>", stock.comesOn()), money(less ? o.own() : o.price(), currency), less ? Html.of("<g:sale_price>{}</g:sale_price>", money(o.price(), currency)) : Html.NONE,
                condition(facts.get("condition")), Html.when(clean(t.brand(), 70), "<g:brand>{}</g:brand>"), Html.when(gtin, "<g:gtin>{}</g:gtin>"), gtin == null ? Html.of("<g:identifier_exists>no</g:identifier_exists>") : Html.NONE,
                t.many() ? Html.of("<g:item_group_id>{}</g:item_group_id>", t.product()) : Html.NONE, Html.when(clean(t.category(), 750), "<g:product_type>{}</g:product_type>"), word(facts, "color", "colour", "color"), word(facts, "size", "size"));
    }

    private static Html word(Map<String, String> facts, String tag, String... names) {
        for (var name : names) if (facts.get(name) != null && !facts.get(name).isBlank()) return tag.equals("color") ? Html.of("<g:color>{}</g:color>", clean(facts.get(name), 100)) : Html.of("<g:size>{}</g:size>", clean(facts.get(name), 100));
        return Html.NONE;
    }

    private static String condition(String said) {
        var word = said == null ? "" : said.toLowerCase(Locale.ROOT);
        return word.contains("refurbished") ? "refurbished" : word.contains("used") && !word.contains("unused") || word.contains("second hand") || word.contains("second-hand") ? "used" : "new";
    }

    private static String money(BigDecimal amount, String currency) { return amount.setScale(Company.decimals(currency), java.math.RoundingMode.HALF_UP).toPlainString() + " " + currency; }

    /** Signs that XML forbids would spoil the whole file. */
    private static String clean(String text, int most) { return text == null ? null : Words.start(text.replaceAll("[^\\x09\\x0A\\x0D\\x20-\\uD7FF\\uE000-\\uFFFD\\x{10000}-\\x{10FFFF}]", ""), most); }

    /** Only a real, worldwide barcode with a right last digit. Those that begin with 2 are made by a shop for itself. */
    static String gtin(String code) {
        if (code == null || !code.matches("[0-9]{8}|[0-9]{12,14}")) return null;
        var long14 = "0".repeat(14 - code.length()) + code;
        if (code.length() > 8 && (long14.charAt(1) == '2' || long14.startsWith("002") || long14.startsWith("004")) || code.length() == 8 && (code.startsWith("0") || code.startsWith("2"))) return null;
        int sum = 0;
        for (int i = 0; i < 13; i++) sum += (long14.charAt(i) - '0') * (i % 2 == 0 ? 3 : 1);
        return (10 - sum % 10) % 10 == long14.charAt(13) - '0' ? code : null;
    }
}
