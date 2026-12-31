package com.modulyard.accounting;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bills that grow while something goes on. A module adds charges as they happen; people record payments at any time, also ahead, and start
 * an invoice whenever they like. Every payment and invoice is a real document in the books. Prices are with tax. Checks no permission.
 */
@Component
public class RunningBills implements OnlineSubject {

    /** @param key what it is for, such as "night:2027-01-05"; the same key is never charged twice on one bill; @param item or null; @param taxGroup or null for the item's own */
    public record Charge(String key, String text, LocalDate on, BigDecimal quantity, BigDecimal price, UUID item, UUID taxGroup, String reason) {
        public static Charge of(String key, String text, LocalDate on, BigDecimal price) { return new Charge(key, text, on, BigDecimal.ONE, price, null, null, null); }
        public Charge item(UUID item) { return new Charge(key, text, on, quantity, price, item, taxGroup, reason); }
        public Charge tax(UUID taxGroup) { return new Charge(key, text, on, quantity, price, item, taxGroup, reason); }
        public Charge times(BigDecimal quantity) { return new Charge(key, text, on, quantity, price, item, taxGroup, reason); }
    }
    /** @param undone it was taken back; @param undoes this line takes another one back */
    public record Line(UUID id, String key, String text, LocalDate on, BigDecimal quantity, BigDecimal price, BigDecimal amount, String reason, boolean undone, boolean undoes, UUID invoice, String person, OffsetDateTime at) {}
    public record Payment(UUID id, String number, LocalDate date, boolean refund, BigDecimal amount, String state, String account) {}
    public record Invoice(UUID id, String number, String kind, String state, BigDecimal total, BigDecimal balance) {}
    public record Account(UUID id, String name) {}
    /** @param worth the whole price, also what is still to come; @param left what can be paid now; @param open charged and on no invoice yet */
    public record Overview(List<Line> charges, BigDecimal charged, BigDecimal worth, BigDecimal paid, BigDecimal left, BigDecimal open, List<Payment> payments, List<Invoice> invoices, List<Account> accounts, boolean canPay, boolean canCharge, boolean canBill, boolean online) {}
    public record Pay(BigDecimal amount, UUID accountId, String method, String reference, LocalDate date, UUID requestId) {}

    private static final String LIVE = "(SELECT 1 FROM accounting.invoice i WHERE i.id = c.invoice_id AND i.archived_at IS NULL)";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Settlements> settlements;
    private final ObjectProvider<OnlinePayments> online;
    private final ObjectProvider<RunningBillType> types;
    private final ObjectProvider<ItemAccounts> accounts;
    private final ObjectProvider<com.modulyard.catalogue.ItemLookup> items;
    private final Company.Current companies;
    private final History history;

    RunningBills(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Settlements> settlements, ObjectProvider<OnlinePayments> online, ObjectProvider<RunningBillType> types, ObjectProvider<ItemAccounts> accounts, ObjectProvider<com.modulyard.catalogue.ItemLookup> items, Company.Current companies, History history) {
        this.db = db;
        this.records = records;
        this.settlements = settlements;
        this.online = online;
        this.types = types;
        this.accounts = accounts;
        this.items = items;
        this.companies = companies;
        this.history = history;
    }

    public RunningBillType type(String type) { return types.stream().filter(t -> t.type().equals(type)).findFirst().orElseThrow(Problem::notFound); }

    // ---- the bill and its charges

    /** Opens the bill, or gives the open one. Another customer can take it over until money or an invoice is on it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID open(String type, UUID record, UUID contact, String reference, UUID branch) {
        var old = db.fetchOne("SELECT id, contact_id FROM accounting.running_bill WHERE record_type = ? AND record_id = ?::uuid FOR UPDATE", type, record);
        if (old == null) return db.fetchSingle("INSERT INTO accounting.running_bill (company_id, record_type, record_id, contact_id, reference, branch_id) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?, ?::uuid) RETURNING id",
                Actor.current().requireCompany(), type, record, contact, reference, branch).get(0, UUID.class);
        var id = old.get(0, UUID.class);
        if (!contact.equals(old.get(1)) && (db.fetchOne("SELECT 1 FROM accounting.running_payment WHERE bill_id = ?::uuid LIMIT 1", id) != null || db.fetchOne("SELECT 1 FROM accounting.running_charge c WHERE bill_id = ?::uuid AND EXISTS " + LIVE + " LIMIT 1", id) != null))
            throw Problem.conflict("Somebody paid already, or there is an invoice. The bill stays with this customer.");
        db.execute("UPDATE accounting.running_bill SET contact_id = ?::uuid, reference = ?, branch_id = ?::uuid WHERE id = ?::uuid", contact, reference, branch, id);
        return id;
    }

    private UUID find(String type, UUID record) {
        var row = db.fetchOne("SELECT id FROM accounting.running_bill WHERE record_type = ? AND record_id = ?::uuid", type, record);
        return row == null ? null : row.get(0, UUID.class);
    }
    private UUID lock(String type, UUID record) {
        var row = db.fetchOne("SELECT id FROM accounting.running_bill WHERE record_type = ? AND record_id = ?::uuid FOR UPDATE", type, record);
        if (row == null) throw Problem.conflict("There is no bill for this yet.");
        return row.get(0, UUID.class);
    }
    private BigDecimal round(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    /** @return false when this was charged before. The bill has to be open. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean charge(String type, UUID record, Charge c) {
        var bill = lock(type, record);
        var amount = round(c.quantity().multiply(c.price()));
        if (amount.signum() == 0) return false;
        return db.execute("""
                INSERT INTO accounting.running_charge (company_id, bill_id, charge_key, text, on_date, quantity, price, amount, item_id, tax_group_id, reason, made_by)
                VALUES (?::uuid, ?::uuid, ?, ?, ?::date, ?, ?, ?, ?::uuid, coalesce(?::uuid, (SELECT tax_group_id FROM catalogue.item WHERE id = ?::uuid)), ?, ?::uuid) ON CONFLICT (company_id, bill_id, charge_key) DO NOTHING""",
                Actor.current().requireCompany(), bill, c.key(), c.text().length() > 500 ? c.text().substring(0, 500) : c.text(), c.on(), c.quantity(), c.price(), amount, c.item(), c.taxGroup(), c.item(), c.reason(), Actor.current().userId()) > 0;
    }

    /** Adds a line that cancels the charge. The key is free again afterwards. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void undo(String type, UUID record, UUID charge, String reason) {
        var bill = lock(type, record);
        if (db.fetchOne("SELECT 1 FROM accounting.running_charge c WHERE id = ?::uuid AND bill_id = ?::uuid AND undoes_id IS NULL AND NOT EXISTS (SELECT 1 FROM accounting.running_charge u WHERE u.undoes_id = c.id) LIMIT 1", charge, bill) == null) throw Problem.notFound();
        db.execute("""
                INSERT INTO accounting.running_charge (company_id, bill_id, charge_key, text, on_date, quantity, price, amount, item_id, tax_group_id, reason, undoes_id, made_by)
                SELECT company_id, bill_id, 'undo:' || id, 'Taken back: ' || text, ?::date, -quantity, price, -amount, item_id, tax_group_id, ?, id, ?::uuid FROM accounting.running_charge WHERE id = ?::uuid""", companies.get().today(), reason, Actor.current().userId(), charge);
        db.execute("UPDATE accounting.running_charge SET charge_key = 'was:' || id WHERE id = ?::uuid", charge);
    }
    /** Takes back every charge whose key starts like this and says yes. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void undoAll(String type, UUID record, String keys, String reason) {
        if (find(type, record) == null) return;
        for (var c : lines(find(type, record))) if (!c.undone() && !c.undoes() && c.key().startsWith(keys)) undo(type, record, c.id(), reason);
    }

    /** Makes the charges whose key starts like this equal to the wanted ones: changed and missing ones are taken back, new ones are added. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sync(String type, UUID record, String keys, List<Charge> wanted, String reason) {
        var bill = lock(type, record);
        for (var c : lines(bill)) {
            if (c.undone() || c.undoes() || !c.key().startsWith(keys)) continue;
            var same = wanted.stream().anyMatch(w -> w.key().equals(c.key()) && w.text().equals(c.text()) && w.on().equals(c.on()) && w.quantity().compareTo(c.quantity()) == 0 && w.price().compareTo(c.price()) == 0);
            if (!same) undo(type, record, c.id(), reason);
        }
        for (var w : wanted) charge(type, record, w);
    }

    private List<Line> lines(UUID bill) {
        return db.resultQuery("""
                SELECT c.id, c.charge_key, c.text, c.on_date, c.quantity, c.price, c.amount, c.reason, EXISTS (SELECT 1 FROM accounting.running_charge u WHERE u.undoes_id = c.id), c.undoes_id IS NOT NULL,
                       (SELECT i.id FROM accounting.invoice i WHERE i.id = c.invoice_id AND i.archived_at IS NULL), u.name, c.made_at
                  FROM accounting.running_charge c LEFT JOIN platform.app_user u ON u.id = c.made_by WHERE c.bill_id = ?::uuid ORDER BY c.on_date, c.id""", bill)
                .fetch(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, String.class),
                        r.get(8, Boolean.class), r.get(9, Boolean.class), r.get(10, UUID.class), r.get(11, String.class), r.get(12, OffsetDateTime.class)));
    }
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public List<Line> charges(String type, UUID record) { return find(type, record) == null ? List.of() : lines(find(type, record)); }

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public BigDecimal charged(String type, UUID record) {
        return db.fetchSingle("SELECT coalesce(sum(c.amount), 0) FROM accounting.running_charge c JOIN accounting.running_bill b ON b.id = c.bill_id WHERE b.record_type = ? AND b.record_id = ?::uuid", type, record).get(0, BigDecimal.class);
    }
    /** Received less given back. A reversed receipt does not count. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public BigDecimal paid(String type, UUID record) {
        return db.fetchSingle("SELECT coalesce(sum(CASE r.kind WHEN 'REFUND' THEN -r.amount ELSE r.amount END), 0) FROM accounting.running_payment p JOIN accounting.running_bill b ON b.id = p.bill_id JOIN accounting.receipt r ON r.id = p.receipt_id WHERE b.record_type = ? AND b.record_id = ?::uuid AND r.state = 'POSTED'",
                type, record).get(0, BigDecimal.class);
    }
    private BigDecimal worth(RunningBillType t, Rec r) {
        var charged = charged(t.type(), r.id());
        var whole = t.worth() == null ? null : t.worth().apply(r);
        return whole == null ? charged : whole.max(charged);
    }

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Overview overview(String type, Rec r) {
        var t = type(type);
        var bill = find(type, r.id());
        var lines = bill == null ? List.<Line>of() : lines(bill);
        var charged = charged(type, r.id());
        var worth = worth(t, r);
        var paid = paid(type, r.id());
        var open = lines.stream().filter(l -> l.invoice() == null).map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var payments = db.resultQuery("SELECT r.id, r.number, r.date, r.kind = 'REFUND', r.amount, r.state, a.name FROM accounting.running_payment p JOIN accounting.receipt r ON r.id = p.receipt_id JOIN accounting.account a ON a.id = r.account_id WHERE p.bill_id = ?::uuid ORDER BY p.id", bill)
                .fetch(p -> new Payment(p.get(0, UUID.class), p.get(1, String.class), p.get(2, LocalDate.class), p.get(3, Boolean.class), p.get(4, BigDecimal.class), p.get(5, String.class), p.get(6, String.class)));
        var invoices = db.resultQuery("SELECT id, number, kind, state, total, balance FROM accounting.invoice WHERE archived_at IS NULL AND id IN (SELECT invoice_id FROM accounting.running_charge WHERE bill_id = ?::uuid) ORDER BY id", bill)
                .fetch(i -> new Invoice(i.get(0, UUID.class), i.get(1, String.class), i.get(2, String.class), i.get(3, String.class), i.get(4, BigDecimal.class), i.get(5, BigDecimal.class)));
        var actor = Actor.current();
        var accounts = !actor.can(t.pay()) ? List.<Account>of() : db.resultQuery("SELECT id, name FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code").fetch(a -> new Account(a.get(0, UUID.class), a.get(1, String.class)));
        var closed = t.closed() == null ? null : t.closed().apply(r);
        return new Overview(lines, charged, worth, paid, worth.subtract(paid), open, payments, invoices, accounts, actor.can(t.pay()), closed == null && actor.can(t.charge()), actor.can(t.bill()), online.getObject().ready());
    }

    // ---- money

    private void positive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) throw Problem.invalidField("amount", "Enter an amount above zero.");
        if (amount.stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("amount", "This has too many decimals.");
    }

    private UUID receipt(RunningBillType t, UUID bill, Rec r, Pay p, String kind) {
        if (p.accountId() == null) throw Problem.invalidField("accountId", "Choose where the money " + (kind.equals("REFUND") ? "comes from." : "went."));
        var owner = db.fetchSingle("SELECT contact_id, reference, branch_id FROM accounting.running_bill WHERE id = ?::uuid", bill);
        var values = new HashMap<String, Object>(Map.of("contactId", owner.get(0), "kind", kind, "date", p.date() == null ? companies.get().today() : p.date(), "accountId", p.accountId(),
                "reference", p.reference() == null || p.reference().isBlank() ? owner.get(1) : p.reference().strip(), "amount", p.amount(), "note", t.title() + " " + owner.get(1), "lines", List.of()));
        values.put("method", p.method());
        values.put("branchId", owner.get(2));
        var id = Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
        db.execute("INSERT INTO accounting.running_payment (company_id, bill_id, receipt_id, request_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), bill, id, p.requestId());
        history.add(t.type(), r.id(), (kind.equals("REFUND") ? "gave back " : "received ") + companies.get().money(p.amount()));
        return id;
    }
    /** The same click sent twice is one payment. */
    private UUID repeated(UUID bill, Pay p, String kind) {
        if (p.requestId() == null) return null;
        var old = db.fetchOne("SELECT r.id, r.kind, r.amount FROM accounting.running_payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.bill_id = ?::uuid AND p.request_id = ?::uuid", bill, p.requestId());
        if (old == null) return null;
        if (!kind.equals(old.get(1)) || p.amount() == null || p.amount().compareTo(old.get(2, BigDecimal.class)) != 0) throw Problem.conflict("This was recorded with another amount already. Reload the page.");
        return old.get(0, UUID.class);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID pay(String type, Rec r, Pay p) {
        var t = type(type);
        var bill = lock(type, r.id());
        var before = repeated(bill, p, "PAYMENT");
        if (before != null) return before;
        positive(p.amount());
        var left = worth(t, r).subtract(paid(type, r.id()));
        if (p.amount().compareTo(left) > 0) throw Problem.invalidField("amount", left.signum() <= 0 ? "Nothing is left to pay." : "Only " + companies.get().money(left) + " is left to pay.");
        var id = receipt(t, bill, r, p, "PAYMENT");
        use(bill);
        if (t.paid() != null) t.paid().accept(r);
        return id;
    }

    /** Gives back money that no invoice has used. @return null when it goes back through the payment service, which takes a moment */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID refund(String type, Rec r, Pay p) {
        var t = type(type);
        var bill = lock(type, r.id());
        var before = repeated(bill, p, "REFUND");
        if (before != null) return before;
        positive(p.amount());
        var settle = settlements.getObject();
        var receipts = db.fetch("SELECT p.receipt_id FROM accounting.running_payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.bill_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 ORDER BY p.id DESC", bill).getValues(0, UUID.class);
        var sources = new ArrayList<>(receipts);
        sources.addAll(db.fetch("SELECT id FROM accounting.invoice WHERE kind = 'CREDIT' AND state = 'OPEN' AND archived_at IS NULL AND id IN (SELECT invoice_id FROM accounting.running_charge WHERE bill_id = ?::uuid) ORDER BY id", bill).getValues(0, UUID.class));
        var open = sources.stream().map(settle::of).filter(i -> i != null && !i.owed() && i.balance().signum() > 0).toList();
        var free = open.stream().map(Settlements.Item::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (p.amount().compareTo(free) > 0) throw Problem.invalidField("amount", free.signum() == 0 ? "There is nothing to give back. Money that an invoice used goes back with a credit note." : "Only " + companies.get().money(free) + " can be given back.");
        // Paid by card: from the same account it goes back through the service, to the same card.
        for (var part : receipts) {
            var from = db.fetchSingle("SELECT account_id FROM accounting.receipt WHERE id = ?::uuid", part).get(0, UUID.class);
            if (from.equals(p.accountId()) && settle.of(part).balance().compareTo(p.amount()) >= 0 && online.getObject().refund(part, p.amount(), t.title())) return null;
        }
        var id = receipt(t, bill, r, p, "REFUND");
        var rest = p.amount();
        for (var item : open) {
            var amount = rest.min(item.balance());
            if (amount.signum() > 0) settle.settle(settle.of(id).id(), item.id(), amount, null, true);
            rest = rest.subtract(amount);
        }
        if (t.paid() != null) t.paid().accept(r);
        return id;
    }

    /** A draft with everything that is on no invoice yet. Below zero it is a credit note. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID invoice(String type, Rec r) {
        var bill = lock(type, r.id());
        var open = lines(bill).stream().filter(l -> l.invoice() == null).toList();
        // What was taken back before it was on an invoice does not have to be read by the customer.
        var pairs = new java.util.HashSet<UUID>();
        for (var row : db.fetch("SELECT id, undoes_id FROM accounting.running_charge WHERE bill_id = ?::uuid AND undoes_id IS NOT NULL", bill)) if (open.stream().anyMatch(l -> l.id().equals(row.get(1)))) pairs.addAll(List.of(row.get(0, UUID.class), row.get(1, UUID.class)));
        var shown = open.stream().filter(l -> !pairs.contains(l.id())).toList();
        if (shown.isEmpty()) throw Problem.conflict("Everything is on an invoice already.");
        var total = shown.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() == 0) throw Problem.conflict("The charges cancel each other out, so there is nothing to invoice.");
        boolean credit = total.signum() < 0;
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : shown) {
            var row = db.fetchSingle("SELECT item_id, tax_group_id FROM accounting.running_charge WHERE id = ?::uuid", l.id());
            // Without a rounded price for one, the line is one piece at the whole amount.
            boolean exact = round(l.price()).compareTo(l.price()) == 0 && l.quantity().signum() > 0;
            var price = exact ? l.price() : l.amount();
            var line = new HashMap<String, Object>(Map.of("description", l.text(), "quantity", exact ? l.quantity() : BigDecimal.ONE, "price", credit ? price.negate() : price));
            // An item cannot have a price below zero, so what is taken off is a line of text on the item's own account.
            var item = row.get(0, UUID.class);
            if (((BigDecimal) line.get("price")).signum() >= 0) line.put("itemId", item);
            else line.put("accountId", accounts.getObject().sales(item == null ? null : items.getObject().get(item)));
            line.put("taxGroupId", row.get(1));
            lines.add(line);
        }
        var owner = db.fetchSingle("SELECT contact_id, reference, branch_id FROM accounting.running_bill WHERE id = ?::uuid", bill);
        var values = new HashMap<String, Object>(Map.of("contactId", owner.get(0), "date", companies.get().today(), "taxIncluded", true, "reference", owner.get(1), "kind", credit ? "CREDIT" : "NORMAL", "lines", lines));
        values.put("branchId", owner.get(2));
        var id = Actor.withModuleRights(() -> records.getObject().make(Accounting.INVOICE, values));
        db.execute("UPDATE accounting.running_charge SET invoice_id = ?::uuid WHERE id = ANY(?::uuid[])", id, open.stream().map(Line::id).toArray(UUID[]::new));
        history.add(type, r.id(), credit ? "credit note started" : "invoice started");
        return id;
    }

    /** Money that was paid ahead now pays the posted invoices of this bill. */
    private void use(UUID bill) {
        var settle = settlements.getObject();
        var receipts = db.fetch("SELECT p.receipt_id FROM accounting.running_payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.bill_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 ORDER BY p.id", bill).getValues(0, UUID.class);
        for (var invoice : db.fetch("SELECT id FROM accounting.invoice WHERE state = 'OPEN' AND kind <> 'CREDIT' AND archived_at IS NULL AND id IN (SELECT invoice_id FROM accounting.running_charge WHERE bill_id = ?::uuid) ORDER BY id", bill).getValues(0, UUID.class)) for (var receipt : receipts) {
            var debt = settle.of(invoice);
            var money = settle.of(receipt);
            // Somebody may have changed the customer on the draft. That is theirs to settle.
            if (debt == null || !debt.owed() || !Objects.equals(debt.contact(), money.contact())) continue;
            var amount = debt.balance().min(money.balance());
            if (amount.signum() > 0) settle.settle(debt.id(), money.id(), amount, null, true);
        }
    }
    @EventListener
    void posted(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        var row = db.fetchOne("SELECT bill_id FROM accounting.running_charge WHERE invoice_id = ?::uuid LIMIT 1", posted.id());
        if (row != null) use(row.get(0, UUID.class));
    }

    // ---- on the page of a payment service

    /** What the customer can pay online now, or null. @param most not more than this, such as a deposit, or null for all */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public BigDecimal payable(String type, Rec r, BigDecimal most) {
        var bill = find(type, r.id());
        if (bill == null || !online.getObject().ready() || online.getObject().state(key(), bill) == OnlinePayments.State.PENDING) return null;
        var left = worth(type(type), r).subtract(paid(type, r.id()));
        if (most != null) left = left.min(most);
        return left.signum() <= 0 ? null : left;
    }
    /** Call it inside a transaction, and start it outside with {@link #start}. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public OnlinePayments.Ask ask(String type, Rec r, BigDecimal most, String back) {
        var amount = payable(type, r, most);
        if (amount == null) throw Problem.conflict("There is nothing to pay here at the moment.");
        var row = db.fetchSingle("SELECT b.id, b.contact_id, b.reference, c.email FROM accounting.running_bill b JOIN contacts.contact c ON c.id = b.contact_id WHERE b.record_type = ? AND b.record_id = ?::uuid", type, r.id());
        return new OnlinePayments.Ask(key(), row.get(0, UUID.class), row.get(1, UUID.class), amount, type(type).title() + " " + row.get(2), row.get(3, String.class), back, 60, false);
    }
    public String start(OnlinePayments.Ask ask) { return online.getObject().start(ask); }
    /** Whether somebody may be paying on the page of the payment service right now, so what they pay for has to be kept. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public boolean paying(String type, UUID record) {
        var bill = find(type, record);
        return bill != null && online.getObject().state(key(), bill) != OnlinePayments.State.NONE;
    }
    /** Gives back what was paid online and is no longer owed, to the same card. @return how much was not paid online, or was used by an invoice, so a person has to give it back */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal giveBackOnline(String type, Rec r) {
        var rest = paid(type, r.id()).subtract(worth(type(type), r));
        if (rest.signum() <= 0) return BigDecimal.ZERO;
        var bill = lock(type, r.id());
        for (var receipt : db.fetch("SELECT p.receipt_id FROM accounting.running_payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.bill_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 ORDER BY r.date DESC, r.id DESC", bill).getValues(0, UUID.class)) {
            var part = rest.min(settlements.getObject().of(receipt).balance());
            if (part.signum() > 0 && online.getObject().refund(receipt, part, type(type).title())) rest = rest.subtract(part);
        }
        return rest;
    }


    @Override public String key() { return "running_bill"; }
    @Override
    public UUID paid(UUID id, Money money) {
        var row = db.fetchOne("SELECT record_type, record_id FROM accounting.running_bill WHERE id = ?::uuid", id);
        if (row == null) return null;
        var type = type(row.get(0, String.class));
        var r = Actor.withModuleRights(() -> records.getObject().lock(type.type(), row.get(1, UUID.class)));
        if (money.amount().compareTo(worth(type, r).subtract(paid(type.type(), r.id()))) > 0) return null;
        return pay(type.type(), r, new Pay(money.amount(), money.account(), "CARD", money.number(), null, null));
    }
    @Override
    public void refunded(UUID id, UUID receipt, BigDecimal amount) {
        db.execute("INSERT INTO accounting.running_payment (company_id, bill_id, receipt_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), id, receipt);
    }
}
