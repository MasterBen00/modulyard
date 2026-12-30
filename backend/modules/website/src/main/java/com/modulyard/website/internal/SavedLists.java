package com.modulyard.website.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class SavedLists {
    record Line(UUID item, String name, BigDecimal quantity) {}
    record Saved(UUID id, String name, List<Line> lines) {}
    record SkippedLine(String name, SkipReason reason) {}
    enum SkipReason {
        BASKET_FULL("The basket is full."),
        UNAVAILABLE("This item is no longer available online."),
        QUANTITY_CHANGED("Choose a new quantity for this item."),
        INSUFFICIENT_STOCK("There is not enough stock for the saved quantity.");

        final String message;

        SkipReason(String message) { this.message = message; }
    }
    record Loaded(int added, int alreadyInBasket, List<String> skipped, List<SkippedLine> skippedDetails) {}

    private static final String OWN = " WHERE customer_id = ?::uuid AND site_id IS NOT DISTINCT FROM ?::uuid";

    private final DSLContext db;
    private final Sites sites;
    private final Shop shop;
    private final Basket basket;

    SavedLists(DSLContext db, Sites sites, Shop shop, Basket basket) {
        this.db = db;
        this.sites = sites;
        this.shop = shop;
        this.basket = basket;
    }

    List<Saved> list(Customers.Customer customer) {
        var who = signedIn(customer);
        return db.fetch("SELECT id, name FROM website.saved_list" + OWN + " ORDER BY lower(name), id LIMIT 100", who, sites.now())
                .map(r -> new Saved(r.get(0, UUID.class), r.get(1, String.class), lines(r.get(0, UUID.class))));
    }

    Saved save(Customers.Customer customer, Basket.Cart cart, String rawName) {
        var who = signedIn(customer);
        if (cart == null) throw Problem.conflict("Put something in your basket first.");
        basket.lockOpen(cart);
        if (basket.count(cart) == 0) throw Problem.conflict("Put something in your basket first.");
        var name = Words.line(rawName, 80);
        if (name == null) throw Problem.invalidField("name", "Give the list a name.");
        var row = db.fetchOne("""
                INSERT INTO website.saved_list (company_id, site_id, customer_id, name) VALUES (?::uuid, ?::uuid, ?::uuid, ?)
                ON CONFLICT DO NOTHING RETURNING id
                """, Actor.current().requireCompany(), sites.now(), who, name);
        if (row == null) throw Problem.conflict("There is already a list with this name.");
        var id = row.get(0, UUID.class);
        db.execute("""
                INSERT INTO website.saved_list_line (company_id, list_id, item_id, quantity)
                SELECT company_id, ?::uuid, item_id, quantity FROM website.cart_line WHERE cart_id = ?::uuid
                """, id, cart.id());
        return new Saved(id, name, lines(id));
    }

    Loaded load(Customers.Customer customer, UUID id, Basket.Cart cart, Sites.Site site) {
        var who = signedIn(customer);
        basket.lockOpen(cart);
        if (db.fetchOne("SELECT id FROM website.saved_list" + OWN + " AND id = ?::uuid FOR KEY SHARE", who, sites.now(), id) == null) throw Problem.notFound();
        var present = new java.util.HashSet<>(db.fetch("SELECT item_id FROM website.cart_line WHERE cart_id = ?::uuid", cart.id()).getValues(0, UUID.class));
        var skipped = new ArrayList<SkippedLine>();
        int added = 0, already = 0;
        for (var line : lines(id)) {
            if (present.contains(line.item())) {
                already++;
                continue;
            }
            var reason = skipReason(line, site, present.size() + added);
            if (reason != null) {
                skipped.add(new SkippedLine(line.name(), reason));
            } else {
                basket.add(cart, line.item(), line.quantity());
                added++;
            }
        }
        return new Loaded(added, already, skipped.stream().map(SkippedLine::name).toList(), List.copyOf(skipped));
    }

    private SkipReason skipReason(Line line, Sites.Site site, int inBasket) {
        if (inBasket >= Basket.MOST_LINES) return SkipReason.BASKET_FULL;
        var sold = shop.sold(line.item());
        if (sold == null) return SkipReason.UNAVAILABLE;
        if (line.quantity().stripTrailingZeros().scale() > sold.decimals()) return SkipReason.QUANTITY_CHANGED;
        if (!shop.stock(site, line.item(), sold.withoutStock(), line.quantity()).can()) return SkipReason.INSUFFICIENT_STOCK;
        return null;
    }

    void delete(Customers.Customer customer, UUID id) {
        if (db.execute("DELETE FROM website.saved_list" + OWN + " AND id = ?::uuid", signedIn(customer), sites.now(), id) == 0)
            throw Problem.notFound();
    }

    private List<Line> lines(UUID id) {
        return db.fetch("""
                SELECT l.item_id, i.name, l.quantity FROM website.saved_list_line l JOIN catalogue.item i ON i.id = l.item_id
                WHERE l.list_id = ?::uuid ORDER BY i.name, l.item_id
                """, id).map(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class)));
    }

    private UUID signedIn(Customers.Customer customer) {
        if (customer == null) throw Problem.notSignedIn("Sign in to use your saved lists.");
        return customer.id();
    }
}
