package com.modulyard.accounting.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.platform.Problem;
import com.modulyard.platform.StaffCosts;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What people paid for the company: a cost when it is approved, a debt to them until they have it back. */
@Component
class StaffCostBooks implements StaffCosts {

    private final DSLContext db;
    private final Ledger ledger;

    StaffCostBooks(DSLContext db, Ledger ledger) {
        this.db = db;
        this.ledger = ledger;
    }

    @Override public String accountType() { return Accounting.ACCOUNT; }

    @Override
    public boolean ready() {
        return db.fetchOne("SELECT 1 FROM accounting.settings s JOIN platform.company c ON c.id = s.company_id WHERE NOT 'accounting' = ANY(c.modules_off) LIMIT 1") != null;
    }

    @Override
    public String problem(UUID account) {
        var kind = db.fetchOne("SELECT kind FROM accounting.account WHERE id = ?::uuid AND archived_at IS NULL", account);
        return kind != null && List.of("EXPENSE", "COST_OF_SALES").contains(kind.get(0, String.class)) ? null : "Choose an account for costs.";
    }

    private UUID owedTo() { return ledger.accountOrAdd(Accounting.STAFF_OWED, "2305", "Expenses to pay back to employees", "CURRENT_LIABILITY"); }

    @Override
    public void owe(String type, UUID id, String number, LocalDate on, List<Cost> costs) {
        var lines = new ArrayList<Ledger.Line>();
        var total = BigDecimal.ZERO;
        for (var cost : costs) {
            var account = cost.account() != null ? cost.account() : ledger.accountOrAdd("STAFF_EXPENSES", "6050", "Expenses paid back to employees", "EXPENSE");
            lines.add(Ledger.Line.of(account, cost.amount()).about(cost.what(), cost.label() != null ? cost.label() : named(cost.group())));
            total = total.add(cost.amount());
        }
        lines.add(Ledger.Line.of(owedTo(), total.negate()).about(number, null));
        ledger.post(new Ledger.Posting(on, "PURCHASES", "Expenses " + number, new Ledger.Source(type, id, number), lines, List.of()));
    }

    private UUID named(String group) {
        if (group == null) return null;
        var row = db.fetchOne("SELECT id FROM accounting.cost_centre WHERE archived_at IS NULL AND lower(btrim(name)) = lower(btrim(?)) ORDER BY id LIMIT 1", group);
        return row == null ? null : row.get(0, UUID.class);
    }

    @Override
    public BigDecimal owed(String type, UUID id) {
        return ledger.find(Accounting.STAFF_OWED).map(account -> ledger.sourceBalance(type, id, account, "CASH").total().negate()).orElse(BigDecimal.ZERO);
    }

    @Override
    public void paid(String type, UUID id, String number, LocalDate on, UUID from, boolean cash) {
        var bank = from != null ? from : (cash ? ledger.find("CASH") : Optional.<UUID>empty()).or(() -> ledger.find("BANK")).orElseThrow(() -> Problem.invalidField("bankId", "Choose a cash or bank account."));
        if (db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND archived_at IS NULL LIMIT 1", bank) == null) throw Problem.invalidField("bankId", "Choose a cash or bank account.");
        var amount = owed(type, id);
        if (amount.signum() <= 0) return;
        ledger.post(new Ledger.Posting(on, "CASH", "Paid back: " + number, new Ledger.Source(type, id, number), List.of(Ledger.Line.of(owedTo(), amount), Ledger.Line.of(bank, amount.negate())), List.of()));
    }
}
