package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.hr.Hr;
import com.modulyard.payroll.internal.Slips.Stored;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** All need HR's permission to see salaries. Those that name people write down whose pay was seen. */
@Configuration
class PayrollReports {

    private static final Field FROM = Field.of("from", "Pay periods that end from", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);

    private final DSLContext db;
    private final Slips slips;

    PayrollReports(DSLContext db, Slips slips) {
        this.db = db;
        this.slips = slips;
    }

    private List<Stored> seen(LocalDate from, LocalDate to, String report) {
        var all = slips.approved(from, to);
        slips.logApart(all.stream().map(Stored::employee).toList(), "Report: " + report);
        return all;
    }

    private static BigDecimal sum(List<Stored> all, java.util.function.Function<Slip.Sums, BigDecimal> which) { return all.stream().map(s -> which.apply(s.slip().sums())).reduce(BigDecimal.ZERO, BigDecimal::add); }
    private static String link(String type, Object id) { return "/r/" + type + "/" + id; }

    @Bean
    Report payrollRegister() {
        return new Report("payroll.register", "Payroll register", "Every approved payslip with its totals. Each person here can see that you looked.", Hr.SEE_SALARY, List.of(FROM, TO), a -> {
            var all = seen(a.date("from"), a.date("to"), "Payroll register");
            var sheet = sheet(text("Payslip"), text("Employee"), text("Department"), date("Last day"), money("Earnings"), money("Expenses paid back"), money("Income tax"), money("Loans"), money("Other deductions"), money("Net pay"), money("Employer costs"));
            var loans = BigDecimal.ZERO;
            for (var s : all) {
                var sums = s.slip().sums();
                var loan = Slip.sum(s.slip().lines(), l -> l.section().equals(Slip.LOAN));
                loans = loans.add(loan);
                sheet.row(0, link(PAYSLIP, s.id()), s.number(), s.slip().person().name(), s.slip().person().department(), s.to(), sums.earnings(), sums.paidBack(), sums.tax(), loan, sums.deductions().subtract(sums.tax()).subtract(loan), sums.net(), sums.employer());
            }
            return sheet.total("Total", null, null, null, sum(all, Slip.Sums::earnings), sum(all, Slip.Sums::paidBack), sum(all, Slip.Sums::tax), loans, sum(all, Slip.Sums::deductions).subtract(sum(all, Slip.Sums::tax)).subtract(loans), sum(all, Slip.Sums::net), sum(all, Slip.Sums::employer)).done();
        });
    }

    @Bean
    Report payrollDepartments() {
        return new Report("payroll.departments", "Wage cost by department", "What approved pay cost the company, without expenses paid back. The department is the one on the payslip.", Hr.SEE_SALARY, List.of(FROM, TO), a -> {
            var all = seen(a.date("from"), a.date("to"), "Wage cost by department");
            var sheet = sheet(text("Department"), number("People"), money("Overtime"), money("Employer costs"), money("Wage cost"));
            var groups = new TreeMap<String, List<Stored>>(all.stream().collect(java.util.stream.Collectors.groupingBy(s -> s.slip().person().department() == null ? "No department" : s.slip().person().department())));
            groups.forEach((name, list) -> sheet.row(0, null, name, list.stream().map(Stored::employee).distinct().count(), sum(list, Slip.Sums::overtime), sum(list, Slip.Sums::employer), sum(list, Slip.Sums::cost)));
            return sheet.total("Total", all.stream().map(Stored::employee).distinct().count(), sum(all, Slip.Sums::overtime), sum(all, Slip.Sums::employer), sum(all, Slip.Sums::cost)).done();
        });
    }

    @Bean
    Report payrollTax() {
        return new Report("payroll.tax", "Income tax withheld", "Tax taken from approved pay, for the tax office. Below zero was given back.", Hr.SEE_SALARY, List.of(FROM, TO), a -> {
            var all = seen(a.date("from"), a.date("to"), "Income tax withheld");
            var sheet = sheet(text("Employee"), text("Staff number"), money("Taxable pay"), money("Tax withheld"));
            var people = new java.util.LinkedHashMap<UUID, List<Stored>>();
            all.stream().sorted(java.util.Comparator.comparing(s -> s.slip().person().name())).forEach(s -> people.computeIfAbsent(s.employee(), e -> new java.util.ArrayList<>()).add(s));
            people.forEach((id, list) -> sheet.row(0, link(Hr.EMPLOYEE, id), list.getLast().slip().person().name(), list.getLast().slip().person().code(), sum(list, Slip.Sums::taxable), sum(list, Slip.Sums::tax)));
            return sheet.total("Total", null, sum(all, Slip.Sums::taxable), sum(all, Slip.Sums::tax)).done();
        });
    }

    @Bean
    Report payrollLoans() {
        return new Report("payroll.loans", "Loans and advances", "What employees still owe today.", Hr.SEE_SALARY, List.of(), a -> {
            var sheet = sheet(text("Number"), text("Employee"), date("Paid out on"), money("Amount"), money("Paid back"), money("Still owed"), money("Each pay run"));
            BigDecimal amount = BigDecimal.ZERO, owed = BigDecimal.ZERO;
            var rows = db.fetch("SELECT l.id, l.number, e.name, l.paid_out_on, l.amount, l.balance, l.instalment, l.employee_id FROM payroll.loan l JOIN hr.employee e ON e.id = l.employee_id WHERE l.state = 'OPEN' ORDER BY l.number");
            slips.logApart(rows.getValues(7, UUID.class), "Report: Loans and advances");
            for (var r : rows) {
                var paid = r.get(4, BigDecimal.class).subtract(r.get(5, BigDecimal.class));
                sheet.row(0, link(LOAN, r.get(0)), r.get(1), r.get(2), r.get(3, LocalDate.class), r.get(4), paid, r.get(5), r.get(6));
                amount = amount.add(r.get(4, BigDecimal.class));
                owed = owed.add(r.get(5, BigDecimal.class));
            }
            return sheet.total("Total", null, null, amount, amount.subtract(owed), owed, null).done();
        });
    }

    @Bean
    Report payrollComparison() {
        return new Report("payroll.comparison", "Two pay runs side by side", "Leave both empty for the last approved run and the one before it.", Hr.SEE_SALARY, List.of(Field.link("first", "Earlier run", RUN), Field.link("second", "Later run", RUN)), a -> {
            var last = db.fetch("SELECT id, name FROM payroll.run WHERE pays <> 'EXTRA' AND state IN ('APPROVED', 'PAID') AND archived_at IS NULL ORDER BY (pays = 'MONTH') DESC, starts_on DESC LIMIT 2");
            var second = a.link("second") != null ? a.link("second") : last.isEmpty() ? null : last.get(0).get(0, UUID.class);
            var first = a.link("first") != null ? a.link("first") : last.size() < 2 ? null : last.get(1).get(0, UUID.class);
            var later = second == null ? List.<Stored>of() : slips.of(second);
            var earlier = first == null ? List.<Stored>of() : slips.of(first);
            slips.logApart(java.util.stream.Stream.concat(earlier.stream(), later.stream()).map(Stored::employee).toList(), "Report: Two pay runs side by side");
            var sheet = sheet(text("Line"), money(name(first, "Earlier run")), money(name(second, "Later run")), money("Difference"), number("Percent"));
            for (var line : PayrollController.compare(later, earlier)) sheet.row(0, null, line.title(), line.before(), line.amount(), line.amount().subtract(line.before()), percent(line.before(), line.amount()));
            BigDecimal before = sum(earlier, Slip.Sums::net), now = sum(later, Slip.Sums::net);
            sheet.total("Net pay", before, now, now.subtract(before), percent(before, now)).heading("Net pay by person");
            var people = new TreeMap<String, BigDecimal[]>();
            for (int side = 0; side < 2; side++) for (var s : side == 0 ? earlier : later) people.computeIfAbsent(s.slip().person().name() + ", " + s.slip().person().code(), k -> new BigDecimal[2])[side] = s.slip().sums().net();
            people.forEach((name, n) -> sheet.row(1, null, name, n[0], n[1], zero(n[1]).subtract(zero(n[0])), percent(zero(n[0]), zero(n[1]))));
            return sheet.done();
        });
    }

    private static BigDecimal zero(BigDecimal n) { return n == null ? BigDecimal.ZERO : n; }
    private static BigDecimal percent(BigDecimal before, BigDecimal now) { return before.signum() == 0 ? null : now.subtract(before).multiply(BigDecimal.valueOf(100)).divide(before.abs(), 1, RoundingMode.HALF_UP); }
    private String name(UUID run, String otherwise) { return run == null ? otherwise : db.fetchSingle("SELECT name FROM payroll.run WHERE id = ?::uuid", run).get(0, String.class); }
}
