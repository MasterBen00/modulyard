package com.modulyard.website.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.sales.OrderDesk;
import com.modulyard.website.internal.Basket.Cart;
import com.modulyard.website.internal.Sites.Site;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.cors.CorsConfiguration;

/**
 * The website and its store as data, for a design or a phone app of the company's own. It gives out only what the website itself shows.
 * There are no cookies: a basket and a customer are known by the secrets in the headers "Basket" and "Customer".
 */
@RestController
@RequestMapping("/s/{address}/api")
class StoreApi {

    record Category(String address, String name, String parent, int products) {}
    record Store(String name, String tagline, String description, String color, String logo, String currency, int decimals, String language, String email, String phone, String place, String hours, boolean sells, boolean onlyBusinesses, boolean taxIncluded, String terms,
            int returnDays, List<Sites.Link> header, List<Sites.Link> footer, List<Category> categories) {}
    record Written(String kind, String address, String title, String summary, LocalDate date, List<Blocks.Block> blocks) {}

    /** @param left only when there are few; @param comesOn the day of a pre-order; @param later it can be ordered now and is sent later */
    record Stock(boolean canBuy, boolean later, BigDecimal left, LocalDate comesOn) {}
    /** @param from there are choices with other prices; @param was the price before, or null */
    record Card(String address, String name, String summary, String picture, BigDecimal price, BigDecimal was, boolean from, Stock stock) {}
    /** @param more there are more than the total says; @param facts what can be chosen, such as a colour. Ask for one with fact=Colour:Red */
    record Products(List<Card> products, long total, boolean more, int pages, List<Shop.Brand> brands, List<Shop.Group> facts) {}
    /** @param item what goes into the basket */
    record Choice(UUID item, String title, BigDecimal price, BigDecimal was, Stock stock) {}
    record Product(String address, String name, String summary, String about, String brand, String code, String unit, int decimals, List<String> pictures, List<Choice> choices, BigDecimal stars, int reviews, List<Card> related) {}

    record Line(UUID item, String address, String name, String picture, BigDecimal quantity, BigDecimal price, BigDecimal amount, boolean later, String problem) {}
    record Way(UUID id, String name, String kind, String place, String takes, BigDecimal charge, List<PickUp.Time> times) {}
    /**
     * @param total what is still to pay, and what an order must repeat; @param needsAddress something has to be sent or collected; @param needsWay a way of delivery must be chosen, and a time where the way has times
     * @param asksAtOnce the customer must agree that downloads start at once; @param pay the ways to pay that are possible now; @param ready an order can be placed
     */
    record BasketView(List<Line> lines, BigDecimal goods, String coupon, BigDecimal saved, String couponProblem, String giftCard, BigDecimal giftAmount, String giftProblem, List<Way> ways, UUID way, OffsetDateTime collectAt, BigDecimal delivery, BigDecimal tax, BigDecimal total,
            String name, String email, boolean needsAddress, boolean needsWay, boolean asksAtOnce, List<String> pay, boolean ready, String reference, boolean businessBuyer) {}
    record OrderLine(String name, BigDecimal quantity, BigDecimal amount) {}
    /** @param page where the customer sees it on the website; @param payAt where they pay now, or null; @param payTo how to send the money, or null */
    record OrderView(String code, String number, String state, String says, LocalDate date, BigDecimal total, LocalDate paidOn, LocalDate readyOn, LocalDate sentOn, OffsetDateTime payBy, String payTo, String payAt, String page, String way, String goesTo, List<OrderLine> lines, String reference, OffsetDateTime collectAt) {}
    record OrderRow(String code, String number, String says, LocalDate date, BigDecimal total, String reference) {}
    record Me(String email, String business, List<OrderRow> orders, List<Customers.Address> addresses) {}

    record Secret(String token) {}
    record Put(UUID item, BigDecimal quantity) {}
    record Codes(String coupon, String giftCard) {}
    record Chosen(UUID way, OffsetDateTime at) {}
    record Place(String pay, BigDecimal total, boolean terms, boolean atOnce) {}
    record SignIn(String email, String returnTo) {}

    /** One call. */
    private final class Call {
        final Site site = sites.get();
        final HttpServletRequest request;
        final Customers.Customer customer;
        final String basketToken;
        final String url;

        Call(HttpServletRequest request) {
            this.request = request;
            if (site == null || !site.online() || !site.api() || db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'website' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
            customer = customers.signedIn(secret("Customer"));
            basketToken = secret("Basket");
            url = sites.url(site);
        }

        private String secret(String name) {
            var value = request.getHeader(name);
            return value == null || value.isBlank() || value.length() > 100 ? null : value.strip();
        }

        String picture(UUID id) { return id == null ? null : url + "/picture/" + id; }
        UUID buyer() { return customers.contact(customer); }
        void slow(String what, int most) { throttle.use("website " + what + " " + Actor.current().companyId(), request.getRemoteAddr(), most); }

        Call selling() {
            if (!site.shop()) throw Problem.notFound();
            if (site.closed() && buyers.of(customer) == null) throw Problem.notAllowed("Only business customers can see and order this. Please sign in.");
            return this;
        }

        Cart cart() {
            var cart = basket.open(basketToken);
            if (cart == null) throw Problem.notFound();
            return cart;
        }
    }

    private final TransactionTemplate transaction;
    private final DSLContext db;
    private final Sites sites;
    private final Pages pages;
    private final Shop shop;
    private final Basket basket;
    private final Customers customers;
    private final Buyers buyers;
    private final PurchaseRequests purchases;
    private final SavedLists lists;
    private final StoreOrders orders;
    private final OrderDesk desk;
    private final Opinions opinions;
    private final Throttle throttle;
    private final Jobs jobs;
    private final Company.Current companies;

    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.accounting.OnlinePayments> online;

    StoreApi(TransactionTemplate transaction, DSLContext db, Sites sites, Pages pages, Shop shop, Basket basket, Customers customers, Buyers buyers, PurchaseRequests purchases, SavedLists lists, StoreOrders orders, OrderDesk desk, Opinions opinions, org.springframework.beans.factory.ObjectProvider<com.modulyard.accounting.OnlinePayments> online, Throttle throttle, Jobs jobs, Company.Current companies) {
        this.online = online;
        this.transaction = transaction;
        this.db = db;
        this.sites = sites;
        this.pages = pages;
        this.shop = shop;
        this.basket = basket;
        this.customers = customers;
        this.buyers = buyers;
        this.purchases = purchases;
        this.lists = lists;
        this.orders = orders;
        this.desk = desk;
        this.opinions = opinions;
        this.throttle = throttle;
        this.jobs = jobs;
        this.companies = companies;
    }

    private Sites.Found company(String address) { return address.matches("[a-z0-9-]{3,40}") ? transaction.execute(s -> sites.company(address)) : null; }

    private <T> T call(String address, HttpServletRequest request, HttpServletResponse response, Function<Call, T> work) {
        throttle.use("website", request.getRemoteAddr(), PublicSite.LOOKS);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        var company = company(address);
        if (company == null) throw Problem.notFound();
        try (var ignored = Actor.enter(Actor.system(company.company())); var here = sites.at(company.other())) {
            return transaction.execute(s -> work.apply(new Call(request)));
        }
    }

    // ---- reading

    @GetMapping("/store")
    Store store(@PathVariable String address, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> {
            var s = c.site;
            var company = companies.get();
            var all = s.shop() ? shop.categories() : List.<Shop.Category>of();
            var categories = all.stream().map(x -> new Category(x.address(), x.name(), all.stream().filter(p -> p.id().equals(x.parent())).map(Shop.Category::address).findFirst().orElse(null), x.products())).toList();
            return new Store(s.name(), s.tagline(), s.description(), s.color(), c.picture(s.logo()), company.currencyCode(), Company.decimals(company.currencyCode()), "en", s.email(), s.phone(), s.place(), s.hours(), s.shop(), s.closed(), s.taxIncluded(), s.termsLink(),
                    s.returnDays(), s.header(), s.footer(), categories);
        });
    }

    /** The first page has an empty address, so it is asked for without one. */
    @GetMapping({"/pages", "/pages/{page}"})
    Written page(@PathVariable String address, @PathVariable(required = false) String page, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> written("PAGE", page == null ? "" : page));
    }

    @GetMapping("/posts")
    List<Pages.Post> posts(@PathVariable String address, @RequestParam(defaultValue = "1") int page, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> pages.posts(Math.clamp(page - 1L, 0, 1000), 10));
    }

    @GetMapping("/posts/{post}")
    Written post(@PathVariable String address, @PathVariable String post, HttpServletRequest request, HttpServletResponse response) { return call(address, request, response, c -> written("POST", post)); }

    private Written written(String kind, String address) {
        var found = pages.shown(kind, address);
        if (found == null) throw Problem.notFound();
        var live = found.live();
        return new Written(found.kind(), found.address(), live.title(), live.summary(), live.date(), live.blocks());
    }

    @GetMapping("/products")
    Products products(@PathVariable String address, @RequestParam(required = false) String search, @RequestParam(required = false) String category, @RequestParam(required = false) List<UUID> brand, @RequestParam(required = false) List<String> fact, @RequestParam(required = false) BigDecimal least,
            @RequestParam(required = false) BigDecimal most, @RequestParam(defaultValue = "false") boolean inStock, @RequestParam(required = false) String sort, @RequestParam(defaultValue = "1") int page, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, call -> {
            var c = call.selling();
            var inside = category == null ? null : shop.categories().stream().filter(x -> x.address().equals(category)).findFirst().orElseThrow(Problem::notFound).id();
            if (sort != null && !sort.matches(Shop.SORTS)) throw Problem.invalidField("sort", "Use sold, new, cheap, dear, stars or name.");
            var facts = fact == null ? List.<String>of() : fact.stream().map(f -> f.replaceFirst(":", "\t")).filter(f -> f.indexOf('\t') > 0).limit(20).toList();
            var found = shop.find(new Shop.Ask(Words.line(search, 100), inside, brand == null ? List.of() : brand.stream().limit(20).toList(), facts, amount(least), amount(most), inStock, sort, Math.clamp(page - 1L, 0, 10_000)), c.buyer());
            return new Products(cards(c, found.cards()), found.total(), found.more(), (int) found.pages(), found.brands(), found.facts());
        });
    }

    @GetMapping("/products/{product}")
    Product product(@PathVariable String address, @PathVariable String product, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, call -> {
            var c = call.selling();
            var p = shop.product(product, c.site, c.buyer());
            if (p == null) throw Problem.notFound();
            var reviews = opinions.of(p.id());
            return new Product(p.address(), p.name(), p.summary(), p.about(), p.brand(), p.code(), p.unit(), p.decimals(), p.pictures().stream().map(c::picture).toList(),
                    p.choices().stream().map(x -> new Choice(x.item(), x.title(), x.price(), x.was(), stock(x.stock()))).toList(), reviews.count() == 0 ? null : reviews.average(), reviews.count(), cards(c, shop.related(p, c.buyer())));
        });
    }

    private static Stock stock(Shop.Stock s) { return s == null ? null : new Stock(s.can(), s.later(), s.left(), s.comesOn()); }
    private static List<Card> cards(Call c, List<Shop.Card> cards) {
        return cards.stream().map(p -> new Card(p.address(), p.name(), p.summary(), c.picture(p.picture()), p.price(), p.was(), p.from(), stock(p.stock()))).toList();
    }

    /** A number such as 1e999999999 would take all the memory when it is written out. */
    private static BigDecimal amount(BigDecimal n) {
        if (n != null && (n.precision() > 18 || Math.abs((long) n.scale()) > 12)) throw Problem.invalid("Use ordinary numbers.");
        return n;
    }

    // ---- the basket

    /** A new, empty basket. Its token is the only way back to it, so the app keeps it. */
    @PostMapping("/basket")
    Secret start(@PathVariable String address, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, call -> {
            var c = call.selling();
            c.slow("basket", 200);
            var token = Tokens.make();
            basket.start(token);
            return new Secret(token);
        });
    }

    @GetMapping("/basket")
    BasketView basket(@PathVariable String address, HttpServletRequest request, HttpServletResponse response) { return call(address, request, response, c -> view(c.selling())); }

    /** Sets how many of an item are in the basket. Zero takes it out. */
    @PutMapping("/basket/lines")
    BasketView line(@PathVariable String address, @RequestBody Put put, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, call -> {
            var c = call.selling();
            var cart = c.cart();
            if (put.item() == null || put.quantity() == null || put.quantity().signum() < 0) throw Problem.invalid("Say which item and how many.");
            var quantity = amount(put.quantity());
            // The same as in the store: the first time it is added, later it is changed.
            boolean there = basket.sum(cart, c.site, c.buyer(), false).lines().stream().anyMatch(l -> l.item().equals(put.item()));
            if (there) basket.set(cart, put.item(), quantity.signum() == 0 ? null : quantity);
            else if (quantity.signum() > 0) basket.add(cart, put.item(), quantity);
            return view(c);
        });
    }

    @PutMapping("/basket/codes")
    BasketView codes(@PathVariable String address, @RequestBody Codes codes, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, call -> {
            var c = call.selling();
            var cart = c.cart();
            String coupon = Words.line(codes.coupon(), 30), gift = Words.line(codes.giftCard(), 40);
            if (coupon != null) c.slow("coupon", 60);
            // A code is money, so guessing must be slow.
            if (gift != null) c.slow("gift card", 20);
            basket.coupon(cart, coupon);
            basket.gift(cart, gift);
            return view(c);
        });
    }

    @PutMapping("/basket/customer")
    BasketView who(@PathVariable String address, @RequestBody Basket.Who who, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, call -> {
            var c = call.selling();
            basket.who(c.basketToken, c.site, c.buyer(), buyers.of(c.customer) != null, who);
            return view(c);
        });
    }

    @PutMapping("/basket/delivery")
    BasketView way(@PathVariable String address, @RequestBody Chosen chosen, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, call -> {
            var c = call.selling();
            var cart = c.cart();
            var way = basket.sum(cart, c.site, c.buyer(), false).ways().stream().filter(w -> w.id().equals(chosen.way())).findFirst().orElseThrow(() -> Problem.invalidField("way", "Choose one of the ways of this basket."));
            if (!Basket.offers(way, chosen.at())) throw Problem.invalidField("at", "Choose one of the times that are free.");
            basket.way(cart, chosen.way(), way.times() == null ? null : chosen.at());
            return view(c);
        });
    }

    private BasketView view(Call c) {
        var cart = c.cart();
        var s = basket.sum(cart, c.site, c.buyer(), false);
        var buyer = buyers.of(c.customer);
        boolean needsWay = s.way() == null && orders.needsWay(s);
        return new BasketView(s.lines().stream().map(l -> new Line(l.item(), l.address(), l.name(), c.picture(l.picture()), l.quantity(), l.price(), l.amount(), l.later(), l.problem())).toList(), s.goods(), cart.coupon(), s.saved(), s.couponProblem(),
                cart.gift(), s.gift() == null ? null : s.gift().amount(), s.giftProblem(), s.ways().stream().map(w -> new Way(w.id(), w.name(), w.kind(), w.place(), w.takes(), w.now(), w.times())).toList(), s.way() == null ? null : s.way().id(), s.way() == null || s.way().times() == null ? null : cart.at(), s.delivery(), s.tax(), s.total(),
                cart.name(), cart.email(), !s.noParcel(), needsWay, s.files(), StoreOrders.waysToPay(c.site, s, buyer, c.site.payCard() && online.getObject().ready()), s.ok() && cart.known() && !needsWay && s.couponProblem() == null && s.giftProblem() == null,
                buyer == null ? null : cart.reference(), buyer != null);
    }

    // ---- orders

    /** Sending the same basket twice gives the same order. */
    @PostMapping("/orders")
    Object order(@PathVariable String address, @RequestBody Place place, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, call -> {
            var c = call.selling();
            if (c.basketToken == null || basket.find(c.basketToken, false) == null) throw Problem.notFound();
            if (c.site.termsLink() != null && !place.terms()) throw Problem.invalidField("terms", "The customer must accept the terms first.");
            var cart = basket.open(c.basketToken);
            if (cart != null && !place.atOnce() && basket.sum(cart, c.site, null, false).files()) throw Problem.invalidField("atOnce", "The customer must agree first that the download starts at once.");
            if (place.total() == null) throw Problem.invalidField("total", "Repeat the total that the customer saw.");
            c.slow("order", 60);
            // 12 and 12.00 are the same total.
            var seen = cart == null ? null : basket.sum(cart, c.site, c.buyer(), false).total();
            var checkout = orders.place(c.basketToken, c.site, c.customer, place.pay(), seen != null && seen.compareTo(amount(place.total())) == 0 ? seen.toPlainString() : "");
            if (checkout.request() != null) {
                response.setStatus(202);
                return checkout.request();
            }
            return view(c, orders.find(checkout.code()));
        });
    }

    /** The code is the key to the order, as in the link of the email. */
    @GetMapping("/orders/{code}")
    OrderView order(@PathVariable String address, @PathVariable String code, HttpServletRequest request, HttpServletResponse response) { return call(address, request, response, c -> view(c, orders.find(code))); }

    private OrderView view(Call c, Rec o) {
        var page = c.url + "/order/" + o.text("code");
        boolean waits = o.is("state", "WAITING");
        return new OrderView(o.text("code"), o.text("number"), o.text("state"), ShopPages.state(o), o.date("date"), o.number("total"), o.date("paidOn"), o.date("readyOn"), o.date("sentOn"), (OffsetDateTime) o.get("payBy"),
                waits && o.is("pay", "BANK") ? c.site.bankText() : null, waits && (o.is("pay", "TEST") || o.is("pay", "CARD")) ? page + "/pay" : null, page, o.text("way"), o.text("address"),
                desk.lines(o.link("orderId")).stream().map(l -> new OrderLine(l.description(), l.quantity(), l.amount())).toList(), o.text("reference"), (OffsetDateTime) o.get("collectAt"));
    }

    // ---- the customer

    record ListName(String name) {}
    record LoadedList(SavedLists.Loaded result, BasketView basket) {}

    @GetMapping("/customer/lists")
    List<SavedLists.Saved> lists(@PathVariable String address, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> lists.list(c.selling().customer));
    }

    @PostMapping("/customer/lists")
    SavedLists.Saved saveList(@PathVariable String address, @RequestBody ListName name, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> lists.save(c.selling().customer, c.cart(), name.name()));
    }

    @PostMapping("/customer/lists/{id}/load")
    LoadedList loadList(@PathVariable String address, @PathVariable UUID id, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> new LoadedList(lists.load(c.selling().customer, id, c.cart(), c.site), view(c)));
    }

    @DeleteMapping("/customer/lists/{id}")
    void deleteList(@PathVariable String address, @PathVariable UUID id, HttpServletRequest request, HttpServletResponse response) {
        call(address, request, response, c -> {
            lists.delete(c.selling().customer, id);
            return null;
        });
    }

    @GetMapping("/customer/purchases")
    List<PurchaseRequests.Request> purchases(@PathVariable String address, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> purchases.list(buyers.of(c.selling().customer)));
    }

    @PostMapping("/customer/purchases/{id}/{decision:approve|reject}")
    PurchaseRequests.Request decide(@PathVariable String address, @PathVariable UUID id, @PathVariable String decision, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> purchases.decide(buyers.of(c.selling().customer), id, decision.equals("approve")));
    }

    /** Sends a link that works once. It leads to the given address, with "token" added, or to the website. */
    @PostMapping("/sign-in")
    void signIn(@PathVariable String address, @RequestBody SignIn ask, HttpServletRequest request, HttpServletResponse response) {
        call(address, request, response, c -> {
            var email = Customers.email(ask.email());
            var back = ask.returnTo() == null || ask.returnTo().isBlank() ? c.url + "/account/enter" : ask.returnTo().strip();
            if (ask.returnTo() != null && !ask.returnTo().isBlank() && !allowed(c.site, back)) throw Problem.invalidField("returnTo", "Add this website or app under Website settings first.");
            c.slow("sign-in", 20);
            throttle.use("website sign-in to " + Actor.current().companyId(), email, 5);
            jobs.add(Email.KIND, new Email(email, "Sign in to " + c.site.name(), "Open this link to sign in. It works once, for 30 minutes.\n\n" + back + (back.contains("?") ? "&" : "?") + "token=" + customers.link(email)
                    + "\n\nIf you did not ask for this, you can forget this mail.\n\n" + c.site.name()));
            return null;
        });
    }

    /** Only to where the company said, or anybody could have customers send their sign-in to them. */
    static boolean allowed(Site site, String to) {
        if (to.length() > 300 || !to.matches("[\\x21-\\x7e]+") || to.contains("#") || to.contains("\\")) return false;
        try {
            var uri = java.net.URI.create(to);
            if (uri.getScheme() == null || uri.getRawUserInfo() != null) return false;
            var scheme = uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            return site.apiSites().contains(scheme.startsWith("http") ? scheme + "://" + String.valueOf(uri.getRawAuthority()).toLowerCase(java.util.Locale.ROOT) : scheme + "://");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Changes the token of the link into the customer's own, which works for 30 days. */
    @PostMapping("/sign-in/enter")
    Secret enter(@PathVariable String address, @RequestBody Secret link, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> {
            c.slow("enter", 60);
            var secret = link.token() == null || link.token().length() > 100 ? null : customers.enter(link.token());
            if (secret == null) throw Problem.invalidField("token", "This link is too old or was used already.");
            return new Secret(secret);
        });
    }

    @DeleteMapping("/sign-in")
    void leave(@PathVariable String address, HttpServletRequest request, HttpServletResponse response) {
        call(address, request, response, c -> {
            customers.leave(c.secret("Customer"));
            return null;
        });
    }

    @GetMapping("/customer")
    Me me(@PathVariable String address, HttpServletRequest request, HttpServletResponse response) {
        return call(address, request, response, c -> {
            if (c.customer == null) throw Problem.notSignedIn("Please sign in first.");
            var buyer = buyers.of(c.customer);
            return new Me(c.customer.email(), buyer == null ? null : buyer.business(), orders.of(c.customer).stream().map(o -> new OrderRow(o.text("code"), o.text("number"), ShopPages.state(o), o.date("date"), o.number("total"), o.text("reference"))).toList(), customers.addresses(c.customer));
        });
    }

    // ---- who may ask from a browser

    /** Browsers let another website read the answers only when the company named it. */
    private CorsConfiguration browsers(HttpServletRequest request) {
        var parts = request.getRequestURI().substring(request.getContextPath().length()).split("/");
        var company = parts.length < 3 ? null : company(parts[2]);
        var rules = new CorsConfiguration();
        rules.setAllowedOrigins(company == null ? List.of() : named(company));
        rules.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
        rules.setAllowedHeaders(List.of("Content-Type", "Basket", "Customer"));
        rules.setMaxAge(Duration.ofHours(1));
        return rules;
    }

    private List<String> named(Sites.Found company) {
        try (var ignored = Actor.enter(Actor.system(company.company())); var here = sites.at(company.other())) {
            var site = transaction.execute(s -> sites.get());
            return site == null || !site.api() ? List.of() : site.apiSites().stream().filter(a -> a.startsWith("http")).toList();
        }
    }

    @Configuration
    static class Security {
        /** Before the rules of the website's own pages, which no other website may use. */
        @Bean
        @Order(1)
        @ConditionalOnWebApplication
        SecurityFilterChain storeApiSecurity(HttpSecurity http, StoreApi api) throws Exception {
            return http.securityMatcher("/s/*/api/**").authorizeHttpRequests(r -> r.anyRequest().permitAll()).csrf(AbstractHttpConfigurer::disable).cors(c -> c.configurationSource(api::browsers))
                    .headers(h -> h.cacheControl(c -> c.disable()))
                    .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)).build();
        }
    }
}
