package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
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

/** Deposits, payments, extra charges, damage and invoices. A deposit is money we owe, so it is never income until some of it is kept for a charge. */
@Component
class Money {

    static final String PAY = "rental.money.record", BILL = "rental.invoices.create", CHARGE = "rental.charges.add";

    record Pay(BigDecimal amount, UUID accountId, String method, String reference, LocalDate date, String reason) {}
    record Extra(String text, BigDecimal amount, String reason, UUID taxGroupId) {}
    record Bill(UUID id, UUID invoice, String number, String kind, String state, BigDecimal total, BigDecimal balance, OffsetDateTime at) {}
    record DepositEntry(String kind, BigDecimal amount, LocalDate date, String reason, String person) {}
    record Payment(UUID id, String number, LocalDate date, boolean refund, BigDecimal amount, String state, String account) {}
    record Account(UUID id, String name) {}
    /** @param left still to pay, after the kept deposit */
    record Overview(List<Charges.Charge> charges, BigDecimal total, BigDecimal waiting, BigDecimal paid, BigDecimal left, BigDecimal deposit, BigDecimal held, List<DepositEntry> deposits, List<Bill> bills, List<Payment> payments, List<Account> accounts, LocalDate nextOn) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Settlements> settlements;
    private final ObjectProvider<Ledger> ledger;
    private final Charges charges;
    private final Company.Current companies;
    private final History history;

    Money(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Settlements> settlements, ObjectProvider<Ledger> ledger, Charges charges, Company.Current companies, History history) {
        this.db = db;
        this.records = records;
        this.settlements = settlements;
        this.ledger = ledger;
        this.charges = charges;
        this.companies = companies;
        this.history = history;
    }

    /** Received less given back, without the deposit. A reversed receipt does not count. */
    private BigDecimal paid(UUID contract) {
        return db.fetchSingle("SELECT coalesce(sum(CASE r.kind WHEN 'REFUND' THEN -r.amount ELSE r.amount END), 0) FROM rental.payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.contract_id = ?::uuid AND r.state = 'POSTED'", contract).get(0, BigDecimal.class);
    }
    private BigDecimal kept(UUID contract) { return db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM rental.deposit_entry WHERE contract_id = ?::uuid AND kind = 'KEPT'", contract).get(0, BigDecimal.class); }
    /** Tax included, as all prices here. */
    private BigDecimal left(UUID contract) { return charges.total(contract).subtract(paid(contract)).subtract(kept(contract)); }

    Overview overview(Rec r) {
        var id = r.id();
        var bills = db.resultQuery("SELECT b.id, i.id, i.number, i.kind, i.state, b.total, i.balance, b.made_at FROM rental.bill b LEFT JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.contract_id = ?::uuid ORDER BY b.id", id)
                .fetch(b -> new Bill(b.get(0, UUID.class), b.get(1, UUID.class), b.get(2, String.class), b.get(3, String.class), b.get(4, String.class), b.get(5, BigDecimal.class), b.get(6, BigDecimal.class), b.get(7, OffsetDateTime.class)));
        var payments = db.resultQuery("SELECT r.id, r.number, r.date, r.kind = 'REFUND', r.amount, r.state, a.name FROM rental.payment p JOIN accounting.receipt r ON r.id = p.receipt_id JOIN accounting.account a ON a.id = r.account_id WHERE p.contract_id = ?::uuid ORDER BY p.id", id)
                .fetch(p -> new Payment(p.get(0, UUID.class), p.get(1, String.class), p.get(2, LocalDate.class), p.get(3, Boolean.class), p.get(4, BigDecimal.class), p.get(5, String.class), p.get(6, String.class)));
        var deposits = db.resultQuery("SELECT d.kind, d.amount, d.date, d.reason, u.name FROM rental.deposit_entry d LEFT JOIN platform.app_user u ON u.id = d.made_by WHERE d.contract_id = ?::uuid ORDER BY d.id", id)
                .fetch(d -> new DepositEntry(d.get(0, String.class), d.get(1, BigDecimal.class), d.get(2, LocalDate.class), d.get(3, String.class), d.get(4, String.class)));
        var accounts = !Actor.current().can(PAY) ? List.<Account>of() : db.resultQuery("SELECT id, name FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code").fetch(a -> new Account(a.get(0, UUID.class), a.get(1, String.class)));
        return new Overview(charges.of(id), charges.total(id), charges.waiting(id), paid(id), left(id), r.number("deposit"), charges.held(id), deposits, bills, payments, accounts, next(id));
    }

    private void positive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) throw Problem.invalidField("amount", "Enter an amount above zero.");
        decimals(amount);
    }
    private void decimals(BigDecimal amount) { if (amount.stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("amount", "This has too many decimals."); }
    private LocalDate day(Pay p) { return p.date() == null ? companies.get().today() : p.date(); }
    private static String reason(String text) {
        if (text == null || text.isBlank() || text.length() > 2000) throw Problem.invalidField("reason", "Write down why.");
        return text.strip();
    }

    // ---- the deposit

    private UUID deposits() { return ledger.getObject().accountOrAdd("RENTAL_DEPOSITS", "2330", "Deposits of rental customers", "CURRENT_LIABILITY"); }

    private void entry(Rec r, String kind, Pay p, UUID cash, UUID entry, String reason) {
        db.execute("INSERT INTO rental.deposit_entry (company_id, contract_id, kind, amount, date, reason, cash_entry_id, entry_id, made_by) VALUES (?::uuid, ?::uuid, ?, ?, ?::date, ?, ?::uuid, ?::uuid, ?::uuid)",
                Actor.current().requireCompany(), r.id(), kind, p.amount(), day(p), reason, cash, entry, Actor.current().userId());
        history.add(CONTRACT, r.id(), "deposit " + kind.toLowerCase(java.util.Locale.ROOT) + ": " + companies.get().money(p.amount()));
    }

    private UUID cash(Rec r, String direction, Pay p) {
        if (p.accountId() == null) throw Problem.invalidField("accountId", "Choose where the money " + (direction.equals("SPENT") ? "comes from." : "went."));
        var values = new HashMap<String, Object>(Map.of("direction", direction, "date", day(p), "bankId", p.accountId(), "accountId", deposits(), "description", "Deposit " + r.text("number"), "amount", p.amount()));
        values.put("reference", p.reference());
        return Actor.withModuleRights(() -> {
            var id = records.getObject().create(Accounting.CASH_ENTRY, values);
            records.getObject().act(Accounting.CASH_ENTRY, id, "post");
            return id;
        });
    }

    void receive(Rec r, Pay p) {
        positive(p.amount());
        if (r.is("state", "CLOSED") || r.is("state", "CANCELLED")) throw Problem.conflict("This contract has ended.");
        entry(r, "RECEIVED", p, cash(r, "RECEIVED", p), null, null);
    }
    private void held(Rec r, BigDecimal amount) {
        var held = charges.held(r.id());
        if (amount.compareTo(held) > 0) throw Problem.invalidField("amount", held.signum() == 0 ? "No deposit is held." : "Only " + companies.get().money(held) + " is held.");
    }
    void giveBack(Rec r, Pay p) {
        positive(p.amount());
        held(r, p.amount());
        entry(r, "RETURNED", p, cash(r, "SPENT", p), null, null);
    }

    /** Uses part of the deposit to pay for charges. */
    void keep(Rec r, Pay p) {
        positive(p.amount());
        held(r, p.amount());
        var why = reason(p.reason());
        var left = left(r.id());
        if (p.amount().compareTo(left) > 0) throw Problem.invalidField("amount", left.signum() <= 0 ? "Nothing is left to pay. Add the charge first." : "Only " + companies.get().money(left) + " is left to pay. Add the charge first.");
        var book = ledger.getObject();
        var contact = r.link("contactId");
        var entry = book.post(new Ledger.Posting(day(p), "GENERAL", "Deposit kept, " + r.text("number") + ": " + why, new Ledger.Source(CONTRACT, r.id(), r.text("number")),
                List.of(Ledger.Line.of(deposits(), p.amount()), Ledger.Line.of(book.account("RECEIVABLE"), p.amount().negate()).contact(contact, day(p))), List.of()));
        entry(r, "KEPT", p, null, entry, why);
        for (var bill : db.fetch("SELECT b.invoice_id FROM rental.bill b JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.contract_id = ?::uuid AND i.state = 'OPEN' ORDER BY b.id", r.id()).getValues(0, UUID.class)) use(r.id(), bill);
    }

    // ---- payments

    private UUID receipt(Rec r, Pay p, String kind, List<Map<String, Object>> lines) {
        if (p.accountId() == null) throw Problem.invalidField("accountId", "Choose where the money " + (kind.equals("REFUND") ? "comes from." : "went."));
        var values = new HashMap<String, Object>(Map.of("contactId", r.get("contactId"), "kind", kind, "date", day(p), "accountId", p.accountId(), "reference", p.reference() == null || p.reference().isBlank() ? r.text("number") : p.reference(), "amount", p.amount(), "note", "Rental " + r.text("number"), "lines", lines));
        values.put("method", p.method());
        values.put("branchId", r.get("branchId"));
        var id = Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
        db.execute("INSERT INTO rental.payment (company_id, contract_id, receipt_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), r.id(), id);
        return id;
    }

    void pay(Rec r, Pay p) {
        positive(p.amount());
        // Before signing there are no charges yet, but a customer may pay ahead.
        var left = r.get("signedAt") == null && Contracts.BEFORE.contains(r.text("state")) ? r.number("rent").subtract(paid(r.id())) : left(r.id());
        if (p.amount().compareTo(left) > 0) throw Problem.invalidField("amount", left.signum() <= 0 ? "Nothing is left to pay." : "Only " + companies.get().money(left) + " is left to pay.");
        receipt(r, p, "PAYMENT", List.of());
        for (var bill : db.fetch("SELECT b.invoice_id FROM rental.bill b JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.contract_id = ?::uuid AND i.state = 'OPEN' ORDER BY b.id", r.id()).getValues(0, UUID.class)) use(r.id(), bill);
    }

    /** Gives back money that no invoice has used. */
    void refund(Rec r, Pay p) {
        positive(p.amount());
        var settle = settlements.getObject();
        var parts = db.fetch("SELECT p.receipt_id FROM rental.payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.contract_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 ORDER BY p.id DESC", r.id()).getValues(0, UUID.class);
        parts.addAll(db.fetch("SELECT b.invoice_id FROM rental.bill b JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.contract_id = ?::uuid AND i.kind = 'CREDIT' AND i.state = 'OPEN' ORDER BY b.id", r.id()).getValues(0, UUID.class));
        var open = parts.stream().map(settle::of).filter(i -> i != null && !i.owed() && i.balance().signum() > 0).toList();
        var free = open.stream().map(Settlements.Item::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (p.amount().compareTo(free) > 0) throw Problem.invalidField("amount", free.signum() == 0 ? "There is nothing to give back." : "Only " + companies.get().money(free) + " can be given back.");
        var debt = settle.of(receipt(r, p, "REFUND", List.of()));
        var rest = p.amount();
        for (var item : open) {
            var amount = rest.min(item.balance());
            if (amount.signum() > 0) settle.settle(debt.id(), item.id(), amount, null, true);
            rest = rest.subtract(amount);
        }
    }

    // ---- charges and damage

    void extra(Rec r, Extra e) {
        if (r.is("state", "CLOSED") || r.is("state", "QUOTE")) throw Problem.conflict(r.is("state", "QUOTE") ? "Sign the contract first." : "This contract is closed.");
        if (e.text() == null || e.text().isBlank() || e.text().length() > 200) throw Problem.invalidField("text", "Enter up to 200 characters.");
        if (e.amount() == null || e.amount().signum() == 0) throw Problem.invalidField("amount", "Enter an amount. A minus sign makes it a discount.");
        decimals(e.amount());
        if (charges.total(r.id()).add(e.amount()).signum() < 0) throw Problem.invalidField("amount", "This is more than everything that was charged.");
        charges.row(r.id(), null, null, null, "OTHER", e.text().strip(), null, null, 1, e.amount(), List.of(), reason(e.reason()), e.taxGroupId(), null);
        history.add(CONTRACT, r.id(), "charged " + companies.get().money(e.amount()) + ", " + e.text().strip());
    }
    void undo(Rec r, UUID charge, String reason) {
        var row = db.fetchOne("SELECT kind FROM rental.charge WHERE id = ?::uuid AND contract_id = ?::uuid AND undoes_id IS NULL", charge, r.id());
        if (row == null) throw Problem.notFound();
        if (r.is("state", "CLOSED")) throw Problem.conflict("This contract is closed.");
        if (List.of("DAMAGE", "MISSING", "REPAIR").contains(row.get(0, String.class))) throw Problem.conflict("Take this back on the damage case.");
        if (!List.of("LATE", "METER", "FUEL", "SWAP", "OTHER").contains(row.get(0, String.class))) throw Problem.conflict("This follows from the contract. Add a discount instead.");
        charges.undo(charge, reason(reason));
        history.add(CONTRACT, r.id(), "charge taken back: " + reason.strip());
    }

    void checkDamage(Draft d) {
        if (d.number("amount") != null && d.number("amount").signum() < 0) d.problem("amount", "This cannot be below zero.");
        d.setIfEmpty("quantity", 1);
        d.setIfEmpty("coverLost", false);
        if (d.yes("coverLost") && d.text("reason") == null) d.problem("reason", "Write down what the customer did.");
        if (((Number) d.get("quantity")).intValue() < 1) d.problem("quantity", "Enter 1 or more.");
        if (d.link("contractId") == null || d.link("itemId") == null) return;
        if (d.before() != null && !d.before().link("contractId").equals(d.link("contractId"))) d.problem("contractId", "A damage case stays with its contract.");
        if (db.fetchOne("SELECT 1 FROM rental.hire WHERE contract_id = ?::uuid AND item_id = ?::uuid AND out_at IS NOT NULL LIMIT 1", d.link("contractId"), d.link("itemId")) == null) d.problem("itemId", "This was not handed over on this contract.");
        if (db.fetchOne("SELECT 1 FROM rental.contract WHERE id = ?::uuid AND state = 'CLOSED' LIMIT 1", d.link("contractId")) != null) d.problem("contractId", "This contract is closed.");
        var names = db.fetchSingle("SELECT (SELECT number FROM rental.contract WHERE id = ?::uuid), (SELECT name FROM rental.item WHERE id = ?::uuid), (SELECT name FROM rental.unit WHERE id = ?::uuid)", d.link("contractId"), d.link("itemId"), d.link("unitId"));
        d.set("name", ("MISSING".equals(d.text("kind")) ? "Missing: " : "REPAIR".equals(d.text("kind")) ? "Repair: " : "Damage: ") + names.get(1) + (names.get(2) == null ? "" : ", " + names.get(2)) + ", " + names.get(0));
        if (d.isNew()) d.set("state", "OPEN");
    }
    /** @return photos and other proof there is */
    boolean proven(Rec d) { return d.text("proof") != null && !d.text("proof").isBlank() || db.fetchOne("SELECT 1 FROM rental.picture WHERE damage_id = ?::uuid AND kind = 'PHOTO' LIMIT 1", d.id()) != null; }

    void chargeDamage(Rec d) {
        Actor.current().require(CHARGE);
        var contract = records.getObject().lock(CONTRACT, d.link("contractId"));
        if (contract.is("state", "CLOSED")) throw Problem.conflict("This contract is closed.");
        if (d.number("amount") == null || d.number("amount").signum() <= 0) throw Problem.conflict("Enter the amount first.");
        decimals(d.number("amount"));
        if (!proven(d)) throw Problem.conflict("Add a photo or write down another proof first.");
        // With a cover the customer pays only up to what was agreed, unless they broke its rules.
        var cover = d.yes("coverLost") ? null : charges.cover(contract.id());
        boolean covered = cover != null && (!d.is("kind", "MISSING") || cover.missing()) && d.number("amount").compareTo(cover.most()) > 0;
        var amount = covered ? cover.most() : d.number("amount");
        var steps = covered ? List.of(new Charges.Step("The damage", 1, d.number("amount"), d.number("amount")), new Charges.Step("Paid by " + cover.name(), 1, amount.subtract(d.number("amount")), amount.subtract(d.number("amount")))) : List.<Charges.Step>of();
        charges.row(contract.id(), null, d.link("itemId"), d.link("unitId"), d.text("kind"), d.text("name").replace(", " + contract.text("number"), ""), null, null, ((Number) d.get("quantity")).intValue(), amount, steps, d.text("reason"), d.link("taxGroupId"), d.id());
        records.getObject().set(DAMAGE, d.id(), Map.of("state", "CHARGED"), "charged");
        history.add(CONTRACT, contract.id(), "charged " + companies.get().money(amount) + ", " + d.text("name"));
    }
    void reopenDamage(Rec d) {
        if (d.is("state", "CHARGED")) {
            Actor.current().require(CHARGE);
            var contract = records.getObject().lock(CONTRACT, d.link("contractId"));
            if (contract.is("state", "CLOSED")) throw Problem.conflict("This contract is closed.");
            charges.undo(db.fetchSingle("SELECT id FROM rental.charge c WHERE damage_id = ?::uuid AND undoes_id IS NULL AND NOT EXISTS (SELECT 1 FROM rental.charge u WHERE u.undoes_id = c.id)", d.id()).get(0, UUID.class), "The damage case was opened again");
        }
        records.getObject().set(DAMAGE, d.id(), Map.of("state", "OPEN"), "opened again");
    }
    void drop(Rec d) { records.getObject().set(DAMAGE, d.id(), Map.of("state", "DROPPED"), "dropped"); }

    // ---- invoices

    /** A draft with everything that is on no invoice yet. Below zero it is a credit note. */
    UUID bill(Rec r) {
        if (List.of("QUOTE", "WAITING").contains(r.text("state")) || r.is("state", "RESERVED") && r.get("signedAt") == null) throw Problem.conflict("Sign the contract first.");
        // While it runs, months that are still to come wait. At the end everything goes on the last invoice.
        var later = List.of("RESERVED", "OUT").contains(r.text("state")) ? db.fetch("SELECT id FROM rental.charge WHERE contract_id = ?::uuid AND bill_id IS NULL AND due_on > ?::date", r.id(), companies.get().today()).getValues(0, UUID.class) : List.<UUID>of();
        var open = charges.of(r.id()).stream().filter(c -> c.bill() == null && !later.contains(c.id())).toList();
        if (open.isEmpty() && !later.isEmpty()) throw Problem.conflict("The next month is billed on " + companies.get().date(next(r.id())) + ".");
        if (open.isEmpty()) throw Problem.conflict("Everything is on an invoice already.");
        var total = open.stream().map(Charges.Charge::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        UUID invoice = null;
        if (total.signum() != 0) {
            // What belongs to one line of the contract is one line here, so an early return makes the rent lower instead of standing below it.
            var groups = new LinkedHashMap<UUID, List<Charges.Charge>>();
            for (var c : open) groups.computeIfAbsent(c.line() == null ? c.damage() == null ? c.id() : c.damage() : c.line(), k -> new ArrayList<>()).add(c);
            boolean credit = total.signum() < 0;
            var lines = new ArrayList<Map<String, Object>>();
            for (var group : groups.values()) {
                var amount = group.stream().map(Charges.Charge::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                if (amount.signum() == 0) continue;
                var text = String.join("; ", group.stream().map(Charges.Charge::text).toList());
                var line = new HashMap<String, Object>(Map.of("description", text.length() > 1000 ? text.substring(0, 1000) : text, "quantity", 1, "price", credit ? amount.negate() : amount));
                line.put("taxGroupId", group.getFirst().taxGroup());
                lines.add(line);
            }
            var values = new HashMap<String, Object>(Map.of("contactId", r.get("contactId"), "date", companies.get().today(), "taxIncluded", true, "reference", r.text("number"), "kind", credit ? "CREDIT" : "NORMAL", "lines", lines));
            values.put("branchId", r.get("branchId"));
            invoice = Actor.withModuleRights(() -> records.getObject().make(Accounting.INVOICE, values));
        }
        var bill = db.fetchSingle("INSERT INTO rental.bill (company_id, contract_id, invoice_id, total) VALUES (?::uuid, ?::uuid, ?::uuid, ?) RETURNING id", Actor.current().requireCompany(), r.id(), invoice, total).get(0, UUID.class);
        db.execute("UPDATE rental.charge SET bill_id = ?::uuid WHERE contract_id = ?::uuid AND bill_id IS NULL AND id = ANY(?::uuid[])", bill, r.id(), (Object) open.stream().map(Charges.Charge::id).toArray(UUID[]::new));
        history.add(CONTRACT, r.id(), invoice == null ? "charges that cancel each other out were closed" : "invoice started");
        return invoice;
    }

    private LocalDate next(UUID contract) { return db.fetchSingle("SELECT min(due_on) FROM rental.charge WHERE contract_id = ?::uuid AND bill_id IS NULL AND due_on > ?::date", contract, companies.get().today()).get(0, LocalDate.class); }

    /** Starts the invoices of rentals that are billed by the month. Each month counts once, because a charge is on one bill only. */
    void daily(LocalDate today) {
        if (db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        for (var id : db.fetch("""
                SELECT id FROM rental.contract c WHERE billed = 'MONTHLY' AND state IN ('RESERVED', 'OUT', 'BACK') AND signed_at IS NOT NULL AND archived_at IS NULL
                   AND EXISTS (SELECT 1 FROM rental.charge x WHERE x.contract_id = c.id AND x.bill_id IS NULL AND x.due_on <= ?::date) ORDER BY id""", today).getValues(0, UUID.class)) bill(records.getObject().lock(CONTRACT, id));
    }

    /** Money that was paid ahead and a kept deposit now pay this invoice. */
    private void use(UUID contract, UUID invoice) {
        var settle = settlements.getObject();
        var sources = db.fetch("SELECT p.receipt_id FROM rental.payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.contract_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 ORDER BY p.id", contract).getValues(0, UUID.class);
        var items = new ArrayList<UUID>(sources.stream().map(settle::of).filter(i -> i != null && !i.owed()).map(Settlements.Item::id).toList());
        items.addAll(db.fetch("SELECT o.id FROM rental.deposit_entry d JOIN accounting.open_item o ON o.entry_id = d.entry_id WHERE d.contract_id = ?::uuid AND d.kind = 'KEPT' AND NOT o.owed AND o.balance > 0 ORDER BY d.id", contract).getValues(0, UUID.class));
        for (var item : items) {
            var debt = settle.of(invoice);
            if (debt == null || !debt.owed() || debt.balance().signum() == 0) return;
            var paid = db.fetchSingle("SELECT contact_id, balance FROM accounting.open_item WHERE id = ?::uuid", item);
            if (!debt.contact().equals(paid.get(0, UUID.class))) return;
            var amount = debt.balance().min(paid.get(1, BigDecimal.class));
            if (amount.signum() > 0) settle.settle(debt.id(), item, amount, null, true);
        }
    }

    @EventListener
    void posted(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        var row = db.fetchOne("SELECT contract_id FROM rental.bill WHERE invoice_id = ?::uuid LIMIT 1", posted.id());
        if (row != null) use(row.get(0, UUID.class), posted.id());
    }
}
