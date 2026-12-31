package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ActAs;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Trade between companies of the same owner: an invoice of one becomes a draft bill in the other, and both books are held beside each other. */
@Component
class OwnCompanies implements Jobs.Handler<OwnCompanies.Paper> {

    record Paper(UUID invoice, UUID person) {}
    record Link(UUID companyId, String name) {}
    /** @param open what they owe us less what we owe them */
    record Side(String currency, BigDecimal open, BigDecimal sold, BigDecimal bought) {}
    /** @param theirs null when this person may not see it, and why says so */
    record Pair(UUID contactId, String contact, String company, Side ours, Side theirs, String why) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Jobs jobs;
    private final ActAs as;
    private final Notifications notifications;

    OwnCompanies(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, Company.Current companies, Jobs jobs, ActAs as, Notifications notifications) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.companies = companies;
        this.jobs = jobs;
        this.as = as;
        this.notifications = notifications;
    }

    private <T> T in(Supplier<T> work) { return transaction.execute(s -> work.get()); }

    Link link(UUID contact) {
        return in(() -> {
            records.getObject().get(Contacts.CONTACT, contact);
            var row = db.fetchOne("SELECT other_company_id, other_name FROM accounting.own_company WHERE contact_id = ?::uuid", contact);
            return row == null ? null : new Link(row.get(0, UUID.class), row.get(1, String.class));
        });
    }

    /** Names the other company here, and this company there. The person needs the right to it in both. */
    void set(UUID contact, UUID other) {
        var me = Actor.current();
        me.require(AccountingTypes.SETTINGS);
        if (me.userId() == null || me.keyRole() != null) throw Problem.notAllowed("Only a person can do this.");
        var here = me.requireCompany();
        if (other == null) {
            in(() -> db.execute("DELETE FROM accounting.own_company WHERE contact_id = ?::uuid", contact));
            return;
        }
        if (other.equals(here)) throw Problem.invalidField("companyId", "This is the company you are in.");
        var ours = in(() -> {
            records.getObject().get(Contacts.CONTACT, contact);
            return companies.get().name();
        });
        // Everything there is checked first, so nothing is left half done here.
        var theirs = as.elsewhere(me.userId(), other, () -> {
            Actor.current().require(AccountingTypes.SETTINGS);
            return in(() -> {
                if (db.fetchOne("SELECT 1 FROM accounting.own_company WHERE other_company_id = ?::uuid LIMIT 1", here) == null) {
                    var there = records.getObject().create(Contacts.CONTACT, new LinkedHashMap<>(Map.of("name", ours, "kind", "ORGANISATION", "customer", true, "supplier", true)));
                    save(there, here, ours);
                }
                return companies.get().name();
            });
        });
        in(() -> {
            db.execute("DELETE FROM accounting.own_company WHERE contact_id = ?::uuid OR other_company_id = ?::uuid", contact, other);
            save(contact, other, theirs);
            return null;
        });
    }

    private void save(UUID contact, UUID other, String name) {
        db.execute("INSERT INTO accounting.own_company (company_id, contact_id, other_company_id, other_name) VALUES (?::uuid, ?::uuid, ?::uuid, ?)", Actor.current().requireCompany(), contact, other, name);
    }

    @EventListener
    void sendAcross(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        if (db.fetchOne("SELECT 1 FROM accounting.own_company o JOIN accounting.invoice i ON i.contact_id = o.contact_id WHERE i.id = ?::uuid LIMIT 1", posted.id()) != null)
            jobs.add(kind(), new Paper(posted.id(), Actor.current().userId()));
    }

    @Override public String kind() { return "accounting_own_company"; }
    @Override public Class<Paper> payloadType() { return Paper.class; }

    @Override
    public void run(Paper paper) {
        record Ours(Rec invoice, UUID other, String company, String currency, UUID companyId, String against, Map<UUID, String> taxes) {}
        var ours = in(() -> {
            var invoice = records.getObject().get(Accounting.INVOICE, paper.invoice());
            var link = db.fetchOne("SELECT other_company_id FROM accounting.own_company WHERE contact_id = ?::uuid", invoice.link("contactId"));
            if (link == null) return null;
            var company = companies.get();
            var taxes = new HashMap<UUID, String>();
            db.fetch("SELECT id, name FROM catalogue.tax_group").forEach(r -> taxes.put(r.get(0, UUID.class), r.get(1, String.class)));
            return new Ours(invoice, link.get(0, UUID.class), company.name(), invoice.get("currency") == null ? company.currencyCode() : invoice.text("currency"), Actor.current().requireCompany(), invoice.labels().get("againstId"), taxes);
        });
        if (ours == null) return;
        String problem = null;
        try (var ignored = Actor.enter(Actor.system(ours.other()))) {
            in(() -> {
                receive(ours.invoice(), ours.companyId(), ours.company(), ours.currency(), ours.against(), ours.taxes());
                return null;
            });
        } catch (Problem e) {
            problem = e.fields() == null || e.fields().isEmpty() ? e.getMessage() : String.join(" ", e.fields().values());
        }
        if (problem == null || paper.person() == null) return;
        var text = ours.invoice().text("number") + " could not become a bill in your other company: " + problem;
        in(() -> {
            notifications.send(Notifications.Kind.ALERT, List.of(paper.person()), text, Accounting.INVOICE, paper.invoice());
            return null;
        });
    }

    /** Runs in the other company. Doing it twice makes one bill. */
    private void receive(Rec invoice, UUID from, String company, String currency, String against, Map<UUID, String> taxes) {
        var link = db.fetchOne("SELECT contact_id FROM accounting.own_company WHERE other_company_id = ?::uuid", from);
        // They have taken the connection away on their side.
        if (link == null) return;
        var contact = link.get(0, UUID.class);
        var number = invoice.text("number");
        if (bill(contact, number) != null) return;
        boolean own = currency.equals(companies.get().currencyCode());
        var values = new LinkedHashMap<String, Object>(Map.of("contactId", contact, "kind", invoice.text("kind"), "date", invoice.date("date"), "reference", number, "taxIncluded", invoice.yes("taxIncluded")));
        values.put("dueOn", invoice.get("dueOn"));
        values.put("note", "Made from " + number + " of " + company + ". Check the accounts and the tax before you post it.");
        if (!own) values.put("currency", currency);
        if (against != null) values.put("againstId", bill(contact, against));
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : invoice.lines("lines")) {
            var made = new LinkedHashMap<String, Object>();
            for (var name : List.of("description", "quantity", "discount")) made.put(name, line.get(name));
            made.put(own ? "price" : "foreignPrice", line.get("foreignPrice") == null ? line.get("price") : line.get("foreignPrice"));
            if (line.get("taxGroupId") != null) {
                // Taxes belong to one company. The one with the same name is the best there is.
                var tax = db.fetchOne("SELECT id FROM catalogue.tax_group WHERE lower(name) = lower(?) AND archived_at IS NULL LIMIT 1", taxes.get((UUID) line.get("taxGroupId")));
                made.put("taxGroupId", tax == null ? null : tax.get(0, UUID.class));
            }
            lines.add(made);
        }
        values.put("lines", lines);
        records.getObject().create(Accounting.BILL, values);
    }

    private UUID bill(UUID contact, String reference) {
        var row = db.fetchOne("SELECT id FROM accounting.bill WHERE contact_id = ?::uuid AND reference = ? AND archived_at IS NULL LIMIT 1", contact, reference);
        return row == null ? null : row.get(0, UUID.class);
    }

    private Side side(UUID contact, LocalDate from, LocalDate to) {
        var row = db.fetchSingle("""
                SELECT coalesce((SELECT sum(CASE WHEN l.debit IS NULL THEN -l.credit ELSE l.debit END) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id
                                  WHERE e.state = 'POSTED' AND e.date <= ?::date AND l.contact_id = ?::uuid AND a.kind IN ('RECEIVABLE', 'PAYABLE')), 0),
                       coalesce((SELECT sum(CASE WHEN kind = 'CREDIT' THEN -net ELSE net END) FROM accounting.invoice WHERE contact_id = ?::uuid AND state <> 'DRAFT' AND date BETWEEN ?::date AND ?::date), 0),
                       coalesce((SELECT sum(CASE WHEN kind = 'CREDIT' THEN -net ELSE net END) FROM accounting.bill WHERE contact_id = ?::uuid AND state <> 'DRAFT' AND date BETWEEN ?::date AND ?::date), 0)
                """, to, contact, contact, from, to, contact, from, to);
        return new Side(companies.get().currencyCode(), row.get(0, BigDecimal.class), row.get(1, BigDecimal.class), row.get(2, BigDecimal.class));
    }

    /** What each side says about the other. */
    List<Pair> pairs(LocalDate from, LocalDate to) {
        var me = Actor.current();
        me.require(AccountingTypes.REPORTS);
        var here = me.requireCompany();
        record Row(UUID contact, String name, UUID other, String company, Side ours) {}
        var rows = in(() -> db.fetch("SELECT o.contact_id, c.name, o.other_company_id, o.other_name FROM accounting.own_company o JOIN contacts.contact c ON c.id = o.contact_id ORDER BY c.name")
                .map(r -> new Row(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), side(r.get(0, UUID.class), from, to))));
        var pairs = new ArrayList<Pair>();
        for (var row : rows) {
            Side theirs = null;
            String why = null;
            try {
                if (me.userId() == null || me.keyRole() != null) throw Problem.notAllowed("Only a person can look into both.");
                theirs = as.elsewhere(me.userId(), row.other(), () -> {
                    Actor.current().require(AccountingTypes.REPORTS);
                    return in(() -> {
                        var link = db.fetchOne("SELECT contact_id FROM accounting.own_company WHERE other_company_id = ?::uuid", here);
                        return link == null ? null : side(link.get(0, UUID.class), from, to);
                    });
                });
                if (theirs == null) why = "They have not named this company on their side.";
            } catch (Problem e) {
                why = "You may not see the reports of this company.";
            }
            pairs.add(new Pair(row.contact(), row.name(), row.company(), row.ours(), theirs, why));
        }
        return pairs;
    }

    @RestController
    static class Web {
        record Ask(UUID companyId) {}
        record Now(Link link) {}

        private final OwnCompanies own;

        Web(OwnCompanies own) { this.own = own; }

        @GetMapping("/api/accounting/own-companies")
        public List<Pair> pairs(@RequestParam LocalDate from, @RequestParam LocalDate to) { return own.pairs(from, to); }

        @GetMapping("/api/accounting/own-companies/{contact}")
        public Now link(@PathVariable UUID contact) { return new Now(own.link(contact)); }

        @PutMapping("/api/accounting/own-companies/{contact}")
        public void set(@PathVariable UUID contact, @RequestBody Ask ask) { own.set(contact, ask.companyId()); }
    }
}
