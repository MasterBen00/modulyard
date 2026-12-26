package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static java.math.BigDecimal.ZERO;

import com.modulyard.accounting.Accounting;
import com.modulyard.hr.Hr;
import com.modulyard.payroll.internal.Slips.Stored;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Provident funds: employees and the company both save, and it is paid out when somebody leaves. */
@Configuration
class Funds {

    /** What one person has in a fund. */
    private record Share(BigDecimal own, BigDecimal company, BigDecimal profit, BigDecimal out, BigDecimal ownLeft, BigDecimal companyLeft) {
        static final Share NONE = new Share(ZERO, ZERO, ZERO, ZERO, ZERO, ZERO);
        Share in(BigDecimal o, BigDecimal c) { return new Share(own.add(o), company.add(c), profit, out, ownLeft.add(o), companyLeft.add(c)); }
        Share move(String kind, BigDecimal o, BigDecimal c) {
            return switch (kind) {
                case "BEFORE" -> in(o, c);
                case "PROFIT" -> new Share(own, company, profit.add(o).add(c), out, ownLeft.add(o), companyLeft.add(c));
                default -> new Share(own, company, profit, out.add(o).add(c), ownLeft.subtract(o), companyLeft.subtract(c));
            };
        }
    }

    private final DSLContext db;
    private final Slips slips;
    private final Posting posting;
    private final Company.Current companies;

    Funds(DSLContext db, Slips slips, Posting posting, Company.Current companies) {
        this.db = db;
        this.slips = slips;
        this.posting = posting;
        this.companies = companies;
    }

    private static final Field FUND_LINK = Field.link("fundId", "Fund", FUND);

    @Bean
    RecordType payrollFund() {
        return RecordType.forSetUp(FUND, "Provident fund", "Provident funds", "payroll.fund", "name", Field.text("name", "Name").asRequired().searchable(),
                Field.text("ownCode", "Payslip line of the employee's part (its name in formulas)").asRequired(), Field.text("companyCode", "Payslip line of the company's part"),
                Field.link("accountId", "Account that holds the fund", Accounting.ACCOUNT).asRequired(), Field.of("leastYears", "The company's part is theirs after this many years", Kind.DECIMAL), Field.of("note", "Rules of the fund", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> {
                    d.setIfEmpty("leastYears", ZERO);
                    if (d.number("leastYears").signum() < 0 || d.number("leastYears").compareTo(BigDecimal.valueOf(60)) > 0) d.problem("leastYears", "Use between 0 and 60.");
                    if (d.get("accountId") != null && !List.of("CURRENT_LIABILITY", "LONG_LIABILITY").contains(posting.account(d.link("accountId")).text("kind"))) d.problem("accountId", "Choose an account for what the company owes.");
                    line(d, "ownCode", "DEDUCTION", "a deduction");
                    line(d, "companyCode", "EMPLOYER", "an employer cost");
                });
    }

    /** The line has to pay into the fund's own account, or the books and the fund would differ. */
    private void line(Draft d, String field, String kind, String what) {
        if (d.get(field) == null || d.get("accountId") == null) return;
        var lines = db.fetch("SELECT l.account_id FROM payroll.structure_line l JOIN payroll.structure s ON s.id = l.parent_id AND s.archived_at IS NULL WHERE l.code = ? AND l.kind = ?", d.text(field), kind).getValues(0, UUID.class);
        if (lines.isEmpty()) d.problem(field, "No pay structure has " + what + " with this name yet. Add the line there first.");
        else if (lines.stream().anyMatch(a -> !d.link("accountId").equals(a))) d.problem(field, "In the pay structure this line has another account. Choose the fund's account there.");
    }

    @Bean
    RecordType payrollFundMove(ObjectProvider<Records> records) {
        return new RecordType(FUND_MOVE, "Fund entry", "Provident fund entries", "payroll.fund_move", "name", Field.text("name", "Title").asReadOnly().hiddenInList(), FUND_LINK.asRequired(), Field.link("employeeId", "Employee", Hr.EMPLOYEE).asRequired(),
                Field.choice("kind", "What", "BEFORE", "Saved before Modulyard", "PROFIT", "Profit or interest", "PAID", "Paid out", "KEPT", "Goes back to the company").startingWith("PAID").asRequired(), Field.choice("state", "State", "DRAFT", "Draft", "BOOKED", "Booked").asReadOnly(),
                Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("own", "Of the employee's part", Kind.MONEY).sensitive(Hr.SEE_SALARY), Field.of("companyPart", "Of the company's part", Kind.MONEY).sensitive(Hr.SEE_SALARY),
                Field.link("bankId", "Paid from", Accounting.ACCOUNT).choosingFrom("kind=BANK").hiddenInList(), Field.link("entryId", "Journal entry", Accounting.ENTRY).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-date")
                .beforeSave(d -> {
                    d.setIfEmpty("state", "DRAFT");
                    int decimals = Company.decimals(companies.get().currencyCode());
                    for (var part : List.of("own", "companyPart")) {
                        d.setIfEmpty(part, ZERO);
                        if (d.number(part).signum() < 0 || d.number(part).stripTrailingZeros().scale() > decimals) d.problem(part, "Enter an amount of 0 or more, with at most " + decimals + " decimals.");
                    }
                    if (d.number("own").signum() == 0 && d.number("companyPart").signum() == 0) d.problem("own", "Enter an amount.");
                    if ("KEPT".equals(d.get("kind")) && d.number("own").signum() != 0) d.problem("own", "The employee's own part is always theirs.");
                    if ("PAID".equals(d.get("kind")) && d.get("bankId") == null) d.problem("bankId", "Choose where the money comes from.");
                    if (d.get("employeeId") != null) d.set("name", db.fetchSingle("SELECT name FROM hr.employee WHERE id = ?::uuid", d.get("employeeId")).get(0, String.class));
                })
                .lockedWhen(r -> r.is("state", "BOOKED") ? Optional.of("This is booked, so it stays as it is.") : Optional.empty())
                .beforeArchive(r -> { if (r.is("state", "BOOKED")) throw Problem.conflict("This is booked, so it stays."); })
                .action(new Action("book", "Book it", Loans.PAY, true, r -> r.is("state", "DRAFT"), r -> book(r, records.getObject())));
    }

    private void book(Rec move, Records records) {
        Actor.current().require(Hr.SEE_SALARY);
        var fund = Actor.withModuleRights(() -> records.lock(FUND, move.link("fundId")));
        BigDecimal own = move.number("own"), company = move.number("companyPart");
        var kind = move.text("kind");
        if (List.of("PAID", "KEPT").contains(kind)) {
            var person = move.link("employeeId");
            slips.log(List.of(person), "Provident fund");
            var share = shares(fund, slips.ofPerson(person), person).getOrDefault(person, Share.NONE);
            if (own.compareTo(share.ownLeft()) > 0) throw Problem.invalidField("own", "Their own part is " + companies.get().money(share.ownLeft()) + ".");
            if (company.compareTo(share.companyLeft()) > 0) throw Problem.invalidField("companyPart", "The company's part is " + companies.get().money(share.companyLeft()) + ".");
            var joined = db.fetchSingle("SELECT joined_on FROM hr.employee WHERE id = ?::uuid", person).get(0, LocalDate.class);
            var theirs = joined == null ? null : joined.plusMonths(fund.number("leastYears").multiply(BigDecimal.valueOf(12)).setScale(0, RoundingMode.CEILING).longValue());
            if (kind.equals("PAID") && company.signum() > 0 && theirs != null && move.date("date").isBefore(theirs)) throw Problem.invalidField("companyPart", "The company's part is theirs only from " + companies.get().date(theirs) + ".");
        }
        var values = new HashMap<String, Object>(Map.of("state", "BOOKED"));
        // What was there before is in the opening balances.
        if (!kind.equals("BEFORE")) values.put("entryId", posting.fund(move, fund.link("accountId"), own.add(company)));
        Actor.withModuleRights(() -> { records.set(FUND_MOVE, move.id(), values, "booked"); return null; });
    }

    /** @param one only this person, or null for all */
    private Map<UUID, Share> shares(Rec fund, List<Stored> paid, UUID one) {
        var shares = new HashMap<UUID, Share>();
        for (var s : paid) {
            var own = Slip.sum(s.slip().lines(), l -> l.kind().equals(Slip.DEDUCTION) && fund.text("ownCode").equals(l.code()));
            var company = Slip.sum(s.slip().lines(), l -> l.kind().equals(Slip.EMPLOYER) && l.code() != null && l.code().equals(fund.text("companyCode")));
            if (own.signum() != 0 || company.signum() != 0) shares.merge(s.employee(), Share.NONE.in(own, company), (a, b) -> a.in(own, company));
        }
        for (var m : db.fetch("SELECT employee_id, kind, own, company_part FROM payroll.fund_move WHERE fund_id = ?::uuid AND state = 'BOOKED' AND (?::uuid IS NULL OR employee_id = ?::uuid)", fund.id(), one, one))
            shares.put(m.get(0, UUID.class), shares.getOrDefault(m.get(0, UUID.class), Share.NONE).move(m.get(1, String.class), m.get(2, BigDecimal.class), m.get(3, BigDecimal.class)));
        return shares;
    }

    @Bean
    Report payrollFunds(ObjectProvider<Records> records) {
        return new Report("payroll.funds", "Provident fund", "What each person has in the fund now: from approved payslips, profit and what was paid out. Each person here can see that you looked.", Hr.SEE_SALARY, List.of(FUND_LINK), a -> {
            var id = a.link("fundId") != null ? a.link("fundId") : db.fetchOptional("SELECT id FROM payroll.fund WHERE archived_at IS NULL ORDER BY id LIMIT 1").map(r -> r.get(0, UUID.class)).orElse(null);
            var sheet = sheet(text("Employee"), money("Own savings"), money("From the company"), money("Profit"), money("Paid out or returned"), money("Own part now"), money("Company's part now"), money("All"));
            if (id == null) return sheet.note("There is no fund yet. Add one under Provident funds.").done();
            var fund = Actor.withModuleRights(() -> records.getObject().get(FUND, id));
            var shares = shares(fund, slips.approved(LocalDate.of(1900, 1, 1), LocalDate.of(2999, 12, 31)), null);
            slips.logApart(shares.keySet(), "Report: Provident fund");
            var names = db.fetch("SELECT id, name || ', ' || code FROM hr.employee WHERE id = ANY(?::uuid[])", (Object) shares.keySet().toArray(UUID[]::new));
            var sorted = new TreeMap<String, UUID>();
            for (var n : names) sorted.put(n.get(1, String.class), n.get(0, UUID.class));
            var all = new BigDecimal[] {ZERO, ZERO, ZERO, ZERO, ZERO, ZERO, ZERO};
            sorted.forEach((name, person) -> {
                var s = shares.get(person);
                var row = new BigDecimal[] {s.own(), s.company(), s.profit(), s.out(), s.ownLeft(), s.companyLeft(), s.ownLeft().add(s.companyLeft())};
                for (int i = 0; i < row.length; i++) all[i] = all[i].add(row[i]);
                sheet.row(0, "/r/" + Hr.EMPLOYEE + "/" + person, name, row[0], row[1], row[2], row[3], row[4], row[5], row[6]);
            });
            return sheet.total("Total", all[0], all[1], all[2], all[3], all[4], all[5], all[6]).note(fund.text("name")).done();
        });
    }
}
