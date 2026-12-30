package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;
import static com.modulyard.law.internal.Access.*;
import static com.modulyard.law.internal.LawTypes.BILL;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class Bills {
    record DraftBill(UUID key, BigDecimal fee, BigDecimal adjustment, String reason) {}
    static final String OPEN = """
            SELECT b.id, i.number, i.due_on AS "dueOn", i.balance::text AS amount FROM law.bill b
            JOIN accounting.invoice i ON i.id = b.invoice_id
            WHERE b.matter_id = ?::uuid AND i.state = 'OPEN' AND i.balance > 0 AND i.archived_at IS NULL ORDER BY i.due_on, i.id
            """;

    private final DSLContext db;
    private final Access access;
    private final Company.Current companies;
    private final Settings settings;
    private final ObjectProvider<Records> records;
    private final Ledger ledger;
    private final History history;

    Bills(DSLContext db, Access access, Company.Current companies, Settings settings, ObjectProvider<Records> records, Ledger ledger, History history) {
        this.db = db; this.access = access; this.companies = companies; this.settings = settings; this.records = records; this.ledger = ledger; this.history = history;
    }

    UUID draft(UUID id, DraftBill form) {
        var m = access.matter(id, BILL, true);
        var key = Work.key(form.key());
        if (db.fetchOne("SELECT 1 FROM law.bill WHERE id = ?::uuid AND matter_id = ?::uuid LIMIT 1", key, id) != null) return key;
        if (List.of("ASKED", "DECLINED").contains(m.get("state", String.class))) throw Problem.conflict("Open the matter before billing.");
        if (db.fetchOne("SELECT 1 FROM law.bill WHERE matter_id = ?::uuid AND state = 'DRAFT' LIMIT 1", id) != null) throw Problem.conflict("Finish or cancel the current draft first.");
        var sums = db.fetchSingle("""
                SELECT coalesce(sum(amount) FILTER (WHERE kind = 'TIME'), 0),
                       coalesce(sum(amount) FILTER (WHERE kind = 'EXPENSE'), 0)
                FROM law.work WHERE matter_id = ?::uuid AND bill_id IS NULL
                """, id);
        var fees = sums.get(0, BigDecimal.class);
        var expenses = sums.get(1, BigDecimal.class);
        var billed = db.fetchSingle("SELECT count(*) AS count, coalesce(sum(fees + adjustment), 0) AS fees FROM law.bill WHERE matter_id = ?::uuid AND state = 'ISSUED'", id);
        var adjustment = form.adjustment() == null ? BigDecimal.ZERO : settings.money("adjustment", form.adjustment().abs(), true).multiply(BigDecimal.valueOf(form.adjustment().signum()));
        var reason = text("reason", form.reason(), 2000, adjustment.signum() != 0 || "TEXT".equals(m.get("arrangement", String.class)));
        var arrangement = m.get("arrangement", String.class);
        var agreed = m.get("fee", BigDecimal.class);
        switch (arrangement) {
            case "FIXED" -> fees = billed.get("count", Long.class) == 0 ? settings.round(agreed) : BigDecimal.ZERO;
            case "CAPPED" -> fees = fees.min(settings.round(agreed).subtract(billed.get("fees", BigDecimal.class)).max(BigDecimal.ZERO));
            case "TEXT" -> fees = settings.money("fee", form.fee(), true);
            default -> { }
        }
        if (arrangement.equals("CAPPED") && fees.add(adjustment).add(billed.get("fees", BigDecimal.class)).compareTo(settings.round(agreed)) > 0)
            throw Problem.invalidField("adjustment", "The fees would go above the cap.");
        if (fees.add(adjustment).signum() < 0) throw Problem.invalidField("adjustment", "Fees cannot go below zero.");
        if (fees.add(expenses).add(adjustment).signum() <= 0) throw Problem.conflict("There is nothing to bill.");
        if (db.execute("""
                INSERT INTO law.bill (id, company_id, matter_id, date, fees, expenses, adjustment, reason)
                VALUES (?::uuid, platform.current_company(), ?::uuid, ?::date, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, key, id, companies.get().today(), fees, expenses, adjustment, reason) != 1) throw Problem.conflict("This bill key has already been used.");
        db.execute("UPDATE law.work SET bill_id = ?::uuid WHERE matter_id = ?::uuid AND bill_id IS NULL", key, id);
        history.add(MATTER, id, "bill drafted");
        return key;
    }

    UUID issue(UUID matter, UUID id) {
        var m = access.matter(matter, BILL, true);
        var bill = get(matter, id);
        var issued = bill.get("invoice_id", UUID.class);
        if (issued != null) return issued;
        if (!"DRAFT".equals(bill.get("state", String.class))) throw Problem.conflict("This bill was cancelled.");
        var lines = new ArrayList<Map<String, Object>>();
        var sales = ledger.account("SALES");
        var fees = bill.get("fees", BigDecimal.class);
        if ("HOURLY".equals(m.get("arrangement", String.class)) && !m.get("confidential", Boolean.class)) {
            db.fetch("SELECT charged_minutes, amount FROM law.work WHERE bill_id = ?::uuid AND kind = 'TIME' AND amount > 0 ORDER BY date, id", id)
                    .forEach(r -> lines.add(line("Legal work, " + r.get(0) + " min", r.get(1, BigDecimal.class), sales)));
        } else if (fees.signum() > 0) lines.add(line("Legal fees", fees, sales));
        if (m.get("confidential", Boolean.class)) {
            var expenses = bill.get("expenses", BigDecimal.class);
            if (expenses.signum() > 0) lines.add(line("Expenses", expenses, sales));
        } else {
            db.fetch("SELECT amount FROM law.work WHERE bill_id = ?::uuid AND kind = 'EXPENSE' ORDER BY date, id", id)
                    .forEach(r -> lines.add(line("Expense", r.get(0, BigDecimal.class), sales)));
        }
        var adjustment = bill.get("adjustment", BigDecimal.class);
        if (adjustment.signum() != 0) lines.add(line("Fee adjustment", adjustment, sales));
        var invoice = Actor.withModuleRights(() -> {
            var invoiceId = records.getObject().make(Accounting.INVOICE, values("contactId", m.get("client_id"), "date", companies.get().today(), "taxIncluded", true, "lines", lines));
            var draft = records.getObject().get(Accounting.INVOICE, invoiceId);
            if (draft.text("currency") != null && !draft.text("currency").equals(companies.get().currencyCode())) throw Problem.invalid("Use a client billed in the office currency.");
            records.getObject().act(Accounting.INVOICE, invoiceId, "post");
            return invoiceId;
        });
        db.execute("UPDATE law.bill SET state = 'ISSUED', invoice_id = ?::uuid WHERE id = ?::uuid", invoice, id);
        history.add(MATTER, matter, "bill issued");
        return invoice;
    }

    private static Map<String, Object> line(String name, BigDecimal amount, UUID account) {
        return Map.of("description", name, "quantity", BigDecimal.ONE, "price", amount, "accountId", account);
    }

    void cancel(UUID matter, UUID id) {
        access.matter(matter, BILL, true);
        if (!"DRAFT".equals(get(matter, id).get("state", String.class))) throw Problem.conflict("Only a draft can be cancelled here.");
        db.execute("UPDATE law.work SET bill_id = NULL WHERE matter_id = ?::uuid AND bill_id = ?::uuid", matter, id);
        db.execute("UPDATE law.bill SET state = 'CANCELLED' WHERE id = ?::uuid", id);
        history.add(MATTER, matter, "bill draft cancelled");
    }

    private Record get(UUID matter, UUID bill) {
        return db.fetchOptional("SELECT * FROM law.bill WHERE matter_id = ?::uuid AND id = ?::uuid FOR UPDATE", matter, bill).orElseThrow(Problem::notFound);
    }

    List<Map<String, Object>> list(UUID matter) {
        return db.fetch("""
                SELECT b.id, b.date, b.state, b.fees::text AS fees, b.expenses::text AS expenses, b.adjustment::text AS adjustment, b.reason, b.invoice_id AS "invoiceId",
                       i.number, i.balance::text AS balance, (b.fees + b.expenses + b.adjustment)::text AS total
                FROM law.bill b LEFT JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.matter_id = ?::uuid ORDER BY b.date DESC, b.id LIMIT 200
                """, matter).map(Rows::plain);
    }
}
