package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.BOOKING;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OnlinePayments;
import com.modulyard.accounting.OnlineSubject;
import com.modulyard.accounting.DocumentPosted;
import com.modulyard.accounting.Settlements;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Deposits, payments, refunds and the invoice of a booking. Every amount is a real document in the books. */
@Component
class BookingMoney implements OnlineSubject {

    static final String PAY = "bookings.payments.record", BILL = "bookings.invoices.create";
    /** What was received for each booking, less what was given back. A reversed receipt does not count. */
    static final String PAID = "(SELECT coalesce(sum(CASE r.kind WHEN 'REFUND' THEN -r.amount ELSE r.amount END), 0) FROM bookings.payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.booking_id = b.id AND r.state = 'POSTED')";

    record Payment(UUID id, String number, LocalDate date, boolean refund, BigDecimal amount, String state, String account) {}
    record Invoice(UUID id, String number, String state, BigDecimal total, BigDecimal balance) {}
    record Account(UUID id, String name) {}
    /** @param left still to pay; @param giveBack paid, but not ours to keep; @param billable the amount for an invoice now, or null */
    record Consent(BigDecimal agreedFee, OffsetDateTime agreedAt, OffsetDateTime waivedAt) {}
    record Overview(BigDecimal price, BigDecimal deposit, BigDecimal depositDue, BigDecimal paid, BigDecimal left, BigDecimal kept, BigDecimal giveBack, List<Payment> payments, Invoice invoice, BigDecimal billable, List<Account> accounts, Consent consent) {}
    record Pay(BigDecimal amount, UUID accountId, String method, String reference, LocalDate date, UUID requestId) {
        Pay(BigDecimal amount, UUID accountId, String method, String reference, LocalDate date) {
            this(amount, accountId, method, reference, date, null);
        }
    }

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Settlements> settlements;
    private final ItemLookup items;
    private final Company.Current companies;
    private final ObjectProvider<OnlinePayments> online;

    BookingMoney(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Settlements> settlements, ItemLookup items, Company.Current companies, ObjectProvider<OnlinePayments> online) {
        this.online = online;
        this.db = db;
        this.records = records;
        this.settlements = settlements;
        this.items = items;
        this.companies = companies;
    }

    BigDecimal paid(UUID booking) { return db.fetchSingle("SELECT " + PAID + " FROM bookings.booking b WHERE b.id = ?::uuid", booking).get(0, BigDecimal.class); }

    /** The live invoice, or null. A draft that was archived does not count. */
    Invoice invoice(Rec r) {
        if (r.get("invoiceId") == null) return null;
        return db.resultQuery("SELECT id, number, state, total, balance FROM accounting.invoice WHERE id = ?::uuid AND archived_at IS NULL", r.link("invoiceId"))
                .fetchOne(i -> new Invoice(i.get(0, UUID.class), i.get(1, String.class), i.get(2, String.class), i.get(3, BigDecimal.class), i.get(4, BigDecimal.class)));
    }

    /** What this booking is worth to us in the end. */
    private static BigDecimal worth(Rec r) {
        if (!List.of("CANCELLED", "NO_SHOW").contains(r.text("state"))) return r.number("price");
        // A deposit that we keep counts towards the fee they agreed to.
        return r.is("state", "NO_SHOW") ? r.number("kept").max(collectableFee(r)) : r.number("kept");
    }

    static BigDecimal collectableFee(Rec r) {
        return r.get("feeWaivedAt") != null || r.get("agreedAt") == null || r.number("noShowFee") == null
                ? BigDecimal.ZERO : r.number("noShowFee").min(r.number("price"));
    }

    Overview overview(Rec r) {
        var paid = paid(r.id());
        var invoice = invoice(r);
        var worth = worth(r);
        var payments = db.resultQuery("SELECT r.id, r.number, r.date, r.kind = 'REFUND', r.amount, r.state, a.name FROM bookings.payment p JOIN accounting.receipt r ON r.id = p.receipt_id JOIN accounting.account a ON a.id = r.account_id WHERE p.booking_id = ?::uuid ORDER BY p.id", r.id())
                .fetch(p -> new Payment(p.get(0, UUID.class), p.get(1, String.class), p.get(2, LocalDate.class), p.get(3, Boolean.class), p.get(4, BigDecimal.class), p.get(5, String.class), p.get(6, String.class)));
        var accounts = !Actor.current().can(PAY) ? List.<Account>of() : db.resultQuery("SELECT id, name FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code").fetch(a -> new Account(a.get(0, UUID.class), a.get(1, String.class)));
        var depositDue = BookingRules.ACTIVE.contains(r.text("state")) ? r.number("deposit").subtract(paid).max(BigDecimal.ZERO) : BigDecimal.ZERO;
        var consent = r.get("agreedAt") == null ? null : new Consent(r.number("noShowFee"), (OffsetDateTime) r.get("agreedAt"), (OffsetDateTime) r.get("feeWaivedAt"));
        return new Overview(r.number("price"), r.number("deposit"), depositDue, paid, worth.subtract(paid).max(BigDecimal.ZERO), r.number("kept"), paid.subtract(worth).max(BigDecimal.ZERO), payments, invoice,
                invoice == null && !BookingRules.ACTIVE.contains(r.text("state")) && worth.signum() > 0 ? worth : null, accounts, consent);
    }

    private void positive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) throw Problem.invalidField("amount", "Enter an amount above zero.");
        if (amount.stripTrailingZeros().scale() > Company.decimals(companies.get().currencyCode())) throw Problem.invalidField("amount", "This has too many decimals.");
    }

    private UUID receipt(Rec r, Pay pay, String kind, List<Map<String, Object>> lines) {
        if (pay.accountId() == null) throw Problem.invalidField("accountId", "Choose where the money " + (kind.equals("REFUND") ? "comes from." : "went."));
        var values = new HashMap<String, Object>();
        values.put("contactId", r.get("contactId"));
        values.put("kind", kind);
        values.put("date", pay.date() == null ? companies.get().today() : pay.date());
        values.put("accountId", pay.accountId());
        values.put("method", pay.method());
        values.put("reference", pay.reference() == null || pay.reference().isBlank() ? r.text("number") : pay.reference());
        values.put("amount", pay.amount());
        values.put("branchId", r.get("branchId"));
        values.put("note", "Booking " + r.text("number"));
        values.put("lines", lines);
        var id = Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
        db.execute("INSERT INTO bookings.payment (company_id, booking_id, receipt_id, request_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), r.id(), id, pay.requestId());
        return id;
    }

    /** The booking lock serializes retries with both payments and refunds. */
    private UUID repeated(Rec r, Pay pay, String kind) {
        if (pay.requestId() == null) return null;
        var old = db.fetchOne("""
                SELECT r.id, r.kind, r.amount, r.account_id, r.method, r.reference, r.date
                  FROM bookings.payment p JOIN accounting.receipt r ON r.id = p.receipt_id
                 WHERE p.booking_id = ?::uuid AND p.request_id = ?::uuid""", r.id(), pay.requestId());
        if (old == null) return null;
        var reference = pay.reference() == null || pay.reference().isBlank() ? r.text("number") : pay.reference().strip();
        if (!kind.equals(old.get(1)) || pay.amount() == null || pay.amount().compareTo(old.get(2, BigDecimal.class)) != 0
                || !java.util.Objects.equals(pay.accountId(), old.get(3)) || !java.util.Objects.equals(pay.method(), old.get(4))
                || !java.util.Objects.equals(reference, old.get(5)) || pay.date() != null && !pay.date().equals(old.get(6, LocalDate.class)))
            throw Problem.conflict("This payment request already recorded different details. Refresh before recording another payment.");
        return old.get(0, UUID.class);
    }

    // ---- on the page of the payment service

    /** What the customer can pay now: the deposit while it is due, and after that the rest. Null when there is nothing. */
    BigDecimal payable(Rec r) {
        if (!online.getObject().ready() || online.getObject().state(key(), r.id()) == OnlinePayments.State.PENDING) return null;
        var paid = paid(r.id());
        var left = worth(r).subtract(paid);
        var deposit = r.is("state", "BOOKED") ? r.number("deposit").subtract(paid) : BigDecimal.ZERO;
        return left.signum() <= 0 ? null : deposit.signum() > 0 ? deposit.min(left) : left;
    }

    /** @param all the whole price at once, also while only the deposit is due */
    OnlinePayments.Ask page(Rec r, String back, boolean all) {
        var amount = payable(r);
        if (amount == null) throw Problem.conflict("There is nothing to pay here at the moment.");
        if (all) amount = worth(r).subtract(paid(r.id()));
        return new OnlinePayments.Ask(key(), r.id(), r.link("contactId"), amount, "Booking " + r.text("number"), db.fetchSingle("SELECT email FROM contacts.contact WHERE id = ?::uuid", r.get("contactId")).get(0, String.class), back, 60, false);
    }

    String open(OnlinePayments.Ask ask) { return online.getObject().start(ask); }

    @Override public String key() { return "booking"; }

    @Override
    public UUID paid(UUID id, Money money) {
        var r = Actor.withModuleRights(() -> records.getObject().lock(com.modulyard.bookings.Bookings.BOOKING, id));
        if (money.amount().compareTo(worth(r).subtract(paid(id))) > 0) return null;
        return pay(r, new Pay(money.amount(), money.account(), "CARD", money.number(), null));
    }

    @Override
    public void refunded(UUID id, UUID receipt, BigDecimal amount) {
        db.execute("INSERT INTO bookings.payment (company_id, booking_id, receipt_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), id, receipt);
    }

    /** Before there is an invoice this is money paid ahead, which the invoice uses later. */
    UUID pay(Rec r, Pay pay) {
        var existing = repeated(r, pay, "PAYMENT");
        if (existing != null) return existing;
        positive(pay.amount());
        var left = worth(r).subtract(paid(r.id()));
        if (pay.amount().compareTo(left) > 0) throw Problem.invalidField("amount", left.signum() <= 0 ? "This booking is paid already." : "Only " + companies.get().money(left) + " is left to pay.");
        var invoice = invoice(r);
        var lines = invoice != null && invoice.state().equals("OPEN") && invoice.balance().signum() > 0
                ? List.<Map<String, Object>>of(new HashMap<>(Map.of("documentId", invoice.id(), "amount", pay.amount().min(invoice.balance())))) : List.<Map<String, Object>>of();
        return receipt(r, pay, "PAYMENT", lines);
    }

    /** Gives back money that no invoice has used. */
    UUID refund(Rec r, Pay pay) {
        var existing = repeated(r, pay, "REFUND");
        if (existing != null) return existing;
        positive(pay.amount());
        var parts = db.fetch("SELECT p.receipt_id FROM bookings.payment p JOIN accounting.receipt r ON r.id = p.receipt_id WHERE p.booking_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 ORDER BY p.id DESC", r.id()).getValues(0, UUID.class);
        var settle = settlements.getObject();
        var free = parts.stream().map(p -> settle.of(p).balance()).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (pay.amount().compareTo(free) > 0) throw Problem.invalidField("amount", free.signum() == 0 ? "There is nothing to give back. Money that an invoice used goes back with a credit note." : "Only " + companies.get().money(free) + " can be given back.");
        // Paid by card: from the same account it goes back through the service, to the same card. The refund appears here once that is done.
        for (var part : parts) {
            var from = db.fetchSingle("SELECT account_id FROM accounting.receipt WHERE id = ?::uuid", part).get(0, UUID.class);
            if (from.equals(pay.accountId()) && settle.of(part).balance().compareTo(pay.amount()) >= 0 && online.getObject().refund(part, pay.amount(), "Booking " + r.text("number"))) return null;
        }
        var id = receipt(r, pay, "REFUND", List.of());
        var rest = pay.amount();
        for (var part : parts) {
            var from = settle.of(part);
            var amount = rest.min(from.balance());
            if (amount.signum() > 0) settle.settle(settle.of(id).id(), from.id(), amount, null, true);
            rest = rest.subtract(amount);
        }
        return id;
    }

    /** A draft invoice for a finished booking, or for the deposit we keep. */
    UUID bill(Rec r) {
        if (BookingRules.ACTIVE.contains(r.text("state"))) throw Problem.conflict("Finish this booking first.");
        if (invoice(r) != null) throw Problem.conflict("This booking has an invoice already.");
        var worth = worth(r);
        if (worth.signum() <= 0) throw Problem.conflict("There is nothing to put on an invoice.");
        var service = db.fetchSingle("SELECT name, item_id FROM bookings.service WHERE id = ?::uuid", r.link("serviceId"));
        boolean kept = !r.is("state", "DONE");
        int people = (Integer) r.get("people");
        var line = new HashMap<String, Object>(Map.of("quantity", 1, "price", worth, "description", (kept ? r.is("state", "NO_SHOW") ? collectableFee(r).compareTo(r.number("kept")) > 0 ? "Fee for not coming: " : "Deposit kept, no-show: " : "Deposit kept, late cancellation: " : "")
                + service.get(0, String.class) + ", " + companies.get().date(r.date("date")) + " " + r.text("time") + (people > 1 ? ", " + people + " people" : "")));
        if (service.get(1) != null) {
            line.put("itemId", service.get(1, UUID.class));
            line.put("taxGroupId", items.get(service.get(1, UUID.class)).taxGroup());
        }
        var values = new HashMap<String, Object>(Map.of("contactId", r.get("contactId"), "date", companies.get().today(), "taxIncluded", true, "reference", r.text("number"), "lines", List.of(line)));
        values.put("branchId", r.get("branchId"));
        var id = Actor.withModuleRights(() -> records.getObject().make(Accounting.INVOICE, values));
        records.getObject().set(BOOKING, r.id(), Map.of("invoiceId", id), "invoice started");
        return id;
    }

    /** The money that was paid ahead now pays the invoice. */
    @EventListener
    void posted(DocumentPosted posted) {
        if (!posted.type().equals(Accounting.INVOICE)) return;
        var settle = settlements.getObject();
        for (var receipt : db.fetch("SELECT p.receipt_id FROM bookings.booking b JOIN bookings.payment p ON p.booking_id = b.id JOIN accounting.receipt r ON r.id = p.receipt_id WHERE b.invoice_id = ?::uuid AND r.state = 'POSTED' AND r.kind = 'PAYMENT' AND r.unused > 0 ORDER BY p.id", posted.id()).getValues(0, UUID.class)) {
            var debt = settle.of(posted.id());
            var paid = settle.of(receipt);
            // Someone may have changed the customer on the draft. That is theirs to settle.
            if (debt == null || !debt.contact().equals(paid.contact())) return;
            var amount = debt.balance().min(paid.balance());
            if (amount.signum() > 0) settle.settle(debt.id(), paid.id(), amount, null, true);
        }
    }
}
