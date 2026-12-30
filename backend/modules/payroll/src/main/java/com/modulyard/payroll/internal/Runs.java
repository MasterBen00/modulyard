package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;

import com.modulyard.hr.Hr;
import com.modulyard.hr.WorkRecords;
import com.modulyard.payroll.internal.Calculator.Extra;
import com.modulyard.payroll.internal.Calculator.Known;
import com.modulyard.payroll.internal.Calculator.Notice;
import com.modulyard.payroll.internal.Calculator.OpenLoan;
import com.modulyard.payroll.internal.Calculator.Span;
import com.modulyard.payroll.internal.Slips.Stored;
import com.modulyard.platform.Actor;
import com.modulyard.platform.ApprovalDecided;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * A pay run from trial to payment: DRAFT, WAITING, APPROVED, PAID. Locks are always taken in the order approvals, run, loans, inputs,
 * claims, numbers, so two people at the same moment wait for each other instead of getting stuck.
 */
@Component
class Runs {

    static final String APPROVE = "payroll.run.approve";
    static final String PAY = "payroll.run.pay";
    private static final List<String> FIGURES = List.of("people", "earnings", "paidBack", "deductions", "net", "employer", "cost", "tax", "overtime");

    record Skip(UUID employeeId, String name, String reason, boolean later) {}
    record Told(UUID employeeId, String level, String code, String text) {}
    record PaymentReview(BigDecimal approvedNet, BigDecimal netPaid, BigDecimal outstanding,
                         UUID approvalEntry, UUID paymentEntry) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final WorkRecords work;
    private final Calculator calculator;
    private final Rules rules;
    private final Settings settings;
    private final Slips slips;
    private final Posting posting;
    private final Approvals approvals;
    private final Numbers numbers;
    private final Notifications notifications;
    private final History history;
    private final Company.Current companies;
    private final Pieces pieces;

    Runs(DSLContext db, ObjectProvider<Records> records, WorkRecords work, Calculator calculator, Rules rules, Settings settings, Slips slips, Posting posting, Approvals approvals, Numbers numbers, Notifications notifications, History history, Company.Current companies, Pieces pieces) {
        this.pieces = pieces;
        this.db = db;
        this.records = records;
        this.work = work;
        this.calculator = calculator;
        this.rules = rules;
        this.settings = settings;
        this.slips = slips;
        this.posting = posting;
        this.approvals = approvals;
        this.numbers = numbers;
        this.notifications = notifications;
        this.history = history;
        this.companies = companies;
    }

    // ---- making and changing

    static Optional<String> locked(Rec run) {
        return run.is("state", "DRAFT") ? Optional.empty() : Optional.of(run.is("state", "WAITING") ? "This run waits for approval. Take it back to change it." : "An approved pay run never changes. A correction goes into the next run.");
    }

    void check(Draft draft) {
        var from = draft.date("startsOn");
        if (from == null || draft.get("pays") == null) return;
        boolean month = "MONTH".equals(draft.get("pays")), extra = "EXTRA".equals(draft.get("pays"));
        for (var f : List.of("corrections", "claims")) if (!extra || draft.get(f) == null) draft.set(f, false);
        if (!extra) draft.set("reason", null);
        else if (draft.get("reason") == null) draft.problem("reason", "Say what it is for, such as Eid bonus.");
        else if (draft.text("reason").length() > 80) draft.problem("reason", "Use at most 80 characters.");
        if (month) from = from.withDayOfMonth(1);
        var to = month ? from.plusMonths(1).minusDays(1) : extra ? from : from.plusDays(6);
        draft.set("startsOn", from);
        draft.set("endsOn", to);
        draft.set("name", extra ? "Extra pay, " + (draft.get("reason") == null ? "" : draft.text("reason")) + ", " + companies.get().date(from) : "Pay run " + (month ? from.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)) : companies.get().date(from) + " to " + companies.get().date(to)));
        draft.setIfEmpty("bookOn", to);
        draft.setIfEmpty("payOn", to);
        draft.setIfEmpty("state", "DRAFT");
        var bonus = draft.number("festivalPercent");
        if (bonus != null && (bonus.signum() < 0 || bonus.compareTo(new BigDecimal(1000)) > 0)) draft.problem("festivalPercent", "Use between 0 and 1000, or leave it empty.");
        // One at a time, or two people could make the same month together.
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('payroll.run ' || ?::text, 0))", Actor.current().requireCompany().toString());
        var self = draft.isNew() ? null : draft.before().id();
        var other = db.fetchOne("SELECT name FROM payroll.run WHERE pays = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND starts_on <= ?::date AND ends_on >= ?::date LIMIT 1", draft.get("pays"), self, to, from);
        if (extra) other = null;
        if (other != null) draft.problem("startsOn", "There is already a pay run for these days: " + other.get(0) + ".");
        else if (!extra && db.fetchOne("SELECT 1 FROM payroll.run WHERE pays = ? AND state IN ('APPROVED', 'PAID') AND starts_on > ?::date LIMIT 1", draft.get("pays"), from) != null) draft.problem("startsOn", "A later run was already approved. Put this into the next run as a correction.");
        if (!draft.isNew() && List.of("pays", "startsOn", "festivalPercent", "corrections", "claims").stream().anyMatch(f -> !same(draft.before().get(f), draft.get(f)))) forget(draft.before().id(), draft.values());
    }

    private static boolean same(Object a, Object b) { return a instanceof BigDecimal x && b instanceof BigDecimal y ? x.compareTo(y) == 0 : Objects.equals(a, b); }

    /** What was worked out no longer fits, so it goes. */
    private void forget(UUID run, Map<String, Object> values) {
        slips.keepOnly(run, List.of());
        db.execute("DELETE FROM payroll.notice WHERE run_id = ?::uuid", run);
        FIGURES.forEach(f -> values.put(f, null));
        values.put("workedAt", null);
    }

    void archive(Rec run) { locked(run).ifPresent(reason -> { throw Problem.conflict(reason); }); }

    private Records records() { return records.getObject(); }
    private Rec lock(UUID run) { return Actor.withModuleRights(() -> records().lock(RUN, run)); }
    private void set(UUID run, Map<String, Object> values, String action) { Actor.withModuleRights(() -> { records().set(RUN, run, values, action); return null; }); }

    private static void must(Rec run, String state) {
        if (run.archived()) throw Problem.notFound();
        if (run.is("state", state)) return;
        throw Problem.conflict(switch (run.text("state")) { case "DRAFT" -> "This run is a draft again. Reload the page."; case "WAITING" -> "This run waits for approval."; case "APPROVED" -> "This run was already approved."; default -> "This run was already paid."; });
    }

    /** Programs with an API key do not decide about pay. */
    private static void person() { if (Actor.current().keyRole() != null) throw Problem.notAllowed("A person has to do this."); }

    void skip(UUID id, UUID employee, String reason, boolean later) {
        Actor.current().require(RUN + ".edit");
        if (reason == null || reason.isBlank() || reason.length() > 500) throw Problem.invalidField("reason", "Say why, in at most 500 characters.");
        var run = lock(id);
        must(run, "DRAFT");
        var who = calculator.person(employee);
        db.execute("INSERT INTO payroll.run_skip (company_id, run_id, employee_id, reason, later) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, run_id, employee_id) DO UPDATE SET reason = excluded.reason, later = excluded.later", Actor.current().requireCompany(), id, employee, reason.strip(), later);
        changed(id, who.text("name") + " left out: " + reason.strip());
    }

    void takeIn(UUID id, UUID employee) {
        Actor.current().require(RUN + ".edit");
        must(lock(id), "DRAFT");
        db.execute("DELETE FROM payroll.run_skip WHERE run_id = ?::uuid AND employee_id = ?::uuid", id, employee);
        changed(id, calculator.person(employee).text("name") + " taken in again");
    }

    private void changed(UUID run, String action) {
        var values = new HashMap<String, Object>();
        forget(run, values);
        set(run, values, action);
    }

    List<Skip> skipped(UUID run) {
        return db.resultQuery("SELECT s.employee_id, e.name, s.reason, s.later FROM payroll.run_skip s JOIN hr.employee e ON e.id = s.employee_id WHERE s.run_id = ?::uuid ORDER BY e.name", run)
                .fetch(r -> new Skip(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class)));
    }

    List<Told> notices(UUID run) {
        return db.resultQuery("SELECT employee_id, level, code, text FROM payroll.notice WHERE run_id = ?::uuid ORDER BY level DESC, id", run)
                .fetch(r -> new Told(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }

    // ---- working out

    private Span span(UUID run) { return db.resultQuery("SELECT " + Slips.SPAN + " FROM payroll.run WHERE id = ?::uuid", run).fetchSingle(Slips::span); }

    /** As often as wanted. It replaces the trial payslips and changes nothing else. */
    void workOut(UUID id) {
        Actor.current().require(RUN + ".edit");
        Actor.current().require(Hr.SEE_SALARY);
        var run = lock(id);
        must(run, "DRAFT");
        order(run);
        var view = settings.get();
        db.execute("UPDATE payroll.run SET attendance_from = ?::date WHERE id = ?::uuid", view.attendanceFrom(), id);
        var span = span(id);
        var book = rules.book();
        var company = companies.get();
        var since = span.from().minusMonths(view.lookBack());
        var past = db.resultQuery("SELECT " + Slips.SPAN + " FROM payroll.run WHERE state IN ('APPROVED', 'PAID') AND pays = ANY(?::text[]) AND starts_on >= ?::date AND ends_on < ?::date ORDER BY starts_on",
                (Object) (!span.extra() ? new String[] {span.pays()} : span.corrections() ? new String[] {"MONTH", "WEEK"} : new String[0]), since, span.from()).fetch(Slips::span);
        var apart = new HashMap<UUID, Set<UUID>>();
        db.fetch("SELECT employee_id, run_id FROM payroll.run_skip WHERE NOT later").forEach(r -> apart.computeIfAbsent(r.get(0, UUID.class), e -> new java.util.HashSet<>()).add(r.get(1, UUID.class)));
        // A year and a bit: enough for the tax year and for corrections.
        var earlier = slips.earlier(id, span.from().minusMonths(13));
        if (!span.extra()) pieces.collect(view.piecesFrom(), span.to());
        var extras = extras(span.to());
        var loans = loans(span.to());

        // An extra run is for everybody when it gives a bonus or pays claims, and else for those with something of their own.
        var people = new LinkedHashSet<>(span.extra() && span.festival() == null && !span.claims() ? List.<UUID>of() : work.employed(span.from(), span.to()));
        // Somebody who left may still have a correction or a last amount.
        for (var before : past) people.addAll(work.employed(before.from(), before.to()));
        people.addAll(extras.keySet());
        skipped(id).forEach(s -> people.remove(s.employeeId()));

        db.execute("DELETE FROM payroll.notice WHERE run_id = ?::uuid", id);
        var paid = new ArrayList<UUID>();
        var sums = new ArrayList<Slip.Sums>();
        boolean bank = Actor.current().can(Hr.SEE_BANK);
        for (var employee : people) {
            var person = calculator.person(employee);
            var gone = apart.getOrDefault(employee, Set.of());
            var outcome = calculator.work(span, new Known(person, past.stream().filter(p -> !gone.contains(p.run())).toList(), earlier.getOrDefault(employee, List.of()), loans.getOrDefault(employee, List.of()), extras.getOrDefault(employee, List.of()), bank), book, view);
            for (var notice : outcome.notices()) tell(id, employee, notice);
            if (outcome.slip() == null) continue;
            slips.store(span, person, outcome.slip());
            paid.add(employee);
            sums.add(outcome.slip().sums());
        }
        slips.keepOnly(id, paid);
        if (paid.isEmpty()) tell(id, null, Notice.stop("nobody", "Nobody is paid in this run. " + (span.extra() ? "Enter extra pay for this day or before, a festival bonus, or tick corrections or claims." : span.pays().equals("WEEK") ? "Weekly wages come here, and daily or hourly wages when the settings say so." : "Add people and contracts in HR.")));
        if (!span.extra() && !span.to().isBefore(company.today())) tell(id, null, Notice.look("early", "The period has not ended. What changes after today is corrected in the next run."));
        if (!bank) tell(id, null, Notice.look("bank", "Bank details were not checked, because your role does not show them."));

        var values = new LinkedHashMap<String, Object>();
        values.put("people", paid.size());
        values.put("earnings", total(sums, Slip.Sums::earnings));
        values.put("paidBack", total(sums, Slip.Sums::paidBack));
        values.put("deductions", total(sums, Slip.Sums::deductions));
        values.put("net", total(sums, Slip.Sums::net));
        values.put("employer", total(sums, Slip.Sums::employer));
        values.put("cost", total(sums, Slip.Sums::cost));
        values.put("tax", total(sums, Slip.Sums::tax));
        values.put("overtime", total(sums, Slip.Sums::overtime));
        values.put("workedAt", OffsetDateTime.now());
        values.put("workedById", Actor.current().userId());
        set(id, values, "worked out");
    }

    private static BigDecimal total(List<Slip.Sums> all, java.util.function.Function<Slip.Sums, BigDecimal> which) { return all.stream().map(which).reduce(BigDecimal.ZERO, BigDecimal::add); }

    private void tell(UUID run, UUID employee, Notice notice) {
        db.execute("INSERT INTO payroll.notice (company_id, run_id, employee_id, level, code, text) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?)", Actor.current().requireCompany(), run, employee, notice.level(), notice.code(), notice.text());
    }

    private static final String EXTRA = "SELECT i.employee_id, i.id, k.name, k.what, k.code, i.date, i.amount, k.taxable, k.account_id FROM payroll.input i JOIN payroll.input_kind k ON k.id = i.kind_id ";

    private static Extra extra(org.jooq.Record r) {
        return new Extra(r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, BigDecimal.class), r.get(7, Boolean.class), r.get(8, UUID.class));
    }

    private Map<UUID, List<Extra>> extras(LocalDate until) {
        var all = new LinkedHashMap<UUID, List<Extra>>();
        for (var r : db.fetch(EXTRA + "WHERE i.run_id IS NULL AND i.archived_at IS NULL AND i.date <= ?::date ORDER BY i.date, i.id", until)) all.computeIfAbsent(r.get(0, UUID.class), e -> new ArrayList<>()).add(extra(r));
        return all;
    }

    private Map<UUID, List<OpenLoan>> loans(LocalDate until) {
        var all = new HashMap<UUID, List<OpenLoan>>();
        for (var r : db.fetch("SELECT employee_id, id, number, instalment, balance FROM payroll.loan WHERE state = 'OPEN' AND archived_at IS NULL AND starts_on <= ?::date ORDER BY starts_on, id", until))
            all.computeIfAbsent(r.get(0, UUID.class), e -> new ArrayList<>()).add(new OpenLoan(r.get(1, UUID.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class)));
        return all;
    }

    // ---- sending, approving

    /** Runs of one kind are approved one after the other, as each looks back at the ones before. */
    private void order(Rec run) {
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('payroll.run ' || ?::text, 0))", Actor.current().requireCompany().toString());
        // An extra run fits between any two others: it only counts what the approved ones left.
        if (run.is("pays", "EXTRA")) return;
        var other = db.fetchOne("SELECT name, state FROM payroll.run WHERE pays = ? AND id <> ?::uuid AND (state = 'WAITING' AND starts_on < ?::date OR state IN ('APPROVED', 'PAID') AND ends_on >= ?::date) ORDER BY starts_on LIMIT 1", run.get("pays"), run.id(), run.date("startsOn"), run.date("startsOn"));
        if (other != null) throw Problem.conflict(other.get(1).equals("WAITING") ? "First finish " + other.get(0) + ", which waits for approval." : other.get(0) + " was already approved, so this one can no longer be used.");
    }

    private void ready(Rec run) {
        if (run.get("workedAt") == null) throw Problem.conflict("Work out the run first.");
        order(run);
        if (db.fetchOne("SELECT 1 FROM payroll.notice WHERE run_id = ?::uuid AND level = 'STOP' LIMIT 1", run.id()) != null) throw Problem.conflict("Something must be put right first. See the list of warnings.");
        var newer = db.fetchOne("""
                SELECT o.name FROM payroll.run o WHERE o.id <> ?::uuid AND o.state IN ('APPROVED', 'PAID') AND o.approved_at > ?::timestamptz
                   AND EXISTS (SELECT 1 FROM payroll.payslip a JOIN payroll.payslip b ON b.employee_id = a.employee_id WHERE a.run_id = o.id AND b.run_id = ?::uuid) LIMIT 1""", run.id(), run.get("workedAt"), run.id());
        if (newer != null) throw Problem.conflict(newer.get(0) + " was approved after this was worked out, for some of the same people. Work it out again.");
    }

    void submit(UUID id, boolean looked) {
        Actor.current().require(RUN + ".edit");
        person();
        var run = lock(id);
        must(run, "DRAFT");
        ready(run);
        if (!looked && db.fetchOne("SELECT 1 FROM payroll.notice WHERE run_id = ?::uuid LIMIT 1", id) != null) throw Problem.invalidField("looked", "Look at the warnings and say that they are fine.");
        // The amount only chooses the rule. It is not in the title, as approvers may not see salaries.
        boolean asked = !approvals.ask(RUN, id, run.text("name"), new Approvals.Facts(run.number("cost"), null, null, null));
        var values = new HashMap<String, Object>(Map.of("state", "WAITING", "asked", asked));
        values.put("sentById", Actor.current().userId());
        set(id, values, "sent for approval");
        if (!asked) notifications.send(Notifications.Kind.ALERT, holders(APPROVE), "Please approve: " + run.text("name"), RUN, id);
    }

    void takeBack(UUID id) {
        Actor.current().require(RUN + ".edit");
        approvals.drop(RUN, id);
        must(lock(id), "WAITING");
        set(id, Map.of("state", "DRAFT", "asked", false), "taken back");
    }

    void refuse(UUID id, String note) {
        Actor.current().require(APPROVE);
        person();
        if (note == null || note.isBlank() || note.length() > 1000) throw Problem.invalidField("note", "Say why, so the other person knows what to change.");
        approvals.drop(RUN, id);
        must(lock(id), "WAITING");
        back(id, note);
    }

    private void back(UUID id, String note) {
        var sender = db.fetchSingle("SELECT sent_by_id, name FROM payroll.run WHERE id = ?::uuid", id);
        set(id, Map.of("state", "DRAFT", "asked", false), "not approved: " + note.strip());
        if (sender.get(0) != null) notifications.send(Notifications.Kind.ALERT, List.of(sender.get(0, UUID.class)), "Not approved: " + sender.get(1) + ". " + note.strip(), RUN, id);
    }

    void approve(UUID id) {
        Actor.current().require(APPROVE);
        person();
        var run = lock(id);
        must(run, "WAITING");
        if (run.yes("asked")) throw Problem.conflict("The approval rules name who approves this. They find it on their home page.");
        finish(run);
    }

    /** The people named in the approval rules answered. */
    @EventListener
    void decided(ApprovalDecided answer) {
        if (!answer.type().equals(RUN)) return;
        var run = lock(answer.id());
        must(run, "WAITING");
        if (answer.approved()) finish(run);
        else back(run.id(), answer.note());
    }

    /** Whoever made the run does not approve it, unless nobody else could. */
    boolean mayApprove(Rec run) {
        var me = Actor.current().userId();
        var makers = db.fetchSingle("SELECT created_by, worked_by_id, sent_by_id FROM payroll.run WHERE id = ?::uuid", run.id()).intoList();
        return !makers.contains(me) || holders(APPROVE).stream().allMatch(me::equals);
    }

    private List<UUID> holders(String permission) {
        return db.fetch("""
                SELECT DISTINCT m.user_id FROM platform.membership m JOIN platform.membership_role x ON x.membership_id = m.id JOIN platform.role r ON r.id = x.role_id
                 WHERE m.company_id = platform.current_company() AND m.active AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = ?))""", permission).getValues(0, UUID.class);
    }

    /** Everything in one transaction: all of it happens, or nothing does. */
    private void finish(Rec run) {
        if (!mayApprove(run)) throw Problem.notAllowed("You made this run, so somebody else has to approve it.");
        ready(run);
        var all = slips.of(run.id());
        var name = run.text("name");
        Actor.withModuleRights(() -> {
            takeLoans(run, all);
            useInputs(run, all);
            var claims = all.stream().flatMap(s -> s.slip().claims().stream()).map(Slip.Claim::id).toList();
            for (int i = 0; i < claims.size(); i += 1000) work.repaid(claims.subList(i, Math.min(claims.size(), i + 1000)), companies.get().today(), "PAYROLL", name);
            for (var slip : all) {
                db.execute("UPDATE payroll.payslip SET number = ?, state = 'APPROVED', version = version + 1, updated_at = now() WHERE id = ?::uuid", numbers.next("PSL", run.date("endsOn")), slip.id());
                history.add(PAYSLIP, slip.id(), "approved");
            }
            db.execute("UPDATE payroll.structure SET used_in_id = ?::uuid WHERE used_in_id IS NULL AND id = ANY(?::uuid[])", run.id(), all.stream().flatMap(s -> s.slip().parts().stream()).map(Slip.Part::structure).distinct().toArray(UUID[]::new));
            var values = new HashMap<String, Object>(Map.of("state", "APPROVED", "approvedAt", OffsetDateTime.now()));
            values.put("approvedById", Actor.current().userId());
            values.put("entryId", posting.approved(run, all));
            set(run.id(), values, "approved");
            for (var slip : all) if (slip.user() != null) notifications.send(Notifications.Kind.ALERT, List.of(slip.user()), "Your payslip for " + name.replaceFirst("^Pay run ", "") + " is ready.", PAYSLIP, slip.id());
            return null;
        });
    }

    private void takeLoans(Rec run, List<Stored> all) {
        for (var taken : all.stream().flatMap(s -> s.slip().loans().stream()).sorted(java.util.Comparator.comparing(Slip.Loan::id)).toList()) {
            var loan = records().lock(LOAN, taken.id());
            if (!loan.is("state", "OPEN") || loan.number("balance").compareTo(taken.before()) != 0) throw Problem.conflict(taken.number() + " changed after this was worked out. Take the run back and work it out again.");
            var left = taken.before().subtract(taken.amount());
            db.execute("INSERT INTO payroll.loan_entry (company_id, loan_id, run_id, date, amount, balance) VALUES (?::uuid, ?::uuid, ?::uuid, ?::date, ?, ?)", Actor.current().requireCompany(), taken.id(), run.id(), run.date("endsOn"), taken.amount(), left);
            records().set(LOAN, taken.id(), Map.of("balance", left, "state", left.signum() == 0 ? "CLOSED" : "OPEN"), "instalment in " + run.text("name"));
        }
    }

    private void useInputs(Rec run, List<Stored> all) {
        for (var used : all.stream().flatMap(s -> s.slip().inputs().stream()).sorted(java.util.Comparator.comparing(Slip.Input::id)).toList()) {
            var input = records().lock(INPUT, used.id());
            if (input.archived() || input.get("runId") != null || input.number("amount").compareTo(used.amount()) != 0) throw Problem.conflict(input.text("name") + " changed after this was worked out. Take the run back and work it out again.");
            records().set(INPUT, used.id(), Map.of("runId", run.id()), "used in " + run.text("name"));
        }
    }

    // ---- paying

    void pay(UUID id, LocalDate on, UUID bank, String reference) {
        Actor.current().require(PAY);
        person();
        var run = lock(id);
        must(run, "APPROVED");
        if (on == null || on.isAfter(companies.get().today())) throw Problem.invalidField("on", "Enter the day it was paid, today or before.");
        if (on.isBefore(run.date("startsOn"))) throw Problem.invalidField("on", "This is before the period.");
        if (reference != null && reference.length() > 200) throw Problem.invalidField("reference", "Use at most 200 characters.");
        if (bank == null) throw Problem.invalidField("bankId", "Choose a cash or bank account.");
        Actor.withModuleRights(() -> {
            var values = new HashMap<String, Object>(Map.of("state", "PAID", "paidOn", on, "bankAccountId", bank));
            values.put("payReference", reference == null || reference.isBlank() ? null : reference.strip());
            values.put("payEntryId", posting.paid(run, on, bank));
            db.execute("UPDATE payroll.payslip SET state = 'PAID', version = version + 1, updated_at = now() WHERE run_id = ?::uuid", id);
            set(id, values, "paid");
            return null;
        });
    }

    /** A review or export covers every payslip in the approved run. */
    private Rec approvedForPaymentReview(UUID id) {
        var actor = Actor.current();
        actor.require(PAY);
        if (actor.require(Hr.SEE_SALARY) != Scope.ALL || actor.require(PAYSLIP + ".view") != Scope.ALL)
            throw Problem.notAllowed("Reviewing the whole payment needs access to all payslips and salaries.");
        person();
        var run = records().get(RUN, id);
        if (!List.of("APPROVED", "PAID").contains(run.text("state"))) throw Problem.conflict("Approve the run first.");
        return run;
    }

    PaymentReview paymentReview(UUID id) {
        var run = approvedForPaymentReview(id);
        var balance = posting.payableBalance(id);
        return new PaymentReview(run.number("net"), balance.inJournal(), balance.total().negate(),
                run.link("entryId"), run.link("payEntryId"));
    }

    /** One row for each person with something to pay. It adds up to the net pay of the run. */
    Report.Result bankFile(UUID id) {
        if (Actor.current().require(Hr.SEE_BANK) != Scope.ALL)
            throw Problem.notAllowed("The bank file needs access to all employees' bank details.");
        var run = approvedForPaymentReview(id);
        var all = slips.of(id);
        slips.log(all.stream().map(Stored::employee).toList(), "Bank file of " + run.text("name"));
        var columns = new Report.Column[13];
        var titles = List.of("Payslip", "Staff number", "Name", "Pay by", "Bank", "Branch", "Account name", "Account number", "Routing number", "Wallet", "Wallet number", "Currency", "Amount");
        for (int i = 0; i < 13; i++) columns[i] = i == 12 ? Report.number(titles.get(i)) : Report.text(titles.get(i));
        var sheet = Report.sheet(columns);
        var total = BigDecimal.ZERO;
        for (var slip : all) {
            var net = slip.slip().sums().net();
            if (net.signum() == 0) continue;
            total = total.add(net);
            var bank = work.bank(slip.employee(), "Bank file of " + run.text("name"));
            sheet.row(0, null, slip.number(), slip.slip().person().code(), slip.slip().person().name(), bank.get("accountNumber") != null ? "Bank" : bank.get("walletNumber") != null ? "Mobile wallet" : "Cash", bank.get("bank"), bank.get("branch"), bank.get("accountName"), bank.get("accountNumber"), bank.get("routingNumber"),
                    bank.get("wallet"), bank.get("walletNumber"), slip.slip().currency(), net);
        }
        if (total.compareTo(run.number("net")) != 0) throw new IllegalStateException("The bank file does not add up to the net pay of " + run.text("name"));
        history.add(RUN, id, "bank file made");
        return sheet.done();
    }
}
