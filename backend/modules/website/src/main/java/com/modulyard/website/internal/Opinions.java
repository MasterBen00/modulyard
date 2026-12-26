package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.OrderDesk;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Reviews by people who bought something, lists of what somebody wants, and mails when something is back in stock. */
@Component
class Opinions implements Daily {

    private static final int MOST_MAILS = 500;

    record Review(int stars, String name, LocalDate date, String text, String answer) {}
    /** @param average null when nobody wrote a review yet */
    record Reviews(BigDecimal average, int count, List<Review> newest) {}
    record Wish(String address, String name) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final OrderDesk desk;
    private final Shop shop;
    private final Sites sites;
    private final Jobs jobs;
    private final Company.Current companies;

    Opinions(DSLContext db, ObjectProvider<Records> records, OrderDesk desk, Shop shop, Sites sites, Jobs jobs, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.desk = desk;
        this.shop = shop;
        this.sites = sites;
        this.jobs = jobs;
        this.companies = companies;
    }

    Reviews of(UUID product) {
        var sum = db.fetchOne("SELECT avg(stars), count(*)::int FROM website.review WHERE product_id = ?::uuid AND state = 'SHOWN' AND archived_at IS NULL", product);
        int count = sum.get(1, Integer.class);
        if (count == 0) return new Reviews(null, 0, List.of());
        return new Reviews(sum.get(0, BigDecimal.class).setScale(1, RoundingMode.HALF_UP), count, db.resultQuery("SELECT stars, name, date, text, answer FROM website.review WHERE product_id = ?::uuid AND state = 'SHOWN' AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 20", product)
                .fetch(r -> new Review(r.get(0, Integer.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class))));
    }

    /** Only who bought it, got it and signed in with the same email, once for each product. */
    boolean mayReview(Customers.Customer customer, Shop.Product p) {
        if (customer == null || db.fetchOne("SELECT 1 FROM website.review WHERE product_id = ?::uuid AND email = ? LIMIT 1", p.id(), customer.email()) != null) return false;
        var items = new HashSet<UUID>(List.of(p.item()));
        p.choices().forEach(c -> items.add(c.item()));
        return db.fetch("SELECT order_id FROM website.store_order WHERE lower(email) = ? AND state = 'SENT' AND archived_at IS NULL ORDER BY id DESC LIMIT 50", customer.email()).getValues(0, UUID.class).stream()
                .anyMatch(order -> desk.lines(order).stream().anyMatch(l -> items.contains(l.item())));
    }

    void review(Customers.Customer customer, Shop.Product p, BigDecimal stars, String name, String text) {
        if (!mayReview(customer, p)) throw Problem.conflict("You can write one review of something you bought here, after it was sent.");
        if (stars == null || stars.stripTrailingZeros().scale() > 0 || stars.intValue() < 1 || stars.intValue() > 5) throw Problem.invalid("Choose 1 to 5 stars.");
        if (name == null) throw Problem.invalid("Please enter the name to show with your review.");
        var values = new HashMap<String, Object>(Map.of("title", p.name() + ", " + name, "productId", p.id(), "stars", stars.intValue(), "state", "NEW", "date", companies.get().today(), "name", name, "email", customer.email()));
        if (text != null) values.put("text", text);
        records.getObject().make(REVIEW, values);
    }

    boolean wished(Customers.Customer customer, UUID product) {
        return customer != null && db.fetchOne("SELECT 1 FROM website.wish WHERE customer_id = ?::uuid AND product_id = ?::uuid LIMIT 1", customer.id(), product) != null;
    }

    void wish(Customers.Customer customer, UUID product, boolean on) {
        if (!on) db.execute("DELETE FROM website.wish WHERE customer_id = ?::uuid AND product_id = ?::uuid", customer.id(), product);
        else if (db.fetchOne("SELECT 1 FROM website.wish WHERE customer_id = ?::uuid OFFSET 199 LIMIT 1", customer.id()) != null) throw Problem.conflict("Your list is full. Take something off first.");
        else db.execute("INSERT INTO website.wish (company_id, customer_id, product_id) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), customer.id(), product);
    }

    List<Wish> wishes(Customers.Customer customer) {
        return db.resultQuery("SELECT p.address, p.name FROM website.wish w JOIN website.product p ON p.id = w.product_id WHERE w.customer_id = ?::uuid AND p.online AND p.archived_at IS NULL ORDER BY w.created_at DESC", customer.id()).fetch(r -> new Wish(r.get(0, String.class), r.get(1, String.class)));
    }

    void tell(Shop.Product p, UUID item, String email) {
        if (p.choices().stream().noneMatch(c -> c.item().equals(item) && !c.stock().can())) throw Problem.conflict("This is not sold out any more.");
        db.execute("INSERT INTO website.stock_wait (company_id, item_id, product_id, email) VALUES (?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), item, p.id(), email);
    }

    @Override
    public void run(LocalDate today) {
        // Nobody waits for ever, and we do not keep their address longer than needed.
        db.execute("DELETE FROM website.stock_wait WHERE created_at < now() - interval '1 year'");
        var site = sites.get();
        if (site == null || !site.shop()) return;
        int left = MOST_MAILS;
        for (var w : db.fetch("""
                SELECT w.item_id, p.address, p.name, p.without_stock, w.site_id FROM website.stock_wait w JOIN website.product p ON p.id = w.product_id JOIN catalogue.item i ON i.id = w.item_id
                 WHERE p.online AND p.archived_at IS NULL AND i.state = 'ACTIVE' AND i.archived_at IS NULL GROUP BY 1, 2, 3, 4, 5 ORDER BY min(w.created_at) LIMIT 1000""")) {
            if (left <= 0) return;
            var there = sites.of(w.get(4, UUID.class));
            if (!there.online() || !there.shop()) continue;
            if (!shop.stock(site, w.get(0, UUID.class), w.get(3, Boolean.class), BigDecimal.ONE).can()) continue;
            for (var email : db.fetch("DELETE FROM website.stock_wait WHERE item_id = ?::uuid AND email IN (SELECT email FROM website.stock_wait WHERE item_id = ?::uuid AND site_id IS NOT DISTINCT FROM ?::uuid ORDER BY created_at LIMIT ?) RETURNING email", w.get(0), w.get(0), w.get(4), left).getValues(0, String.class)) {
                left--;
                jobs.add(Email.KIND, new Email(email, w.get(2) + " is back", "You asked us to tell you when " + w.get(2) + " is here again. It is:\n\n" + sites.url(there) + "/product/" + w.get(1)
                        + "\n\nWe cannot keep one for you. This is the only mail about it.\n\n" + there.name()));
            }
        }
    }

    @Configuration
    static class Types {
        @Bean
        RecordType websiteReview(ObjectProvider<Records> records) {
            return new RecordType(REVIEW, "Review", "Reviews", "website.review", "title", Field.text("title", "Product and name").asReadOnly().searchable(), Field.link("productId", "Product", PRODUCT).asReadOnly().hiddenInList(), Field.of("stars", "Stars", Kind.WHOLE_NUMBER).asReadOnly(),
                    Field.choice("state", "State", "NEW", "New", "SHOWN", "On the website", "HIDDEN", "Not shown").asReadOnly(), Field.of("date", "Date", Kind.DATE).asReadOnly(), Field.text("name", "Name shown").asReadOnly().hiddenInList(), Field.of("email", "Email", Kind.EMAIL).asReadOnly().hiddenInList(),
                    Field.of("text", "Review", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("answer", "Our answer, shown below it", Kind.LONG_TEXT).hiddenInList())
                    .createdBySystem().sortedBy("-date")
                    .action(new Action("show", "Show on the website", REVIEW + ".edit", false, r -> !r.is("state", "SHOWN"), r -> records.getObject().set(REVIEW, r.id(), Map.of("state", "SHOWN"), "shown on the website")))
                    .action(new Action("hide", "Do not show", REVIEW + ".edit", true, r -> !r.is("state", "HIDDEN"), r -> records.getObject().set(REVIEW, r.id(), Map.of("state", "HIDDEN"), "not shown")));
        }
    }
}
