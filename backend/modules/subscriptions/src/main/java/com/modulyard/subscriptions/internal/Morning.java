package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Every morning: new periods, notices and late payments. Each subscription is a job of its own, so one with a problem does not hold up the others. */
@Component
class Morning implements Daily, Jobs.Handler<Morning.Due> {

    record Due(UUID subscription) {}

    private final DSLContext db;
    private final Jobs jobs;
    private final Settings settings;
    private final Life life;
    private final Billing billing;
    private final Payments payments;
    private final Messages messages;
    private final Notifications notifications;
    private final TransactionTemplate transaction;
    private final History history;

    Morning(DSLContext db, Jobs jobs, Settings settings, Life life, Billing billing, Payments payments, Messages messages, Notifications notifications, TransactionTemplate transaction, History history) {
        this.db = db;
        this.jobs = jobs;
        this.settings = settings;
        this.life = life;
        this.billing = billing;
        this.payments = payments;
        this.messages = messages;
        this.notifications = notifications;
        this.transaction = transaction;
        this.history = history;
    }

    /** Looks at everything until today, so days the computer was off are caught up. Test subscriptions have their own clock. */
    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("""
                SELECT id FROM subscriptions.subscription WHERE NOT test AND archived_at IS NULL AND next_on <= ?::date + ?::int
                UNION SELECT b.subscription_id FROM accounting.invoice i JOIN subscriptions.bill b ON b.invoice_id = i.id WHERE i.kind = 'NORMAL' AND i.state = 'OPEN' AND i.due_on BETWEEN ?::date - 400 AND ?::date""",
                today, settings.get().noticeDays(), today, today).getValues(0, UUID.class)) jobs.add(kind(), new Due(id));
    }

    @Override public String kind() { return "subscriptions.due"; }
    @Override public Class<Due> payloadType() { return Due.class; }

    boolean canRetry(Store.Sub s) {
        return !s.test() && ((s.is("PLANNED", "TRIAL", "ACTIVE", "PAUSED") && s.nextOn() != null && !s.nextOn().isAfter(s.today()))
                || payments.owed(s.id()).stream().anyMatch(i -> i.dueOn().isBefore(s.today())));
    }

    /** The same due job as the daily run. A payment awaiting a response is never charged again by this job. */
    void retry(Store.Sub s) {
        if (!canRetry(s)) throw Problem.conflict("No billing is due on this subscription.");
        if (db.fetchOne("""
                SELECT 1 FROM platform.job WHERE company_id = ?::uuid AND kind = ?
                    AND status IN ('waiting', 'running') AND payload->>'subscription' = ? LIMIT 1
                """, Actor.current().requireCompany(), kind(), s.id().toString()) != null) return;
        jobs.add(kind(), new Due(s.id()));
        history.add(SUBSCRIPTION, s.id(), "billing retry queued");
    }

    @Override
    public void run(Due due) {
        transaction.executeWithoutResult(t -> life.roll(life.lock(due.subscription(), null)));
        transaction.executeWithoutResult(t -> {
            var s = life.lock(due.subscription(), null);
            notice(s);
            if (!payments.collect(s)) return;
            boolean end = settings.get().whenUnpaid().equals("END");
            life.stop(s, end, true, null, Life.NOT_PAID);
            var owner = db.fetchSingle("SELECT owner_id FROM subscriptions.subscription WHERE id = ?::uuid", s.id()).get(0, UUID.class);
            if (owner != null) notifications.remind(Notifications.Kind.REMINDER, List.of(owner), "Subscription " + s.number() + (end ? " has ended" : " is paused") + ", because an invoice was not paid.", SUBSCRIPTION, s.id());
        });
    }

    /** Once for each renewal. Short periods get none, as that would be an email all the time. */
    private void notice(Store.Sub s) {
        int days = settings.get().noticeDays();
        if (days == 0 || !s.is("TRIAL", "ACTIVE") || !s.atEnd().equals("RENEW") || s.nextOn().minusDays(days).isAfter(s.today()) || s.is("ACTIVE") && Pricing.days(s.start(), s.end()) < 2L * days) return;
        if (db.execute("INSERT INTO subscriptions.notice (company_id, subscription_id, renews_on) VALUES (?::uuid, ?::uuid, ?::date) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), s.id(), s.nextOn()) == 1) messages.renewal(s, billing.close(s));
    }
}
