package com.modulyard.subscriptions.internal;

import com.modulyard.platform.Jobs;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Tells customers when their usage comes near the most they want to spend. After the usage itself is saved, so a slow mail never holds up who reports it. */
@Component
class Caps implements Jobs.Handler<Caps.Look> {

    static final String KIND = "subscriptions.cap";

    record Look(UUID subscription) {}

    private final DSLContext db;
    private final Life life;
    private final Billing billing;
    private final Messages messages;
    private final TransactionTemplate transaction;

    Caps(DSLContext db, Life life, Billing billing, Messages messages, TransactionTemplate transaction) {
        this.db = db;
        this.life = life;
        this.billing = billing;
        this.messages = messages;
        this.transaction = transaction;
    }

    @Override public String kind() { return KIND; }
    @Override public Class<Look> payloadType() { return Look.class; }

    @Override
    public void run(Look look) {
        transaction.executeWithoutResult(t -> {
            var s = life.lock(look.subscription(), null);
            var own = db.fetchSingle("SELECT usage_cap, cap_period, cap_told FROM subscriptions.subscription WHERE id = ?::uuid", s.id());
            var cap = own.get(0, BigDecimal.class);
            if (cap == null || s.start() == null) return;
            var used = billing.usedMoney(s);
            int part = used.compareTo(cap) >= 0 ? 100 : used.multiply(BigDecimal.valueOf(100)).compareTo(cap.multiply(BigDecimal.valueOf(80))) >= 0 ? 80 : 0;
            int told = s.start().equals(own.get(1, LocalDate.class)) ? own.get(2, Integer.class) : 0;
            // A higher limit starts the warnings again.
            db.execute("UPDATE subscriptions.subscription SET cap_period = ?::date, cap_told = ? WHERE id = ?::uuid", s.start(), part, s.id());
            if (part > told) messages.cap(s, used, cap);
        });
    }
}
