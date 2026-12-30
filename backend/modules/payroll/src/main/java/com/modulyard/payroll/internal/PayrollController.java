package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;

import com.modulyard.hr.Hr;
import com.modulyard.platform.Actor;

import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.ReportFiles;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** For people who are signed in. No address here works with an API key. */
@RestController
class PayrollController {

    record SettingsPage(Settings.View settings, Start.About start) {}
    /** @param what GIVEN by the contract and the attendance, a RATE, or a QUANTITY entered for a person */
    record Name(String name, String about, String what) {}
    record Looked(boolean looked) {}
    record Note(String note) {}
    record SkipBody(UUID employeeId, String reason, boolean later) {}
    record Who(UUID employeeId) {}
    record Payment(LocalDate on, UUID bankId, String reference) {}
    record PayOut(LocalDate on, UUID bankId, boolean before) {}
    record PayBack(LocalDate on, UUID bankId, BigDecimal amount) {}
    record Row(UUID slipId, UUID employeeId, String name, String number, String department) {}
    record Previous(UUID id, String name) {}
    /** @param warnings null for people who may not see salaries, as they can say how much somebody earns; @param stops how many must be put right */
    record Overview(List<Row> people, List<Runs.Skip> skipped, List<Runs.Told> warnings, int stops, int looks, boolean mayApprove, Previous previous) {}
    record Amounts(UUID slipId, UUID employeeId, String name, BigDecimal earnings, BigDecimal paidBack, BigDecimal deductions, BigDecimal net, BigDecimal before) {}
    record LineSum(String title, String kind, BigDecimal amount, BigDecimal before) {}
    record Compared(List<Amounts> people, List<LineSum> lines) {}
    record Paper(UUID id, String number, String name, UUID runId, String state, Slip slip) {}
    record MyPages(List<Slips.Mine> slips, List<Slips.Look> looks) {}

    private final Records records;
    private final Runs runs;
    private final Leaving leaving;
    private final Slips slips;
    private final Loans loans;
    private final Settings settings;
    private final Start start;
    private final SetUp setUp;
    private final Rules rules;
    private final ReportFiles files;
    private final DSLContext db;
    private final TransactionTemplate transaction;

    PayrollController(Records records, Runs runs, Slips slips, Loans loans, Settings settings, Start start, SetUp setUp, Rules rules, ReportFiles files, DSLContext db, TransactionTemplate transaction, Leaving leaving) {
        this.leaving = leaving;
        this.records = records;
        this.runs = runs;
        this.slips = slips;
        this.loans = loans;
        this.settings = settings;
        this.start = start;
        this.setUp = setUp;
        this.rules = rules;
        this.files = files;
        this.db = db;
        this.transaction = transaction;
    }

    // ---- settings and structures

    @GetMapping("/api/payroll/settings")
    @Transactional(readOnly = true)
    public SettingsPage settings() {
        Actor.current().require(Settings.MANAGE);
        return new SettingsPage(settings.get(), start.about());
    }

    @PutMapping("/api/payroll/settings")
    @Transactional
    public void settings(@RequestBody Settings.View view) { settings.set(view); }

    @PostMapping("/api/payroll/start")
    @Transactional
    public void start(@RequestBody Start.Wish wish) { start.start(wish); }

    @GetMapping("/api/payroll/names")
    @Transactional(readOnly = true)
    public List<Name> names() {
        Actor.current().require(STRUCTURE + ".view");
        var all = new ArrayList<Name>();
        Structure.NAMES.forEach((name, about) -> all.add(new Name(name, about, "GIVEN")));
        var quantities = rules.quantities();
        rules.ownNames().forEach((name, about) -> all.add(new Name(name, about, quantities.contains(name) ? "QUANTITY" : "RATE")));
        return all;
    }

    @PostMapping("/api/payroll/try")
    @Transactional(readOnly = true)
    public SetUp.Answer tryOut(@RequestBody SetUp.Try wish) { return setUp.tryOut(wish); }

    @PostMapping("/api/payroll/leaving-rules")
    @Transactional
    public void leavingRules() { start.addLeavingRules(); }

    @PostMapping("/api/payroll/leaving/{employee}")
    @Transactional
    public Leaving.Answer leaving(@PathVariable UUID employee, @RequestBody Leaving.Wish wish) { return leaving.work(employee, wish); }

    @PostMapping("/api/payroll/leaving/{employee}/add")
    @Transactional
    public Leaving.Answer addLeaving(@PathVariable UUID employee, @RequestBody Leaving.Wish wish) { return leaving.add(employee, wish); }

    // ---- a run

    @GetMapping("/api/payroll/runs/{id}")
    @Transactional(readOnly = true)
    public Overview run(@PathVariable UUID id) {
        var run = records.get(RUN, id);
        Actor.current().require(PAYSLIP + ".view");
        var people = db.resultQuery("SELECT p.id, p.employee_id, e.name, p.number, d.name FROM payroll.payslip p JOIN hr.employee e ON e.id = p.employee_id LEFT JOIN platform.department d ON d.id = p.department_id WHERE p.run_id = ?::uuid ORDER BY e.name, p.id", id)
                .fetch(r -> new Row(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class)));
        var told = runs.notices(id);
        int stops = (int) told.stream().filter(n -> n.level().equals("STOP")).count();
        return new Overview(people, runs.skipped(id), Actor.current().can(Hr.SEE_SALARY) ? told : null, stops, told.size() - stops, run.is("state", "WAITING") && !run.yes("asked") && Actor.current().can(Runs.APPROVE) && runs.mayApprove(run), previous(id));
    }

    private Previous previous(UUID id) {
        return db.resultQuery("SELECT o.id, o.name FROM payroll.run r JOIN payroll.run o ON o.pays = r.pays AND r.pays <> 'EXTRA' AND o.starts_on < r.starts_on AND o.state IN ('APPROVED', 'PAID') WHERE r.id = ?::uuid ORDER BY o.starts_on DESC LIMIT 1", id).fetchOne(r -> new Previous(r.get(0, UUID.class), r.get(1, String.class)));
    }

    /** Everybody's pay next to the run before. Each person here is logged as seen. */
    @PostMapping("/api/payroll/runs/{id}/amounts")
    @Transactional
    public Compared amounts(@PathVariable UUID id) {
        Actor.current().require(Hr.SEE_SALARY);
        Actor.current().require(PAYSLIP + ".view");
        var run = records.get(RUN, id);
        var now = slips.of(id);
        var previous = previous(id);
        var before = previous == null ? List.<Slips.Stored>of() : slips.of(previous.id());
        var everybody = new java.util.LinkedHashSet<UUID>();
        now.forEach(s -> everybody.add(s.employee()));
        before.forEach(s -> everybody.add(s.employee()));
        slips.log(everybody, "Amounts of " + run.text("name"));
        var rows = new ArrayList<Amounts>();
        for (var employee : everybody) {
            var a = now.stream().filter(s -> s.employee().equals(employee)).findFirst().orElse(null);
            var b = before.stream().filter(s -> s.employee().equals(employee)).findFirst().orElse(null);
            var sums = a == null ? null : a.slip().sums();
            rows.add(new Amounts(a == null ? null : a.id(), employee, (a == null ? b : a).slip().person().name(), sums == null ? null : sums.earnings(), sums == null ? null : sums.paidBack(), sums == null ? null : sums.deductions(), sums == null ? null : sums.net(), b == null ? null : b.slip().sums().net()));
        }
        return new Compared(rows, compare(now, before));
    }

    static List<LineSum> compare(List<Slips.Stored> now, List<Slips.Stored> before) {
        record Key(String kind, String title) {}
        var all = new LinkedHashMap<Key, BigDecimal[]>();
        for (int side = 0; side < 2; side++) for (var slip : side == 0 ? now : before) for (var line : slip.slip().lines()) {
            if (line.kind().equals(Slip.STEP)) continue;
            var title = switch (line.section()) { case Slip.LOAN -> "Loans and advances"; case Slip.CLAIM -> "Expenses paid back"; case Slip.TAX -> "Income tax"; case Slip.ARREARS -> "Corrections of earlier runs"; default -> line.title(); };
            var sums = all.computeIfAbsent(new Key(line.kind(), title), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            sums[side] = sums[side].add(line.amount());
        }
        var kinds = List.of(Slip.EARNING, Slip.DEDUCTION, Slip.EMPLOYER);
        return all.entrySet().stream().map(e -> new LineSum(e.getKey().title(), e.getKey().kind(), e.getValue()[0], e.getValue()[1])).sorted(java.util.Comparator.comparingInt(l -> kinds.indexOf(l.kind()))).toList();
    }

    @PostMapping("/api/payroll/runs/{id}/work-out")
    @Transactional
    public void workOut(@PathVariable UUID id) { runs.workOut(id); }

    @PostMapping("/api/payroll/runs/{id}/skip")
    @Transactional
    public void skip(@PathVariable UUID id, @RequestBody SkipBody body) { runs.skip(id, body.employeeId(), body.reason(), body.later()); }

    @PostMapping("/api/payroll/runs/{id}/take-in")
    @Transactional
    public void takeIn(@PathVariable UUID id, @RequestBody Who who) { runs.takeIn(id, who.employeeId()); }

    @PostMapping("/api/payroll/runs/{id}/submit")
    @Transactional
    public void submit(@PathVariable UUID id, @RequestBody Looked body) { runs.submit(id, body.looked()); }

    @PostMapping("/api/payroll/runs/{id}/take-back")
    @Transactional
    public void takeBack(@PathVariable UUID id) { runs.takeBack(id); }

    @PostMapping("/api/payroll/runs/{id}/approve")
    @Transactional
    public void approve(@PathVariable UUID id) { runs.approve(id); }

    @PostMapping("/api/payroll/runs/{id}/refuse")
    @Transactional
    public void refuse(@PathVariable UUID id, @RequestBody Note body) { runs.refuse(id, body.note()); }

    @PostMapping("/api/payroll/runs/{id}/pay")
    @Transactional
    public void pay(@PathVariable UUID id, @RequestBody Payment body) { runs.pay(id, body.on(), body.bankId(), body.reference()); }

    @GetMapping("/api/payroll/runs/{id}/payment-review")
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Runs.PaymentReview paymentReview(@PathVariable UUID id) { return runs.paymentReview(id); }

    /** A POST, because it writes down that these bank details were seen. */
    @PostMapping("/api/payroll/runs/{id}/bank-file")
    @Transactional
    public ResponseEntity<byte[]> bankFile(@PathVariable UUID id) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("bank-file.csv").build().toString()).header(HttpHeaders.CACHE_CONTROL, "no-store").body(files.table(runs.bankFile(id), false));
    }

    // ---- payslips

    private static Paper paper(Slips.Stored s) { return new Paper(s.id(), s.number(), s.name(), s.run(), s.state(), s.slip()); }

    /** Another person's payslip. The look is logged first. */
    @PostMapping("/api/payroll/slips/{id}")
    @Transactional
    public Paper slip(@PathVariable UUID id) { return paper(slips.see(id, "Payslip opened")); }

    @PostMapping("/api/payroll/slips/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id) { return file(transaction.execute(s -> slips.page(slips.see(id, "Payslip as PDF")))); }

    @GetMapping("/api/payroll/me/slips")
    @Transactional(readOnly = true)
    public MyPages mine() { return new MyPages(slips.mine(), slips.looksAtMe()); }

    @GetMapping("/api/payroll/me/slips/{id}")
    @Transactional(readOnly = true)
    public Paper mine(@PathVariable UUID id) { return paper(slips.mine(id)); }

    @GetMapping("/api/payroll/me/slips/{id}/pdf")
    public ResponseEntity<byte[]> myPdf(@PathVariable UUID id) { return file(transaction.execute(s -> slips.page(slips.mine(id)))); }

    private ResponseEntity<byte[]> file(String page) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("payslip.pdf").build().toString()).header(HttpHeaders.CACHE_CONTROL, "no-store").body(slips.pdf(page));
    }

    // ---- loans

    @PostMapping("/api/payroll/loans/{id}/entries")
    @Transactional
    public List<Loans.Entry> entries(@PathVariable UUID id) { return loans.entries(id); }

    @PostMapping("/api/payroll/loans/{id}/pay-out")
    @Transactional
    public void payOut(@PathVariable UUID id, @RequestBody PayOut body) { loans.payOut(id, body.on(), body.bankId(), body.before()); }

    @PostMapping("/api/payroll/loans/{id}/pay-back")
    @Transactional
    public void payBack(@PathVariable UUID id, @RequestBody PayBack body) { loans.payBack(id, body.on(), body.bankId(), body.amount()); }

}
