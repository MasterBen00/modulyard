package com.modulyard.website.internal;

import com.modulyard.accounting.Sums;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.catalogue.SaleGuard;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.website.internal.Sites.Site;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What a visitor wants to buy, and everything it costs. A price is never taken from the browser. */
@Component
class Basket {

    /** @param kind DELIVER or COLLECT */
    record Cart(UUID id, String state, String kind, String name, String email, String phone, String line1, String line2, String city, String postcode, String note, UUID way, String pay, String coupon, String gift, String reference, java.time.OffsetDateTime at) {
        /** Whether the first step of the checkout is filled in. */
        boolean known() { return name != null && email != null && (kind.equals("COLLECT") || line1 != null && city != null); }
        String address() { return line1 == null ? null : String.join(", ", java.util.stream.Stream.of(line1, line2, city, postcode).filter(java.util.Objects::nonNull).toList()); }
    }
    /** @param price of one; @param full before the coupon; @param discount in percent; @param amount after it; @param problem why it cannot be bought now, or null */
    record Line(UUID item, UUID product, String address, String name, UUID picture, int decimals, BigDecimal quantity, BigDecimal price, BigDecimal full, BigDecimal discount, BigDecimal amount, BigDecimal tax, UUID taxGroup, boolean later, String problem) {}
    /** @param on the first day our own drivers have room, or null; @param times when it can be collected, or null when customers do not choose a time */
    record Way(UUID id, String name, String kind, String place, String takes, BigDecimal charge, BigDecimal freeFrom, UUID taxGroup, BigDecimal now, java.time.LocalDate on, List<PickUp.Time> times) {}
    record Coupon(UUID id, String code, String kind, BigDecimal value) {}
    /** @param amount what a gift card pays; @param left on it afterwards */
    record Gift(String code, BigDecimal amount, BigDecimal left) {}
    /** @param total what is still to pay after a gift card; @param noParcel nothing has to be sent; @param payFirst something in it is given at once; @param files some of it can be downloaded;
     * @param saved by the coupon on the goods; @param delivery null until a way is chosen; @param how each step of the sum, in words */
    record Sum(List<Line> lines, BigDecimal goods, BigDecimal saved, Coupon coupon, String couponProblem, List<Way> ways, Way way, BigDecimal delivery, BigDecimal tax, BigDecimal rounding, BigDecimal total, List<String> how, Gift gift, String giftProblem, boolean noParcel, boolean payFirst, boolean files) {
        boolean ok() { return !lines.isEmpty() && lines.stream().allMatch(l -> l.problem() == null); }
    }

    private static final BigDecimal ZERO = BigDecimal.ZERO, HUNDRED = BigDecimal.valueOf(100);
    static final int MOST_LINES = 100;
    private static final String CART = "SELECT id, state, kind, name, email, phone, line1, line2, city, postcode, note, way_id, pay, coupon, gift_code, reference, collect_at FROM website.cart WHERE token_hash = ? AND updated_at > now() - interval '90 days'";

    private final DSLContext db;
    private final Shop shop;
    private final ItemLookup items;
    private final Company.Current companies;
    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.DeliveryPromise> promises;

    private final Extras extras;
    private final PickUp pickUp;
    private final org.springframework.beans.factory.ObjectProvider<SaleGuard> guards;

    Basket(PickUp pickUp, Extras extras, DSLContext db, Shop shop, ItemLookup items, Company.Current companies, org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.DeliveryPromise> promises,
            org.springframework.beans.factory.ObjectProvider<SaleGuard> guards) {
        this.guards = guards;
        this.pickUp = pickUp;
        this.extras = extras;
        this.promises = promises;
        this.db = db;
        this.shop = shop;
        this.items = items;
        this.companies = companies;
    }

    Cart find(String token, boolean lock) {
        if (token == null) return null;
        var r = db.fetchOne(CART + (lock ? " FOR UPDATE" : ""), Tokens.hash(token));
        return r == null ? null : new Cart(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class),
                r.get(8, String.class), r.get(9, String.class), r.get(10, String.class), r.get(11, UUID.class), r.get(12, String.class), r.get(13, String.class), r.get(14, String.class), r.get(15, String.class), r.get(16, java.time.OffsetDateTime.class));
    }

    Cart open(String token) {
        var cart = find(token, false);
        return cart == null || !cart.state().equals("OPEN") ? null : cart;
    }

    void lockOpen(Cart cart) {
        if (db.fetchOne("SELECT id FROM website.cart WHERE id = ?::uuid AND state = 'OPEN' FOR UPDATE", cart.id()) == null)
            throw Problem.conflict("Open a new basket first.");
    }

    Cart start(String token) {
        db.execute("INSERT INTO website.cart (company_id, token_hash) VALUES (?::uuid, ?)", Actor.current().requireCompany(), Tokens.hash(token));
        return find(token, false);
    }

    /** Whether a link from a reminder still works. */
    boolean waits(String back) { return db.fetchOne("SELECT 1 FROM website.cart WHERE back_hash = ? AND state = 'OPEN' LIMIT 1", Tokens.hash(back)) != null; }

    /** Puts the goods of a basket that was left behind into another one. Only the goods: the mail may have gone to a mistyped address. */
    void bring(String back, Cart into) {
        lockOpen(into);
        db.execute("""
                INSERT INTO website.cart_line (company_id, cart_id, item_id, quantity)
                SELECT l.company_id, ?::uuid, l.item_id, l.quantity FROM website.cart_line l JOIN website.cart c ON c.id = l.cart_id WHERE c.back_hash = ? AND c.state = 'OPEN' AND c.id <> ?::uuid
                    ON CONFLICT (company_id, cart_id, item_id) DO NOTHING""", into.id(), Tokens.hash(back), into.id());
        touch(into);
    }

    int count(Cart cart) {
        return cart == null ? 0 : db.fetchSingle("SELECT count(*)::int FROM website.cart_line WHERE cart_id = ?::uuid", cart.id()).get(0, Integer.class);
    }

    private BigDecimal quantity(Shop.Sold sold, BigDecimal quantity) {
        if (quantity == null || quantity.signum() <= 0) throw Problem.invalid("Enter how many you want.");
        if (quantity.stripTrailingZeros().scale() > sold.decimals()) throw Problem.invalid(sold.decimals() == 0 ? "Enter a whole number." : "Use at most " + sold.decimals() + " digits after the point.");
        if (quantity.compareTo(BigDecimal.valueOf(10_000)) > 0) throw Problem.invalid("For more than 10,000, please contact us.");
        return quantity;
    }

    void add(Cart cart, UUID item, BigDecimal quantity) {
        lockOpen(cart);
        var sold = shop.sold(item);
        if (sold == null) throw Problem.invalid("This is not for sale any more.");
        if (count(cart) >= MOST_LINES) throw Problem.invalid("Your basket is full. Please order this first.");
        var now = db.fetchOne("SELECT quantity FROM website.cart_line WHERE cart_id = ?::uuid AND item_id = ?::uuid", cart.id(), item);
        var all = quantity(sold, now == null ? quantity : quantity(sold, quantity).add(now.get(0, BigDecimal.class)));
        for (var why : SaleGuard.ask(guards, java.util.Map.of(item, all), SaleGuard.Where.STORE).values()) throw Problem.conflict(why);
        db.execute("INSERT INTO website.cart_line (company_id, cart_id, item_id, quantity) VALUES (?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT (company_id, cart_id, item_id) DO UPDATE SET quantity = cart_line.quantity + excluded.quantity",
                Actor.current().requireCompany(), cart.id(), item, quantity);
        touch(cart);
    }

    void set(Cart cart, UUID item, BigDecimal quantity) {
        lockOpen(cart);
        if (quantity == null || quantity.signum() == 0) db.execute("DELETE FROM website.cart_line WHERE cart_id = ?::uuid AND item_id = ?::uuid", cart.id(), item);
        else {
            var sold = shop.sold(item);
            db.execute("UPDATE website.cart_line SET quantity = ? WHERE cart_id = ?::uuid AND item_id = ?::uuid", sold == null ? quantity : quantity(sold, quantity), cart.id(), item);
        }
        touch(cart);
    }

    /** Remembers what the basket is worth, for the report on baskets people left. */
    boolean collects(String kind) { return db.fetchOne("SELECT 1 FROM website.delivery_way WHERE archived_at IS NULL AND kind = ? LIMIT 1", kind) != null; }

    /** What somebody typed about themselves, not looked at yet. */
    record Who(String kind, String name, String email, String phone, String line1, String line2, String city, String postcode, String note, String reference, boolean remind) {}

    /** Keeps who the basket is for and where it goes. Where there is one way of delivery, it is taken. */
    Sum who(String token, Site site, UUID buyer, boolean business, Who who) {
        var cart = find(token, true);
        if (cart == null || !cart.state().equals("OPEN")) throw Problem.conflict("Your basket is empty.");
        var wrong = new java.util.HashMap<String, String>();
        var kind = "COLLECT".equals(who.kind()) && collects("COLLECT") || sum(cart, site, null, false).noParcel() ? "COLLECT" : "DELIVER";
        var name = Words.line(who.name(), 120);
        if (name == null) wrong.put("name", "Enter your name.");
        String email = null;
        try {
            email = Customers.email(who.email());
        } catch (Problem p) {
            wrong.putAll(p.fields());
        }
        var phone = Words.line(who.phone(), 40);
        if (phone != null && !phone.matches("[+0-9 ()./-]{5,40}")) wrong.put("phone", "Enter a phone number, or leave this empty.");
        String line1 = Words.line(who.line1(), 200), city = Words.line(who.city(), 100);
        if (kind.equals("DELIVER")) {
            if (line1 == null) wrong.put("line1", "Enter the address.");
            if (city == null) wrong.put("city", "Enter the town.");
        }
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        db.execute("UPDATE website.cart SET kind = ?, name = ?, email = ?, phone = ?, line1 = ?, line2 = ?, city = ?, postcode = ?, note = ?, reference = ?, remind_me = ?, way_id = NULL, collect_at = NULL, updated_at = now() WHERE id = ?::uuid", kind, name, email, phone, line1,
                Words.line(who.line2(), 200), city, Words.line(who.postcode(), 20), Words.text(who.note(), 1000), business ? Words.line(who.reference(), 60) : null, site.remind() && who.remind(), cart.id());
        var sum = sum(open(token), site, buyer, false);
        if (sum.ways().size() != 1) return sum;
        way(cart, sum.ways().getFirst().id(), null);
        return sum(open(token), site, buyer, false);
    }

    /** @param at when it is collected, where customers choose a time */
    void way(Cart cart, UUID way, java.time.OffsetDateTime at) {
        lockOpen(cart);
        db.execute("UPDATE website.cart SET way_id = ?::uuid, collect_at = ?::timestamptz WHERE id = ?::uuid", way, at, cart.id());
    }
    static boolean offers(Way way, java.time.OffsetDateTime at) { return way.times() == null || at != null && way.times().stream().anyMatch(t -> t.at().isEqual(at)); }
    void coupon(Cart cart, String code) { lockOpen(cart); db.execute("UPDATE website.cart SET coupon = ? WHERE id = ?::uuid", code == null ? null : code.toUpperCase(java.util.Locale.ROOT), cart.id()); }
    void gift(Cart cart, String code) { lockOpen(cart); db.execute("UPDATE website.cart SET gift_code = ? WHERE id = ?::uuid", code == null ? null : code.toUpperCase(java.util.Locale.ROOT).replace(" ", ""), cart.id()); }

    private void touch(Cart cart) {
        var worth = ZERO;
        for (var l : db.fetch("SELECT item_id, quantity FROM website.cart_line WHERE cart_id = ?::uuid", cart.id())) {
            var price = shop.price(l.get(0, UUID.class), l.get(1, BigDecimal.class), null);
            if (price != null) worth = worth.add(price.amount().multiply(l.get(1, BigDecimal.class)));
        }
        db.execute("UPDATE website.cart SET worth = ?, updated_at = now() WHERE id = ?::uuid", worth, cart.id());
    }

    List<Way> ways(Cart cart, BigDecimal goods, List<Line> lines, boolean lock) {
        // Nobody can name a day for goods that have to arrive first.
        var promise = cart.address() == null || lines.stream().anyMatch(Line::later) ? null : promises.getIfAvailable();
        return db.resultQuery("SELECT id, name, kind, place, takes, charge, free_from, tax_group_id, places, by_drivers FROM website.delivery_way WHERE archived_at IS NULL AND kind = ? ORDER BY sort, charge, name, id", cart.kind()).fetch().stream()
                .filter(r -> cart.kind().equals("COLLECT") || reaches(r.get(8, String[].class), cart))
                .map(r -> {
                    var on = promise == null || !r.get(9, Boolean.class) ? null : promise.first(cart.address(), null, shop.today().plusDays(1));
                    return new Way(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), on == null ? r.get(4, String.class) : "First on " + on.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + ", " + companies.get().date(on), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, UUID.class),
                        r.get(6) != null && goods.compareTo(r.get(6, BigDecimal.class)) >= 0 ? ZERO : r.get(5, BigDecimal.class), on, pickUp.free(r.get(0, UUID.class), lock));
                }).toList();
    }

    /** A place is a town, or the start of a postcode. No places means everywhere. */
    static boolean reaches(String[] places, Cart cart) {
        if (places == null || places.length == 0) return true;
        var city = plain(cart.city());
        var postcode = plain(cart.postcode());
        for (var place : places) {
            var p = plain(place);
            if (!p.isEmpty() && (p.equals(city) || !postcode.isEmpty() && p.matches(".*[0-9].*") && postcode.startsWith(p))) return true;
        }
        return false;
    }

    private static String plain(String text) { return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", ""); }

    /** @return the coupon, or a Problem that says why it does not count. @param lock when the order is placed, so a last use is given to one customer */
    private Coupon coupon(Cart cart, BigDecimal goods, boolean lock) {
        var today = shop.today();
        var company = companies.get();
        var r = db.fetchOne("SELECT id, code, kind, value, starts_on, ends_on, least, most_uses, once, used FROM website.coupon WHERE code = ? AND archived_at IS NULL" + (lock ? " FOR UPDATE" : ""), cart.coupon());
        if (r == null || r.get(4) != null && r.get(4, java.time.LocalDate.class).isAfter(today)) throw Problem.invalid("We do not know the coupon " + cart.coupon() + ".");
        if (r.get(5) != null && r.get(5, java.time.LocalDate.class).isBefore(today)) throw Problem.invalid("The coupon " + cart.coupon() + " ended on " + company.date(r.get(5, java.time.LocalDate.class)) + ".");
        if (r.get(6) != null && goods.compareTo(r.get(6, BigDecimal.class)) < 0) throw Problem.invalid("The coupon " + cart.coupon() + " counts from " + shop.money(r.get(6, BigDecimal.class)) + ".");
        if (r.get(7) != null && r.get(9, Integer.class) >= r.get(7, Integer.class)) throw Problem.invalid("The coupon " + cart.coupon() + " is used up.");
        if (r.get(8, Boolean.class) && cart.email() != null && db.fetchOne("SELECT 1 FROM website.store_order WHERE coupon_id = ?::uuid AND lower(email) = lower(?) AND state NOT IN ('EXPIRED', 'CANCELLED') LIMIT 1", r.get(0), cart.email()) != null) {
            throw Problem.invalid("You used the coupon " + cart.coupon() + " before. It counts once for each customer.");
        }
        return new Coupon(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class));
    }

    /** @param buyer the contact of somebody who signed in, or null */
    Sum sum(Cart cart, Site site, UUID buyer, boolean lock) {
        var company = companies.get();
        int decimals = Company.decimals(company.currencyCode());
        var today = company.today();
        var how = new ArrayList<String>();
        record Raw(Shop.Sold sold, UUID item, BigDecimal quantity, BigDecimal price, BigDecimal full, UUID group, BigDecimal percent, boolean later, String problem, boolean gift) {}
        var raw = new ArrayList<Raw>();
        BigDecimal goods = ZERO, cards = ZERO;
        boolean parcel = false, files = false;
        for (var l : db.fetch("SELECT item_id, quantity FROM website.cart_line WHERE cart_id = ?::uuid ORDER BY id", cart.id())) {
            UUID item = l.get(0, UUID.class);
            var quantity = l.get(1, BigDecimal.class);
            var sold = shop.sold(item);
            var price = sold == null ? null : shop.price(item, quantity, buyer);
            if (price == null) {
                raw.add(new Raw(sold, item, quantity, ZERO, ZERO, null, null, false, "This is not for sale any more. Please take it out.", false));
                continue;
            }
            boolean gift = extras.gift(item), file = !gift && extras.file(item);
            parcel |= !gift && !file;
            files |= file;
            var stock = shop.stock(site, item, sold.withoutStock(), quantity);
            var refused = SaleGuard.ask(guards, java.util.Map.of(item, quantity), SaleGuard.Where.STORE).get(item);
            var group = items.get(item).taxGroup();
            var percent = group == null ? null : items.taxPercent(group, today).orElse(null);
            var full = quantity.multiply(price.amount()).setScale(decimals, RoundingMode.HALF_UP);
            goods = goods.add(full);
            if (gift) cards = cards.add(full);
            how.add(company.number(quantity) + " x " + sold.name() + " at " + shop.money(price.amount()) + " is " + shop.money(full) + ". " + String.join(". ", price.why()) + ".");
            raw.add(new Raw(sold, item, quantity, price.amount(), full, group, percent, stock.later(),
                    refused != null ? refused : stock.can() ? null : stock.left().signum() == 0 ? "This is sold out. Please take it out." : "Only " + company.number(stock.left()) + " left. Please lower the number.", gift));
        }
        // Money for money: a coupon does not make a gift card cheaper.
        final var discounted = cards;
        Coupon coupon = null;
        String couponProblem = null;
        if (cart.coupon() != null) try {
            coupon = coupon(cart, goods, lock);
        } catch (Problem e) {
            couponProblem = e.getMessage();
        }
        var off = coupon == null ? ZERO : switch (coupon.kind()) {
            case "PERCENT" -> null;
            case "AMOUNT" -> coupon.value().min(goods.subtract(discounted)).setScale(decimals, RoundingMode.HALF_UP);
            default -> ZERO;
        };
        var lines = new ArrayList<Line>();
        BigDecimal net = ZERO.setScale(decimals), tax = net, after = net, rest = off, open = goods.subtract(cards);
        for (var r : raw) {
            BigDecimal discount = null;
            if (r.gift()) discount = null;
            else if (off == null) discount = coupon.value();
            else if (off.signum() > 0 && r.full().signum() > 0) {
                // An amount is spread over the lines by their worth, so each keeps its own tax. What rounding leaves goes on, so the parts always add up.
                var part = rest.multiply(r.full()).divide(open, decimals, RoundingMode.HALF_UP);
                discount = part.multiply(HUNDRED).divide(r.full(), 6, RoundingMode.HALF_UP).stripTrailingZeros();
                rest = rest.subtract(part);
                open = open.subtract(r.full());
            }
            if (discount != null && discount.signum() == 0) discount = null;
            var s = Sums.line(r.quantity(), r.price(), discount, r.percent(), site.taxIncluded(), decimals);
            net = net.add(s.net());
            tax = tax.add(s.tax());
            after = after.add(s.shown());
            lines.add(new Line(r.item(), r.sold() == null ? null : r.sold().product(), r.sold() == null ? null : r.sold().address(), r.sold() == null ? "Something we no longer sell" : r.sold().name(), r.sold() == null ? null : r.sold().picture(),
                    r.sold() == null ? 0 : r.sold().decimals(), r.quantity(), r.price(), r.full(), discount, s.shown(), s.tax(), r.group(), r.later(), r.problem()));
        }
        var saved = goods.subtract(after);
        if (coupon != null && saved.signum() > 0) how.add("The coupon " + coupon.code() + " takes " + (off == null ? company.number(coupon.value()) + (discounted.signum() > 0 ? "% off, not on gift cards, " : "% off everything, ") : "") + shop.money(saved) + " off.");
        var ways = parcel || raw.isEmpty() ? ways(cart, after, lines, lock) : List.<Way>of();
        var way = ways.stream().filter(w -> w.id().equals(cart.way()) && offers(w, cart.at())).findFirst().orElse(null);
        BigDecimal delivery = null;
        if (way != null) {
            boolean free = coupon != null && coupon.kind().equals("DELIVERY") && way.now().signum() > 0;
            delivery = (free ? ZERO : way.now()).setScale(decimals, RoundingMode.HALF_UP);
            how.add(way.name() + ": " + (delivery.signum() > 0 ? shop.money(delivery) + "." : free ? "free with the coupon " + coupon.code() + "." : way.charge().signum() > 0 ? "free, as your order is " + shop.money(way.freeFrom()) + " or more." : "free."));
            if (delivery.signum() > 0) {
                var s = Sums.line(BigDecimal.ONE, delivery, null, way.taxGroup() == null ? null : items.taxPercent(way.taxGroup(), today).orElse(null), site.taxIncluded(), decimals);
                net = net.add(s.net());
                tax = tax.add(s.tax());
            }
        }
        if (tax.signum() > 0) how.add(site.taxIncluded() ? "The prices include " + shop.money(tax) + " tax." : "Tax adds " + shop.money(tax) + ".");
        if (files) how.add("You asked to get your download right after payment, and agreed that it cannot be sent back after that.");
        var step = db.fetchOne("SELECT round_to FROM accounting.settings");
        var rounding = Sums.rounding(net.add(tax), step == null ? null : step.get(0, BigDecimal.class));
        if (rounding.signum() != 0) how.add("The total is rounded by " + shop.money(rounding) + ".");
        var total = net.add(tax).add(rounding);
        Gift gift = null;
        String giftProblem = null;
        if (cart.gift() != null && total.signum() > 0) try {
            var card = extras.look(cart.gift());
            var takes = card.balance().min(total);
            gift = new Gift(card.code(), takes, card.balance().subtract(takes));
            total = total.subtract(takes);
            how.add("The gift card pays " + shop.money(takes) + ". " + (gift.left().signum() == 0 ? "Then it is empty." : "Then " + shop.money(gift.left()) + " is left on it."));
        } catch (Problem e) {
            giftProblem = e.getMessage();
        }
        return new Sum(lines, goods, saved, coupon, couponProblem, ways, way, delivery, tax, rounding, total, how, gift, giftProblem, !parcel && !raw.isEmpty(), files || cards.signum() > 0 || db.fetchOne("SELECT 1 FROM website.cart_line l JOIN catalogue.item i ON i.id = l.item_id JOIN website.product p ON p.item_id = coalesce(i.variant_of_id, i.id) WHERE l.cart_id = ?::uuid AND p.seller_id IS NOT NULL LIMIT 1", cart.id()) != null, files);
    }
}
