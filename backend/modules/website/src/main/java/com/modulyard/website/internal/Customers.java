package com.modulyard.website.internal;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import com.modulyard.website.internal.Basket.Cart;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** People who buy in the store. Somebody signs in with a link sent to their email address, so there is no password to lose. */
@Component
class Customers {

    record Customer(UUID id, String email) {}
    record Address(UUID id, String name, String phone, String line1, String line2, String city, String postcode) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;

    Customers(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Buyers> buyers) {
        this.buyers = buyers;
        this.db = db;
        this.records = records;
    }

    static String email(String email) {
        var clean = Words.line(email, 200);
        if (clean == null || !clean.matches("[^@\\s<>,;\"]+@[^@\\s<>,;\"]+\\.[^@\\s<>,;\"]+")) throw Problem.invalidField("email", "Enter your email address.");
        return clean.toLowerCase(Locale.ROOT);
    }

    /** @return the private part of a link that works once, for 30 minutes */
    String link(String email) {
        var token = Tokens.make();
        db.execute("INSERT INTO website.sign_in (company_id, token_hash, email, ends_at) VALUES (?::uuid, ?, ?, now() + interval '30 minutes')", Actor.current().requireCompany(), Tokens.hash(token), email);
        return token;
    }

    boolean works(String token) { return db.fetchOne("SELECT 1 FROM website.sign_in WHERE token_hash = ? AND ends_at > now() LIMIT 1", Tokens.hash(token)) != null; }

    /** @return the secret for the customer's browser, which works for 30 days, or null when the link is old or used */
    String enter(String token) {
        var used = db.fetchOne("DELETE FROM website.sign_in WHERE token_hash = ? AND ends_at > now() RETURNING email", Tokens.hash(token));
        if (used == null) return null;
        var company = Actor.current().requireCompany();
        var email = used.get(0, String.class);
        db.execute("INSERT INTO website.customer (company_id, email) VALUES (?::uuid, ?) ON CONFLICT DO NOTHING", company, email);
        var secret = Tokens.make();
        db.execute("INSERT INTO website.customer_session (company_id, token_hash, customer_id, ends_at) SELECT ?::uuid, ?, id, now() + interval '30 days' FROM website.customer WHERE email = ?", company, Tokens.hash(secret), email);
        return secret;
    }

    Customer signedIn(String secret) {
        if (secret == null) return null;
        return db.resultQuery("SELECT c.id, c.email FROM website.customer_session s JOIN website.customer c ON c.id = s.customer_id WHERE s.token_hash = ? AND s.ends_at > now()", Tokens.hash(secret))
                .fetchOne(r -> new Customer(r.get(0, UUID.class), r.get(1, String.class)));
    }

    void leave(String secret) {
        if (secret != null) db.execute("DELETE FROM website.customer_session WHERE token_hash = ?", Tokens.hash(secret));
    }

    private final ObjectProvider<Buyers> buyers;

    /** The contact with this email address. Prices agreed with it count for whoever proved that the address is theirs. */
    UUID contact(Customer customer) {
        if (customer == null) return null;
        var buyer = buyers.getObject().of(customer);
        if (buyer != null) return buyer.contact();
        var known = known(customer.email());
        return known == null || known.blocked() ? null : known.id();
    }

    /**
     * Whether the papers of this order may be opened. Anybody can order with the email address of somebody else, and an invoice shows
     * the name and address we already had. So the customer has to sign in, unless we knew nothing before this order.
     */
    boolean theirs(Customer customer, com.modulyard.platform.records.Rec order) {
        var contact = order.link("contactId");
        return contact != null && contact.equals(contact(customer))
                || db.fetchOne("SELECT 1 FROM contacts.contact c JOIN website.store_order o ON o.contact_id = c.id WHERE o.id = ?::uuid AND c.created_at >= o.created_at LIMIT 1", order.id()) != null;
    }

    private record Known(UUID id, boolean blocked, boolean customer) {}

    private Known known(String email) {
        return db.resultQuery("SELECT id, blocked, customer FROM contacts.contact WHERE lower(email) = lower(?) AND archived_at IS NULL ORDER BY created_at, id LIMIT 1", email)
                .fetchOne(r -> new Known(r.get(0, UUID.class), r.get(1, Boolean.class), r.get(2, Boolean.class)));
    }

    /** Who the order is for. What somebody types in the store never changes a contact we already have. */
    UUID buyer(Cart cart) {
        var known = known(cart.email());
        if (known == null) {
            var values = new HashMap<String, Object>(Map.of("name", cart.name(), "kind", "PERSON", "customer", true, "email", cart.email()));
            values.put("phone", cart.phone());
            if (cart.line1() != null) {
                var address = new HashMap<String, Object>(Map.of("purpose", "DELIVERY", "line1", cart.line1()));
                address.put("line2", cart.line2());
                address.put("city", cart.city());
                address.put("postcode", cart.postcode());
                values.put("addresses", List.of(address));
            }
            return Actor.withModuleRights(() -> records.getObject().make(Contacts.CONTACT, values));
        }
        if (known.blocked()) throw Problem.conflict("We cannot take this order online. Please contact us.");
        if (!known.customer()) records.getObject().set(Contacts.CONTACT, known.id(), Map.of("customer", true), "ordered online");
        return known.id();
    }

    List<Address> addresses(Customer customer) {
        return new ArrayList<>(db.resultQuery("SELECT id, name, phone, line1, line2, city, postcode FROM website.customer_address WHERE customer_id = ?::uuid ORDER BY used_at DESC, id LIMIT 20", customer.id())
                .fetch(r -> new Address(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class))));
    }

    void remember(Customer customer, Cart cart) {
        if (customer == null || cart.line1() == null || cart.city() == null) return;
        db.execute("DELETE FROM website.customer_address WHERE customer_id = ?::uuid AND lower(line1) = lower(?) AND lower(city) = lower(?)", customer.id(), cart.line1(), cart.city());
        db.execute("INSERT INTO website.customer_address (company_id, customer_id, name, phone, line1, line2, city, postcode) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?)",
                Actor.current().requireCompany(), customer.id(), cart.name(), cart.phone(), cart.line1(), cart.line2(), cart.city(), cart.postcode());
    }

    void forget(Customer customer, UUID address) { db.execute("DELETE FROM website.customer_address WHERE id = ?::uuid AND customer_id = ?::uuid", address, customer.id()); }
}
