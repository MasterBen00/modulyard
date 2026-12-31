package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.BOOKING;
import static com.modulyard.bookings.Bookings.SESSION;

import com.modulyard.bookings.internal.Places.Except;
import com.modulyard.bookings.internal.Places.Service;
import com.modulyard.bookings.internal.Places.Slot;
import com.modulyard.catalogue.Prices;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What must be true of a booking or class session whenever it is saved, from any screen, import or the API. */
@Component
class BookingRules {

    static final String OVERRIDE = "bookings.rules.override";
    static final List<String> ACTIVE = List.of("BOOKED", "ARRIVED");

    private final DSLContext db;
    private final Places places;
    private final ObjectProvider<Records> records;
    private final ContactLookup contacts;
    private final Prices prices;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Jobs jobs;

    BookingRules(DSLContext db, Places places, ObjectProvider<Records> records, ContactLookup contacts, Prices prices, Numbers numbers, Company.Current companies, Jobs jobs) {
        this.db = db;
        this.places = places;
        this.records = records;
        this.contacts = contacts;
        this.prices = prices;
        this.numbers = numbers;
        this.companies = companies;
        this.jobs = jobs;
    }

    static List<UUID> resources(List<Map<String, Object>> lines) { return lines.stream().map(l -> (UUID) l.get("resourceId")).filter(java.util.Objects::nonNull).distinct().toList(); }

    static List<Map<String, Object>> lines(List<UUID> resources) { return resources.stream().map(r -> (Map<String, Object>) new HashMap<String, Object>(Map.of("resourceId", r))).toList(); }

    private static boolean changed(Draft d, String... fields) {
        for (var f : fields) if (!java.util.Objects.equals(d.get(f), d.before().get(f))) return true;
        return false;
    }

    // ---- bookings

    void check(Draft d) {
        if (d.isNew()) {
            d.set("state", "BOOKED");
            d.setIfEmpty("channel", "DESK");
            d.set("moves", 0);
            d.set("kept", BigDecimal.ZERO);
        }
        if (d.get("serviceId") == null || d.get("contactId") == null) return;
        var service = places.service(d.link("serviceId"));
        d.setIfEmpty("people", 1);
        if (d.isNew() || changed(d, "contactId")) {
            var contact = contacts.get(d.link("contactId"));
            if (contact.blocked()) d.problem("contactId", "New bookings are blocked for this contact: " + contact.blockReason());
        }
        boolean moved = d.isNew() || changed(d, "serviceId", "sessionId", "date", "time", "minutes") || !resources(d.lines("resources")).equals(resources(d.before().lines("resources")));
        if (moved || changed(d, "people", "outsideHours")) {
            if (d.isNew() && service.archived()) d.problem("serviceId", "This service is not offered any more.");
            if (d.yes("outsideHours") && (moved || changed(d, "outsideHours")) && !Actor.current().can(OVERRIDE)) d.problem("outsideHours", "You do not have permission to book outside working hours.");
            if (service.isClass()) inClass(d, service, moved);
            else inPlace(d, service, moved);
            if (!d.problems().isEmpty()) return;
            // The time that was given up may suit someone on the waiting list.
            if (!d.isNew() && (moved || (service.isClass() && (Integer) d.get("people") < (Integer) d.before().get("people")))) freed(d.before());
        }
        if (d.isNew() || changed(d, "serviceId", "sessionId")) d.set("meetingLink", meeting(service.id(), d.link("sessionId")));
        price(d, service);
        if (d.isNew()) {
            for (var r : resources(d.lines("resources"))) {
                var person = db.fetchOne("SELECT user_id FROM bookings.resource WHERE id = ?::uuid AND user_id IS NOT NULL", r);
                if (person != null) d.set("ownerId", person.get(0, UUID.class));
            }
            // Who gives a class looks after the people in it.
            var teacher = d.get("sessionId") == null ? null : db.fetchOne("SELECT r.user_id FROM bookings.session_resource s JOIN bookings.resource r ON r.id = s.resource_id WHERE s.parent_id = ?::uuid AND r.user_id IS NOT NULL ORDER BY s.position LIMIT 1", (Object) d.link("sessionId"));
            if (teacher != null) d.set("ownerId", teacher.get(0, UUID.class));
            d.set("number", numbers.next("BKG", d.date("date"), d.link("branchId")));
        }
    }

    /** A room with a name that nobody can guess. Everyone in a class meets in the same one. */
    private String meeting(UUID service, UUID session) {
        if (session != null) return db.fetchSingle("SELECT meeting_link FROM bookings.session WHERE id = ?::uuid", session).get(0, String.class);
        var at = db.fetchOne("SELECT g.meeting_url FROM bookings.service s JOIN bookings.settings g ON g.company_id = s.company_id WHERE s.id = ?::uuid AND s.video AND g.meeting_url IS NOT NULL", service);
        return at == null ? null : at.get(0, String.class) + UUID.randomUUID();
    }

    private void set(Draft d, Slot slot, UUID branch) {
        d.set("date", slot.date());
        d.set("time", slot.time());
        d.set("minutes", slot.minutes());
        d.set("timeZone", slot.zone().getId());
        d.set("startsAt", Places.utc(slot.from()));
        d.set("endsAt", Places.utc(slot.to()));
        d.set("branchId", branch);
    }

    private void inClass(Draft d, Service service, boolean moved) {
        if (d.get("sessionId") == null) {
            d.problem("sessionId", "Choose which date of this class.");
            return;
        }
        int people = (Integer) d.get("people");
        var before = d.isNew() ? null : d.before().link("sessionId");
        // Both in the same order, so two people who swap places never wait for each other.
        for (var id : java.util.stream.Stream.of(d.link("sessionId"), before).filter(java.util.Objects::nonNull).distinct().sorted().toList()) places.session(id, true);
        var session = places.session(d.link("sessionId"), true);
        if (!session.service().equals(service.id())) d.problem("sessionId", "This is a date of another service.");
        else if (moved && !session.planned()) d.problem("sessionId", "This class was cancelled.");
        else if (moved) rules(d, "sessionId", service, session.date(), session.from());
        var except = d.isNew() ? Except.NOTHING : Except.booking(d.before().id());
        int left = session.capacity() - places.used(session.id(), except);
        if (people < 1) d.problem("people", "Enter at least 1.");
        else if (people > left) d.problem("people", full(session.capacity(), left));
        if (!d.problems().isEmpty()) return;
        if (before != null && !before.equals(session.id())) places.count(before, except);
        set(d, new Slot(session.date(), session.time(), session.minutes(), ZoneId.of(session.zone()), session.from(), session.to()), session.branch());
        d.set("resources", List.of());
    }

    static String full(int capacity, int left) {
        return left <= 0 ? "All " + capacity + " places are taken." : "Only " + left + " of " + capacity + " places " + (left == 1 ? "is" : "are") + " left.";
    }

    private void inPlace(Draft d, Service service, boolean moved) {
        if (d.get("sessionId") != null) d.problem("sessionId", "Only a class has fixed dates. Leave this empty.");
        int people = (Integer) d.get("people");
        if (people < 1) d.problem("people", "Enter at least 1.");
        if (people > service.capacity()) d.problem("people", service.capacity() == 1 ? "This is for one person." : "There is room for " + service.capacity() + ".");
        if (d.get("minutes") == null || (!d.isNew() && changed(d, "serviceId") && !changed(d, "minutes"))) d.set("minutes", service.minutes());
        var slot = slot(d, service);
        if (slot == null) return;
        if (moved) rules(d, "time", service, slot.date(), slot.from());
        if (!d.problems().isEmpty()) return;
        // People and things of the old service do not belong to the new one, unless they were chosen again.
        var wanted = !d.isNew() && changed(d, "serviceId") && resources(d.lines("resources")).equals(resources(d.before().lines("resources"))) ? List.<UUID>of() : resources(d.lines("resources"));
        find(d, service, slot, wanted, d.isNew() ? Except.NOTHING : Except.booking(d.before().id()));
        set(d, slot, service.branch());
    }

    /** Reads the date, time and length, or says what is wrong with them. */
    private Slot slot(Draft d, Service service) {
        if (d.get("date") == null) d.problem("date", "Choose a day.");
        if (!Places.isTime(d.text("time"))) d.problem("time", "Enter a time such as 09:30 or 14:00.");
        int minutes = (Integer) d.get("minutes");
        if (minutes < 5 || minutes > 1440) d.problem("minutes", "Enter between 5 and 1440 minutes.");
        if (service.needs().isEmpty()) d.problem("serviceId", "Nobody and nothing can be booked for this service yet. Add people, rooms or equipment to it first.");
        if (!d.problems().isEmpty()) return null;
        // A time that was agreed keeps its own time zone, even when the branch gets another one.
        boolean same = !d.isNew() && !changed(d, "serviceId", "date", "time");
        var slot = Places.slot(d.date("date"), d.text("time"), minutes, same ? ZoneId.of(d.before().text("timeZone")) : service.zone());
        if (slot == null) d.problem("time", Places.skipped().text());
        return slot;
    }

    /** Notice time and booking window. Someone who may go around them, or who stands at the desk, is not held up. */
    private void rules(Draft d, String field, Service service, LocalDate date, Instant start) {
        if (Actor.current().can(OVERRIDE) || "WALK_IN".equals(d.text("channel"))) return;
        var rule = places.rule(service, date, start);
        if (rule != null) d.problem(field, rule.text());
    }

    /** Locks everyone who could be chosen, then takes the first free ones. */
    private void find(Draft d, Service service, Slot slot, List<UUID> wanted, Except except) {
        var all = new LinkedHashSet<>(service.all());
        all.addAll(wanted);
        places.lock(all);
        var plan = places.plan(all, slot.date().minusDays(1), slot.date().plusDays(1), except, true);
        var chosen = plan.choose(service, slot, wanted, d.yes("outsideHours"));
        if (chosen == null) d.problem("time", String.join(" ", plan.why(service, slot, wanted, d.yes("outsideHours")).stream().map(Places.Reason::text).distinct().toList()));
        else if (!chosen.equals(resources(d.lines("resources")))) d.set("resources", lines(chosen));
    }

    /** With tax, so it is what the customer pays. @param time such as 09:30, or null for the usual price; @param who the people and rooms that are booked, whose changes come on top */
    BigDecimal price(Service service, int people, UUID contact, LocalDate date, String time, List<UUID> who) { return price(service, people, contact, date, time, who, Except.NOTHING); }

    /** @param except what does not count when we look how full the day is, such as the booking itself */
    BigDecimal price(Service service, int people, UUID contact, LocalDate date, String time, List<UUID> who, Except except) {
        var one = service.price();
        if (one == null && service.item() != null) {
            try {
                one = prices.find(new Prices.Ask(service.item(), null, BigDecimal.ONE, contact, null, date)).amount();
            } catch (Problem noPrice) { /* It is then free until someone enters a price. */ }
        }
        if (one == null) return BigDecimal.ZERO;
        if (time != null) one = one.multiply(BigDecimal.valueOf(100).add(change(service, date, time, except))).movePointLeft(2);
        if (!who.isEmpty()) one = one.multiply(BigDecimal.valueOf(100).add(db.fetchSingle("SELECT greatest(coalesce(sum(percent), 0), -100) FROM bookings.resource WHERE id = ANY(?::uuid[])", (Object) who.toArray(UUID[]::new)).get(0, BigDecimal.class))).movePointLeft(2);
        return (service.perPerson() ? one.multiply(BigDecimal.valueOf(people)) : one).setScale(decimals(), RoundingMode.HALF_UP);
    }

    /** In percent. The time that counts is the one at which the booking starts. */
    BigDecimal change(Service service, LocalDate date, String time, Except except) {
        int ahead = (int) java.time.temporal.ChronoUnit.DAYS.between(com.modulyard.platform.Today.in(service.zone()), date);
        var found = db.fetch("""
                SELECT percent, full_from FROM bookings.price_rule r WHERE active AND archived_at IS NULL AND (service_id IS NULL OR service_id = ?::uuid) AND (from_day IS NULL OR from_day <= ?::date) AND (to_day IS NULL OR to_day >= ?::date)
                   AND (from_time IS NULL OR from_time <= ?) AND (to_time IS NULL OR to_time > ?) AND (days_most IS NULL OR days_most >= ?) AND (days_least IS NULL OR days_least <= ?)
                   AND (NOT EXISTS (SELECT 1 FROM bookings.price_rule_day d WHERE d.parent_id = r.id) OR EXISTS (SELECT 1 FROM bookings.price_rule_day d WHERE d.parent_id = r.id AND d.weekday = ?))
                 ORDER BY service_id IS NULL, full_from DESC NULLS LAST, id DESC""", service.id(), date, date, time, time, ahead, ahead, date.getDayOfWeek().name());
        Integer full = null;
        for (var rule : found) {
            var from = rule.get(1, Integer.class);
            if (from != null && full == null) full = places.full(service, date, time, except);
            if (from == null || full >= from) return rule.get(0, BigDecimal.class);
        }
        return BigDecimal.ZERO;
    }

    int decimals() { return Company.decimals(companies.get().currencyCode()); }

    BigDecimal deposit(Service service, BigDecimal price) {
        return service.depositPercent() == null ? BigDecimal.ZERO : price.multiply(service.depositPercent()).movePointLeft(2).setScale(decimals(), RoundingMode.HALF_UP);
    }

    /** Moved to a time that costs more or less. */
    private boolean dearer(Draft d, Service service) {
        return changed(d, "date", "time") && change(service, d.before().date("date"), d.before().text("time"), Except.booking(d.before().id())).compareTo(change(service, d.date("date"), d.text("time"), Except.booking(d.before().id()))) != 0;
    }

    private void price(Draft d, Service service) {
        int people = (Integer) d.get("people");
        var mine = d.isNew() ? Except.NOTHING : Except.booking(d.before().id());
        boolean again = !d.isNew() && (changed(d, "serviceId", "people") || dearer(d, service)) && !changed(d, "price");
        if (d.get("price") == null || again) {
            // Another person at the same time costs the customer nothing more, as that is mostly our own change.
            // A price that someone typed stays, unless the service itself is another one.
            var old = again && !changed(d, "serviceId") ? price(service, (Integer) d.before().get("people"), d.link("contactId"), d.before().date("date"), d.before().text("time"), resources(d.before().lines("resources")), mine) : null;
            if (old == null || old.compareTo(d.before().number("price")) == 0) {
                boolean usual = d.isNew() || changed(d, "serviceId") || d.before().number("deposit").compareTo(deposit(service, d.before().number("price"))) == 0;
                d.set("price", price(service, people, d.link("contactId"), d.date("date"), d.text("time"), resources(d.lines("resources")), mine));
                if (!d.isNew() && usual && !changed(d, "deposit")) d.set("deposit", null);
            }
        }
        if (d.number("price").signum() < 0) d.problem("price", "This cannot be below zero.");
        d.setIfEmpty("deposit", deposit(service, d.number("price")));
        if (d.number("deposit").signum() < 0) d.problem("deposit", "This cannot be below zero.");
        else if (d.number("deposit").compareTo(d.number("price")) > 0) d.problem("deposit", "This is more than the price.");
    }

    /** Keeps what is taken equal to what the booking says. */
    void saved(Rec r) {
        if (r.get("sessionId") != null) places.count(r.link("sessionId"), Except.NOTHING);
        if (r.get("sessionId") != null || !List.of("BOOKED", "ARRIVED", "DONE").contains(r.text("state"))) places.giveBack("booking_id", r.id());
        else {
            var s = places.service(r.link("serviceId"));
            places.take("booking_id", r.id(), resources(r.lines("resources")), Places.instant(r.get("startsAt")), Places.instant(r.get("endsAt")), s.prepare(), s.clean());
        }
    }

    static Optional<String> locked(Rec r) {
        return switch (r.text("state")) {
            case "DONE" -> Optional.of("This booking is finished. Put it back to booked to change it.");
            case "NO_SHOW" -> Optional.of("The customer did not come. Put it back to booked to change it.");
            case "CANCELLED" -> Optional.of("This booking was cancelled. Make a new one instead.");
            default -> Optional.empty();
        };
    }

    void archive(Rec r) {
        if (ACTIVE.contains(r.text("state"))) throw Problem.conflict("Cancel this booking first, so that its time is free again.");
    }

    /** Someone who waits for this time may get it. This runs a moment later, when the change is saved. */
    void freed(Rec r) {
        if (Places.instant(r.get("startsAt")).isBefore(Instant.now())) return;
        jobs.add(WaitingList.FREED, new WaitingList.Freed(r.link("serviceId"), r.link("sessionId"), r.date("date").toString(), r.text("time")));
    }

    // ---- class sessions

    void checkSession(Draft d) {
        if (d.isNew()) d.set("state", "PLANNED");
        if (d.get("serviceId") == null) return;
        var service = places.service(d.link("serviceId"));
        if (!service.isClass()) d.problem("serviceId", "Only a class has fixed dates. People book other services at any free time.");
        if (d.yes("outsideHours") && !Actor.current().can(OVERRIDE)) d.problem("outsideHours", "You do not have permission to plan outside working hours.");
        if (!d.isNew() && changed(d, "serviceId")) d.problem("serviceId", "Plan a new class for another service.");
        d.setIfEmpty("minutes", service.minutes());
        d.setIfEmpty("capacity", service.capacity());
        int capacity = (Integer) d.get("capacity");
        int used = d.isNew() ? 0 : places.used(d.before().id(), Except.NOTHING);
        if (capacity < 1) d.problem("capacity", "Enter at least 1.");
        else if (capacity < used) d.problem("capacity", used + " places are booked already.");
        var slot = slot(d, service);
        if (slot == null || !d.problems().isEmpty()) return;
        find(d, service, slot, resources(d.lines("resources")), d.isNew() ? Except.NOTHING : new Except(null, d.before().id(), null));
        set(d, slot, service.branch());
        if (d.isNew()) d.set("meetingLink", meeting(service.id(), null));
        d.set("name", service.name() + ", " + companies.get().date(slot.date()) + " " + slot.time());
    }

    void savedSession(Rec s) {
        if (!s.is("state", "PLANNED")) {
            places.giveBack("session_id", s.id());
            return;
        }
        var service = places.service(s.link("serviceId"));
        places.take("session_id", s.id(), resources(s.lines("resources")), Places.instant(s.get("startsAt")), Places.instant(s.get("endsAt")), service.prepare(), service.clean());
        // Everyone in the class moves with it.
        for (var b : db.fetch("SELECT id FROM bookings.booking WHERE session_id = ?::uuid AND state IN ('BOOKED', 'ARRIVED') AND archived_at IS NULL AND (starts_at, ends_at) IS DISTINCT FROM (?::timestamptz, ?::timestamptz) ORDER BY id", s.id(), s.get("startsAt"), s.get("endsAt")).getValues(0, UUID.class)) {
            var values = new HashMap<String, Object>();
            for (var f : List.of("date", "time", "minutes", "timeZone", "startsAt", "endsAt", "branchId")) values.put(f, s.get(f));
            records.getObject().set(BOOKING, b, values, "moved with the class");
        }
        if (Places.instant(s.get("startsAt")).isAfter(Instant.now()) && db.fetchOne("SELECT 1 FROM bookings.waiting WHERE session_id = ?::uuid AND state = 'WAITING' LIMIT 1", s.id()) != null) {
            jobs.add(WaitingList.FREED, new WaitingList.Freed(s.link("serviceId"), s.id(), s.date("date").toString(), s.text("time")));
        }
    }

    void archiveSession(Rec s) {
        if (s.is("state", "PLANNED")) throw Problem.conflict("Cancel this class first.");
    }

    // ---- repeating

    /** @param skip leaves out days that are not free, instead of planning nothing at all */
    record Repeat(String step, int every, int times, boolean skip) {}
    record Repeated(int made, List<String> skipped) {}

    /** The same clock time on every date, whatever the clocks do in between. */
    Repeated repeat(String type, Rec first, Repeat ask) {
        boolean session = type.equals(SESSION);
        if (!session && first.get("sessionId") != null) throw Problem.invalid("Repeat the class itself, then book the dates.");
        if (!(session ? List.of("PLANNED") : ACTIVE).contains(first.text("state"))) throw Problem.conflict("Only something that is still planned can repeat.");
        if (ask.step() == null || !List.of("DAY", "WEEK", "MONTH").contains(ask.step())) throw Problem.invalidField("step", "Choose days, weeks or months.");
        if (ask.every() < 1 || ask.every() > 52) throw Problem.invalidField("every", "Enter between 1 and 52.");
        if (ask.times() < 1 || ask.times() > 104) throw Problem.invalidField("times", "Enter between 1 and 104.");
        var service = places.service(first.link("serviceId"));
        var wanted = resources(first.lines("resources"));
        var all = new LinkedHashSet<>(service.all());
        all.addAll(wanted);
        places.lock(all);
        var dates = new ArrayList<LocalDate>();
        for (int i = 1; i <= ask.times(); i++) {
            long n = (long) i * ask.every();
            dates.add(switch (ask.step()) { case "DAY" -> first.date("date").plusDays(n); case "WEEK" -> first.date("date").plusWeeks(n); default -> first.date("date").plusMonths(n); });
        }
        var plan = places.plan(all, first.date("date"), dates.getLast().plusDays(1), Except.NOTHING, true);
        var good = new ArrayList<LocalDate>();
        var bad = new ArrayList<String>();
        var company = companies.get();
        Slot last = Places.slot(first.date("date"), first.text("time"), (Integer) first.get("minutes"), service.zone());
        boolean anyHours = first.yes("outsideHours") && Actor.current().can(OVERRIDE);
        for (var date : dates) {
            var slot = Places.slot(date, first.text("time"), (Integer) first.get("minutes"), service.zone());
            var why = slot == null ? Places.skipped() : session || Actor.current().can(OVERRIDE) ? null : places.rule(service, date, slot.from());
            if (why == null && plan.choose(service, slot, wanted, anyHours) == null) why = plan.why(service, slot, wanted, anyHours).getFirst();
            // Daily bookings of many hours could also run into each other.
            if (why == null && last != null && last.to().plusSeconds((service.clean() + service.prepare()) * 60L).isAfter(slot.from())) why = new Places.Reason("TAKEN", "The one before it has not ended yet.", null, null);
            if (why != null) bad.add(company.date(date) + ": " + why.text());
            else {
                good.add(date);
                last = slot;
            }
        }
        if (!bad.isEmpty() && !ask.skip()) throw Problem.conflict("Nothing was planned, as some days are not free. " + String.join(" ", bad.subList(0, Math.min(bad.size(), 5))) + (bad.size() > 5 ? " And " + (bad.size() - 5) + " more." : ""));
        if (good.isEmpty()) throw Problem.conflict("None of these days is free.");
        var series = first.text("series");
        if (series == null) {
            series = UUID.randomUUID().toString();
            records.getObject().set(type, first.id(), Map.of("series", series), "repeated");
        }
        for (var date : good) {
            var values = new HashMap<String, Object>();
            for (var f : session ? List.of("serviceId", "time", "minutes", "capacity", "outsideHours", "note", "ownerId") : List.of("serviceId", "contactId", "time", "minutes", "people", "price", "deposit", "outsideHours", "note", "ownerId")) values.put(f, first.get(f));
            values.put("date", date);
            values.put("series", series);
            values.put("resources", lines(wanted));
            records.getObject().make(type, values);
        }
        return new Repeated(good.size(), bad);
    }
}
