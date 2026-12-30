package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.contacts.ContactLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** Business customers. They ask for access, somebody approves them, and then the prices agreed with their business count for them. */
@Component
class Buyers {

    /** @param most the largest order, or null */
    record Buyer(UUID id, String business, UUID contact, boolean onAccount, BigDecimal most, boolean purchaseApproval, boolean approvesPurchases) {}
    /** @param wrong what could not be added, line by line */
    record Added(int lines, List<String> wrong) {}

    static final int MOST_LINES = 200;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ContactLookup contacts;
    private final Settlements settlements;
    private final Company.Current companies;
    private final Sites sites;
    private final Jobs jobs;
    private final Shop shop;

    Buyers(DSLContext db, ObjectProvider<Records> records, ContactLookup contacts, Settlements settlements, Company.Current companies, Sites sites, Jobs jobs, Shop shop) {
        this.db = db;
        this.records = records;
        this.contacts = contacts;
        this.settlements = settlements;
        this.companies = companies;
        this.sites = sites;
        this.jobs = jobs;
        this.shop = shop;
    }

    /** Null for everybody who is not signed in, not approved, or whose business is blocked. */
    Buyer of(Customers.Customer customer) {
        return customer == null ? null : db.resultQuery("""
                SELECT b.id, b.business, b.contact_id, b.on_account, b.most, b.purchase_approval, b.approves_purchases
                FROM website.buyer b JOIN contacts.contact c ON c.id = b.contact_id
                WHERE lower(b.email) = lower(?) AND b.state = 'APPROVED' AND b.archived_at IS NULL AND NOT c.blocked AND c.archived_at IS NULL
                """, customer.email()).fetchOne(r -> new Buyer(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, Boolean.class),
                        r.get(4, BigDecimal.class), r.get(5, Boolean.class), r.get(6, Boolean.class)));
    }

    /** Somebody we know already gets the same answer, so nobody can find out who buys here. */
    void ask(Sites.Site site, String business, String name, String email, String phone, String tax, String message) {
        if (db.fetchOne("SELECT 1 FROM website.buyer WHERE lower(email) = lower(?) AND archived_at IS NULL LIMIT 1", email) != null) return;
        var values = new HashMap<String, Object>(Map.of("business", business, "name", name, "email", email));
        values.put("phone", phone);
        values.put("taxNumber", tax);
        values.put("message", message);
        Actor.withModuleRights(() -> records.getObject().make(BUYER, values));
        if (site.email() != null) jobs.add(Email.KIND, new Email(site.email(), business + " wants to buy from you", name + " of " + business + " asks to buy as a business customer. Look at it under Website, Business customers.\n\n" + site.name()));
    }

    /** What stops this order from going on account, in words for the customer, or null. */
    String why(Buyer buyer, BigDecimal total) {
        var limit = contacts.get(buyer.contact()).creditLimit();
        if (limit == null) return null;
        var owed = settlements.customer(buyer.contact(), companies.get().today()).owed();
        var coming = db.fetchSingle("SELECT coalesce(sum(total), 0) FROM website.store_order WHERE contact_id = ?::uuid AND pay = 'ACCOUNT' AND state = 'OPEN'", buyer.contact()).get(0, BigDecimal.class);
        var left = limit.subtract(owed).subtract(coming).max(BigDecimal.ZERO);
        return total.compareTo(left) > 0 ? "You can buy for " + shop.money(left) + " more on account. Pay in another way, or contact us." : null;
    }

    /** Each line is a code or barcode, and a number behind it. */
    Added add(Basket basket, Basket.Cart cart, String text) {
        var wrong = new ArrayList<String>();
        int good = 0, n = 0;
        for (var raw : text.split("\\R")) {
            var line = raw.strip();
            if (line.isEmpty()) continue;
            if (++n > MOST_LINES) {
                wrong.add("Only the first " + MOST_LINES + " lines were read.");
                break;
            }
            var parts = line.split("[\\s,;]+");
            var last = parts[parts.length - 1];
            boolean counted = parts.length > 1 && last.matches("[0-9]{1,9}([.][0-9]{1,6})?");
            var code = (counted ? line.substring(0, line.length() - last.length()) : line).replaceAll("[\\s,;]+$", "");
            var found = db.fetch("SELECT id FROM catalogue.item WHERE lower(code) = lower(?) AND archived_at IS NULL UNION SELECT item_id FROM catalogue.barcode WHERE code = ? LIMIT 2", code, code).getValues(0, UUID.class);
            var shown = code.length() > 60 ? code.substring(0, 60) + "..." : code;
            if (found.size() != 1 || shop.sold(found.getFirst()) == null) {
                wrong.add(shown + ": we do not know this code.");
                continue;
            }
            try {
                basket.add(cart, found.getFirst(), counted ? new BigDecimal(last) : BigDecimal.ONE);
                good++;
            } catch (Problem p) {
                wrong.add(shown + ": " + (p.fields().isEmpty() ? p.getMessage() : String.join(" ", p.fields().values())));
            }
        }
        return new Added(good, wrong);
    }

    private void approve(Rec b) {
        var contact = b.link("contactId");
        if (contact == null) {
            var values = new HashMap<String, Object>(Map.of("name", b.text("business"), "kind", "ORGANISATION", "customer", true, "email", b.text("email")));
            values.put("phone", b.text("phone"));
            values.put("taxNumber", b.text("taxNumber"));
            contact = Actor.withModuleRights(() -> records.getObject().make(Contacts.CONTACT, values));
        } else if (!contacts.get(contact).customer()) {
            var known = contact;
            Actor.withModuleRights(() -> { records.getObject().set(Contacts.CONTACT, known, Map.of("customer", true), "buys online"); return null; });
        }
        records.getObject().set(BUYER, b.id(), Map.of("state", "APPROVED", "contactId", contact), "approved");
        var site = sites.of("website.buyer", b.id());
        jobs.add(Email.KIND, new Email(b.text("email"), "You can buy from " + site.name(), "Hello " + b.text("name") + ",\n\nWelcome. " + b.text("business") + " can now buy in our online store. Sign in with this email address to see your prices:\n" + sites.url(site) + "/account\n\n" + site.name()));
    }

    @Configuration
    static class Types {
        @Bean
        RecordType websiteBuyer(ObjectProvider<Buyers> buyers, ObjectProvider<Records> records) {
            var edit = BUYER + ".edit";
            return new RecordType(BUYER, "Business customer", "Business customers", "website.buyer", "business", Field.text("business", "Business").asRequired().searchable(), Field.text("name", "Person").asRequired().searchable(),
                    Field.of("email", "Email they sign in with", Kind.EMAIL).asRequired().searchable(), Field.of("phone", "Phone", Kind.PHONE), Field.text("taxNumber", "Tax number").hiddenInList(), Field.of("message", "What they wrote", Kind.LONG_TEXT).hiddenInList(),
                    Field.choice("state", "State", "WAITING", "Waiting for you", "APPROVED", "May buy", "STOPPED", "May not buy").startingWith("WAITING").asReadOnly(), Field.link("contactId", "Contact with their prices. Empty makes a new one", Contacts.CONTACT),
                    Field.of("onAccount", "May pay later, by invoice", Kind.YES_NO), Field.of("purchaseApproval", "Purchases need business approval", Kind.YES_NO),
                    Field.of("approvesPurchases", "May approve colleagues’ purchases", Kind.YES_NO), Field.of("most", "Largest order", Kind.MONEY).hiddenInList(), Field.of("date", "Asked on", Kind.DATE).startingWith("TODAY").asReadOnly())
                    .sortedBy("-date").beforeSave(d -> {
                        if (d.text("email") != null) d.set("email", d.text("email").toLowerCase(java.util.Locale.ROOT));
                        if (d.number("most") != null && d.number("most").signum() <= 0) d.problem("most", "Enter an amount above zero, or leave this empty.");
                        if ("APPROVED".equals(d.text("state")) && d.link("contactId") == null) d.problem("contactId", "Choose the contact.");
                    })
                    .action(new Action("approve", "Let them buy", edit, true, r -> !r.is("state", "APPROVED"), r -> buyers.getObject().approve(r)))
                    .action(new Action("stop", "No access", edit, true, r -> !r.is("state", "STOPPED"), r -> records.getObject().set(BUYER, r.id(), Map.of("state", "STOPPED"), "may not buy")));
        }
    }
}
