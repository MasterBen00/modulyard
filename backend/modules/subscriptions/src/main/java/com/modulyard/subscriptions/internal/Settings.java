package com.modulyard.subscriptions.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** How subscriptions work in this company. Without a saved row the usual values count. */
@Component
class Settings {

    /** @param retryDays days after an invoice is due; @param whenUnpaid PAUSE, END or NOTHING, after endDays; @param paymentAccountId where automatic payments arrive; @param signUp new customers can start by themselves */
    record Values(boolean taxIncluded, int noticeDays, List<Integer> retryDays, int endDays, String whenUnpaid, UUID paymentAccountId, boolean customerChange, boolean customerPause, String emailNote, UUID stayCouponId, String stayText, Boolean signUp) {}

    private final DSLContext db;
    private final ObjectProvider<Connections> connections;

    Settings(DSLContext db, ObjectProvider<Connections> connections) {
        this.db = db;
        this.connections = connections;
    }

    /** Whether we collect the money ourselves from a customer with this reference. Otherwise they get reminders and pay by hand. */
    boolean automatic(String payRef) { return payRef != null && get().paymentAccountId() != null && connections.getObject().ready(Connector.Kind.PAYMENT); }

    Values get() {
        var r = db.fetchOne("SELECT tax_included, notice_days, retry_days, end_days, when_unpaid, payment_account_id, customer_change, customer_pause, email_note, stay_coupon_id, stay_text, sign_up FROM subscriptions.settings");
        return r == null ? new Values(false, 7, List.of(3, 7, 12), 14, "PAUSE", null, true, true, null, null, null, false)
                : new Values(r.get(0, Boolean.class), r.get(1, Integer.class), List.of(r.get(2, Integer[].class)), r.get(3, Integer.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, Boolean.class), r.get(7, Boolean.class), r.get(8, String.class), r.get(9, UUID.class), r.get(10, String.class), r.get(11, Boolean.class));
    }

    void save(Values v) {
        db.execute("""
                INSERT INTO subscriptions.settings (company_id, tax_included, notice_days, retry_days, end_days, when_unpaid, payment_account_id, customer_change, customer_pause, email_note, stay_coupon_id, stay_text, sign_up) VALUES (?::uuid, ?, ?, ?::int[], ?, ?, ?::uuid, ?, ?, ?, ?::uuid, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET tax_included = excluded.tax_included, notice_days = excluded.notice_days, retry_days = excluded.retry_days, end_days = excluded.end_days, when_unpaid = excluded.when_unpaid,
                    payment_account_id = excluded.payment_account_id, customer_change = excluded.customer_change, customer_pause = excluded.customer_pause, email_note = excluded.email_note, stay_coupon_id = excluded.stay_coupon_id, stay_text = excluded.stay_text, sign_up = excluded.sign_up""",
                Actor.current().requireCompany(), v.taxIncluded(), v.noticeDays(), v.retryDays().toArray(Integer[]::new), v.endDays(), v.whenUnpaid(), v.paymentAccountId(), v.customerChange(), v.customerPause(), v.emailNote(), v.stayCouponId(), v.stayText() == null || v.stayText().isBlank() ? null : v.stayText().strip(), Boolean.TRUE.equals(v.signUp()));
    }
}
