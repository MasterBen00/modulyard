package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;
import static org.springframework.web.util.HtmlUtils.htmlEscape;

import com.modulyard.hr.Hr;
import com.modulyard.payroll.internal.Calculator.Earlier;
import com.modulyard.payroll.internal.Calculator.Span;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Paper;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Keeps payslips sealed, and writes down each look at one of somebody else. */
@Component
class Slips {

    /** What everybody with a login needs to see their own payslips. */
    static final String SELF = "payroll.self.create";

    record Stored(UUID id, String number, String name, UUID run, UUID employee, UUID department, UUID user, String state, LocalDate from, LocalDate to, Slip slip) {}
    record Look(String person, String reason, OffsetDateTime at) {}
    /** One line of a list, with nothing secret in it. */
    record Mine(UUID id, String number, String name, LocalDate from, LocalDate to, String state) {}

    private final DSLContext db;
    private final Safe safe;
    private final Paper paper;
    private final Company.Current companies;
    private final TransactionTemplate apart;

    Slips(DSLContext db, Safe safe, Paper paper, Company.Current companies, PlatformTransactionManager transactions) {
        this.db = db;
        this.safe = safe;
        this.paper = paper;
        this.companies = companies;
        this.apart = new TransactionTemplate(transactions);
        this.apart.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ---- writing, while the run is a draft

    void store(Span span, Rec person, Slip slip) {
        db.execute("""
                INSERT INTO payroll.payslip (company_id, name, run_id, employee_id, department_id, starts_on, ends_on, sealed, owner_id, created_by) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::uuid, ?::date, ?::date, ?, ?::uuid, ?::uuid)
                ON CONFLICT (company_id, run_id, employee_id) DO UPDATE SET name = excluded.name, department_id = excluded.department_id, starts_on = excluded.starts_on, ends_on = excluded.ends_on, sealed = excluded.sealed,
                  owner_id = excluded.owner_id, version = payroll.payslip.version + 1, updated_at = now()""",
                Actor.current().requireCompany(), slip.person().name() + ", " + span.name().replaceFirst("^Pay run ", ""), span.run(), person.id(), person.link("departmentId"), span.from(), span.to(), safe.seal(span.run(), person.id(), slip), person.link("userId"), Actor.current().userId());
    }

    void keepOnly(UUID run, Collection<UUID> employees) { db.execute("DELETE FROM payroll.payslip WHERE run_id = ?::uuid AND employee_id <> ALL(?::uuid[])", run, employees.toArray(UUID[]::new)); }

    // ---- reading, for the program itself. Whoever shows any of it to a person logs that first.

    private static final String DISBURSEMENT_STATE = """
            CASE WHEN p.state = 'PAID' AND EXISTS (SELECT 1 FROM payroll.rejected_transfer t WHERE t.slip_id = p.id AND t.retry_on IS NULL)
                 THEN 'APPROVED' ELSE p.state END
            """;

    private List<Stored> find(String where, Object... values) {
        return db.fetch("SELECT p.id, p.number, p.name, p.run_id, p.employee_id, p.department_id, e.user_id, " + DISBURSEMENT_STATE
                + ", p.starts_on, p.ends_on, p.sealed FROM payroll.payslip p JOIN payroll.run r ON r.id = p.run_id JOIN hr.employee e ON e.id = p.employee_id " + where, values)
                .map(r -> new Stored(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, UUID.class), r.get(6, UUID.class), r.get(7, String.class), r.get(8, LocalDate.class), r.get(9, LocalDate.class),
                        safe.open(r.get(3, UUID.class), r.get(4, UUID.class), r.get(10, byte[].class))));
    }

    List<Stored> of(UUID run) { return find("WHERE p.run_id = ?::uuid ORDER BY p.name, p.id", run); }

    /** Payslips of approved runs whose last day is in these days. */
    List<Stored> approved(LocalDate from, LocalDate to) { return find("WHERE r.state IN ('APPROVED', 'PAID') AND p.ends_on BETWEEN ?::date AND ?::date ORDER BY p.ends_on, p.name, p.id", from, to); }

    List<Stored> ofPerson(UUID employee) { return find("WHERE r.state IN ('APPROVED', 'PAID') AND p.employee_id = ?::uuid ORDER BY p.ends_on, p.id", employee); }

    /** By employee, oldest first. */
    Map<UUID, List<Earlier>> earlier(UUID besides, LocalDate since) {
        var spans = new java.util.HashMap<UUID, Span>();
        db.fetch("SELECT " + SPAN + " FROM payroll.run WHERE state IN ('APPROVED', 'PAID') AND id <> ?::uuid AND ends_on >= ?::date", besides, since).forEach(r -> spans.put(r.get(0, UUID.class), span(r)));
        return find("WHERE r.state IN ('APPROVED', 'PAID') AND r.id <> ?::uuid AND r.ends_on >= ?::date ORDER BY p.ends_on, p.starts_on, p.id", besides, since).stream()
                .collect(java.util.stream.Collectors.groupingBy(Stored::employee, java.util.stream.Collectors.mapping(s -> new Earlier(spans.get(s.run()), s.slip()), java.util.stream.Collectors.toList())));
    }

    static final String SPAN = "id, name, pays, starts_on, ends_on, festival_percent, attendance_from, corrections, claims";
    static Span span(org.jooq.Record r) { return new Span(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, BigDecimal.class), r.get(6, LocalDate.class), r.get(7, Boolean.class), r.get(8, Boolean.class)); }

    // ---- showing

    private boolean own(Stored slip) { return slip.user() != null && slip.user().equals(Actor.current().userId()); }

    /** Checks the permission, then writes the look down, then shows. */
    Stored see(UUID id, String reason) {
        Actor.current().require(Hr.SEE_SALARY);
        Actor.current().require(PAYSLIP + ".view");
        var slip = find("WHERE p.id = ?::uuid", id).stream().findFirst().orElseThrow(Problem::notFound);
        if (!own(slip)) log(List.of(slip.employee()), reason);
        return slip;
    }

    /** Their own, once the run is approved. Whose it is follows from the login on the employee's card today. */
    Stored mine(UUID id) {
        Actor.current().require(SELF);
        return find("WHERE p.id = ?::uuid AND e.user_id = ?::uuid AND r.state IN ('APPROVED', 'PAID')", id, Actor.current().userId()).stream().findFirst().orElseThrow(Problem::notFound);
    }

    List<Mine> mine() {
        Actor.current().require(SELF);
        return db.resultQuery("SELECT p.id, p.number, p.name, p.starts_on, p.ends_on, " + DISBURSEMENT_STATE
                + " FROM payroll.payslip p JOIN hr.employee e ON e.id = p.employee_id WHERE e.user_id = ?::uuid AND p.state <> 'DRAFT' ORDER BY p.ends_on DESC, p.id DESC LIMIT 120", Actor.current().userId())
                .fetch(r -> new Mine(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, String.class)));
    }

    /** Who saw the pay of the person who is signed in. */
    List<Look> looksAtMe() {
        Actor.current().require(SELF);
        return db.resultQuery("SELECT u.name, l.reason, l.at FROM payroll.look l LEFT JOIN platform.app_user u ON u.id = l.user_id WHERE l.employee_id IN (SELECT id FROM hr.employee WHERE user_id = ?::uuid) ORDER BY l.id DESC LIMIT 100", Actor.current().userId())
                .fetch(r -> new Look(r.get(0, String.class), r.get(1, String.class), r.get(2, OffsetDateTime.class)));
    }

    void log(Collection<UUID> employees, String reason) {
        if (employees.isEmpty()) return;
        db.execute("INSERT INTO payroll.look (company_id, employee_id, user_id, reason) SELECT ?::uuid, e, ?::uuid, ? FROM unnest(?::uuid[]) e", Actor.current().requireCompany(), Actor.current().userId(), reason, employees.stream().distinct().toArray(UUID[]::new));
    }

    /** For reports, which only read. The look is saved on its own, before anything is shown. */
    void logApart(Collection<UUID> employees, String reason) { apart.executeWithoutResult(s -> log(employees, reason)); }

    // ---- on paper

    /** Needs a transaction. */
    String page(Stored stored) {
        var c = companies.get();
        var slip = stored.slip();
        var out = new StringBuilder("<dl>");
        about(out, "Name", slip.person().name());
        about(out, "Staff number", slip.person().code());
        about(out, "Position", slip.person().position());
        about(out, "Department", slip.person().department());
        about(out, "Period", c.date(slip.from()) + " to " + c.date(slip.to()));
        about(out, "Currency", slip.currency());
        out.append("</dl><table><thead><tr><th>Line</th><th>How it was worked out</th><th class=\"right\">Amount</th></tr></thead><tbody>");
        group(out, c, slip, "Earnings", slip.lines().stream().filter(l -> l.kind().equals(Slip.EARNING)).toList(), slip.sums().earnings().add(slip.sums().paidBack()));
        group(out, c, slip, "Deductions", slip.lines().stream().filter(l -> l.kind().equals(Slip.DEDUCTION)).toList(), slip.sums().deductions());
        out.append("<tr class=\"total\"><td>Net pay</td><td></td><td class=\"right\">").append(c.money(slip.sums().net(), slip.currency())).append("</td></tr>");
        var employer = slip.lines().stream().filter(l -> l.kind().equals(Slip.EMPLOYER)).toList();
        if (!employer.isEmpty()) group(out, c, slip, "Paid by the employer, not part of net pay", employer, slip.sums().employer());
        out.append("</tbody></table>");
        if (stored.state().equals("DRAFT")) out.append("<p>This is a trial. It is not approved.</p>");
        return paper.page("Payslip", (stored.number().equals("Draft") ? "Trial, " : stored.number() + ", ") + c.date(slip.from()) + " to " + c.date(slip.to()), out.toString());
    }

    private static void about(StringBuilder out, String title, String value) { if (value != null) out.append("<div><dt>").append(htmlEscape(title)).append("</dt><dd>").append(htmlEscape(value)).append("</dd></div>"); }

    private static void group(StringBuilder out, Company c, Slip slip, String title, List<Slip.Item> lines, BigDecimal total) {
        out.append("<tr class=\"head\"><td colspan=\"3\">").append(htmlEscape(title)).append("</td></tr>");
        for (var line : lines) {
            out.append("<tr><td>").append(htmlEscape(line.title())).append("</td><td>").append(htmlEscape(String.join("; ", line.why().stream().map(w -> explain(c, w)).toList()))).append("</td><td class=\"right\">").append(c.money(line.amount(), slip.currency())).append("</td></tr>");
        }
        out.append("<tr class=\"total\"><td>Total</td><td></td><td class=\"right\">").append(c.money(total, slip.currency())).append("</td></tr>");
    }

    /** "basic * 2 (basic 10,000), rule from 1 Jan 2027". */
    private static String explain(Company c, Slip.Why why) {
        var text = new StringBuilder(why.formula());
        if (!why.uses().isEmpty()) text.append(" (").append(String.join(", ", why.uses().entrySet().stream().map(e -> e.getKey().replace('_', ' ') + " " + c.number(e.getValue().setScale(Math.min(4, Math.max(0, e.getValue().scale())), java.math.RoundingMode.HALF_UP))).toList())).append(")");
        if (why.since() != null) text.append(", rule from ").append(c.date(why.since()));
        return text.toString();
    }

    /** Slow, so not inside a transaction. */
    byte[] pdf(String page) { return paper.pdf(page); }
}
