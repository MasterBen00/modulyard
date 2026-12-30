package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends an amount to the card reader of a till and hears how it ended. What the reader took is written down before the sale is, so a payment
 * without a receipt is always found. Money goes back to a card only for a return that was saved, or for a payment that never got a receipt.
 */
@Component
class CardPayments implements Connections.Listener {

    private static final String REFUND = "pos card refund ";

    record Ask(UUID key, UUID billKey, UUID shiftId, UUID methodId, BigDecimal amount) {}
    /** @param state WAITING, PAID, FAILED or CANCELLED */
    record View(UUID id, UUID methodId, String state, BigDecimal amount, String reference, String problem) {}
    record Reader(String id, String name, boolean online) {}
    record TillReader(UUID id, String name, String reader, String readerName) {}
    record Setup(boolean ready, List<Reader> readers, String problem, List<TillReader> tills, List<MethodChoice> methods) {}
    record MethodChoice(UUID id, String name, boolean onReader) {}
    record Choice(String reader) {}
    record Back(String reference, BigDecimal left) {}

    private record One(UUID id, UUID methodId, String state, BigDecimal amount, String currency, String reference, String problem, String reader, UUID saleId, String name) {
        View view() { return new View(id, methodId, state, amount, reference, problem); }
    }

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Connections> connections;
    private final Company.Current companies;

    CardPayments(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, ObjectProvider<Connections> connections, Company.Current companies) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.connections = connections;
        this.companies = companies;
    }

    /** The service may take seconds to answer, so nothing is locked while we wait for it. */
    private <T> T saved(Supplier<T> work) { return Actor.withModuleRights(() -> transaction.execute(t -> work.get())); }

    private Map<String, Object> service(String operation, Map<String, Object> data) { return connections.getObject().ask(Connector.Kind.TERMINAL, operation, data); }

    boolean ready() { return connections.getObject().ready(Connector.Kind.TERMINAL); }

    private One one(UUID id) {
        var found = db.resultQuery("SELECT id, method_id, state, amount, currency, reference, problem, reader, sale_id, name FROM pos.card_payment WHERE id = ?::uuid AND refund_of_id IS NULL", id).fetchOne(r -> new One(r.get(0, UUID.class), r.get(1, UUID.class),
                r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, UUID.class), r.get(9, String.class)));
        if (found == null) throw Problem.notFound();
        return found;
    }

    private Map<String, Object> about(One p) { return Map.of("id", p.reference(), "reader", p.reader()); }

    View start(Ask a) {
        if (a.key() == null || a.shiftId() == null || a.methodId() == null) throw Problem.invalid("Something is missing. Open the payment again.");
        var known = saved(() -> db.fetchOne("SELECT id FROM pos.card_payment WHERE client_key = ?", a.key().toString()));
        if (known != null) return look(known.get(0, UUID.class));
        if (!ready()) throw Problem.conflict("No card reader is connected. Take the payment on the machine by hand.");
        // A payment that somebody left halfway would keep the reader busy, or be paid by the next customer.
        for (var left : saved(() -> db.fetch("SELECT p.id FROM pos.card_payment p JOIN pos.shift s ON s.till_id = p.till_id WHERE s.id = ?::uuid AND p.state = 'WAITING' AND p.refund_of_id IS NULL", a.shiftId()).getValues(0, UUID.class))) cancel(left);
        var id = saved(() -> {
            var shift = records.getObject().get(SHIFT, a.shiftId());
            if (!shift.is("state", "OPEN")) throw Problem.conflict("This shift is closed. Open the till again.");
            var till = records.getObject().get(TILL, shift.link("tillId"));
            var method = records.getObject().get(METHOD, a.methodId());
            if (till.text("reader") == null || !Boolean.TRUE.equals(method.get("onReader"))) throw Problem.invalid("This till has no card reader for " + method.text("name") + ".");
            var company = companies.get();
            if (a.amount() == null || a.amount().signum() <= 0 || a.amount().stripTrailingZeros().scale() > Company.decimals(company.currencyCode())) throw Problem.invalidField("amount", "Enter an amount.");
            var values = new HashMap<String, Object>(Map.of("clientKey", a.key().toString(), "name", till.text("code") + " " + company.money(a.amount()), "tillId", till.id(), "shiftId", shift.id(), "methodId", method.id(), "reader", till.text("reader"),
                    "amount", a.amount(), "currency", company.currencyCode(), "askedAt", OffsetDateTime.now()));
            values.put("state", "WAITING");
            values.put("settled", false);
            values.put("readerName", till.text("readerName"));
            values.put("billKey", a.billKey() == null ? null : a.billKey().toString());
            return records.getObject().make(CARD_PAYMENT, values);
        });
        return show(id);
    }

    /** Puts it on the reader, also again after a card was refused. */
    View show(UUID id) {
        var p = saved(() -> one(id));
        if (List.of("PAID", "CANCELLED").contains(p.state())) return p.view();
        try {
            if (p.reference() == null) {
                var made = String.valueOf(service("prepare", Map.of("amount", p.amount().toPlainString(), "currency", p.currency(), "text", p.name(), "reference", p.id().toString())).get("id"));
                saved(() -> { records.getObject().set(CARD_PAYMENT, id, Map.of("reference", made), "sent to the card reader"); return null; });
            }
            var now = saved(() -> one(id));
            service("show", about(now));
        } catch (Problem no) {
            // Without an answer the reader may show it all the same, so it is looked at before anybody pays in another way.
            var after = saved(() -> one(id));
            if (after.reference() == null) return end(id, "FAILED", no.getMessage());
            var seen = look(id);
            return seen.state().equals("FAILED") ? end(id, "FAILED", no.getMessage()) : seen;
        }
        saved(() -> { if (!one(id).state().equals("WAITING")) state(id, "WAITING", null); return null; });
        return look(id);
    }

    View look(UUID id) {
        var p = saved(() -> one(id));
        if (p.reference() == null || List.of("PAID", "CANCELLED").contains(p.state())) return p.view();
        return heard(p, service("look", about(p)));
    }

    View cancel(UUID id) {
        var p = saved(() -> one(id));
        if (List.of("PAID", "CANCELLED").contains(p.state())) return p.view();
        if (p.reference() == null) return end(id, "CANCELLED", null);
        return heard(p, service("cancel", about(p)));
    }

    private View heard(One p, Map<String, Object> said) {
        var state = String.valueOf(said.get("state"));
        if (state.equals("PAID") && (new BigDecimal(String.valueOf(said.get("amount"))).compareTo(p.amount()) != 0 || !p.currency().equals(said.get("currency"))))
            throw Problem.conflict("The card reader took " + said.get("amount") + " " + said.get("currency") + " instead of " + p.amount().toPlainString() + " " + p.currency() + ". Give it back in your account at the card service.");
        return end(p.id(), state, said.get("problem") == null ? null : String.valueOf(said.get("problem")));
    }

    private View end(UUID id, String state, String problem) {
        return saved(() -> {
            db.execute("SELECT 1 FROM pos.card_payment WHERE id = ?::uuid FOR UPDATE", id);
            var now = one(id);
            // Paid stays paid, whatever a slower answer says.
            if (now.state().equals("PAID") || now.state().equals(state) && java.util.Objects.equals(now.problem(), problem)) return now.view();
            state(id, state, problem);
            return one(id).view();
        });
    }

    private void state(UUID id, String state, String problem) {
        var values = new HashMap<String, Object>(Map.of("state", state));
        values.put("problem", problem);
        records.getObject().set(CARD_PAYMENT, id, values, switch (state) { case "PAID" -> "paid"; case "FAILED" -> "not paid"; case "CANCELLED" -> "cancelled"; default -> "asked again"; });
    }

    /** What was paid for a bill already, or is still being paid, for a till that was closed halfway. */
    List<View> of(UUID bill) {
        return saved(() -> db.fetch("""
                SELECT p.id FROM pos.card_payment p WHERE p.bill_key = ? AND p.refund_of_id IS NULL AND p.sale_id IS NULL AND p.state IN ('WAITING', 'PAID')
                   AND NOT EXISTS (SELECT 1 FROM pos.card_payment b WHERE b.refund_of_id = p.id AND b.state <> 'FAILED') ORDER BY p.asked_at""", bill.toString()).map(r -> one(r.get(0, UUID.class)).view()));
    }

    // ---- with the sale, in its transaction

    /** A reference that the cashier typed belongs to no payment here, and that is fine. */
    UUID forSale(String reference, BigDecimal amount) {
        if (reference == null) return null;
        var row = db.fetchOne("SELECT id, amount, sale_id, state FROM pos.card_payment WHERE reference = ? AND refund_of_id IS NULL FOR UPDATE", reference);
        if (row == null) return null;
        if (row.get(2) != null) throw Problem.conflict("This card payment belongs to another receipt.");
        if (!"PAID".equals(row.get(3, String.class))) throw Problem.conflict("This card payment did not go through.");
        if (row.get(1, BigDecimal.class).compareTo(amount) != 0) throw Problem.conflict("The card paid another amount.");
        if (left(row.get(0, UUID.class)).compareTo(amount) != 0) throw Problem.conflict("This card payment was given back.");
        return row.get(0, UUID.class);
    }

    void sold(UUID payment, UUID sale) { records.getObject().set(CARD_PAYMENT, payment, Map.of("saleId", sale), "on a receipt"); }

    private BigDecimal left(UUID payment) {
        return db.fetchSingle("SELECT p.amount - coalesce((SELECT sum(b.amount) FROM pos.card_payment b WHERE b.refund_of_id = p.id AND b.state <> 'FAILED'), 0) FROM pos.card_payment p WHERE p.id = ?::uuid", payment).get(0, BigDecimal.class);
    }

    /** The card a returned item was paid with, when it can go back there by itself. */
    Back backFor(UUID line) {
        return saved(() -> db.fetch("SELECT p.id, p.reference FROM pos.card_payment p JOIN pos.sale_line l ON l.parent_id = p.sale_id WHERE l.id = ?::uuid AND p.state = 'PAID' AND p.refund_of_id IS NULL ORDER BY p.asked_at", line).stream()
                .map(r -> new Back(r.get(1, String.class), left(r.get(0, UUID.class)))).filter(b -> b.left().signum() > 0).findFirst().orElse(null));
    }

    /** @param amount above zero; @return the payment it goes back to, or null when the cashier did it on the machine */
    UUID forReturn(String reference, UUID original, BigDecimal amount) {
        if (reference == null || original == null) return null;
        var row = db.fetchOne("SELECT id FROM pos.card_payment WHERE reference = ? AND sale_id = ?::uuid AND state = 'PAID' AND refund_of_id IS NULL FOR UPDATE", reference, original);
        if (row == null) return null;
        var left = left(row.get(0, UUID.class));
        if (amount.compareTo(left) > 0) throw Problem.invalid("Only " + companies.get().money(left) + " can still go back to this card.");
        return row.get(0, UUID.class);
    }

    /** Sent after this is saved, and again when the service does not answer. */
    void giveBack(UUID payment, BigDecimal amount, UUID sale, UUID shift) {
        var p = records.getObject().get(CARD_PAYMENT, payment);
        var values = new HashMap<String, Object>(Map.of("clientKey", UUID.randomUUID().toString(), "name", "Back to the card, " + companies.get().money(amount), "tillId", p.link("tillId"), "shiftId", shift == null ? p.link("shiftId") : shift, "methodId", p.link("methodId"), "reader", p.text("reader"),
                "amount", amount, "currency", p.text("currency"), "askedAt", OffsetDateTime.now(), "state", "WAITING"));
        values.put("reference", p.text("reference"));
        values.put("refundOfId", payment);
        values.put("saleId", sale);
        values.put("settled", false);
        send(records.getObject().make(CARD_PAYMENT, values), p.text("reference"), amount, p.text("currency"));
    }

    private void send(UUID refund, String payment, BigDecimal amount, String currency) {
        connections.getObject().queue(Connector.Kind.TERMINAL, "refund", Map.of("payment", payment, "amount", amount.toPlainString(), "currency", currency), REFUND + refund + " " + UUID.randomUUID());
    }

    /** A payment without a receipt goes back whole. */
    void undo(UUID id) {
        saved(() -> {
            db.execute("SELECT 1 FROM pos.card_payment WHERE id = ?::uuid FOR UPDATE", id);
            var p = one(id);
            if (p.saleId() != null) throw Problem.conflict("This payment is on a receipt. Take the goods back with that receipt.");
            if (!p.state().equals("PAID")) throw Problem.conflict("Nothing was paid.");
            var left = left(id);
            if (left.signum() <= 0) throw Problem.conflict("This was given back already.");
            giveBack(id, left, null, null);
            return null;
        });
    }

    /** Tries a refund again that the service refused. */
    void again(UUID refund) {
        saved(() -> {
            db.execute("SELECT 1 FROM pos.card_payment WHERE id = (SELECT refund_of_id FROM pos.card_payment WHERE id = ?::uuid) FOR UPDATE", refund);
            var r = records.getObject().get(CARD_PAYMENT, refund);
            if (!r.is("state", "FAILED") || Boolean.TRUE.equals(r.get("settled"))) throw Problem.conflict("This is not waiting for anybody.");
            if (r.number("amount").compareTo(left(r.link("refundOfId"))) > 0) throw Problem.conflict("This went back in another way already.");
            state(refund, "WAITING", null);
            send(refund, r.text("reference"), r.number("amount"), r.text("currency"));
            return null;
        });
    }

    @Override public Connector.Kind kind() { return Connector.Kind.TERMINAL; }

    @Override
    public void finished(Connections.Result result) {
        if (!result.reference().startsWith(REFUND)) return;
        var id = UUID.fromString(result.reference().substring(REFUND.length(), REFUND.length() + 36));
        Actor.withModuleRights(() -> {
            state(id, result.error() == null ? "PAID" : "FAILED", result.error());
            return null;
        });
    }

    // ---- settings

    Setup setup() {
        boolean ready = ready();
        List<Reader> readers = List.of();
        String problem = null;
        if (ready) try {
            if (service("readers", Map.of()).get("readers") instanceof List<?> all)
                readers = all.stream().map(o -> (Map<?, ?>) o).map(m -> new Reader(String.valueOf(m.get("id")), String.valueOf(m.get("name")), Boolean.TRUE.equals(m.get("online")))).toList();
        } catch (Problem no) {
            problem = no.getMessage();
        }
        var found = readers;
        var why = problem;
        return saved(() -> new Setup(ready, found, why,
                db.resultQuery("SELECT id, name, reader, reader_name FROM pos.till WHERE archived_at IS NULL ORDER BY name").fetch(r -> new TillReader(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class))),
                db.resultQuery("SELECT id, name, on_reader FROM pos.method WHERE archived_at IS NULL AND kind = 'CARD' ORDER BY place, name").fetch(r -> new MethodChoice(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class)))));
    }

    /** @param reader one the service knows, or null for none */
    void choose(UUID till, String reader) {
        String name = null;
        if (reader != null && !reader.isBlank()) {
            if (!ready()) throw Problem.conflict("Connect a card reader service first.");
            name = service("readers", Map.of()).get("readers") instanceof List<?> all ? all.stream().map(o -> (Map<?, ?>) o).filter(m -> reader.equals(m.get("id"))).map(m -> String.valueOf(m.get("name"))).findFirst().orElse(null) : null;
            if (name == null) throw Problem.invalidField("reader", "The service does not know this reader any more.");
        }
        var called = name;
        saved(() -> {
            if (called != null && db.fetchOne("SELECT 1 FROM pos.till WHERE reader = ? AND id <> ?::uuid AND archived_at IS NULL LIMIT 1", reader, till) != null) throw Problem.invalidField("reader", "Another till uses this reader.");
            var values = new HashMap<String, Object>();
            values.put("reader", called == null ? null : reader);
            values.put("readerName", called);
            records.getObject().set(TILL, till, values, called == null ? "card reader taken away" : "card reader chosen");
            return null;
        });
    }
}
