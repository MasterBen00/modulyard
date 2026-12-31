package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Last month paid and this month as a trial, for the invented people of HR. */
@Component
class SamplePayroll implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Start start;
    private final Settings settings;
    private final Runs runs;
    private final Loans loans;
    private final Posting posting;

    SamplePayroll(Records records, DSLContext db, Company.Current companies, Start start, Settings settings, Runs runs, Loans loans, Posting posting) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.start = start;
        this.settings = settings;
        this.runs = runs;
        this.loans = loans;
        this.posting = posting;
    }

    @Override public int order() { return 96; }

    private UUID make(String type, Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return records.create(type, values);
    }

    private UUID person(String name) { return db.fetchSingle("SELECT id FROM hr.employee WHERE name = ? ORDER BY id LIMIT 1", name).get(0, UUID.class); }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM payroll.structure LIMIT 1") != null || db.fetchOne("SELECT 1 FROM hr.employee LIMIT 1") == null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        boolean harbour = company.startsWith("Harbour");
        var today = companies.get().today();
        var month = today.withDayOfMonth(1);
        var last = month.minusMonths(1);
        var since = LocalDate.of(2026, 4, 10);
        var from = harbour && last.isBefore(since) ? since : last;
        start.start(new Start.Wish(from, new BigDecimal(60), new BigDecimal(50), BigDecimal.TEN));
        var s = settings.get();
        // The samples have attendance for three weeks only.
        settings.set(new Settings.View(s.unusualPercent(), today.minusDays(21), s.dailyPays(), s.hourlyPays(), s.loanPercent(), s.loanLeaves(), s.lookBack(), s.withClaims(), s.payDays(), s.smallestGroup(), s.wageAccountId(), s.festivalMost(), s.piecesFrom()));

        var loan = make(LOAN, "employeeId", person(harbour ? "Rafiq Islam" : "Tom Ellis"), "kind", "LOAN", "amount", new BigDecimal(harbour ? 30_000 : 900), "instalment", new BigDecimal(harbour ? 5_000 : 150), "startsOn", last);
        loans.payOut(loan, last.plusDays(4), posting.usualBank(), false);
        if (harbour) {
            var women = db.fetchSingle("SELECT id FROM payroll.tax_group WHERE name LIKE 'Women%'").get(0, UUID.class);
            for (var name : List.of("Nadia Rahman", "Sumi Akter", "Tania Sultana")) make(TAX_PROFILE, "employeeId", person(name), "startsOn", from, "groupId", women);
        }
        run(last, today);
        var bonus = db.fetchSingle("SELECT id FROM payroll.input_kind WHERE name = 'Bonus'").get(0, UUID.class);
        make(INPUT, "employeeId", person(harbour ? "Kamal Hossain" : "Priya Shah"), "kindId", bonus, "date", today, "amount", new BigDecimal(harbour ? 10_000 : 400), "note", "For the new customer");
        runs.workOut(make(RUN, "pays", "MONTH", "startsOn", month));
    }

    private void run(LocalDate month, LocalDate today) {
        var run = make(RUN, "pays", "MONTH", "startsOn", month);
        runs.workOut(run);
        runs.submit(run, true);
        runs.approve(run);
        var paid = month.plusMonths(1).plusDays(2);
        runs.pay(run, paid.isAfter(today) ? today : paid, posting.usualBank(), "Sample payment");
    }
}
