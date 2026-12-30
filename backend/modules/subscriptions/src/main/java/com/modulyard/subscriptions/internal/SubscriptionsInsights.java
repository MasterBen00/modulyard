package com.modulyard.subscriptions.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.subscriptions.Subscriptions;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SubscriptionsInsights {

    private static final String SEE = Subscriptions.SUBSCRIPTION + ".view", REPORT = "/reports/subscriptions.income?from={from}&to={to}";
    private static final String NAMED = "SELECT s.number || ', ' || c.name || ': ' || p.name, s.id FROM subscriptions.subscription s JOIN contacts.contact c ON c.id = s.contact_id JOIN subscriptions.plan p ON p.id = s.plan_id WHERE NOT s.test AND s.archived_at IS NULL AND ";

    /** For the CRM: what may make a customer leave. */
    @Bean
    static com.modulyard.contacts.CustomerSign endingSubscriptions(org.jooq.DSLContext db) {
        return new com.modulyard.contacts.CustomerSign("subscriptions.subscription.view", (today, contact) -> db.resultQuery("""
                SELECT contact_id, CASE WHEN bool_or(at_end = 'END') THEN 40 ELSE 25 END, CASE WHEN bool_or(at_end = 'END') THEN 'A subscription is cancelled and ends soon' ELSE 'A subscription is not paid' END
                  FROM subscriptions.subscription WHERE state IN ('TRIAL', 'ACTIVE', 'PAUSED') AND NOT test AND archived_at IS NULL AND (at_end = 'END' OR unpaid) AND (?::uuid IS NULL OR contact_id = ?::uuid) GROUP BY contact_id""", contact, contact).fetch(r -> new com.modulyard.contacts.CustomerSign.Found(r.get(0, java.util.UUID.class), r.get(1, Integer.class), r.get(2, String.class))));
    }

    @Bean
    Insights subscriptionsFigures(DSLContext db) {
        return new Insights("subscriptions", List.of(
                Watch.forQueue("subscriptions.billing_due", "Billing overdue", Watch.Kind.UNUSUAL,
                        "Check the next bill on the subscription. Retry due billing after correcting a problem.", Subscriptions.SUBSCRIPTION,
                        day -> Watch.scopedRows(db, Subscriptions.SUBSCRIPTION, "s", NAMED
                                + "s.next_on < ?::date AND s.state IN ('PLANNED', 'TRIAL', 'ACTIVE', 'PAUSED')", "s.next_on, s.id", day)),
                Watch.forQueue("subscriptions.billing_owed", "Overdue invoices", Watch.Kind.UNPAID,
                        "Open the subscription to see invoices, reminders and declined payments.", Subscriptions.SUBSCRIPTION,
                        day -> Watch.scopedRows(db, Subscriptions.SUBSCRIPTION, "s", NAMED + """
                                EXISTS (SELECT 1 FROM subscriptions.bill b JOIN accounting.invoice i ON i.id = b.invoice_id
                                        WHERE b.subscription_id = s.id AND i.kind = 'NORMAL' AND i.state = 'OPEN' AND i.balance > 0 AND i.due_on < ?::date)
                                """, "s.number, s.id", day)),
                Watch.forQueue("subscriptions.billing_waiting", "Payments awaiting a provider response", Watch.Kind.UNUSUAL,
                        "Verify the original payment before retrying its job in Background work.", Subscriptions.SUBSCRIPTION,
                        day -> Watch.scopedRows(db, Subscriptions.SUBSCRIPTION, "s", NAMED + """
                                EXISTS (SELECT 1 FROM subscriptions.attempt a JOIN accounting.invoice i ON i.id = a.invoice_id
                                        WHERE a.subscription_id = s.id AND a.state = 'ASKED' AND a.made_on < ?::date
                                          AND i.state = 'OPEN' AND i.balance > 0)
                                """, "s.number, s.id", day)),
                new Watch("subscriptions.not_billed", "Subscriptions that were not billed", Watch.Kind.UNUSUAL, "Their new period should have been billed already. Open one to see what is wrong. The next morning it is tried again, and nothing is billed twice.", SEE,
                        day -> Watch.rows(db, Subscriptions.SUBSCRIPTION, NAMED + "s.next_on < ?::date AND s.state IN ('PLANNED', 'TRIAL', 'ACTIVE', 'PAUSED') ORDER BY s.next_on, s.id", day)),
                new Watch("subscriptions.limits", "Customers near the limit of their plan", Watch.Kind.CHECK, "They used 80% or more of what their plan allows in this period. Tell them, and offer a larger plan.", SEE, day -> Watch.rows(db, com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION,
                        "SELECT c.name || ': ' || trim_scale(x.used) || ' of ' || trim_scale(x.most) || ' ' || x.name, s.id FROM (" + Features.GIVEN + ") x JOIN subscriptions.subscription s ON s.id = x.id JOIN contacts.contact c ON c.id = s.contact_id WHERE NOT s.test AND x.most > 0 AND x.used >= x.most * 0.8 ORDER BY x.used / x.most DESC, c.name")),
                new Watch("subscriptions.boxes", "Boxes that did not go out", Watch.Kind.CHECK, "Their day has passed. A box waits while a payment is late, or something stopped it, such as an archived item.", SEE,
                        day -> Watch.rows(db, Subscriptions.SUBSCRIPTION, NAMED + "s.state = 'ACTIVE' AND p.box_every IS NOT NULL AND (s.next_box_on < ?::date OR EXISTS (SELECT 1 FROM subscriptions.box b WHERE b.subscription_id = s.id AND b.state = 'READY' AND b.due_on < ?::date)) ORDER BY s.next_box_on, s.id", day, day)),
                new Watch("subscriptions.unpaid", "Subscriptions with a late payment", Watch.Kind.UNPAID, "We reminded the customer, or the payment was refused. Call them before the subscription stops.", SEE,
                        day -> Watch.rows(db, Subscriptions.SUBSCRIPTION, NAMED + "s.unpaid AND s.starts_on <= ?::date ORDER BY s.monthly DESC, s.id", day)),
                new Watch("subscriptions.no_answer", "Payments without an answer", Watch.Kind.CHECK, "The payment service has not said whether it took the money. Look at the service, and try the job again under Background work.", SEE,
                        day -> Watch.rows(db, Subscriptions.SUBSCRIPTION, NAMED + "EXISTS (SELECT 1 FROM subscriptions.attempt a WHERE a.subscription_id = s.id AND a.state = 'ASKED' AND a.made_on < ?::date) ORDER BY s.id", day))),
                List.of(
                        new Figure("subscriptions.income", "Income each month", "What the running subscriptions bring in each month before tax, on the last day. Without usage, set-up fees and coupons with an end.", SubscriptionsTypes.REPORTS, Kind.MONEY, Better.MORE, true, REPORT,
                                Figure.on(db, "SELECT sum(amount) FROM subscriptions.movement WHERE date <= ?::date")),
                        new Figure("subscriptions.customers", "Paying customers", "Customers with a running subscription that costs something, on the last day.", SubscriptionsTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, true, REPORT,
                                Figure.on(db, "SELECT count(*) FROM (SELECT 1 FROM subscriptions.movement m JOIN subscriptions.subscription s ON s.id = m.subscription_id WHERE m.date <= ?::date GROUP BY s.contact_id HAVING sum(m.amount) > 0) x")),
                        new Figure("subscriptions.gained", "Income gained", "Monthly income from new and returned customers and from growth on these days.", SubscriptionsTypes.REPORTS, Kind.MONEY, Better.MORE, false, REPORT,
                                Figure.between(db, "SELECT sum(amount) FROM subscriptions.movement WHERE amount > 0 AND date BETWEEN ?::date AND ?::date")),
                        new Figure("subscriptions.lost", "Income lost", "Monthly income that customers took away by leaving, pausing or a smaller plan on these days.", SubscriptionsTypes.REPORTS, Kind.MONEY, Better.LESS, false, REPORT,
                                Figure.between(db, "SELECT -sum(amount) FROM subscriptions.movement WHERE amount < 0 AND date BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(Subscriptions.SUBSCRIPTION, r -> switch (r.text("state")) {
                    case "DRAFT" -> Step.never("Nothing has happened yet. You can change or archive it.");
                    case "ENDED" -> Step.never("The customer was told that it ended. Start a new subscription instead.");
                    case "PAUSED" -> Step.by("resume", "It runs again from today.", "A new period starts and is billed today", "The customer gets an email");
                    default -> r.is("atEnd", "RENEW") ? Step.never("Choose \"Cancel\" on its page. You then see what the customer gets back before you confirm.") : Step.by("keep", "It goes on after this period, as before.", "The customer gets an email");
                })),
                new Dashboard("Subscriptions", List.of(number("subscriptions.income"), number("subscriptions.customers"), number("subscriptions.gained"), number("subscriptions.lost"), trend("subscriptions.income", "LINE"), trend("subscriptions.lost", "BAR"),
                        report("subscriptions.plans", "BAR", Map.of()), report("subscriptions.income", "BAR", Map.of()))));
    }
}
