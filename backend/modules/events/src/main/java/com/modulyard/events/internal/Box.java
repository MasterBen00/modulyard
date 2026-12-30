package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;
import static com.modulyard.events.internal.Seats.blank;
import static com.modulyard.events.internal.Seats.with;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Sells places. Everything that takes or frees a place locks the event first, so the last one goes to one person. Checks no permission. */
@Component
class Box {

    /** @param seats chosen by the buyer, or empty for the best ones that are free */
    record Pick(UUID kind, int places, List<String> seats) {}
    record Buyer(String name, String email, String phone) {}
    /** @param ticket which one in the order of the picks, from 0, or null when it is for the whole booking */
    record Reply(UUID question, Integer ticket, String text) {}
    record Order(UUID event, List<Pick> picks, Buyer buyer, String code, List<Reply> answers) {}
    record Kind(UUID id, String name, String about, String area, BigDecimal price, Integer places, LocalDate from, LocalDate until, boolean hidden) {}
    /** @param percent and amount are taken off each ticket */
    record Code(UUID id, BigDecimal percent, BigDecimal amount, boolean opens) {}
    /** Look at the holds and the waiting list of an event again. */
    record Look(UUID event) {}

    static final String LOOK = "events.look", TAKEN = "state <> 'CANCELLED'";
    private static final String LETTERS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final RunningBills bills;
    private final Jobs jobs;
    private final Settings settings;
    private final Seats seats;
    private final Post post;

    Box(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, RunningBills bills, Jobs jobs, Settings settings, Seats seats, Post post) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.bills = bills;
        this.jobs = jobs;
        this.settings = settings;
        this.seats = seats;
        this.post = post;
    }

    // ---- what there is

    /** A ticket or booking is read and changed for the module, whoever asked for it. */
    Rec get(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().get(type, id)); }
    private void set(String type, UUID id, Map<String, Object> values, String did) { records.getObject().set(type, id, values, did); }
    void lock(UUID event) { db.fetch("SELECT 1 FROM events.event WHERE id = ?::uuid FOR UPDATE", event); }
    /** Always the event before the booking. */
    Rec hold(UUID booking) {
        lock(db.fetchOptional("SELECT event_id FROM events.booking WHERE id = ?::uuid", booking).orElseThrow(Problem::notFound).get(0, UUID.class));
        db.fetch("SELECT 1 FROM events.booking WHERE id = ?::uuid FOR UPDATE", booking);
        return get(BOOKING, booking);
    }
    private BigDecimal round(BigDecimal amount) { return amount.max(BigDecimal.ZERO).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }
    static OffsetDateTime at(Rec r, String field) { return (OffsetDateTime) r.get(field); }

    static List<Kind> kinds(Rec event) {
        return event.lines("kinds").stream().map(k -> new Kind((UUID) k.get("id"), (String) k.get("name"), (String) k.get("about"), (String) k.get("area"), (BigDecimal) k.get("price"), (Integer) k.get("places"), (LocalDate) k.get("fromOn"), (LocalDate) k.get("untilOn"), Boolean.TRUE.equals(k.get("hidden")))).toList();
    }
    /** How long tickets are sold. */
    static OffsetDateTime until(Rec event) { return at(event, "salesUntil") == null ? at(event, "startsAt") : at(event, "salesUntil"); }
    static boolean selling(Rec event) { return event.is("state", "OPEN") && !event.archived() && until(event).isAfter(OffsetDateTime.now()); }
    /** @return why nobody can buy this now, or null */
    String closed(Kind kind) {
        var today = companies.get().today();
        if (kind.from() != null && today.isBefore(kind.from())) return "From " + companies.get().date(kind.from());
        return kind.until() != null && today.isAfter(kind.until()) ? "No longer sold" : null;
    }
    private Map<String, Integer> counts(UUID event, String column) {
        return db.fetch("SELECT " + column + ", count(*)::int FROM events.ticket WHERE event_id = ?::uuid AND " + TAKEN + " AND " + column + " IS NOT NULL GROUP BY 1", event).intoMap(r -> String.valueOf(r.get(0)), r -> r.get(1, Integer.class));
    }
    Set<String> taken(UUID event, String area) { return new HashSet<>(db.fetch("SELECT seat FROM events.ticket WHERE event_id = ?::uuid AND lower(area) = lower(?) AND seat IS NOT NULL AND " + TAKEN, event, area).getValues(0, String.class)); }
    /** How many places each kind still has. Kinds without any limit have none here. */
    Map<UUID, Integer> left(Rec event) {
        var byKind = counts(event.id(), "kind_id");
        var byArea = counts(event.id(), "lower(area)");
        int all = db.fetchSingle("SELECT count(*)::int FROM events.ticket WHERE event_id = ?::uuid AND " + TAKEN, event.id()).get(0, Integer.class);
        var areas = seats.of(event.link("hallId"));
        var left = new HashMap<UUID, Integer>();
        for (var k : kinds(event)) {
            var most = new ArrayList<Integer>();
            if (k.places() != null) most.add(k.places() - byKind.getOrDefault(k.id().toString(), 0));
            if (k.area() != null && areas.containsKey(k.area().toLowerCase(Locale.ROOT))) most.add(areas.get(k.area().toLowerCase(Locale.ROOT)).places() - byArea.getOrDefault(k.area().toLowerCase(Locale.ROOT), 0));
            if (event.get("mostPeople") instanceof Integer n) most.add(n - all);
            most.stream().min(Integer::compare).ifPresent(n -> left.put(k.id(), Math.max(0, n)));
        }
        return left;
    }
    Code code(UUID event, String typed) {
        var name = blank(typed);
        if (name == null) return null;
        // Two people cannot use the last one at the same moment.
        var c = db.fetchOne("SELECT id, percent, amount, opens, most, until_on FROM events.code WHERE name = upper(?) AND archived_at IS NULL AND (event_id IS NULL OR event_id = ?::uuid) FOR UPDATE", name, event);
        if (c == null) throw Problem.invalidField("code", "We do not know this code for this event.");
        if (c.get(5) != null && companies.get().today().isAfter(c.get(5, LocalDate.class))) throw Problem.invalidField("code", "This code is no longer valid.");
        if (c.get(4) != null && db.fetchSingle("SELECT count(*)::int FROM events.booking WHERE code_id = ?::uuid AND state <> 'CANCELLED'", c.get(0)).get(0, Integer.class) >= c.get(4, Integer.class)) throw Problem.invalidField("code", "This code was used as often as it can be.");
        return new Code(c.get(0, UUID.class), c.get(1, BigDecimal.class), c.get(2, BigDecimal.class), c.get(3, Boolean.class));
    }
    BigDecimal price(Kind kind, Code code) { return code == null ? kind.price() : round(kind.price().multiply(BigDecimal.valueOf(100).subtract(code.percent())).movePointLeft(2).subtract(code.amount())); }

    private String ticketCode() {
        while (true) {
            var code = new StringBuilder();
            for (int i = 0; i < 12; i++) code.append(i > 0 && i % 4 == 0 ? "-" : "").append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
            if (db.fetchOne("SELECT 1 FROM events.ticket WHERE code = ? LIMIT 1", code.toString()) == null) return code.toString();
        }
    }

    // ---- selling

    /** Takes the places. Nothing is charged before the booking is confirmed. @param staff the desk may sell until the end, more at once, and without answers */
    Rec create(Order o, String channel, UUID contact, String state, OffsetDateTime holdUntil, boolean staff) {
        lock(o.event());
        var event = get(EVENT, o.event());
        if (staff ? !event.is("state", "OPEN") || at(event, "endsAt").isBefore(OffsetDateTime.now()) : !selling(event)) throw Problem.conflict("Tickets for this event are not sold at the moment.");
        var picks = o.picks() == null ? List.<Pick>of() : o.picks().stream().filter(p -> p.places() > 0).toList();
        int places = 0;
        for (var p : picks) {
            if (p.places() > 1000) throw Problem.invalidField("picks", "That is too many at once.");
            places += p.places();
        }
        if (places == 0) throw Problem.invalidField("picks", "Choose at least one ticket.");
        int most = staff ? 200 : (Integer) event.get("mostPerBooking");
        if (places > most) throw Problem.invalidField("picks", "You can take " + most + " tickets at once.");
        if (picks.stream().map(Pick::kind).distinct().count() < picks.size()) throw Problem.invalidField("picks", "Choose each kind of ticket once.");
        var code = code(event.id(), o.code());
        var kinds = kinds(event).stream().collect(Collectors.toMap(Kind::id, k -> k));
        var areas = seats.of(event.link("hallId"));
        var tickets = new ArrayList<Map<String, Object>>();
        BigDecimal total = BigDecimal.ZERO, saved = BigDecimal.ZERO;
        // What this booking takes itself counts too, also where two kinds share an area.
        var own = new HashMap<String, Set<String>>();
        var left = left(event);
        var used = new HashMap<String, Integer>();
        for (var p : picks) {
            var kind = kinds.get(p.kind());
            if (kind == null || kind.hidden() && !staff && !(code != null && code.opens())) throw Problem.invalidField("picks", "Choose a ticket from the list.");
            if (!staff && closed(kind) != null) throw Problem.invalidField("picks", kind.name() + ": " + closed(kind) + ".");
            if (left.containsKey(kind.id()) && p.places() > left.get(kind.id())) throw full(kind, left.get(kind.id()));
            var area = kind.area() == null ? null : areas.get(kind.area().toLowerCase(Locale.ROOT));
            List<String> chosen = List.of();
            if (area != null) {
                int before = used.merge(area.name(), p.places(), Integer::sum) - p.places();
                int free = area.places() - counts(event.id(), "lower(area)").getOrDefault(area.name().toLowerCase(Locale.ROOT), 0) - before;
                if (p.places() > free) throw full(kind, Math.max(0, free));
                if (area.seated()) chosen = choose(event, kind, area, p, own.computeIfAbsent(area.name(), a -> taken(event.id(), area.name())));
            }
            var price = price(kind, code);
            for (int i = 0; i < p.places(); i++) {
                tickets.add(with("kindId", kind.id().toString(), "kind", kind.name(), "area", area == null ? null : area.name(), "seat", chosen.isEmpty() ? null : chosen.get(i), "price", price));
                total = total.add(price);
                saved = saved.add(kind.price().subtract(price));
            }
        }
        if (event.get("mostPeople") instanceof Integer n) {
            int free = n - db.fetchSingle("SELECT count(*)::int FROM events.ticket WHERE event_id = ?::uuid AND " + TAKEN, event.id()).get(0, Integer.class);
            if (places > free) throw Problem.conflict(free <= 0 ? "All places are taken." : "Only " + free + " places are left.");
        }
        var answers = answers(event, o.answers() == null ? List.of() : o.answers(), places, staff);
        var fee = total.signum() == 0 ? BigDecimal.ZERO : event.number("fee");
        total = total.add(fee);
        var number = numbers.next("TIX", companies.get().today());
        var values = with("number", number, "eventId", event.id(), "contactId", contact, "name", Visitors.text(o.buyer().name(), 200), "email", blank(Visitors.text(o.buyer().email(), 200)), "phone", blank(Visitors.text(o.buyer().phone(), 40)), "state", state, "channel", channel, "holdUntil", holdUntil, "places", places, "fee", fee, "total", total, "saved", saved, "codeId", code == null ? null : code.id());
        return Actor.withModuleRights(() -> {
            var id = records.getObject().make(BOOKING, values);
            var ids = new ArrayList<UUID>();
            for (var t : tickets) {
                t.putAll(with("code", ticketCode(), "name", values.get("name"), "bookingId", id, "eventId", event.id(), "state", "HELD"));
                ids.add(records.getObject().make(TICKET, t));
            }
            for (var a : answers) db.execute("INSERT INTO events.answer (company_id, booking_id, ticket_id, question_id, question, text) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?)", Actor.current().requireCompany(), id, a.ticket() == null ? null : ids.get(a.ticket()), a.id(), a.question(), a.text());
            bills.open(BOOKING, id, contact, number, null);
            if (holdUntil != null) jobs.addAt(LOOK, new Look(event.id()), holdUntil.plusSeconds(5));
            return records.getObject().get(BOOKING, id);
        });
    }
    private static Problem full(Kind kind, int left) { return Problem.conflict(left <= 0 ? kind.name() + " is sold out." : "Only " + left + " of " + kind.name() + (left == 1 ? " is" : " are") + " left."); }

    private List<String> choose(Rec event, Kind kind, Seats.Area area, Pick p, Set<String> taken) {
        var asked = p.seats() == null ? List.<String>of() : p.seats().stream().map(s -> s.strip().toUpperCase(Locale.ROOT)).toList();
        if (asked.isEmpty()) {
            var best = Seats.best(area, taken, p.places());
            if (best.size() < p.places()) throw Problem.conflict("Only places for wheelchairs are left in " + area.name() + ". Choose them in the plan if you need them.");
            taken.addAll(best);
            return List.copyOf(best);
        }
        if (asked.size() != p.places()) throw Problem.invalidField("picks", kind.name() + ": choose " + p.places() + (p.places() == 1 ? " seat." : " seats."));
        var all = new HashSet<>(area.all());
        for (var seat : asked) {
            if (!all.contains(seat)) throw Problem.invalidField("picks", area.name() + " has no seat " + seat + ".");
            if (!taken.add(seat)) throw Problem.conflict("Seat " + seat + " was taken a moment ago. Please choose another one.");
        }
        return asked;
    }

    private record Answer(UUID id, String question, Integer ticket, String text) {}
    private static List<Answer> answers(Rec event, List<Reply> given, int places, boolean staff) {
        var all = new ArrayList<Answer>();
        for (var q : event.lines("questions")) {
            var id = (UUID) q.get("id");
            boolean each = Boolean.TRUE.equals(q.get("each"));
            for (int i = 0; i < (each ? places : 1); i++) {
                Integer ticket = each ? i : null;
                var text = given.stream().filter(a -> id.equals(a.question()) && java.util.Objects.equals(a.ticket(), ticket)).map(a -> blank(Visitors.text(a.text(), 1000))).filter(java.util.Objects::nonNull).findFirst().orElse(null);
                if (text == null && Boolean.TRUE.equals(q.get("needed")) && !staff) throw Problem.invalidField("answers", "Please answer: " + q.get("text"));
                if (text == null) continue;
                if ("YES_NO".equals(q.get("kind")) && !text.matches("Yes|No") || "CHOICE".equals(q.get("kind")) && !choices((String) q.get("choices")).contains(text)) throw Problem.invalidField("answers", "Choose one of the answers: " + q.get("text"));
                all.add(new Answer(id, (String) q.get("text"), ticket, text));
            }
        }
        return all;
    }
    static List<String> choices(String text) { return text == null ? List.of() : java.util.Arrays.stream(text.split("[,\\n]")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList(); }

    BigDecimal toPay(Rec booking) { return booking.number("total").subtract(bills.paid(BOOKING, booking.id())); }
    static boolean waits(Rec booking) { return booking.is("state", "HELD") || booking.is("state", "RESERVED"); }

    List<Rec> tickets(UUID booking) { return db.fetch("SELECT id FROM events.ticket WHERE booking_id = ?::uuid ORDER BY id", booking).map(r -> get(TICKET, r.get(0, UUID.class))); }
    /** Every payment comes by here. What is paid in full is sold. */
    void paid(Rec given) {
        var b = get(BOOKING, given.id());
        if (waits(b) && toPay(b).signum() <= 0) confirm(b, "paid");
    }
    /** The tickets are valid from now on. */
    void confirm(Rec b, String did) {
        if (!waits(b)) throw Problem.conflict("This booking is not waiting for anything.");
        var event = get(EVENT, b.link("eventId"));
        set(BOOKING, b.id(), with("state", "CONFIRMED", "confirmedAt", OffsetDateTime.now(), "holdUntil", null), did);
        for (var t : tickets(b.id())) if (t.is("state", "HELD")) {
            set(TICKET, t.id(), with("state", "VALID"), "sold");
            if (t.number("price").signum() > 0) bills.charge(BOOKING, b.id(), charge(event, "ticket:" + t.id(), event.text("name") + ", " + t.text("kind") + (t.text("seat") == null ? "" : ", " + t.text("seat")), t.number("price")));
        }
        if (b.number("fee").signum() > 0) bills.charge(BOOKING, b.id(), charge(event, "fee", "Booking fee", b.number("fee")));
        post.tickets(event, get(BOOKING, b.id()), tickets(b.id()));
    }
    private Charge charge(Rec event, String key, String text, BigDecimal price) { return Charge.of(key, text, companies.get().today(), price).tax(event.link("taxGroupId")); }

    // ---- giving places back

    /** @param keep an amount that is kept, or null for nothing; @param anyway also when somebody is inside, as when the event was called off */
    BigDecimal cancel(Rec b, BigDecimal keep, String did, boolean anyway) {
        if (b.is("state", "CANCELLED")) throw Problem.conflict("This was cancelled already.");
        var all = tickets(b.id());
        if (!anyway && all.stream().anyMatch(t -> t.is("state", "USED"))) throw Problem.conflict("Somebody went in with a ticket of this booking already. Cancel single tickets instead.");
        var kept = keep == null ? BigDecimal.ZERO : keep;
        if (kept.signum() < 0 || kept.compareTo(b.number("total")) > 0) throw Problem.invalidField("keep", "You can keep at most " + companies.get().money(b.number("total")) + ".");
        if (kept.signum() > 0 && !b.is("state", "CONFIRMED")) throw Problem.invalidField("keep", "Nothing was sold yet, so there is nothing to keep.");
        boolean sold = b.is("state", "CONFIRMED");
        for (var t : all) if (!t.is("state", "CANCELLED")) set(TICKET, t.id(), with("state", "CANCELLED"), did);
        set(BOOKING, b.id(), with("state", "CANCELLED", "cancelledAt", OffsetDateTime.now(), "holdUntil", null, "total", kept, "billed", false), did);
        if (sold) {
            for (var key : List.of("ticket:", "fee")) bills.undoAll(BOOKING, b.id(), key, "Cancelled");
            if (kept.signum() > 0) bills.charge(BOOKING, b.id(), charge(get(EVENT, b.link("eventId")), "kept", "Kept after it was cancelled", kept));
        }
        return bills.giveBackOnline(BOOKING, get(BOOKING, b.id()));
    }
    /** One ticket less. The last one takes the booking with it. */
    BigDecimal cancelTicket(Rec b, Rec t, String did) {
        if (!t.is("state", "VALID") && !t.is("state", "HELD")) throw Problem.conflict(t.is("state", "USED") ? "Somebody went in with this ticket already." : "This was cancelled already.");
        if (tickets(b.id()).stream().filter(x -> !x.is("state", "CANCELLED")).count() == 1) return cancel(b, null, did, false);
        set(TICKET, t.id(), with("state", "CANCELLED"), did);
        set(BOOKING, b.id(), with("places", (Integer) b.get("places") - 1, "total", b.number("total").subtract(t.number("price")), "billed", false), "cancelled a ticket");
        if (b.is("state", "CONFIRMED")) bills.undoAll(BOOKING, b.id(), "ticket:" + t.id(), "Cancelled");
        var now = get(BOOKING, b.id());
        if (waits(now)) paid(now);
        return bills.giveBackOnline(BOOKING, now);
    }

    /** Somebody else comes. The old code stops working, so a ticket cannot be passed on twice. */
    void rename(Rec t, String name, String email) {
        if (!t.is("state", "VALID")) throw Problem.conflict("This ticket cannot be changed any more.");
        var clean = blank(Visitors.text(name, 200));
        if (clean == null) throw Problem.invalidField("name", "Enter a name.");
        var to = blank(Visitors.text(email, 200));
        if (to != null) Visitors.check(clean, to);
        set(TICKET, t.id(), with("name", clean, "email", to, "code", ticketCode()), "given to " + clean);
        if (to != null) post.pass(get(EVENT, t.link("eventId")), get(TICKET, t.id()));
    }
    void move(Rec t, String seat) {
        if (t.text("seat") == null || !List.of("HELD", "VALID").contains(t.text("state"))) throw Problem.conflict("This ticket has no seat that can be changed.");
        lock(t.link("eventId"));
        var area = seats.of(get(EVENT, t.link("eventId")).link("hallId")).get(t.text("area").toLowerCase(Locale.ROOT));
        var to = seat == null ? "" : seat.strip().toUpperCase(Locale.ROOT);
        if (area == null || !area.all().contains(to)) throw Problem.invalidField("seat", "There is no seat " + to + ".");
        if (taken(t.link("eventId"), area.name()).contains(to)) throw Problem.invalidField("seat", "This seat is taken.");
        set(TICKET, t.id(), with("seat", to), "moved to " + to);
    }

    // ---- holds and the waiting list

    /** Places come back when nobody paid in time, and go to those who wait. */
    void tidy(UUID id) {
        lock(id);
        var event = get(EVENT, id);
        if (event.is("state", "CANCELLED")) { callOff(event); return; }
        var now = OffsetDateTime.now();
        for (var b : db.fetch("SELECT id FROM events.booking WHERE event_id = ?::uuid AND state IN ('HELD', 'RESERVED') AND hold_until < now() ORDER BY id LIMIT 200", id).getValues(0, UUID.class)) {
            if (bills.paying(BOOKING, b)) { jobs.addAt(LOOK, new Look(id), now.plusMinutes(10)); continue; }
            // Somebody who paid a part is asked by a person, and not thrown out.
            if (bills.paid(BOOKING, b).signum() > 0) continue;
            var booking = get(BOOKING, b);
            cancel(booking, null, "not paid in time", true);
            if (booking.is("state", "RESERVED")) post.late(event, booking);
        }
        offer(event);
    }
    private void offer(Rec event) {
        if (!selling(event)) return;
        var kinds = kinds(event).stream().collect(Collectors.toMap(Kind::id, k -> k));
        for (var w : db.fetch("SELECT id FROM events.waiting WHERE event_id = ?::uuid AND state = 'WAITING' AND archived_at IS NULL ORDER BY id", event.id()).getValues(0, UUID.class)) {
            var ask = get(WAITING, w);
            var kind = kinds.get(UUID.fromString(ask.text("kindId")));
            int places = (Integer) ask.get("places");
            var left = left(event).get(UUID.fromString(ask.text("kindId")));
            if (kind == null || closed(kind) != null || left != null && left < places) continue;
            var area = kind.area() == null ? null : seats.of(event.link("hallId")).get(kind.area().toLowerCase(Locale.ROOT));
            if (area != null && area.seated() && Seats.best(area, taken(event.id(), area.name()), places).size() < places) continue;
            var contact = post.contact(ask.text("name"), ask.text("email"), ask.text("phone"));
            if (contact == null) continue;
            var until = OffsetDateTime.now().plusHours(settings.get().offerHours());
            if (until.isAfter(until(event))) until = until(event);
            var b = create(new Order(event.id(), List.of(new Pick(kind.id(), places, null)), new Buyer(ask.text("name"), ask.text("email"), ask.text("phone")), null, List.of()), "WAITING", contact, "RESERVED", until, true);
            set(WAITING, w, with("state", "OFFERED", "bookingId", b.id()), "got free places");
            post.offered(event, b);
        }
    }
    /** Every booking of an event that was called off, some at a time. */
    private void callOff(Rec event) {
        var open = db.fetch("SELECT id FROM events.booking WHERE event_id = ?::uuid AND state <> 'CANCELLED' ORDER BY id LIMIT 50", event.id()).getValues(0, UUID.class);
        for (var id : open) {
            var b = get(BOOKING, id);
            if (bills.paying(BOOKING, id)) { jobs.addAt(LOOK, new Look(event.id()), OffsetDateTime.now().plusMinutes(10)); continue; }
            var paid = bills.paid(BOOKING, id);
            var rest = cancel(b, null, "the event was called off", true);
            post.calledOff(event, b, paid.signum() > 0, rest.signum() > 0);
        }
        if (open.size() == 50) jobs.addAt(LOOK, new Look(event.id()), OffsetDateTime.now().plusSeconds(1));
        for (var w : db.fetch("SELECT id FROM events.waiting WHERE event_id = ?::uuid AND state = 'WAITING'", event.id()).getValues(0, UUID.class)) {
            set(WAITING, w, with("state", "CANCELLED"), "the event was called off");
            post.calledOff(event, get(WAITING, w), false, false);
        }
    }
    /** While somebody is on the page of the payment service their places stay theirs. */
    void keep(Rec b) {
        var until = OffsetDateTime.now().plusMinutes(65);
        if (at(b, "holdUntil") == null || at(b, "holdUntil").isAfter(until)) return;
        set(BOOKING, b.id(), with("holdUntil", until), "went to pay");
        jobs.addAt(LOOK, new Look(b.link("eventId")), until.plusSeconds(5));
    }
    /** Puts everything that was sold in the books, some at a time. @return how many are left */
    int settle(UUID event) {
        for (var id : db.fetch("SELECT id FROM events.booking WHERE event_id = ?::uuid AND state IN ('CONFIRMED', 'CANCELLED') AND confirmed_at IS NOT NULL AND NOT billed ORDER BY id LIMIT 50", event).getValues(0, UUID.class)) {
            var open = bills.charges(BOOKING, id).stream().filter(c -> c.invoice() == null).map(RunningBills.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (open.signum() != 0) {
                var invoice = bills.invoice(BOOKING, get(BOOKING, id));
                Actor.withModuleRights(() -> { records.getObject().act(com.modulyard.accounting.Accounting.INVOICE, invoice, "post"); return null; });
            }
            set(BOOKING, id, with("billed", true), "put in the books");
        }
        return db.fetchSingle("SELECT count(*)::int FROM events.booking WHERE event_id = ?::uuid AND state IN ('CONFIRMED', 'CANCELLED') AND confirmed_at IS NOT NULL AND NOT billed", event).get(0, Integer.class);
    }
    /** Answers in the order they were asked. @param ticket null for those of the whole booking */
    Map<String, String> answers(UUID booking, UUID ticket) {
        var all = new LinkedHashMap<String, String>();
        db.fetch("SELECT question, text FROM events.answer WHERE booking_id = ?::uuid AND ticket_id IS NOT DISTINCT FROM ?::uuid ORDER BY id", booking, ticket).forEach(r -> all.put(r.get(0, String.class), r.get(1, String.class)));
        return all;
    }
}
