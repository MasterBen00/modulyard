package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Store.Sub;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Gets invoices paid: through the payment service when there is one, otherwise with reminders. Every try is written down once. */
@Component
class Payments implements Connections.Listener {

    private static final String CHARGE = "charge", REFERENCE = "subscription invoice ";
    record Owed(UUID invoice, String number, LocalDate dueOn, BigDecimal balance) {}

    private final DSLContext db;
    private final ObjectProvider<Connections> connections;
    private final ObjectProvider<Records> records;
    private final Settings settings;
    private final Store store;
    private final Messages messages;
    private final Company.Current companies;

    Payments(DSLContext db, ObjectProvider<Connections> connections, ObjectProvider<Records> records, Settings settings, Store store, Messages messages, Company.Current companies) {
        this.db = db;
        this.connections = connections;
        this.records = records;
        this.settings = settings;
        this.store = store;
        this.messages = messages;
        this.companies = companies;
    }

    List<Owed> owed(UUID subscription) {
        return db.resultQuery("SELECT i.id, i.number, i.due_on, i.balance FROM subscriptions.bill b JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.subscription_id = ?::uuid AND i.kind = 'NORMAL' AND i.state = 'OPEN' AND i.balance > 0 ORDER BY i.due_on, i.id", subscription)
                .fetch(r -> new Owed(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class)));
    }

    private boolean note(Sub s, UUID invoice, int step, String kind, String state, BigDecimal amount) {
        return db.execute("INSERT INTO subscriptions.attempt (company_id, subscription_id, invoice_id, step, kind, state, amount, made_on) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?, ?::date) ON CONFLICT (company_id, invoice_id, step) DO NOTHING",
                Actor.current().requireCompany(), s.id(), invoice, step, kind, state, amount, s.today()) == 1;
    }

    /** Asks the payment service once for each step, also when this runs twice. */
    void charge(Sub s, UUID invoice, int step) {
        var owed = owed(s.id()).stream().filter(o -> o.invoice().equals(invoice)).findFirst().orElse(null);
        if (owed == null || !note(s, invoice, step, "CHARGE", "ASKED", owed.balance())) return;
        connections.getObject().queue(Connector.Kind.PAYMENT, CHARGE, Map.of("to", s.payRef(), "amount", owed.balance().toPlainString(), "currency", companies.get().currencyCode(), "text", s.number() + ", " + owed.number()), REFERENCE + invoice + " try " + step);
    }

    /** @return true when the last day has passed and something is still not paid, so the subscription should stop */
    boolean collect(Sub s) {
        var plan = settings.get();
        var days = plan.retryDays().stream().sorted().toList();
        boolean over = false;
        for (var owed : owed(s.id())) {
            // While the service has not answered, nobody knows whether the money was taken.
            if (db.fetchOne("SELECT 1 FROM subscriptions.attempt WHERE invoice_id = ?::uuid AND state = 'ASKED'", owed.invoice()) != null) continue;
            long late = s.today().toEpochDay() - owed.dueOn().toEpochDay();
            int step = (int) days.stream().filter(d -> d <= late).count();
            // Nobody is stopped without a last try and the usual time after it, also when the computer was off for weeks.
            if (late >= plan.endDays() && (days.isEmpty() || db.fetchOne("SELECT 1 FROM subscriptions.attempt WHERE invoice_id = ?::uuid AND step = ? AND made_on <= ?::date", owed.invoice(), step, s.today().minusDays(plan.endDays() - days.getLast())) != null)) {
                over = true;
                continue;
            }
            if (step == 0 || db.fetchOne("SELECT 1 FROM subscriptions.attempt WHERE invoice_id = ?::uuid AND step >= ?", owed.invoice(), step) != null) continue;
            if (settings.automatic(s.payRef())) charge(s, owed.invoice(), step);
            else if (note(s, owed.invoice(), step, "REMINDER", "SENT", owed.balance())) {
                unpaid(s, true);
                messages.reminder(s, owed, stopsOn(owed));
            }
        }
        return over && !plan.whenUnpaid().equals("NOTHING") && s.is("TRIAL", "ACTIVE");
    }

    /** The day it stops without payment, or null when it never does. */
    LocalDate stopsOn(Owed owed) {
        var plan = settings.get();
        return plan.whenUnpaid().equals("NOTHING") ? null : owed.dueOn().plusDays(plan.endDays());
    }

    private void unpaid(Sub s, boolean unpaid) {
        if (s.unpaid() != unpaid) store.set(s, Map.of("unpaid", unpaid), unpaid ? "payment late" : "paid");
    }

    @Override public Connector.Kind kind() { return Connector.Kind.PAYMENT; }

    @Override
    public void finished(Connections.Result result) {
        if (!result.operation().equals(CHARGE) || !result.reference().startsWith(REFERENCE)) return;
        var parts = result.reference().substring(REFERENCE.length()).split(" try ");
        var invoice = UUID.fromString(parts[0]);
        var id = db.fetchSingle("SELECT subscription_id FROM subscriptions.attempt WHERE invoice_id = ?::uuid LIMIT 1", invoice).get(0, UUID.class);
        // The subscription first, like everywhere else, so two of these never wait for each other.
        var s = store.sub(Actor.withModuleRights(() -> records.getObject().lock(SUBSCRIPTION, id)));
        var amount = db.fetchSingle("UPDATE subscriptions.attempt SET state = ?, error = ? WHERE invoice_id = ?::uuid AND step = ?::int RETURNING amount", result.error() == null ? "PAID" : "REFUSED", result.error(), invoice, parts[1]).get(0, BigDecimal.class);
        var owed = owed(id).stream().filter(o -> o.invoice().equals(invoice)).findFirst().orElse(null);
        if (result.error() == null) receive(s, invoice, amount, owed);
        else if (owed != null) {
            unpaid(s, true);
            messages.refused(s, owed, settings.get().retryDays().stream().sorted().map(d -> owed.dueOn().plusDays(d)).filter(d -> d.isAfter(s.today())).findFirst().orElse(null), stopsOn(owed));
        }
    }

    /** The money is here, even when somebody paid the invoice in another way meanwhile. Then it stays as paid ahead. */
    private void receive(Sub s, UUID invoice, BigDecimal amount, Owed owed) {
        var values = new HashMap<String, Object>(Map.of("contactId", s.payer(), "kind", "PAYMENT", "date", s.today(), "accountId", settings.get().paymentAccountId(), "amount", amount, "reference", s.number(), "note", "Collected for subscription " + s.number()));
        values.put("branchId", s.branch());
        values.put("lines", owed == null ? List.of() : List.of(new HashMap<>(Map.of("documentId", invoice, "amount", amount.min(owed.balance())))));
        Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
    }

    /** However it was paid, the subscription is no longer behind once nothing late is open. */
    @EventListener
    void changed(RecordChanged change) {
        if (!change.type().equals(Accounting.INVOICE)) return;
        var row = db.fetchOne("SELECT s.id FROM subscriptions.bill b JOIN subscriptions.subscription s ON s.id = b.subscription_id JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.invoice_id = ?::uuid AND s.unpaid AND i.state = 'PAID'", change.id());
        if (row == null || db.fetchOne("SELECT 1 FROM subscriptions.attempt a JOIN accounting.invoice i ON i.id = a.invoice_id WHERE a.subscription_id = ?::uuid AND a.state IN ('REFUSED', 'SENT') AND i.state = 'OPEN' LIMIT 1", row.get(0)) != null) return;
        records.getObject().set(SUBSCRIPTION, row.get(0, UUID.class), Map.of("unpaid", false), "paid");
    }
}
