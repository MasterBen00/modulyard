package com.modulyard.website.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Rec;
import com.modulyard.sales.OrderDesk;
import com.modulyard.website.internal.Basket.Cart;
import com.modulyard.website.internal.Basket.Sum;
import com.modulyard.website.internal.Shop.Ask;
import com.modulyard.website.internal.Shop.Card;
import com.modulyard.website.internal.Shop.Category;
import com.modulyard.website.internal.Shop.Found;
import com.modulyard.website.internal.Shop.Product;
import com.modulyard.website.internal.Shop.Stock;
import com.modulyard.website.internal.Sites.Site;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** The pages of the store. Everything works without scripts: each button is an ordinary form. */
@Component
class ShopPages {

    /** What somebody typed that was not right, by field; "" is for the whole form. */
    record Wrong(Map<String, String> fields, Map<String, String> typed) {
        static final Wrong NOTHING = new Wrong(Map.of(), Map.of());
        String value(String field, String known) { return typed.containsKey(field) ? typed.get(field) : known == null ? "" : known; }
        Html say(String field) { return fields.containsKey(field) ? Html.of("<p class=\"wrong\" id=\"{}-wrong\">{}</p>", field, fields.get(field)) : Html.NONE; }
        Html mark(String field) { return fields.containsKey(field) ? Html.of(" aria-invalid=\"true\" aria-describedby=\"{}-wrong\"", field) : Html.NONE; }
        Html top() { return fields.isEmpty() ? Html.NONE : Html.of("<div class=\"say bad\" role=\"alert\">{}</div>", fields.getOrDefault("", "Please check the marked fields.")); }
    }

    private static final Map<String, String> SORTS = new java.util.LinkedHashMap<>();
    static {
        SORTS.put("", "Our choice");
        SORTS.put("sold", "Best selling first");
        SORTS.put("new", "Newest first");
        SORTS.put("cheap", "Lowest price first");
        SORTS.put("dear", "Highest price first");
        SORTS.put("stars", "Best reviews first");
        SORTS.put("name", "By name");
    }
    static final Map<String, String> PAY = Map.of("CASH", "Cash", "BANK", "Bank transfer", "TEST", "Test payment", "CARD", "Card or other online payment", "ACCOUNT", "By invoice");

    private final Shop shop;
    private final Company.Current companies;
    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.accounting.OnlinePayments> online;

    ShopPages(Shop shop, Company.Current companies, org.springframework.beans.factory.ObjectProvider<com.modulyard.accounting.OnlinePayments> online) {
        this.online = online;
        this.shop = shop;
        this.companies = companies;
    }

    // ---- looking around

    /** @param sizes how wide it is shown, so a phone does not load a picture made for a large screen */
    private static Html shot(String picture, String name, boolean eager, String sizes) {
        return picture == null ? Html.of("<div class=\"shot\" aria-hidden=\"true\">{}</div>", name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.ROOT))
                : Html.of("<div class=\"shot\"><img src=\"{}?w=400\" srcset=\"{}?w=400 400w, {}?w=800 800w, {}?w=1600 1600w\" sizes=\"{}\" alt=\"{}\"{}></div>", picture, picture, picture, picture, sizes, name, eager ? Html.of(" fetchpriority=\"high\"") : Html.of(" loading=\"lazy\""));
    }
    private static final String IN_LIST = "(max-width: 760px) 46vw, 280px", SMALL = "110px", LARGE = "(max-width: 860px) 94vw, 600px";
    private static Html shot(String picture, String name, boolean eager) { return shot(picture, name, eager, eager ? LARGE : SMALL); }

    private Html stock(Stock stock) {
        if (stock.comesOn() != null) return Html.of("<p class=\"stock\">Order ahead, it comes on {}</p>", shop.date(stock.comesOn()));
        if (stock.later()) return Html.of("<p class=\"stock\">Sent as soon as we have it</p>");
        if (!stock.can()) return Html.of("<p class=\"stock out\">Sold out</p>");
        return stock.left() == null ? Html.NONE : Html.of("<p class=\"stock\">Only {} left</p>", companies.get().number(stock.left()));
    }

    private Html price(BigDecimal price, BigDecimal was, boolean from) {
        if (price == null) return Html.NONE;
        return Html.of("<p class=\"price{}\">{}<span>{}</span>{}</p>", was == null ? "" : " less", from ? "from " : "", shop.money(price), was == null ? Html.NONE : Html.of(" <span class=\"was\"><span class=\"skip\">before </span>{}</span>", shop.money(was)));
    }

    Html cards(List<Card> cards, Site site, String pictures) { return cards(cards, site, pictures, true); }

    /** @param priced false where everybody can look and prices are only for business customers */
    Html cards(List<Card> cards, Site site, String pictures, boolean priced) {
        if (cards.isEmpty()) return Html.NONE;
        return Html.of("<ul class=\"cards\">{}</ul>", cards.stream().map(c -> Html.of("<li class=\"card\">{}{}<h3><a href=\"{}/product/{}\">{}</a></h3>{}{}{}</li>", shot(c.picture() == null ? null : pictures + c.picture(), c.name(), false, IN_LIST),
                priced && c.was() != null ? Html.of("<span class=\"badge\">-{}%</span>", BigDecimal.ONE.subtract(c.price().divide(c.was(), 4, java.math.RoundingMode.HALF_UP)).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).max(BigDecimal.ONE)) : Html.NONE,
                site.base(), c.address(), c.name(), c.reviews() == 0 ? Html.NONE : Html.of("<p class=\"rated\">{} <span class=\"muted\">({})</span></p>", stars(c.stars()), c.reviews()), priced ? price(c.price(), c.was(), c.from()) : Html.NONE, priced ? stock(c.stock()) : Html.NONE)).toList());
    }

    /** What the search field suggests while somebody types. */
    record Guess(String name, String address, String price, String picture) {}
    List<Guess> guesses(Site site, String search) {
        return shop.guess(search, 6).stream().map(c -> new Guess(c.name(), site.base() + "/product/" + c.address(), c.price() == null || site.closed() ? null : (c.from() ? "from " : "") + shop.money(c.price()), c.picture() == null ? null : site.base() + "/picture/" + c.picture() + "?w=400")).toList();
    }

    /** Large doors to the categories, for the first page. */
    Html doors(Site site, String pictures, int most) {
        var doors = shop.doors(most);
        return doors.isEmpty() ? Html.NONE : Html.of("<ul class=\"doors\">{}</ul>", doors.stream().map(d -> Html.of("<li>{}<h3><a href=\"{}/shop/{}\">{}</a></h3><p class=\"muted\">{}</p></li>", shot(d.picture() == null ? null : pictures + d.picture(), d.category().name(), false, IN_LIST),
                site.base(), d.category().address(), d.category().name(), many(d.category().products()))).toList());
    }

    private String many(long products) { return products == 1 ? "1 product" : companies.get().number(BigDecimal.valueOf(products)) + " products"; }

    private static String word(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8); }
    /** A fact as it stands in an address: "Colour:Red". */
    private static String shown(String fact) { return fact.replaceFirst("\t", ":"); }

    private static String with(String path, Ask ask, int page) {
        var parts = new ArrayList<String>();
        if (ask.search() != null) parts.add("q=" + word(ask.search()));
        for (var b : ask.brands()) parts.add("brand=" + b);
        for (var f : ask.facts()) parts.add("f=" + word(shown(f)));
        if (ask.least() != null) parts.add("least=" + ask.least().toPlainString());
        if (ask.most() != null) parts.add("most=" + ask.most().toPlainString());
        if (ask.inStock()) parts.add("stock=1");
        if (ask.sort() != null) parts.add("sort=" + ask.sort());
        if (page > 0) parts.add("page=" + (page + 1));
        return path + (parts.isEmpty() ? "" : "?" + String.join("&", parts));
    }

    private static <T> List<T> without(List<T> all, T one) { return all.stream().filter(x -> !x.equals(one)).toList(); }
    private static Html hidden(String name, Object value) { return Html.of("<input type=\"hidden\" name=\"{}\" value=\"{}\">", name, value); }
    private Html tick(String name, String value, String title, int products, boolean on) {
        return Html.of("<li><label><input type=\"checkbox\" name=\"{}\" value=\"{}\"{}> <span>{}</span> <small>{}</small></label></li>", name, value, on ? Html.of(" checked") : Html.NONE, title, companies.get().number(BigDecimal.valueOf(products)));
    }

    /** What was chosen, each with a way to take it back. */
    private Html chosen(String path, Ask a, Found found) {
        var out = new ArrayList<Html>();
        java.util.function.BiConsumer<String, Ask> add = (title, rest) -> out.add(Html.of("<li><a href=\"{}\"><span class=\"skip\">Take away </span>{} <span aria-hidden=\"true\">&times;</span></a></li>", with(path, rest, 0), title));
        for (var b : a.brands()) add.accept(found.brands().stream().filter(x -> x.id().equals(b)).map(Shop.Brand::name).findFirst().orElse("Brand"), new Ask(a.search(), a.category(), without(a.brands(), b), a.facts(), a.least(), a.most(), a.inStock(), a.sort(), 0));
        for (var f : a.facts()) add.accept(f.replaceFirst("\t", ": "), new Ask(a.search(), a.category(), a.brands(), without(a.facts(), f), a.least(), a.most(), a.inStock(), a.sort(), 0));
        if (a.least() != null || a.most() != null) add.accept(a.least() == null ? "Up to " + shop.money(a.most()) : a.most() == null ? "From " + shop.money(a.least()) : shop.money(a.least()) + " to " + shop.money(a.most()), new Ask(a.search(), a.category(), a.brands(), a.facts(), null, null, a.inStock(), a.sort(), 0));
        if (a.inStock()) add.accept("In stock", new Ask(a.search(), a.category(), a.brands(), a.facts(), a.least(), a.most(), false, a.sort(), 0));
        if (out.isEmpty()) return Html.NONE;
        return Html.of("<ul class=\"chosen\" aria-label=\"Chosen filters\">{}<li><a class=\"clear\" href=\"{}\">Clear all</a></li></ul>", out, with(path, new Ask(a.search(), a.category(), List.of(), List.of(), null, null, false, a.sort(), 0), 0));
    }

    /** First, last and those around this one. */
    private static Html turn(String path, Ask ask, long pages, int now) {
        if (pages <= 1) return Html.NONE;
        var out = new ArrayList<Html>();
        long before = -1;
        for (long n = 0; n < pages; n++) {
            if (n != 0 && n != pages - 1 && Math.abs(n - now) > 1) continue;
            if (n - before > 1) out.add(Html.of("<li aria-hidden=\"true\">&hellip;</li>"));
            out.add(n == now ? Html.of("<li><span aria-current=\"page\"><span class=\"skip\">Page </span>{}</span></li>", n + 1) : Html.of("<li><a href=\"{}\"><span class=\"skip\">Page </span>{}</a></li>", with(path, ask, (int) n), n + 1));
            before = n;
        }
        return Html.of("<nav class=\"pages\" aria-label=\"Pages\">{}<ul>{}</ul>{}</nav>", now > 0 ? Html.of("<a class=\"button plain\" rel=\"prev\" href=\"{}\">Back</a>", with(path, ask, now - 1)) : Html.NONE, out, now + 1 < pages ? Html.of("<a class=\"button plain\" rel=\"next\" href=\"{}\">Next</a>", with(path, ask, now + 1)) : Html.NONE);
    }

    Html list(Site site, String pictures, List<Category> categories, Category here, Ask ask, Found found) {
        var base = site.base();
        var path = base + "/shop" + (here == null ? "" : "/" + here.address());
        int now = (int) Math.clamp(ask.page(), 0, Math.max(0, found.pages() - 1));
        var kept = new ArrayList<Html>();
        if (ask.search() != null) kept.add(hidden("q", ask.search()));
        var all = new ArrayList<>(kept);
        for (var b : ask.brands()) all.add(hidden("brand", b));
        for (var f : ask.facts()) all.add(hidden("f", shown(f)));
        if (ask.least() != null) all.add(hidden("least", ask.least().toPlainString()));
        if (ask.most() != null) all.add(hidden("most", ask.most().toPlainString()));
        if (ask.inStock()) all.add(hidden("stock", 1));
        if (ask.sort() != null) kept.add(hidden("sort", ask.sort()));
        var sorts = SORTS.entrySet().stream().map(s -> Html.of("<option value=\"{}\"{}>{}</option>", s.getKey(), s.getKey().equals(ask.sort() == null ? "" : ask.sort()) ? Html.of(" selected") : Html.NONE, s.getKey().isEmpty() && ask.search() != null ? "Best match first" : s.getValue())).toList();
        var groups = new ArrayList<Html>();
        if (found.brands().size() > 1 || !ask.brands().isEmpty()) groups.add(group("Brand", found.brands().stream().map(b -> tick("brand", b.id().toString(), b.name(), b.products(), ask.brands().contains(b.id()))).toList(), true));
        int n = 0;
        for (var g : found.facts()) groups.add(group(g.name(), g.values().stream().map(v -> tick("f", g.name() + ":" + v.name(), v.name(), v.products(), ask.facts().contains(g.name() + "\t" + v.name()))).toList(), n++ < 3 || ask.facts().stream().anyMatch(f -> f.startsWith(g.name() + "\t"))));
        var title = ask.search() != null ? "Results for \"" + ask.search() + "\"" : here == null ? "All products" : here.name();
        return Html.of("""
                <div class="wide head">{}<h1>{}</h1>{}</div><div class="wide shop"><aside class="filters" aria-label="Find products"><details open data-small><summary>Filters</summary>{}
                <form method="get" action="{}" data-now>{}{}<fieldset><legend>Price</legend><div class="two"><div><label for="least">From</label><input id="least" name="least" inputmode="decimal" value="{}"></div><div><label for="most">To</label><input id="most" name="most" inputmode="decimal" value="{}"></div></div></fieldset>
                <label class="pick"><input type="checkbox" name="stock" value="1"{}> <span>Only what is in stock</span></label><button class="button plain">Show these</button></form></details></aside>
                <section aria-label="Products"><div class="bar"><p>{}</p><form method="get" action="{}">{}<label for="sort">Sort</label><select id="sort" name="sort" data-go>{}</select><button class="button plain">Sort</button></form></div>{}{}{}</section></div>""",
                crumbs(site, categories, here), title, found.close() && found.total() > 0 ? Html.of("<p>We found nothing with exactly these words. This comes closest.</p>") : Html.NONE, inside(site, categories, here),
                path, kept, groups, ask.least() == null ? "" : ask.least().toPlainString(), ask.most() == null ? "" : ask.most().toPlainString(),
                ask.inStock() ? Html.of(" checked") : Html.NONE, found.more() ? "More than " + many(found.total()) : many(found.total()), path, all, sorts, chosen(path, ask, found),
                found.cards().isEmpty() ? Html.of("<div class=\"nothing\"><h2>Nothing was found</h2><p>Try fewer words or fewer filters.</p><p><a class=\"button\" href=\"{}/shop\">See everything</a></p></div>", base) : cards(found.cards(), site, pictures), turn(path, ask, found.pages(), now));
    }

    private static Html group(String title, List<Html> ticks, boolean open) { return Html.of("<details class=\"group\"{}><summary>{}</summary><ul>{}</ul></details>", open ? Html.of(" open") : Html.NONE, title, ticks); }

    /** The way up and what is inside this category. A store with hundreds of them stays easy to read. */
    private Html inside(Site site, List<Category> all, Category here) {
        var ids = all.stream().map(Category::id).collect(java.util.stream.Collectors.toSet());
        var under = all.stream().filter(c -> here == null ? c.parent() == null || !ids.contains(c.parent()) : here.id().equals(c.parent())).toList();
        // At the end of a branch, those beside it are more useful than nothing.
        if (under.isEmpty() && here != null && here.parent() != null) under = all.stream().filter(c -> here.parent().equals(c.parent())).toList();
        if (under.isEmpty()) return Html.NONE;
        return Html.of("<nav aria-label=\"Categories\"><h2>Categories</h2><ul>{}{}</ul></nav>", here == null ? Html.NONE : Html.of("<li><a href=\"{}/shop\">All products</a></li>", site.base()),
                under.stream().map(c -> Html.of("<li><a href=\"{}/shop/{}\"{}>{} <small>{}</small></a></li>", site.base(), c.address(), here != null && here.id().equals(c.id()) ? Html.of(" aria-current=\"page\"") : Html.NONE, c.name(), companies.get().number(BigDecimal.valueOf(c.products())))).toList());
    }

    private static Html crumbs(Site site, List<Category> all, Category here) {
        if (here == null) return Html.NONE;
        var way = new ArrayList<Html>();
        var at = here.parent();
        for (int n = 0; at != null && n < 20; n++) {
            var id = at;
            var c = all.stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
            if (c == null) break;
            way.addFirst(Html.of(" / <a href=\"{}/shop/{}\">{}</a>", site.base(), c.address(), c.name()));
            at = c.parent();
        }
        return Html.of("<nav class=\"crumbs\" aria-label=\"Where you are\"><a href=\"{}/shop\">Shop</a>{} / <span aria-current=\"page\">{}</span></nav>", site.base(), way, here.name());
    }

    Html product(Site site, String pictures, List<Category> categories, Market.Seller seller, Product p, UUID wanted, List<Card> related, List<ProductQuestions.Fact> facts, Opinions.Reviews reviews, String wrong, Html remember) {
        var base = site.base();
        var many = p.choices().size() > 1 || !p.choices().isEmpty() && p.choices().getFirst().title() != null;
        // A link from outside can lead to one variant, and then its price must stand there.
        var asked = p.choices().stream().filter(c -> c.item().equals(wanted) && c.title() != null).findFirst().orElse(null);
        var first = asked != null && asked.stock().can() ? asked : p.choices().stream().filter(c -> c.stock().can()).findFirst().orElse(p.choices().isEmpty() ? null : p.choices().getFirst());
        Html buy;
        if (first == null) buy = Html.of("<p>This cannot be ordered online. Please contact us.</p>");
        else {
            var can = p.choices().stream().anyMatch(c -> c.stock().can());
            var lowest = p.choices().stream().map(Shop.Choice::price).min(BigDecimal::compareTo).orElseThrow();
            var differs = p.choices().stream().anyMatch(c -> c.price().compareTo(lowest) != 0);
            boolean few = p.choices().size() <= 12;
            var choose = many && few ? Html.of("<fieldset class=\"choice\"><legend>Choose</legend>{}</fieldset>", p.choices().stream().map(c -> Html.of("<label><input type=\"radio\" name=\"item\" value=\"{}\"{}{} required><span>{}{}{}</span></label>", c.item(), c == first ? Html.of(" checked") : Html.NONE, c.stock().can() ? Html.NONE : Html.of(" disabled"), c.title(),
                    differs ? Html.of(" <small>{}</small>", shop.money(c.price())) : Html.NONE, c.stock().can() ? Html.NONE : Html.of(" <small>sold out</small>"))).toList()) : !many ? Html.of("<input type=\"hidden\" name=\"item\" value=\"{}\">", first.item()) : Html.of("<label for=\"item\">Choose</label><select id=\"item\" name=\"item\">{}</select>", p.choices().stream()
                    .map(c -> Html.of("<option value=\"{}\"{}{}>{}{}{}</option>", c.item(), c == first ? Html.of(" selected") : Html.NONE, c.stock().can() ? Html.NONE : Html.of(" disabled"), c.title(), differs ? ", " + shop.money(c.price()) : "", c.stock().can() ? "" : " (sold out)")).toList());
            var step = p.decimals() == 0 ? "1" : BigDecimal.ONE.movePointLeft(p.decimals()).toPlainString();
            buy = Html.of("{}{}<form class=\"form\" method=\"post\" action=\"{}/basket\">{}<div class=\"buy\"><div class=\"amount\"><label for=\"quantity\">Number{}</label><input id=\"quantity\" name=\"quantity\" type=\"number\" min=\"{}\" step=\"{}\" value=\"1\" required></div><button class=\"button\"{}>{}</button></div></form>",
                    price(asked != null ? asked.price() : differs ? lowest : first.price(), asked != null ? asked.was() : differs ? null : first.was(), asked == null && differs), many ? Html.NONE : stock(first.stock()), base, choose, p.decimals() == 0 ? "" : " (" + p.unit() + ")", step, step, can ? Html.NONE : Html.of(" disabled"), can ? "Put in basket" : "Sold out");
        }
        var here = categories.stream().filter(c -> c.id().equals(p.category())).findFirst().orElse(null);
        var shots = p.pictures().size() < 2 ? List.<Html>of() : p.pictures().stream().map(x -> Html.of("<a href=\"{}\">{}</a>", pictures + x, shot(pictures + x, p.name(), false))).toList();
        return Html.of("""
                <div class="wide head">{}</div><div class="wide product"><div class="shots" data-shots>{}{}</div><div class="side">{}{}<h1>{}</h1>{}{}{}{}{}
                <dl class="facts">{}{}{}</dl></div></div>{}{}""",
                here == null ? Html.NONE : crumbs(site, categories, here), shot(p.pictures().isEmpty() ? null : pictures + p.pictures().getFirst(), p.name(), true), shots.isEmpty() ? Html.NONE : Html.of("<div class=\"more\">{}</div>", shots),
                Html.when(wrong, "<div class=\"say bad\" role=\"alert\">{}</div>"), Html.when(p.brand(), "<p class=\"kicker\">{}</p>"), p.name(), reviews.count() == 0 ? Html.NONE : Html.of("<p class=\"rated\"><a href=\"#reviews\">{} {} from {} {}</a></p>", stars(reviews.average()), reviews.average(), reviews.count(), reviews.count() == 1 ? "review" : "reviews"), Html.join(Html.when(p.summary(), "<p>{}</p>"), seller == null ? Html.NONE : Html.of("<p>From <a href=\"{}/seller/{}\">{}</a>, who also sends it.</p>", base, seller.address(), seller.name())), Html.join(buy, remember), site.taxIncluded() ? Html.NONE : Html.of("<p class=\"muted\">Prices are without tax. Tax is added at the checkout.</p>"), promises(site),
                facts.stream().map(f -> Html.of("<div><dt>{}</dt><dd>{}</dd></div>", f.name(), f.value())).toList(), Html.when(p.brand(), "<div><dt>Brand</dt><dd>{}</dd></div>"), Html.when(p.code(), "<div><dt>Code</dt><dd>{}</dd></div>"),
                p.about() == null ? Html.NONE : Html.of("<section class=\"wide part\"><div class=\"text\"><h2>About this product</h2>{}</div></section>", Words.rich(p.about(), base)),
                related.isEmpty() ? Html.NONE : Html.of("<section class=\"wide part\"><h2>You may also like</h2>{}<details class=\"coupon\"><summary>Compare with this one</summary><form class=\"form\" method=\"get\" action=\"{}/compare\"><input type=\"hidden\" name=\"p\" value=\"{}\">{}<button class=\"button plain\">Compare</button></form></details></section>", cards(related, site, pictures), base, p.address(),
                        related.stream().limit(MOST_COMPARED - 1).map(c -> Html.of("<label class=\"pick\"><input type=\"checkbox\" name=\"p\" value=\"{}\"{}> <span>{}</span></label>", c.address(), c == related.getFirst() ? Html.of(" checked") : Html.NONE, c.name())).toList()));
    }

    /** What people ask before they buy: how it comes, what that costs, and whether it can go back. */
    private Html promises(Site site) {
        var all = new ArrayList<Html>();
        for (var w : shop.ways()) all.add(Html.of("<li><strong>{}</strong>{}</li>", w.name(), w.collect() ? Html.when(w.takes(), " {}") : Html.of(" {}{}{}", w.charge().signum() == 0 ? "free" : shop.money(w.charge()), w.freeFrom() == null || w.charge().signum() == 0 ? "" : ", free from " + shop.money(w.freeFrom()), w.takes() == null ? "" : ". " + w.takes())));
        if (site.returnDays() > 0) all.add(Html.of("<li><strong>Sending back</strong> within {} days</li>", site.returnDays()));
        return all.isEmpty() ? Html.NONE : Html.of("<ul class=\"promises\">{}</ul>", all);
    }

    static final int MOST_COMPARED = 4;

    /** Products beside each other. @param facts of each product, in the same order */
    Html compare(Site site, String pictures, List<Product> products, List<List<ProductQuestions.Fact>> facts) {
        if (products.size() < 2) return Html.of("<div class=\"narrow part center\"><h1>Compare</h1><p>Choose at least two products. You find the choice on the page of a product.</p><p><a class=\"button\" href=\"{}/shop\">Go to the shop</a></p></div>", site.base());
        var rows = new ArrayList<Html>();
        rows.add(row("Price", products.stream().map(p -> p.choices().stream().map(Shop.Choice::price).min(BigDecimal::compareTo).map(x -> (p.choices().stream().anyMatch(c -> c.price().compareTo(x) != 0) ? "from " : "") + shop.money(x)).orElse(null)).toList()));
        rows.add(row("Available", products.stream().map(p -> p.choices().stream().anyMatch(c -> c.stock().can()) ? "Yes" : "Sold out").toList()));
        rows.add(row("Brand", products.stream().map(Product::brand).toList()));
        // The same fact may be written with other capital letters.
        var names = new java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        var order = new java.util.LinkedHashSet<String>();
        for (var list : facts) for (var f : list) if (names.putIfAbsent(f.name().strip(), f.name().strip()) == null) order.add(f.name().strip());
        for (var name : order) rows.add(row(name, facts.stream().map(list -> list.stream().filter(f -> f.name().strip().equalsIgnoreCase(name)).map(ProductQuestions.Fact::value).findFirst().orElse(null)).toList()));
        return Html.of("<div class=\"wide part\"><h1>Compare</h1><div class=\"beside\" tabindex=\"0\" role=\"region\" aria-label=\"Comparison\"><table class=\"compare of-{}\"><thead><tr><td></td>{}</tr></thead><tbody>{}</tbody></table></div></div>", products.size(),
                products.stream().map(p -> Html.of("<th scope=\"col\">{}<a href=\"{}/product/{}\">{}</a></th>", shot(p.pictures().isEmpty() ? null : pictures + p.pictures().getFirst(), p.name(), false), site.base(), p.address(), p.name())).toList(), rows);
    }

    private static Html row(String name, List<String> values) {
        return values.stream().allMatch(java.util.Objects::isNull) ? Html.NONE : Html.of("<tr><th scope=\"row\">{}</th>{}</tr>", name, values.stream().map(v -> Html.of("<td>{}</td>", v == null ? "-" : v)).toList());
    }

    /** Other forms on the same page ask for a name and an email too, so these have an id of their own. */
    private static Html asked(String field, String label, Object value, String more) {
        return Html.of("<label for=\"ask-{}\">{}</label><input id=\"ask-{}\" name=\"{}\" value=\"{}\"" + more + ">", field, label, field, field, value);
    }

    /** What others asked, and a form to ask. */
    Html questions(Site site, Product p, List<ProductQuestions.Answered> answered, String email, Wrong wrong) {
        return Html.of("""
                <section class="wide part"><div class="text"><h2>Questions and answers</h2>{}<details class="coupon"{}><summary>Ask a question</summary><form class="form" method="post" action="{}/product/{}/ask">{}{}
                <label for="question">Your question</label><textarea id="question" name="question" rows="3" maxlength="2000" required>{}</textarea><p class="muted">We answer by email. If the answer helps others, we show your question here without your name.</p><button class="button">Send</button></form></details></div></section>""",
                answered.isEmpty() ? Html.of("<p>Nobody has asked anything yet.</p>") : Html.of("<ul class=\"reviews\">{}</ul>", answered.stream().map(a -> Html.of("<li><strong>{}</strong><p class=\"answer\">{}</p></li>", a.question(), a.answer())).toList()),
                wrong.value("question", null).isEmpty() ? Html.NONE : Html.of(" open"), site.base(), p.address(),
                asked("name", "Your name", wrong.value("name", null), " maxlength=\"60\" autocomplete=\"name\" required"), asked("email", "Email", wrong.value("email", email), " type=\"email\" maxlength=\"200\" autocomplete=\"email\" required"), wrong.value("question", null));
    }

    private static Html stars(BigDecimal number) { return Html.of("<span class=\"stars\" role=\"img\" aria-label=\"{} of 5 stars\">{}{}</span>", number.stripTrailingZeros().toPlainString(), "★".repeat(number.setScale(0, java.math.RoundingMode.HALF_UP).intValue()), "☆".repeat(5 - number.setScale(0, java.math.RoundingMode.HALF_UP).intValue())); }

    /** Beside the product: telling somebody when it is back, and remembering it. */
    Html remember(Site site, Product p, boolean wished, String email, String said, Wrong wrong) {
        var road = site.base() + "/product/" + p.address();
        var out = p.choices().stream().filter(c -> !c.stock().can()).toList();
        var tell = out.isEmpty() ? Html.NONE : Html.of("""
                <h2>Tell me when it is back</h2><p>We send you one mail, and then forget your address.</p><form class="form" method="post" action="{}/tell">{}{}<button class="button">Tell me</button></form>""", road,
                out.size() == 1 ? Html.of("<input type=\"hidden\" name=\"item\" value=\"{}\">", out.getFirst().item()) : Html.of("<label for=\"wait\">Which one</label><select id=\"wait\" name=\"item\">{}</select>", out.stream().map(c -> Html.of("<option value=\"{}\">{}</option>", c.item(), c.title())).toList()),
                input("email", "Email", email, wrong, " type=\"email\" maxlength=\"200\" autocomplete=\"email\" required"));
        var wish = Html.of("<form method=\"post\" action=\"{}/wish\"><input type=\"hidden\" name=\"on\" value=\"{}\"><button class=\"linkish\">{}</button></form>", road, wished ? "no" : "yes", wished ? "Take off my list" : "Put on my list for later");
        return Html.join(Html.when(said, "<div class=\"say\" role=\"status\">{}</div>"), wish, tell);
    }

    /** Below the product: what others think of it. */
    Html opinions(Site site, Product p, Opinions.Reviews reviews, boolean mayReview, Wrong wrong) {
        var road = site.base() + "/product/" + p.address();
        var company = companies.get();
        var list = reviews.newest().stream().map(r -> Html.of("<li>{} <strong>{}</strong> <span class=\"muted\">{}</span>{}{}</li>", stars(BigDecimal.valueOf(r.stars())), r.name(), company.date(r.date()), Html.when(r.text(), "<p>{}</p>"),
                Html.when(r.answer(), "<p class=\"answer\"><strong>{}:</strong> {}</p>", site.name(), r.answer()))).toList();
        var write = !mayReview ? Html.NONE : Html.of("""
                <h3>Write a review</h3><form class="form" method="post" action="{}/review"><label for="stars">Stars</label><select id="stars" name="stars" required><option value="5">5, very good</option><option value="4">4, good</option><option value="3">3, all right</option><option value="2">2, not good</option><option value="1">1, bad</option></select>{}
                <label for="review">What do you think of it?</label><textarea id="review" name="text" rows="4" maxlength="3000">{}</textarea><button class="button">Send review</button></form>""", road,
                input("name", "Name to show", null, wrong, " maxlength=\"60\" required"), wrong.value("text", null));
        return Html.of("<section class=\"wide part\"><div class=\"text\"><h2 id=\"reviews\">Reviews</h2>{}{}{}</div></section>",
                reviews.count() == 0 ? Html.of("<p>Nobody has written a review yet. People who bought this can write one.</p>") : Html.of("<p>{} {} of 5, from {} {} by people who bought it here</p>", stars(reviews.average()), reviews.average(), reviews.count(), reviews.count() == 1 ? "review" : "reviews"),
                list.isEmpty() ? Html.NONE : Html.of("<ul class=\"reviews\">{}</ul>", list), write);
    }

    Html wishes(Site site, List<Opinions.Wish> wishes) {
        return wishes.isEmpty() ? Html.NONE : Html.of("<div class=\"wide\"><h2>My list</h2><ul>{}</ul></div>", wishes.stream().map(w -> Html.of("<li><a href=\"{}/product/{}\">{}</a></li>", site.base(), w.address(), w.name())).toList());
    }

    // ---- basket and checkout

    private Html sums(Sum sum, Site site, boolean all) {
        var rows = new ArrayList<Html>();
        rows.add(Html.of("<div><dt>Products</dt><dd>{}</dd></div>", shop.money(sum.goods())));
        if (sum.saved().signum() > 0) rows.add(Html.of("<div><dt>Coupon {}</dt><dd>-{}</dd></div>", sum.coupon().code(), shop.money(sum.saved())));
        if (all && sum.way() != null) rows.add(Html.of("<div><dt>{}</dt><dd>{}</dd></div>", sum.way().name(), sum.delivery().signum() == 0 ? "free" : shop.money(sum.delivery())));
        if (!site.taxIncluded() && sum.tax().signum() > 0) rows.add(Html.of("<div><dt>Tax</dt><dd>{}</dd></div>", shop.money(sum.tax())));
        if (sum.rounding().signum() != 0) rows.add(Html.of("<div><dt>Rounding</dt><dd>{}</dd></div>", shop.money(sum.rounding())));
        if (sum.gift() != null) rows.add(Html.of("<div><dt>Gift card</dt><dd>-{}</dd></div>", shop.money(sum.gift().amount())));
        rows.add(Html.of("<div class=\"total\"><dt>{}</dt><dd>{}</dd></div>", all ? sum.gift() == null ? "Total" : "Still to pay" : "So far", shop.money(sum.total())));
        return Html.of("<dl>{}</dl>{}{}", rows, site.taxIncluded() && sum.tax().signum() > 0 ? Html.of("<small>This includes {} tax.</small>", shop.money(sum.tax())) : Html.NONE,
                all ? how(sum.how()) : sum.noParcel() ? Html.NONE : Html.of("<small>Delivery is added at the checkout.</small>"));
    }

    private static Html how(List<String> how) { return Html.of("<details><summary>How we got to this total</summary><ol>{}</ol></details>", how.stream().map(h -> Html.of("<li>{}</li>", h)).toList()); }

    Html basket(Site site, String pictures, Sum sum, String wrong, boolean signedIn) {
        var base = site.base();
        var lists = signedIn ? Html.of("<p><a href=\"{}/account/lists\">Saved lists</a></p>", base) : Html.NONE;
        if (sum == null || sum.lines().isEmpty()) return Html.of("<div class=\"narrow part center\">{}<h1>Your basket is empty</h1><p><a class=\"button\" href=\"{}/shop\">Look around</a></p>{}</div>", Html.when(wrong, "<div class=\"say bad\" role=\"alert\">{}</div>"), base, lists);
        var company = companies.get();
        var lines = sum.lines().stream().map(l -> Html.of("""
                <li>{}<div><h3>{}</h3>{}{}<form method="post" action="{}/basket/change"><input type="hidden" name="item" value="{}"><input type="number" name="quantity" min="0" step="{}" value="{}" aria-label="Number of {}"><button class="linkish">Change</button><button class="linkish" name="remove" value="1" aria-label="Take out {}">Take out</button></form></div><p class="right">{}</p></li>""",
                shot(l.picture() == null ? null : pictures + l.picture(), l.name(), false), l.address() == null ? Html.of("{}", l.name()) : Html.of("<a href=\"{}/product/{}\">{}</a>", base, l.address(), l.name()), Html.when(l.problem(), "<p class=\"wrong\">{}</p>"),
                l.later() ? Html.of("<p class=\"stock\">Sent as soon as we have it</p>") : Html.NONE, base, l.item(), l.decimals() == 0 ? "1" : BigDecimal.ONE.movePointLeft(l.decimals()).toPlainString(), l.quantity().stripTrailingZeros().toPlainString(), l.name(), l.name(), shop.money(l.full()))).toList();
        return Html.of("""
                <div class="wide head"><h1>Your basket</h1></div><div class="wide basket"><div>{}<ul class="lines">{}</ul><p><a href="{}/shop">Look around more</a></p>{}{}</div>
                <aside class="sum" aria-label="Total">{}{}{}</aside></div>""",
                Html.when(wrong, "<div class=\"say bad\" role=\"alert\">{}</div>"), lines, base, lists,
                signedIn ? Html.of("""
                    <form method="post" action="{}/account/lists" class="form">
                      <label for="saved-list-name">List name</label><input id="saved-list-name" name="name" maxlength="80" required>
                      <button class="button plain" name="action" value="save">Save basket as a list</button>
                    </form>
                    """, base) : Html.NONE, sums(sum, site, false), coupon(base, sum, "basket"),
                sum.ok() ? Html.of("<a class=\"button\" href=\"{}/checkout\">Go to checkout</a>", base) : Html.of("<p class=\"wrong\">Change the marked products first.</p>"));
    }

    private static Html coupon(String base, Sum sum, String back) {
        if (sum.coupon() != null) return Html.of("<form method=\"post\" action=\"{}/basket/coupon\"><input type=\"hidden\" name=\"back\" value=\"{}\"><button class=\"linkish\">Do not use coupon {}</button></form>", base, back, sum.coupon().code());
        return Html.of("<details{}><summary>I have a coupon</summary>{}<form class=\"form\" method=\"post\" action=\"{}/basket/coupon\"><input type=\"hidden\" name=\"back\" value=\"{}\"><label for=\"code\">Coupon code</label><input id=\"code\" name=\"code\" maxlength=\"30\" autocomplete=\"off\"><button class=\"linkish\">Use it</button></form></details>",
                sum.couponProblem() == null ? Html.NONE : Html.of(" open"), Html.when(sum.couponProblem(), "<p class=\"wrong\" role=\"alert\">{}</p>"), base, back);
    }

    private static Html gift(String base, Sum sum) {
        if (sum.gift() != null) return Html.of("<form method=\"post\" action=\"{}/basket/gift\"><button class=\"linkish\">Do not use the gift card</button></form>", base);
        return Html.of("<details{}><summary>I have a gift card</summary>{}<form class=\"form\" method=\"post\" action=\"{}/basket/gift\"><label for=\"gift\">Code of the gift card</label><input id=\"gift\" name=\"code\" maxlength=\"40\" autocomplete=\"off\"><button class=\"linkish\">Use it</button></form></details>",
                sum.giftProblem() == null ? Html.NONE : Html.of(" open"), Html.when(sum.giftProblem(), "<p class=\"wrong\" role=\"alert\">{}</p>"), base);
    }

    private static Html steps(int now) {
        var names = List.of("Your details", "Delivery", "Payment");
        var out = new ArrayList<Html>();
        for (int i = 0; i < names.size(); i++) out.add(Html.of("<li{}>{}. {}</li>", i == now ? Html.of(" aria-current=\"step\"") : Html.NONE, i + 1, names.get(i)));
        return Html.of("<ol class=\"steps\">{}</ol>", out);
    }

    private static Html input(String field, String label, String known, Wrong wrong, String more) {
        return Html.of("<label for=\"{}\">{}</label><input id=\"{}\" name=\"{}\" value=\"{}\"{}" + more + ">{}", field, label, field, field, wrong.value(field, known), wrong.mark(field), wrong.say(field));
    }

    /** @param collect whether customers may collect; @param last what a customer used before, or null */
    Html details(Site site, Cart cart, boolean deliver, boolean collect, String email, Customers.Address last, Wrong wrong, Buyers.Buyer buyer) {
        var kind = wrong.value("kind", cart.kind());
        var choose = !collect || !deliver ? Html.of("<input type=\"hidden\" name=\"kind\" value=\"{}\">", collect ? "COLLECT" : "DELIVER") : Html.of("""
                <fieldset><legend>How do you want to get it?</legend><label class="pick"><input type="radio" name="kind" value="DELIVER"{}> <span>Bring it to me</span></label><label class="pick"><input type="radio" name="kind" value="COLLECT"{}> <span>I collect it<small>You need no address for this.</small></span></label></fieldset>""",
                kind.equals("DELIVER") ? Html.of(" checked") : Html.NONE, kind.equals("COLLECT") ? Html.of(" checked") : Html.NONE);
        boolean fresh = cart.line1() == null && last != null;
        var address = !deliver ? Html.NONE : Html.join(input("line1", "Address", fresh ? last.line1() : cart.line1(), wrong, " maxlength=\"200\" autocomplete=\"address-line1\""), input("line2", "More address, if needed", fresh ? last.line2() : cart.line2(), wrong, " maxlength=\"200\" autocomplete=\"address-line2\""),
                Html.of("<div class=\"two\"><div>{}</div><div>{}</div></div>", input("city", "Town or city", fresh ? last.city() : cart.city(), wrong, " maxlength=\"100\" autocomplete=\"address-level2\""), input("postcode", "Postcode", fresh ? last.postcode() : cart.postcode(), wrong, " maxlength=\"20\" autocomplete=\"postal-code\"")));
        return Html.of("""
                <div class="narrow part"><h1>Checkout</h1>{}{}{}<form class="form" method="post" action="{}/checkout">{}{}{}{}{}{}
                <label for="note">Something we should know?</label><textarea id="note" name="note" rows="3" maxlength="1000">{}</textarea>{}<button class="button">Go on</button></form></div>""",
                steps(0), wrong.top(), email != null ? Html.NONE : Html.of("<p>Did you buy here before? <a href=\"{}/account\">Sign in</a> to use your address again. You can also go on without.</p>", site.base()), site.base(),
                input("name", "Your name", cart.name() == null && last != null ? last.name() : cart.name(), wrong, " maxlength=\"120\" autocomplete=\"name\" required"),
                input("email", "Email", cart.email() == null ? email : cart.email(), wrong, " type=\"email\" maxlength=\"200\" autocomplete=\"email\" required"), input("phone", "Phone", cart.phone() == null && last != null ? last.phone() : cart.phone(), wrong, " type=\"tel\" maxlength=\"40\" autocomplete=\"tel\""),
                choose, address, buyer == null ? Html.NONE : input("reference", "Your own order number, if you have one", cart.reference(), wrong, " maxlength=\"60\" autocomplete=\"off\""), wrong.value("note", cart.note()),
                site.remind() ? Html.of("<label class=\"pick\"><input type=\"checkbox\" name=\"remind\" value=\"1\"> <span>Send me one email if I leave my basket behind<small>You can go on without this.</small></span></label>") : Html.NONE);
    }

    Html delivery(Site site, Cart cart, Sum sum, Wrong wrong) {
        var base = site.base();
        if (sum.ways().isEmpty()) return Html.of("<div class=\"narrow part\"><h1>Checkout</h1>{}<div class=\"say bad\" role=\"alert\">We do not deliver to {} yet.</div><p><a href=\"{}/checkout\">Change the address</a></p></div>", steps(1), cart.city(), base);
        boolean one = sum.ways().size() == 1;
        var picks = sum.ways().stream().map(w -> Html.of("<label class=\"pick\"><input type=\"radio\" name=\"way\" value=\"{}\"{} required> <span>{}{}</span><span class=\"right\">{}</span></label>{}", w.id(), one || w.id().equals(cart.way()) ? Html.of(" checked") : Html.NONE, w.name(),
                Html.when(String.join(". ", java.util.stream.Stream.of(w.place(), w.takes()).filter(java.util.Objects::nonNull).toList()), "<small>{}</small>"), w.now().signum() == 0 ? "free" : shop.money(w.now()), times(w, cart, one))).toList();
        return Html.of("<div class=\"narrow part\"><h1>Checkout</h1>{}{}<form class=\"form\" method=\"post\" action=\"{}/checkout/delivery\"><fieldset><legend>{}</legend>{}</fieldset><button class=\"button\">Go on</button> <a href=\"{}/checkout\">Back</a></form></div>",
                steps(1), wrong.top(), base, cart.kind().equals("COLLECT") ? "Where do you collect it?" : "How should it come to you?", picks, base);
    }

    /** Free times by day. With one place to collect at, a time has to be chosen. */
    private static Html times(Basket.Way way, Cart cart, boolean one) {
        if (way.times() == null) return Html.NONE;
        if (way.times().isEmpty()) return Html.of("<p class=\"muted\">There is no free time here at the moment.</p>");
        var days = new java.util.LinkedHashMap<String, List<Html>>();
        for (var t : way.times()) days.computeIfAbsent(t.day(), x -> new java.util.ArrayList<>()).add(Html.of("<option value=\"{}\"{}>{}</option>", t.at(), cart.at() != null && t.at().isEqual(cart.at()) ? Html.of(" selected") : Html.NONE, t.time()));
        return Html.of("<label for=\"at-{}\">When do you come{}?</label><select id=\"at-{}\" name=\"at-{}\"{}><option value=\"\">Choose a time</option>{}</select>", way.id(), one ? "" : " to " + way.name(), way.id(), way.id(), one ? Html.of(" required") : Html.NONE,
                days.entrySet().stream().map(d -> Html.of("<optgroup label=\"{}\">{}</optgroup>", d.getKey(), d.getValue())).toList());
    }

    Html pay(Site site, Cart cart, Sum sum, Wrong wrong, Buyers.Buyer buyer) {
        var base = site.base();
        var ways = StoreOrders.waysToPay(site, sum, buyer, site.payCard() && online.getObject().ready());
        var chosen = wrong.value("pay", ways.size() == 1 ? ways.getFirst() : cart.pay());
        var picks = ways.stream().map(w -> Html.of("<label class=\"pick\"><input type=\"radio\" name=\"pay\" value=\"{}\"{} required> <span>{}<small>{}</small></span></label>", w, w.equals(chosen) ? Html.of(" checked") : Html.NONE,
                w.equals("CASH") ? cart.kind().equals("COLLECT") ? "Pay when I collect it" : "Cash on delivery" : PAY.get(w), switch (w) {
                    case "CASH" -> "Nothing to pay now.";
                    case "ACCOUNT" -> "We send an invoice to " + buyer.business() + ".";
                    case "BANK" -> "We keep your order for " + (site.holdHours() % 24 == 0 ? site.holdHours() / 24 == 1 ? "1 day" : site.holdHours() / 24 + " days" : site.holdHours() + " hours") + " and send it once the money is here.";
                    case "CARD" -> "You pay on the safe page of a payment service, right after this.";
                    default -> "For trying out this store. No money moves.";
                })).toList();
        return Html.of("""
                <div class="wide head"><h1>Checkout</h1>{}</div><div class="wide basket"><div>{}<h2>Your order</h2><p>{}<br>{}<br>{} <a href="{}/checkout">Change</a></p><ul>{}</ul>{}
                <form class="form" id="order" method="post" action="{}/checkout/pay"><input type="hidden" name="seen" value="{}">{}{}{}</form></div>
                <aside class="sum" aria-label="Total">{}{}{}<button class="button" form="order">Order now</button><p><small>By ordering you agree to pay this total.</small></p></aside></div>""",
                steps(2), wrong.top(), cart.name(), cart.email(), sum.noParcel() ? "You get it on this site, right after payment" : cart.kind().equals("COLLECT") ? "You collect it" + (sum.way() == null || sum.way().place() == null ? "" : ": " + sum.way().place()) + (sum.way() == null || sum.way().times() == null ? "" : ", " + companies.get().moment(cart.at())) : cart.address(), base,
                sum.lines().stream().map(l -> Html.of("<li>{} x {}{}</li>", companies.get().number(l.quantity()), l.name(), Html.when(l.problem(), " <span class=\"wrong\">{}</span>"))).toList(),
                sum.ok() ? Html.NONE : Html.of("<p><a href=\"{}/basket\">Change your basket</a></p>", base), base, sum.total().toPlainString(),
                sum.total().signum() == 0 ? Html.of("<p>There is nothing to pay.</p>") : ways.isEmpty() ? Html.of("<p class=\"wrong\">You cannot pay for this here yet. Please contact us.</p>") : Html.of("<fieldset><legend>How do you want to pay?</legend>{}</fieldset>{}", picks, wrong.say("pay")),
                site.termsLink() == null ? Html.NONE : Html.of("<label class=\"pick\"><input type=\"checkbox\" name=\"terms\" value=\"1\" required> <span>I have read and accept the <a href=\"{}\" target=\"_blank\" rel=\"noopener\">terms</a>.</span></label>{}", Words.inside(site.termsLink(), base), wrong.say("terms")),
                !sum.files() ? Html.NONE : Html.of("<label class=\"pick\"><input type=\"checkbox\" name=\"atOnce\" value=\"1\" required> <span>I want my download right after payment, and I know that I cannot send it back after that.</span></label>{}", wrong.say("atOnce")),
                sums(sum, site, true), coupon(base, sum, "checkout/pay"), gift(base, sum));
    }

    Html testPay(Site site, Rec order) {
        return Html.of("""
                <div class="narrow part center"><h1>Test payment</h1><p>This page takes the place of a payment company while the store is tried out. No money moves.</p><p class="price">{}</p><p>Order {}</p>
                <form method="post" action="{}/order/{}/pay"><button class="button" name="result" value="paid">Pay</button> <button class="button plain" name="result" value="no">Do not pay</button></form></div>""",
                shop.money(order.number("total")), order.text("number"), site.base(), order.text("code"));
    }

    /** The payment page is on another website. A form may not lead there, so this page goes on by itself. */
    Html payCard(Site site, Rec order) {
        var on = site.base() + "/order/" + order.text("code") + "/pay?go=1";
        return Html.of("<meta http-equiv=\"refresh\" content=\"0;url={}\"><div class=\"narrow part center\"><h1>Payment</h1><p class=\"price\">{}</p><p>You go to the payment page now. Come back here after you paid.</p><p><a class=\"button\" href=\"{}\" rel=\"nofollow\">Go to the payment page</a></p></div>",
                on, shop.money(order.number("total")), on);
    }

    // ---- an order

    Html order(Site site, List<Market.Part> parts, Rec o, List<OrderDesk.Bought> lines, List<StoreOrders.Invoice> invoices, boolean theirs, boolean canReturn, boolean returning, Wrong wrong, String good, Extras.Given given) {
        var company = companies.get();
        var base = site.base() + "/order/" + o.text("code");
        boolean ended = List.of("CANCELLED", "EXPIRED").contains(o.text("state")), collect = o.yes("collect");
        var track = new ArrayList<Html>();
        track.add(step(true, "Ordered on " + company.date(o.date("date"))));
        if (ended) track.add(step(true, o.is("state", "EXPIRED") ? "Ended, as no payment came in time" : "Cancelled"));
        var paid = step(o.get("paidOn") != null, o.get("paidOn") != null ? o.number("total").signum() == 0 ? "Nothing to pay" : "Paid on " + company.date(o.date("paidOn")) : o.is("pay", "CASH") ? collect ? "You pay when you collect it" : "You pay in cash when it arrives" : "Waiting for your payment");
        if (!List.of("CASH", "ACCOUNT").contains(o.text("pay")) || o.get("paidOn") != null && o.get("sentOn") == null) track.add(paid);
        if (!ended) {
            if (collect) track.add(step(o.get("readyOn") != null || o.get("sentOn") != null, o.get("readyOn") == null ? "Ready to collect" : "Ready to collect since " + company.date(o.date("readyOn"))));
            if (!o.yes("noParcel")) track.add(step(o.get("sentOn") != null, (collect ? "Collected" : "Sent") + (o.get("sentOn") == null ? "" : " on " + company.date(o.date("sentOn")))));
        }
        if (o.is("pay", "CASH") && (o.get("paidOn") == null || o.get("sentOn") != null) && !ended) track.add(paid);
        if (o.get("refundId") != null) track.add(step(true, "You got your money back"));
        var say = new ArrayList<Html>();
        if (good != null) say.add(Html.of("<div class=\"say good\" role=\"status\">{}</div>", good));
        if (o.is("pay", "ACCOUNT") && !ended) say.add(Html.of("<div class=\"say\">You pay this order by invoice.</div>"));
        if (o.is("state", "WAITING") && o.is("pay", "BANK")) say.add(Html.of("<div class=\"say\"><strong>Please pay {} by {}.</strong> Write {} with the payment.{}</div>", shop.money(o.number("total")), company.moment((OffsetDateTime) o.get("payBy")), o.text("number"), Words.rich(site.bankText(), site.base())));
        if (o.is("state", "WAITING") && o.is("pay", "CARD") && online.getObject().state(StoreOrders.PAID_ONLINE, o.id()) == com.modulyard.accounting.OnlinePayments.State.PENDING) say.add(Html.of("<div class=\"say\">Your bank is still working on your payment. This can take a few days. We send your order once the money is here.</div>"));
        else if (o.is("state", "WAITING") && (o.is("pay", "TEST") || o.is("pay", "CARD"))) say.add(Html.of("<div class=\"say\">This order is not paid yet. We keep it until {}. <p><a class=\"button\" href=\"{}/pay\">Pay now</a></p></div>", company.moment((OffsetDateTime) o.get("payBy")), base));
        if (returning) say.add(Html.of("<div class=\"say\">You asked to send something back. We tell you how once we looked at it.</div>"));
        var rows = lines.stream().map(l -> Html.of("<tr><td>{}{}</td><td class=\"right\">{}</td><td class=\"right\">{}</td></tr>", l.description(), l.returned().signum() > 0 ? Html.of("<br><span class=\"muted\">{} sent back</span>", company.number(l.returned())) : Html.NONE, company.number(l.quantity()), shop.money(l.amount()))).toList();
        var back = !canReturn ? Html.NONE : Html.of("""
                <details{}><summary>Send something back</summary>{}<form class="form" method="post" action="{}/return">{}
                <label for="reason">Why?</label><select id="reason" name="reason"><option value="NOT_NEEDED">I do not need it</option><option value="BROKEN">It does not work</option><option value="WRONG">It is the wrong product</option><option value="LATE">It came too late</option><option value="OTHER">Something else</option></select>
                <label for="note">Tell us more</label><textarea id="note" name="note" rows="3" maxlength="1000">{}</textarea><button class="button">Ask to send back</button></form></details>""", wrong.fields().isEmpty() ? Html.NONE : Html.of(" open"), wrong.top(), base,
                lines.stream().filter(l -> l.left().signum() > 0 && !given.stays().contains(l.item())).map(l -> Html.of("<label for=\"r{}\">{}, at most {}</label><input id=\"r{}\" name=\"r{}\" type=\"number\" min=\"0\" step=\"any\" max=\"{}\" value=\"0\">", l.line(), l.description(), company.number(l.left()), l.line(), l.line(), l.left().stripTrailingZeros().toPlainString())).toList(), wrong.value("note", null));
        return Html.of("""
                <div class="narrow part"><h1>Order {}</h1>{}<ul class="track">{}</ul>{}{}
                <div class="scroll"><table><thead><tr><th>Product</th><th class="right">Number</th><th class="right">Amount</th></tr></thead><tbody>{}</tbody><tfoot>{}<tr><th colspan="2">{}</th><th class="right">{}</th></tr></tfoot></table></div>{}
                <dl class="facts"><div><dt>For</dt><dd>{}</dd></div>{}{}{}<div><dt>Payment</dt><dd>{}</dd></div>{}</dl>{}<form method="post" action="{}/again"><button class="linkish">Order the same again</button></form>{}</div>""",
                o.text("number"), say, track, wrong.fields().isEmpty() || canReturn ? Html.NONE : wrong.top(), Html.join(extras(base, given), parts(site, base, parts)), rows, o.get("giftAmount") == null ? Html.NONE : Html.of("<tr><td colspan=\"2\">Paid with a gift card</td><td class=\"right\">-{}</td></tr>", shop.money(o.number("giftAmount"))), o.get("giftAmount") == null ? "Total" : "Paid in another way", shop.money(o.number("total")), o.text("how") == null ? Html.NONE : how(o.text("how").lines().toList()), o.text("name"),
                Html.when(o.text("reference"), "<div><dt>Your order number</dt><dd>{}</dd></div>"), Html.when(o.text("address"), "<div><dt>Goes to</dt><dd>{}</dd></div>"), Html.when(o.text("way"), "<div><dt>{}</dt><dd>{}</dd></div>", collect ? "Collect at" : "Delivery", o.text("way") + (o.get("collectAt") == null ? "" : ", " + company.moment((java.time.OffsetDateTime) o.get("collectAt")))), PAY.get(o.text("pay")),
                invoices.isEmpty() ? Html.NONE : !theirs ? Html.of("<div><dt>Papers</dt><dd><a href=\"{}/account\">Sign in with your email address</a> to open the invoice.</dd></div>", site.base()) : Html.of("<div><dt>Papers</dt><dd>{}</dd></div>", invoices.stream().map(i -> Html.of("<a href=\"{}/paper/{}\">{} {}</a><br>", base, i.id(), i.kind().equals("CREDIT") ? "Credit note" : "Invoice", i.number())).toList()),
                back, base, StoreOrders.canCancel(o) && o.get("paidOn") == null ? Html.of("<form method=\"post\" action=\"{}/cancel\"><button class=\"linkish\">Cancel this order</button></form>", base) : Html.NONE);
    }

    private Html parts(Site site, String base, List<Market.Part> parts) {
        if (parts.isEmpty()) return Html.NONE;
        return Html.of("<h2>Sent by other sellers</h2><p class=\"muted\">You bought from {}. These sellers send their goods themselves, in parcels of their own.</p>{}", site.name(), parts.stream().map(p -> Html.of("<p><strong>{}</strong>: {}{}</p>{}", p.seller(),
                p.state().equals("SENT") ? "sent on " + companies.get().date(p.sentOn()) : p.state().equals("CANCELLED") ? "cancelled" : p.state().equals("WAITING") ? "waits for your payment" : "will be sent", p.tracking() == null ? "" : ", parcel " + p.tracking(),
                p.trouble() ? Html.of("<p class=\"say\">You told us that something is wrong. We ask the seller and write to you.</p>") : !p.canSay() ? Html.NONE : Html.of("<details><summary>Something is wrong</summary><form class=\"form\" method=\"post\" action=\"{}/trouble\"><input type=\"hidden\" name=\"part\" value=\"{}\"><label for=\"p{}\">What is wrong with what {} sends?</label><textarea id=\"p{}\" name=\"problem\" rows=\"3\" maxlength=\"1000\" required></textarea><button class=\"button\">Tell us</button></form></details>", base, p.id(), p.id(), p.seller(), p.id()))).toList());
    }

    Html seller(Site site, String pictures, Market.Seller seller, List<Card> cards, boolean priced) {
        return Html.of("<div class=\"wide part\"><h1>{}</h1>{}<p class=\"muted\">{} takes your order and your money. {} sends the goods.</p>{}</div>", seller.name(), Words.rich(seller.about() == null ? "" : seller.about(), site.base()), site.name(), seller.name(), cards.isEmpty() ? Html.of("<p>There is nothing for sale right now.</p>") : cards(cards, site, pictures, priced));
    }

    Html sell(Site site, Market.Settings market, boolean sent, Wrong wrong) {
        if (sent) return Html.of("<div class=\"narrow part center\"><h1>Thank you</h1><p>We look at it and write to you.</p></div>");
        return Html.of("""
                <div class="narrow part"><h1>Sell in our store</h1><p>You offer your products here and send them yourself. We take the orders and the money, keep {}% as our commission, and pay you {} days after you sent the goods.</p>{}{}<form class="form" method="post" action="{}/sell">{}{}{}{}
                <label for="message">What do you want to sell?</label><textarea id="message" name="message" rows="3" maxlength="1000">{}</textarea><button class="button">Send</button></form></div>""", companies.get().number(market.percent()), market.holdDays(), Words.rich(market.terms() == null ? "" : market.terms(), site.base()), wrong.top(), site.base(),
                input("business", "Name of your business", null, wrong, " maxlength=\"120\" autocomplete=\"organization\" required"), input("name", "Your name", null, wrong, " maxlength=\"120\" autocomplete=\"name\" required"),
                input("email", "Email", null, wrong, " type=\"email\" maxlength=\"200\" autocomplete=\"email\" required"), input("phone", "Phone", null, wrong, " type=\"tel\" maxlength=\"40\" autocomplete=\"tel\""), wrong.value("message", null));
    }

    private Html extras(String base, Extras.Given given) {
        var company = companies.get();
        var files = given.files().stream().map(f -> Html.of("<li><a href=\"{}/file/{}\">{}</a> <span class=\"muted\">{}{}{}</span></li>", base, f.file().id(), f.file().name(), size(f.file().size()), f.until() == null ? "" : ", until " + company.date(f.until()), f.left() == null ? "" : f.left() == 1 ? ", once more" : ", " + f.left() + " times more")).toList();
        var cards = given.cards().stream().map(c -> Html.of("<li><strong>{}</strong> <span class=\"muted\">{}{}</span></li>", c.code(), shop.money(c.balance()), c.expiresOn() == null ? "" : ", valid until " + company.date(c.expiresOn()))).toList();
        return Html.join(files.isEmpty() ? Html.NONE : Html.of("<h2>Your downloads</h2><ul>{}</ul>", files), cards.isEmpty() ? Html.NONE : Html.of("<h2>{}</h2><ul>{}</ul><p class=\"muted\">Whoever has the code can use it, here or in the shop.</p>", cards.size() == 1 ? "Your gift card" : "Your gift cards", cards));
    }

    private static String size(long bytes) { return bytes < 1_000_000 ? Math.max(1, bytes / 1000) + " KB" : BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(1_000_000), 1, java.math.RoundingMode.HALF_UP) + " MB"; }

    private static Html step(boolean done, String text) { return Html.of("<li{}>{}</li>", done ? Html.of(" class=\"done\"") : Html.NONE, text); }

    // ---- business customers

    private static Html asking(Site site) { return Html.of("<p>Do you buy for a business? <a href=\"{}/trade\">Ask for access</a></p>", site.base()); }

    /** In place of the shop, for people who may not see it. */
    Html gate(Site site, boolean signedIn) {
        return Html.of("<div class=\"narrow part center\"><h1>For business customers</h1><p>{}</p><p>{}<a class=\"button plain\" href=\"{}/trade\">Ask for access</a></p></div>", signedIn ? "We see your address, but it has no access to this store yet." : "Sign in to see products and your prices.",
                signedIn ? Html.NONE : Html.of("<a class=\"button\" href=\"{}/account\">Sign in</a> ", site.base()), site.base());
    }

    Html trade(Site site, boolean sent, String email, Wrong wrong) {
        if (sent) return Html.of("<div class=\"narrow part center\"><h1>Thank you</h1><p>We look at it and write to you. If you have access already, you can <a href=\"{}/account\">sign in</a>.</p></div>", site.base());
        return Html.of("""
                <div class="narrow part"><h1>Buy as a business</h1><p>Tell us who you are. We look at it, and then you can sign in and see your prices.</p>{}<form class="form" method="post" action="{}/trade">{}{}{}{}{}
                <label for="message">What do you want to buy?</label><textarea id="message" name="message" rows="3" maxlength="1000">{}</textarea><button class="button">Send</button></form></div>""", wrong.top(), site.base(),
                input("business", "Name of your business", null, wrong, " maxlength=\"120\" autocomplete=\"organization\" required"), input("name", "Your name", null, wrong, " maxlength=\"120\" autocomplete=\"name\" required"),
                input("email", "Email", email, wrong, " type=\"email\" maxlength=\"200\" autocomplete=\"email\" required"), input("phone", "Phone", null, wrong, " type=\"tel\" maxlength=\"40\" autocomplete=\"tel\""),
                input("tax", "Tax number, if you have one", null, wrong, " maxlength=\"60\" autocomplete=\"off\""), wrong.value("message", null));
    }

    /** @param added null before anything was sent */
    Html quick(Site site, Buyers.Added added, String typed) {
        return Html.of("""
                <div class="narrow part"><h1>Order by code</h1><p>Write one product on each line: its code or barcode, and how many. You can also paste two columns from a spreadsheet.</p>{}{}<form class="form" method="post" action="{}/quick">
                <label for="lines">Products</label><textarea id="lines" name="lines" rows="10" maxlength="20000" placeholder="AB-100 12" required>{}</textarea><button class="button">Put in my basket</button></form></div>""",
                added == null || added.lines() == 0 ? Html.NONE : Html.of("<div class=\"say good\" role=\"status\">{} added. <a href=\"{}/basket\">See your basket</a></div>", added.lines() == 1 ? "1 product" : added.lines() + " products", site.base()),
                added == null || added.wrong().isEmpty() ? Html.NONE : Html.of("<div class=\"say bad\" role=\"alert\"><p>These were not added:</p><ul>{}</ul></div>", added.wrong().stream().map(w -> Html.of("<li>{}</li>", w)).toList()), site.base(), typed);
    }

    // ---- account

    Html savedLists(Site site, List<SavedLists.Saved> lists, SavedLists.Loaded loaded) {
        var base = site.base();
        var rows = lists.stream().map(list -> Html.of("""
                <li class="card"><h2>{}</h2><ul>{}</ul>
                  <form method="post" action="{}/account/lists"><input type="hidden" name="list" value="{}">
                    <button class="button" name="action" value="load">Add to basket</button>
                    <button class="button plain" name="action" value="remove">Remove list</button>
                  </form>
                </li>
                """, list.name(), list.lines().stream().map(i -> Html.of("<li>{} × {}</li>", i.quantity(), i.name())).toList(), base, list.id())).toList();
        return Html.of("<div class=\"narrow part\"><h1>Saved lists</h1>{}{}<p><a href=\"{}/basket\">Go to basket</a></p></div>",
                loaded == null ? Html.NONE : Html.of("<div role=\"status\" class=\"say\"><p>Added {} lines. {} already in the basket.</p>{}</div>",
                        loaded.added(), loaded.alreadyInBasket(), loaded.skippedDetails().isEmpty() ? Html.NONE
                                : Html.of("<p>Skipped items</p><ul>{}</ul>", loaded.skippedDetails().stream()
                                        .map(line -> Html.of("<li><strong>{}</strong> — {}</li>", line.name(), line.reason().message)).toList())),
                lists.isEmpty() ? Html.of("<p>Save a list from your basket to reorder later.</p>") : Html.of("<ul class=\"lines\">{}</ul>", rows), base);
    }

    Html purchases(Site site, List<PurchaseRequests.Request> requests) {
        var base = site.base();
        var rows = requests.stream().map(r -> Html.of("""
                <li class="card"><h2>{}</h2><p>{} · {} · {}</p><p>{}</p><ul>{}</ul>{}{}</li>
                """, r.reference() == null ? "Purchase request" : r.reference(), r.requestedBy(), switch (r.state()) {
                    case "WAITING" -> "Awaiting approval";
                    case "APPROVED" -> "Approved";
                    case "REJECTED" -> "Rejected";
                    case "ORDERED" -> "Ordered";
                    default -> "Replaced";
                }, shop.money(r.total()), r.destination(),
                r.items().stream().map(i -> Html.of("<li>{} × {} · {}</li>", i.quantity(), i.name(), shop.money(i.amount()))).toList(),
                r.canDecide() ? Html.of("""
                    <form method="post" action="{}/account/purchases"><input type="hidden" name="request" value="{}">
                    <button class="button" name="decision" value="approve">Approve</button>
                    <button class="button plain" name="decision" value="reject">Reject</button></form>
                    """, base, r.id()) : Html.NONE,
                r.canContinue() ? Html.of("<a class=\"button\" href=\"{}/checkout/pay\">Continue to checkout</a>", base) : Html.NONE)).toList();
        return Html.of("<div class=\"narrow part\"><h1>Purchase requests</h1>{}<p><a href=\"{}/account\">My account</a></p></div>",
                requests.isEmpty() ? Html.of("<p>There are no purchase requests yet.</p>") : Html.of("<ul class=\"lines\">{}</ul>", rows), base);
    }

    Html signIn(Site site, String sentTo, Wrong wrong) {
        if (sentTo != null) return Html.of("<div class=\"narrow part\"><h1>Look in your mail</h1><p>We sent a link to {}. It works once, for 30 minutes.</p></div>", sentTo);
        return Html.of("""
                <div class="narrow part"><h1>Sign in</h1><p>Enter your email address and we send you a link. You need no password, and no account to start with.</p>{}<form class="form" method="post" action="{}/account">{}
                <button class="button">Send me a link</button></form>{}</div>""", wrong.fields().containsKey("") ? wrong.top() : Html.NONE, site.base(), input("email", "Email", null, wrong, " type=\"email\" maxlength=\"200\" autocomplete=\"email\" required"), site.asks() ? asking(site) : Html.NONE);
    }

    /** Mail programs open links to look at them, so the link itself signs nobody in. */
    Html enter(Site site, String token, boolean works) {
        return works ? Html.of("<div class=\"narrow part center\"><h1>Welcome back</h1><form method=\"post\" action=\"{}/account/enter\"><input type=\"hidden\" name=\"token\" value=\"{}\"><button class=\"button\">Sign in</button></form></div>", site.base(), token)
                : Html.of("<div class=\"narrow part center\"><h1>This link does not work any more</h1><p>A link works once, for 30 minutes.</p><p><a class=\"button\" href=\"{}/account\">Send me a new one</a></p></div>", site.base());
    }

    /** Where the link of a reminder leads. */
    Html back(Site site, String token, boolean works) {
        return works ? Html.of("<div class=\"narrow part center\"><h1>Your basket is still here</h1><form method=\"post\" action=\"{}/basket/back\"><input type=\"hidden\" name=\"token\" value=\"{}\"><button class=\"button\">Open my basket</button></form></div>", site.base(), token)
                : Html.of("<div class=\"narrow part center\"><h1>This link does not work any more</h1><p>You may have ordered already.</p><p><a class=\"button\" href=\"{}/shop\">Go to the shop</a></p></div>", site.base());
    }

    Html account(Site site, Customers.Customer customer, Buyers.Buyer buyer, List<Rec> orders, List<Customers.Address> addresses) {
        var base = site.base();
        var company = companies.get();
        var rows = orders.stream().map(o -> Html.of("<tr><td><a href=\"{}/order/{}\">{}</a></td><td>{}</td><td>{}</td><td class=\"right\">{}</td></tr>", base, o.text("code"), o.text("number"), company.date(o.date("date")), state(o), shop.money(o.number("total")))).toList();
        return Html.of("""
                <div class="wide part"><h1>My account</h1><p>{}</p>{}<h2>My orders</h2>{}<h2>My addresses</h2>{}
                <p><a href="{}/account/lists">Saved lists</a></p>
                <form method="post" action="{}/account/leave"><button class="button plain">Sign out</button></form></div>""", customer.email(), buyer == null ? site.asks() ? asking(site) : Html.NONE : Html.of("<p><strong>{}</strong></p><p><a class=\"button\" href=\"{}/quick\">Order by code</a> <a class=\"button plain\" href=\"{}/account/purchases\">Purchase requests</a></p>", buyer.business(), base, base),
                rows.isEmpty() ? Html.of("<p>You have not ordered anything yet.</p>") : Html.of("<div class=\"scroll\"><table><thead><tr><th>Order</th><th>Date</th><th>State</th><th class=\"right\">Total</th></tr></thead><tbody>{}</tbody></table></div>", rows),
                addresses.isEmpty() ? Html.of("<p>We remember an address when you order something.</p>") : Html.of("<ul class=\"lines\">{}</ul><br>", addresses.stream().map(a -> Html.of("<li><div></div><p>{}<br>{}</p><form method=\"post\" action=\"{}/account/forget\"><input type=\"hidden\" name=\"address\" value=\"{}\"><button class=\"linkish\" aria-label=\"Remove {}\">Remove</button></form></li>",
                        a.name(), String.join(", ", java.util.stream.Stream.of(a.line1(), a.line2(), a.city(), a.postcode()).filter(java.util.Objects::nonNull).toList()), base, a.id(), a.line1())).toList()), base, base);
    }

    static String state(Rec o) {
        return switch (o.text("state")) {
            case "WAITING" -> "Waiting for payment";
            case "OPEN" -> o.get("readyOn") != null ? "Ready to collect" : "Being prepared";
            case "SENT" -> o.yes("collect") ? "Collected" : "Sent";
            case "EXPIRED" -> "Ended";
            default -> "Cancelled";
        };
    }
}
