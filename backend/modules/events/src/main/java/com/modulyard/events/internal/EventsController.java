package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;
import static com.modulyard.events.internal.Seats.blank;

import com.modulyard.accounting.RunningBills;
import com.modulyard.contacts.Contacts;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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
import org.springframework.web.bind.annotation.RestController;

/** What the screens for events need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/events")
@Transactional
class EventsController {

    record Id(UUID id) {}
    record Named(UUID id, String name) {}
    record Count(int count) {}
    record Options(Settings.Values values, String address) {}
    /** @param left null without a limit; @param closed why it is not sold today, or null */
    record KindView(UUID id, String name, String about, String area, boolean seated, BigDecimal price, Integer places, int sold, int held, Integer left, String closed, boolean hidden) {}
    record Card(UUID id, String name, String state, OffsetDateTime startsAt, OffsetDateTime endsAt, String place, int sold, int held, int came, Integer most, BigDecimal money, int waiting) {}
    record Letter(OffsetDateTime at, String subject, String text, int people, String person) {}
    record Money(BigDecimal tickets, BigDecimal received, BigDecimal planned, BigDecimal costs, BigDecimal income, BigDecimal result, int unbilled) {}
    record EventView(Card card, List<KindView> kinds, String address, List<Letter> letters, Money money, boolean canSell, boolean canDoor, boolean canMoney, boolean canEdit) {}
    record AreaView(String name, List<List<String>> rows, List<String> wheelchair, List<String> taken, int places) {}
    record Question(UUID id, String text, String kind, List<String> choices, boolean each, boolean needed) {}
    record Desk(UUID id, String name, String state, OffsetDateTime startsAt, String place, List<KindView> kinds, List<AreaView> areas, List<Question> questions, BigDecimal fee, List<Named> accounts) {}
    record Pay(UUID accountId, String method, String reference, UUID requestId) {}
    /** @param pay paid right now, or null; @param later sold without a payment, to be paid at the door */
    record Sell(List<Box.Pick> picks, String name, String email, String phone, UUID contactId, String code, List<Box.Reply> answers, Pay pay, boolean later) {}
    record TicketView(UUID id, String code, String name, String email, String kind, String area, String seat, BigDecimal price, String state, OffsetDateTime cameAt, Map<String, String> answers) {}
    record BookingView(UUID id, String number, String state, UUID eventId, String event, String when, String place, String rules, String company, List<TicketView> tickets, Map<String, String> answers, String address, BigDecimal toPay, boolean canCancel, boolean canKeep, boolean canEdit) {}
    record Days(List<LocalDate> days) {}
    record Ids(List<UUID> ids) {}
    record Text(String subject, String text) {}
    record Cancel(BigDecimal keep, boolean tell) {}
    record Back(BigDecimal byHand) {}
    record Name(String name, String email) {}
    record Seat(String seat) {}
    record Code(String code) {}
    record Guest(UUID id, String code, String name, String buyer, String number, String kind, String seat, String state, OffsetDateTime cameAt, boolean today, BigDecimal toPay) {}
    record DoorView(UUID id, String name, OffsetDateTime startsAt, String state, boolean daily, int came, int all, List<Guest> guests) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Box box;
    private final Shows shows;
    private final Seats seats;
    private final Door door;
    private final Post post;
    private final Access access;
    private final Settings settings;
    private final RunningBills bills;
    private final Visitors visitors;

    EventsController(DSLContext db, Company.Current companies, Records records, Box box, Shows shows, Seats seats, Door door, Post post, Access access, Settings settings, RunningBills bills, Visitors visitors) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.box = box;
        this.shows = shows;
        this.seats = seats;
        this.door = door;
        this.post = post;
        this.access = access;
        this.settings = settings;
        this.bills = bills;
        this.visitors = visitors;
    }

    // ---- an event

    private Card card(Rec e) {
        var n = db.fetchSingle("""
                SELECT count(*) FILTER (WHERE t.state IN ('VALID', 'USED'))::int, count(*) FILTER (WHERE t.state = 'HELD')::int, count(*) FILTER (WHERE t.state = 'USED')::int,
                       (SELECT coalesce(sum(b.total), 0) FROM events.booking b WHERE b.event_id = ?::uuid AND b.confirmed_at IS NOT NULL), (SELECT coalesce(sum(w.places), 0)::int FROM events.waiting w WHERE w.event_id = ?::uuid AND w.state = 'WAITING' AND w.archived_at IS NULL)
                  FROM events.ticket t WHERE t.event_id = ?::uuid""", e.id(), e.id(), e.id());
        return new Card(e.id(), e.text("name"), e.text("state"), Box.at(e, "startsAt"), Box.at(e, "endsAt"), post.place(e), n.get(0, Integer.class), n.get(1, Integer.class), n.get(2, Integer.class), most(e), Actor.current().can(EventTypes.MONEY) || Actor.current().can(EventTypes.REPORTS) ? n.get(3, BigDecimal.class) : null, n.get(4, Integer.class));
    }
    /** How many fit in, or null when nothing says so. */
    private Integer most(Rec e) {
        var areas = seats.of(e.link("hallId"));
        var kinds = Box.kinds(e);
        int sum = 0;
        var seen = new java.util.HashSet<String>();
        boolean open = kinds.isEmpty();
        for (var k : kinds) {
            var area = k.area() == null ? null : areas.get(k.area().toLowerCase(Locale.ROOT));
            if (area != null) sum += seen.add(area.name()) ? area.places() : 0;
            else if (k.places() != null) sum += k.places();
            else open = true;
        }
        Integer whole = e.get("mostPeople") instanceof Integer n ? n : null;
        return open ? whole : whole == null ? Integer.valueOf(sum) : Integer.valueOf(Math.min(whole, sum));
    }
    private List<KindView> kinds(Rec e) {
        var areas = seats.of(e.link("hallId"));
        var left = box.left(e);
        var n = db.fetch("SELECT kind_id, count(*) FILTER (WHERE state IN ('VALID', 'USED'))::int, count(*) FILTER (WHERE state = 'HELD')::int FROM events.ticket WHERE event_id = ?::uuid GROUP BY kind_id", e.id()).intoMap(r -> r.get(0, String.class), r -> r);
        return Box.kinds(e).stream().map(k -> {
            var row = n.get(k.id().toString());
            var area = k.area() == null ? null : areas.get(k.area().toLowerCase(Locale.ROOT));
            return new KindView(k.id(), k.name(), k.about(), k.area(), area != null && area.seated(), k.price(), k.places(), row == null ? 0 : row.get(1, Integer.class), row == null ? 0 : row.get(2, Integer.class), left.get(k.id()), box.closed(k), k.hidden());
        }).toList();
    }
    @GetMapping("/events")
    List<Card> events() {
        var limit = access.limit(EVENT + ".view");
        return db.fetch("SELECT t.id FROM events.event t WHERE t.archived_at IS NULL AND t.ends_at > now() - interval '30 days'" + limit.sql() + " ORDER BY t.starts_at LIMIT 200", limit.values().toArray()).map(r -> card(records.get(EVENT, r.get(0, UUID.class))));
    }
    @GetMapping("/events/{id}")
    EventView event(@PathVariable UUID id) {
        var e = records.get(EVENT, id);
        var actor = Actor.current();
        var letters = db.fetch("SELECT l.at, l.subject, l.text, l.people, u.name FROM events.letter l LEFT JOIN platform.app_user u ON u.id = l.user_id WHERE l.event_id = ?::uuid ORDER BY l.at DESC", id).map(r -> new Letter(r.get(0, OffsetDateTime.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, String.class)));
        return new EventView(card(e), kinds(e), post.show(id), letters, actor.can(EventTypes.MONEY) ? money(id) : null, actor.can(EventTypes.SELL), actor.can(EventTypes.DOOR), actor.can(EventTypes.MONEY), actor.can(EVENT + ".edit"));
    }
    private Money money(UUID id) {
        var c = db.fetchSingle("SELECT coalesce(sum(planned) FILTER (WHERE NOT income), 0), coalesce(sum(coalesce(actual, planned)) FILTER (WHERE NOT income), 0), coalesce(sum(coalesce(actual, planned)) FILTER (WHERE income), 0) FROM events.event_cost WHERE parent_id = ?::uuid", id);
        var b = db.fetchSingle("SELECT coalesce(sum(total), 0), count(*) FILTER (WHERE NOT billed)::int FROM events.booking WHERE event_id = ?::uuid AND confirmed_at IS NOT NULL", id);
        BigDecimal received = BigDecimal.ZERO;
        for (var x : db.fetch("SELECT id FROM events.booking WHERE event_id = ?::uuid AND total > 0", id).getValues(0, UUID.class)) received = received.add(bills.paid(BOOKING, x));
        var tickets = b.get(0, BigDecimal.class);
        return new Money(tickets, received, c.get(0, BigDecimal.class), c.get(1, BigDecimal.class), c.get(2, BigDecimal.class), tickets.add(c.get(2, BigDecimal.class)).subtract(c.get(1, BigDecimal.class)), b.get(1, Integer.class));
    }
    private Rec edit(UUID event) {
        var e = records.get(EVENT, event);
        access.edit(EVENT, e);
        return e;
    }
    @PostMapping("/events/{id}/repeat") Ids repeat(@PathVariable UUID id, @RequestBody Days d) { Actor.current().require(EVENT + ".create"); return new Ids(shows.repeat(records.get(EVENT, id), d.days())); }
    @PostMapping("/events/{id}/letter") Count letter(@PathVariable UUID id, @RequestBody Text t) { return new Count(shows.letter(edit(id), t.subject(), t.text())); }
    /** Some at a time, so the page calls it until nothing is left. */
    @PostMapping("/events/{id}/settle") Count settle(@PathVariable UUID id) { Actor.current().require(EventTypes.MONEY); records.get(EVENT, id); return new Count(box.settle(id)); }

    // ---- the desk

    List<AreaView> areas(Rec e) { return seats.of(e.link("hallId")).values().stream().filter(Seats.Area::seated).map(a -> new AreaView(a.name(), a.rows(), a.wheelchair().stream().sorted().toList(), box.taken(e.id(), a.name()).stream().sorted().toList(), a.places())).toList(); }
    static List<Question> questions(Rec e) { return e.lines("questions").stream().map(q -> new Question((UUID) q.get("id"), (String) q.get("text"), (String) q.get("kind"), Box.choices((String) q.get("choices")), Boolean.TRUE.equals(q.get("each")), Boolean.TRUE.equals(q.get("needed")))).toList(); }
    @GetMapping("/desk/{id}")
    Desk desk(@PathVariable UUID id) {
        Actor.current().require(EventTypes.SELL);
        var e = records.get(EVENT, id);
        return new Desk(id, e.text("name"), e.text("state"), Box.at(e, "startsAt"), post.place(e), kinds(e), areas(e), questions(e), e.number("fee"), db.fetch("SELECT id, name FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code").map(a -> new Named(a.get(0, UUID.class), a.get(1, String.class))));
    }
    @PostMapping("/desk/{id}/sell")
    Id sell(@PathVariable UUID id, @RequestBody Sell s) {
        Actor.current().require(EventTypes.SELL);
        var e = records.get(EVENT, id);
        UUID contact;
        String name = blank(s.name()), email = blank(s.email()), phone = blank(s.phone());
        if (s.contactId() != null) {
            contact = s.contactId();
            var c = db.fetchOptional("SELECT name, email, phone, blocked FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL", contact).orElseThrow(Problem::notFound);
            if (c.get(3, Boolean.class)) throw Problem.conflict("We do not sell to this contact any more.");
            name = name == null ? c.get(0, String.class) : name;
            email = email == null ? c.get(1, String.class) : email;
            phone = phone == null ? c.get(2, String.class) : phone;
        } else if (email != null) {
            Visitors.check(name, email);
            contact = visitors.customer(name, email, phone, "bought tickets");
        } else contact = walkIn();
        var until = Box.at(e, "endsAt");
        var b = box.create(new Box.Order(id, s.picks(), new Box.Buyer(name == null ? "Guest at the door" : name, email, phone), s.code(), s.answers()), "DESK", contact, "RESERVED", s.pay() == null && !s.later() ? limit(e, until) : null, true);
        if (b.number("total").signum() == 0) box.confirm(b, "sold for nothing");
        else if (s.pay() != null) bills.pay(BOOKING, b, new RunningBills.Pay(b.number("total"), s.pay().accountId(), s.pay().method(), s.pay().reference(), null, s.pay().requestId()));
        else if (s.later()) box.confirm(b, "sold, to be paid later");
        else post.reserved(e, b);
        return new Id(b.id());
    }
    private OffsetDateTime limit(Rec e, OffsetDateTime end) {
        var until = OffsetDateTime.now().plusDays((Integer) e.get("payDays"));
        var start = Box.at(e, "startsAt");
        return until.isBefore(start) ? until : start.isAfter(OffsetDateTime.now()) ? start : end;
    }
    /** Who buys at the door without a name shares one contact. */
    private UUID walkIn() {
        var s = settings.get();
        if (s.walkInId() != null && db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", s.walkInId()) != null) return s.walkInId();
        var id = Actor.withModuleRights(() -> records.make(Contacts.CONTACT, Seats.with("name", "Guests at the door", "kind", "PERSON", "customer", true)));
        settings.save(new Settings.Values(s.pageOpen(), s.note(), s.howToPay(), s.holdMinutes(), s.offerHours(), s.remind(), s.thanks(), id));
        return id;
    }

    // ---- bookings and tickets

    @GetMapping("/bookings/{id}")
    BookingView booking(@PathVariable UUID id) {
        var b = records.get(BOOKING, id);
        var e = box.get(EVENT, b.link("eventId"));
        var all = box.tickets(id).stream().map(t -> new TicketView(t.id(), t.text("code"), t.text("name"), t.text("email"), t.text("kind"), t.text("area"), t.text("seat"), t.number("price"), t.text("state"), Box.at(t, "cameAt"), box.answers(id, t.id()))).toList();
        var actor = Actor.current();
        boolean edit = actor.can(BOOKING + ".edit");
        return new BookingView(id, b.text("number"), b.text("state"), e.id(), e.text("name"), post.when(e), post.place(e), e.text("rules"), companies.get().name(), all, box.answers(id, null), post.page(b), box.toPay(b), edit && !b.is("state", "CANCELLED"), b.is("state", "CONFIRMED") && b.number("total").signum() > 0 && actor.can(EventTypes.MONEY), edit);
    }
    private Rec booking(String permission, UUID id) {
        Actor.current().require(permission);
        records.get(BOOKING, id);
        var b = box.hold(id);
        access.edit(BOOKING, b);
        return b;
    }
    @PostMapping("/bookings/{id}/cancel")
    Back cancel(@PathVariable UUID id, @RequestBody Cancel c) {
        var b = booking(BOOKING + ".edit", id);
        if (c.keep() != null && c.keep().signum() != 0) Actor.current().require(EventTypes.MONEY);
        var paid = bills.paid(BOOKING, id);
        var rest = box.cancel(b, c.keep(), "cancelled", false);
        if (c.tell()) post.cancelled(box.get(EVENT, b.link("eventId")), b, paid.subtract(box.get(BOOKING, id).number("total")), rest.signum() > 0);
        box.tidy(b.link("eventId"));
        return new Back(rest);
    }
    private Rec ticket(UUID id) {
        var t = records.get(TICKET, id);
        access.edit(TICKET, t);
        box.hold(t.link("bookingId"));
        return box.get(TICKET, id);
    }
    @PostMapping("/tickets/{id}/name") void name(@PathVariable UUID id, @RequestBody Name n) { box.rename(ticket(id), n.name(), n.email()); }
    @PostMapping("/tickets/{id}/seat") void seat(@PathVariable UUID id, @RequestBody Seat s) { box.move(ticket(id), s.seat()); }

    // ---- the door

    @GetMapping("/door/{id}")
    DoorView door(@PathVariable UUID id) {
        Actor.current().require(EventTypes.DOOR);
        var e = records.get(EVENT, id);
        var today = companies.get().today();
        var open = new HashMap<UUID, BigDecimal>();
        for (var b : db.fetch("SELECT id FROM events.booking WHERE event_id = ?::uuid AND state = 'CONFIRMED' AND total > 0", id).getValues(0, UUID.class)) {
            var left = box.toPay(box.get(BOOKING, b));
            if (left.signum() > 0) open.put(b, left);
        }
        var guests = new ArrayList<Guest>();
        for (var r : db.fetch("SELECT t.id, t.code, t.name, b.name, b.number, t.kind, t.area, t.seat, t.state, t.came_at, EXISTS (SELECT 1 FROM events.entry x WHERE x.ticket_id = t.id AND x.on_date = ?::date), b.id FROM events.ticket t JOIN events.booking b ON b.id = t.booking_id WHERE t.event_id = ?::uuid AND t.state IN ('VALID', 'USED') ORDER BY t.name, t.id", today, id))
            guests.add(new Guest(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), Door.place(r.get(6, String.class), r.get(7, String.class)), r.get(8, String.class), r.get(9, OffsetDateTime.class), r.get(10, Boolean.class), open.get(r.get(11, UUID.class))));
        boolean daily = Boolean.TRUE.equals(e.get("daily"));
        return new DoorView(id, e.text("name"), Box.at(e, "startsAt"), e.text("state"), daily, (int) guests.stream().filter(g -> daily ? g.today() : g.state().equals("USED")).count(), guests.size(), guests);
    }
    @PostMapping("/door/{id}/scan") Door.Result scan(@PathVariable UUID id, @RequestBody Door.Scan s) { Actor.current().require(EventTypes.DOOR); return door.scan(records.get(EVENT, id), s); }
    @PostMapping("/door/{id}/back") void back(@PathVariable UUID id, @RequestBody Code c) { Actor.current().require(EventTypes.DOOR); door.back(records.get(EVENT, id), c.code()); }

    // ---- settings

    @GetMapping("/settings")
    Options settings() {
        Actor.current().require(EventTypes.SETTINGS);
        return new Options(settings.get(), post.shows());
    }
    @PutMapping("/settings")
    void settings(@RequestBody Settings.Values v) {
        Actor.current().require(EventTypes.SETTINGS);
        var old = settings.get();
        settings.save(new Settings.Values(v.pageOpen(), v.note(), v.howToPay(), v.holdMinutes(), v.offerHours(), v.remind(), v.thanks(), old.walkInId()));
    }
}
