package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Invoices, payments and deposits. A deposit is money we owe, so it is never income until some of it is kept for a charge. */
@Component
class Money {

    static final String PAY = "property.money.record", BILL = "property.invoices.create", CHARGE = "property.charges.add";
    /** Charges without an invoice. What was taken back before it was on one cancels itself out. */
    private static final String OPEN = " c.invoice_id IS NULL AND c.kind IS NOT NULL ";

    record Pay(BigDecimal amount, UUID accountId, String method, String reference, LocalDate date, String reason) {}
    record Extra(String text, BigDecimal amount, String reason, UUID taxGroupId) {}
    record Line(UUID id, String kind, String text, LocalDate from, LocalDate to, BigDecimal amount, List<Charges.Step> steps, String reason, boolean undone, UUID invoice, UUID cost, OffsetDateTime at, String person) {}
    record Invoice(UUID id, String number, String kind, String state, LocalDate date, LocalDate dueOn, BigDecimal total, BigDecimal balance) {}
    record DepositEntry(String kind, BigDecimal amount, LocalDate date, String reason, String person) {}
    record Payment(UUID id, String number, LocalDate date, boolean refund, BigDecimal amount, String state, String account) {}
    record Account(UUID id, String name) {}
    /** @param owed on posted invoices; @param waiting on no invoice yet; @param unused paid, but no invoice has used it */
    record Overview(List<Line> charges, BigDecimal waiting, BigDecimal owed, BigDecimal unused, BigDecimal deposit, BigDecimal held, List<DepositEntry> deposits, List<Invoice> invoices, List<Payment> payments, List<Account> accounts) {}
    /** One invoice that can be made. */
    record Ready(UUID contact, String name, UUID lease, UUID unit, String place, BigDecimal amount, int charges, LocalDate from) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Settlements> settlements;
    private final ObjectProvider<Ledger> ledger;
    private final Charges charges;
    private final Settings settings;
    private final Company.Current companies;
    private final History history;
    private final Jobs jobs;
    private final JsonMapper json;

    Money(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Settlements> settlements, ObjectProvider<Ledger> ledger, Charges charges, Settings settings, Company.Current companies, History history, Jobs jobs, JsonMapper json) {
        this.db = db;
        this.records = records;
        this.settlements = settlements;
        this.ledger = ledger;
        this.charges = charges;
        this.settings = settings;
        this.companies = companies;
        this.history = history;
        this.jobs = jobs;
        this.json = json;
    }

    private BigDecimal sum(String sql, Object... values) { return db.fetchSingle(sql, values).get(0, BigDecimal.class); }
    private BigDecimal held(UUID lease) { return sum("SELECT property.deposit_held(?::uuid)", lease); }

    Overview overview(Rec r) {
        var id = r.id();
        var lines = db.resultQuery("""
                SELECT c.id, c.kind, c.text, c.from_date, c.to_date, c.amount, c.steps::text, c.reason, c.undoes_id IS NOT NULL OR EXISTS (SELECT 1 FROM property.charge u WHERE u.undoes_id = c.id), c.invoice_id, c.cost_id, c.made_at, u.name
                  FROM property.charge c LEFT JOIN platform.app_user u ON u.id = c.made_by WHERE c.lease_id = ?::uuid ORDER BY c.from_date DESC, c.id DESC LIMIT 200""", id)
                .fetch(c -> new Line(c.get(0, UUID.class), c.get(1, String.class), c.get(2, String.class), c.get(3, LocalDate.class), c.get(4, LocalDate.class), c.get(5, BigDecimal.class), json.readValue(c.get(6, String.class), new TypeReference<List<Charges.Step>>() {}), c.get(7, String.class), c.get(8, Boolean.class),
                        c.get(9, UUID.class), c.get(10, UUID.class), c.get(11, OffsetDateTime.class), c.get(12, String.class)));
        var invoices = db.resultQuery("SELECT i.id, i.number, i.kind, i.state, i.date, i.due_on, i.total, i.balance FROM accounting.invoice i WHERE i.id IN (SELECT invoice_id FROM property.charge WHERE lease_id = ?::uuid) ORDER BY i.date DESC, i.id DESC LIMIT 100", id)
                .fetch(i -> new Invoice(i.get(0, UUID.class), i.get(1, String.class), i.get(2, String.class), i.get(3, String.class), i.get(4, LocalDate.class), i.get(5, LocalDate.class), i.get(6, BigDecimal.class), i.get(7, BigDecimal.class)));
        var payments = db.resultQuery("SELECT r.id, r.number, r.date, r.kind = 'REFUND', r.amount, r.state, a.name FROM property.payment p JOIN accounting.receipt r ON r.id = p.receipt_id JOIN accounting.account a ON a.id = r.account_id WHERE p.lease_id = ?::uuid ORDER BY p.id DESC LIMIT 100", id)
                .fetch(p -> new Payment(p.get(0, UUID.class), p.get(1, String.class), p.get(2, LocalDate.class), p.get(3, Boolean.class), p.get(4, BigDecimal.class), p.get(5, String.class), p.get(6, String.class)));
        var deposits = db.resultQuery("SELECT d.kind, d.amount, d.date, d.reason, u.name FROM property.deposit_entry d LEFT JOIN platform.app_user u ON u.id = d.made_by WHERE d.lease_id = ?::uuid ORDER BY d.id", id)
                .fetch(d -> new DepositEntry(d.get(0, String.class), d.get(1, BigDecimal.class), d.get(2, LocalDate.class), d.get(3, String.class), d.get(4, String.class)));
        return new Overview(lines, sum("SELECT coalesce(sum(c.amount), 0) FROM property.charge c WHERE c.lease_id = ?::uuid AND" + OPEN, id),
                sum("SELECT coalesce(sum(CASE i.kind WHEN 'CREDIT' THEN -i.balance ELSE i.balance END), 0) FROM accounting.invoice i WHERE i.state = 'OPEN' AND i.id IN (SELECT invoice_id FROM property.charge WHERE lease_id = ?::uuid)", id),
                sum("SELECT coalesce(sum(r.unused), 0) FROM property.payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.lease_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT'", id), r.number("deposit"), held(id), deposits, invoices, payments, accounts());
    }

    List<Account> accounts() { return !Actor.current().can(PAY) ? List.of() : db.resultQuery("SELECT id, name FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code").fetch(a -> new Account(a.get(0, UUID.class), a.get(1, String.class))); }

    // ---- invoices

    /** One for each lease, and one for each owner of each unit. */
    List<Ready> ready() {
        return db.resultQuery("SELECT c.contact_id, p.name, c.lease_id, c.unit_id, coalesce(u.name || ', ', '') || o.name, sum(c.amount), count(*), min(c.from_date) FROM property.charge c JOIN contacts.contact p ON p.id = c.contact_id JOIN property.property o ON o.id = c.property_id LEFT JOIN property.unit u ON u.id = c.unit_id WHERE" + OPEN
                + "GROUP BY c.contact_id, p.name, c.lease_id, c.unit_id, u.name, o.name HAVING count(*) > 0 ORDER BY o.name, u.name, p.name, c.lease_id LIMIT 1000")
                .fetch(r -> new Ready(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, Integer.class), r.get(7, LocalDate.class)));
    }

    /** @param post books it and tells the payer; otherwise it stays a draft. @return null when there is nothing to pay */
    UUID invoice(UUID contact, UUID lease, UUID unit, boolean post) {
        var open = db.fetch("SELECT c.id, c.kind, c.text, c.from_date, c.to_date, c.amount, c.tax_group_id, c.reading_id, c.cost_id FROM property.charge c WHERE c.contact_id = ?::uuid AND c.lease_id IS NOT DISTINCT FROM ?::uuid AND c.unit_id IS NOT DISTINCT FROM ?::uuid AND" + OPEN
                + "ORDER BY c.from_date, c.kind = 'RENT' DESC, c.id FOR UPDATE", contact, lease, unit);
        if (open.isEmpty()) return null;
        // A correction joins what it corrects, so a changed rent is one line with the right amount.
        var groups = new LinkedHashMap<List<Object>, BigDecimal>();
        var c = companies.get();
        for (var x : open) groups.merge(java.util.Arrays.asList(x.get(2), x.get(3, LocalDate.class), x.get(4, LocalDate.class), x.get(6), x.get(7), x.get(8)), x.get(5, BigDecimal.class), BigDecimal::add);
        groups.values().removeIf(a -> a.signum() == 0);
        var total = groups.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        // Charges that cancel each other out are nobody's business. They wait for the next one.
        if (groups.isEmpty() || total.signum() == 0) return null;
        boolean credit = total.signum() < 0;
        var lines = new ArrayList<Map<String, Object>>();
        for (var g : groups.entrySet()) {
            var k = g.getKey();
            var line = new HashMap<String, Object>(Map.of("description", k.get(0) + ", " + c.date((LocalDate) k.get(1)) + " to " + c.date((LocalDate) k.get(2)), "quantity", 1, "price", credit ? g.getValue().negate() : g.getValue()));
            line.put("taxGroupId", k.get(3));
            lines.add(line);
        }
        var set = settings.get();
        var today = c.today();
        var due = open.stream().map(x -> x.get(3, LocalDate.class)).max(LocalDate::compareTo).orElse(today).plusDays(set.dueDays());
        var number = lease == null ? db.fetchSingle("SELECT coalesce((SELECT name FROM property.unit WHERE id = ?::uuid), '')", unit).get(0, String.class) : db.fetchSingle("SELECT number FROM property.lease WHERE id = ?::uuid", lease).get(0, String.class);
        var values = new HashMap<String, Object>(Map.of("contactId", contact, "date", today, "dueOn", due.isBefore(today) ? today : due, "taxIncluded", true, "reference", number, "kind", credit ? "CREDIT" : "NORMAL", "lines", lines));
        var id = Actor.withModuleRights(() -> records.getObject().make(Accounting.INVOICE, values));
        db.execute("UPDATE property.charge SET invoice_id = ?::uuid WHERE id = ANY(?::uuid[])", id, open.getValues(0, UUID.class).toArray(UUID[]::new));
        if (lease != null) history.add(LEASE, lease, credit ? "credit note started" : "invoice started");
        if (post) Actor.withModuleRights(() -> {
            records.getObject().act(Accounting.INVOICE, id, "post");
            return null;
        });
        return id;
    }

    @EventListener
    void posted(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        var mine = db.fetchOne("SELECT i.contact_id, i.number, i.total, i.due_on, i.kind, c.email, c.name FROM accounting.invoice i JOIN contacts.contact c ON c.id = i.contact_id WHERE i.id = ?::uuid AND EXISTS (SELECT 1 FROM property.charge WHERE invoice_id = i.id)", posted.id());
        if (mine == null) return;
        useUp(mine.get(0, UUID.class));
        if (mine.get(5) == null || !settings.get().emailBills()) return;
        var c = companies.get();
        var b = new StringBuilder("Hello " + mine.get(6) + ",\n\n" + (mine.get(4).equals("CREDIT") ? "This is credit note " : "This is invoice ") + mine.get(1) + ":\n");
        for (var l : db.fetch("SELECT description, amount FROM accounting.invoice_line WHERE parent_id = ?::uuid ORDER BY position", posted.id())) b.append("\n- ").append(l.get(0)).append(": ").append(c.money(l.get(1, BigDecimal.class)));
        b.append("\n\nTotal with tax: ").append(c.money(mine.get(2, BigDecimal.class)));
        if (!mine.get(4).equals("CREDIT")) b.append("\nPlease pay by ").append(c.date(mine.get(3, LocalDate.class))).append(".");
        // How each shared cost was divided, so nobody has to ask.
        for (var s : db.fetch("SELECT DISTINCT c.id, c.text, c.steps->0->>'amount', c.steps->1->>'text' FROM property.charge c WHERE c.invoice_id = ?::uuid AND c.kind = 'SHARED' AND c.undoes_id IS NULL ORDER BY c.id", posted.id())) b.append("\n\n").append(s.get(1)).append(" cost ").append(c.money(new BigDecimal(s.get(2, String.class)))).append(" in all. Your part, ").append(s.get(3)).append(".");
        jobs.add(Email.KIND, new Email(mine.get(5, String.class), (mine.get(4).equals("CREDIT") ? "Credit note " : "Invoice ") + mine.get(1) + " from " + c.name(), b + "\n\n" + c.name()));
    }

    /** Money that was paid ahead, credit notes and kept deposits pay the oldest invoices of property first. */
    private void useUp(UUID contact) {
        var settle = settlements.getObject();
        var paid = db.fetch("""
                SELECT o.id FROM accounting.open_item o WHERE o.side = 'CUSTOMER' AND o.contact_id = ?::uuid AND NOT o.owed AND o.balance > 0
                   AND (o.source_id IN (SELECT receipt_id FROM property.payment) OR o.source_id IN (SELECT invoice_id FROM property.charge) OR o.entry_id IN (SELECT entry_id FROM property.deposit_entry)) ORDER BY o.date, o.id""", contact).getValues(0, UUID.class);
        for (var item : paid) for (var debt : db.fetch("SELECT o.id, o.balance FROM accounting.open_item o WHERE o.side = 'CUSTOMER' AND o.contact_id = ?::uuid AND o.owed AND o.balance > 0 AND o.source_id IN (SELECT invoice_id FROM property.charge) ORDER BY o.due_on, o.id", contact)) {
            var amount = sum("SELECT balance FROM accounting.open_item WHERE id = ?::uuid", item).min(debt.get(1, BigDecimal.class));
            if (amount.signum() > 0) settle.settle(debt.get(0, UUID.class), item, amount, null, true);
        }
    }

    // ---- payments

    private void positive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) throw Problem.invalidField("amount", "Enter an amount above zero.");
        if (amount.stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("amount", "This has too many decimals.");
    }
    private LocalDate day(Pay p) { return p.date() == null ? companies.get().today() : p.date(); }
    private static String reason(String text) {
        if (text == null || text.isBlank() || text.length() > 2000) throw Problem.invalidField("reason", "Write down why.");
        return text.strip();
    }

    /** More than is owed stays as money paid ahead, and the next invoice uses it. */
    void pay(UUID contact, UUID lease, Pay p, boolean refund) {
        positive(p.amount());
        if (p.accountId() == null) throw Problem.invalidField("accountId", refund ? "Choose where the money comes from." : "Choose where the money went.");
        var settle = settlements.getObject();
        var free = !refund ? List.<Settlements.Item>of() : db.fetch("SELECT receipt_id FROM property.payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE r.contact_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 UNION SELECT i.id FROM accounting.invoice i WHERE i.contact_id = ?::uuid AND i.kind = 'CREDIT' AND i.state = 'OPEN' AND i.id IN (SELECT invoice_id FROM property.charge)", contact, contact)
                .getValues(0, UUID.class).stream().map(settle::of).filter(i -> i != null && !i.owed() && i.balance().signum() > 0).toList();
        var most = free.stream().map(Settlements.Item::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (refund && p.amount().compareTo(most) > 0) throw Problem.invalidField("amount", most.signum() == 0 ? "There is nothing to give back." : "Only " + companies.get().money(most) + " can be given back.");
        var values = new HashMap<String, Object>(Map.of("contactId", contact, "kind", refund ? "REFUND" : "PAYMENT", "date", day(p), "accountId", p.accountId(), "amount", p.amount(), "lines", List.of()));
        values.put("reference", p.reference());
        values.put("method", p.method());
        var receipt = Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
        db.execute("INSERT INTO property.payment (company_id, lease_id, receipt_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), lease, receipt);
        if (!refund) {
            useUp(contact);
            return;
        }
        var debt = settle.of(receipt);
        var rest = p.amount();
        for (var item : free) {
            var amount = rest.min(item.balance());
            if (amount.signum() > 0) settle.settle(debt.id(), item.id(), amount, null, true);
            rest = rest.subtract(amount);
        }
    }

    // ---- the deposit

    private UUID deposits() { return ledger.getObject().accountOrAdd("PROPERTY_DEPOSITS", "2340", "Deposits of tenants", "CURRENT_LIABILITY"); }

    void deposit(Rec r, String kind, Pay p) {
        positive(p.amount());
        if (kind.equals("RECEIVED")) {
            if (List.of("ENDED", "CANCELLED").contains(r.text("state"))) throw Problem.conflict("This lease has ended.");
        } else if (p.amount().compareTo(held(r.id())) > 0) throw Problem.invalidField("amount", held(r.id()).signum() == 0 ? "No deposit is held." : "Only " + companies.get().money(held(r.id())) + " is held.");
        UUID cash = null, entry = null;
        String why = null;
        if (kind.equals("KEPT")) {
            why = reason(p.reason());
            var owed = sum("SELECT coalesce(sum(o.balance), 0) FROM accounting.open_item o WHERE o.owed AND o.contact_id = ?::uuid AND o.source_id IN (SELECT invoice_id FROM property.charge)", r.link("contactId"));
            if (p.amount().compareTo(owed) > 0) throw Problem.invalidField("amount", owed.signum() == 0 ? "No invoice is open. Charge the reason and post its invoice first." : "Only " + companies.get().money(owed) + " is open on invoices.");
            var book = ledger.getObject();
            entry = book.post(new Ledger.Posting(day(p), "GENERAL", "Deposit kept, " + r.text("number") + ": " + why, new Ledger.Source(LEASE, r.id(), r.text("number")),
                    List.of(Ledger.Line.of(deposits(), p.amount()), Ledger.Line.of(book.account("RECEIVABLE"), p.amount().negate()).contact(r.link("contactId"), day(p))), List.of()));
        } else {
            if (p.accountId() == null) throw Problem.invalidField("accountId", kind.equals("RETURNED") ? "Choose where the money comes from." : "Choose where the money went.");
            var values = new HashMap<String, Object>(Map.of("direction", kind.equals("RETURNED") ? "SPENT" : "RECEIVED", "date", day(p), "bankId", p.accountId(), "accountId", deposits(), "description", "Deposit " + r.text("number"), "amount", p.amount()));
            values.put("reference", p.reference());
            cash = Actor.withModuleRights(() -> {
                var id = records.getObject().create(Accounting.CASH_ENTRY, values);
                records.getObject().act(Accounting.CASH_ENTRY, id, "post");
                return id;
            });
        }
        db.execute("INSERT INTO property.deposit_entry (company_id, lease_id, kind, amount, date, reason, cash_entry_id, entry_id, made_by) VALUES (?::uuid, ?::uuid, ?, ?, ?::date, ?, ?::uuid, ?::uuid, ?::uuid)",
                Actor.current().requireCompany(), r.id(), kind, p.amount(), day(p), why, cash, entry, Actor.current().userId());
        history.add(LEASE, r.id(), "deposit " + kind.toLowerCase(java.util.Locale.ROOT) + ": " + companies.get().money(p.amount()));
        if (entry != null) useUp(r.link("contactId"));
    }

    // ---- charges by hand

    void extra(Rec r, Extra e) {
        if (List.of("DRAFT", "CANCELLED").contains(r.text("state"))) throw Problem.conflict("This lease has not started.");
        if (e.text() == null || e.text().isBlank() || e.text().length() > 200) throw Problem.invalidField("text", "Enter up to 200 characters.");
        if (e.amount() == null || e.amount().signum() == 0) throw Problem.invalidField("amount", "Enter an amount. A minus sign makes it a discount.");
        if (e.amount().signum() > 0) positive(e.amount());
        var today = companies.get().today();
        charges.add(new Charges.New(db.fetchSingle("SELECT property_id FROM property.unit WHERE id = ?::uuid", r.link("unitId")).get(0, UUID.class), r.link("unitId"), r.id(), r.link("contactId"), "OTHER", e.text().strip(), today, today, e.amount(), List.of(), reason(e.reason()), e.taxGroupId(), null, null, false));
        history.add(LEASE, r.id(), "charged " + companies.get().money(e.amount()) + ", " + e.text().strip());
    }
    void undo(Rec r, UUID charge, String reason) {
        if (db.fetchOne("SELECT 1 FROM property.charge WHERE id = ?::uuid AND lease_id = ?::uuid AND kind = 'OTHER' AND undoes_id IS NULL LIMIT 1", charge, r.id()) == null) throw Problem.notFound();
        charges.undo(charge, reason(reason));
        history.add(LEASE, r.id(), "charge taken back: " + reason.strip());
    }
}
