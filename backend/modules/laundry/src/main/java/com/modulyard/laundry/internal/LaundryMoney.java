package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;
import static com.modulyard.laundry.internal.LaundryStore.*;
import static com.modulyard.laundry.internal.LaundryTypes.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
class LaundryMoney {

    record Package(UUID requestId, UUID contactId, UUID rateId, int pieces, LocalDate expiresOn, BigDecimal price, UUID accountId) {}
    record OpenClaim(String tag, String kind, String reason, BigDecimal value) {}
    record Decide(String decision, String reason, BigDecimal amount, UUID accountId) {}

    private final DSLContext db;
    private final LaundryStore store;
    private final Counter counter;
    private final Ledger ledger;
    private final ObjectProvider<Records> records;

    LaundryMoney(DSLContext db, LaundryStore store, Counter counter, Ledger ledger, ObjectProvider<Records> records) {
        this.db = db;
        this.store = store;
        this.counter = counter;
        this.ledger = ledger;
        this.records = records;
    }

    UUID sell(Package sale) {
        Actor.current().require(MONEY);
        store.gate();
        var old = store.request(PREPAID, sale.requestId());
        if (old != null) return store.get(PREPAID, old).id();
        var customer = store.customer(sale.contactId());
        var rate = counter.rate(sale.rateId());
        if (!rate.unit().equals("PIECE")) throw Problem.invalidField("rateId", "Choose a price per piece.");
        if (sale.pieces() < 1 || sale.pieces() > 1000) throw Problem.invalidField("pieces", "Enter 1 to 1000 pieces.");
        if (sale.expiresOn() == null || sale.expiresOn().isBefore(store.today()) || sale.expiresOn().isAfter(store.today().plusYears(5))) throw Problem.invalidField("expiresOn", "Choose an expiry date within five years.");
        var price = store.money("price", sale.price(), true);
        var cash = cash(sale.accountId());
        var title = sale.pieces() + " × " + rate.name() + " · " + Counter.service(rate.service());
        var id = store.make(PREPAID, "name", title, "contactId", customer, "rateId", rate.id(), "originalCount", sale.pieces(), "remaining", sale.pieces(), "expiresOn", sale.expiresOn(), "price", price);
        store.remember(PREPAID, id, sale.requestId());
        var reference = "Laundry package " + id.toString().substring(24);
        var invoice = invoice(customer, reference, "NORMAL", List.of(line(title, price, rate.item(), null)));
        var receipt = store.make(Accounting.RECEIPT, "contactId", customer, "date", store.today(), "accountId", cash, "amount", price, "reference", reference,
                "lines", List.of(with("documentId", invoice, "amount", price)));
        post(Accounting.RECEIPT, receipt);
        store.set(PREPAID, id, "sold and paid", "invoiceId", invoice, "paymentId", receipt);
        return id;
    }

    @EventListener
    void protectLaundryPackage(RecordChanged change) {
        if (!List.of(Accounting.RECEIPT, Accounting.INVOICE).contains(change.type())) return;
        String column = change.type().equals(Accounting.RECEIPT) ? "payment_id" : "invoice_id";
        // A concurrent counter redemption must complete before a linked reversal is accepted.
        var packageRow = db.fetchOne("SELECT id,remaining,original_count FROM laundry.prepaid WHERE " + column + " = ?::uuid LIMIT 1 FOR UPDATE", change.id());
        if (packageRow == null || packageRow.get(1, Integer.class).equals(packageRow.get(2, Integer.class))) return;
        var valid = db.fetchOne("""
                SELECT 1 FROM laundry.prepaid p JOIN accounting.receipt a ON a.id = p.payment_id JOIN accounting.invoice i ON i.id = p.invoice_id
                 WHERE p.id = ?::uuid AND a.state = 'POSTED' AND a.archived_at IS NULL AND i.state IN ('OPEN','PAID') AND i.archived_at IS NULL AND i.balance = 0
                 LIMIT 1""", packageRow.get(0, UUID.class));
        if (valid == null) throw Problem.conflict("This package has been used. Keep its invoice and payment in place.");
    }

    UUID claim(OpenClaim form) {
        Actor.current().require(COUNTER);
        store.gate();
        var piece = store.lock(PIECE, counter.tag(form.tag()));
        var kind = required("kind", form.kind(), 20);
        if (!List.of("LOSS", "DAMAGE").contains(kind)) throw Problem.invalidField("kind", "Choose damage or loss.");
        if (kind.equals("LOSS") && !piece.yes("missing")) throw Problem.invalidField("tag", "Mark this piece missing first.");
        if (db.fetchOne("SELECT 1 FROM laundry.claim WHERE piece_id = ?::uuid LIMIT 1", piece.id()) != null) throw Problem.conflict("This piece already has a claim.");
        var value = store.money("value", form.value() == null ? piece.number("declaredValue") : form.value(), false);
        return store.make(CLAIM, "pieceId", piece.id(), "name", piece.text("tag"), "kind", kind, "reason", required("reason", form.reason(), 2000),
                "openedOn", store.today(), "value", value, "decision", "OPEN");
    }

    void decide(UUID id, Decide form) {
        Actor.current().require(MONEY);
        Actor.current().require(DECIDE);
        store.gate();
        var claim = store.lock(CLAIM, id);
        if (!claim.is("decision", "OPEN")) throw Problem.conflict("This claim has already been decided.");
        var decision = required("decision", form.decision(), 20);
        if (!List.of("DECLINED", "CREDIT", "PAID").contains(decision)) throw Problem.invalidField("decision", "Choose a decision.");
        var reason = required("reason", form.reason(), 2000);
        var piece = store.lock(PIECE, claim.link("pieceId"));
        var order = store.lock(TICKET, piece.link("ticketId"));
        UUID entry = null, credit = null;
        BigDecimal amount = null;
        if (!decision.equals("DECLINED")) {
            if (claim.is("kind", "LOSS") && !piece.yes("missing")) throw Problem.conflict("This piece has been found.");
            amount = store.money("amount", form.amount(), true);
            if (amount.compareTo(claim.number("value")) > 0) throw Problem.invalidField("amount", "The award cannot be more than the claim.");
            var reference = "Laundry claim " + claim.text("name");
            if (decision.equals("CREDIT")) {
                if (db.fetchSingle("SELECT walk_in FROM laundry.ticket WHERE id = ?::uuid", order.id()).get(0, Boolean.class))
                    throw Problem.invalidField("decision", "Record a payout for a walk-in claim.");
                credit = invoice(order.link("contactId"), reference, "CREDIT", List.of(line(reference, amount, null, expense())));
            } else {
                entry = ledger.post(new Ledger.Posting(store.today(), "CASH", reference, new Ledger.Source(CLAIM, id, claim.text("name")),
                        List.of(Ledger.Line.of(expense(), amount), Ledger.Line.of(cash(form.accountId()), amount.negate())), List.of()));
            }
            if (claim.is("kind", "LOSS")) {
                store.set(PIECE, piece.id(), "written off", "writtenOff", true, "place", null, "step", "Written off");
                counter.event(piece.id(), "Written off", reason);
                counter.refresh(order);
            }
        }
        store.set(CLAIM, id, "claim decided", "decision", decision, "decisionNote", reason, "award", amount, "decidedOn", store.today(), "entryId", entry, "creditId", credit);
    }

    private UUID expense() { return ledger.accountOrAdd("LAUNDRY_CLAIMS", "6955", "Laundry claims", "EXPENSE"); }

    UUID cash(UUID id) {
        if (id == null || db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND currency IS NULL AND archived_at IS NULL LIMIT 1", id) == null)
            throw Problem.invalidField("accountId", "Choose a cash or bank account in the company currency.");
        return id;
    }

    static Map<String, Object> line(String description, BigDecimal amount, UUID item, UUID account) {
        return with("description", description, "price", amount, "quantity", BigDecimal.ONE, "itemId", item, "accountId", account);
    }

    UUID invoice(UUID contact, String reference, String kind, List<Map<String, Object>> lines) {
        var id = store.make(Accounting.INVOICE, "contactId", contact, "date", store.today(), "kind", kind, "reference", reference, "taxIncluded", true, "lines", lines);
        post(Accounting.INVOICE, id);
        return id;
    }

    private void post(String type, UUID id) {
        Actor.withModuleRights(() -> { records.getObject().act(type, id, "post"); return null; });
    }
}
