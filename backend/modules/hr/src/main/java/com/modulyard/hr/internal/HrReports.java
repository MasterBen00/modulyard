package com.modulyard.hr.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.hr.Hr;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** No report shows a salary or another private detail. */
@Configuration
class HrReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field ON = Field.of("on", "On", Kind.DATE);
    private static final Field DEPARTMENT = Field.link("department", "Department", "organisation.department");

    private final DSLContext db;
    private final Company.Current companies;
    private final People people;
    private final Days days;
    private final Leave leave;

    HrReports(DSLContext db, Company.Current companies, People people, Days days, Leave leave) {
        this.db = db;
        this.companies = companies;
        this.people = people;
        this.days = days;
        this.leave = leave;
    }

    private static String link(String type, Object id) { return "/r/" + type + "/" + id; }
    private static BigDecimal hours(int minutes) { return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP); }

    @Bean
    Report hrHours() {
        return new Report("hr.hours", "Attendance by person", "Days and hours that were planned and worked, overtime, lateness, leave and days without a reason.", HrTypes.REPORTS, List.of(FROM, TO, DEPARTMENT), a -> {
            var all = people.find("WHERE e.archived_at IS NULL AND e.joined_on <= ?::date AND (e.left_on IS NULL OR e.left_on >= ?::date) AND (?::uuid IS NULL OR e.department_id = ?::uuid) ORDER BY e.name, e.id", a.date("to"), a.date("from"), a.link("department"), a.link("department"));
            var figures = days.of(all, a.date("from"), a.date("to"));
            var sheet = sheet(text("Employee"), number("Days planned"), number("Days worked"), number("Hours to work"), number("Hours worked"), number("Overtime hours"), number("Late minutes"), number("Left early, minutes"), number("Paid leave"), number("Unpaid leave"), number("Absent"), number("Days to correct"));
            int open = 0;
            for (var p : all) {
                var t = Days.add(figures.get(p.id()));
                open += t.incompleteDays();
                sheet.row(0, link(Hr.EMPLOYEE, p.id()), p.name(), t.plannedDays(), t.workedDays(), hours(t.expectedMinutes()), hours(t.workedMinutes()), hours(t.overtimeMinutes()), t.lateMinutes(), t.earlyMinutes(), t.paidLeave(), t.unpaidLeave(), t.absentDays(), t.incompleteDays());
            }
            if (open > 0) sheet.problem("On " + open + (open == 1 ? " day" : " days") + " an arrival or leaving is missing. Those hours are not counted until they are corrected.");
            return sheet.done();
        });
    }

    @Bean
    Report hrBalances() {
        return new Report("hr.balances", "Leave balances", "Earned less used less expired, up to a day.", HrTypes.REPORTS, List.of(ON, DEPARTMENT), a -> {
            var sheet = sheet(text("Leave"), number("Earned"), number("Used"), number("Expired"), number("Balance"));
            for (var p : people.find("WHERE e.archived_at IS NULL AND e.state <> 'LEFT' AND (?::uuid IS NULL OR e.department_id = ?::uuid) ORDER BY e.name, e.id", a.link("department"), a.link("department"))) {
                var balances = leave.balances(p.id(), a.date("on")).stream().filter(b -> b.earned().signum() != 0 || b.used().signum() != 0).toList();
                if (!balances.isEmpty()) sheet.heading(p.name());
                for (var b : balances) sheet.row(1, link(Hr.EMPLOYEE, p.id()), b.name(), b.earned(), b.used(), b.expired(), b.balance());
            }
            return sheet.done();
        });
    }

    @Bean
    Report hrClaimsOwed() {
        return new Report("hr.claims_owed", "Expenses to pay back", "Approved claims that were not paid back yet.", HrTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Number"), text("Employee"), text("What for"), date("Approved on"), text("Currency"), money("Amount"));
            var total = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT c.id, c.number, e.name, c.name, c.approved_on, c.currency, c.total FROM hr.claim c JOIN hr.employee e ON e.id = c.employee_id WHERE c.state = 'APPROVED' AND c.archived_at IS NULL ORDER BY c.approved_on, c.id")) {
                sheet.row(0, link(Hr.CLAIM, r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
                if (r.get(5).equals(companies.get().currencyCode())) total = total.add(r.get(6, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, companies.get().currencyCode(), total).done();
        });
    }

    @Bean
    Report hrEnding() {
        return new Report("hr.ending", "Documents and contracts that end", "What expires within 90 days, or expired already.", HrTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("What"), text("Employee"), date("Ends on"));
            var until = companies.get().today().plusDays(90);
            for (var r : db.fetch("""
                    SELECT * FROM (SELECT 'hr.document' AS type, d.id, d.name, e.name AS person, d.expires_on AS ends FROM hr.document d JOIN hr.employee e ON e.id = d.employee_id WHERE d.archived_at IS NULL AND e.archived_at IS NULL AND e.state <> 'LEFT' AND d.expires_on <= ?::date
                    UNION ALL SELECT 'hr.contract', c.id, 'Contract', e.name, c.ends_on FROM hr.contract c JOIN hr.employee e ON e.id = c.employee_id WHERE c.archived_at IS NULL AND e.archived_at IS NULL AND e.state <> 'LEFT' AND c.ends_on <= ?::date AND NOT EXISTS (SELECT 1 FROM hr.contract n WHERE n.employee_id = c.employee_id AND n.archived_at IS NULL AND n.starts_on > c.ends_on)
                    UNION ALL SELECT 'hr.contract', c.id, 'Probation', e.name, c.probation_ends_on FROM hr.contract c JOIN hr.employee e ON e.id = c.employee_id WHERE c.archived_at IS NULL AND e.archived_at IS NULL AND e.state <> 'LEFT' AND c.confirmed_on IS NULL AND c.probation_ends_on <= ?::date) x ORDER BY ends, person""", until, until, until))
                sheet.row(0, link(r.get(0, String.class), r.get(1, UUID.class)), r.get(2), r.get(3), r.get(4, LocalDate.class));
            return sheet.done();
        });
    }

    @Bean
    Report hrHeadcount() {
        return new Report("hr.headcount", "People, joining and leaving", "How many people each department had, who came, who left, and how many days people were away.", HrTypes.REPORTS, List.of(FROM, TO), a -> {
            var from = a.date("from");
            var to = a.date("to");
            var sheet = sheet(text("Department"), number("At the start"), number("Joined"), number("Left"), number("At the end"), number("Left %"), number("Leave days"), number("Days for each person"));
            var all = new double[5];
            for (var r : db.fetch("""
                    SELECT coalesce(d.name, 'No department'), count(*) FILTER (WHERE e.joined_on < ?::date AND (e.left_on IS NULL OR e.left_on >= ?::date)), count(*) FILTER (WHERE e.joined_on BETWEEN ?::date AND ?::date), count(*) FILTER (WHERE e.left_on BETWEEN ?::date AND ?::date),
                           count(*) FILTER (WHERE e.joined_on <= ?::date AND (e.left_on IS NULL OR e.left_on > ?::date)), coalesce(sum(v.days), 0)
                      FROM hr.employee e LEFT JOIN platform.department d ON d.id = e.department_id
                      LEFT JOIN LATERAL (SELECT sum(l.days * (least(l.ends_on, ?::date) - greatest(l.starts_on, ?::date) + 1) / (l.ends_on - l.starts_on + 1)) AS days FROM hr.leave_request l WHERE l.employee_id = e.id AND l.state = 'APPROVED' AND l.archived_at IS NULL AND l.starts_on <= ?::date AND l.ends_on >= ?::date) v ON true
                     WHERE e.archived_at IS NULL AND e.joined_on <= ?::date AND (e.left_on IS NULL OR e.left_on >= ?::date) GROUP BY 1 ORDER BY 1""", from, from, from, to, from, to, to, to, to, from, to, from, to, from)) {
                var n = new double[5];
                for (int i = 0; i < 5; i++) all[i] += n[i] = r.get(i + 1, Double.class);
                sheet.row(0, null, line(r.get(0, String.class), n));
            }
            return sheet.total(line("All", all)).note("Left % compares those who left with the average number of people. Leave is what was approved, in days that count.").done();
        });
    }

    private static Object[] line(String name, double[] n) {
        double average = (n[0] + n[3]) / 2;
        return new Object[] {name, (int) n[0], (int) n[1], (int) n[2], (int) n[3], average == 0 ? null : rounded(100 * n[2] / average), rounded(n[4]), average == 0 ? null : rounded(n[4] / average)};
    }

    private static java.math.BigDecimal rounded(double value) { return java.math.BigDecimal.valueOf(value).setScale(1, java.math.RoundingMode.HALF_UP); }

    @Bean
    Report hrHiring() {
        return new Report("hr.hiring", "Hiring", "For each job: how many applied, how far they came and how long it took.", HrTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Job"), number("People needed"), number("Applied"), number("Talked to"), number("Got an offer"), number("Hired"), number("Days until the first was hired"));
            for (var r : db.fetch("""
                    SELECT o.id, o.name, o.places, count(a.id), count(a.id) FILTER (WHERE EXISTS (SELECT 1 FROM hr.interview i WHERE i.applicant_id = a.id AND i.archived_at IS NULL)), count(a.id) FILTER (WHERE EXISTS (SELECT 1 FROM hr.offer f WHERE f.applicant_id = a.id AND f.state <> 'DRAFT')),
                           count(a.id) FILTER (WHERE a.state = 'HIRED'), (SELECT min(f.answered_on) - o.opened_on FROM hr.offer f JOIN hr.applicant x ON x.id = f.applicant_id WHERE x.opening_id = o.id AND x.state = 'HIRED' AND f.state = 'ACCEPTED')
                      FROM hr.opening o LEFT JOIN hr.applicant a ON a.opening_id = o.id AND a.archived_at IS NULL WHERE o.state <> 'DRAFT' AND o.archived_at IS NULL AND o.opened_on BETWEEN ?::date AND ?::date GROUP BY o.id ORDER BY o.opened_on DESC, o.name""", a.date("from"), a.date("to")))
                sheet.row(0, link("hr.opening", r.get(0, UUID.class)), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7));
            return sheet.done();
        });
    }
}
