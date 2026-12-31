package com.modulyard.accounting;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Which payment or credit settled which invoice or bill. This only changes what is still open, and in another currency it books the gain or loss between the two rates. Checks no permission. */
@Component
public class Settlements {

    /** @param owed true for something like an invoice, false for something like a payment; @param foreignBalance what is open in its own currency, or null when that is ours */
    public record Item(UUID id, String side, boolean owed, UUID contact, String sourceType, UUID sourceId, String number, LocalDate date, LocalDate dueOn,
            BigDecimal amount, BigDecimal balance, String currency, BigDecimal foreignAmount, BigDecimal foreignBalance) {
        /** What is still open, in the currency it is settled in. */
        public BigDecimal left() { return currency == null ? balance : foreignBalance; }
        /** What a part of it is in our own money. The last part takes what is left, so nothing stays behind. */
        BigDecimal share(BigDecimal part) { return currency == null ? part : part.compareTo(foreignBalance) == 0 ? balance : balance.multiply(part).divide(foreignBalance, balance.scale(), java.math.RoundingMode.HALF_UP); }
    }

    private static final String SELECT = "SELECT id, side, owed, contact_id, source_type, source_id, number, date, due_on, amount, balance, currency, foreign_amount, foreign_balance FROM accounting.open_item ";

    private final DSLContext db;
    private final Records records;
    private final Ledger ledger;
    private final org.springframework.context.ApplicationEventPublisher events;

    Settlements(DSLContext db, Records records, Ledger ledger, org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.ledger = ledger;
        this.db = db;
        this.records = records;
    }

    private List<Item> items(String where, Object... values) {
        return db.resultQuery(SELECT + where, values).fetch(r -> new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, UUID.class), r.get(4, String.class),
                r.get(5, UUID.class), r.get(6, String.class), r.get(7, LocalDate.class), r.get(8, LocalDate.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), r.get(11, String.class), r.get(12, BigDecimal.class), r.get(13, BigDecimal.class)));
    }

    /** What a document left open, or null when it was for nothing. A reversal is not the document itself. */
    @Transactional(readOnly = true)
    public Item of(UUID source) {
        return items("WHERE source_id = ?::uuid ORDER BY id LIMIT 1", source).stream().findFirst().orElse(null);
    }

    public record Allocation(UUID id, String type, UUID sourceId, String number, BigDecimal amount, LocalDate date) {}

    /** The active allocations of one open item, in its settlement currency. */
    @Transactional(readOnly = true)
    public List<Allocation> allocations(Item item) {
        return db.resultQuery("""
                SELECT s.id, o.source_type, o.source_id, o.number, coalesce(s.foreign_amount, s.amount), s.date FROM accounting.settlement s
                  JOIN accounting.open_item o ON o.id = CASE WHEN s.owed_id = ?::uuid THEN s.paid_id ELSE s.owed_id END
                 WHERE ?::uuid IN (s.owed_id, s.paid_id) AND s.undone_at IS NULL ORDER BY s.date, s.id
                """, item.id(), item.id()).fetch(r -> new Allocation(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, LocalDate.class)));
    }

    /** @param owed what a customer still has to pay, less what they paid ahead; @param overdue the part whose day has passed */
    public record Standing(BigDecimal owed, BigDecimal overdue, LocalDate oldest) {}

    @Transactional(readOnly = true)
    public Standing customer(UUID contact, LocalDate dueBefore) {
        return customer(List.of(contact), dueBefore);
    }

    @Transactional(readOnly = true)
    public Standing customer(List<UUID> contacts, LocalDate dueBefore) {
        return db.resultQuery("""
                SELECT coalesce(sum(CASE WHEN owed THEN balance ELSE -balance END), 0), coalesce(sum((SELECT sum(p.amount) FROM accounting.parts_of(open_item) p WHERE p.due_on < ?::date)) FILTER (WHERE owed), 0), min(due_on) FILTER (WHERE owed AND due_on < ?::date)
                  FROM accounting.open_item WHERE side = 'CUSTOMER' AND contact_id = ANY(?::uuid[]) AND balance > 0""", dueBefore, dueBefore, contacts.toArray(UUID[]::new))
                .fetchSingle(r -> new Standing(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class), r.get(2, LocalDate.class)));
    }

    /** What could be settled against an item, oldest first. */
    @Transactional(readOnly = true)
    public List<Item> opposite(Item item) {
        return items("WHERE side = ? AND owed = ? AND contact_id = ?::uuid AND currency IS NOT DISTINCT FROM ? AND (balance > 0 OR foreign_balance > 0) ORDER BY due_on, id LIMIT 200", item.side(), !item.owed(), item.contact(), item.currency());
    }

    /** @param amount in the currency of both; @param tell whether the documents on both sides show it; off when a reversal cancels itself */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settle(UUID owed, UUID paid, BigDecimal amount, LocalDate date, boolean tell) {
        if (amount == null || amount.signum() <= 0) throw Problem.invalidField("amount", "Enter an amount above zero.");
        // Always in the same order, so two people settling at once never wait for each other.
        var both = items("WHERE id IN (?::uuid, ?::uuid) ORDER BY id FOR UPDATE", owed, paid);
        var debt = both.stream().filter(i -> i.id().equals(owed) && i.owed()).findFirst().orElseThrow(Problem::notFound);
        var money = both.stream().filter(i -> i.id().equals(paid) && !i.owed()).findFirst().orElseThrow(Problem::notFound);
        if (!debt.side().equals(money.side()) || !debt.contact().equals(money.contact())) throw Problem.invalid("Both must belong to the same contact.");
        if (!java.util.Objects.equals(debt.currency(), money.currency())) throw Problem.invalid(debt.number() + " and " + money.number() + " are in different currencies. Enter the payment in the currency of the document.");
        if (amount.compareTo(debt.left()) > 0) throw Problem.invalidField("amount", "Only " + debt.left().toPlainString() + " is left to pay on " + debt.number() + ".");
        if (amount.compareTo(money.left()) > 0) throw Problem.invalidField("amount", "Only " + money.left().toPlainString() + " is left on " + money.number() + ".");
        var latest = debt.date().isAfter(money.date()) ? debt.date() : money.date();
        var posted = db.fetchSingle("""
                SELECT max(e.date) FROM accounting.open_item o JOIN accounting.entry e ON e.id = o.entry_id
                 WHERE o.id IN (?::uuid, ?::uuid)
                """, owed, paid).get(0, LocalDate.class);
        if (posted != null && posted.isAfter(latest)) latest = posted;
        var day = date == null || date.isBefore(latest) ? latest : date;
        BigDecimal owedShare = debt.share(amount), paidShare = money.share(amount);
        boolean foreign = debt.currency() != null;
        var entry = foreign ? difference(debt, money, amount, paidShare.subtract(owedShare), day) : null;
        db.execute("INSERT INTO accounting.settlement (company_id, owed_id, paid_id, amount, date, paid_amount, foreign_amount, entry_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::date, ?::numeric, ?::numeric, ?::uuid)",
                Actor.current().requireCompany(), owed, paid, owedShare, day, foreign ? paidShare : null, foreign ? amount : null, entry);
        for (var item : both) change(item, (item.owed() ? owedShare : paidShare).negate(), foreign ? amount.negate() : null, tell ? "settled" : null);
    }

    /** Both sides are done with, but one was worth more in our money than the other. */
    private UUID difference(Item debt, Item money, BigDecimal foreign, BigDecimal more, LocalDate day) {
        if (more.signum() == 0) return null;
        boolean customer = debt.side().equals("CUSTOMER");
        var control = customer ? more : more.negate();
        var text = "Exchange difference, " + debt.number() + " and " + money.number();
        return ledger.postClosed(new Ledger.Posting(day, "GENERAL", text, null, List.of(
                Ledger.Line.of(ledger.account(customer ? "RECEIVABLE" : "PAYABLE"), control).contact(debt.contact(), null).about(text, null),
                Ledger.Line.of(ledger.accountOrAdd("EXCHANGE_DIFFERENCE", "7900", "Exchange gains and losses", "OTHER_INCOME"), control.negate())), List.of()));
    }

    private void change(Item item, BigDecimal ours, BigDecimal foreign, String action) {
        db.execute("UPDATE accounting.open_item SET balance = balance + ?::numeric, foreign_balance = foreign_balance + ?::numeric WHERE id = ?::uuid", ours, foreign, item.id());
        if (action != null) show(item, item.balance().add(ours), foreign == null ? null : item.foreignBalance().add(foreign), action);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void undo(UUID settlement) {
        var row = db.fetchOne("UPDATE accounting.settlement SET undone_at = now() WHERE id = ?::uuid AND undone_at IS NULL RETURNING owed_id, paid_id, amount, paid_amount, foreign_amount, entry_id, date", settlement);
        if (row == null) throw Problem.notFound();
        for (var item : items("WHERE id IN (?::uuid, ?::uuid) ORDER BY id FOR UPDATE", row.get(0), row.get(1))) {
            change(item, row.get(item.owed() || row.get(3) == null ? 2 : 3, BigDecimal.class), row.get(4, BigDecimal.class), "settlement undone");
        }
        if (row.get(5) != null) ledger.reverse(row.get(5, UUID.class), LocalDate.now(java.time.ZoneOffset.UTC), this);
    }

    /** Undoes everything this item settled, so its document can be reversed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void undoAll(UUID item) {
        db.fetch("SELECT id FROM accounting.settlement WHERE undone_at IS NULL AND ? IN (owed_id, paid_id) ORDER BY id", item).getValues(0, UUID.class).forEach(this::undo);
    }

    private void show(Item item, BigDecimal balance, BigDecimal foreign, String action) {
        if (item.sourceType() == null) return;
        Map<String, Object> values = new HashMap<>();
        switch (item.sourceType()) {
            case Accounting.INVOICE, Accounting.BILL -> {
                values.put("balance", balance);
                if (foreign != null) values.put("foreignBalance", foreign);
                values.put("state", (foreign == null ? balance : foreign).signum() == 0 ? "PAID" : "OPEN");
            }
            case Accounting.RECEIPT, Accounting.SUPPLIER_PAYMENT -> {
                values.put("unused", balance);
                if (foreign != null) values.put("foreignUnused", foreign);
            }
            default -> { return; }
        }
        records.set(item.sourceType(), item.sourceId(), values, action);
        boolean paid = item.left().signum() == 0, now = (foreign == null ? balance : foreign).signum() == 0;
        if (item.sourceType().equals(Accounting.INVOICE) && paid != now) events.publishEvent(new InvoiceSettled(item.sourceId()));
    }
}
