package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.BOOKING;
import static com.modulyard.bookings.Bookings.SESSION;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What happens to a booking after it is made: check in, finished, no-show, cancelled. */
@Component
class BookingSteps {

    static final String BY_CUSTOMER = "Cancelled online by the customer.";

    /** @param freeHours until when it costs nothing; @param ask late changes need a call; @param mostMoves null for any number */
    record Rule(String name, int freeHours, boolean ask, BigDecimal keep, Integer mostMoves, BigDecimal noShowFee) {
        static final Rule NONE = new Rule(null, 0, false, BigDecimal.ZERO, null, null);
        Instant until(Instant start) { return start.minusSeconds(freeHours * 3600L); }
    }

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final BookingRules rules;
    private final BookingMoney money;
    private final Company.Current companies;

    BookingSteps(DSLContext db, ObjectProvider<Records> records, BookingRules rules, BookingMoney money, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.rules = rules;
        this.money = money;
        this.companies = companies;
    }

    Rule rule(UUID service) {
        var r = db.fetchOne("SELECT c.name, c.free_hours, c.late, c.keep_percent, c.most_moves, c.no_show_fee FROM bookings.service s JOIN bookings.cancel_rule c ON c.id = s.cancel_rule_id WHERE s.id = ?::uuid", service);
        return r == null ? Rule.NONE : new Rule(r.get(0, String.class), r.get(1, Integer.class), r.get(2, String.class).equals("ASK"), r.get(3, BigDecimal.class), r.get(4, Integer.class), r.get(5, BigDecimal.class));
    }

    /** For one booking, never more than its price, or null. */
    BigDecimal fee(UUID service, BigDecimal price) {
        var fee = rule(service).noShowFee();
        return fee == null || price == null || price.signum() <= 0 ? null : fee.min(price);
    }

    void waive(Rec r) { records.getObject().set(BOOKING, r.id(), Map.of("feeWaivedAt", Places.utc(Instant.now())), "let off the no-show fee"); }

    static boolean started(Rec r) { return !Places.instant(r.get("startsAt")).isAfter(Instant.now()); }

    /** The part of the paid deposit that stays with us. */
    BigDecimal kept(Rec r) {
        var rule = rule(r.link("serviceId"));
        var paid = money.paid(r.id()).min(r.number("deposit")).max(BigDecimal.ZERO);
        return paid.multiply(rule.keep()).movePointLeft(2).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
    }

    void arrive(Rec r) { records.getObject().set(BOOKING, r.id(), Map.of("state", "ARRIVED", "arrivedAt", Places.utc(Instant.now())), "checked in"); }

    /** Shown on the screen in the waiting room. Calling again shows it again. */
    void call(Rec r) { records.getObject().set(BOOKING, r.id(), Map.of("calledAt", Places.utc(Instant.now())), "called in"); }

    void finish(Rec r) { records.getObject().set(BOOKING, r.id(), Map.of("state", "DONE", "finishedAt", Places.utc(Instant.now())), "finished"); }

    void noShow(Rec r) { records.getObject().set(BOOKING, r.id(), Map.of("state", "NO_SHOW", "kept", kept(r)), "marked as no-show"); }

    /** For a wrong click. */
    void back(Rec r) {
        if (money.invoice(r) != null) throw Problem.conflict("This booking has an invoice. Correct the invoice first.");
        var values = new HashMap<String, Object>();
        values.put("state", "BOOKED");
        values.put("arrivedAt", null);
        values.put("calledAt", null);
        values.put("finishedAt", null);
        values.put("kept", BigDecimal.ZERO);
        // The time may have been given to someone else after a no-show. Taking it again then fails with a clear message.
        records.getObject().set(BOOKING, r.id(), values, "put back to booked");
    }

    boolean late(Rec r) {
        var rule = rule(r.link("serviceId"));
        return rule.name() != null && Instant.now().isAfter(rule.until(Places.instant(r.get("startsAt"))));
    }

    void cancel(Rec r) { cancel(r, null, false, true); }

    /** @param waive keeps nothing of the deposit, even when it is late; @param offer whether someone on the waiting list may get the place */
    void cancel(Rec r, String reason, boolean waive, boolean offer) {
        if (!BookingRules.ACTIVE.contains(r.text("state"))) throw Problem.conflict("This booking is not open any more. Reload to see what changed.");
        boolean late = late(r);
        var values = new HashMap<String, Object>();
        values.put("state", "CANCELLED");
        values.put("cancelledAt", Places.utc(Instant.now()));
        values.put("cancelReason", reason);
        values.put("late", late);
        values.put("kept", late && !waive ? kept(r) : BigDecimal.ZERO);
        records.getObject().set(BOOKING, r.id(), values, "cancelled");
        if (offer) rules.freed(r);
    }

    /** @return how many were cancelled */
    int cancelLater(Rec r, String reason, boolean waive) {
        var later = db.fetch("SELECT id FROM bookings.booking WHERE series = ? AND state IN ('BOOKED', 'ARRIVED') AND archived_at IS NULL AND starts_at >= ?::timestamptz ORDER BY id", r.text("series"), r.get("startsAt")).getValues(0, UUID.class);
        for (var id : later) cancel(records.getObject().lock(BOOKING, id), reason, waive, true);
        return later.size();
    }

    /** Nobody loses money when we cancel the class ourselves. */
    void cancelSession(Rec s) {
        for (var id : db.fetch("SELECT id FROM bookings.booking WHERE session_id = ?::uuid AND state IN ('BOOKED', 'ARRIVED') AND archived_at IS NULL ORDER BY id", s.id()).getValues(0, UUID.class)) {
            var r = com.modulyard.platform.Actor.withModuleRights(() -> records.getObject().lock(BOOKING, id));
            cancel(r, "The class was cancelled.", true, false);
        }
        records.getObject().set(SESSION, s.id(), Map.of("state", "CANCELLED"), "cancelled");
        db.execute("UPDATE bookings.waiting SET state = 'CLOSED', version = version + 1, updated_at = now() WHERE session_id = ?::uuid AND state IN ('WAITING', 'OFFERED')", s.id());
    }
}
