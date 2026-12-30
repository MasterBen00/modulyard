package com.modulyard.bookings.internal;

import com.modulyard.bookings.internal.Places.Except;
import com.modulyard.bookings.internal.Places.Service;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Keeps a place for a short time. Nothing has to clean up: a hold stops counting the moment its time is over. */
@Component
class Holds {

    /** @param resources who and what it keeps; empty for a class */
    record Hold(UUID id, UUID service, UUID session, LocalDate date, String time, int people, UUID waiting, Instant until, List<UUID> resources, BigDecimal price, BigDecimal quotedFee) {}

    private final DSLContext db;
    private final Places places;

    Holds(DSLContext db, Places places) {
        this.db = db;
        this.places = places;
    }

    /** Always follows the rules for customers. @return the secret code of the hold */
    String make(Service service, UUID session, LocalDate date, String time, int people, Instant until, UUID waiting) {
        if (people < 1) throw Problem.invalidField("people", "Enter at least 1.");
        List<UUID> chosen = List.of();
        Places.Slot slot = null;
        if (service.isClass()) {
            if (session == null) throw Problem.invalidField("session", "Choose a date.");
            var s = places.session(session, true);
            if (!s.service().equals(service.id()) || !s.planned()) throw Problem.notFound();
            stop(places.rule(service, s.date(), s.from()));
            int left = s.capacity() - places.used(s.id(), Except.NOTHING);
            if (people > left) throw Problem.conflict(BookingRules.full(s.capacity(), left));
            date = s.date();
            time = s.time();
        } else {
            if (people > service.capacity()) throw Problem.invalidField("people", service.capacity() == 1 ? "This is for one person." : "There is room for " + service.capacity() + ".");
            slot = date == null || !Places.isTime(time) ? null : Places.slot(date, time, service.minutes(), service.zone());
            if (slot == null) throw Problem.conflict("Choose one of the free times.");
            stop(places.rule(service, date, slot.from()));
            places.lock(service.all());
            var plan = places.plan(service.all(), date.minusDays(1), date.plusDays(1), Except.NOTHING, true);
            chosen = service.needs().isEmpty() ? null : plan.choose(service, slot, List.of(), false);
            if (chosen == null) throw Problem.conflict(service.needs().isEmpty() ? "This cannot be booked yet." : plan.why(service, slot, List.of(), false).getFirst().neutral());
        }
        var token = Tokens.make();
        var id = db.fetchSingle("INSERT INTO bookings.hold (company_id, token_hash, service_id, session_id, date, time, people, waiting_id, ends_at) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::date, ?, ?, ?::uuid, ?::timestamptz) RETURNING id",
                Actor.current().requireCompany(), Tokens.hash(token), service.id(), session, date, time, people, waiting, Places.utc(until)).get(0, UUID.class);
        if (session != null) places.count(session, Except.NOTHING);
        else places.take("hold_id", id, chosen, slot.from(), slot.to(), service.prepare(), service.clean());
        return token;
    }

    private static void stop(Places.Reason reason) {
        if (reason != null) throw Problem.conflict(reason.neutral());
    }

    /** Locks it, so it can become only one booking. Null when its time is over. */
    Hold find(String token) {
        var r = db.fetchOne("SELECT id, service_id, session_id, date, time, people, waiting_id, ends_at, price, quoted_fee FROM bookings.hold WHERE token_hash = ? AND ends_at > clock_timestamp() FOR UPDATE", Tokens.hash(token));
        if (r == null) return null;
        var id = r.get(0, UUID.class);
        return new Hold(id, r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, LocalDate.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, UUID.class), r.get(7, OffsetDateTime.class).toInstant(),
                db.fetch("SELECT resource_id FROM bookings.taken WHERE hold_id = ?::uuid ORDER BY id", id).getValues(0, UUID.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class));
    }

    void quote(Hold hold, BigDecimal price, BigDecimal fee) {
        db.execute("UPDATE bookings.hold SET price = ?, quoted_fee = ? WHERE id = ?::uuid", price, fee, hold.id());
    }

    void end(Hold hold) {
        if (hold.session() != null) places.session(hold.session(), true);
        db.execute("DELETE FROM bookings.hold WHERE id = ?::uuid", hold.id());
        if (hold.session() != null) places.count(hold.session(), Except.NOTHING);
    }
}
