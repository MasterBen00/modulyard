package com.modulyard.payroll.internal;

import static com.modulyard.payroll.internal.Slip.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.payroll.Payroll;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Writes pay in the books: only totals, and never a name. */
@Component
class Posting {

    private final Ledger ledger;
    private final ObjectProvider<Records> records;
    private final Settings settings;

    Posting(Ledger ledger, ObjectProvider<Records> records, Settings settings) {
        this.ledger = ledger;
        this.records = records;
        this.settings = settings;
    }

    private record Key(UUID account, UUID centre) {}

    /** Wage costs against what is now owed to employees, the tax office and others. */
    UUID approved(Rec run, List<Slips.Stored> slips) {
        var smallest = settings.get().smallestGroup();
        var centres = centres(slips, smallest);
        var amounts = new LinkedHashMap<Key, BigDecimal>();
        java.util.function.BiConsumer<Key, BigDecimal> add = (key, amount) -> amounts.merge(key, amount, BigDecimal::add);
        var wages = wages();
        for (var stored : slips) {
            var centre = stored.department() == null ? null : centres.get(stored.department());
            // What was written down as owed when the claim was approved is only paid here. Older claims become a cost now.
            var owed = stored.slip().claims().stream().map(c -> owedClaim(c.id())).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (owed.signum() > 0) {
                add.accept(new Key(ledger.account(Accounting.STAFF_OWED), null), owed);
                add.accept(new Key(expenses(), centre), owed.negate());
            }
            for (var line : stored.slip().lines()) switch (line.kind()) {
                case EARNING -> add.accept(line.section().equals(CLAIM) ? new Key(expenses(), centre) : new Key(line.account() == null ? wages : line.account(), centre), line.amount());
                case DEDUCTION -> {
                    if (Slip.lowersCost(line)) add.accept(new Key(wages, centre), line.amount().negate());
                    else add.accept(new Key(line.section().equals(TAX) ? tax() : line.section().equals(LOAN) ? loans() : line.account(), null), line.amount().negate());
                }
                case EMPLOYER -> {
                    add.accept(new Key(ledger.accountOrAdd("EMPLOYER_COSTS", "6010", "Employer costs of wages", "EXPENSE"), centre), line.amount());
                    add.accept(new Key(line.account() == null ? ledger.accountOrAdd("EMPLOYER_OWED", "2330", "Employer costs to pay", "CURRENT_LIABILITY") : line.account(), null), line.amount().negate());
                }
                default -> {}
            }
            add.accept(new Key(payable(), null), stored.slip().sums().net().negate());
        }
        var lines = new ArrayList<Ledger.Line>();
        amounts.forEach((key, amount) -> { if (amount.signum() != 0) lines.add(Ledger.Line.of(key.account(), amount).about(run.text("name"), key.centre())); });
        // Costs first, as people write them.
        lines.sort(Comparator.comparing((Ledger.Line l) -> l.amount().signum() < 0));
        return ledger.post(new Ledger.Posting(run.date("bookOn"), "PAYROLL", run.text("name"), source(run), lines, List.of()));
    }

    private BigDecimal owedClaim(UUID claim) {
        return ledger.find(Accounting.STAFF_OWED).map(account -> ledger.sourceBalance("hr.claim", claim, account, "CASH").total().negate()).orElse(BigDecimal.ZERO);
    }

    /** Clears what is owed to employees. */
    UUID paid(Rec run, LocalDate on, UUID bank) {
        return transfer(run, on, bank, run.number("net"), "paid");
    }

    Ledger.SourceBalance payableBalance(UUID run) {
        return ledger.sourceBalance(Payroll.RUN, run, ledger.account("WAGES_OWED"), "CASH");
    }

    UUID transfer(Rec run, LocalDate on, UUID bank, BigDecimal amount, String action) {
        bank(bank, "bankId");
        return ledger.post(new Ledger.Posting(on, "CASH", run.text("name") + ", " + action, source(run),
                List.of(Ledger.Line.of(payable(), amount), Ledger.Line.of(bank, amount.negate())), List.of()));
    }

    /** @param out true when the company hands the money over, false when it comes back */
    UUID loan(Rec loan, LocalDate on, UUID bank, BigDecimal amount, boolean out) {
        bank(bank, "bankId");
        var signed = out ? amount : amount.negate();
        return ledger.post(new Ledger.Posting(on, "CASH", (out ? "Paid out: " : "Paid back: ") + loan.text("number"), new Ledger.Source(Payroll.LOAN, loan.id(), loan.text("number")), List.of(Ledger.Line.of(loans(), signed), Ledger.Line.of(bank, signed.negate())), List.of()));
    }

    /** Money that leaves a provident fund, goes back to the company, or is added as profit. */
    UUID fund(Rec move, UUID fund, BigDecimal amount) {
        var costs = ledger.accountOrAdd("EMPLOYER_COSTS", "6010", "Employer costs of wages", "EXPENSE");
        var kind = move.text("kind");
        if (kind.equals("PAID")) bank(move.link("bankId"), "bankId");
        var other = kind.equals("PAID") ? move.link("bankId") : costs;
        var signed = kind.equals("PROFIT") ? amount.negate() : amount;
        // Who it is for stays in payroll: more people read the books.
        return ledger.post(new Ledger.Posting(move.date("date"), kind.equals("PAID") ? "CASH" : "PAYROLL", "Provident fund", new Ledger.Source(Payroll.FUND_MOVE, move.id(), "Provident fund"),
                List.of(Ledger.Line.of(fund, signed), Ledger.Line.of(other, signed.negate())), List.of()));
    }

    private static Ledger.Source source(Rec run) { return new Ledger.Source(Payroll.RUN, run.id(), run.text("name")); }

    private void bank(UUID account, String field) {
        if (account == null || !account(account).is("kind", "BANK")) throw Problem.invalidField(field, "Choose a cash or bank account.");
    }

    Rec account(UUID id) { return Actor.withModuleRights(() -> records.getObject().get(Accounting.ACCOUNT, id)); }

    /** The usual account, for when people pay: the bank account of the chart. */
    UUID usualBank() { return ledger.find("BANK").orElse(null); }

    /** Accounts of customers and suppliers need a contact on each line, which would be a name. */
    void checkAccount(UUID account, String place, com.modulyard.platform.records.Draft draft) {
        if (account != null && List.of("RECEIVABLE", "PAYABLE", "BANK").contains(account(account).text("kind"))) draft.problem(place, "Choose an account for costs or for what is owed, not one of customers, suppliers or the bank.");
    }

    private UUID wages() {
        var chosen = settings.get().wageAccountId();
        if (chosen != null) return chosen;
        // The ready-made charts have "Salaries" already.
        var there = Actor.withModuleRights(() -> records.getObject().find(Accounting.ACCOUNT, Records.Query.all().where("code", "is", "6000").where("kind", "is", "EXPENSE").where("name", "is", "Salaries"))).rows();
        return there.isEmpty() ? ledger.accountOrAdd("WAGES", "6000", "Salaries", "EXPENSE") : there.getFirst().id();
    }

    /** What the company holds for whoever gives the benefits: the part of the person and its own. */
    UUID benefits() { return Actor.withModuleRights(() -> ledger.accountOrAdd("BENEFITS_OWED", "2340", "Benefits to pay to their providers", "CURRENT_LIABILITY")); }
    private UUID payable() { return ledger.accountOrAdd("WAGES_OWED", "2300", "Wages to pay", "CURRENT_LIABILITY"); }
    private UUID tax() { return ledger.accountOrAdd("WAGE_TAX", "2310", "Income tax withheld from employees", "CURRENT_LIABILITY"); }
    private UUID loans() { return ledger.accountOrAdd("STAFF_LOANS", "1230", "Loans and advances to employees", "CURRENT_ASSET"); }
    private UUID expenses() { return ledger.accountOrAdd("STAFF_EXPENSES", "6050", "Expenses paid back to employees", "EXPENSE"); }

    /**
     * The cost centre with the same name as the department, by department. A group of fewer people than the setting says gets none, and
     * neither does the next smallest when somebody would otherwise be left alone outside the groups: their pay could be read in the books.
     */
    Map<UUID, UUID> centres(List<Slips.Stored> slips, int smallest) {
        var people = new HashMap<UUID, Integer>();
        for (var slip : slips) if (slip.department() != null) people.merge(slip.department(), 1, Integer::sum);
        if (people.isEmpty()) return Map.of();
        var named = new HashMap<String, UUID>();
        for (var centre : Actor.withModuleRights(() -> records.getObject().find(Accounting.COST_CENTRE, new Records.Query(null, List.of(), null, false, 0, 500))).rows()) named.put(centre.text("name").strip().toLowerCase(java.util.Locale.ROOT), centre.id());
        var found = new HashMap<UUID, UUID>();
        for (var department : people.keySet()) {
            var name = Actor.withModuleRights(() -> records.getObject().get("organisation.department", department)).text("name").strip().toLowerCase(java.util.Locale.ROOT);
            if (named.containsKey(name) && people.get(department) >= smallest) found.put(department, named.get(name));
        }
        var bySize = found.keySet().stream().sorted(Comparator.comparing((UUID d) -> people.get(d)).thenComparing(d -> d)).toList();
        int outside = slips.size() - found.keySet().stream().mapToInt(people::get).sum();
        for (var next : bySize) {
            if (outside == 0 || outside >= smallest) break;
            found.remove(next);
            outside += people.get(next);
        }
        return found;
    }
}
