package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.*;

import com.modulyard.accounting.Ledger;
import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OrderLinks;
import com.modulyard.accounting.Settlements;
import com.modulyard.platform.Actor;
import com.modulyard.platform.CashOnDelivery;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Posts confirmed courier movements using Accounting's journal and bank matching workflows. */
@RestController
@RequestMapping("/api/delivery")
class CourierAccounts {
    static final String POST = "delivery.accounts.post";
    record Bank(UUID id, String name, boolean cash) {}
    record Posting(UUID bankId, int version, Map<UUID, BigDecimal> allocations) {}
    record Posted(UUID id) {}
    /** @param own for a sale of our own, not of a merchant; @param byHand the payment was written down before, so nothing is booked; @param receipt the payment that was booked */
    record Allocation(UUID job, String number, UUID contact, BigDecimal amount, boolean own, boolean byHand, UUID receipt) {}
    record Deposit(List<Allocation> parcels, BigDecimal remaining, UUID entry, boolean reconciled, boolean booked) {}
    record StatementLine(String kind, UUID id, String number, LocalDate date, BigDecimal cash, BigDecimal charges, BigDecimal net, UUID entry, boolean reconciled) {}

    private final DSLContext db;
    private final Records records;
    private final Ledger ledger;
    private final Company.Current companies;
    private final Settlements settlements;
    private final ObjectProvider<CashOnDelivery> sellers;

    CourierAccounts(DSLContext db, Records records, Ledger ledger, Company.Current companies, Settlements settlements, ObjectProvider<CashOnDelivery> sellers) {
        this.settlements = settlements;
        this.sellers = sellers;
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.companies = companies;
    }

    private static void mayPost() {
        if (Actor.current().require(POST) != Scope.ALL) throw Problem.notAllowed("Posting needs company-wide courier settlement access.");
    }

    @GetMapping("/accounts/banks")
    @Transactional(readOnly = true)
    public List<Bank> banks() {
        mayPost();
        return db.resultQuery("SELECT id, name, kind = 'CASH' FROM accounting.account WHERE kind IN ('BANK', 'CASH') AND currency IS NULL AND archived_at IS NULL ORDER BY code")
                .fetch(r -> new Bank(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class)));
    }

    @GetMapping("/accounts/{kind}/{id}/eligible")
    @Transactional(readOnly = true)
    public boolean eligible(@PathVariable String kind, @PathVariable UUID id) {
        mayPost();
        var merchant = switch (kind) {
            case "payouts" -> records.get(PAYOUT, id).link("merchantId");
            case "claims" -> records.get(JOB, records.get(CLAIM, id).link("jobId")).link("merchantId");
            default -> throw Problem.notFound();
        };
        return inBooks(db, merchant);
    }

    private UUID bank(UUID id) {
        if (id == null || db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND currency IS NULL AND archived_at IS NULL LIMIT 1", id) == null)
            throw Problem.invalidField("bankId", "Choose an active bank account in the company currency.");
        return id;
    }

    /** Our own money may also go into the cash box. */
    private UUID till(UUID id) {
        if (id == null || db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind IN ('BANK', 'CASH') AND currency IS NULL AND archived_at IS NULL LIMIT 1", id) == null)
            throw Problem.invalidField("bankId", "Choose where the money is now: a bank or cash account in the company currency.");
        return id;
    }

    private UUID merchantLiability() { return ledger.accountOrAdd("COURIER_CASH_OWED", "2170", "Courier cash owed to merchants", "CURRENT_LIABILITY"); }

    private UUID post(Rec r, String type, String journal, String description, List<Ledger.Line> lines) {
        return ledger.post(new Ledger.Posting(companies.get().today(), journal, description + " " + r.text("number"),
                new Ledger.Source(type, r.id(), r.text("number")), lines, List.of()));
    }

    private static final String RECONCILED = """
            EXISTS (SELECT 1 FROM accounting.bank_line b WHERE b.entry_id = %s AND b.state = 'MATCHED')
            AND NOT EXISTS (SELECT 1 FROM accounting.entry e WHERE e.reverses_id = %s)
            """;

    private static String reconciled(String field) { return RECONCILED.formatted(field, field); }

    @GetMapping("/handovers/{id}/deposit")
    @Transactional(readOnly = true)
    public Deposit deposit(@PathVariable UUID id) {
        mayPost();
        return depositOf(records.get(HANDOVER, id));
    }

    private Deposit depositOf(Rec handover) {
        var entry = handover.link("entryId");
        if (entry != null || handover.get("bookedOn") != null) {
            var used = db.resultQuery("""
                    SELECT a.job_id, j.number, coalesce(m.contact_id, j.contact_id), a.amount, m.id IS NULL, m.id IS NULL AND a.receipt_id IS NULL, a.receipt_id FROM delivery.deposit_allocation a
                      JOIN delivery.job j ON j.id = a.job_id LEFT JOIN delivery.merchant m ON m.id = j.merchant_id
                     WHERE a.handover_id = ?::uuid ORDER BY j.number
                    """, handover.id()).fetch(r -> new Allocation(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, BigDecimal.class), r.get(4, Boolean.class), r.get(5, Boolean.class), r.get(6, UUID.class)));
            var matched = entry != null && db.fetchSingle("SELECT " + reconciled("e.id") + " FROM accounting.entry e WHERE e.id = ?::uuid", entry).get(0, Boolean.class);
            return new Deposit(used, BigDecimal.ZERO, entry, matched, true);
        }
        if (!handover.is("state", "DONE")) return new Deposit(List.of(), handover.number("amount"), null, false, false);
        var remaining = handover.number("amount");
        var parcels = new ArrayList<Allocation>();
        for (var r : db.fetch("""
                SELECT j.id, j.number, coalesce(m.contact_id, j.contact_id), least(sum(e.amount), j.cash_collected) -
                       coalesce((SELECT sum(a.amount) FROM delivery.deposit_allocation a WHERE a.job_id = j.id), 0) AS available, m.id IS NULL, j.source_type, j.source_id
                  FROM delivery.cash_entry e JOIN delivery.job j ON j.id = e.job_id LEFT JOIN delivery.merchant m ON m.id = j.merchant_id
                 WHERE e.driver_id = ?::uuid AND e.kind = 'COLLECTED' AND j.state = 'DONE' AND (m.settle_in_books OR j.merchant_id IS NULL AND j.contact_id IS NOT NULL AND NOT j.cash_by_hand)
                   AND e.saved_at <= (SELECT max(h.saved_at) FROM delivery.cash_entry h WHERE h.handover_id = ?::uuid)
                 GROUP BY j.id, j.number, m.id, m.contact_id ORDER BY min(e.saved_at), j.id
                """, handover.link("driverId"), handover.id())) {
            var allocation = r.get(3, BigDecimal.class).min(remaining);
            if (allocation.signum() <= 0) continue;
            parcels.add(new Allocation(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), allocation, r.get(4, Boolean.class), r.get(4, Boolean.class) && settled(r.get(5, String.class), r.get(6, UUID.class)), null));
            remaining = remaining.subtract(allocation);
            if (remaining.signum() == 0) break;
        }
        return new Deposit(parcels, remaining, null, false, false);
    }

    /** The sales order behind a job, or null. */
    private UUID orderOf(String type, UUID source) {
        if (source == null) return null;
        if (type.equals(Sources.ORDER)) return source;
        var row = db.fetchOne("SELECT order_id FROM accounting.order_link WHERE document_id = ?::uuid AND order_type = ? LIMIT 1", source, Sources.ORDER);
        return row == null ? null : row.get(0, UUID.class);
    }

    private List<org.jooq.Record> invoices(UUID order) {
        return order == null ? List.of() : List.copyOf(db.fetch("""
                SELECT i.id, i.state FROM accounting.invoice i WHERE i.kind = 'NORMAL' AND i.state <> 'DRAFT' AND i.archived_at IS NULL
                   AND i.id IN (SELECT document_id FROM accounting.order_link WHERE order_id = ?::uuid AND way = ?) ORDER BY i.id""", order, OrderLinks.BILLED));
    }

    /** Somebody wrote the payment on the invoice or the web order already. */
    private boolean settled(String type, UUID source) {
        if (source == null) return false;
        if (sellers.stream().anyMatch(s -> s.settled(type, source))) return true;
        var bills = invoices(orderOf(type, source));
        return !bills.isEmpty() && bills.stream().allMatch(b -> b.get(1, String.class).equals("PAID"));
    }

    /** Pays the invoices of the order. What is more, or comes before the invoice, stays as money the customer paid ahead. */
    private UUID receive(Allocation part, UUID account) {
        var job = db.fetchSingle("SELECT source_type, source_id FROM delivery.job WHERE id = ?::uuid", part.job());
        var type = job.get(0, String.class);
        var source = job.get(1, UUID.class);
        return Actor.withModuleRights(() -> {
            if (source != null) for (var seller : sellers.stream().toList()) {
                var receipt = seller.received(type, source, part.amount(), account);
                if (receipt != null) return receipt;
            }
            var lines = new ArrayList<Map<String, Object>>();
            var left = part.amount();
            for (var bill : invoices(orderOf(type, source))) {
                var open = settlements.of(bill.get(0, UUID.class));
                if (open == null || open.currency() != null || !open.contact().equals(part.contact())) continue;
                var some = open.balance().min(left);
                if (some.signum() <= 0) continue;
                lines.add(Map.of("documentId", open.sourceId(), "amount", some));
                left = left.subtract(some);
            }
            var values = new HashMap<String, Object>(Map.of("contactId", part.contact(), "kind", "PAYMENT", "date", companies.get().today(), "accountId", account, "method", "CASH", "reference", part.number(), "amount", part.amount(), "lines", lines));
            values.put("note", "Paid at the door, " + part.number());
            var made = records.create(Accounting.RECEIPT, values);
            records.act(Accounting.RECEIPT, made, "post");
            return made;
        });
    }

    @PostMapping("/handovers/{id}/deposit")
    @Transactional
    public Posted postDeposit(@PathVariable UUID id, @RequestBody Posting ask) {
        mayPost();
        var handover = records.lock(HANDOVER, id);
        if (!handover.is("state", "DONE") || handover.archived()) throw Problem.conflict("Only a completed handover can be deposited.");
        if (handover.link("entryId") != null || handover.get("bookedOn") != null) return new Posted(handover.link("entryId"));
        db.fetchOne("SELECT id FROM delivery.driver WHERE id = ?::uuid FOR UPDATE", handover.link("driverId"));
        var deposit = depositOf(handover);
        if (deposit.remaining().signum() != 0)
            throw Problem.conflict("This handover is not fully covered by cash that waits to be booked.");
        if (ask.allocations() != null && (ask.allocations().size() != deposit.parcels().size()
                || deposit.parcels().stream().anyMatch(p -> ask.allocations().get(p.job()) == null || p.amount().compareTo(ask.allocations().get(p.job())) != 0)))
            throw Problem.conflict("The deposit allocation changed. Reload the handover before posting.");
        var theirs = deposit.parcels().stream().filter(p -> !p.own()).toList();
        var account = deposit.parcels().stream().allMatch(Allocation::byHand) ? null : theirs.isEmpty() ? till(ask.bankId()) : bank(ask.bankId());
        UUID entry = null;
        if (!theirs.isEmpty()) {
            var lines = new ArrayList<Ledger.Line>();
            lines.add(Ledger.Line.of(account, theirs.stream().map(Allocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add)));
            var liability = merchantLiability();
            for (var part : theirs) lines.add(Ledger.Line.of(liability, part.amount().negate()).contact(part.contact(), null).about(part.number(), null));
            entry = post(handover, HANDOVER, "CASH", "Courier cash deposit", lines);
        }
        for (var part : deposit.parcels()) db.execute("""
                INSERT INTO delivery.deposit_allocation (company_id, handover_id, job_id, amount, receipt_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::uuid)
                """, Actor.current().requireCompany(), id, part.job(), part.amount(), part.own() && !part.byHand() ? receive(part, account) : null);
        var values = new HashMap<String, Object>(Map.of("bookedOn", companies.get().today()));
        values.put("entryId", entry);
        records.set(HANDOVER, id, values, "posted to accounting");
        return new Posted(entry);
    }

    @PostMapping("/payouts/{id}/post")
    @Transactional
    public Posted postPayout(@PathVariable UUID id, @RequestBody Posting ask) {
        mayPost();
        var payout = records.lock(PAYOUT, id);
        if (payout.link("entryId") != null) return new Posted(payout.link("entryId"));
        if (!payout.is("state", "DRAFT") || payout.archived()) throw Problem.conflict("Only a draft payout can be posted.");
        if (payout.version() != ask.version()) throw Problem.conflict("The payout changed. Refresh it before posting.");
        var merchant = records.lock(MERCHANT, payout.link("merchantId"));
        if (!merchant.yes("settleInBooks")) throw Problem.conflict("Enable Accounting settlements on the merchant first.");
        var parcels = payout.lines("lines");
        if (parcels.isEmpty()) throw Problem.conflict("There is nothing on this payout.");
        for (var parcel : parcels.stream().sorted(java.util.Comparator.comparing(p -> (UUID) p.get("jobId"))).toList()) {
            var job = records.lock(JOB, (UUID) parcel.get("jobId"));
            var settled = db.fetchSingle("""
                    SELECT coalesce(sum(l.cash), 0) FROM delivery.payout_line l JOIN delivery.payout p ON p.id = l.parent_id
                     WHERE l.job_id = ?::uuid AND p.state = 'PAID'
                    """, job.id()).get(0, BigDecimal.class);
            var expected = job.number("cashCollected");
            if (expected.subtract(settled).compareTo((BigDecimal) parcel.get("cash")) != 0)
                throw Problem.conflict("The cash on " + job.text("number") + " changed. Work out the payout again.");
            var funding = db.fetch("""
                    SELECT a.amount FROM delivery.deposit_allocation a JOIN delivery.handover h ON h.id = a.handover_id
                      JOIN accounting.bank_line b ON b.entry_id = h.entry_id AND b.state = 'MATCHED'
                     WHERE a.job_id = ?::uuid AND NOT EXISTS (SELECT 1 FROM accounting.entry rev WHERE rev.reverses_id = h.entry_id)
                     FOR SHARE OF b
                    """, job.id()).getValues(0, BigDecimal.class).stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (funding.compareTo(expected) < 0)
                throw Problem.conflict("Reconcile the deposited cash for " + job.text("number") + " in Bank before posting this payout.");
        }
        var lines = new ArrayList<Ledger.Line>();
        var contact = merchant.link("contactId");
        var net = payout.number("net");
        if (payout.number("cash").signum() != 0) lines.add(Ledger.Line.of(merchantLiability(), payout.number("cash")).contact(contact, null));
        if (payout.number("charges").signum() != 0) lines.add(Ledger.Line.of(ledger.accountOrAdd("COURIER_FEES", "4070", "Courier service fees", "INCOME"), payout.number("charges").negate()).contact(contact, null));
        if (net.signum() > 0) lines.add(Ledger.Line.of(bank(ask.bankId()), net.negate()));
        if (net.signum() < 0) lines.add(Ledger.Line.of(ledger.account("RECEIVABLE"), net.negate()).contact(contact, companies.get().today()));
        if (lines.isEmpty()) {
            records.set(PAYOUT, id, Map.of("state", "PAID", "paidOn", companies.get().today()), "closed zero-value payout");
            return new Posted(null);
        }
        var entry = post(payout, PAYOUT, net.signum() > 0 ? "CASH" : "GENERAL", "Merchant payout", lines);
        records.set(PAYOUT, id, Map.of("entryId", entry, "state", "PAID", "paidOn", companies.get().today()), "merchant payout posted");
        return new Posted(entry);
    }

    @PostMapping("/claims/{id}/post")
    @Transactional
    public Posted postClaim(@PathVariable UUID id, @RequestBody Posting ask) {
        mayPost();
        var claim = records.lock(CLAIM, id);
        if (claim.link("entryId") != null) return new Posted(claim.link("entryId"));
        if (!claim.is("state", "ACCEPTED") || claim.archived() || claim.version() != ask.version())
            throw Problem.conflict("Refresh and choose an accepted claim.");
        var job = records.get(JOB, claim.link("jobId"));
        if (job.link("merchantId") == null) throw Problem.conflict("This claim is not for a merchant parcel.");
        var merchant = records.get(MERCHANT, job.link("merchantId"));
        if (!merchant.yes("settleInBooks")) throw Problem.conflict("Enable Accounting settlements on the merchant first.");
        var cost = ledger.accountOrAdd("COURIER_CLAIMS", "6070", "Courier claim compensation", "EXPENSE");
        var entry = post(claim, CLAIM, "CASH", "Merchant claim payment", List.of(
                Ledger.Line.of(cost, claim.number("agreed")).contact(merchant.link("contactId"), null),
                Ledger.Line.of(bank(ask.bankId()), claim.number("agreed").negate())));
        records.set(CLAIM, id, Map.of("entryId", entry, "state", "PAID"), "merchant claim payment posted");
        return new Posted(entry);
    }

    @GetMapping("/merchants/{id}/statement")
    @Transactional(readOnly = true)
    public List<StatementLine> statement(@PathVariable UUID id) {
        records.get(MERCHANT, id);
        if (!Actor.current().can("accounting.entry.view")) throw Problem.notAllowed("Account entry access is needed to see this statement.");
        return db.resultQuery("""
                SELECT 'DEPOSIT', h.id, h.number, e.date, sum(a.amount), 0, sum(a.amount), h.entry_id, %s
                  FROM delivery.deposit_allocation a JOIN delivery.handover h ON h.id = a.handover_id
                  JOIN delivery.job j ON j.id = a.job_id JOIN accounting.entry e ON e.id = h.entry_id
                 WHERE j.merchant_id = ?::uuid GROUP BY h.id, e.id
                UNION ALL
                SELECT 'PAYOUT', p.id, p.number, p.paid_on, p.cash, p.charges, p.net, p.entry_id, %s
                  FROM delivery.payout p WHERE p.merchant_id = ?::uuid AND p.state = 'PAID'
                UNION ALL
                SELECT 'CLAIM', c.id, c.number, e.date, 0, 0, c.agreed, c.entry_id, %s
                  FROM delivery.claim c JOIN delivery.job j ON j.id = c.job_id JOIN accounting.entry e ON e.id = c.entry_id
                 WHERE j.merchant_id = ?::uuid AND c.state = 'PAID'
                ORDER BY 4 DESC, 2 DESC LIMIT 100
                """.formatted(reconciled("h.entry_id"), reconciled("p.entry_id"), reconciled("c.entry_id")), id, id, id)
                .fetch(r -> new StatementLine(r.get(0, String.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, LocalDate.class),
                        r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, UUID.class), r.get(8, Boolean.class)));
    }

    static boolean inBooks(DSLContext db, UUID merchant) {
        return merchant != null && db.fetchOne("SELECT 1 FROM delivery.merchant WHERE id = ?::uuid AND settle_in_books LIMIT 1", merchant) != null;
    }
}
