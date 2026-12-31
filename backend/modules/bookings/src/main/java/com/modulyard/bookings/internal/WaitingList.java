package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.WAITING;

import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** When a time is given back, the first person who waits for it gets it kept for a while. */
@Component
class WaitingList {

    static final String FREED = "bookings.freed", ANSWERED = "bookings.offer_ended";

    /** @param session or null; the date and time are clock times */
    record Freed(UUID service, UUID session, String date, String time) {}
    record Offer(UUID waiting, Freed place) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Places places;
    private final Holds holds;
    private final Settings settings;
    private final Messages messages;
    private final Jobs jobs;
    private final Company.Current companies;

    WaitingList(DSLContext db, ObjectProvider<Records> records, Places places, Holds holds, Settings settings, Messages messages, Jobs jobs, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.places = places;
        this.holds = holds;
        this.settings = settings;
        this.messages = messages;
        this.jobs = jobs;
        this.companies = companies;
    }

    void check(Draft d) {
        d.setIfEmpty("state", "WAITING");
        d.setIfEmpty("people", 1);
        if (d.get("serviceId") == null || d.get("contactId") == null) return;
        var service = places.service(d.link("serviceId"));
        if ((Integer) d.get("people") < 1 || (Integer) d.get("people") > service.capacity()) d.problem("people", "Enter between 1 and " + service.capacity() + ".");
        if (d.get("sessionId") != null) {
            var session = places.session(d.link("sessionId"), false);
            if (!session.service().equals(service.id())) d.problem("sessionId", "This is a date of another service.");
            d.set("fromDate", session.date());
            d.set("toDate", session.date());
        } else if (service.isClass()) d.problem("sessionId", "Choose which date of this class.");
        d.setIfEmpty("fromDate", companies.get().today());
        d.setIfEmpty("toDate", d.date("fromDate"));
        if (d.date("toDate").isBefore(d.date("fromDate"))) d.problem("toDate", "This is before the first day.");
        d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0, String.class) + ", " + service.name());
    }

    /** Offers the place to whoever has waited longest and can still use it. */
    void offer(Freed place) {
        var service = places.service(place.service());
        var date = LocalDate.parse(place.date());
        // More than one place in a class can be free at once.
        for (int i = 0; i < 100; i++) {
            var next = db.fetchOne("""
                    SELECT id, people FROM bookings.waiting WHERE service_id = ?::uuid AND state = 'WAITING' AND archived_at IS NULL AND session_id IS NOT DISTINCT FROM ?::uuid AND ?::date BETWEEN from_date AND to_date
                       AND people <= ? ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED""", place.service(), place.session(), date, left(service, place));
            if (next == null) return;
            var start = place.session() != null ? places.session(place.session(), false).from() : java.util.Optional.ofNullable(Places.slot(date, place.time(), service.minutes(), service.zone())).map(Places.Slot::from).orElse(Instant.MIN);
            // Nobody gets an offer they have no time to answer.
            var until = java.util.stream.Stream.of(Instant.now().plusSeconds(settings.get().offerHours() * 3600L), start.equals(Instant.MIN) ? start : start.minusSeconds(service.noticeHours() * 3600L)).min(java.util.Comparator.naturalOrder()).get();
            if (until.isBefore(Instant.now().plusSeconds(15 * 60))) return;
            String token;
            try {
                token = holds.make(service, place.session(), date, place.time(), next.get(1, Integer.class), until, next.get(0, UUID.class));
            } catch (Problem taken) {
                return;
            }
            records.getObject().set(WAITING, next.get(0, UUID.class), Map.of("state", "OFFERED"), "offered " + companies.get().date(date) + " " + place.time());
            messages.offered(next.get(0, UUID.class), service, date, place.time(), until, token);
            jobs.addAt(ANSWERED, new Offer(next.get(0, UUID.class), place), Places.utc(until.plusSeconds(1)));
            if (place.session() == null) return;
        }
    }

    private int left(Places.Service service, Freed place) {
        return place.session() == null ? service.capacity() : places.session(place.session(), true).capacity() - places.used(place.session(), Places.Except.NOTHING);
    }

    /** No answer: the next person gets the chance. */
    void ended(Offer offer) {
        var open = db.fetchOne("SELECT 1 FROM bookings.waiting w WHERE w.id = ?::uuid AND w.state = 'OFFERED' AND NOT EXISTS (SELECT 1 FROM bookings.hold h WHERE h.waiting_id = w.id AND h.ends_at > clock_timestamp()) LIMIT 1", offer.waiting());
        if (open == null) return;
        records.getObject().set(WAITING, offer.waiting(), Map.of("state", "CLOSED"), "did not answer in time");
        offer(offer.place());
    }

    void close(Rec r) { records.getObject().set(WAITING, r.id(), Map.of("state", "CLOSED"), "closed"); }

    void again(Rec r) { records.getObject().set(WAITING, r.id(), Map.of("state", "WAITING"), "waiting again"); }

    void booked(UUID waiting, UUID booking) { records.getObject().set(WAITING, waiting, Map.of("state", "BOOKED", "bookingId", booking), "booked"); }

    @Component
    static class FreedJob implements Jobs.Handler<Freed> {
        private final WaitingList list;
        private final TransactionTemplate transaction;
        FreedJob(WaitingList list, TransactionTemplate transaction) { this.list = list; this.transaction = transaction; }
        @Override public String kind() { return FREED; }
        @Override public Class<Freed> payloadType() { return Freed.class; }
        @Override public void run(Freed place) { transaction.executeWithoutResult(s -> com.modulyard.platform.Actor.withModuleRights(() -> { list.offer(place); return null; })); }
    }

    @Component
    static class OfferEndedJob implements Jobs.Handler<Offer> {
        private final WaitingList list;
        private final TransactionTemplate transaction;
        OfferEndedJob(WaitingList list, TransactionTemplate transaction) { this.list = list; this.transaction = transaction; }
        @Override public String kind() { return ANSWERED; }
        @Override public Class<Offer> payloadType() { return Offer.class; }
        @Override public void run(Offer offer) { transaction.executeWithoutResult(s -> com.modulyard.platform.Actor.withModuleRights(() -> { list.ended(offer); return null; })); }
    }

    /** Tidies up each morning. Nothing depends on it. */
    @Component
    static class Tidy implements com.modulyard.platform.Daily {
        private final DSLContext db;
        Tidy(DSLContext db) { this.db = db; }
        @Override
        public void run(LocalDate today) {
            db.execute("DELETE FROM bookings.hold WHERE ends_at < ?::timestamptz", OffsetDateTime.now().minusDays(2));
            db.execute("UPDATE bookings.waiting SET state = 'CLOSED', version = version + 1, updated_at = now() WHERE state = 'WAITING' AND to_date < ?::date", today);
        }
    }
}
