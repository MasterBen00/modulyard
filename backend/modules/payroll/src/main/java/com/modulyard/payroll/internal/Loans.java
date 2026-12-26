package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;

import com.modulyard.hr.Hr;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Money lent to employees, and wages paid in advance. Pay runs take the instalments. */
@Component
class Loans {

    static final String PAY = "payroll.loan.pay";

    /** @param run the pay run that took it, or null when it was paid back in another way */
    record Entry(LocalDate date, UUID run, String runName, BigDecimal amount, BigDecimal balance) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Posting posting;
    private final Slips slips;

    Loans(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Posting posting, Slips slips) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.posting = posting;
        this.slips = slips;
    }

    void check(Draft draft) {
        int decimals = Company.decimals(companies.get().currencyCode());
        for (var field : List.of("amount", "instalment")) {
            var n = draft.number(field);
            if (n != null && (n.signum() <= 0 || n.precision() - n.scale() > 12 || n.stripTrailingZeros().scale() > decimals)) draft.problem(field, "Enter an amount above 0, with at most " + decimals + " decimals.");
        }
        if (draft.get("amount") == null || draft.get("instalment") == null) return;
        if (draft.number("instalment").compareTo(draft.number("amount")) > 0) draft.problem("instalment", "This is more than the whole amount.");
        if (draft.isNew()) {
            if (draft.problems().isEmpty()) draft.set("number", numbers.next("LOAN", companies.get().today()));
            draft.setIfEmpty("state", "DRAFT");
        } else if (!draft.before().is("state", "DRAFT")) for (var field : List.of("employeeId", "kind", "amount")) {
            boolean same = draft.get(field) instanceof BigDecimal n ? n.compareTo(draft.before().number(field)) == 0 : java.util.Objects.equals(draft.get(field), draft.before().get(field));
            if (!same) draft.problem(field, "The money was already paid out, so this stays. You can still change the instalment.");
        }
        if (draft.isNew() || draft.before().is("state", "DRAFT")) draft.set("balance", draft.get("amount"));
    }

    static Optional<String> locked(Rec loan) { return loan.is("state", "CLOSED") ? Optional.of("This is paid back, so it stays as it is.") : Optional.empty(); }

    void archive(Rec loan) { if (loan.is("state", "OPEN")) throw Problem.conflict("Money is still owed. It can be archived once it is paid back."); }

    private Rec lock(UUID id) {
        Actor.current().require(PAY);
        Actor.current().require(Hr.SEE_SALARY);
        if (Actor.current().keyRole() != null) throw Problem.notAllowed("A person has to do this.");
        var loan = Actor.withModuleRights(() -> records.getObject().lock(LOAN, id));
        if (loan.archived()) throw Problem.notFound();
        return loan;
    }

    private void day(LocalDate on) { if (on == null || on.isAfter(companies.get().today())) throw Problem.invalidField("on", "Enter the day, today or before."); }

    /** @param bank where the money came from, or null when the books have it already, for a loan from before Modulyard */
    void payOut(UUID id, LocalDate on, UUID bank, boolean before) {
        var loan = lock(id);
        if (!loan.is("state", "DRAFT")) throw Problem.conflict("This was already paid out.");
        day(on);
        Actor.withModuleRights(() -> {
            var values = new java.util.HashMap<String, Object>(Map.of("state", "OPEN", "paidOutOn", on));
            if (!before) values.put("entryId", posting.loan(loan, on, bank, loan.number("amount"), true));
            records.getObject().set(LOAN, id, values, before ? "already paid out before" : "paid out");
            return null;
        });
    }

    /** Money that comes back outside a pay run, for example when somebody leaves. */
    void payBack(UUID id, LocalDate on, UUID bank, BigDecimal amount) {
        var loan = lock(id);
        if (!loan.is("state", "OPEN")) throw Problem.conflict("Nothing is owed here.");
        day(on);
        if (on.isBefore(loan.date("paidOutOn"))) throw Problem.invalidField("on", "This is before it was paid out.");
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("amount", "Enter an amount above 0.");
        if (amount.compareTo(loan.number("balance")) > 0) throw Problem.invalidField("amount", "Only " + companies.get().money(loan.number("balance")) + " is owed.");
        var left = loan.number("balance").subtract(amount);
        Actor.withModuleRights(() -> {
            var entry = posting.loan(loan, on, bank, amount, false);
            db.execute("INSERT INTO payroll.loan_entry (company_id, loan_id, entry_id, date, amount, balance) VALUES (?::uuid, ?::uuid, ?::uuid, ?::date, ?, ?)", Actor.current().requireCompany(), id, entry, on, amount, left);
            records.getObject().set(LOAN, id, Map.of("balance", left, "state", left.signum() == 0 ? "CLOSED" : "OPEN"), "paid back");
            return null;
        });
    }

    List<Entry> entries(UUID id) {
        Actor.current().require(Hr.SEE_SALARY);
        Actor.current().require(LOAN + ".view");
        var loan = records.getObject().get(LOAN, id);
        slips.log(List.of(loan.link("employeeId")), "Loan " + loan.text("number"));
        return db.resultQuery("SELECT e.date, e.run_id, r.name, e.amount, e.balance FROM payroll.loan_entry e LEFT JOIN payroll.run r ON r.id = e.run_id WHERE e.loan_id = ?::uuid ORDER BY e.id", id)
                .fetch(r -> new Entry(r.get(0, LocalDate.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class)));
    }
}
