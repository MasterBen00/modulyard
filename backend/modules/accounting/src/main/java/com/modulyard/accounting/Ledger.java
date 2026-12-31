package com.modulyard.accounting;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only way into the books. Checks no permission, so the caller must.
 * The database refuses entries that do not balance, that change later, or that fall in a closed period.
 */
@Component
public class Ledger {

    /**
     * @param amount above zero is a debit, below zero a credit; @param dueOn only for customer and supplier accounts
     * @param currency when the money was in another currency, with foreign saying how much, with the same sign as amount
     */
    public record Line(UUID account, BigDecimal amount, UUID contact, UUID costCentre, String description, LocalDate dueOn, String currency, BigDecimal foreign, LocalDate documentDate) {
        public Line(UUID account, BigDecimal amount, UUID contact, UUID costCentre, String description, LocalDate dueOn) { this(account, amount, contact, costCentre, description, dueOn, null, null); }
        public Line(UUID account, BigDecimal amount, UUID contact, UUID costCentre, String description, LocalDate dueOn, String currency, BigDecimal foreign) { this(account, amount, contact, costCentre, description, dueOn, currency, foreign, null); }
        public Line in(String currency, BigDecimal foreign) { return new Line(account, amount, contact, costCentre, description, dueOn, currency, foreign, documentDate); }
        public static Line of(UUID account, BigDecimal amount) { return new Line(account, amount, null, null, null, null); }
        public Line contact(UUID contact, LocalDate dueOn) { return new Line(account, amount, contact, costCentre, description, dueOn, currency, foreign, documentDate); }
        public Line about(String description, UUID costCentre) { return new Line(account, amount, contact, costCentre, description, dueOn, currency, foreign, documentDate); }
        public Line dated(LocalDate date) { return new Line(account, amount, contact, costCentre, description, dueOn, currency, foreign, date); }
    }
    /** @param base before tax; both are below zero for a credit note */
    public record Tax(String side, UUID group, BigDecimal percent, BigDecimal base, BigDecimal tax, boolean claimable) {}
    /** The document behind an entry. */
    public record Source(String type, UUID id, String number) {}

    /** Posted debits less credits on an account, for one source document. */
    public record SourceBalance(BigDecimal total, BigDecimal inJournal) {}

    public SourceBalance sourceBalance(String type, UUID id, UUID account, String journal) {
        return db.fetchSingle("""
                SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0),
                       coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FILTER (WHERE e.journal = ?), 0)
                  FROM accounting.entry e
                  JOIN accounting.entry_line l ON l.company_id = e.company_id AND l.parent_id = e.id
                 WHERE e.company_id = platform.current_company() AND e.source_type = ? AND e.source_id = ?::uuid
                   AND e.state = 'POSTED' AND l.account_id = ?::uuid
                """, journal, type, id, account).map(r -> new SourceBalance(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class)));
    }

    public record Posting(LocalDate date, String journal, String description, Source source, List<Line> lines, List<Tax> taxes) {}

    private record Account(UUID id, String name, String kind, boolean archived, String currency, String role) {}

    private final DSLContext db;
    private final Numbers numbers;
    private final History history;

    Ledger(DSLContext db, Numbers numbers, History history) {
        this.db = db;
        this.numbers = numbers;
        this.history = history;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID post(Posting posting) {
        return post(posting, null, true);
    }

    /** Lines on customer and supplier accounts that leave nothing open, such as the difference between two rates when both sides are settled. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID postClosed(Posting posting) {
        return post(posting, null, false);
    }

    private UUID post(Posting p, UUID reverses, boolean open) {
        var lines = p.lines().stream().filter(l -> l.amount().signum() != 0).toList();
        // A document of zero changes nothing in the books, but its tax base may still matter.
        if (lines.isEmpty() && p.taxes().isEmpty()) return null;
        if (lines.isEmpty()) return null;
        checkOpen(p.date());
        var actor = Actor.current();
        var id = db.fetchSingle("""
                INSERT INTO accounting.entry (company_id, date, journal, description, reverses_id, source_type, source_id, source_number, owner_id, created_by)
                VALUES (?::uuid, ?::date, ?, ?, ?::uuid, ?, ?::uuid, ?, ?::uuid, ?::uuid) RETURNING id
                """, actor.requireCompany(), p.date(), p.journal(), p.description(), reverses, p.source() == null ? null : p.source().type(),
                p.source() == null ? null : p.source().id(), p.source() == null ? null : p.source().number(), actor.userId(), actor.userId()).get(0, UUID.class);
        int position = 0;
        for (var line : lines) {
            db.execute("""
                    INSERT INTO accounting.entry_line (company_id, parent_id, position, account_id, contact_id, cost_centre_id, description, debit, credit, foreign_amount)
                    VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?::numeric)
                    """, actor.companyId(), id, position++, line.account(), line.contact(), line.costCentre(), line.description(),
                    line.amount().signum() > 0 ? line.amount() : null, line.amount().signum() < 0 ? line.amount().negate() : null, line.foreign());
        }
        finish(id, p, lines, open, reverses != null);
        for (var tax : p.taxes()) {
            db.execute("INSERT INTO accounting.tax_entry (company_id, entry_id, side, tax_group_id, percent, base, tax, claimable) VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?, ?, ?, ?)",
                    actor.companyId(), id, tax.side(), tax.group(), tax.percent(), tax.base(), tax.tax(), tax.claimable());
        }
        return id;
    }

    /** Posts an entry someone typed in. Its lines are already stored. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void postTyped(UUID entry, Posting p) {
        checkOpen(p.date());
        finish(entry, p, p.lines(), true, false);
    }

    private void finish(UUID entry, Posting p, List<Line> lines, boolean open, boolean reversal) {
        var difference = lines.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (difference.signum() != 0) throw Problem.invalid("Debits and credits differ by " + difference.abs().toPlainString() + ".");
        if (lines.size() < 2) throw Problem.invalid("An entry needs at least two lines.");
        var accounts = accounts(lines.stream().map(Line::account).toList());
        for (var line : lines) {
            var account = accounts.get(line.account());
            if (account.archived()) throw Problem.invalid("The account " + account.name() + " is archived. Restore it or choose another.");
            // Only goods that come or go change this account, so it is always worth what is in the warehouse. What was typed in before this rule can still be reversed.
            if ("STOCK".equals(account.role()) && !p.journal().equals("STOCK") && !(reversal && p.journal().equals("GENERAL")))
                throw Problem.invalid("The account " + account.name() + " follows the goods in Stock by itself. Correct the goods with a stock adjustment, or choose another account here.");
            if (control(account) && line.contact() == null) throw Problem.invalid("Choose a contact for each line on " + account.name() + ".");
            if (account.currency() != null && (line.foreign() == null || line.currency() != null && !line.currency().equals(account.currency())))
                throw Problem.invalid(account.name() + " is kept in " + account.currency() + ", so the amount in " + account.currency() + " is needed too.");
        }
        var number = numbers.next("JE", p.date());
        db.execute("UPDATE accounting.entry SET state = 'POSTED', number = ?, version = version + 1, updated_at = now() WHERE id = ?::uuid", number, entry);
        history.add(Accounting.ENTRY, entry, "posted");
        for (var line : lines) {
            var account = accounts.get(line.account());
            if (!open || !control(account)) continue;
            boolean customer = account.kind().equals("RECEIVABLE");
            db.execute("""
                    INSERT INTO accounting.open_item (company_id, side, owed, contact_id, entry_id, source_type, source_id, number, date, due_on, amount, balance, currency, foreign_amount, foreign_balance)
                    VALUES (?::uuid, ?, ?, ?::uuid, ?::uuid, ?, ?::uuid, ?, ?::date, ?::date, ?, ?, ?, ?::numeric, ?::numeric)
                    """, Actor.current().companyId(), customer ? "CUSTOMER" : "SUPPLIER", customer == line.amount().signum() > 0, line.contact(), entry,
                    p.source() == null ? null : p.source().type(), p.source() == null ? null : p.source().id(),
                    p.source() == null ? line.description() == null ? number : line.description() : p.source().number(),
                    line.documentDate() == null ? p.date() : line.documentDate(), line.dueOn() == null ? p.date() : line.dueOn(), line.amount().abs(), line.amount().abs(),
                    line.currency(), line.currency() == null ? null : line.foreign().abs(), line.currency() == null ? null : line.foreign().abs());
        }
    }

    private static boolean control(Account account) {
        return account.kind().equals("RECEIVABLE") || account.kind().equals("PAYABLE");
    }

    private Map<UUID, Account> accounts(Collection<UUID> ids) {
        return db.resultQuery("SELECT id, name, kind, archived_at IS NOT NULL, currency, role FROM accounting.account WHERE id = ANY(?::uuid[])", (Object) ids.toArray(UUID[]::new))
                .fetchMap(r -> r.get(0, UUID.class), r -> new Account(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, String.class), r.get(5, String.class)));
    }

    /** Adds the exact opposite of an entry. The first one stays as it was. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID reverse(UUID entry, LocalDate date, Settlements settlements) {
        var first = db.resultQuery("SELECT date, journal, number, source_type, source_id, source_number, state FROM accounting.entry WHERE id = ?::uuid", entry).fetchOne();
        if (first == null || !first.get(6, String.class).equals("POSTED")) throw Problem.notFound();
        if (db.fetchSingle("SELECT EXISTS (SELECT 1 FROM accounting.entry WHERE reverses_id = ?::uuid)", entry).get(0, Boolean.class)) throw Problem.conflict("This was already reversed.");
        if (date.isBefore(first.get(0, LocalDate.class))) date = first.get(0, LocalDate.class);
        var items = items(entry);
        if (items.stream().anyMatch(i -> i.balance().compareTo(i.amount()) != 0)) throw Problem.conflict("Part of this is already settled. Undo that first.");
        var lines = db.resultQuery("SELECT account_id, coalesce(credit, 0) - coalesce(debit, 0), contact_id, cost_centre_id, description, -foreign_amount,"
                + " coalesce((SELECT currency FROM accounting.account a WHERE a.id = account_id), (SELECT max(i.currency) FROM accounting.open_item i WHERE i.entry_id = parent_id)) FROM accounting.entry_line WHERE parent_id = ?::uuid ORDER BY position", entry)
                .fetch(r -> new Line(r.get(0, UUID.class), r.get(1, BigDecimal.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, String.class), null, r.get(5) == null ? null : r.get(6, String.class), r.get(5, BigDecimal.class)));
        var taxes = db.resultQuery("SELECT side, tax_group_id, percent, -base, -tax, claimable FROM accounting.tax_entry WHERE entry_id = ?::uuid", entry)
                .fetch(r -> new Tax(r.get(0, String.class), r.get(1, UUID.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, Boolean.class)));
        var source = first.get(4) == null ? null : new Source(first.get(3, String.class), first.get(4, UUID.class), first.get(5, String.class));
        var opposite = post(new Posting(date, first.get(1, String.class), "Reverses " + first.get(2, String.class), source, lines, taxes), entry, !items.isEmpty());
        history.add(Accounting.ENTRY, entry, "reversed");
        var after = items(opposite);
        for (int i = 0; i < items.size(); i++) {
            var a = items.get(i);
            var b = after.get(i);
            settlements.settle(a.owed() ? a.id() : b.id(), a.owed() ? b.id() : a.id(), a.foreign() == null ? a.amount() : a.foreign(), date, false);
        }
        return opposite;
    }

    private record Item(UUID id, boolean owed, BigDecimal amount, BigDecimal balance, BigDecimal foreign) {}

    private List<Item> items(UUID entry) {
        return new ArrayList<>(db.resultQuery("SELECT id, owed, amount, balance, foreign_amount FROM accounting.open_item WHERE entry_id = ?::uuid ORDER BY id", entry)
                .fetch(r -> new Item(r.get(0, UUID.class), r.get(1, Boolean.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class))));
    }

    /** Stops with a clear message when the books are closed for this day. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkOpen(LocalDate date) {
        // Waits for someone who is closing the month right now.
        var closed = db.fetchOne("SELECT locked_until FROM accounting.settings FOR SHARE");
        if (closed == null) throw notSetUp();
        if (closed.get(0) != null && !date.isAfter(closed.get(0, LocalDate.class))) {
            throw Problem.invalidField("date", "The books are closed until " + closed.get(0) + ". Use a later date.");
        }
    }

    private static Problem notSetUp() {
        return Problem.conflict("Accounting is not set up yet. Open Accounting settings and choose a chart of accounts.");
    }

    /** @param role such as SALES; see the chart of accounts */
    @Transactional(readOnly = true)
    public UUID account(String role) {
        return find(role).orElseThrow(Ledger::notSetUp);
    }

    @Transactional(readOnly = true)
    public Optional<UUID> find(String role) {
        return Optional.ofNullable(db.fetchOne("SELECT id FROM accounting.account WHERE role = ?", role)).map(r -> r.get(0, UUID.class));
    }

    /** For modules with accounts of their own, such as stock. Adds the account the first time. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID accountOrAdd(String role, String code, String name, String kind) {
        checkSetUp();
        db.execute("""
                INSERT INTO accounting.account (company_id, code, name, kind, role)
                SELECT ?::uuid, CASE WHEN EXISTS (SELECT 1 FROM accounting.account WHERE code = ?) THEN ? || '-' || ? ELSE ? END, ?, ?, ?
                 WHERE NOT EXISTS (SELECT 1 FROM accounting.account WHERE role = ?) ON CONFLICT DO NOTHING
                """, Actor.current().requireCompany(), code, code, role, code, name, kind, role, role);
        return account(role);
    }

    private void checkSetUp() {
        if (db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) throw notSetUp();
    }
}
