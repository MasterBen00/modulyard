package com.modulyard.subscriptions.internal;

import com.modulyard.subscriptions.internal.Billing.Bill;
import com.modulyard.subscriptions.internal.Store.Sub;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Bills, the next bill and usage, as both our own page and the customer's page show them. */
@Component
class Views {

    record LineView(String kind, String description, BigDecimal quantity, BigDecimal price, BigDecimal discount, BigDecimal amount) {}
    /** @param document INVOICE, CREDIT or null when there was nothing to pay; @param balance still to pay */
    record BillView(UUID id, String kind, LocalDate madeOn, LocalDate from, LocalDate to, List<LineView> lines, BigDecimal net, BigDecimal tax, BigDecimal rounding, BigDecimal total, UUID invoiceId, String document, String number, String state, BigDecimal balance, LocalDate dueOn) {}
    record PartView(UUID planId, String name, int priceVersion, int quantity, boolean perPerson, String unit) {}
    record UsageView(String unit, BigDecimal used, BigDecimal included, BigDecimal prepaid) {}

    static final int BILLS = 24;

    private final DSLContext db;
    private final Billing billing;
    private final Credits credits;

    Views(DSLContext db, Billing billing, Credits credits) {
        this.credits = credits;
        this.db = db;
        this.billing = billing;
    }

    static BillView view(Bill b, LocalDate on) {
        return b == null ? null : new BillView(null, b.kind(), on, b.from(), b.to(), b.lines().stream().map(l -> new LineView(l.kind(), l.description(), l.quantity(), l.price(), l.discount(), l.amount())).toList(), b.net(), b.tax(), b.rounding(), b.total(), null, null, null, null, null, null);
    }

    /** The newest ones first. */
    List<BillView> bills(UUID subscription) {
        var lines = new HashMap<UUID, List<LineView>>();
        for (var l : db.fetch("SELECT l.bill_id, l.kind, l.description, l.quantity, l.price, l.discount, l.amount FROM subscriptions.bill_line l WHERE l.bill_id IN (SELECT id FROM subscriptions.bill WHERE subscription_id = ?::uuid ORDER BY id DESC LIMIT ?) ORDER BY l.bill_id, l.position", subscription, BILLS)) {
            lines.computeIfAbsent(l.get(0, UUID.class), k -> new ArrayList<>()).add(new LineView(l.get(1, String.class), l.get(2, String.class), l.get(3, BigDecimal.class), l.get(4, BigDecimal.class), l.get(5, BigDecimal.class), l.get(6, BigDecimal.class)));
        }
        return db.resultQuery("SELECT b.id, b.kind, b.made_on, b.starts_on, b.ends_on, b.net, b.tax, b.rounding, b.total, i.id, i.kind, i.number, i.state, i.balance, i.due_on FROM subscriptions.bill b LEFT JOIN accounting.invoice i ON i.id = b.invoice_id WHERE b.subscription_id = ?::uuid ORDER BY b.id DESC LIMIT ?", subscription, BILLS)
                .fetch(r -> new BillView(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), lines.getOrDefault(r.get(0, UUID.class), List.of()), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class),
                        r.get(9, UUID.class), r.get(9) == null ? null : "CREDIT".equals(r.get(10)) ? "CREDIT" : "INVOICE", r.get(11, String.class), r.get(12, String.class), r.get(13, BigDecimal.class), r.get(14, LocalDate.class)));
    }

    static List<PartView> parts(Sub s) { return s.parts().stream().map(p -> new PartView(p.plan().id(), p.plan().name(), p.price().number(), p.quantity(), p.price().person(), p.price().unit())).toList(); }

    /** What is not billed yet, for each thing that is counted. */
    List<UsageView> usage(Sub s) {
        return !s.is("TRIAL", "ACTIVE") ? List.of() : s.parts().stream().filter(p -> p.price().usage()).map(p -> new UsageView(p.price().unit(), billing.used(s, p.price().unit(), s.today()), p.price().included(), credits.left(s.id(), p.price().unit()))).toList();
    }
}
