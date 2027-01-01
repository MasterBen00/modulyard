package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.*;

import com.modulyard.bookings.internal.Places.Except;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The front desk: the calendar, free times, moving, cancelling, repeating and money. */
@RestController
@RequestMapping("/api/bookings")
class BookingsController {

    record Open(int from, int to) {}
    /** @param off why there are no hours, or null; minutes count from midnight where the resource is */
    record DayView(LocalDate date, List<Open> open, String off) {}
    record ResourceView(UUID id, String name, String kind, UUID branch, String zone, List<DayView> days) {}
    /** @param kind BOOKING, SESSION, HOLD, or BUSY for a booking this person may not see */
    record Block(UUID resource, LocalDate date, int from, int to, int prepare, int clean, String kind, UUID id, Integer version, String title, String about, String state, boolean canMove) {}
    record Place(UUID id, String name) {}
    record Calendar(LocalDate today, List<Place> branches, List<ResourceView> resources, List<Block> blocks) {}

    record Move(int version, LocalDate date, String time, UUID fromResource, UUID toResource, Boolean outsideHours, UUID serviceId) {}
    record Cancel(String reason, boolean keepNothing, boolean later) {}
    record WalkIn(UUID serviceId, UUID contactId, String name, String phone, Integer people, UUID resourceId, UUID sessionId, boolean outsideHours) {}
    record Made(UUID id) {}
    record Link(String url) {}
    record Count(int count) {}
    record BranchZone(UUID id, String name, String timeZone) {}
    record SettingsView(Settings.Values values, String page, String companyZone, List<BranchZone> branches) {}
    record SettingsChange(Settings.Values values, List<BranchZone> branches) {}
    /** @param late when cancelling now is after the free time; @param keep what is then kept of the deposit, % */
    record Now(boolean late, BigDecimal keep, String rule, long later) {}
    record Free(List<Places.FreeDay> days, List<SessionView> sessions, String zone) {}
    record SessionView(UUID id, LocalDate date, String time, int left, int capacity) {}

    private final DSLContext db;
    private final Records records;
    private final Places places;
    private final Visits visits;
    private final BookingRules rules;
    private final BookingSteps steps;
    private final BookingMoney money;
    private final Messages messages;
    private final Settings settings;
    private final Access access;
    private final Company.Current companies;

    private final VisitForms forms;
    private final StaffCalendar staffCalendar;
    BookingsController(Visits visits, VisitForms forms, DSLContext db, Records records, Places places, BookingRules rules, BookingSteps steps, BookingMoney money, Messages messages, Settings settings, Access access, Company.Current companies, StaffCalendar staffCalendar) {
        this.staffCalendar = staffCalendar;
        this.visits = visits;
        this.forms = forms;
        this.db = db;
        this.records = records;
        this.places = places;
        this.rules = rules;
        this.steps = steps;
        this.money = money;
        this.messages = messages;
        this.settings = settings;
        this.access = access;
        this.companies = companies;
    }

    // ---- the calendar

    @GetMapping("/calendar-feed")
    @Transactional(readOnly = true)
    public StaffCalendar.Feed feed() { return staffCalendar.mine(); }

    @PostMapping("/calendar-feed")
    @Transactional
    public StaffCalendar.Address makeFeed() { return staffCalendar.make(); }

    @PostMapping("/calendar-feed/revoke")
    @Transactional
    public StaffCalendar.Feed revokeFeed() { return staffCalendar.revoke(); }

    private static int minute(Instant moment, LocalDate date, ZoneId zone) {
        var local = moment.atZone(zone);
        return local.toLocalDate().isBefore(date) ? 0 : local.toLocalDate().isAfter(date) ? 1440 : local.getHour() * 60 + local.getMinute();
    }

    @GetMapping("/calendar")
    @Transactional(readOnly = true)
    public Calendar calendar(@RequestParam LocalDate from, @RequestParam(defaultValue = "1") int days) {
        if (days < 1 || days > 7) throw Problem.invalid("Show between 1 and 7 days.");
        var limit = access.limit(BOOKING + ".view");
        var to = from.plusDays(days - 1);
        var ids = db.fetch("SELECT id FROM bookings.resource WHERE archived_at IS NULL ORDER BY CASE kind WHEN 'PERSON' THEN 1 WHEN 'ROOM' THEN 2 ELSE 3 END, name, id").getValues(0, UUID.class);
        var plan = places.plan(ids, from, to, Except.NOTHING, false);
        var bound = new ArrayList<Object>(List.of(from.minusDays(1), to.plusDays(1)));
        bound.addAll(limit.values());
        record Booked(Integer version, String title, String about, String state) {}
        var bookings = new HashMap<UUID, Booked>();
        for (var r : db.fetch("SELECT t.id, t.version, c.name, s.name, t.people, t.state FROM bookings.booking t JOIN contacts.contact c ON c.id = t.contact_id JOIN bookings.service s ON s.id = t.service_id WHERE t.archived_at IS NULL AND t.session_id IS NULL AND t.date BETWEEN ?::date AND ?::date" + limit.sql(), bound.toArray())) {
            bookings.put(r.get(0, UUID.class), new Booked(r.get(1, Integer.class), r.get(2, String.class), r.get(3, String.class) + (r.get(4, Integer.class) > 1 ? ", " + r.get(4) + " people" : ""), r.get(5, String.class)));
        }
        var sessions = new HashMap<UUID, Booked>();
        for (var r : db.fetch("""
                SELECT s.id, s.version, v.name, s.capacity, (SELECT coalesce(sum(b.people), 0) FROM bookings.booking b WHERE b.session_id = s.id AND b.state <> 'CANCELLED' AND b.archived_at IS NULL)
                  FROM bookings.session s JOIN bookings.service v ON v.id = s.service_id WHERE s.date BETWEEN ?::date AND ?::date""", from.minusDays(1), to.plusDays(1))) {
            sessions.put(r.get(0, UUID.class), new Booked(r.get(1, Integer.class), r.get(2, String.class), r.get(4) + " of " + r.get(3) + " places", "PLANNED"));
        }
        boolean moveBookings = Actor.current().can(BOOKING + ".edit"), moveSessions = Actor.current().can(SESSION + ".edit"), seeSessions = Actor.current().can(SESSION + ".view");
        var blocks = new ArrayList<Block>();
        var views = new ArrayList<ResourceView>();
        for (var id : ids) {
            var x = plan.resources.get(id);
            var shown = new ArrayList<DayView>();
            for (var d = from; !d.isAfter(to); d = d.plusDays(1)) {
                var day = plan.day(id, d);
                var date = d;
                shown.add(new DayView(d, day.open().stream().map(o -> new Open(minute(o.from(), date, x.zone()), minute(o.to(), date, x.zone()))).toList(), day.closed() == null ? null : day.closed().text()));
                for (var t : plan.taken(id)) {
                    int start = minute(t.start(), d, x.zone()), end = minute(t.end(), d, x.zone());
                    if (start >= end) continue;
                    var b = t.booking() != null ? bookings.get(t.booking()) : t.session() != null && seeSessions ? sessions.get(t.session()) : null;
                    var kind = b == null ? t.hold() != null ? "HOLD" : "BUSY" : t.booking() != null ? "BOOKING" : "SESSION";
                    blocks.add(new Block(id, d, start, end, (int) (t.start().getEpochSecond() - t.from().getEpochSecond()) / 60, (int) (t.to().getEpochSecond() - t.end().getEpochSecond()) / 60, kind, b == null ? null : t.booking() != null ? t.booking() : t.session(), b == null ? null : b.version(),
                            b == null ? t.hold() != null ? "Being booked now" : "Busy" : b.title(), b == null ? null : b.about(), b == null ? null : b.state(), b != null && (t.booking() != null ? moveBookings && BookingRules.ACTIVE.contains(b.state()) : moveSessions)));
                }
            }
            views.add(new ResourceView(id, x.name(), x.kind(), x.branch(), x.zone().getId(), shown));
        }
        var branches = db.fetch("SELECT DISTINCT b.id, b.name FROM platform.branch b JOIN bookings.resource r ON r.branch_id = b.id WHERE r.archived_at IS NULL ORDER BY b.name").map(r -> new Place(r.get(0, UUID.class), r.get(1, String.class)));
        return new Calendar(companies.get().today(), branches, views, blocks);
    }

    /** @param name only the first name and one letter, because everybody in the room reads it */
    record Waiting(UUID id, String number, String name, String service, String place, java.time.OffsetDateTime arrivedAt, java.time.OffsetDateTime startsAt, java.time.OffsetDateTime calledAt) {}
    record Room(String company, List<Waiting> waiting) {}

    /** The people who checked in and are not finished, for the screen in the waiting room. */
    @GetMapping("/waiting-room")
    @Transactional(readOnly = true)
    public Room waitingRoom(@RequestParam(required = false) UUID branch) {
        var limit = access.limit(BOOKING + ".view");
        var bound = new ArrayList<Object>(java.util.Arrays.asList(branch, branch));
        bound.addAll(limit.values());
        return new Room(companies.get().name(), db.resultQuery("""
                SELECT t.id, t.number, c.name, s.name, (SELECT string_agg(x.name, ', ' ORDER BY x.name) FROM bookings.booking_resource l JOIN bookings.resource x ON x.id = l.resource_id WHERE l.parent_id = t.id AND x.kind = 'ROOM'), t.arrived_at, t.starts_at, t.called_at
                  FROM bookings.booking t JOIN contacts.contact c ON c.id = t.contact_id JOIN bookings.service s ON s.id = t.service_id
                 WHERE t.state = 'ARRIVED' AND t.archived_at IS NULL AND t.arrived_at > now() - interval '18 hours' AND (?::uuid IS NULL OR t.branch_id = ?::uuid)""" + limit.sql() + " ORDER BY t.called_at DESC NULLS LAST, t.starts_at, t.id LIMIT 100", bound.toArray())
                .fetch(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), shortName(r.get(2, String.class)), r.get(3, String.class), r.get(4, String.class), r.get(5, java.time.OffsetDateTime.class), r.get(6, java.time.OffsetDateTime.class), r.get(7, java.time.OffsetDateTime.class))));
    }

    static String shortName(String name) {
        var parts = name.strip().split("\\s+");
        return parts.length == 1 ? parts[0] : parts[0] + " " + parts[parts.length - 1].substring(0, parts[parts.length - 1].offsetByCodePoints(0, 1)) + ".";
    }

    private Except except(UUID booking) { return booking == null ? Except.NOTHING : Except.booking(booking); }

    @GetMapping("/free")
    @Transactional(readOnly = true)
    public Free free(@RequestParam UUID service, @RequestParam LocalDate from, @RequestParam(defaultValue = "7") int days, @RequestParam(required = false) Integer minutes, @RequestParam(required = false) UUID resource, @RequestParam(required = false) UUID booking) {
        Actor.current().require(BOOKING + ".view");
        if (days < 1 || days > 14) throw Problem.invalid("Show between 1 and 14 days.");
        var s = places.service(service);
        if (s.isClass()) return new Free(List.of(), sessions(s, from, from.plusDays(90)), s.zone().getId());
        return new Free(places.free(s, from, days, length(s, minutes), resource == null ? List.of() : List.of(resource), !Actor.current().can(BookingRules.OVERRIDE), except(booking)), List.of(), s.zone().getId());
    }

    private static int length(Places.Service s, Integer minutes) { return minutes == null || minutes < 5 || minutes > 1440 ? s.minutes() : minutes; }

    /** The dates of a class that are still to come. */
    List<SessionView> sessions(Places.Service service, LocalDate from, LocalDate to) {
        return db.resultQuery("SELECT id, date, time, capacity FROM bookings.session WHERE service_id = ?::uuid AND state = 'PLANNED' AND archived_at IS NULL AND starts_at > now() AND date BETWEEN ?::date AND ?::date ORDER BY starts_at LIMIT 100", service.id(), from, to)
                .fetch(r -> new SessionView(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, String.class), Math.max(0, r.get(3, Integer.class) - places.used(r.get(0, UUID.class), Except.NOTHING)), r.get(3, Integer.class)));
    }

    /** @param fee only for the page of customers */
    record VisitTimes(List<Visits.Plan> plans, String fee) {}
    record Visit(UUID contactId, LocalDate date, String note, List<Visits.Wish> steps) {}
    record VisitMade(String visit) {}

    @GetMapping("/visit-times")
    @Transactional(readOnly = true)
    public VisitTimes visitTimes(@RequestParam List<UUID> services, @RequestParam LocalDate date) {
        Actor.current().require(BOOKING + ".view");
        return new VisitTimes(visits.plans(services.stream().distinct().map(places::service).toList(), date, !Actor.current().can(BookingRules.OVERRIDE)), null);
    }

    @PostMapping("/visit")
    @Transactional
    public VisitMade visit(@RequestBody Visit body) {
        Actor.current().require(BOOKING + ".create");
        if (body.contactId() == null) throw Problem.invalidField("contactId", "Choose the customer.");
        var values = new java.util.HashMap<String, Object>(java.util.Map.of("contactId", body.contactId()));
        if (body.note() != null && !body.note().isBlank()) values.put("note", body.note());
        return new VisitMade(visits.book(body.steps(), body.date(), values, null, !Actor.current().can(BookingRules.OVERRIDE)));
    }

    @GetMapping("/{id}/visit")
    @Transactional(readOnly = true)
    public List<Visits.Other> sameVisit(@PathVariable UUID id) {
        records.get(BOOKING, id);
        return visits.others(id);
    }

    /** "Why is 3 pm not available?" An empty list means it is. */
    @GetMapping("/why")
    @Transactional(readOnly = true)
    public List<Places.Reason> why(@RequestParam UUID service, @RequestParam LocalDate date, @RequestParam String time, @RequestParam(required = false) Integer minutes, @RequestParam(required = false) UUID resource, @RequestParam(required = false) UUID booking) {
        Actor.current().require(BOOKING + ".view");
        if (!Places.isTime(time)) throw Problem.invalidField("time", "Enter a time such as 09:30 or 14:00.");
        var s = places.service(service);
        if (s.isClass()) return whyClass(s, date, time);
        if (s.needs().isEmpty()) return List.of(new Places.Reason("EMPTY", "Nobody and nothing can be booked for this service yet.", "This cannot be booked yet.", null));
        return places.why(s, date, time, length(s, minutes), resource == null ? List.of() : List.of(resource), !Actor.current().can(BookingRules.OVERRIDE), except(booking));
    }

    List<Places.Reason> whyClass(Places.Service s, LocalDate date, String time) {
        var found = sessions(s, date, date).stream().filter(x -> x.time().equals(time)).findFirst().orElse(null);
        if (found == null) return List.of(new Places.Reason("SESSION", "No class starts at this time.", "No class starts at this time.", null));
        return found.left() > 0 ? List.of() : List.of(new Places.Reason("FULL", BookingRules.full(found.capacity(), 0), "This class is full.", null));
    }

    // ---- changing a booking

    /** Dragging changes one resource. The appointment dialog can also move a booking to another branch's service. */
    @PostMapping("/{type}/{id}/move")
    @Transactional
    public void move(@PathVariable String type, @PathVariable UUID id, @RequestBody Move ask) {
        var key = switch (type) { case "booking" -> BOOKING; case "session" -> SESSION; default -> throw Problem.notFound(); };
        var r = records.lock(key, id);
        if (r.get("sessionId") != null) throw Problem.conflict("Choose another date of the class on the booking itself.");
        var values = new HashMap<String, Object>();
        if (ask.date() != null) values.put("date", ask.date());
        if (ask.time() != null) values.put("time", ask.time());
        if (ask.outsideHours() != null) values.put("outsideHours", ask.outsideHours());
        if (ask.serviceId() != null && !ask.serviceId().equals(r.link("serviceId"))) {
            var destination = places.service(ask.serviceId());
            if (!key.equals(BOOKING) || destination.isClass() || destination.archived() || destination.branch() == null
                    || destination.branch().equals(r.link("branchId")))
                throw Problem.invalidField("serviceId", "Choose an active appointment service at another branch.");
            values.put("serviceId", destination.id());
            values.put("resources", List.of());
            values.put("outsideHours", Boolean.TRUE.equals(ask.outsideHours()));
        } else if (ask.toResource() != null) {
            values.put("resources", BookingRules.lines(BookingRules.resources(r.lines("resources")).stream().map(x -> x.equals(ask.fromResource()) ? ask.toResource() : x).distinct().toList()));
        }
        records.change(key, id, ask.version(), values);
    }

    private Rec locked(UUID id) {
        var r = records.lock(BOOKING, id);
        access.edit(BOOKING, r);
        return r;
    }

    @GetMapping("/{id}/now")
    @Transactional(readOnly = true)
    public Now now(@PathVariable UUID id) {
        var r = records.get(BOOKING, id);
        var rule = steps.rule(r.link("serviceId"));
        long later = r.get("series") == null ? 0 : db.fetchSingle("SELECT count(*) FROM bookings.booking WHERE series = ? AND state IN ('BOOKED', 'ARRIVED') AND archived_at IS NULL AND starts_at > ?::timestamptz", r.text("series"), r.get("startsAt")).get(0, Long.class);
        return new Now(steps.late(r), rule.keep(), rule.name(), later);
    }

    @PostMapping("/{id}/cancel")
    @Transactional
    public Count cancel(@PathVariable UUID id, @RequestBody Cancel ask) {
        var r = locked(id);
        if (ask.keepNothing()) Actor.current().require(BookingRules.OVERRIDE);
        if (ask.reason() != null && ask.reason().length() > 500) throw Problem.invalidField("reason", "Use at most 500 characters.");
        var reason = ask.reason() == null || ask.reason().isBlank() ? null : ask.reason().strip();
        if (ask.later() && r.get("series") != null) return new Count(steps.cancelLater(r, reason, ask.keepNothing()));
        steps.cancel(r, reason, ask.keepNothing(), true);
        return new Count(1);
    }

    @PostMapping("/{type}/{id}/repeat")
    @Transactional
    public BookingRules.Repeated repeat(@PathVariable String type, @PathVariable UUID id, @RequestBody BookingRules.Repeat ask) {
        var key = switch (type) { case "booking" -> BOOKING; case "session" -> SESSION; default -> throw Problem.notFound(); };
        Actor.current().require(key + ".create");
        var r = records.lock(key, id);
        access.edit(key, r);
        var made = rules.repeat(key, r, ask);
        if (key.equals(BOOKING)) messages.repeated(id, made.made());
        return made;
    }

    /** Someone is standing at the desk: it starts now and they are here already. */
    @PostMapping("/walk-in")
    @Transactional
    public Made walkIn(@RequestBody WalkIn ask) {
        Actor.current().require(BOOKING + ".create");
        if (ask.serviceId() == null) throw Problem.invalidField("serviceId", "Choose a service.");
        var service = places.service(ask.serviceId());
        var contact = ask.contactId();
        if (contact == null) {
            if (ask.name() == null || ask.name().isBlank()) throw Problem.invalidField("name", "Enter a name, or choose a customer.");
            var person = new HashMap<String, Object>(Map.of("name", ask.name(), "kind", "PERSON", "customer", true));
            person.put("phone", ask.phone());
            contact = records.create(Contacts.CONTACT, person);
        }
        var now = Instant.now().atZone(service.zone());
        var values = new HashMap<String, Object>(Map.of("serviceId", service.id(), "contactId", contact, "channel", "WALK_IN", "people", ask.people() == null ? 1 : ask.people(), "outsideHours", ask.outsideHours()));
        if (service.isClass()) values.put("sessionId", ask.sessionId());
        else {
            values.put("date", now.toLocalDate());
            values.put("time", Places.clock(now.toInstant(), service.zone()));
            if (ask.resourceId() != null) values.put("resources", BookingRules.lines(List.of(ask.resourceId())));
        }
        var id = records.make(BOOKING, values);
        steps.arrive(records.lock(BOOKING, id));
        return new Made(id);
    }

    @PostMapping("/{id}/link")
    @Transactional
    public Link link(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean send) {
        locked(id);
        return new Link(messages.again(id, send));
    }

    // ---- money

    @GetMapping("/{id}/form")
    @Transactional(readOnly = true)
    public VisitForms.State form(@PathVariable UUID id) { return forms.of(records.get(BOOKING, id)); }

    @GetMapping("/{id}/money")
    @Transactional(readOnly = true)
    public BookingMoney.Overview money(@PathVariable UUID id) { return money.overview(records.get(BOOKING, id)); }

    @PostMapping("/{id}/payments")
    @Transactional
    public Made pay(@PathVariable UUID id, @RequestBody BookingMoney.Pay pay) {
        Actor.current().require(BookingMoney.PAY);
        return new Made(money.pay(records.lock(BOOKING, id), pay));
    }

    @PostMapping("/{id}/refunds")
    @Transactional
    public Made refund(@PathVariable UUID id, @RequestBody BookingMoney.Pay pay) {
        Actor.current().require(BookingMoney.PAY);
        return new Made(money.refund(records.lock(BOOKING, id), pay));
    }

    @PostMapping("/{id}/invoice")
    @Transactional
    public Made invoice(@PathVariable UUID id) {
        Actor.current().require(BookingMoney.BILL);
        return new Made(money.bill(records.lock(BOOKING, id)));
    }

    // ---- settings

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public SettingsView settings() {
        Actor.current().require(BookingsTypes.SETTINGS);
        return new SettingsView(settings.get(), settings.page(), companies.get().timeZone().getId(), db.resultQuery("SELECT b.id, b.name, z.time_zone FROM platform.branch b LEFT JOIN bookings.branch_zone z ON z.branch_id = b.id WHERE b.archived_at IS NULL ORDER BY b.name")
                .fetch(r -> new BranchZone(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class))));
    }

    @PutMapping("/settings")
    @Transactional
    public void change(@RequestBody SettingsChange change) {
        Actor.current().require(BookingsTypes.SETTINGS);
        var v = change.values();
        if (v == null) throw Problem.invalid("There is nothing to save.");
        var problems = new LinkedHashMap<String, String>();
        if (v.title() == null || v.title().isBlank()) problems.put("title", "Enter a heading for the page.");
        else if (v.title().length() > 200) problems.put("title", "Use at most 200 characters.");
        if (v.intro() != null && v.intro().length() > 5000) problems.put("intro", "Use at most 5,000 characters.");
        if (v.emailNote() != null && v.emailNote().length() > 5000) problems.put("emailNote", "Use at most 5,000 characters.");
        if (v.holdMinutes() < 2 || v.holdMinutes() > 60) problems.put("holdMinutes", "Enter between 2 and 60.");
        if (v.remindHours() < 0 || v.remindHours() > 336) problems.put("remindHours", "Enter between 0 and 336.");
        if (v.offerHours() < 1 || v.offerHours() > 72) problems.put("offerHours", "Enter between 1 and 72.");
        var meeting = v.meetingUrl() == null || v.meetingUrl().isBlank() ? null : v.meetingUrl().strip().replaceFirst("/*$", "/");
        if (meeting != null && (meeting.length() > 300 || !meeting.matches("https://[A-Za-z0-9.-]+(:\\d{1,5})?(/[A-Za-z0-9._~-]+)*/"))) problems.put("meetingUrl", "Enter an address that starts with https://, such as https://meet.example.com/.");
        else if (meeting == null && db.fetchOne("SELECT 1 FROM bookings.service WHERE video AND archived_at IS NULL LIMIT 1") != null) problems.put("meetingUrl", "There are services held as video calls, so this is needed.");
        var branches = change.branches() == null ? List.<BranchZone>of() : change.branches();
        var known = new HashSet<>(db.fetch("SELECT id FROM platform.branch").getValues(0, UUID.class));
        for (var b : branches) {
            if (!known.contains(b.id())) throw Problem.notFound();
            if (b.timeZone() != null && !b.timeZone().isBlank() && !ZoneId.getAvailableZoneIds().contains(b.timeZone())) problems.put("zone." + b.id(), "Choose a time zone from the list, such as Europe/London.");
        }
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        settings.save(new Settings.Values(v.code(), v.pageOn(), v.title(), v.intro(), v.emailNote(), v.holdMinutes(), v.remindHours(), v.offerHours(), meeting, v.textCustomers()));
        for (var b : branches) settings.zone(b.id(), b.timeZone());
    }
}
