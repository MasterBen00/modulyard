package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Billing.Bill;
import com.modulyard.subscriptions.internal.Billing.Saved;
import com.modulyard.subscriptions.internal.Store.Part;
import com.modulyard.subscriptions.internal.Store.Sub;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Everything that happens to a subscription: start, renew, change, pause, resume and end. It is always locked while it changes. */
@Component
class Life {

    static final String NOT_PAID = "Not paid";
    /** A test cannot run through more than this at once. */
    private static final int MOST_AT_ONCE = 120;

    record AddOn(UUID planId, Integer quantity) {}
    /** Empty fields stay as they are. */
    record Change(UUID planId, Integer people, List<AddOn> addOns) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Store store;
    private final Billing billing;
    private final Movements movements;
    private final Payments payments;
    private final Settings settings;
    private final Messages messages;
    private final Company.Current companies;
    private final ObjectProvider<Terms> terms;

    Life(DSLContext db, ObjectProvider<Records> records, Store store, Billing billing, Movements movements, Payments payments, Settings settings, Messages messages, Company.Current companies, ObjectProvider<Terms> terms) {
        this.terms = terms;
        this.db = db;
        this.records = records;
        this.store = store;
        this.billing = billing;
        this.movements = movements;
        this.payments = payments;
        this.settings = settings;
        this.messages = messages;
        this.companies = companies;
    }

    /** Whoever calls this has checked the permission. */
    Sub lock(UUID id, LocalDate day) { return store.sub(Actor.withModuleRights(() -> records.getObject().lock(SUBSCRIPTION, id)), day); }

    private Sub again(Sub s) { return lock(s.id(), s.quiet() ? s.today() : null); }

    /** Saves the new values with their monthly income. @param on the day the income changes */
    private void set(Sub s, Map<String, Object> values, BigDecimal monthly, LocalDate on, String action) {
        movements.change(s, monthly, on);
        var all = new HashMap<>(values);
        all.put("monthly", monthly);
        store.set(s, all, action);
    }

    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    // ---- start and renew

    private void use(Sub s, Store.Coupon coupon) {
        if (db.fetchOne("SELECT 1 FROM subscriptions.coupon WHERE id = ?::uuid AND archived_at IS NULL AND (last_day IS NULL OR last_day >= ?::date) FOR UPDATE", coupon.id(), s.today()) == null) throw Problem.conflict("Coupon " + coupon.code() + " can no longer be used.");
        if (coupon.plan() != null && !coupon.plan().equals(s.main().plan().id())) throw Problem.conflict("Coupon " + coupon.code() + " is for another plan.");
        if (!s.test() && db.execute("UPDATE subscriptions.coupon SET used = used + 1 WHERE id = ?::uuid AND (most_uses IS NULL OR used < most_uses)", coupon.id()) == 0) throw Problem.conflict("Coupon " + coupon.code() + " was used as often as it can be.");
    }

    /** Counts from the next period on. @param coupon null takes the one it has away */
    void coupon(Sub s, UUID coupon) {
        if (!s.is("PLANNED", "TRIAL", "ACTIVE", "PAUSED")) throw Problem.conflict(s.is("DRAFT") ? "Choose the coupon in the form while it has not started." : "This subscription has ended.");
        var next = store.coupon(coupon);
        if (coupon != null && next == null) throw Problem.invalidField("couponId", "Choose one from the list.");
        if (next != null && s.coupon() != null && next.id().equals(s.coupon().id()) && (s.couponLeft() == null || s.couponLeft() > 0)) throw Problem.conflict("This subscription has this coupon already.");
        if (next != null) use(s, next);
        store.set(s, with("couponId", coupon), next == null ? "coupon taken away" : "coupon " + next.code());
        db.execute("UPDATE subscriptions.subscription SET coupon_left = ? WHERE id = ?::uuid", next == null ? null : next.periods(), s.id());
        // One without an end changes what we earn each month.
        var now = again(s);
        var monthly = billing.monthly(now, now.parts());
        if (now.is("ACTIVE") && monthly.compareTo(now.monthly()) != 0) set(now, new HashMap<>(), monthly, now.today(), "recurring income after the coupon");
    }

    void start(Sub s) {
        if (!s.is("DRAFT")) throw Problem.conflict("This subscription has started already.");
        var problems = Store.problems(s.parts());
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        for (var p : s.parts()) if (p.plan().archived()) throw Problem.conflict(p.plan().name() + " is archived. Choose another plan.");
        if (db.fetchSingle("SELECT bool_or(blocked) FROM contacts.contact WHERE id IN (?::uuid, ?::uuid)", s.contact(), s.payer()).get(0, Boolean.class)) throw Problem.conflict("This customer, or who pays, is blocked. Unblock the contact first.");
        if (s.coupon() != null) {
            use(s, s.coupon());
            db.execute("UPDATE subscriptions.subscription SET coupon_left = ? WHERE id = ?::uuid", s.coupon().periods(), s.id());
        }
        var start = s.startsOn().isBefore(s.today()) ? s.today() : s.startsOn();
        store.set(s, with("state", "PLANNED", "startsOn", start, "nextOn", start), "started");
        if (start.isAfter(s.today())) messages.planned(again(s));
        else roll(again(s));
    }

    /** Does everything whose day has come, one period after the other. Doing it twice changes nothing. */
    Sub roll(Sub s) {
        for (int i = 0; s.nextOn() != null && !s.nextOn().isAfter(s.today()) && s.is("PLANNED", "TRIAL", "ACTIVE", "PAUSED"); i++) {
            if (s.test() && i == MOST_AT_ONCE) throw Problem.conflict("That is more than " + MOST_AT_ONCE + " bills at once. Choose an earlier day.");
            switch (s.state()) {
                case "PLANNED" -> begin(s);
                case "PAUSED" -> resume(s, s.nextOn());
                default -> renew(s);
            }
            s = again(s);
        }
        return s;
    }

    private void begin(Sub s) {
        if (s.trial() == 0) {
            var bill = billing.first(s, s.nextOn());
            var saved = open(s, bill, s.parts(), s.nextOn(), 0, "ACTIVE", "first period");
            messages.started(again(s), bill, saved);
            return;
        }
        var end = s.nextOn().plusDays(s.trial());
        store.set(s, with("state", "TRIAL", "periodStart", s.nextOn(), "periodEnd", end.minusDays(1), "nextOn", end), "trial started");
        messages.started(again(s), null, null);
    }

    private void renew(Sub s) {
        var bill = billing.close(s);
        if (bill.kind().equals("STOP")) {
            finish(s, bill, s.atEnd().equals("END"), s.nextOn(), s.resumeOn(), null);
            return;
        }
        boolean trial = s.is("TRIAL");
        var saved = open(s, bill, billing.moved(s), trial ? s.nextOn() : s.anchor(), trial ? 0 : s.periods() + 1, "ACTIVE", "renewed");
        messages.billed(again(s), bill, saved, trial ? "Your free trial is over, and your subscription goes on." : "Your subscription goes on for another " + s.main().plan().period() + ".");
    }

    /** Bills a full period and moves the subscription into it. */
    private Saved open(Sub s, Bill bill, List<Part> parts, LocalDate anchor, int period, String state, String action) {
        var saved = save(s, bill);
        var values = Store.values(parts.stream().map(p -> p.since() == null ? new Part(p.plan(), p.price(), p.quantity(), bill.from(), p.nextPrice()) : p).toList());
        values.putAll(with("state", state, "periodStart", bill.from(), "periodEnd", bill.to(), "nextOn", bill.to().plusDays(1), "atEnd", "RENEW", "resumeOn", null, "endReason", null));
        store.place(s, anchor, period, bill.round(), parts.getFirst().since() == null ? bill.from() : parts.getFirst().since());
        set(s, values, billing.monthly(s, parts), bill.from(), action);
        return saved;
    }

    private Saved save(Sub s, Bill bill) {
        boolean automatic = !s.quiet() && !s.test() && settings.automatic(s.payRef());
        var saved = billing.save(s, bill, automatic);
        if (automatic && saved.invoice() != null && saved.total().signum() > 0) payments.charge(s, saved.invoice(), 0);
        return saved;
    }

    // ---- change

    List<Part> parts(Sub s, Change ask) {
        if (ask == null) throw Problem.invalid("Say what should change.");
        var parts = new ArrayList<Part>();
        var old = s.main();
        parts.add(part(s, ask.planId() == null || ask.planId().equals(old.plan().id()) ? old : null, ask.planId(), ask.people() == null ? old.quantity() : ask.people(), "planId"));
        if (ask.addOns() == null) parts.addAll(s.parts().subList(1, s.parts().size()));
        else for (int i = 0; i < ask.addOns().size(); i++) {
            var a = ask.addOns().get(i);
            if (a.planId() == null) throw Problem.invalidField("addOns." + i + ".planId", "Choose an add-on.");
            parts.add(part(s, s.parts().stream().skip(1).filter(p -> p.plan().id().equals(a.planId())).findFirst().orElse(null), a.planId(), a.quantity() == null ? 1 : a.quantity(), "addOns." + i + ".planId"));
        }
        var problems = Store.problems(parts);
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        return parts;
    }

    /** What the customer has already keeps its price version. */
    private Part part(Sub s, Part old, UUID plan, int quantity, String field) {
        if (old != null) return quantity == old.quantity() ? old : new Part(old.plan(), old.price(), quantity, s.is("ACTIVE") ? s.today() : old.since(), old.nextPrice());
        var found = store.plan(plan);
        var price = store.newest(plan, s.today());
        if (found.archived() || price == null) throw Problem.invalidField(field, found.name() + (found.archived() ? " is archived." : " has no price yet."));
        return new Part(found, store.price(price, s.id(), s.start() != null && s.is("ACTIVE") ? s.start() : s.today()), quantity, s.is("ACTIVE") ? s.today() : null, null);
    }

    /** Only for a running subscription, because otherwise nothing is billed now. */
    Bill preview(Sub s, List<Part> parts) { return s.is("ACTIVE") ? billing.change(s, parts) : null; }

    /** @param expected the total the person saw; when it is another one by now, they have to look again. Null for whatever it is */
    void change(Sub s, Change ask, BigDecimal expected) {
        s = roll(s);
        if (s.is("DRAFT")) throw Problem.conflict("This has not started yet. Change it with Edit.");
        if (s.is("ENDED")) throw Problem.conflict("This subscription has ended.");
        if (!s.atEnd().equals("RENEW")) throw Problem.conflict("It will stop on " + companies.get().date(s.end()) + ". Choose \"Keep going\" first.");
        var parts = parts(s, ask);
        var old = s;
        if (parts.size() == s.parts().size() && parts.stream().allMatch(p -> old.parts().stream().anyMatch(q -> q.plan().id().equals(p.plan().id()) && q.same(p)))) throw Problem.conflict("Nothing is different. Choose another plan, number or add-on.");
        var bill = preview(s, parts);
        if (bill == null) store.set(s, Store.values(parts), "changed");
        else {
            if (expected != null && expected.compareTo(bill.total()) != 0) throw Problem.conflict("The amount is different now. Look at it again before you confirm.");
            if (bill.kind().equals("PERIOD")) open(s, bill, parts, bill.from(), 0, "ACTIVE", "changed");
            else {
                save(s, bill);
                store.place(s, s.anchor(), s.periods(), s.round(), parts.getFirst().since());
                set(s, Store.values(parts), billing.monthly(s, parts), s.today(), "changed");
            }
        }
        messages.changed(again(s), bill);
    }

    // ---- pause, resume, end

    /** @param now or when the paid time is over */
    void stop(Sub s, boolean end, boolean now, LocalDate resumeOn, String reason) {
        s = roll(s);
        if (s.is("ENDED")) throw Problem.conflict("This subscription has ended already.");
        if (s.is("DRAFT")) throw Problem.conflict("This has not started yet. You can archive it.");
        if (!end && s.is("PAUSED")) throw Problem.conflict("This subscription is paused already.");
        if (!end && s.is("PLANNED")) throw Problem.conflict("This has not started yet.");
        // Nothing is running that could end later.
        if (s.is("PAUSED", "PLANNED")) now = true;
        var first = now ? s.today() : s.end();
        if (resumeOn != null && !resumeOn.isAfter(first)) throw Problem.invalidField("resumeOn", "Choose a day after " + companies.get().date(first) + ".");
        if (now) {
            finish(s, s.is("TRIAL", "ACTIVE") ? billing.stop(s) : null, end, s.today(), resumeOn, reason);
            return;
        }
        store.set(s, with("atEnd", end ? "END" : "PAUSE", "resumeOn", resumeOn, "endReason", reason), end ? "will end" : "will pause");
        messages.stopPlanned(again(s));
    }

    /** @param on the first day without it */
    private void finish(Sub s, Bill bill, boolean end, LocalDate on, LocalDate resumeOn, String reason) {
        if (bill != null) save(s, bill);
        var values = with("state", end ? "ENDED" : "PAUSED", "atEnd", "RENEW", "resumeOn", end ? null : resumeOn, "nextOn", end ? null : resumeOn);
        if (end) values.put("endedOn", on);
        if (reason != null) values.put("endReason", reason);
        set(s, values, BigDecimal.ZERO, on, end ? "ended" : "paused");
        messages.stopped(again(s), bill, reason);
    }

    void keep(Sub s) {
        if (!s.is("TRIAL", "ACTIVE") || s.atEnd().equals("RENEW")) throw Problem.conflict("This subscription is not going to stop.");
        if (!s.nextOn().isAfter(s.today())) throw Problem.conflict("Its last day has passed.");
        store.set(s, with("atEnd", "RENEW", "resumeOn", null, "endReason", null), "keeps going");
        terms.getObject().kept(s.id());
        messages.kept(again(s));
    }

    void resume(Sub s) { resume(roll(s), s.today()); }

    private void resume(Sub s, LocalDate day) {
        if (!s.is("PAUSED")) throw Problem.conflict("This subscription is not paused.");
        var bill = billing.first(s, day);
        var saved = open(s, bill, s.parts(), day, 0, "ACTIVE", "resumed");
        messages.billed(again(s), bill, saved, "Your subscription runs again.");
    }

    // ---- prices and the test clock

    /** From the next period on. Nobody else is touched. */
    static final List<String> WHY = List.of("PRICE", "UNUSED", "MISSING", "OTHER_FIRM", "SERVICE", "CLOSED", "OTHER");

    /** One of a few reasons, so a report can count them. */
    void left(UUID id, String why) {
        if (why != null && !why.isEmpty() && !WHY.contains(why)) throw Problem.invalidField("why", "Choose one from the list.");
        db.execute("UPDATE subscriptions.subscription SET left_because = ? WHERE id = ?::uuid", why == null || why.isEmpty() ? null : why, id);
    }

    void move(Sub s, UUID plan, UUID price) {
        var parts = s.parts().stream().map(p -> p.plan().id().equals(plan) ? new Part(p.plan(), p.price(), p.quantity(), p.since(), p.price().id().equals(price) ? null : price) : p).toList();
        // Without a running period there is nothing to wait for.
        store.set(s, Store.values(s.is("TRIAL", "ACTIVE") ? parts : billing.moved(s.with(parts))), "price version chosen");
        messages.priceMoved(again(s));
    }

    void clock(Sub s, LocalDate to) {
        if (!s.test()) throw Problem.conflict("Only a test subscription has a clock of its own.");
        if (to == null || !to.isAfter(s.today())) throw Problem.invalidField("to", "Choose a day after " + companies.get().date(s.today()) + ".");
        if (to.isAfter(s.today().plusYears(5))) throw Problem.invalidField("to", "Choose a day within 5 years.");
        store.set(s, with("clockOn", to), "clock moved");
        roll(again(s));
    }
}
