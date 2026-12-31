package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Paper;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.OrderDesk;
import com.modulyard.website.internal.Basket.Cart;
import com.modulyard.website.internal.Blocks.Block;
import com.modulyard.website.internal.Blocks.View;
import com.modulyard.website.internal.Layout.Page;
import com.modulyard.website.internal.ShopPages.Wrong;
import com.modulyard.website.internal.Sites.Site;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** The website as the world sees it. It is made here as ordinary pages, so it opens fast and search engines can read it. */
@RestController
class PublicSite {

    /** One visitor's request. */
    private final class Visit {
        final Site site;
        final HttpServletRequest request;
        final String path;
        final String[] parts;
        final String basketToken, sessionToken;
        final Customers.Customer customer;
        final List<String> cookies = new ArrayList<>();
        Cart cart;

        Visit(Site site, HttpServletRequest request) {
            this.site = site;
            this.request = request;
            var all = request.getRequestURI().substring(request.getContextPath().length());
            var rest = java.net.URLDecoder.decode(all.substring(Math.min(all.length(), site.base().length())), StandardCharsets.UTF_8);
            path = rest.replaceAll("/+$", "");
            parts = path.isEmpty() ? new String[0] : path.substring(1).split("/");
            basketToken = cookie(BASKET);
            sessionToken = cookie(SESSION);
            customer = customers.signedIn(sessionToken);
            cart = basket.open(basketToken);
        }

        private String cookie(String name) {
            return request.getCookies() == null ? null : Arrays.stream(request.getCookies()).filter(c -> c.getName().equals(name)).map(c -> c.getValue()).filter(v -> v.length() <= 100).findFirst().orElse(null);
        }

        String part(int n) { return n < parts.length ? parts[n] : ""; }
        String typed(String name, int most) { return Words.line(request.getParameter(name), most); }
        List<String> many(String name) {
            var all = request.getParameterValues(name);
            return all == null ? List.of() : Arrays.stream(all).map(x -> Words.line(x, 300)).filter(java.util.Objects::nonNull).distinct().limit(20).toList();
        }
        UUID id(String name) { return uuid(request.getParameter(name)); }

        BigDecimal number(String name) {
            var text = typed(name, 30);
            if (text == null) return null;
            try {
                // A number such as 1e999999999 would take all the memory when it is written out.
                return text.matches("[0-9]{1,12}([.,][0-9]{1,6})?") ? new BigDecimal(text.replace(',', '.')) : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }

        void set(String name, String value, Duration time) {
            cookies.add(ResponseCookie.from(name, value).httpOnly(true).secure(sites.secure()).sameSite("Lax").path(site.base()).maxAge(time).build().toString());
        }
    }

    private static final String BASKET = "basket", SESSION = "customer";
    /** Many people can share one address at work, so looking around is only slowed down when it is far too much. */
    static final int LOOKS = 12_000;
    /** A page can show thirty pictures, and a browser keeps them, so they are counted apart. */
    private static final int PICTURES = 120_000;

    private final TransactionTemplate transaction;
    private final DSLContext db;
    private final JsonMapper json;
    private final Sites sites;
    private final Pages pages;
    private final Shop shop;
    private final ShopPages views;
    private final Basket basket;
    private final Customers customers;
    private final StoreOrders orders;
    private final OrderDesk desk;
    private final Pictures pictures;
    private final Visits visits;
    private final PageTests tests;
    private final Records records;
    private final Opinions opinions;
    private final ProductQuestions questions;
    private final Throttle throttle;
    private final Jobs jobs;
    private final Paper paper;
    private final Company.Current companies;
    private final byte[] style, script;
    private final Map<String, byte[]> letters = new HashMap<>();
    private final String mark;

    private final Extras extras;

    private final Buyers buyers;
    private final PurchaseRequests purchases;
    private final SavedLists lists;

    private final Market market;
    private final ProductList list;

    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.SiteOffers> offers;

    PublicSite(ProductList list, Market market, Buyers buyers, PurchaseRequests purchases, SavedLists lists, Extras extras, TransactionTemplate transaction, DSLContext db, JsonMapper json, Sites sites, Pages pages, Shop shop, ShopPages views, Basket basket, Customers customers, StoreOrders orders, OrderDesk desk, Pictures pictures, Visits visits, PageTests tests,
            Records records, Throttle throttle, Jobs jobs, Paper paper, Company.Current companies, Opinions opinions, ProductQuestions questions, org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.SiteOffers> offers) throws IOException {
        this.offers = offers;
        this.extras = extras;
        this.buyers = buyers;
        this.purchases = purchases;
        this.lists = lists;
        this.market = market;
        this.list = list;
        this.questions = questions;
        this.opinions = opinions;
        this.transaction = transaction;
        this.db = db;
        this.json = json;
        this.sites = sites;
        this.pages = pages;
        this.shop = shop;
        this.views = views;
        this.basket = basket;
        this.customers = customers;
        this.orders = orders;
        this.desk = desk;
        this.pictures = pictures;
        this.visits = visits;
        this.tests = tests;
        this.records = records;
        this.throttle = throttle;
        this.jobs = jobs;
        this.paper = paper;
        this.companies = companies;
        style = new ClassPathResource("website/site.css").getContentAsByteArray();
        script = new ClassPathResource("website/site.js").getContentAsByteArray();
        for (var name : List.of("inter", "playfair-display", "fraunces", "nunito", "space-grotesk")) letters.put(name + ".woff2", new ClassPathResource("website/letters/" + name + ".woff2").getContentAsByteArray());
        mark = HexFormat.of().formatHex(Tokens.hash(new String(style, StandardCharsets.UTF_8) + new String(script, StandardCharsets.UTF_8))).substring(0, 12);
    }

    String styleAddress() { return "/s/_/site.css?v=" + mark; }

    private static UUID uuid(String text) {
        try {
            return text == null || text.length() != 36 ? null : UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @GetMapping("/s/_/{file}")
    ResponseEntity<byte[]> file(@PathVariable String file) {
        if (letters.containsKey(file)) return ResponseEntity.ok().contentType(new MediaType("font", "woff2")).cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()).body(letters.get(file));
        boolean css = file.equals("site.css");
        if (!css && !file.equals("site.js")) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(css ? new MediaType("text", "css", StandardCharsets.UTF_8) : new MediaType("text", "javascript", StandardCharsets.UTF_8)).cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()).body(css ? style : script);
    }

    /** Runs the work for the company whose website this is. */
    private ResponseEntity<byte[]> inside(String address, HttpServletRequest request, Supplier<ResponseEntity<byte[]>> work) {
        boolean picture = request.getRequestURI().contains("/picture/");
        throttle.use(picture ? "website picture" : "website", request.getRemoteAddr(), picture ? PICTURES : LOOKS);
        var found = address.matches("[a-z0-9-]{3,40}") ? transaction.execute(s -> sites.company(address)) : null;
        if (found == null) return plain(HttpStatus.NOT_FOUND, "There is no website here");
        try (var ignored = Actor.enter(Actor.system(found.company())); var here = sites.at(found.other())) {
            boolean open = Boolean.TRUE.equals(transaction.execute(s -> {
                var site = sites.get();
                return site != null && site.online() && db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'website' = ANY(modules_off) LIMIT 1") != null;
            }));
            return open ? work.get() : plain(HttpStatus.NOT_FOUND, "This website is not open now");
        }
    }

    private static ResponseEntity<byte[]> plain(HttpStatus status, String text) {
        return ResponseEntity.status(status).contentType(new MediaType("text", "html", StandardCharsets.UTF_8)).cacheControl(CacheControl.noStore()).header("Content-Security-Policy", "default-src 'none'")
                .body(Html.of("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\"><title>{}</title></head><body><h1>{}</h1></body></html>", text, text).toString().getBytes(StandardCharsets.UTF_8));
    }

    private ResponseEntity<byte[]> page(Visit v, HttpStatus status, Page page) {
        var nonce = Tokens.make();
        var url = sites.url(v.site);
        var text = Layout.page(v.site, page, shut(v) ? null : aisles(v.site, v.typed("q", 100)), v.site.base() + "/picture/", nonce, url, styleAddress(), "/s/_/site.js?v=" + mark);
        var answer = ResponseEntity.status(status).contentType(new MediaType("text", "html", StandardCharsets.UTF_8)).cacheControl(CacheControl.noStore())
                .header("Content-Security-Policy", "default-src 'none'; img-src 'self'; style-src 'self' 'nonce-" + nonce + "'; font-src 'self'; script-src 'self'; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'"
                        // Text from people is escaped, so only a real video makes this true.
                        + (text.contains(" data-video=\"") ? "; frame-src https://www.youtube-nocookie.com https://player.vimeo.com" : ""))
                // An order's address is its key, so other websites must not learn it from a link.
                .header("Referrer-Policy", page.hidden() ? "no-referrer" : "strict-origin-when-cross-origin");
        for (var cookie : v.cookies) answer.header(HttpHeaders.SET_COOKIE, cookie);
        return answer.body(text.getBytes(StandardCharsets.UTF_8));
    }

    /** For pages that belong to one visitor. Search engines stay away from them. */
    private ResponseEntity<byte[]> own(Visit v, String title, Html body) { return page(v, HttpStatus.OK, new Page(title, null, v.path, null, true, null, basket.count(v.cart), v.customer != null, body)); }
    private ResponseEntity<byte[]> own(Visit v, HttpStatus status, String title, Html body) { return page(v, status, new Page(title, null, v.path, null, true, null, basket.count(v.cart), v.customer != null, body)); }

    private ResponseEntity<byte[]> go(Visit v, String to) {
        var answer = ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(v.site.base() + to)).cacheControl(CacheControl.noStore());
        for (var cookie : v.cookies) answer.header(HttpHeaders.SET_COOKIE, cookie);
        return answer.build();
    }

    private ResponseEntity<byte[]> missing(Visit v) {
        var to = pages.redirect(v.path);
        if (to != null) return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY).location(URI.create(Words.inside(to, v.site.base()))).cacheControl(CacheControl.maxAge(Duration.ofHours(1))).build();
        return own(v, HttpStatus.NOT_FOUND, "Page not found", Html.of("<div class=\"narrow part center\"><h1>This page is not here</h1><p>It may have moved. Try the menu, or start at the beginning.</p><p><a class=\"button\" href=\"{}\">First page</a></p></div>", v.site.base()));
    }

    // ---- reading

    @GetMapping({"/s/{address}", "/s/{address}/**"})
    ResponseEntity<byte[]> read(@PathVariable String address, HttpServletRequest request) {
        return inside(address, request, () -> {
            // Pictures and papers are not made inside a transaction, as they wait for other services.
            var uri = request.getRequestURI();
            if (uri.endsWith("/pay") && request.getParameter("go") != null) return toPayment(request);
            var picture = "/s/" + address + "/picture/";
            if (uri.startsWith(picture)) return picture(uuid(uri.substring(picture.length())), request.getParameter("w"));
            if (uri.contains("/paper/")) return paper(address, request);
            try {
                return transaction.execute(s -> {
                    var v = new Visit(sites.get(), request);
                    var answer = look(v);
                    if (answer.getStatusCode().is2xxSuccessful() && MediaType.TEXT_HTML.isCompatibleWith(answer.getHeaders().getContentType()) && !v.part(0).matches("basket|checkout|order|account")) {
                        visits.count(sites.now() == null ? v.path : v.site.address() + ":" + (v.path.isEmpty() ? "/" : v.path), word(v));
                        tests.reached("PAGE", v.path.isEmpty() ? "/" : v.path, word(v));
                    }
                    return answer;
                });
            } catch (Problem p) {
                return failed(request, p);
            }
        });
    }

    /** Asks the payment service for a page. That waits for another service, so it is not inside a transaction. */
    private ResponseEntity<byte[]> toPayment(HttpServletRequest request) {
        record Found(UUID order, String code, String back) {}
        var found = transaction.execute(s -> {
            var v = new Visit(sites.get(), request);
            if (!v.part(0).equals("order") || v.parts.length != 3) return null;
            var order = orders.find(v.part(1));
            return new Found(order.id(), v.part(1), sites.url(v.site) + "/order/" + v.part(1));
        });
        if (found == null) return ResponseEntity.notFound().build();
        throttle.use("website payment", request.getRemoteAddr(), 60);
        try {
            return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(orders.payOnline(found.order(), found.back()))).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").build();
        } catch (Problem p) {
            return failed(request, p);
        }
    }

    private byte[] word(Visit v) { return visits.word(v.request.getRemoteAddr(), v.request.getHeader("User-Agent")); }

    private ResponseEntity<byte[]> failed(HttpServletRequest request, Problem p) {
        return transaction.execute(s -> {
            var v = new Visit(sites.get(), request);
            return p.status() == 404 ? missing(v) : own(v, HttpStatus.valueOf(p.status()), "Sorry", Html.of("<div class=\"narrow part center\"><h1>That did not work</h1><p>{}</p><p><a class=\"button\" href=\"{}\">First page</a></p></div>", p.getMessage(), v.site.base()));
        });
    }

    private static Html cookies(Site site, boolean videos) {
        return Html.of("""
                <div class="narrow part text"><h1>Cookies</h1><p>{}</p>{}{}<p>We count visits without cookies and do not keep your internet address with them. There is no advertising and nobody follows you to other websites.</p></div>""",
                site.shop() ? "This website uses two small cookies that it cannot work without. They are made only when you need them, so we do not ask you to choose." : "This website sets no cookies.",
                !site.shop() ? Html.NONE : Html.of("<ul><li><strong>{}</strong>: remembers what is in your basket, for 90 days.</li><li><strong>{}</strong>: keeps you signed in, for 30 days.</li></ul>", BASKET, SESSION),
                videos ? Html.of("<p>Some pages have a video from YouTube or Vimeo. It is loaded only when you press play. That service then knows your internet address and may keep cookies of its own.</p>") : Html.NONE);
    }

    private ResponseEntity<byte[]> picture(UUID id, String width) {
        if (id == null) return ResponseEntity.notFound().build();
        try {
            var found = pictures.get(id, width);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(found.type())).cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()).header("Content-Security-Policy", "default-src 'none'").body(found.content());
        } catch (Problem p) {
            return ResponseEntity.status(p.status()).build();
        }
    }

    private ResponseEntity<byte[]> paper(String address, HttpServletRequest request) {
        var page = transaction.execute(s -> {
            var v = new Visit(sites.get(), request);
            if (v.parts.length != 4 || !v.part(0).equals("order") || !v.part(2).equals("paper")) return null;
            var id = uuid(v.part(3));
            // Only a paper of this very order.
            var order = db.fetchOne("SELECT 1 FROM website.store_order WHERE code = ? LIMIT 1", v.part(1)) == null ? null : orders.find(v.part(1));
            return order == null || !customers.theirs(v.customer, order) || orders.invoices(order).stream().noneMatch(i -> i.id().equals(id)) ? null : paper.record(Accounting.INVOICE, id);
        });
        if (page == null) return ResponseEntity.notFound().build();
        throttle.use("website paper", request.getRemoteAddr(), 60);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").body(paper.pdf(page));
    }

    private ResponseEntity<byte[]> look(Visit v) {
        var site = v.site;
        var first = v.part(0);
        if (v.parts.length == 0) return written(v, "PAGE", "");
        if (v.path.equals("/sitemap.xml")) return map(site, null);
        if (v.path.matches("/sitemap-[0-9]{1,5}\\.xml")) return map(site, Integer.valueOf(v.path.substring(9, v.path.length() - 4)));
        if (v.path.matches("/products(-[0-9]{1,4})?\\.xml") && ProductList.open(site)) {
            int file = v.path.length() == 13 ? 1 : Integer.parseInt(v.path.substring(10, v.path.length() - 4));
            return file < 1 || file > list.files() ? ResponseEntity.notFound().build() : xml(list.make(site, file));
        }
        if (v.path.equals("/find.json")) {
            var typed = v.typed("q", 100);
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore()).body(json.writeValueAsBytes(!site.shop() || shut(v) || typed == null || typed.length() < 2 ? List.of() : views.guesses(site, typed)));
        }
        if (first.equals("blog") && v.parts.length == 1) return blog(v);
        if (first.equals("blog") && v.parts.length == 2) return written(v, "POST", v.part(1));
        // An order can still be followed after the store closed.
        if (first.equals("order") && v.parts.length == 2) return order(v, Wrong.NOTHING, HttpStatus.OK, null);
        if (first.equals("order") && v.parts.length == 4 && v.part(2).equals("file")) {
            throttle.use("website file", v.request.getRemoteAddr(), 60);
            var file = extras.load(orders.find(v.part(1)), uuid(v.part(3)));
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").header("X-Content-Type-Options", "nosniff")
                    .header(HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition.attachment().filename(file.name(), java.nio.charset.StandardCharsets.UTF_8).build().toString()).body(file.content());
        }
        if (first.equals("order") && v.parts.length == 3 && v.part(2).equals("pay")) {
            var order = orders.find(v.part(1));
            if (order.is("state", "WAITING") && order.is("pay", "CARD")) return own(v, "Payment", views.payCard(site, order));
            return order.is("state", "WAITING") && order.is("pay", "TEST") ? own(v, "Payment", views.testPay(site, order)) : go(v, "/order/" + v.part(1));
        }
        if (first.equals("account")) return account(v);
        // A page the company wrote itself goes first.
        if (v.path.equals("/cookies") && pages.shown("PAGE", first) == null) return own(v, "Cookies", cookies(site, db.fetchOne("SELECT 1 FROM website.page WHERE archived_at IS NULL AND state IN ('LIVE', 'CHANGED') AND live @> '{\"blocks\": [{\"kind\": \"VIDEO\"}]}' LIMIT 1") != null));
        if (v.path.equals("/sell") && market.settings().open()) return own(v, "Sell in our store", views.sell(site, market.settings(), false, Wrong.NOTHING));
        if (first.equals("seller") && v.parts.length == 2 && site.shop()) {
            var seller = market.seller(v.part(1));
            if (seller == null || shut(v)) return missing(v);
            return page(v, HttpStatus.OK, new Page(seller.name(), Words.start(seller.about(), 160), "/seller/" + seller.address(), null, false, null, basket.count(v.cart), v.customer != null, views.seller(site, site.base() + "/picture/", seller, shop.of(seller.id(), customers.contact(v.customer)), true)));
        }
        if (v.path.equals("/trade") && site.asks()) return own(v, "Buy as a business", views.trade(site, false, v.customer == null ? null : v.customer.email(), Wrong.NOTHING));
        if (site.shop() && java.util.Set.of("shop", "product", "basket", "compare", "checkout", "quick").contains(first) && shut(v)) return own(v, "For business customers", views.gate(site, v.customer != null));
        if (site.shop() && v.path.equals("/quick")) return own(v, "Order by code", views.quick(site, null, ""));
        if (site.shop()) switch (first) {
            case "shop" -> { if (v.parts.length <= 2) return list(v); }
            case "product" -> { if (v.parts.length == 2) return product(v, v.part(1), null, HttpStatus.OK); }
            case "basket" -> {
                if (v.path.equals("/basket/back")) {
                    var token = v.typed("token", 100);
                    return own(v, "Your basket", views.back(site, token, token != null && basket.waits(token)));
                }
                if (v.parts.length == 1) return basket(v, null, HttpStatus.OK); }
            case "compare" -> {
                var chosen = v.request.getParameterValues("p");
                var products = chosen == null ? List.<Shop.Product>of() : java.util.Arrays.stream(chosen).distinct().limit(ShopPages.MOST_COMPARED).map(a -> shop.product(a, site, customers.contact(v.customer))).filter(java.util.Objects::nonNull).toList();
                return own(v, "Compare", views.compare(site, site.base() + "/picture/", products, products.stream().map(p -> questions.facts(p.id())).toList()));
            }
            case "checkout" -> { return checkout(v, Wrong.NOTHING, HttpStatus.OK); }
            default -> { }
        }
        return v.parts.length == 1 ? written(v, "PAGE", first) : missing(v);
    }

    /** @return null for a website that sells nothing */
    Layout.Aisles aisles(Site site, String search) { return site.shop() ? new Layout.Aisles(shop.categories(), search) : null; }

    View view(Site site, String pictures, String form) { return new View(site, pictures, b -> !site.shop() ? Html.NONE : b.kind().equals("CATEGORIES") ? views.doors(site, pictures, b.most() == null ? 8 : b.most()) : views.cards(shop.some(b.look(), b.category(), b.most() == null ? 8 : b.most()), site, pictures, !site.closed()), this::offers, form, companies.get().timeZone(), companies.get()::moment); }

    /** What other modules let customers start by themselves. Empty when that module is not there, or its page is off. */
    private List<com.modulyard.platform.SiteOffers.Offer> offers(String kind) {
        return offers.stream().filter(o -> o.kind().equals(kind) && db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT ? = ANY(modules_off) LIMIT 1", o.module()) != null).findFirst().map(com.modulyard.platform.SiteOffers::offers).orElse(List.of());
    }

    private ResponseEntity<byte[]> written(Visit v, String kind, String address) {
        var found = tests.choose(pages.shown(kind, address), word(v));
        var site = v.site;
        if (found == null) {
            if (!address.isEmpty()) return missing(v);
            // A shop without a first page of its own shows what it sells.
            if (site.shop()) return list(v);
            return page(v, HttpStatus.OK, new Page(site.name(), site.description(), "", null, false, null, -1, false, Html.of("<section class=\"hero center\"><div class=\"wide\"><div class=\"words\"><h1>{}</h1>{}</div></div></section>", site.name(), Html.when(site.tagline(), "<p>{}</p>"))));
        }
        var live = found.live();
        return page(v, HttpStatus.OK, page(site, found.kind(), found.address(), found.hidden(), live, view(site, site.base() + "/picture/", site.base() + "/message/" + found.id()), sites.url(site), basket.count(v.cart), v.customer != null,
                v.request.getParameter("sent") != null ? "Thank you. We received your message." : null));
    }

    /** What stands on the first page now, or what a new website would start with. */
    Pages.Live home(Site site) {
        var found = pages.shown("PAGE", "");
        return found != null ? found.live() : new Pages.Live(site.name(), null, null, null, companies.get().today(), Starter.home(site));
    }

    /** Also used for the preview, so both always look the same. */
    Page page(Site site, String kind, String address, boolean hidden, Pages.Live live, View view, String url, int count, boolean signedIn, String good) {
        var picture = live.blocks().stream().map(Block::picture).filter(java.util.Objects::nonNull).findFirst().map(id -> url + "/picture/" + id).orElse(null);
        var body = Blocks.show(live.blocks(), view);
        boolean post = kind.equals("POST");
        var company = companies.get();
        if (post) body = Html.of("<article><header class=\"narrow head\"><nav class=\"crumbs\"><a href=\"{}/blog\">Blog</a></nav><h1>{}</h1><p>{}</p></header>{}</article>", site.base(), live.title(), company.date(live.date()),
                Blocks.show(live.blocks(), view).toString().contains("<h1>") ? lower(live.blocks(), view) : body);
        if (good != null) body = Html.join(Html.of("<div class=\"narrow part\"><div class=\"say good\" role=\"status\">{}</div></div>", good), body);
        String data = null;
        if (post) data = json.writeValueAsString(Map.of("@context", "https://schema.org", "@type", "BlogPosting", "headline", live.title(), "datePublished", live.date().toString(), "author", Map.of("@type", "Organization", "name", site.name())));
        else if (address.isEmpty()) data = json.writeValueAsString(Map.of("@context", "https://schema.org", "@type", "Organization", "name", site.name(), "url", url));
        var words = live.searchText() != null ? live.searchText() : live.summary() != null ? live.summary() : address.isEmpty() && site.description() != null ? site.description()
                : live.blocks().stream().filter(b -> !b.kind().equals("COUNTDOWN")).map(Block::text).filter(java.util.Objects::nonNull).findFirst().map(t -> Words.start(t, 160)).orElse(null);
        var title = live.searchTitle() != null ? live.searchTitle() : address.isEmpty() && !post ? site.name() : live.title();
        return new Page(title, words, post ? "/blog/" + address : address.isEmpty() ? "" : "/" + address, picture, hidden, data, count, signedIn, body);
    }

    /** A post has its own heading already, so its blocks start one level lower. */
    private static Html lower(List<Block> blocks, View view) {
        var all = new ArrayList<Block>();
        all.add(new Block("TEXT", null, null, null, null, null, null, "LEFT", null, null, List.of(), null));
        all.addAll(blocks);
        return Blocks.show(all, view);
    }

    private ResponseEntity<byte[]> blog(Visit v) {
        int at = v.number("page") == null ? 0 : Math.clamp(v.number("page").longValue() - 1, 0, 1000);
        var found = pages.posts(at, 11);
        var company = companies.get();
        var posts = found.stream().limit(10).map(p -> Html.of("<li><h2><a href=\"{}/blog/{}\">{}</a></h2><p class=\"muted\">{}</p>{}</li>", v.site.base(), p.address(), p.title(), company.date(p.date()), Html.when(p.summary(), "<p>{}</p>"))).toList();
        var turn = Html.of("<nav class=\"pages\" aria-label=\"Pages\">{}{}</nav>", at > 0 ? Html.of("<a class=\"button plain\" href=\"{}/blog?page={}\">Newer</a>", v.site.base(), at) : Html.NONE, found.size() > 10 ? Html.of("<a class=\"button plain\" href=\"{}/blog?page={}\">Older</a>", v.site.base(), at + 2) : Html.NONE);
        return page(v, HttpStatus.OK, new Page("Blog", "News from " + v.site.name(), "/blog", null, posts.isEmpty(), null, basket.count(v.cart), v.customer != null,
                Html.of("<div class=\"narrow part\"><h1>Blog</h1>{}{}</div>", posts.isEmpty() ? Html.of("<p>There is nothing here yet.</p>") : Html.of("<ul class=\"posts\">{}</ul>", posts), turn)));
    }

    private boolean shut(Visit v) { return v.site.closed() && buyers.of(v.customer) == null; }

    /** Search engines read at most 50,000 addresses from one file. */
    private static final int IN_ONE_MAP = 25_000;

    /** @param part 0 for the pages and categories, or a part of the products from 1; null for the list of all parts, which a small store does not need */
    private ResponseEntity<byte[]> map(Site site, Integer part) {
        var url = sites.url(site);
        boolean sells = site.shop() && !site.closed();
        var range = sells ? shop.range() : null;
        long parts = range == null ? 0 : (range.products() + IN_ONE_MAP - 1) / IN_ONE_MAP;
        if (part != null && (part < 0 || part > parts)) return ResponseEntity.notFound().build();
        var all = new ArrayList<Html>();
        if (part == null && parts > 1) {
            for (long n = 0; n <= parts; n++) all.add(Html.of("<sitemap><loc>{}/sitemap-{}.xml</loc></sitemap>", url, n));
            return xml(Html.of("<?xml version=\"1.0\" encoding=\"UTF-8\"?><sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">{}</sitemapindex>", all));
        }
        if (part == null || part == 0) {
            pages.known().forEach((path, day) -> all.add(Html.of("<url><loc>{}</loc>{}</url>", url + path, day == null ? Html.NONE : Html.of("<lastmod>{}</lastmod>", day))));
            if (sells) all.add(Html.of("<url><loc>{}/shop</loc></url>", url));
            if (sells) for (var c : range.categories()) all.add(Html.of("<url><loc>{}/shop/{}</loc></url>", url, c.address()));
        }
        if (sells && (part == null || part > 0)) for (var r : shop.addresses(IN_ONE_MAP, part == null ? 0 : (part - 1) * IN_ONE_MAP)) all.add(Html.of("<url><loc>{}/product/{}</loc><lastmod>{}</lastmod></url>", url, r.get(0), r.get(1)));
        return xml(Html.of("<?xml version=\"1.0\" encoding=\"UTF-8\"?><urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">{}</urlset>", all));
    }

    private static ResponseEntity<byte[]> xml(Html text) {
        return ResponseEntity.ok().contentType(new MediaType("application", "xml", StandardCharsets.UTF_8)).cacheControl(CacheControl.maxAge(Duration.ofHours(1))).body(text.toString().getBytes(StandardCharsets.UTF_8));
    }

    private ResponseEntity<byte[]> list(Visit v) {
        var site = v.site;
        var categories = shop.categories();
        var here = v.parts.length < 2 ? null : categories.stream().filter(c -> c.address().equals(v.part(1))).findFirst().orElse(null);
        if (v.parts.length == 2 && here == null) return missing(v);
        var sort = v.typed("sort", 10);
        int at = v.number("page") == null ? 0 : Math.clamp(v.number("page").longValue() - 1, 0, 10_000);
        var ask = new Shop.Ask(v.typed("q", 100), here == null ? null : here.id(), v.many("brand").stream().map(PublicSite::uuid).filter(java.util.Objects::nonNull).toList(), v.many("f").stream().filter(f -> f.indexOf(':') > 0).map(f -> f.replaceFirst(":", "\t")).toList(), v.number("least"), v.number("most"), "1".equals(v.request.getParameter("stock")), sort != null && sort.matches(Shop.SORTS) ? sort : null, at);
        var found = shop.find(ask, customers.contact(v.customer));
        // Search engines need each list once, not every way to filter it.
        boolean filtered = v.request.getQueryString() != null && !v.request.getQueryString().matches("page=\\d+");
        var title = ask.search() != null ? "Results for " + ask.search() : here == null ? "Shop" : here.name();
        return page(v, HttpStatus.OK, new Page(title, here == null ? site.description() : here.name() + " from " + site.name(), v.path, null, filtered, null, basket.count(v.cart), v.customer != null, views.list(site, site.base() + "/picture/", categories, here, ask, found)));
    }

    private ResponseEntity<byte[]> product(Visit v, String address, String wrong, HttpStatus status) {
        var site = v.site;
        var buyer = customers.contact(v.customer);
        var p = shop.product(address, site, buyer);
        if (p == null) return missing(v);
        var url = sites.url(site);
        var data = new HashMap<String, Object>(Map.of("@context", "https://schema.org", "@type", "Product", "name", p.name()));
        if (p.summary() != null) data.put("description", p.summary());
        if (p.brand() != null) data.put("brand", Map.of("@type", "Brand", "name", p.brand()));
        if (p.code() != null) data.put("sku", p.code());
        if (!p.pictures().isEmpty()) data.put("image", p.pictures().stream().map(x -> url + "/picture/" + x).toList());
        var reviews = opinions.of(p.id());
        if (reviews.count() > 0) data.put("aggregateRating", Map.of("@type", "AggregateRating", "ratingValue", reviews.average().toPlainString(), "reviewCount", reviews.count()));
        var said = v.request.getParameter("told") != null ? "We will tell you when it is back." : v.request.getParameter("reviewed") != null ? "Thank you for your review. We look at it before it is shown." : v.request.getParameter("asked") != null ? "Thank you. We answer your question by email." : null;
        var typed = new HashMap<String, String>();
        if (wrong != null) v.request.getParameterMap().forEach((name, values) -> typed.put(name, values[0]));
        var more = views.opinions(site, p, reviews, opinions.mayReview(v.customer, p), new Wrong(Map.of(), typed));
        var remember = views.remember(site, p, opinions.wished(v.customer, p.id()), v.customer == null ? null : v.customer.email(), said, new Wrong(Map.of(), typed));
        var company = companies.get();
        data.put("offers", p.choices().stream().map(c -> Map.of("@type", "Offer", "price", c.price().toPlainString(), "priceCurrency", company.currencyCode(), "url", url + "/product/" + p.address(), "availability", "https://schema.org/" + (c.stock().comesOn() != null ? "PreOrder" : c.stock().later() ? "BackOrder" : c.stock().can() ? "InStock" : "OutOfStock"))).toList());
        return page(v, status, new Page(p.searchTitle() == null ? p.name() : p.searchTitle(), p.searchText() != null ? p.searchText() : p.summary() != null ? p.summary() : Words.start(p.about(), 160), "/product/" + p.address(),
                p.pictures().isEmpty() ? null : url + "/picture/" + p.pictures().getFirst(), false, json.writeValueAsString(data), basket.count(v.cart), v.customer != null, Html.join(views.product(site, site.base() + "/picture/", shop.categories(), market.of(p.id()), p, v.id("item"), shop.related(p, buyer), questions.facts(p.id()), reviews, wrong, remember), views.questions(site, p, questions.of(p.id()), v.customer == null ? null : v.customer.email(), new Wrong(Map.of(), typed)), more)));
    }

    private ResponseEntity<byte[]> basket(Visit v, String wrong, HttpStatus status) {
        var sum = v.cart == null ? null : basket.sum(v.cart, v.site, customers.contact(v.customer), false);
        return own(v, status, "Your basket", views.basket(v.site, v.site.base() + "/picture/", sum, wrong, v.customer != null));
    }

    private ResponseEntity<byte[]> checkout(Visit v, Wrong wrong, HttpStatus status) {
        if (v.cart == null || basket.count(v.cart) == 0) return go(v, "/basket");
        var step = v.parts.length == 1 ? "" : v.parts.length == 2 ? v.part(1) : "?";
        if (step.isEmpty()) {
            boolean noParcel = basket.sum(v.cart, v.site, null, false).noParcel(), collect = noParcel || basket.collects("COLLECT");
            var last = v.customer == null ? null : customers.addresses(v.customer).stream().findFirst().orElse(null);
            return own(v, status, "Checkout", views.details(v.site, v.cart, !noParcel && (basket.collects("DELIVER") || !collect), collect, v.customer == null ? null : v.customer.email(), last, wrong, buyers.of(v.customer)));
        }
        if (!v.cart.known()) return go(v, "/checkout");
        var sum = basket.sum(v.cart, v.site, customers.contact(v.customer), false);
        if (step.equals("delivery")) return own(v, status, "Checkout", views.delivery(v.site, v.cart, sum, wrong));
        if (!step.equals("pay")) return missing(v);
        // A time to collect can be gone by now. Then the customer sees why, and chooses again.
        if (sum.way() == null && orders.needsWay(sum)) return status == HttpStatus.OK || v.cart.at() == null ? go(v, "/checkout/delivery") : own(v, status, "Checkout", views.delivery(v.site, v.cart, sum, wrong));
        return own(v, status, "Checkout", views.pay(v.site, v.cart, sum, wrong, buyers.of(v.customer)));
    }

    private ResponseEntity<byte[]> order(Visit v, Wrong wrong, HttpStatus status, String good) {
        var order = orders.find(v.part(1));
        var word = good != null ? good : v.request.getParameter("new") != null ? "Thank you for your order." : v.request.getParameter("back") != null ? "Thank you. We know that you want to send something back." : null;
        var lines = desk.lines(order.link("orderId"));
        return own(v, status, "Order " + order.text("number"), views.order(v.site, market.shown(order.id()), order, lines, orders.invoices(order), customers.theirs(v.customer, order), orders.canReturn(order, v.site), orders.waitingReturn(order) != null, wrong, word, extras.given(order, lines)));
    }

    private ResponseEntity<byte[]> account(Visit v) {
        if (v.path.equals("/account/lists")) {
            if (v.customer == null) return go(v, "/account");
            return own(v, "Saved lists", views.savedLists(v.site, lists.list(v.customer), null));
        }
        if (v.path.equals("/account/purchases")) {
            if (v.customer == null) return go(v, "/account");
            return own(v, "Purchase requests", views.purchases(v.site, purchases.list(buyers.of(v.customer))));
        }
        if (v.path.equals("/account/enter")) {
            var token = v.typed("token", 100);
            return own(v, "Sign in", views.enter(v.site, token, token != null && customers.works(token)));
        }
        if (v.parts.length != 1) return missing(v);
        return own(v, v.customer == null ? "Sign in" : "My account", v.customer == null ? views.signIn(v.site, null, Wrong.NOTHING) : Html.join(views.account(v.site, v.customer, buyers.of(v.customer), orders.of(v.customer), customers.addresses(v.customer)), views.wishes(v.site, opinions.wishes(v.customer))));
    }

    // ---- doing

    /** Browsers say where a form comes from. One on another website cannot act for the visitor here. */
    private boolean foreign(HttpServletRequest request) {
        var from = request.getHeader("Sec-Fetch-Site");
        if (from != null) return !from.equals("same-origin");
        var origin = request.getHeader("Origin");
        return origin != null && !origin.equals(sites.origin());
    }

    @PostMapping({"/s/{address}", "/s/{address}/**"})
    ResponseEntity<byte[]> act(@PathVariable String address, HttpServletRequest request) {
        return inside(address, request, () -> {
            if (foreign(request)) return plain(HttpStatus.FORBIDDEN, "Please send this from the website itself");
            try {
                return transaction.execute(s -> act(new Visit(sites.get(), request)));
            } catch (Problem p) {
                return again(request, p);
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(PublicSite.class).error("A visitor's form failed", e);
                return failed(request, Problem.unavailable("Something went wrong on our side. Nothing was saved. Please try again."));
            }
        });
    }

    /** Shows the same page with what is wrong and everything the person typed. */
    private ResponseEntity<byte[]> again(HttpServletRequest request, Problem p) {
        if (p.status() == 404) return failed(request, p);
        return transaction.execute(s -> {
            var v = new Visit(sites.get(), request);
            var status = HttpStatus.valueOf(p.status());
            var typed = new HashMap<String, String>();
            request.getParameterMap().forEach((name, values) -> typed.put(name, values[0]));
            // At the last step there is no field to mark for what the order itself does not like.
            boolean unseen = v.path.equals("/checkout/pay") && !java.util.Set.of("pay", "terms", "atOnce").containsAll(p.fields().keySet());
            var wrong = new Wrong(p.fields().isEmpty() ? Map.of("", p.getMessage()) : unseen ? Map.of("", String.join(" ", p.fields().values())) : p.fields(), typed);
            return switch (v.part(0)) {
                case "basket" -> {
                    var sold = v.parts.length == 1 && v.id("item") != null ? shop.sold(v.id("item")) : null;
                    yield sold == null ? basket(v, p.getMessage(), status) : product(v, sold.address(), p.getMessage(), status);
                }
                case "product" -> product(v, v.part(1), p.fields().isEmpty() ? p.getMessage() : String.join(" ", p.fields().values()), status);
                case "checkout" -> checkout(v, wrong, status);
                case "order" -> order(v, wrong, status, null);
                case "sell" -> own(v, status, "Sell in our store", views.sell(v.site, market.settings(), false, wrong));
                case "trade" -> own(v, status, "Buy as a business", views.trade(v.site, false, null, wrong));
                case "account" -> {
                    if (v.path.equals("/account/lists") && v.customer != null)
                        yield own(v, status, "Saved lists", Html.join(accountAlert(p), views.savedLists(v.site, lists.list(v.customer), null)));
                    var buyer = buyers.of(v.customer);
                    if (v.path.equals("/account/purchases") && buyer != null)
                        yield own(v, status, "Purchase requests", Html.join(accountAlert(p), views.purchases(v.site, purchases.list(buyer))));
                    yield own(v, status, "Sign in", views.signIn(v.site, null, wrong));
                }
                default -> failed(request, p);
            };
        });
    }

    private static Html accountAlert(Problem problem) {
        return Html.of("<div class=\"narrow part say bad\" role=\"alert\">{}</div>",
                problem.fields().isEmpty() ? problem.getMessage() : String.join(" ", problem.fields().values()));
    }

    private ResponseEntity<byte[]> act(Visit v) {
        var site = v.site;
        if (shut(v) && java.util.Set.of("product", "basket", "checkout", "quick").contains(v.part(0))) throw Problem.notAllowed("Only business customers can order here. Please sign in.");
        return switch (v.part(0)) {
            case "trade" -> askTrade(v);
            case "sell" -> askSell(v);
            case "quick" -> {
                if (!site.shop()) throw Problem.notFound();
                throttle.use("website quick order " + Actor.current().companyId(), v.request.getRemoteAddr(), 60);
                var text = v.request.getParameter("lines");
                if (text == null || text.length() > 20000) throw Problem.invalid("Write the products first.");
                hold(v);
                var added = buyers.add(basket, v.cart, text);
                yield own(v, "Order by code", views.quick(site, added, ""));
            }
            case "message" -> message(v);
            case "product" -> actProduct(v);
            case "account" -> actAccount(v);
            case "order" -> actOrder(v);
            case "basket" -> {
                if (!site.shop()) throw Problem.notFound();
                if (v.path.equals("/basket/back")) {
                    var back = v.typed("token", 100);
                    if (back == null || !basket.waits(back)) yield own(v, "Your basket", views.back(site, "", false));
                    hold(v);
                    basket.bring(back, v.cart);
                    yield go(v, "/basket");
                }
                if (v.parts.length == 1) {
                    if (v.id("item") == null) throw Problem.notFound();
                    hold(v);
                    basket.add(v.cart, v.id("item"), v.number("quantity"));
                    yield go(v, "/basket");
                }
                if (v.cart == null) yield go(v, "/basket");
                if (v.path.equals("/basket/change")) {
                    basket.set(v.cart, v.id("item"), v.request.getParameter("remove") != null ? null : needed(v.number("quantity")));
                    yield go(v, "/basket");
                }
                if (v.path.equals("/basket/coupon")) {
                    // Codes could be guessed otherwise.
                    throttle.use("website coupon " + Actor.current().companyId(), v.request.getRemoteAddr(), 60);
                    var code = v.typed("code", 30);
                    basket.coupon(v.cart, code);
                    yield go(v, "checkout/pay".equals(v.request.getParameter("back")) ? "/checkout/pay" : "/basket");
                }
                if (v.path.equals("/basket/gift")) {
                    // A code is money, so guessing must be slow.
                    throttle.use("website gift card " + Actor.current().companyId(), v.request.getRemoteAddr(), 20);
                    var code = v.typed("code", 40);
                    basket.gift(v.cart, code);
                    yield go(v, "/checkout/pay");
                }
                throw Problem.notFound();
            }
            case "checkout" -> {
                if (!site.shop()) throw Problem.notFound();
                yield actCheckout(v);
            }
            default -> throw Problem.notFound();
        };
    }

    private ResponseEntity<byte[]> askSell(Visit v) {
        if (!market.settings().open()) throw Problem.notFound();
        var a = applicant(v);
        market.ask(a.business(), a.name(), a.email(), a.phone(), Words.text(v.request.getParameter("message"), 1000));
        return own(v, "Thank you", views.sell(v.site, market.settings(), true, Wrong.NOTHING));
    }

    private ResponseEntity<byte[]> askTrade(Visit v) {
        if (!v.site.asks()) throw Problem.notFound();
        var a = applicant(v);
        buyers.ask(v.site, a.business(), a.name(), a.email(), a.phone(), v.typed("tax", 60), Words.text(v.request.getParameter("message"), 1000));
        return own(v, "Thank you", views.trade(v.site, true, null, Wrong.NOTHING));
    }

    private record Applicant(String business, String name, String email, String phone) {}

    private Applicant applicant(Visit v) {
        throttle.use("website trade " + Actor.current().companyId(), v.request.getRemoteAddr(), 10);
        var wrong = new HashMap<String, String>();
        String business = v.typed("business", 120), name = v.typed("name", 120), phone = v.typed("phone", 40), email = null;
        if (business == null) wrong.put("business", "Enter the name of your business.");
        if (name == null) wrong.put("name", "Enter your name.");
        if (phone != null && !phone.matches("[+0-9 ()./-]{5,40}")) wrong.put("phone", "Enter a phone number, or leave this empty.");
        try {
            email = Customers.email(v.request.getParameter("email"));
        } catch (Problem p) {
            wrong.putAll(p.fields());
        }
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        return new Applicant(business, name, email, phone);
    }

    /** Gives the visitor a basket, if there is none yet. */
    private void hold(Visit v) {
        if (v.cart != null) return;
        throttle.use("website basket " + Actor.current().companyId(), v.request.getRemoteAddr(), 200);
        var token = Tokens.make();
        v.cart = basket.start(token);
        v.set(BASKET, token, Duration.ofDays(90));
    }

    private static BigDecimal needed(BigDecimal quantity) {
        if (quantity == null) throw Problem.invalid("Enter how many you want.");
        return quantity;
    }

    private ResponseEntity<byte[]> actCheckout(Visit v) {
        if (v.path.equals("/checkout/pay")) {
            if (v.basketToken == null) return go(v, "/basket");
            if (v.site.termsLink() != null && v.request.getParameter("terms") == null) throw Problem.invalidField("terms", "Please accept the terms first.");
            if (v.request.getParameter("atOnce") == null && v.cart != null && basket.sum(v.cart, v.site, null, false).files()) throw Problem.invalidField("atOnce", "Please tick this first.");
            throttle.use("website order " + Actor.current().companyId(), v.request.getRemoteAddr(), 60);
            var checkout = orders.place(v.basketToken, v.site, v.customer, v.typed("pay", 10), v.typed("seen", 40));
            if (checkout.request() != null) return go(v, "/account/purchases");
            var code = checkout.code();
            tests.reached("ORDER", null, word(v));
            var order = orders.find(code);
            return go(v, "/order/" + code + (order.is("state", "WAITING") && (order.is("pay", "TEST") || order.is("pay", "CARD")) ? "/pay" : "?new"));
        }
        if (v.cart == null) return go(v, "/basket");
        if (v.path.equals("/checkout/delivery")) {
            var way = v.id("way");
            if (way == null) throw Problem.invalid("Choose one.");
            var chosen = basket.sum(v.cart, v.site, customers.contact(v.customer), false).ways().stream().filter(w -> w.id().equals(way)).findFirst().orElseThrow(() -> Problem.invalid("Choose one."));
            java.time.OffsetDateTime at = null;
            if (chosen.times() != null) {
                try {
                    at = java.time.OffsetDateTime.parse(String.valueOf(v.request.getParameter("at-" + way)));
                } catch (java.time.format.DateTimeParseException e) {
                    throw Problem.invalid("Choose a time.");
                }
                if (!Basket.offers(chosen, at)) throw Problem.conflict("This time is not free any more. Please choose another one.");
            }
            basket.way(v.cart, way, at);
            return go(v, "/checkout/pay");
        }
        if (v.parts.length != 1) throw Problem.notFound();
        var r = v.request;
        var sum = basket.who(v.basketToken, v.site, customers.contact(v.customer), buyers.of(v.customer) != null, new Basket.Who(r.getParameter("kind"), r.getParameter("name"), r.getParameter("email"), r.getParameter("phone"), r.getParameter("line1"), r.getParameter("line2"),
                r.getParameter("city"), r.getParameter("postcode"), r.getParameter("note"), r.getParameter("reference"), r.getParameter("remind") != null));
        return go(v, sum.way() == null && orders.needsWay(sum) ? "/checkout/delivery" : "/checkout/pay");
    }

    private ResponseEntity<byte[]> actOrder(Visit v) {
        var order = orders.find(v.part(1));
        var back = "/order/" + v.part(1);
        switch (v.part(2)) {
            case "pay" -> { if ("paid".equals(v.request.getParameter("result"))) orders.testPaid(order.id()); }
            case "cancel" -> {
                if (!StoreOrders.canCancel(order) || order.get("paidOn") != null) throw Problem.conflict("This order cannot be cancelled here any more. Please contact us.");
                orders.cancel(order);
            }
            case "again" -> {
                if (!v.site.shop() || shut(v)) throw Problem.conflict("Please sign in first.");
                throttle.use("website basket " + Actor.current().companyId(), v.request.getRemoteAddr(), 200);
                hold(v);
                int missing = 0;
                for (var line : desk.lines(order.link("orderId"))) {
                    if (line.item() == null) continue;
                    if (shop.sold(line.item()) == null) missing++;
                    else basket.add(v.cart, line.item(), line.quantity());
                }
                return missing == 0 ? go(v, "/basket") : basket(v, missing == 1 ? "One product of that order is not for sale any more." : missing + " products of that order are not for sale any more.", HttpStatus.OK);
            }
            case "trouble" -> market.trouble(order, v.id("part"), Words.text(v.request.getParameter("problem"), 1000));
            case "return" -> {
                var quantities = new HashMap<UUID, BigDecimal>();
                for (var line : desk.lines(order.link("orderId"))) if (v.number("r" + line.line()) != null) quantities.put(line.line(), v.number("r" + line.line()));
                orders.askReturn(order.id(), v.site, quantities, v.typed("reason", 20), Words.text(v.request.getParameter("note"), 1000));
                return go(v, back + "?back");
            }
            default -> throw Problem.notFound();
        }
        return go(v, back);
    }

    private ResponseEntity<byte[]> actAccount(Visit v) {
        if (v.path.equals("/account/lists")) {
            if (!v.site.shop()) throw Problem.notFound();
            var action = v.typed("action", 10);
            if ("save".equals(action)) {
                lists.save(v.customer, v.cart, v.typed("name", 80));
            } else {
                var id = v.id("list");
                if (id == null) throw Problem.invalid("Choose a saved list.");
                if ("remove".equals(action)) lists.delete(v.customer, id);
                else if ("load".equals(action)) {
                    if (shut(v)) throw Problem.notAllowed("Only business customers can order here.");
                    hold(v);
                    var loaded = lists.load(v.customer, id, v.cart, v.site);
                    return own(v, "Saved lists", views.savedLists(v.site, lists.list(v.customer), loaded));
                } else throw Problem.invalid("Choose an action for the saved list.");
            }
            return go(v, "/account/lists");
        }
        if (v.path.equals("/account/purchases")) {
            var id = v.id("request");
            var decision = v.typed("decision", 10);
            if (id == null || !("approve".equals(decision) || "reject".equals(decision))) throw Problem.invalid("Choose a purchase and a decision.");
            purchases.decide(buyers.of(v.customer), id, "approve".equals(decision));
            return go(v, "/account/purchases");
        }
        switch (v.path) {
            case "/account" -> {
                var email = Customers.email(v.request.getParameter("email"));
                throttle.use("website sign-in " + Actor.current().companyId(), v.request.getRemoteAddr(), 20);
                // Nobody can fill somebody else's mailbox from many places.
                throttle.use("website sign-in to " + Actor.current().companyId(), email, 5);
                jobs.add(Email.KIND, new Email(email, "Sign in to " + v.site.name(), "Open this link to sign in. It works once, for 30 minutes.\n\n" + sites.url(v.site) + "/account/enter?token=" + customers.link(email)
                        + "\n\nIf you did not ask for this, you can forget this mail.\n\n" + v.site.name()));
                return own(v, "Look in your mail", views.signIn(v.site, email, Wrong.NOTHING));
            }
            case "/account/enter" -> {
                var token = v.typed("token", 100);
                var secret = token == null ? null : customers.enter(token);
                if (secret == null) return own(v, "Sign in", views.enter(v.site, "", false));
                v.set(SESSION, secret, Duration.ofDays(30));
                return go(v, "/account");
            }
            case "/account/leave" -> {
                customers.leave(v.sessionToken);
                v.set(SESSION, "", Duration.ZERO);
                return go(v, "/account");
            }
            case "/account/forget" -> {
                if (v.customer != null && v.id("address") != null) customers.forget(v.customer, v.id("address"));
                return go(v, "/account");
            }
            default -> throw Problem.notFound();
        }
    }

    private ResponseEntity<byte[]> actProduct(Visit v) {
        var p = v.site.shop() && v.parts.length == 3 ? shop.product(v.part(1), v.site, customers.contact(v.customer)) : null;
        if (p == null) throw Problem.notFound();
        var road = "/product/" + p.address();
        throttle.use("website product " + Actor.current().companyId(), v.request.getRemoteAddr(), 60);
        switch (v.part(2)) {
            case "tell" -> {
                var email = Customers.email(v.request.getParameter("email"));
                throttle.use("website tell " + Actor.current().companyId(), email, 20);
                opinions.tell(p, v.id("item"), email);
                return go(v, road + "?told");
            }
            case "ask" -> {
                var email = Customers.email(v.request.getParameter("email"));
                throttle.use("website ask " + Actor.current().companyId(), email, 10);
                questions.ask(p, v.typed("name", 60), email, Words.text(v.request.getParameter("question"), 2000));
                return go(v, road + "?asked");
            }
            case "wish" -> {
                if (v.customer == null) return go(v, "/account");
                opinions.wish(v.customer, p.id(), "yes".equals(v.request.getParameter("on")));
                return go(v, road);
            }
            case "review" -> {
                opinions.review(v.customer, p, v.number("stars"), v.typed("name", 60), Words.text(v.request.getParameter("text"), 3000));
                return go(v, road + "?reviewed");
            }
            default -> throw Problem.notFound();
        }
    }

    private ResponseEntity<byte[]> message(Visit v) {
        var id = uuid(v.part(1));
        var row = id == null ? null : db.fetchOne("SELECT kind, address FROM website.page WHERE id = ?::uuid AND site_id IS NOT DISTINCT FROM website.this_site() AND state IN ('LIVE', 'CHANGED') AND archived_at IS NULL", id);
        var page = row == null ? null : tests.choose(pages.shown(row.get(0, String.class), row.get(1, String.class)), word(v));
        int at = v.number("block") == null ? -1 : v.number("block").intValue();
        if (page == null || at < 0 || at >= page.live().blocks().size() || !page.live().blocks().get(at).kind().equals("FORM")) throw Problem.notFound();
        var back = (page.kind().equals("POST") ? "/blog/" : "/") + page.address() + "?sent";
        // Only programs fill in the hidden field. They get the same answer.
        if (v.typed("website", 10) != null) return go(v, back);
        var name = v.typed("name", 120);
        var text = Words.text(v.request.getParameter("message"), 5000);
        var email = Customers.email(v.request.getParameter("email"));
        if (name == null || text == null) throw Problem.invalid("Please enter your name and a message.");
        throttle.use("website message " + Actor.current().companyId(), v.request.getRemoteAddr(), 20);
        var all = new StringBuilder(text);
        var block = page.live().blocks().get(at);
        for (int i = 0; i < block.items().size(); i++) if (v.typed("q" + i, 500) != null) all.append("\n\n").append(block.items().get(i).title()).append(": ").append(v.typed("q" + i, 500));
        records.make(MESSAGE, Map.of("title", name + (block.title() == null ? "" : ", " + block.title()), "state", "NEW", "pageId", page.id(), "date", companies.get().today(), "email", email, "text", all.toString()));
        tests.reached("MESSAGE", null, word(v));
        if (v.site.email() != null) jobs.add(Email.KIND, new Email(v.site.email(), "A message from your website", name + " (" + email + ") wrote:\n\n" + all, Map.of("Reply-To", email), null));
        return go(v, back);
    }

    @Configuration
    static class Security {
        /** No sign-in and no cross-site token here: these pages know nobody of the staff, and forms from other websites are refused above. */
        @Bean
        @Order(2)
        @ConditionalOnWebApplication
        SecurityFilterChain websiteSecurity(HttpSecurity http) throws Exception {
            return http.securityMatcher("/s/**").authorizeHttpRequests(r -> r.anyRequest().permitAll()).csrf(AbstractHttpConfigurer::disable)
                    .headers(h -> h.cacheControl(c -> c.disable()))
                    .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)).build();
        }
    }
}
