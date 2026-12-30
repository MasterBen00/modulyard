package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.pharmacy.internal.Care.blank;
import static com.modulyard.pharmacy.internal.Care.with;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.ItemAccounts;
import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What insurers owe for what was handed out: collected on a claim, and then on one invoice. */
@Component
class Claims {

    record Line(UUID fill, String number, LocalDate date, String patient, String member, String prescription, BigDecimal total, BigDecimal amount, String refusedWhy) {}
    /** @param patientPays the patient gets the amount on the bill instead */
    record Refuse(UUID fill, String why, boolean patientPays) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Numbers numbers;
    private final Company.Current companies;
    private final RunningBills bills;
    private final ObjectProvider<ItemAccounts> accounts;

    Claims(DSLContext db, ObjectProvider<Records> records, Numbers numbers, Company.Current companies, RunningBills bills, ObjectProvider<ItemAccounts> accounts) {
        this.db = db;
        this.records = records;
        this.numbers = numbers;
        this.companies = companies;
        this.bills = bills;
        this.accounts = accounts;
    }

    /** Everything that was handed out until this day and is on no claim. */
    UUID collect(UUID plan, LocalDate until) {
        if (plan == null) throw Problem.invalidField("planId", "Choose who pays.");
        if (until == null || until.isAfter(companies.get().today())) throw Problem.invalidField("until", "Choose a day until today.");
        if (db.fetchOne("SELECT 1 FROM pharmacy.plan WHERE id = ?::uuid FOR UPDATE", plan) == null) throw Problem.notFound();
        if (db.fetchOne("SELECT 1 FROM pharmacy.claim WHERE plan_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL LIMIT 1", plan) != null) throw Problem.conflict("There is an open claim for this insurer. Send it or cancel it first.");
        var fills = db.fetch("SELECT id FROM pharmacy.fill WHERE plan_id = ?::uuid AND claim_id IS NULL AND state = 'GIVEN' AND plan_pays > 0 AND archived_at IS NULL AND date <= ?::date AND refused_why IS NULL ORDER BY id FOR UPDATE", plan, until).getValues(0, UUID.class);
        if (fills.isEmpty()) throw Problem.conflict("Nothing waits to be claimed until this day.");
        var id = Actor.withModuleRights(() -> records.getObject().make(CLAIM, with("number", numbers.next("CLA", companies.get().today()), "planId", plan, "until", until, "state", "OPEN")));
        db.execute("UPDATE pharmacy.fill SET claim_id = ?::uuid WHERE id = ANY(?::uuid[])", id, fills.toArray(UUID[]::new));
        count(id);
        return id;
    }
    private void count(UUID claim) {
        var sum = db.fetchSingle("SELECT coalesce(sum(plan_pays), 0), count(*) FROM pharmacy.fill WHERE claim_id = ?::uuid", claim);
        records.getObject().set(CLAIM, claim, with("total", sum.get(0, BigDecimal.class), "fills", sum.get(1, Integer.class)), "counted");
    }
    List<Line> lines(UUID claim) {
        return db.fetch("SELECT f.id, f.number, f.date, p.name, p.member_number, r.number || coalesce(', ' || r.outside_number, ''), f.total, f.plan_pays, f.refused_why FROM pharmacy.fill f JOIN pharmacy.patient p ON p.id = f.patient_id JOIN pharmacy.prescription r ON r.id = f.prescription_id WHERE f.claim_id = ?::uuid ORDER BY f.date, f.number", claim)
                .map(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, String.class)));
    }
    private UUID invoice(Rec claim, String kind, List<Map<String, Object>> lines) {
        var to = db.fetchSingle("SELECT contact_id FROM pharmacy.plan WHERE id = ?::uuid", claim.link("planId")).get(0);
        return Actor.withModuleRights(() -> records.getObject().make(Accounting.INVOICE, with("contactId", to, "date", companies.get().today(), "taxIncluded", true, "reference", claim.text("number"), "kind", kind, "lines", lines)));
    }
    private Map<String, Object> line(String text, BigDecimal amount) { return with("description", text, "quantity", BigDecimal.ONE, "price", amount, "accountId", accounts.getObject().sales(null)); }
    /** The invoice names numbers and no medicines. */
    void send(Rec claim) {
        if (!claim.is("state", "OPEN")) throw Problem.conflict("This claim is not open.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : lines(claim.id())) lines.add(line(l.number() + ", member " + (l.member() == null ? "unknown" : l.member()) + ", " + companies.get().date(l.date()), l.amount()));
        if (lines.isEmpty()) throw Problem.conflict("Nothing is left on this claim.");
        records.getObject().set(CLAIM, claim.id(), with("state", "SENT", "sentAt", OffsetDateTime.now(), "invoiceId", invoice(claim, "NORMAL", lines)), "sent, and an invoice was started");
    }
    void cancel(Rec claim) {
        if (!claim.is("state", "OPEN")) throw Problem.conflict("This claim was sent. Write a credit note for its invoice instead.");
        db.execute("UPDATE pharmacy.fill SET claim_id = NULL WHERE claim_id = ?::uuid", claim.id());
        records.getObject().set(CLAIM, claim.id(), with("state", "CANCELLED", "total", BigDecimal.ZERO, "fills", 0), "cancelled");
    }
    void refuse(Rec claim, Refuse r) {
        if (claim.is("state", "CANCELLED")) throw Problem.conflict("This claim was cancelled.");
        if (blank(r.why()) == null || r.why().length() > 500) throw Problem.invalidField("why", "Write down what the insurer said.");
        var f = db.fetchOne("SELECT number, plan_pays, refused_why FROM pharmacy.fill WHERE id = ?::uuid AND claim_id = ?::uuid FOR UPDATE", r.fill(), claim.id());
        if (f == null) throw Problem.notFound();
        if (f.get(2) != null) throw Problem.conflict("This was refused already.");
        var amount = f.get(1, BigDecimal.class);
        if (claim.is("state", "SENT")) {
            invoice(claim, "CREDIT", List.of(line(f.get(0) + ", not paid by the insurer", amount)));
            db.execute("UPDATE pharmacy.fill SET refused_why = ? WHERE id = ?::uuid", r.why().strip(), r.fill());
        } else {
            db.execute("UPDATE pharmacy.fill SET refused_why = ?, claim_id = NULL WHERE id = ?::uuid", r.why().strip(), r.fill());
            count(claim.id());
        }
        if (r.patientPays()) bills.charge(FILL, r.fill(), Charge.of("refused", "Part that the insurer did not pay", companies.get().today(), amount));
    }
}
