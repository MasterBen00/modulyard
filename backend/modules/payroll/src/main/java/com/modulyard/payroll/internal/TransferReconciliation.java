package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.PAYSLIP;
import static com.modulyard.payroll.Payroll.RUN;

import com.modulyard.hr.Hr;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordScope;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Reconciles payroll money returned by the bank and confirmed retries against the frozen pay slip. */
@RestController
@RequestMapping("/api/payroll/runs/{run}/transfers")
class TransferReconciliation {
    record Rejection(UUID slip, LocalDate on, String reference, String reason) {}
    record Retry(LocalDate on, UUID bankId, String reference) {}
    record Id(UUID id) {}
    record Returned(UUID id, UUID slip, String name, BigDecimal amount, LocalDate rejectedOn,
                    String rejectionReference, String reason, UUID returnEntry,
                    LocalDate retryOn, String retryReference, UUID retryEntry) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final Slips slips;
    private final Posting posting;
    private final History history;

    TransferReconciliation(DSLContext db, Records records, Company.Current companies, Slips slips, Posting posting, History history) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.slips = slips;
        this.posting = posting;
        this.history = history;
    }

    @GetMapping
    @Transactional
    List<Returned> list(@PathVariable UUID run) {
        permit();
        records.get(RUN, run);
        var scope = RecordScope.forOwner("s", Actor.current().require(PAYSLIP + ".view"), Actor.current().userId());
        var args = new ArrayList<Object>(List.of(run));
        args.addAll(scope.parameters());
        var rows = db.fetch("""
                SELECT t.id, t.slip_id, t.rejected_on, t.rejection_reference, t.reason, t.return_entry_id,
                       t.retry_on, t.retry_reference, t.retry_entry_id
                  FROM payroll.rejected_transfer t JOIN payroll.payslip s ON s.id = t.slip_id
                 WHERE t.run_id = ?::uuid AND s.archived_at IS NULL
                """ + scope.sql() + " ORDER BY t.rejected_on DESC, t.id DESC", args.toArray());
        if (rows.isEmpty()) return List.of();
        var seen = rows.getValues(1, UUID.class).stream().distinct().map(id -> slips.see(id, "Payroll transfer reconciliation"))
                .collect(Collectors.toMap(Slips.Stored::id, Function.identity()));
        return rows.map(r -> {
            var slip = seen.get(r.get(1, UUID.class));
            return new Returned(r.get(0, UUID.class), slip.id(), slip.slip().person().name(), slip.slip().sums().net(),
                    r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class),
                    r.get(6, LocalDate.class), r.get(7, String.class), r.get(8, UUID.class));
        });
    }

    @PostMapping
    @Transactional
    Id rejected(@PathVariable UUID run, @RequestBody Rejection input) {
        var paid = lockPaid(run);
        var slip = slip(run, input.slip());
        var reference = text(input.reference(), "reference", 200);
        var reason = text(input.reason(), "reason", 1000);
        var existing = db.fetchOne("""
                SELECT id, rejected_on, reason FROM payroll.rejected_transfer WHERE slip_id = ?::uuid AND rejection_reference = ?
                """, slip.id(), reference);
        if (existing != null) {
            if (!Objects.equals(input.on(), existing.get(1, LocalDate.class)) || !reason.equals(existing.get(2, String.class)))
                throw Problem.conflict("This bank reference was already recorded with different details.");
            return new Id(existing.get(0, UUID.class));
        }
        var last = db.fetchOne("""
                SELECT retry_on, retry_bank_id FROM payroll.rejected_transfer WHERE slip_id = ?::uuid ORDER BY id DESC LIMIT 1
                """, slip.id());
        if (!slip.state().equals("PAID") || last != null && last.get(0) == null)
            throw Problem.conflict("This payment already has a rejection awaiting retry.");
        var sent = last == null ? paid.date("paidOn") : last.get(0, LocalDate.class);
        date(input.on(), sent);
        var amount = slip.slip().sums().net();
        if (amount.signum() <= 0) throw Problem.conflict("This payslip had no payment to reject.");
        var bank = last == null ? paid.link("bankAccountId") : last.get(1, UUID.class);
        var entry = Actor.withModuleRights(() -> posting.transfer(paid, input.on(), bank, amount.negate(), "returned transfer"));
        var id = db.fetchSingle("""
                INSERT INTO payroll.rejected_transfer
                    (company_id, run_id, slip_id, rejected_on, rejection_reference, reason, rejected_by, return_entry_id)
                VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::date, ?, ?, ?::uuid, ?::uuid) RETURNING id
                """, run, slip.id(), input.on(), reference, reason, Actor.current().userId(), entry).get(0, UUID.class);
        history.add(PAYSLIP, slip.id(), "transfer returned");
        return new Id(id);
    }

    @PostMapping("/{transfer}/retry")
    @Transactional
    Id retried(@PathVariable UUID run, @PathVariable UUID transfer, @RequestBody Retry input) {
        var paid = lockPaid(run);
        var current = db.fetchOne("""
                SELECT slip_id, rejected_on, retry_on, retry_bank_id, retry_reference, retry_entry_id FROM payroll.rejected_transfer
                 WHERE run_id = ?::uuid AND id = ?::uuid
                """, run, transfer);
        if (current == null) throw Problem.notFound();
        var slip = slip(run, current.get(0, UUID.class));
        var reference = text(input.reference(), "reference", 200);
        if (current.get(2) != null) {
            if (!Objects.equals(input.on(), current.get(2, LocalDate.class)) || !Objects.equals(input.bankId(), current.get(3, UUID.class))
                    || !reference.equals(current.get(4, String.class)))
                throw Problem.conflict("This retry was already recorded with different details.");
            return new Id(current.get(5, UUID.class));
        }
        date(input.on(), current.get(1, LocalDate.class));
        if (input.bankId() == null) throw Problem.invalidField("bankId", "Choose a bank account.");
        if (db.fetchOne("""
                SELECT 1 FROM payroll.rejected_transfer WHERE slip_id = ?::uuid AND retry_bank_id = ?::uuid AND retry_reference = ? LIMIT 1
                """, slip.id(), input.bankId(), reference) != null) throw Problem.conflict("That bank retry reference is already recorded for this payslip.");
        var entry = Actor.withModuleRights(() -> posting.transfer(paid, input.on(), input.bankId(), slip.slip().sums().net(), "transfer retried"));
        db.execute("""
                UPDATE payroll.rejected_transfer SET retry_on = ?::date, retry_bank_id = ?::uuid, retry_reference = ?,
                    retry_by = ?::uuid, retry_entry_id = ?::uuid WHERE id = ?::uuid
                """, input.on(), input.bankId(), reference, Actor.current().userId(), entry, transfer);
        history.add(PAYSLIP, slip.id(), "transfer paid again");
        return new Id(entry);
    }

    private static void permit() {
        Actor.current().require(Runs.PAY);
        Actor.current().require(Hr.SEE_SALARY);
        Actor.current().require(PAYSLIP + ".view");
    }

    private Rec lockPaid(UUID run) {
        permit();
        var record = records.lock(RUN, run);
        if (!record.is("state", "PAID") || record.archived())
            throw Problem.conflict("Open a paid, active run to reconcile its transfers.");
        return record;
    }

    private Slips.Stored slip(UUID run, UUID id) {
        if (id == null) throw Problem.invalidField("slip", "Choose a payslip.");
        if (!run.equals(records.get(PAYSLIP, id).link("runId"))) throw Problem.notFound();
        return slips.see(id, "Payroll transfer reconciliation");
    }

    private void date(LocalDate on, LocalDate earliest) {
        if (on == null || on.isBefore(earliest) || on.isAfter(companies.get().today()))
            throw Problem.invalidField("on", "Choose a date on or after the previous transfer event and up to today.");
    }

    private static String text(String value, String field, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max)
            throw Problem.invalidField(field, "Enter between 1 and " + max + " characters.");
        return value.strip();
    }
}
