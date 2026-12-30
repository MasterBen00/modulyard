package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.CONTRACT;
import static java.math.BigDecimal.ZERO;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.storerooms.internal.StorageContracts.Contract;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Rent in advance, cover, boxes and the deposit. The running bill of the contract carries all of it, so nothing is charged twice. */
@Component
class StorageMoney {

    record Bill(UUID contract) {}
    record Deduction(String text, BigDecimal amount) {}
    private static final String DEPOSITS = "STORAGE_DEPOSITS";

    private final DSLContext db;
    private final StorageContracts contracts;
    private final ObjectProvider<RunningBills> bills;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Settlements> settlements;
    private final Ledger ledger;
    private final Company.Current companies;
    private final Jobs jobs;
    private final Numbers numbers;
    private final History history;

    StorageMoney(DSLContext db, StorageContracts contracts, ObjectProvider<RunningBills> bills, ObjectProvider<Records> records, ObjectProvider<Settlements> settlements, Ledger ledger, Company.Current companies, Jobs jobs, Numbers numbers, History history) {
        this.db = db;
        this.contracts = contracts;
        this.bills = bills;
        this.records = records;
        this.settlements = settlements;
        this.ledger = ledger;
        this.companies = companies;
        this.jobs = jobs;
        this.numbers = numbers;
        this.history = history;
    }

    // ---- what a renter owes

    /** The deposit that is wanted or was taken counts, less what was used for bills. A reservation is worth its first payment. */
    BigDecimal worth(Rec r) {
        var c = contracts.get(r.id(), false);
        var charged = bills.getObject().charged(CONTRACT, c.id());
        return switch (c.state()) {
            case "HELD" -> c.deposit().add(first(c));
            case "ACTIVE" -> charged.add(c.deposit().max(c.taken())).subtract(c.used());
            default -> charged.add(c.taken()).subtract(c.used());
        };
    }

    /** Rent and cover of the first bill. */
    BigDecimal first(Contract c) {
        var total = ZERO;
        for (var charge : wanted(c, StorageContracts.month(c.start()))) total = total.add(charge.price());
        return total;
    }

    private BigDecimal cover(Contract c, LocalDate month) {
        if (c.insurance().equals("NONE") || c.goodsValue().signum() == 0) return ZERO;
        var percent = contracts.house(c.house()).get(c.insurance().equals("BASIC") ? "cover_basic" : "cover_extended", BigDecimal.class);
        var from = c.start().isAfter(month) ? c.start() : month;
        var end = month.plusMonths(1);
        var until = c.end() != null && c.end().isBefore(end) ? c.end() : end;
        long days = Math.max(0, ChronoUnit.DAYS.between(from, until));
        return contracts.rounded(StorageContracts.prorate(c.goodsValue().multiply(percent).movePointLeft(2), (int) days, month.lengthOfMonth()));
    }

    /** Everything that should be on the bill for rent and cover up to the period that this month is in. */
    private List<Charge> wanted(Contract c, LocalDate month) {
        var first = StorageContracts.month(c.start());
        int months = (int) (Math.max(0, ChronoUnit.MONTHS.between(first, month)) / c.months() + 1) * c.months();
        var tax = contracts.house(c.house()).get("tax_group_id", UUID.class);
        var rooms = db.fetch("SELECT s.from_on, s.until_on, r.name FROM storerooms.stay s JOIN storerooms.room r ON r.id = s.room_id WHERE s.contract_id = ?::uuid ORDER BY s.from_on, s.id", c.id());
        var all = new ArrayList<Charge>();
        for (int i = 0; i < months; i++) {
            var m = first.plusMonths(i);
            if (c.end() != null && !m.isBefore(c.end())) break;
            var name = String.join(" and ", rooms.stream().filter(r -> r.get(0, LocalDate.class).isBefore(m.plusMonths(1)) && (r.get(1) == null || r.get(1, LocalDate.class).isAfter(m)) && (r.get(1) == null || r.get(1, LocalDate.class).isAfter(r.get(0, LocalDate.class)))).map(r -> r.get(2, String.class)).distinct().toList());
            var text = YearMonth.from(m).format(java.time.format.DateTimeFormatter.ofPattern("MMMM uuuu", java.util.Locale.ENGLISH));
            var on = m.isBefore(c.start()) ? c.start() : m;
            var rent = contracts.rent(c, m);
            if (rent.signum() > 0) all.add(Charge.of("rent:" + YearMonth.from(m), "Storage in " + name + ", " + text, on, rent).tax(tax));
            var cover = cover(c, m);
            if (cover.signum() > 0) all.add(Charge.of("cover:" + YearMonth.from(m), "Cover for goods worth " + companies.get().money(c.goodsValue()) + ", " + text, on, cover).tax(tax));
        }
        return all;
    }

    // ---- bills

    /** Charges what is due, takes back what changed, and makes one invoice or credit note of the difference. Safe to repeat. */
    boolean bill(UUID id) {
        contracts.serialize();
        var c = contracts.get(id, true);
        if (!List.of("ACTIVE", "ENDED").contains(c.state())) return false;
        var bills = this.bills.getObject();
        bills.open(CONTRACT, id, c.contact(), c.number(), null);
        var month = StorageContracts.month(contracts.today());
        var wanted = wanted(c, month);
        bills.sync(CONTRACT, id, "rent:", wanted.stream().filter(w -> w.key().startsWith("rent:")).toList(), "The rental changed");
        bills.sync(CONTRACT, id, "cover:", wanted.stream().filter(w -> w.key().startsWith("cover:")).toList(), "The rental changed");
        if (c.state().equals("ACTIVE")) boxes(c, month);
        db.execute("UPDATE storerooms.contract SET billed_on = ?::date WHERE id = ?::uuid", month, id);
        return invoice(c);
    }

    private void boxes(Contract c, LocalDate now) {
        for (var g : db.fetch("SELECT id, name, remaining, monthly, received_on FROM storerooms.goods WHERE contract_id = ?::uuid AND remaining > 0 AND monthly > 0 ORDER BY name", c.id())) {
            var from = g.get(4, LocalDate.class);
            for (var m = StorageContracts.month(from); !m.isAfter(now); m = m.plusMonths(1)) {
                int days = m.isBefore(from) ? m.lengthOfMonth() - from.getDayOfMonth() + 1 : m.lengthOfMonth();
                var price = contracts.rounded(StorageContracts.prorate(g.get(3, BigDecimal.class).multiply(BigDecimal.valueOf(g.get(2, Integer.class))), days, m.lengthOfMonth()));
                bills.getObject().charge(CONTRACT, c.id(), Charge.of("boxes:" + g.get(0) + ":" + YearMonth.from(m), g.get(2) + " boxes of " + g.get(1) + ", " + YearMonth.from(m), m.isBefore(from) ? from : m, price));
            }
        }
    }

    void charge(Contract c, String key, String text, BigDecimal amount, String reason) {
        var charge = Charge.of(key, text, contracts.today(), amount);
        bills.getObject().charge(CONTRACT, c.id(), reason == null ? charge : new Charge(charge.key(), charge.text(), charge.on(), charge.quantity(), charge.price(), null, null, reason));
    }

    private boolean invoice(Contract c) {
        var bills = this.bills.getObject();
        var open = bills.charges(CONTRACT, c.id()).stream().filter(l -> l.invoice() == null).map(RunningBills.Line::amount).reduce(ZERO, BigDecimal::add);
        if (open.signum() == 0) return false;
        var r = Actor.withModuleRights(() -> records.getObject().get(CONTRACT, c.id()));
        var invoice = bills.invoice(CONTRACT, r);
        Actor.withModuleRights(() -> { records.getObject().act(Accounting.INVOICE, invoice, "post"); return null; });
        noteRun();
        return true;
    }

    /** One line for each day on which bills were made. */
    private void noteRun() {
        var today = contracts.today();
        if (db.execute("UPDATE storerooms.bill_run SET invoice_count = invoice_count + 1, updated_at = now(), version = version + 1 WHERE on_date = ?::date", today) == 0)
            db.execute("INSERT INTO storerooms.bill_run (company_id, name, on_date, invoice_count) VALUES (?::uuid, ?, ?::date, 1)", contracts.company(), numbers.next("STB", today), today);
    }

    /** Each contract is a job of its own, so one with a problem does not hold up the others. */
    int start() {
        var due = db.fetch("SELECT id FROM storerooms.contract WHERE state = 'ACTIVE' AND (billed_on IS NULL OR billed_on < ?::date) ORDER BY name", StorageContracts.month(contracts.today())).getValues(0, UUID.class);
        for (var id : due) jobs.add("storerooms.bill", new Bill(id));
        return due.size();
    }

    // ---- the deposit

    /** Hears of every payment and refund. */
    void paid(Rec given) {
        var c = contracts.get(given.id(), true);
        if (c.state().equals("HELD")) {
            if (bills.getObject().paid(CONTRACT, c.id()).compareTo(worth(given)) < 0) return;
            // The room is still theirs, also when the money comes a moment after the time was up.
            db.execute("UPDATE storerooms.contract SET expires_at = greatest(expires_at, now() + interval '1 minute') WHERE id = ?::uuid", c.id());
            c = contracts.activate(contracts.get(c.id(), true));
        }
        if (!c.state().equals("ACTIVE")) return;
        takeDeposit(c);
        if (db.fetchSingle("SELECT billed_on FROM storerooms.contract WHERE id = ?::uuid", c.id()).get(0) == null) bill(c.id());
    }

    /** Money that no bill needs fills up the deposit. In the books it moves from the customer's account to what we owe. */
    private void takeDeposit(Contract c) {
        var missing = c.deposit().subtract(c.taken());
        var settle = settlements.getObject();
        for (var receipt : db.fetch("""
                SELECT p.receipt_id FROM accounting.running_payment p JOIN accounting.running_bill b ON b.id = p.bill_id JOIN accounting.receipt r ON r.id = p.receipt_id
                 WHERE b.record_type = ? AND b.record_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 ORDER BY p.id""", CONTRACT, c.id()).getValues(0, UUID.class)) {
            var money = settle.of(receipt);
            var part = money == null ? ZERO : missing.min(money.balance());
            if (part.signum() <= 0) continue;
            var move = move(c, "TAKEN", part, List.of(Ledger.Line.of(ledger.account("RECEIVABLE"), part).contact(c.contact(), contracts.today()), Ledger.Line.of(deposits(), part.negate())));
            settle.settle(settle.of(move).id(), money.id(), part, null, true);
            db.execute("UPDATE storerooms.contract SET taken = taken + ?, held = held + ? WHERE id = ?::uuid", part, part, c.id());
            missing = missing.subtract(part);
        }
    }

    private UUID deposits() { return ledger.accountOrAdd(DEPOSITS, "2096", "Deposits of storage customers", "CURRENT_LIABILITY"); }

    private UUID move(Contract c, String kind, BigDecimal amount, List<Ledger.Line> lines) {
        var id = UUID.randomUUID();
        var today = contracts.today();
        var entry = ledger.post(new Ledger.Posting(today, "GENERAL", "Deposit of " + c.number(), new Ledger.Source("storerooms.deposit", id, c.number()), lines, List.of()));
        db.execute("INSERT INTO storerooms.deposit_move (id, company_id, contract_id, entry_id, kind, amount, on_date) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?::date)", id, contracts.company(), c.id(), entry, kind, amount, today);
        return id;
    }

    /** At the end the deposit pays the bills that are still open. */
    private void useDeposit(Contract c) {
        var settle = settlements.getObject();
        var held = c.held();
        for (var invoice : openInvoices(c.id())) {
            var debt = settle.of(invoice);
            if (debt == null || !debt.owed() || debt.currency() != null || !c.contact().equals(debt.contact())) continue;
            var part = held.min(debt.balance());
            if (part.signum() <= 0) continue;
            var move = move(c, "USED", part, List.of(Ledger.Line.of(deposits(), part), Ledger.Line.of(ledger.account("RECEIVABLE"), part.negate()).contact(c.contact(), contracts.today())));
            settle.settle(debt.id(), settle.of(move).id(), part, null, true);
            db.execute("UPDATE storerooms.contract SET used = used + ?, held = held - ? WHERE id = ?::uuid", part, part, c.id());
            held = held.subtract(part);
        }
    }

    List<UUID> openInvoices(UUID contract) {
        return db.fetch("""
                SELECT i.id FROM accounting.invoice i WHERE i.state = 'OPEN' AND i.kind <> 'CREDIT' AND i.balance > 0 AND i.archived_at IS NULL
                   AND i.id IN (SELECT l.invoice_id FROM accounting.running_charge l JOIN accounting.running_bill b ON b.id = l.bill_id WHERE b.record_type = ? AND b.record_id = ?::uuid) ORDER BY i.due_on, i.id""", CONTRACT, contract).getValues(0, UUID.class);
    }

    /** The room was looked at. What is broken goes on the last bill, and the deposit pays what is open. */
    void finish(Contract c, String inspection, List<Deduction> deductions) {
        contracts.finish(c, inspection);
        int n = 0;
        for (var d : deductions == null ? List.<Deduction>of() : deductions) {
            var amount = contracts.amount(d.amount(), "deductions", null);
            if (amount.signum() == 0) throw Problem.invalidField("deductions", "Enter an amount above zero.");
            charge(c, "damage:" + ++n, StorageContracts.required(d.text(), "deductions", 200), amount, "Found when the room was given back");
        }
        bill(c.id());
        useDeposit(contracts.get(c.id(), true));
        history.add(CONTRACT, c.id(), "room given back");
    }

    void giveBack(Contract c, UUID account) {
        if (!c.state().equals("ENDED")) throw Problem.conflict("Check the room and end the contract first.");
        if (c.held().signum() <= 0) throw Problem.conflict("Nothing is left of the deposit.");
        if (account == null || db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND archived_at IS NULL LIMIT 1", account) == null) throw Problem.invalidField("accountId", "Choose where the money comes from.");
        move(c, "BACK", c.held(), List.of(Ledger.Line.of(deposits(), c.held()), Ledger.Line.of(account, c.held().negate())));
        db.execute("UPDATE storerooms.contract SET held = 0 WHERE id = ?::uuid", c.id());
        history.add(CONTRACT, c.id(), "gave back the deposit, " + companies.get().money(c.held()));
        contracts.mail(c.email(), "Your storage deposit", "We gave back " + companies.get().money(c.held()) + " of the deposit for " + c.number() + ".");
    }

    @Component
    static class BillJob implements Jobs.Handler<Bill> {
        private final ObjectProvider<StorageMoney> money;
        private final TransactionTemplate transaction;
        BillJob(ObjectProvider<StorageMoney> money, TransactionTemplate transaction) { this.money = money; this.transaction = transaction; }
        @Override public String kind() { return "storerooms.bill"; }
        @Override public Class<Bill> payloadType() { return Bill.class; }
        @Override public void run(Bill b) { transaction.executeWithoutResult(t -> money.getObject().bill(b.contract())); }
    }

    @Component
    static class HoldJob implements Jobs.Handler<StorageContracts.Hold> {
        private final StorageContracts contracts;
        private final TransactionTemplate transaction;
        HoldJob(StorageContracts contracts, TransactionTemplate transaction) { this.contracts = contracts; this.transaction = transaction; }
        @Override public String kind() { return "storerooms.hold"; }
        @Override public Class<StorageContracts.Hold> payloadType() { return StorageContracts.Hold.class; }
        @Override public void run(StorageContracts.Hold hold) { transaction.executeWithoutResult(t -> { contracts.serialize(); contracts.expire(); }); }
    }
}
