package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;
import static com.modulyard.events.internal.Seats.blank;
import static com.modulyard.events.internal.Seats.with;

import com.modulyard.accounting.OnlinePayments;
import com.modulyard.accounting.RunningBills;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The programme, one event with its tickets, and the page of each booking. Nobody signs in here. */
@RestController
@RequestMapping("/api/open/events/{company}")
class OpenEvents {

    record Listed(UUID id, String name, String category, OffsetDateTime startsAt, OffsetDateTime endsAt, String place, boolean picture, String from, boolean soldOut, boolean cancelled) {}
    record Page(String company, String zone, String note, List<Listed> events) {}
    /** @param left only when there are few, so nobody can read how well it sells; @param was the price without the code */
    record Kind(UUID id, String name, String about, String area, boolean seated, BigDecimal price, BigDecimal was, String money, Integer left, boolean full, String closed) {}
    record Point(OffsetDateTime at, String title, String who, String room, String about) {}
    record Show(String company, String zone, UUID id, String name, String category, String state, OffsetDateTime startsAt, OffsetDateTime endsAt, OffsetDateTime doorsAt, String place, String directions, String about, String rules, boolean picture, List<Kind> kinds, List<EventsController.AreaView> areas, List<Point> programme, List<EventsController.Question> questions,
                BigDecimal fee, int most, boolean selling, boolean payNow, boolean payLater, int payDays, Integer cancelDays, String codeProblem, String currency) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do; @param later reserve now and pay later */
    record Buy(List<Box.Pick> picks, String name, String email, String phone, String code, List<Box.Reply> answers, boolean later, boolean agreed, String website) {}
    record Bought(String key) {}
    record Wait(UUID kind, int places, String name, String email, String phone, boolean agreed, String website) {}
    record Ticket(UUID id, String code, String name, String email, String kind, String area, String seat, String state) {}
    record Booking(String company, String zone, String number, String state, String channel, OffsetDateTime holdUntil, UUID event, String name, String eventState, OffsetDateTime startsAt, OffsetDateTime endsAt, OffsetDateTime doorsAt, String place, String directions, String rules, String onlineLink, String buyer, List<Ticket> tickets, String total, String fee, String saved, String paid, String left,
                   boolean canPay, boolean paying, String howToPay, boolean canCancel, OffsetDateTime cancelUntil, boolean canGive, boolean canRate, Integer stars) {}
    record Pass(String company, String zone, UUID event, String name, String eventState, OffsetDateTime startsAt, OffsetDateTime endsAt, OffsetDateTime doorsAt, String place, String directions, String rules, String onlineLink, Ticket ticket) {}
    record Give(UUID ticket, String name, String email) {}
    record Stars(int stars, String text) {}
    record Go(String address) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Throttle throttle;
    private final Box box;
    private final Post post;
    private final Seats seats;
    private final EventsController inside;
    private final RunningBills bills;
    private final OnlinePayments online;
    private final Visitors visitors;
    private final FileContents files;

    OpenEvents(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Throttle throttle, Box box, Post post, Seats seats, EventsController inside, RunningBills bills, OnlinePayments online, Visitors visitors, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.throttle = throttle;
        this.box = box;
        this.post = post;
        this.seats = seats;
        this.inside = inside;
        this.bills = bills;
        this.online = online;
        this.visitors = visitors;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("events page", request.getRemoteAddr(), 900);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'events' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private <T> ResponseEntity<T> answer(UUID company, HttpServletRequest request, Supplier<T> work) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, work)); }

    /** Events happen on the clock of the company, wherever the guest looks at the page. */
    private String zone() { return companies.get().timeZone().getId(); }

    // ---- the programme

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, HttpServletRequest request) {
        return answer(company, request, () -> {
            var s = settings.get();
            if (!s.pageOpen()) throw Problem.notFound();
            return new Page(companies.get().name(), zone(), s.note(), db.fetch("SELECT id FROM events.event WHERE archived_at IS NULL AND listed AND state IN ('OPEN', 'CANCELLED') AND told IS NOT NULL AND ends_at > now() ORDER BY starts_at, name LIMIT 200").map(r -> {
                var e = records.get(EVENT, r.get(0, UUID.class));
                var kinds = Box.kinds(e).stream().filter(k -> !k.hidden()).toList();
                var left = box.left(e);
                var from = kinds.stream().map(Box.Kind::price).min(BigDecimal::compareTo).orElse(null);
                return new Listed(e.id(), e.text("name"), e.text("category"), Box.at(e, "startsAt"), Box.at(e, "endsAt"), post.place(e), e.get("picture") != null, from == null ? null : from.signum() == 0 ? "Free" : (kinds.size() > 1 ? "From " : "") + post.money(from), !kinds.isEmpty() && kinds.stream().allMatch(k -> Integer.valueOf(0).equals(left.get(k.id()))), e.is("state", "CANCELLED"));
            }));
        });
    }
    /** An event that is not on sale is nobody's business yet. */
    private Rec event(UUID id) {
        if (db.fetchOne("SELECT 1 FROM events.event WHERE id = ?::uuid AND archived_at IS NULL AND state IN ('OPEN', 'CANCELLED') LIMIT 1", id) == null) throw Problem.notFound();
        return records.get(EVENT, id);
    }
    @GetMapping("/show/{id}")
    ResponseEntity<Show> show(@PathVariable UUID company, @PathVariable UUID id, @RequestParam(required = false) String code, HttpServletRequest request) {
        if (code != null) throttle.use("events code", request.getRemoteAddr(), 40);
        return answer(company, request, () -> {
            var e = event(id);
            Box.Code known = null;
            String problem = null;
            try {
                known = box.code(id, code);
            } catch (Problem p) {
                problem = "This code is not valid for this event, or not any more.";
            }
            var off = known;
            var left = box.left(e);
            var areas = seats.of(e.link("hallId"));
            var hall = e.link("hallId") == null ? null : db.fetchSingle("SELECT directions FROM events.hall WHERE id = ?::uuid", e.link("hallId")).get(0, String.class);
            var kinds = Box.kinds(e).stream().filter(k -> !k.hidden() || off != null && off.opens()).map(k -> {
                var price = box.price(k, off);
                var n = left.get(k.id());
                var area = k.area() == null ? null : areas.get(k.area().toLowerCase(java.util.Locale.ROOT));
                return new Kind(k.id(), k.name(), k.about(), k.area(), area != null && area.seated(), price, price.compareTo(k.price()) == 0 ? null : k.price(), price.signum() == 0 ? "Free" : post.money(price), n != null && n <= 10 ? n : null, n != null && n == 0, box.closed(k));
            }).toList();
            return new Show(companies.get().name(), zone(), id, e.text("name"), e.text("category"), e.text("state"), Box.at(e, "startsAt"), Box.at(e, "endsAt"), Box.at(e, "doorsAt"), post.place(e), hall, e.text("about"), e.text("rules"), e.get("picture") != null, kinds, inside.areas(e),
                    e.lines("programme").stream().map(p -> new Point((OffsetDateTime) p.get("at"), (String) p.get("title"), (String) p.get("who"), (String) p.get("room"), (String) p.get("about"))).sorted(java.util.Comparator.comparing(Point::at)).toList(), EventsController.questions(e), e.number("fee"), (Integer) e.get("mostPerBooking"), Box.selling(e), online.ready(), Boolean.TRUE.equals(e.get("payLater")), (Integer) e.get("payDays"), (Integer) e.get("cancelDays"), problem, companies.get().currencyCode());
        });
    }
    @GetMapping("/show/{id}/picture")
    ResponseEntity<InputStreamResource> picture(@PathVariable UUID company, @PathVariable UUID id, HttpServletRequest request) {
        var file = work(company, request, () -> {
            var f = db.fetchOne("SELECT f.id, f.content_type FROM events.event e JOIN platform.stored_file f ON f.id = e.picture WHERE e.id = ?::uuid AND e.archived_at IS NULL AND e.state <> 'DRAFT'", id);
            if (f == null || !List.of("image/jpeg", "image/png", "image/webp", "image/gif").contains(f.get(1, String.class))) throw Problem.notFound();
            return f;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePublic()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff").body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }
    @GetMapping("/show/{id}/calendar")
    ResponseEntity<String> calendar(@PathVariable UUID company, @PathVariable UUID id, HttpServletRequest request) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8")).header("Content-Disposition", "attachment; filename=\"event.ics\"").body(work(company, request, () -> post.calendar(event(id))));
    }

    @PostMapping("/show/{id}/buy")
    ResponseEntity<Bought> buy(@PathVariable UUID company, @PathVariable UUID id, @RequestBody Buy b, HttpServletRequest request) {
        if (b.website() != null && !b.website().isBlank()) return ResponseEntity.ok(new Bought(UUID.randomUUID().toString()));
        throttle.use("events buy", request.getRemoteAddr(), 30);
        work(company, request, () -> { box.tidy(event(id).id()); return null; });
        return answer(company, request, () -> {
            var e = event(id);
            Visitors.check(b.name(), b.email());
            if (!b.agreed()) throw Problem.invalidField("agreed", "Please agree that we keep these details.");
            var contact = visitors.customer(b.name(), b.email(), b.phone(), "bought tickets online");
            boolean later = b.later() && Boolean.TRUE.equals(e.get("payLater"));
            var now = OffsetDateTime.now();
            var until = later ? now.plusDays((Integer) e.get("payDays")) : now.plusMinutes(settings.get().holdMinutes());
            if (later && until.isAfter(Box.at(e, "startsAt"))) until = Box.at(e, "startsAt");
            var made = box.create(new Box.Order(id, b.picks(), new Box.Buyer(b.name(), b.email(), b.phone()), b.code(), b.answers()), "ONLINE", contact, later ? "RESERVED" : "HELD", until, false);
            if (made.number("total").signum() == 0) box.confirm(made, "registered");
            else if (later) post.reserved(e, made);
            else if (!online.ready()) throw Problem.conflict("Tickets cannot be paid online at the moment. Please contact us.");
            return new Bought(key(made));
        });
    }
    private String key(Rec b) { return db.fetchSingle("SELECT key FROM events.booking WHERE id = ?::uuid", b.id()).get(0, String.class); }

    @PostMapping("/show/{id}/wait")
    void wait(@PathVariable UUID company, @PathVariable UUID id, @RequestBody Wait w, HttpServletRequest request) {
        if (w.website() != null && !w.website().isBlank()) return;
        throttle.use("events wait", request.getRemoteAddr(), 20);
        work(company, request, () -> {
            var e = event(id);
            if (!Box.selling(e)) throw Problem.conflict("Tickets for this event are not sold at the moment.");
            Visitors.check(w.name(), w.email());
            if (!w.agreed()) throw Problem.invalidField("agreed", "Please agree that we keep these details.");
            var kind = Box.kinds(e).stream().filter(k -> k.id().equals(w.kind()) && !k.hidden()).findFirst().orElseThrow(() -> Problem.invalidField("kind", "Choose a ticket from the list."));
            if (w.places() < 1 || w.places() > (Integer) e.get("mostPerBooking")) throw Problem.invalidField("places", "Use 1 to " + e.get("mostPerBooking") + ".");
            box.lock(id);
            var left = box.left(e).get(kind.id());
            if (left == null || left >= w.places()) throw Problem.conflict("There are places. You can buy them right away.");
            var email = Visitors.text(w.email(), 200);
            // The same person twice waits once, and the page does not say so.
            if (db.fetchOne("SELECT 1 FROM events.waiting WHERE event_id = ?::uuid AND kind_id = ? AND lower(email) = lower(?) AND state = 'WAITING' AND archived_at IS NULL LIMIT 1", id, kind.id().toString(), email) != null) return null;
            var made = records.make(WAITING, with("name", Visitors.text(w.name(), 200), "email", email, "phone", blank(Visitors.text(w.phone(), 40)), "eventId", id, "kindId", kind.id().toString(), "kind", kind.name(), "places", w.places(), "state", "WAITING"));
            post.waiting(e, records.get(WAITING, made));
            return null;
        });
    }

    // ---- a booking

    private Rec who(UUID key) {
        var r = db.fetchOne("SELECT id FROM events.booking WHERE key = ?::uuid AND archived_at IS NULL", key);
        if (r == null) throw Problem.notFound();
        return records.get(BOOKING, r.get(0, UUID.class));
    }
    /** Until when guests may cancel themselves, or null. */
    private static OffsetDateTime cancelUntil(Rec e) { return e.get("cancelDays") instanceof Integer n ? Box.at(e, "startsAt").minusDays(n) : null; }
    private static Ticket ticket(Rec t) { return new Ticket(t.id(), t.text("code"), t.text("name"), t.text("email"), t.text("kind"), t.text("area"), t.text("seat"), t.text("state")); }
    private static String directions(DSLContext db, Rec e) { return e.link("hallId") == null ? null : db.fetchSingle("SELECT directions FROM events.hall WHERE id = ?::uuid", e.link("hallId")).get(0, String.class); }
    private boolean mayCancel(Rec b, Rec e) {
        var now = OffsetDateTime.now();
        if (Box.waits(b)) return true;
        return b.is("state", "CONFIRMED") && cancelUntil(e) != null && now.isBefore(cancelUntil(e)) && !e.is("state", "CANCELLED");
    }
    @GetMapping("/booking/{key}")
    ResponseEntity<Booking> booking(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return answer(company, request, () -> {
            var b = who(key);
            var e = records.get(EVENT, b.link("eventId"));
            boolean sold = b.is("state", "CONFIRMED"), over = Box.at(e, "endsAt").isBefore(OffsetDateTime.now());
            var paid = bills.paid(BOOKING, b.id());
            var left = b.number("total").subtract(paid);
            var tickets = box.tickets(b.id()).stream().filter(t -> b.is("state", "CANCELLED") || !t.is("state", "CANCELLED")).map(OpenEvents::ticket)
                    // A code is worth something only once it is sold.
                    .map(t -> sold ? t : new Ticket(t.id(), null, t.name(), null, t.kind(), t.area(), t.seat(), t.state())).toList();
            return new Booking(companies.get().name(), zone(), b.text("number"), b.text("state"), b.text("channel"), Box.at(b, "holdUntil"), e.id(), e.text("name"), e.text("state"), Box.at(e, "startsAt"), Box.at(e, "endsAt"), Box.at(e, "doorsAt"), post.place(e), directions(db, e), e.text("rules"), sold ? e.text("onlineLink") : null, b.text("name"), tickets, post.money(b.number("total")),
                    b.number("fee").signum() == 0 ? null : post.money(b.number("fee")), b.number("saved").signum() == 0 ? null : post.money(b.number("saved")), paid.signum() == 0 ? null : post.money(paid), left.signum() <= 0 ? null : post.money(left), !b.is("state", "CANCELLED") && bills.payable(BOOKING, b, null) != null, bills.paying(BOOKING, b.id()), Box.waits(b) && left.signum() > 0 ? settings.get().howToPay() : null,
                    mayCancel(b, e), cancelUntil(e), sold && !over, sold && over, (Integer) b.get("stars"));
        });
    }
    @PostMapping("/booking/{key}/pay")
    ResponseEntity<Go> pay(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        var ask = work(company, request, () -> {
            var b = box.hold(who(key).id());
            if (b.is("state", "CANCELLED") || Box.waits(b) && Box.at(b, "holdUntil") != null && Box.at(b, "holdUntil").isBefore(OffsetDateTime.now()) && !bills.paying(BOOKING, b.id())) throw Problem.conflict("The time to pay is over, so your places are free again. Please choose new ones.");
            box.keep(b);
            return bills.ask(BOOKING, b, null, post.page(b));
        });
        try (var ignored = Actor.enter(Actor.system(company))) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Go(bills.start(ask))); }
    }
    /** For places that cost nothing and came from the waiting list. */
    @PostMapping("/booking/{key}/take")
    void take(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        work(company, request, () -> {
            var b = box.hold(who(key).id());
            if (box.toPay(b).signum() > 0) throw Problem.conflict("Please pay for them first.");
            box.confirm(b, "taken");
            return null;
        });
    }
    @PostMapping("/booking/{key}/cancel")
    void cancel(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        work(company, request, () -> {
            var b = box.hold(who(key).id());
            var e = records.get(EVENT, b.link("eventId"));
            if (!mayCancel(b, e)) throw Problem.conflict("This cannot be cancelled here any more. Please contact us.");
            if (bills.paying(BOOKING, b.id())) throw Problem.conflict("A payment is on its way. Please try again in a while.");
            var paid = bills.paid(BOOKING, b.id());
            var rest = box.cancel(b, null, "cancelled by the guest", false);
            post.cancelled(e, b, paid, rest.signum() > 0);
            box.tidy(e.id());
            return null;
        });
    }
    @PostMapping("/booking/{key}/give")
    void give(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Give g, HttpServletRequest request) {
        throttle.use("events give", request.getRemoteAddr(), 60);
        work(company, request, () -> {
            var b = box.hold(who(key).id());
            if (Box.at(records.get(EVENT, b.link("eventId")), "endsAt").isBefore(OffsetDateTime.now())) throw Problem.conflict("This event is over.");
            var t = box.tickets(b.id()).stream().filter(x -> x.id().equals(g.ticket())).findFirst().orElseThrow(Problem::notFound);
            box.rename(t, g.name(), g.email());
            return null;
        });
    }
    @PostMapping("/booking/{key}/stars")
    void stars(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Stars s, HttpServletRequest request) {
        work(company, request, () -> {
            var b = who(key);
            if (!b.is("state", "CONFIRMED") || Box.at(records.get(EVENT, b.link("eventId")), "endsAt").isAfter(OffsetDateTime.now())) throw Problem.conflict("Tell us after the event.");
            if (s.stars() < 1 || s.stars() > 5) throw Problem.invalidField("stars", "Choose 1 to 5.");
            records.set(BOOKING, b.id(), with("stars", s.stars(), "starsText", blank(Visitors.text(s.text(), 2000))), "gave " + s.stars() + " stars");
            return null;
        });
    }
    /** One ticket, for whoever got it from the buyer. It shows nothing about the others. */
    @GetMapping("/pass/{code}")
    ResponseEntity<Pass> pass(@PathVariable UUID company, @PathVariable String code, HttpServletRequest request) {
        throttle.use("events pass", request.getRemoteAddr(), 120);
        return answer(company, request, () -> {
            var r = db.fetchOne("SELECT id FROM events.ticket WHERE code = ? AND state <> 'HELD'", Door.clean(code));
            if (r == null) throw Problem.notFound();
            var t = records.get(TICKET, r.get(0, UUID.class));
            var e = records.get(EVENT, t.link("eventId"));
            boolean good = !t.is("state", "CANCELLED");
            return new Pass(companies.get().name(), zone(), e.id(), e.text("name"), e.text("state"), Box.at(e, "startsAt"), Box.at(e, "endsAt"), Box.at(e, "doorsAt"), post.place(e), directions(db, e), e.text("rules"), good ? e.text("onlineLink") : null, ticket(t));
        });
    }
}
