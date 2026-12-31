package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;
import static com.modulyard.law.internal.Access.*;
import static com.modulyard.law.internal.LawTypes.*;

import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class Trust {
    record Move(UUID key, String kind, BigDecimal amount, String reason, UUID billId, UUID reversesId) {}
    record Compare(LocalDate monthEnd, BigDecimal statement, String note) {}

    private static final String SOURCE = "law.trust";
    private static final String BANK = "LAW_TRUST_BANK", LIABLE = "LAW_CLIENT_MONEY";
    private final DSLContext db;
    private final Access access;
    private final Company.Current companies;
    private final Settings settings;
    private final Numbers numbers;
    private final Ledger ledger;
    private final ObjectProvider<Settlements> settlements;
    private final History history;

    Trust(DSLContext db, Access access, Company.Current companies, Settings settings, Numbers numbers, Ledger ledger, ObjectProvider<Settlements> settlements, History history) {
        this.db = db; this.access = access; this.companies = companies; this.settings = settings; this.numbers = numbers;
        this.ledger = ledger; this.settlements = settlements; this.history = history;
    }

    UUID request(UUID id, Move form) {
        var m = access.matter(id, TRUST, true);
        if (List.of("ASKED", "DECLINED").contains(m.get("state", String.class))) throw Problem.conflict("Open the matter first.");
        var key = Work.key(form.key());
        if (db.fetchOne("SELECT 1 FROM law.trust WHERE id = ?::uuid AND matter_id = ?::uuid AND asked_by = ?::uuid LIMIT 1", key, id, person()) != null) return key;
        var why = text("reason", form.reason(), 2000, true);
        var kind = form.kind();
        if (kind == null || !List.of("RECEIPT", "PAYMENT", "BILL", "CORRECTION").contains(kind)) throw Problem.invalidField("kind", "Choose a movement.");
        var original = "CORRECTION".equals(kind) ? movement(id, form.reversesId()) : null;
        BigDecimal amount;
        UUID bill = null;
        if (original != null) {
            if (original.get("posted_on") == null || "CORRECTION".equals(original.get("kind", String.class))) throw Problem.invalidField("reversesId", "Choose a posted movement to correct.");
            if (db.fetchOne("SELECT 1 FROM law.trust WHERE reverses_id = ?::uuid AND rejected_at IS NULL LIMIT 1", form.reversesId()) != null) throw Problem.conflict("A correction already exists for this movement.");
            amount = original.get("amount", BigDecimal.class).negate();
        } else {
            amount = settings.money("amount", form.amount(), false);
            if (!"RECEIPT".equals(kind)) amount = amount.negate();
            if ("BILL".equals(kind)) {
                bill = form.billId();
                var debt = debt(id, bill);
                if (debt.left().compareTo(amount.abs()) < 0) throw Problem.invalidField("amount", "Enter no more than the unpaid amount.");
            }
        }
        if (m.get("trust_balance", BigDecimal.class).add(amount).signum() < 0) throw Problem.invalidField("amount", "This matter has less client money than that.");
        var today = companies.get().today();
        var number = numbers.next("TFR", today);
        if (db.execute("""
                INSERT INTO law.trust (id, company_id, matter_id, number, kind, amount, reason, asked_by, asked_on, bill_id, reverses_id)
                VALUES (?::uuid, platform.current_company(), ?::uuid, ?, ?, ?, ?, ?::uuid, ?::date, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING
                """, key, id, number, kind, amount, why, person(), today, bill, original == null ? null : form.reversesId()) != 1)
            throw Problem.conflict("This movement key has already been used.");
        if ("RECEIPT".equals(kind)) post(m, movement(id, key), null);
        else history.add(MATTER, id, "client money movement requested");
        return key;
    }

    void decide(UUID id, UUID key, boolean approve) {
        var matter = access.matter(id, APPROVE, true);
        var request = movement(id, key);
        var who = person();
        if (who.equals(request.get("asked_by", UUID.class))) throw Problem.notAllowed("A second person must decide this movement.");
        if (request.get("posted_on") != null && approve) return;
        if (request.get("posted_on") != null || request.get("rejected_at") != null) throw Problem.conflict("This movement has already been decided.");
        if (!approve) {
            db.execute("UPDATE law.trust SET rejected_at = now(), approved_by = ?::uuid WHERE id = ?::uuid", who, key);
            // A rejected correction stays on file and may be requested again.
            history.add(MATTER, id, "client money movement refused");
            return;
        }
        post(matter, request, who);
    }

    private Record movement(UUID matter, UUID id) {
        return db.fetchOptional("SELECT * FROM law.trust WHERE matter_id = ?::uuid AND id = ?::uuid FOR UPDATE", matter, id).orElseThrow(Problem::notFound);
    }

    private Settlements.Item debt(UUID matter, UUID bill) {
        var invoice = db.fetchOptional("SELECT invoice_id FROM law.bill WHERE matter_id = ?::uuid AND id = ?::uuid AND state = 'ISSUED'", matter, bill)
                .orElseThrow(() -> Problem.invalidField("billId", "Choose an issued bill on this matter.")).get(0, UUID.class);
        var debt = settlements.getObject().of(invoice);
        if (debt == null || !debt.owed() || debt.currency() != null || debt.left().signum() <= 0)
            throw Problem.invalidField("billId", "This bill has no unpaid amount in the office currency.");
        return debt;
    }

    private void bookLock() { db.fetch("SELECT pg_advisory_xact_lock(hashtextextended('law trust ' || platform.current_company()::text, 0))"); }

    private void post(Record matter, Record movement, UUID approver) {
        bookLock();
        var id = matter.get("id", UUID.class);
        var key = movement.get("id", UUID.class);
        var amount = movement.get("amount", BigDecimal.class);
        var balance = matter.get("trust_balance", BigDecimal.class).add(amount);
        if (balance.signum() < 0) throw Problem.invalidField("amount", "This matter has less client money than that.");
        var today = companies.get().today();
        if (db.fetchOne("SELECT 1 FROM law.reconciliation WHERE month_end >= ?::date LIMIT 1", today) != null)
            throw Problem.conflict("This month has already been compared with the bank.");
        var kind = movement.get("kind", String.class);
        var settle = settlements.getObject();
        UUID entry;
        UUID allocation = null;
        if (kind.equals("CORRECTION")) {
            var original = movement(id, movement.get("reverses_id", UUID.class));
            var priorAllocation = original.get("settlement_id", UUID.class);
            if (priorAllocation != null && db.fetchOne("SELECT 1 FROM accounting.settlement WHERE id = ?::uuid AND undone_at IS NULL LIMIT 1", priorAllocation) != null) settle.undo(priorAllocation);
            entry = ledger.reverse(original.get("entry_id", UUID.class), today, settle);
        } else {
            var bank = ledger.accountOrAdd(BANK, "1095", "Client money bank", "BANK");
            var liable = ledger.accountOrAdd(LIABLE, "2095", "Client money held", "CURRENT_LIABILITY");
            var lines = new ArrayList<>(List.of(Ledger.Line.of(bank, amount), Ledger.Line.of(liable, amount.negate())));
            Settlements.Item debt = null;
            if (kind.equals("BILL")) {
                debt = debt(id, movement.get("bill_id", UUID.class));
                if (debt.left().compareTo(amount.abs()) < 0) throw Problem.invalidField("amount", "The unpaid amount is now smaller. Ask for a new movement.");
                lines.add(Ledger.Line.of(ledger.account("BANK"), amount.abs()));
                lines.add(Ledger.Line.of(ledger.account("RECEIVABLE"), amount).contact(debt.contact(), today));
            }
            entry = ledger.post(new Ledger.Posting(today, "GENERAL", "Client money", new Ledger.Source(SOURCE, key, movement.get("number", String.class)), lines, List.of()));
            if (debt != null) {
                var paid = settle.of(key);
                settle.settle(debt.id(), paid.id(), amount.abs(), today, true);
                allocation = db.fetchSingle("SELECT id FROM accounting.settlement WHERE owed_id = ?::uuid AND paid_id = ?::uuid AND undone_at IS NULL LIMIT 1", debt.id(), paid.id()).get(0, UUID.class);
            }
        }
        db.execute("UPDATE law.matter SET trust_balance = ? WHERE id = ?::uuid", balance, id);
        db.execute("UPDATE law.trust SET posted_on = ?::date, approved_by = ?::uuid, entry_id = ?::uuid, settlement_id = ?::uuid WHERE id = ?::uuid", today, approver, entry, allocation, key);
        history.add(MATTER, id, "client money movement posted");
    }

    List<Map<String, Object>> list(UUID id) {
        return db.fetch("""
                SELECT id, number, kind, amount::text AS amount, reason, asked_by AS "askedBy", asked_on AS "askedOn", approved_by AS "approvedBy",
                       posted_on AS "postedOn", rejected_at AS "rejectedAt", bill_id AS "billId", reverses_id AS "reversesId"
                FROM law.trust WHERE matter_id = ?::uuid ORDER BY number DESC, id LIMIT 300
                """, id).map(Rows::plain);
    }

    Map<String, Object> compare(Compare form) {
        access.all(RECONCILE);
        var day = form.monthEnd();
        if (day == null || day.getDayOfMonth() != day.lengthOfMonth() || !day.isBefore(companies.get().today()))
            throw Problem.invalidField("monthEnd", "Choose the last day of a past month.");
        var statement = form.statement() == null ? null : settings.money("statement", form.statement().abs(), true).multiply(BigDecimal.valueOf(form.statement().signum()));
        if (statement == null) throw Problem.invalidField("statement", "Enter the bank balance.");
        var note = text("note", form.note(), 2000, false);
        bookLock();
        var visible = completeTotal(day);
        var books = db.fetchSingle("""
                SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FILTER (WHERE a.role = ?), 0),
                       coalesce(sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) FILTER (WHERE a.role = ?), 0)
                FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id
                WHERE a.role IN (?, ?) AND e.state = 'POSTED' AND e.date <= ?::date
                """, BANK, LIABLE, BANK, LIABLE, day);
        db.execute("""
                INSERT INTO law.reconciliation (company_id, month_end, statement, ledger, liability, matters, note, checked_by)
                VALUES (platform.current_company(), ?::date, ?, ?, ?, ?, ?, ?::uuid)
                ON CONFLICT (company_id, month_end) DO UPDATE SET statement = excluded.statement, ledger = excluded.ledger,
                    liability = excluded.liability, matters = excluded.matters, note = excluded.note, checked_by = excluded.checked_by, checked_at = now()
                """, day, statement, books.get(0, BigDecimal.class), books.get(1, BigDecimal.class), visible.amount(), note, person());
        return comparisons(day).getFirst();
    }

    List<Map<String, Object>> comparisons(LocalDate day) {
        access.all(RECONCILE);
        var last = day == null ? db.fetchSingle("SELECT max(month_end) FROM law.reconciliation").get(0, LocalDate.class) : day;
        if (last != null) completeTotal(last);
        return db.fetch("""
                SELECT month_end AS "monthEnd", statement::text AS statement, ledger::text AS ledger, liability::text AS liability, matters::text AS matters,
                       (statement - ledger)::text AS "bankDifference", (ledger - matters)::text AS "matterDifference",
                       (liability - matters)::text AS "liabilityDifference", note, checked_at AS "checkedAt"
                FROM law.reconciliation WHERE (?::date IS NULL OR month_end = ?::date) ORDER BY month_end DESC LIMIT 120
                """, day, day).map(Rows::plain);
    }

    private Total completeTotal(LocalDate day) {
        var visible = total(day);
        db.fetch("SELECT set_config('modulyard.law_conflicts', 'on', true)");
        var all = total(day);
        db.fetch("SELECT set_config('modulyard.law_conflicts', '', true)");
        if (visible.count() != all.count()) throw Problem.notAllowed("Ask a person with access to every matter with client money to compare this month.");
        return visible;
    }

    private record Total(long count, BigDecimal amount) {}
    private Total total(LocalDate day) {
        return db.fetchSingle("SELECT count(*), coalesce(sum(amount), 0) FROM law.trust WHERE posted_on <= ?::date", day)
                .map(r -> new Total(r.get(0, Long.class), r.get(1, BigDecimal.class)));
    }
}
