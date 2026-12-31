package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.OnlinePayments;
import com.modulyard.accounting.OnlineSubject;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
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
class Payments implements Connections.Listener, OnlineSubject {

    private static final String CHARGE = "charge", REFERENCE = "subscription invoice ";
    record Owed(UUID invoice, String number, LocalDate dueOn, BigDecimal balance) {}

    private final DSLContext db;
    private final ObjectProvider<Connections> connections;
    private final ObjectProvider<Records> records;
    private final Settings settings;
    private final Store store;
    private final Messages messages;
    private final Company.Current companies;
    private final ObjectProvider<OnlinePayments> online;

    Payments(DSLContext db, ObjectProvider<Connections> connections, ObjectProvider<Records> records, Settings settings, Store store, Messages messages, Company.Current companies, ObjectProvider<OnlinePayments> online) {
        this.online = online;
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
            var asked = db.fetchOne("SELECT step FROM subscriptions.attempt WHERE invoice_id = ?::uuid AND state = 'ASKED' ORDER BY step LIMIT 1", owed.invoice());
            if (asked != null) {
                // The same reference again, so a payment that did go through is not taken twice.
                connections.getObject().retry(Connector.Kind.PAYMENT, CHARGE, REFERENCE + owed.invoice() + " try " + asked.get(0));
                continue;
            }
            // They are paying right now, or their bank is still working on it.
            if (online.getObject().state(BY_CUSTOMER, s.id()) != OnlinePayments.State.NONE) continue;
            long late = s.today().toEpochDay() - owed.dueOn().toEpochDay();
            int step = (int) days.stream().filter(d -> d <= late).count();
            // Nobody is stopped without a last try and the usual time after it, also when the computer was off for weeks.
            if (late >= plan.endDays() && (days.isEmpty() || db.fetchOne("SELECT 1 FROM subscriptions.attempt WHERE invoice_id = ?::uuid AND step = ? AND made_on <= ?::date LIMIT 1", owed.invoice(), step, s.today().minusDays(plan.endDays() - days.getLast())) != null)) {
                over = true;
                continue;
            }
            if (step == 0 || db.fetchOne("SELECT 1 FROM subscriptions.attempt WHERE invoice_id = ?::uuid AND step >= ? LIMIT 1", owed.invoice(), step) != null) continue;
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
        var attempt = db.fetchOne("SELECT subscription_id FROM subscriptions.attempt WHERE invoice_id = ?::uuid AND step = ?::int AND state = 'ASKED'", invoice, parts[1]);
        if (attempt == null) return;
        var id = attempt.get(0, UUID.class);
        // The subscription first, like everywhere else, so two of these never wait for each other.
        var s = store.sub(Actor.withModuleRights(() -> records.getObject().lock(SUBSCRIPTION, id)));
        var finalized = db.fetchOne("UPDATE subscriptions.attempt SET state = ?, error = ? WHERE invoice_id = ?::uuid AND step = ?::int AND state = 'ASKED' RETURNING amount",
                result.error() == null ? "PAID" : "REFUSED", result.error(), invoice, parts[1]);
        if (finalized == null) return;
        var amount = finalized.get(0, BigDecimal.class);
        var owed = owed(id).stream().filter(o -> o.invoice().equals(invoice)).findFirst().orElse(null);
        if (result.error() == null) {
            var receipt = receive(s, settings.get().paymentAccountId(), amount, owed == null ? List.of() : List.of(owed), "Collected for subscription " + s.number());
            online.getObject().charged(BY_CUSTOMER, id, s.payer(), amount, "Subscription " + s.number(), result.answer() == null || result.answer().get("payment") == null ? null : result.answer().get("payment").toString(), receipt);
        }
        else if (owed != null) {
            unpaid(s, true);
            messages.refused(s, owed, settings.get().retryDays().stream().sorted().map(d -> owed.dueOn().plusDays(d)).filter(d -> d.isAfter(s.today())).findFirst().orElse(null), stopsOn(owed));
        }
    }

    /** The money is here, even when somebody paid the invoice in another way meanwhile. Then it stays as paid ahead. */
    private UUID receive(Sub s, UUID account, BigDecimal amount, List<Owed> owed, String note) {
        var left = amount;
        var lines = new java.util.ArrayList<Map<String, Object>>();
        for (var o : owed) {
            var part = left.min(o.balance());
            if (part.signum() <= 0) break;
            lines.add(new HashMap<>(Map.of("documentId", o.invoice(), "amount", part)));
            left = left.subtract(part);
        }
        var values = new HashMap<String, Object>(Map.of("contactId", s.payer(), "kind", "PAYMENT", "date", s.today(), "accountId", account, "amount", amount, "reference", s.number(), "note", note));
        values.put("branchId", s.branch());
        values.put("lines", lines);
        return Actor.withModuleRights(() -> {
            var made = records.getObject().create(Accounting.RECEIPT, values);
            records.getObject().act(Accounting.RECEIPT, made, "post");
            return made;
        });
    }

    // ---- by the customer, on the page of the payment service

    private static final String BY_CUSTOMER = "subscription";

    private boolean asked(UUID subscription) { return db.fetchOne("SELECT 1 FROM subscriptions.attempt a JOIN accounting.invoice i ON i.id = a.invoice_id WHERE a.subscription_id = ?::uuid AND a.state = 'ASKED' AND i.state = 'OPEN' LIMIT 1", subscription) != null; }

    /** Not while we collect it ourselves, as then it could be paid twice. */
    boolean canPay(Sub s) { return !s.test() && online.getObject().ready() && !owed(s.id()).isEmpty() && !asked(s.id()) && online.getObject().state(BY_CUSTOMER, s.id()) != OnlinePayments.State.PENDING; }

    /** @param save whether later invoices are taken from the same card */
    OnlinePayments.Ask page(Sub s, String back, boolean save) {
        if (!canPay(s)) throw Problem.conflict("There is nothing to pay here at the moment.");
        var total = owed(s.id()).stream().map(Owed::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        var email = db.fetchSingle("SELECT email FROM contacts.contact WHERE id = ?::uuid", s.payer()).get(0, String.class);
        return new OnlinePayments.Ask(BY_CUSTOMER, s.id(), s.payer(), total, "Subscription " + s.number(), email, back, 60, save && settings.get().paymentAccountId() != null);
    }

    String open(OnlinePayments.Ask ask) { return online.getObject().start(ask); }

    @Override public String key() { return BY_CUSTOMER; }

    @Override
    public UUID paid(UUID id, Money money) {
        var s = store.sub(Actor.withModuleRights(() -> records.getObject().lock(SUBSCRIPTION, id)));
        if (money.payRef() != null && !s.is("ENDED")) store.set(s, Map.of("payRef", money.payRef()), "the customer saved a card");
        var owed = owed(id);
        return owed.isEmpty() ? null : receive(s, money.account(), money.amount(), owed, "Paid online, " + money.number());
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
