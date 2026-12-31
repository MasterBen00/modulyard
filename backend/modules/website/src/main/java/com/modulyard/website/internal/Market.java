package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.contacts.PortalPart;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.OrderDesk;
import com.modulyard.website.internal.Sites.Site;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Other businesses that sell in our store. The customer buys from us and pays us. The seller sends the goods and is paid later, less our
 * commission, once the customer had time to say that something is wrong.
 */
@Component
class Market {

    /** @param open anybody can ask to sell; @param account where the cost of what sellers sold is booked; @param unit the unit of what they offer */
    record Settings(boolean open, BigDecimal percent, Integer holdDays, UUID account, UUID unit, String terms) {}
    record Seller(UUID id, String name, String address, String about) {}
    /** What a customer sees of the part one seller sends. */
    record Part(UUID id, String seller, String address, String state, LocalDate sentOn, String tracking, boolean trouble, boolean canSay) {}
    record Money(BigDecimal ready, BigDecimal coming) {}

    /** This long after it was sent a customer can say that something is wrong. */
    private static final int SAY_DAYS = 60;
    private static final int MOST_OFFERS = 200;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<OrderDesk> desk;
    private final ObjectProvider<StoreOrders> orders;
    private final ContactLookup contacts;
    private final Company.Current companies;
    private final Sites sites;
    private final Jobs jobs;
    private final Shop shop;

    private final Pictures pictures;
    private final Products products;

    Market(DSLContext db, ObjectProvider<Records> records, ObjectProvider<OrderDesk> desk, ObjectProvider<StoreOrders> orders, ContactLookup contacts, Company.Current companies, Sites sites, Jobs jobs, Shop shop, Pictures pictures, Products products) {
        this.pictures = pictures;
        this.products = products;
        this.db = db;
        this.records = records;
        this.desk = desk;
        this.orders = orders;
        this.contacts = contacts;
        this.companies = companies;
        this.sites = sites;
        this.jobs = jobs;
        this.shop = shop;
    }

    Settings settings() {
        var r = db.fetchOne("SELECT open, percent, hold_days, account_id, unit_id, terms FROM website.market");
        return r == null ? new Settings(false, new BigDecimal("15"), 14, null, null, null) : new Settings(r.get(0, Boolean.class), r.get(1, BigDecimal.class), r.get(2, Integer.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, String.class));
    }

    private Rec get(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().get(type, id)); }
    private void set(String type, UUID id, Map<String, Object> values, String what) { Actor.withModuleRights(() -> { records.getObject().set(type, id, values, what); return null; }); }

    private void mail(String to, String subject, String text) {
        var site = sites.need();
        jobs.add(Email.KIND, new Email(to, subject, text + "\n\n" + site.name()));
    }

    private void office(String subject, String text) {
        var site = sites.need();
        if (site.email() != null) mail(site.email(), subject, text);
    }

    // ---- sellers

    /** Somebody we know already gets the same answer, so nobody can find out who sells here. */
    void ask(String name, String person, String email, String phone, String message) {
        if (db.fetchOne("SELECT 1 FROM website.seller WHERE lower(email) = lower(?) AND archived_at IS NULL LIMIT 1", email) != null) return;
        var values = new HashMap<String, Object>(Map.of("name", name, "person", person, "email", email));
        values.put("phone", phone);
        values.put("message", message);
        Actor.withModuleRights(() -> records.getObject().make(SELLER, values));
        office(name + " wants to sell in your store", person + " of " + name + " asks to sell in your store. Look at it under Website, Sellers.");
    }

    Seller seller(String address) {
        return db.resultQuery("SELECT id, name, address, about FROM website.seller WHERE address = ? AND state = 'ACTIVE' AND archived_at IS NULL", address).fetchOne(r -> new Seller(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }

    /** Who sells this product, or null when we do. */
    Seller of(UUID product) {
        return db.resultQuery("SELECT s.id, s.name, s.address, s.about FROM website.product p JOIN website.seller s ON s.id = p.seller_id WHERE p.id = ?::uuid", product).fetchOne(r -> new Seller(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }

    private void check(Draft d) {
        if (d.text("email") != null) d.set("email", d.text("email").toLowerCase(Locale.ROOT));
        if (d.text("name") == null) return;
        UUID self = d.isNew() ? null : d.before().id();
        var plain = Words.address(d.text("address") == null ? d.text("name") : d.text("address"));
        if (plain.isEmpty()) plain = "seller";
        var address = plain;
        for (int n = 2; db.fetchOne("SELECT 1 FROM website.seller WHERE address = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", address, self) != null; n++) {
            if (d.text("address") != null) {
                d.problem("address", "Another seller has this address.");
                break;
            }
            address = plain + "-" + n;
        }
        d.set("address", address);
        if (d.number("percent") != null && (d.number("percent").signum() < 0 || d.number("percent").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("percent", "Enter a number from 0 to 100, or leave this empty.");
    }

    private void approve(Rec s) {
        var contact = s.link("contactId");
        if (contact == null) {
            var values = new HashMap<String, Object>(Map.of("name", s.text("name"), "kind", "ORGANISATION", "supplier", true, "email", s.text("email")));
            values.put("phone", s.text("phone"));
            contact = Actor.withModuleRights(() -> records.getObject().make(Contacts.CONTACT, values));
        } else if (!contacts.get(contact).supplier()) set(Contacts.CONTACT, contact, Map.of("supplier", true), "sells in our store");
        if (db.fetchOne("SELECT 1 FROM website.seller WHERE contact_id = ?::uuid AND id <> ?::uuid AND archived_at IS NULL LIMIT 1", contact, s.id()) != null) throw Problem.conflict("This contact is another seller already.");
        if (db.fetchOne("SELECT 1 FROM contacts.portal_person WHERE contact_id = ?::uuid AND lower(email) = lower(?) AND archived_at IS NULL LIMIT 1", contact, s.text("email")) == null) {
            var person = Map.<String, Object>of("name", s.text("person"), "email", s.text("email"), "contactId", contact, "active", true);
            Actor.withModuleRights(() -> records.getObject().make(Contacts.PORTAL_PERSON, person));
        }
        set(SELLER, s.id(), Map.of("state", "ACTIVE", "contactId", contact), "may sell");
        mail(s.text("email"), "You can sell at " + sites.need().name(), "Hello " + s.text("person") + ",\n\nWelcome. " + s.text("name") + " can now sell in our store. Sign in here with this email address to offer products and to see what to send:\n" + sites.portal());
    }

    private void stop(Rec s) {
        set(SELLER, s.id(), Map.of("state", "STOPPED"), "may not sell");
        for (var p : db.fetch("SELECT id FROM website.product WHERE seller_id = ?::uuid AND online AND archived_at IS NULL", s.id()).getValues(0, UUID.class)) set(PRODUCT, p, Map.of("online", false), "the seller stopped");
    }

    // ---- orders

    /** Splits an order that was just placed. Runs with it, so when the last piece is gone nothing of the order stays. */
    void split(Rec order, boolean taxIncluded, boolean collect) {
        record Line(UUID product, String text, BigDecimal quantity, BigDecimal net) {}
        var parts = new LinkedHashMap<UUID, List<Line>>();
        for (var l : desk.getObject().lines(order.link("orderId"))) {
            var p = l.item() == null ? null : db.fetchOne("SELECT p.id, p.seller_id FROM website.product p JOIN catalogue.item i ON p.item_id = coalesce(i.variant_of_id, i.id) WHERE i.id = ?::uuid AND p.seller_id IS NOT NULL", l.item());
            if (p == null) continue;
            if (collect) throw Problem.conflict(l.description() + " comes from another seller, who sends it. It cannot be collected here. Please choose a delivery.");
            if (db.execute("UPDATE website.product SET seller_stock = seller_stock - ? WHERE id = ?::uuid AND seller_stock >= ?", l.quantity(), p.get(0), l.quantity()) == 0) throw Problem.conflict("Somebody else just bought the last " + l.description() + ". Please look at your basket again.");
            parts.computeIfAbsent(p.get(1, UUID.class), x -> new ArrayList<>()).add(new Line(p.get(0, UUID.class), l.description(), l.quantity(), taxIncluded ? l.amount().subtract(l.tax()) : l.amount()));
        }
        var usual = settings().percent();
        for (var e : parts.entrySet()) {
            var seller = get(SELLER, e.getKey());
            var amount = e.getValue().stream().map(Line::net).reduce(BigDecimal.ZERO, BigDecimal::add);
            var percent = seller.number("percent") == null ? usual : seller.number("percent");
            var goods = String.join("\n", e.getValue().stream().map(l -> companies.get().number(l.quantity()) + " x " + l.text()).toList());
            var id = Actor.withModuleRights(() -> records.getObject().make(SELLER_ORDER, new HashMap<>(Map.of("title", order.text("number") + ", " + seller.text("name"), "sellerId", e.getKey(), "orderId", order.id(), "date", order.date("date"), "state", "WAITING",
                    "goods", goods, "amount", amount, "percent", percent, "commission", amount.multiply(percent).divide(BigDecimal.valueOf(100), Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP)))));
            for (var l : e.getValue()) db.execute("INSERT INTO website.seller_order_item (company_id, part_id, product_id, quantity) VALUES (?::uuid, ?::uuid, ?::uuid, ?)", Actor.current().requireCompany(), id, l.product(), l.quantity());
        }
    }

    private List<Rec> parts(UUID order, String... states) {
        return db.fetch("SELECT id FROM website.seller_order WHERE order_id = ?::uuid AND state = ANY(?::text[]) ORDER BY id", order, states).getValues(0, UUID.class).stream().map(id -> get(SELLER_ORDER, id)).toList();
    }

    /** The order is paid and nobody has to look at it first. */
    void release(Rec order) {
        for (var part : parts(order.id(), "WAITING")) {
            set(SELLER_ORDER, part.id(), Map.of("state", "TO_SEND"), "to send");
            var seller = get(SELLER, part.link("sellerId"));
            mail(seller.text("email"), "Please send order " + order.text("number"), "Hello " + seller.text("person") + ",\n\nSomebody bought this from you:\n" + part.text("goods") + "\n\nThe address is in the portal. Say there when it is on its way:\n" + sites.portal());
        }
    }

    boolean waits(UUID order) { return !parts(order, "WAITING", "TO_SEND").isEmpty(); }
    boolean started(UUID order) { return !parts(order, "SENT").isEmpty(); }

    /** The order was cancelled or not paid. */
    void end(Rec order) {
        for (var part : parts(order.id(), "WAITING", "TO_SEND")) {
            for (var i : db.fetch("SELECT product_id, quantity FROM website.seller_order_item WHERE part_id = ?::uuid", part.id())) db.execute("UPDATE website.product SET seller_stock = seller_stock + ? WHERE id = ?::uuid", i.get(1), i.get(0));
            set(SELLER_ORDER, part.id(), Map.of("state", "CANCELLED"), "cancelled");
            if (!part.is("state", "TO_SEND")) continue;
            var seller = get(SELLER, part.link("sellerId"));
            mail(seller.text("email"), "Do not send order " + order.text("number"), "Hello " + seller.text("person") + ",\n\nThis order was cancelled. Please do not send it:\n" + part.text("goods"));
        }
    }

    private void sent(UUID id, String tracking) {
        var part = Actor.withModuleRights(() -> records.getObject().lock(SELLER_ORDER, id));
        if (!part.is("state", "TO_SEND")) throw Problem.conflict("This was sent or cancelled already.");
        var values = new HashMap<String, Object>(Map.of("state", "SENT", "sentOn", companies.get().today()));
        values.put("tracking", tracking);
        set(SELLER_ORDER, id, values, "sent by the seller");
        orders.getObject().sellerSent(part.link("orderId"), part.text("goods"), tracking);
    }

    List<Part> shown(UUID order) {
        var today = companies.get().today();
        return db.resultQuery("""
                SELECT o.id, s.name, s.address, o.state, o.sent_on, o.tracking, EXISTS (SELECT 1 FROM website.dispute d WHERE d.part_id = o.id AND d.state = 'OPEN' AND d.archived_at IS NULL)
                  FROM website.seller_order o JOIN website.seller s ON s.id = o.seller_id WHERE o.order_id = ?::uuid ORDER BY o.id""", order)
                .fetch(r -> new Part(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, String.class), r.get(6, Boolean.class),
                        !r.get(6, Boolean.class) && (r.get(3).equals("TO_SEND") || r.get(3).equals("SENT") && !r.get(4, LocalDate.class).plusDays(SAY_DAYS).isBefore(today))));
    }

    // ---- when something is wrong

    void trouble(Rec order, UUID part, String words) {
        if (words == null) throw Problem.invalidField("problem", "Tell us what is wrong.");
        if (shown(order.id()).stream().noneMatch(p -> p.id().equals(part) && p.canSay())) throw Problem.conflict("We know about this already, or it is too long ago. Please contact us.");
        Actor.withModuleRights(() -> records.getObject().make(DISPUTE, new HashMap<>(Map.of("partId", part, "problem", words))));
    }

    /** Goods of a seller come back through us, so what they cost the seller is decided in the same way. */
    void comesBack(Rec order, Map<UUID, BigDecimal> quantities, String note) {
        for (var part : shown(order.id())) {
            if (!part.canSay()) continue;
            var back = new ArrayList<String>();
            for (var l : desk.getObject().lines(order.link("orderId"))) {
                var many = quantities.get(l.line());
                if (many == null || many.signum() <= 0 || l.item() == null) continue;
                if (db.fetchOne("SELECT 1 FROM website.seller_order_item x JOIN website.product p ON p.id = x.product_id JOIN catalogue.item i ON p.item_id = coalesce(i.variant_of_id, i.id) WHERE x.part_id = ?::uuid AND i.id = ?::uuid LIMIT 1", part.id(), l.item()) != null) back.add(companies.get().number(many) + " x " + l.description());
            }
            if (!back.isEmpty()) trouble(order, part.id(), "The customer wants to send this back:\n" + String.join("\n", back) + (note == null ? "" : "\n" + note));
        }
    }

    private void checkDispute(Draft d) {
        if (d.link("partId") == null) return;
        var part = get(SELLER_ORDER, d.link("partId"));
        if (d.isNew()) {
            if (part.is("state", "CANCELLED")) d.problem("partId", "This was cancelled.");
            if (db.fetchOne("SELECT 1 FROM website.dispute WHERE part_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL LIMIT 1", part.id()) != null) d.problem("partId", "There is an open one for this already.");
        } else if (!d.before().link("partId").equals(part.id())) d.problem("partId", "Make a new one instead.");
        d.set("title", part.text("title"));
        d.set("sellerId", part.link("sellerId"));
        var taken = d.number("takeBack");
        if (taken != null && taken.signum() < 0) d.problem("takeBack", "This cannot be below zero.");
        var before = db.fetchSingle("SELECT coalesce(sum(take_back), 0) FROM website.dispute WHERE part_id = ?::uuid AND state = 'CLOSED' AND archived_at IS NULL", part.id()).get(0, BigDecimal.class);
        if (taken != null && taken.add(before).compareTo(part.number("amount")) > 0) d.problem("takeBack", "This is more than the seller sold in this order: " + shop.money(part.number("amount")) + ".");
    }

    private void told(Rec d) {
        if (!d.is("state", "OPEN") || d.version() > 1) return;
        var seller = get(SELLER, d.link("sellerId"));
        mail(seller.text("email"), "Something is wrong with " + d.text("title"), "Hello " + seller.text("person") + ",\n\nThis was said about your goods:\n" + d.text("problem") + "\n\nPlease answer in the portal. We pay this order out once it is decided:\n" + sites.portal());
        office("Something is wrong with " + d.text("title"), d.text("problem") + "\n\nLook at it under Website, Troubles with sellers.");
    }

    private void close(Rec d) {
        if (d.text("decision") == null) throw Problem.invalidField("decision", "Write down what was decided first. The customer and the seller get it.");
        var taken = d.number("takeBack") == null ? BigDecimal.ZERO : d.number("takeBack");
        set(DISPUTE, d.id(), Map.of("state", "CLOSED", "takeBack", taken), "decided");
        var seller = get(SELLER, d.link("sellerId"));
        var order = get(STORE_ORDER, get(SELLER_ORDER, d.link("partId")).link("orderId"));
        mail(seller.text("email"), "Decided: " + d.text("title"), "Hello " + seller.text("person") + ",\n\nWe decided about this:\n" + d.text("problem") + "\n\n" + d.text("decision") + (taken.signum() == 0 ? "" : "\n\nWe take " + shop.money(taken) + " off your next payout."));
        mail(order.text("email"), "About your order " + order.text("number"), "Hello " + order.text("name") + ",\n\nYou told us that something is wrong. This is what we decided:\n" + d.text("decision"));
    }

    // ---- money

    private static final String OPEN = " o.seller_id = ?::uuid AND o.payout_id IS NULL AND o.archived_at IS NULL ";
    /** Sent long enough ago, paid by the customer, and nothing is wrong with it. */
    private static final String RIPE = OPEN + "AND o.state = 'SENT' AND o.sent_on <= ?::date AND NOT EXISTS (SELECT 1 FROM website.dispute d WHERE d.part_id = o.id AND d.state = 'OPEN' AND d.archived_at IS NULL) AND EXISTS (SELECT 1 FROM website.store_order w WHERE w.id = o.order_id AND w.paid_on IS NOT NULL) ";
    private static final String TAKEN = " FROM website.dispute WHERE seller_id = ?::uuid AND state = 'CLOSED' AND payout_id IS NULL AND archived_at IS NULL ";

    Money money(UUID seller) {
        var ripe = companies.get().today().minusDays(settings().holdDays());
        var ready = db.fetchSingle("SELECT coalesce(sum(o.amount - o.commission), 0) FROM website.seller_order o WHERE" + RIPE, seller, ripe).get(0, BigDecimal.class);
        var all = db.fetchSingle("SELECT coalesce(sum(o.amount - o.commission), 0) FROM website.seller_order o WHERE" + OPEN + "AND o.state <> 'CANCELLED'", seller).get(0, BigDecimal.class);
        var taken = db.fetchSingle("SELECT coalesce(sum(take_back), 0)" + TAKEN, seller).get(0, BigDecimal.class);
        return new Money(ready.subtract(taken), all.subtract(ready));
    }

    /** Makes a draft bill from the seller. Paying it is the usual work of accounting. */
    private void payOut(Rec given) {
        Actor.current().require(SELLER_PAYOUT + ".create");
        var seller = Actor.withModuleRights(() -> records.getObject().lock(SELLER, given.id()));
        var settings = settings();
        if (settings.account() == null) throw Problem.conflict("Choose the account for what sellers sold first, under Website, Marketplace.");
        var today = companies.get().today();
        var ripe = db.fetch("SELECT o.id, o.amount, o.commission FROM website.seller_order o WHERE" + RIPE + "ORDER BY o.id FOR UPDATE", seller.id(), today.minusDays(settings.holdDays()));
        var troubles = db.fetch("SELECT id, take_back" + TAKEN + "ORDER BY id FOR UPDATE", seller.id());
        BigDecimal sales = BigDecimal.ZERO, commission = BigDecimal.ZERO, taken = BigDecimal.ZERO;
        for (var r : ripe) {
            sales = sales.add(r.get(1, BigDecimal.class));
            commission = commission.add(r.get(2, BigDecimal.class));
        }
        for (var r : troubles) taken = taken.add(r.get(1, BigDecimal.class));
        var amount = sales.subtract(commission).subtract(taken);
        if (amount.signum() <= 0) throw Problem.conflict(amount.signum() < 0 ? "The seller owes " + shop.money(amount.negate()) + ". It comes off what they sell next." : "There is nothing to pay out yet.");
        var title = seller.text("name") + ", " + companies.get().date(today);
        var lines = new ArrayList<Map<String, Object>>();
        lines.add(line("Sold in our store, " + ripe.size() + (ripe.size() == 1 ? " order" : " orders"), sales, settings.account()));
        if (commission.signum() > 0) lines.add(line("Our commission", commission.negate(), settings.account()));
        if (taken.signum() > 0) lines.add(line("Taken back after troubles", taken.negate(), settings.account()));
        var bill = Actor.withModuleRights(() -> records.getObject().create(Accounting.BILL, new HashMap<>(Map.of("contactId", seller.link("contactId"), "kind", "NORMAL", "date", today, "reference", "Payout " + companies.get().date(today), "taxIncluded", false,
                "note", "Payout for sales in our store. Add the tax that the seller charges you, if any, before you post it.", "lines", lines))));
        var values = new HashMap<String, Object>(Map.of("title", title, "sellerId", seller.id(), "date", today, "sales", sales, "commission", commission, "taken", taken, "amount", amount, "billId", bill));
        var payout = Actor.withModuleRights(() -> records.getObject().make(SELLER_PAYOUT, values));
        for (var r : ripe) set(SELLER_ORDER, r.get(0, UUID.class), Map.of("payoutId", payout), "in a payout");
        for (var r : troubles) set(DISPUTE, r.get(0, UUID.class), Map.of("payoutId", payout), "in a payout");
        mail(seller.text("email"), "Your payout of " + shop.money(amount), "Hello " + seller.text("person") + ",\n\nWe are paying you out:\nSold: " + shop.money(sales) + "\nOur commission: -" + shop.money(commission) + (taken.signum() == 0 ? "" : "\nTaken back: -" + shop.money(taken)) + "\nTo you: " + shop.money(amount) + "\n\nYou find all your orders in the portal:\n" + sites.portal());
    }

    private static Map<String, Object> line(String text, BigDecimal price, UUID account) { return new HashMap<>(Map.of("description", text, "quantity", BigDecimal.ONE, "price", price, "accountId", account)); }

    // ---- what sellers do in the portal

    /** A new product stays hidden until somebody of us looked at it. */
    private void offer(UUID seller, String name, BigDecimal price, BigDecimal stock, String about, String photo) {
        if (db.fetchSingle("SELECT count(*)::int FROM website.product WHERE seller_id = ?::uuid AND archived_at IS NULL", seller).get(0, Integer.class) >= MOST_OFFERS) throw Problem.conflict("You have " + MOST_OFFERS + " products already. Please write to us.");
        var unit = settings().unit();
        if (unit == null) throw Problem.conflict("We cannot take new products right now. Please write to us.");
        var product = Actor.withModuleRights(() -> {
            var item = records.getObject().create(Catalogue.ITEM, new HashMap<>(Map.of("name", name, "kind", "NON_STOCK", "state", "ACTIVE", "unitId", unit, "salesPrice", price)));
            var values = new HashMap<String, Object>(Map.of("itemId", item, "name", name, "online", false, "sellerId", seller, "sellerStock", stock));
            values.put("about", about);
            return records.getObject().create(PRODUCT, values);
        });
        if (photo != null) products.pictures(product, List.of(pictures.add(name + ".jpg", PortalPart.photo(photo))));
        office("A new product from " + get(SELLER, seller).text("name"), name + " for " + shop.money(price) + " waits for you. " + (photo == null ? "Add pictures" : "Look at its picture, add more") + ", a category and the tax, and put it online under Website, Products in the store.");
    }

    private static BigDecimal amount(String text, String field, boolean money) {
        var clean = text == null ? "" : text.strip().replace(',', '.');
        if (!clean.matches("[0-9]{1,9}([.][0-9]{1,4})?") || money && new BigDecimal(clean).signum() == 0) throw Problem.invalidField(field, money ? "Enter a price above zero, such as 12.50." : "Enter how many you have, such as 10.");
        return new BigDecimal(clean);
    }

    @Configuration
    static class Types {

        private static PortalPart.Ask ask(String key, String title, String kind, boolean required, Object value) { return new PortalPart.Ask(key, title, kind, required, value == null ? null : value instanceof BigDecimal n ? n.stripTrailingZeros().toPlainString() : value.toString()); }

        @Bean
        PortalPart websiteSelling(Market market, DSLContext db, Shop shop, Company.Current companies, ObjectProvider<Records> records) {
            return new PortalPart() {
                @Override public About about() { return new About("website.selling", "Selling in our store", "website", 45); }

                @Override
                public List<Item> items(UUID contact) {
                    var items = new ArrayList<Item>();
                    var seller = db.fetchOne("SELECT id, name, state FROM website.seller WHERE contact_id = ?::uuid AND state <> 'WAITING' AND archived_at IS NULL LIMIT 1", contact);
                    if (seller == null) return items;
                    UUID id = seller.get(0, UUID.class);
                    boolean active = seller.get(2).equals("ACTIVE");
                    var money = market.money(id);
                    var terms = market.settings().terms();
                    var about = new ArrayList<String>(List.of("Ready to pay out: " + shop.money(money.ready()), "Later: " + shop.money(money.coming())));
                    if (terms != null) about.add(terms);
                    items.add(new Item(id, "Your balance", null, shop.money(money.ready()), active ? "You can sell" : "Stopped", false, about, null, !active ? List.of() : List.of(new Act("offer", "Offer a product", List.of(
                            ask("name", "Name of the product", "TEXT", true, null), ask("price", "Price in " + companies.get().currencyCode() + ", as the customer sees it", "NUMBER", true, null), ask("stock", "How many you have", "NUMBER", true, null), ask("about", "What is it like?", "LONG", false, null), ask("photo", "A photo", "PHOTO", false, null))))));
                    for (var r : db.fetch("SELECT d.id, d.title, d.date, d.problem, d.reply, d.decision, d.state, d.take_back FROM website.dispute d WHERE d.seller_id = ?::uuid AND d.archived_at IS NULL AND (d.state = 'OPEN' OR d.updated_at > now() - interval '60 days') ORDER BY d.state DESC, d.id DESC LIMIT 100", id)) {
                        boolean open = r.get(6).equals("OPEN");
                        var said = new ArrayList<String>(List.of(r.get(3, String.class)));
                        if (r.get(4) != null) said.add("You said: " + r.get(4));
                        if (!open) said.add("Decided: " + r.get(5));
                        items.add(new Item(r.get(0, UUID.class), "Something is wrong: " + r.get(1), r.get(2, LocalDate.class), open || r.get(7, BigDecimal.class).signum() == 0 ? null : "-" + shop.money(r.get(7, BigDecimal.class)), open ? r.get(4) == null ? "Please answer" : "We are looking at it" : "Decided", open && r.get(4) == null, said, null,
                                open ? List.of(new Act("reply", "Answer", List.of(ask("reply", "What do you say?", "LONG", true, r.get(4))))) : List.of()));
                    }
                    for (var r : db.fetch("""
                            SELECT o.id, w.number, o.date, o.goods, o.state, o.amount - o.commission, w.name, w.address, w.note, o.sent_on, o.tracking, o.payout_id IS NOT NULL
                              FROM website.seller_order o JOIN website.store_order w ON w.id = o.order_id WHERE o.seller_id = ?::uuid AND o.state <> 'WAITING' AND o.archived_at IS NULL ORDER BY o.state = 'TO_SEND' DESC, o.id DESC LIMIT 200""", id)) {
                        boolean toSend = r.get(4).equals("TO_SEND");
                        var said = new ArrayList<String>(List.of(r.get(3, String.class)));
                        // The address is only for sending, and for asking after a parcel.
                        if (toSend || r.get(9) != null && !r.get(9, LocalDate.class).plusDays(SAY_DAYS).isBefore(companies.get().today())) said.add("Goes to: " + r.get(7, String.class) + (r.get(8) == null ? "" : ". " + r.get(8)));
                        if (r.get(10) != null) said.add("Parcel: " + r.get(10));
                        items.add(new Item(r.get(0, UUID.class), "Order " + r.get(1), r.get(2, LocalDate.class), shop.money(r.get(5, BigDecimal.class)), toSend ? "To send" : r.get(4).equals("CANCELLED") ? "Cancelled" : r.get(11, Boolean.class) ? "Paid out" : "Sent on " + companies.get().date(r.get(9, LocalDate.class)), toSend, said, null,
                                toSend ? List.of(new Act("sent", "I sent it", List.of(ask("tracking", "Number of the parcel, if there is one", "TEXT", false, null)))) : List.of()));
                    }
                    for (var r : db.fetch("SELECT p.id, p.name, i.sales_price, p.seller_stock, p.online FROM website.product p JOIN catalogue.item i ON i.id = p.item_id WHERE p.seller_id = ?::uuid AND p.archived_at IS NULL ORDER BY p.name LIMIT " + MOST_OFFERS, id)) {
                        items.add(new Item(r.get(0, UUID.class), r.get(1, String.class), null, r.get(2) == null ? null : shop.money(r.get(2, BigDecimal.class)), r.get(4, Boolean.class) ? "In the store" : "Not in the store", false, List.of("You have " + companies.get().number(r.get(3, BigDecimal.class))), null,
                                !active ? List.of() : List.of(new Act("change", "Change price or number", List.of(ask("price", "Price in " + companies.get().currencyCode(), "NUMBER", true, r.get(2)), ask("stock", "How many you have", "NUMBER", true, r.get(3)))), new Act("photo", "Add a photo", List.of(ask("photo", "Photo", "PHOTO", true, null))))));
                    }
                    return items;
                }

                @Override
                public String run(String act, UUID contact, UUID item, Map<String, String> values, String who) {
                    switch (act) {
                        case "offer" -> {
                            var name = Words.line(values.get("name"), 120);
                            if (name == null) throw Problem.invalidField("name", "Enter a name.");
                            market.offer(item, name, amount(values.get("price"), "price", true), amount(values.get("stock"), "stock", false), Words.text(values.get("about"), 4000), values.get("photo"));
                            return "Thank you. We look at it, add what is missing and put it in the store.";
                        }
                        case "change" -> {
                            BigDecimal price = amount(values.get("price"), "price", true), stock = amount(values.get("stock"), "stock", false);
                            market.set(PRODUCT, item, Map.of("sellerStock", stock), "number changed by the seller");
                            var id = market.get(PRODUCT, item).link("itemId");
                            var known = market.get(Catalogue.ITEM, id);
                            if (known.number("salesPrice") == null || known.number("salesPrice").compareTo(price) != 0) Actor.withModuleRights(() -> { records.getObject().change(Catalogue.ITEM, id, known.version(), Map.of("salesPrice", price)); return null; });
                            return "Saved.";
                        }
                        case "photo" -> {
                            var all = new ArrayList<>(market.products.pictures(item));
                            all.add(market.pictures.add("photo.jpg", PortalPart.photo(values.get("photo"))));
                            market.products.pictures(item, all);
                            var product = market.get(PRODUCT, item);
                            market.office("A new photo from " + market.get(SELLER, product.link("sellerId")).text("name"), "For " + product.text("name") + ". Look at it under Website, Products in the store.");
                            return "Thank you. The photo is with your product now.";
                        }
                        case "sent" -> {
                            market.sent(item, Words.line(values.get("tracking"), 100));
                            return "Thank you. We told the customer.";
                        }
                        default -> {
                            var reply = Words.text(values.get("reply"), 2000);
                            if (reply == null) throw Problem.invalidField("reply", "Write an answer.");
                            market.set(DISPUTE, item, Map.of("reply", reply), "answered by the seller");
                            market.office("An answer about " + market.get(DISPUTE, item).text("title"), reply + "\n\nDecide it under Website, Troubles with sellers.");
                            return "Thank you. We decide this soon.";
                        }
                    }
                }
            };
        }

        @Bean
        RecordType websiteSeller(ObjectProvider<Market> market) {
            var edit = SELLER + ".edit";
            return new RecordType(SELLER, "Seller", "Sellers", "website.seller", "name", Field.text("name", "Business").asRequired().searchable(), Field.text("person", "Person").asRequired(), Field.of("email", "Email they sign in with", Kind.EMAIL).asRequired().searchable(),
                    Field.of("phone", "Phone", Kind.PHONE).hiddenInList(), Field.choice("state", "State", "WAITING", "Waiting for you", "ACTIVE", "May sell", "STOPPED", "May not sell").startingWith("WAITING").asReadOnly(),
                    Field.of("percent", "Our commission in percent. Empty, the usual one", Kind.DECIMAL), Field.of("about", "About them, on their page", Kind.LONG_TEXT).hiddenInList(), Field.text("address", "Address of their page").hiddenInList(),
                    Field.of("message", "What they wrote", Kind.LONG_TEXT).hiddenInList(), Field.link("contactId", "Contact. Empty makes a new one", Contacts.CONTACT).hiddenInList(), Field.of("date", "Asked on", Kind.DATE).startingWith("TODAY").asReadOnly())
                    .sortedBy("name").beforeSave(d -> {
                        market.getObject().check(d);
                        if (!d.isNew() && d.before().is("state", "ACTIVE") && !java.util.Objects.equals(d.before().link("contactId"), d.link("contactId"))) d.problem("contactId", "The money goes to this contact, so it stays.");
                    })
                    .beforeArchive(s -> { if (s.is("state", "ACTIVE")) throw Problem.conflict("Stop this seller first."); })
                    .action(new Action("approve", "Let them sell", edit, true, s -> !s.is("state", "ACTIVE"), s -> market.getObject().approve(s)))
                    .action(new Action("payout", "Pay out", SELLER_PAYOUT + ".create", true, s -> !s.is("state", "WAITING"), s -> market.getObject().payOut(s)))
                    .action(new Action("stop", "Stop them", edit, true, s -> !s.is("state", "STOPPED"), s -> market.getObject().stop(s)));
        }

        @Bean
        RecordType websiteSellerOrder(ObjectProvider<Market> market) {
            return new RecordType(SELLER_ORDER, "Order of a seller", "Orders of sellers", "website.seller_order", "title", Field.text("title", "Order").asReadOnly().searchable(), Field.link("sellerId", "Seller", SELLER).asReadOnly(), Field.of("date", "Date", Kind.DATE).asReadOnly(),
                    Field.choice("state", "State", "WAITING", "Not paid yet", "TO_SEND", "To send", "SENT", "Sent", "CANCELLED", "Cancelled").asReadOnly(), Field.of("goods", "Goods", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("amount", "Sold for, without tax", Kind.MONEY).asReadOnly(),
                    Field.of("percent", "Commission in percent", Kind.DECIMAL).asReadOnly().hiddenInList(), Field.of("commission", "Our commission", Kind.MONEY).asReadOnly(), Field.of("sentOn", "Sent on", Kind.DATE).asReadOnly(), Field.text("tracking", "Parcel").asReadOnly().hiddenInList(),
                    Field.link("orderId", "Online order", STORE_ORDER).asReadOnly().hiddenInList(), Field.link("payoutId", "Payout", SELLER_PAYOUT).asReadOnly().hiddenInList()).sortedBy("-date").createdBySystem()
                    .action(new Action("sent", "The seller sent it", SELLER_ORDER + ".edit", true, o -> o.is("state", "TO_SEND"), o -> market.getObject().sent(o.id(), null)));
        }

        @Bean
        RecordType websiteDispute(ObjectProvider<Market> market) {
            return new RecordType(DISPUTE, "Trouble with a seller", "Troubles with sellers", "website.dispute", "title", Field.text("title", "Order").asReadOnly().searchable(), Field.link("partId", "Order of the seller", SELLER_ORDER).asRequired().hiddenInList(), Field.link("sellerId", "Seller", SELLER).asReadOnly(),
                    Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asReadOnly(), Field.choice("state", "State", "OPEN", "Open", "CLOSED", "Decided").startingWith("OPEN").asReadOnly(), Field.of("problem", "What is wrong", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.of("reply", "What the seller says", Kind.LONG_TEXT).asReadOnly().hiddenInList(),
                    Field.of("takeBack", "Taken off the seller's payout", Kind.MONEY), Field.of("decision", "What was decided, for the customer and the seller", Kind.LONG_TEXT).hiddenInList(), Field.link("payoutId", "Taken off in", SELLER_PAYOUT).asReadOnly().hiddenInList())
                    .sortedBy("-date").beforeSave(d -> market.getObject().checkDispute(d)).afterSave(d -> market.getObject().told(d)).lockedWhen(d -> d.is("state", "CLOSED") ? java.util.Optional.of("This is decided.") : java.util.Optional.empty())
                    .beforeArchive(d -> { throw Problem.conflict("Decide it instead."); })
                    .action(new Action("close", "Decide", DISPUTE + ".edit", true, d -> d.is("state", "OPEN"), d -> market.getObject().close(d)));
        }

        @Bean
        RecordType websiteSellerPayout() {
            return new RecordType(SELLER_PAYOUT, "Payout to a seller", "Payouts to sellers", "website.seller_payout", "title", Field.text("title", "Payout").asReadOnly().searchable(), Field.link("sellerId", "Seller", SELLER).asReadOnly(), Field.of("date", "Date", Kind.DATE).asReadOnly(), Field.of("sales", "Sold, without tax", Kind.MONEY).asReadOnly(),
                    Field.of("commission", "Our commission", Kind.MONEY).asReadOnly(), Field.of("taken", "Taken back", Kind.MONEY).asReadOnly(), Field.of("amount", "To the seller", Kind.MONEY).asReadOnly(), Field.link("billId", "Bill to post and pay", Accounting.BILL).asReadOnly())
                    .sortedBy("-date").createdBySystem().lockedWhen(p -> java.util.Optional.of("Change the bill instead."));
        }

        @Bean
        com.modulyard.platform.PersonalData websiteSellerData() {
            return new com.modulyard.platform.PersonalData(com.modulyard.platform.PersonalData.Place.of("Sellers in the store", "website.seller").where("lower(t.email) = who.email").erase("person = 'Erased'", "email = 'erased-' || t.id || '@erased.invalid'", "phone", "message").busyWhen("t.state = 'ACTIVE'", "They still sell in your store. Stop them first."));
        }
    }

    @RestController
    @RequestMapping("/api/website/market")
    static class Web {

        record Row(UUID id, String name, String state, BigDecimal ready, BigDecimal coming, int toSend, int troubles) {}
        record View(Settings settings, String sell, List<Row> sellers) {}

        private final DSLContext db;
        private final Market market;
        private final Sites sites;

        Web(DSLContext db, Market market, Sites sites) {
            this.db = db;
            this.market = market;
            this.sites = sites;
        }

        @GetMapping
        @Transactional(readOnly = true)
        public View view() {
            Actor.current().require(SELLER_PAYOUT + ".view");
            var settings = market.settings();
            var site = sites.get();
            var rows = db.fetch("""
                    SELECT s.id, s.name, s.state, (SELECT count(*)::int FROM website.seller_order o WHERE o.seller_id = s.id AND o.state = 'TO_SEND'), (SELECT count(*)::int FROM website.dispute d WHERE d.seller_id = s.id AND d.state = 'OPEN' AND d.archived_at IS NULL)
                      FROM website.seller s WHERE s.archived_at IS NULL ORDER BY s.name, s.id LIMIT 500""").map(r -> {
                var money = market.money(r.get(0, UUID.class));
                return new Row(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), money.ready(), money.coming(), r.get(3, Integer.class), r.get(4, Integer.class));
            });
            return new View(settings, settings.open() && site != null && site.online() ? sites.url(site) + "/sell" : null, rows);
        }

        @PutMapping
        @Transactional
        public void save(@RequestBody Settings s) {
            Actor.current().require(WebsiteTypes.SETTINGS);
            var wrong = new HashMap<String, String>();
            if (s.percent() == null || s.percent().signum() < 0 || s.percent().compareTo(BigDecimal.valueOf(100)) > 0) wrong.put("percent", "Enter a number from 0 to 100.");
            if (s.holdDays() == null || s.holdDays() < 0 || s.holdDays() > 120) wrong.put("holdDays", "Enter 0 to 120 days.");
            if (s.account() != null && db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind IN ('EXPENSE', 'COST_OF_SALES') AND archived_at IS NULL LIMIT 1", s.account()) == null) wrong.put("account", "Choose an expense account or one for the cost of sales.");
            if (s.open() && s.account() == null) wrong.put("account", "Choose where the cost of what sellers sold is booked.");
            if (s.unit() != null && db.fetchOne("SELECT 1 FROM catalogue.unit WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", s.unit()) == null) wrong.put("unit", "Choose a unit.");
            if (s.open() && s.unit() == null) wrong.put("unit", "Choose the unit of what sellers offer, such as pieces.");
            if (s.open() && sites.get() == null) throw Problem.conflict("Set up the website first, under Website settings.");
            if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
            db.execute("""
                    INSERT INTO website.market (company_id, open, percent, hold_days, account_id, unit_id, terms) VALUES (?::uuid, ?, ?, ?, ?::uuid, ?::uuid, ?)
                    ON CONFLICT (company_id) DO UPDATE SET open = excluded.open, percent = excluded.percent, hold_days = excluded.hold_days, account_id = excluded.account_id, unit_id = excluded.unit_id, terms = excluded.terms""",
                    Actor.current().requireCompany(), s.open(), s.percent(), s.holdDays(), s.account(), s.unit(), Words.text(s.terms(), 4000));
        }
    }
}
