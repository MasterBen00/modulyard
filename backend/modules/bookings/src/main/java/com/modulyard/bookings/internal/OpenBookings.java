package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.*;

import com.modulyard.bookings.internal.Places.Except;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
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

/** The pages for customers, who do not sign in: book, look at, move and cancel. They never learn anything about other customers. */
@RestController
@RequestMapping("/api/open/bookings")
class OpenBookings {

    record ServiceView(UUID id, String name, String about, String kind, int capacity, int minutes, String price, boolean perPerson, String deposit, String rule, String place) {}
    record Page(String company, String title, String intro, List<ServiceView> services) {}
    record Free(List<Places.FreeDay> days, List<BookingsController.SessionView> sessions, String zone, LocalDate first, LocalDate last) {}
    /** @param before a hold that this one replaces */
    record Choice(UUID service, UUID session, LocalDate date, String time, Integer people, String before) {}
    record Held(String hold, Instant until, String when, String price, String deposit, String fee) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Details(String hold, String name, String email, String phone, String note, String website, Boolean agreed) {}
    record Booked(String number, String service, String when, String email) {}
    record Wait(UUID service, UUID session, LocalDate from, LocalDate to, Integer people, String name, String email, String phone, String website) {}
    record Mine(String company, String number, UUID service, String serviceName, boolean isClass, String when, LocalDate date, String time, int minutes, int people, String state, String price, String deposit, String paid,
            String noMove, String noCancel, String keeps, String rule, boolean mayArrive, String fee, VisitForms.Form form, String meeting, String pay, String payAll, String pass, boolean withPass) {}
    record Way(boolean all) {}
    record Address(String url) {}
    record Offer(String company, String service, String when, int people, String price, String deposit, Instant until) {}
    record Why(String reason) {}

    private static final int LOOKS = 300;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Places places;
    private final Holds holds;
    private final BookingRules rules;
    private final BookingSteps steps;
    private final BookingMoney money;
    private final BookingsController desk;
    private final WaitingList waiting;
    private final Messages messages;
    private final Settings settings;
    private final Throttle throttle;
    private final int most;
    private final VisitForms forms;
    private final Visits visits;
    private final StaffCalendar staffCalendar;
    private final Passes passes;
    private final String webUrl;

    OpenBookings(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Places places, Holds holds, BookingRules rules, BookingSteps steps, BookingMoney money, BookingsController desk, WaitingList waiting,
            Messages messages, Settings settings, Throttle throttle, @Value("${modulyard.bookings.sends-per-10-minutes:15}") int most, VisitForms forms, Visits visits, StaffCalendar staffCalendar, Passes passes, @Value("${modulyard.web-url}") String webUrl) {
        this.webUrl = webUrl;
        this.passes = passes;
        this.staffCalendar = staffCalendar;
        this.visits = visits;
        this.forms = forms;
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.places = places;
        this.holds = holds;
        this.rules = rules;
        this.steps = steps;
        this.money = money;
        this.desk = desk;
        this.waiting = waiting;
        this.messages = messages;
        this.settings = settings;
        this.throttle = throttle;
        this.most = most;
    }

    private <T> ResponseEntity<T> inside(String token, HttpServletRequest request, Supplier<T> work) {
        throttle.use("bookings", request.getRemoteAddr(), LOOKS);
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'bookings' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            }));
        }
    }

    private void once(String action, HttpServletRequest request) { throttle.use("bookings " + action + " " + Actor.current().companyId(), request.getRemoteAddr(), most); }

    @GetMapping("/calendar/{token}.ics")
    ResponseEntity<String> calendar(@PathVariable String token, HttpServletRequest request) {
        var file = inside(token, request, () -> staffCalendar.file(token));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(new MediaType("text", "calendar", Map.of("charset", "utf-8"))).body(file.getBody());
    }

    private void page(String code) {
        var s = settings.get();
        if (!s.pageOn() || !code.equals(s.code())) throw Problem.notFound();
    }

    private Places.Service service(UUID id) {
        if (id == null) throw Problem.notFound();
        var s = places.service(id);
        if (!s.online() || s.archived()) throw Problem.notFound();
        return s;
    }

    /** Null when it is free, so the page can leave it out. */
    private String money(BigDecimal amount) {
        var company = companies.get();
        return amount == null || amount.signum() == 0 ? null : company.currencyCode() + " " + company.money(amount);
    }

    private String rule(UUID service) {
        var r = steps.rule(service);
        if (r.name() == null) return null;
        var free = r.freeHours() == 0 ? "You can cancel or move it for free until it starts." : "You can cancel or move it for free until " + (r.freeHours() == 1 ? "1 hour" : r.freeHours() + " hours") + " before.";
        var keep = r.keep().signum() == 0 ? "" : " After that we keep " + (r.keep().compareTo(BigDecimal.valueOf(100)) == 0 ? "" : companies.get().number(r.keep()) + "% of ") + "a deposit you paid.";
        return free + keep + (r.ask() ? " For a late change, please contact us." : "");
    }

    // ---- the booking page

    @GetMapping("/page/{code}")
    ResponseEntity<Page> page(@PathVariable String code, HttpServletRequest request) {
        return inside(code, request, () -> {
            page(code);
            var today = companies.get().today();
            var services = db.fetch("SELECT s.id FROM bookings.service s WHERE s.online AND s.archived_at IS NULL ORDER BY s.name, s.id").getValues(0, UUID.class).stream().map(places::service).filter(s -> !s.needs().isEmpty()).map(s -> {
                var price = rules.price(s, 1, null, today, null, List.of());
                return new ServiceView(s.id(), s.name(), s.about(), s.kind(), s.capacity(), s.minutes(), money(price), s.perPerson(), money(rules.deposit(s, price)), rule(s.id()), s.branch() == null ? null : db.fetchSingle("SELECT name FROM platform.branch WHERE id = ?::uuid", s.branch()).get(0, String.class));
            }).toList();
            return new Page(companies.get().name(), settings.get().title(), settings.get().intro(), services);
        });
    }

    private Free free(Places.Service s, LocalDate from, Except except) {
        var first = com.modulyard.platform.Today.in(s.zone());
        var last = first.plusDays(s.windowDays());
        if (s.isClass()) return new Free(List.of(), desk.sessions(s, first, last).stream().filter(x -> places.rule(s, x.date(), places.session(x.id(), false).from()) == null).toList(), s.zone().getId(), first, last);
        var start = from == null || from.isBefore(first) || from.isAfter(last) ? first : from;
        return new Free(places.free(s, start, 7, s.minutes(), List.of(), true, except), List.of(), s.zone().getId(), first, last);
    }

    @GetMapping("/page/{code}/free")
    ResponseEntity<Free> free(@PathVariable String code, @RequestParam UUID service, @RequestParam(required = false) LocalDate from, HttpServletRequest request) {
        return inside(code, request, () -> {
            page(code);
            return free(service(service), from, Except.NOTHING);
        });
    }

    /** Says only that it is taken, closed or against a rule, and never by whom. */
    @GetMapping("/page/{code}/why")
    ResponseEntity<Why> why(@PathVariable String code, @RequestParam UUID service, @RequestParam LocalDate date, @RequestParam String time, HttpServletRequest request) {
        return inside(code, request, () -> {
            page(code);
            var s = service(service);
            if (!Places.isTime(time)) throw Problem.invalidField("time", "Enter a time such as 09:30 or 14:00.");
            var found = s.isClass() ? desk.whyClass(s, date, time) : places.why(s, date, time, s.minutes(), List.of(), true, Except.NOTHING);
            return new Why(found.isEmpty() ? null : found.getFirst().neutral());
        });
    }

    @PostMapping("/page/{code}/hold")
    ResponseEntity<Held> hold(@PathVariable String code, @RequestBody Choice choice, HttpServletRequest request) {
        return inside(code, request, () -> {
            page(code);
            var s = service(choice.service());
            once("hold", request);
            if (choice.before() != null) release(choice.before());
            int people = choice.people() == null ? 1 : choice.people();
            var until = Instant.now().plusSeconds(settings.get().holdMinutes() * 60L);
            var token = holds.make(s, s.isClass() ? choice.session() : null, choice.date(), choice.time(), people, until, null);
            var hold = holds.find(token);
            var price = price(s, hold);
            var fee = steps.fee(s.id(), price);
            holds.quote(hold, price, fee);
            return new Held(token, until, messages.when(hold.date(), hold.time(), s.zone().getId()), money(price), money(rules.deposit(s, price)), money(fee));
        });
    }

    /** The price someone was shown stays while the time is kept for them. */
    private BigDecimal price(Places.Service s, Holds.Hold hold) {
        return hold.price() != null ? hold.price() : rules.price(s, hold.people(), null, hold.date(), hold.time(), hold.resources(), new Except(null, null, hold.id()));
    }

    private void release(String token) {
        var hold = holds.find(token);
        if (hold != null && hold.waiting() == null) holds.end(hold);
    }

    @PostMapping("/page/{code}/release")
    ResponseEntity<Void> release(@PathVariable String code, @RequestBody Details body, HttpServletRequest request) {
        return inside(code, request, () -> {
            if (body.hold() != null) release(body.hold());
            return null;
        });
    }

    private static String clean(String text, int most) {
        if (text == null || text.isBlank()) return null;
        var one = text.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ").strip();
        return one.length() > most ? one.substring(0, most) : one;
    }

    private static String line(String text) { return text == null ? null : clean(text.replaceAll("\\s+", " "), 200); }

    private static void check(String name, String email, String phone) {
        var problems = new LinkedHashMap<String, String>();
        if (line(name) == null) problems.put("name", "Enter your name.");
        if (line(email) == null) problems.put("email", "Enter your email address, so we can confirm it.");
        else if (email.strip().length() > 254 || !email.strip().matches("[^\\s@<>,;\"]+@[^\\s@<>,;\"]+\\.[^\\s@<>,;\"]+")) problems.put("email", "Enter a complete email address.");
        if (line(phone) != null && !phone.strip().matches("[+0-9 ()\\-./x]{3,40}")) problems.put("phone", "Enter a phone number.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
    }

    /** What someone types here never changes a contact we already have. */
    private UUID contact(String name, String email, String phone) {
        var known = db.fetchOne("SELECT id, blocked, customer FROM contacts.contact WHERE lower(email) = lower(?) AND archived_at IS NULL ORDER BY created_at, id LIMIT 1", email.strip());
        if (known == null) {
            var values = new HashMap<String, Object>(Map.of("name", line(name), "kind", "PERSON", "customer", true, "email", email.strip()));
            values.put("phone", line(phone));
            return records.make(Contacts.CONTACT, values);
        }
        if (known.get(1, Boolean.class)) throw Problem.conflict("Please contact us to book.");
        if (!known.get(2, Boolean.class)) records.set(Contacts.CONTACT, known.get(0, UUID.class), Map.of("customer", true), "booked online");
        return known.get(0, UUID.class);
    }

    private Rec book(Holds.Hold hold, UUID contact, String as, String note) {
        var s = places.service(hold.service());
        var price = price(s, hold);
        // The hold makes room for the booking. Both happen together, so nobody can come between.
        holds.end(hold);
        var values = new HashMap<String, Object>(Map.of("serviceId", s.id(), "contactId", contact, "channel", "ONLINE", "people", hold.people(), "price", price));
        values.put("bookedAs", as);
        values.put("customerNote", note);
        if (hold.session() != null) values.put("sessionId", hold.session());
        else {
            values.put("date", hold.date());
            values.put("time", hold.time());
            values.put("resources", BookingRules.lines(hold.resources()));
        }
        return records.get(BOOKING, records.make(BOOKING, values));
    }

    record VisitBooking(LocalDate date, List<Visits.Wish> steps, String name, String email, String phone, String note, String website, Boolean agreed, String price, String fee) {}

    private List<Places.Service> several(List<UUID> ids) {
        if (ids == null || ids.size() > Visits.MOST) throw Problem.invalid("Choose between 2 and 4 services.");
        return ids.stream().distinct().map(this::service).toList();
    }

    @GetMapping("/page/{code}/visit-times")
    ResponseEntity<BookingsController.VisitTimes> visitTimes(@PathVariable String code, @RequestParam List<UUID> services, @RequestParam LocalDate date, HttpServletRequest request) {
        return inside(code, request, () -> {
            page(code);
            var all = several(services);
            var plans = visits.plans(all, date, true);
            record Quote(BigDecimal price, BigDecimal fee) {}
            var known = new HashMap<String, Quote>();
            var priced = plans.stream().map(p -> {
                var quotes = p.steps().stream().map(x -> known.computeIfAbsent(x.service() + x.time(), k -> {
                    var s = all.stream().filter(svc -> svc.id().equals(x.service())).findFirst().orElseThrow();
                    var price = rules.price(s, 1, null, date, x.time(), List.of());
                    return new Quote(price, steps.fee(s.id(), price));
                })).toList();
                var total = quotes.stream().map(Quote::price).reduce(BigDecimal.ZERO, BigDecimal::add);
                var fee = quotes.stream().map(Quote::fee).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
                return p.costs(money(total), money(fee));
            }).toList();
            return new BookingsController.VisitTimes(priced, null);
        });
    }

    @PostMapping("/page/{code}/visit")
    ResponseEntity<Booked> visit(@PathVariable String code, @RequestBody VisitBooking d, HttpServletRequest request) {
        return inside(code, request, () -> {
            page(code);
            if (d.website() != null && !d.website().isBlank()) return new Booked("", "", "", "");
            check(d.name(), d.email(), d.phone());
            if (d.note() != null && d.note().length() > 2000) throw Problem.invalidField("note", "Use at most 2,000 characters.");
            var all = several(d.steps() == null ? null : d.steps().stream().map(Visits.Wish::service).toList());
            once("book", request);
            if (d.date() == null || d.steps().stream().anyMatch(x -> !Places.isTime(x.time()))) throw Problem.invalid("Choose a time first.");
            var prices = new java.util.ArrayList<BigDecimal>();
            var fees = new HashMap<UUID, BigDecimal>();
            for (int i = 0; i < all.size(); i++) {
                var priceAtTime = rules.price(all.get(i), 1, null, d.date(), d.steps().get(i).time(), List.of());
                prices.add(priceAtTime);
                var feeAtTime = steps.fee(all.get(i).id(), priceAtTime);
                if (feeAtTime != null) fees.put(all.get(i).id(), feeAtTime);
            }
            var feeTotal = money(fees.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
            if (!java.util.Objects.equals(feeTotal, d.fee())) throw Problem.conflict("The no-show fee changed. Please choose the time again.");
            if (feeTotal != null && !Boolean.TRUE.equals(d.agreed())) throw Problem.invalidField("agreed", "Tick this to book. You pay it only when you do not come and do not tell us before.");
            var price = money(prices.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
            if (!java.util.Objects.equals(price, d.price())) throw Problem.conflict("The price is " + (price == null ? "different" : price) + " now. Please choose the time again.");
            var phone = line(d.phone());
            var values = new HashMap<String, Object>(Map.of("contactId", contact(d.name(), d.email(), d.phone()), "channel", "ONLINE", "bookedAs", line(d.name()) + (phone == null ? "" : ", " + phone)));
            values.put("customerNote", clean(d.note(), 2000));
            var visit = visits.book(d.steps(), d.date(), values, prices, true);
            for (var id : db.fetch("SELECT id FROM bookings.booking WHERE visit = ? ORDER BY starts_at", visit).getValues(0, UUID.class)) {
                var made = records.get(BOOKING, id);
                var fee = fees.get(made.link("serviceId"));
                if (fee != null) records.set(BOOKING, id, Map.of("noShowFee", fee, "agreedAt", java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)), "agreed to pay " + money(fee) + " when they do not come");
            }
            return new Booked(visit, all.stream().map(Places.Service::name).collect(java.util.stream.Collectors.joining(", ")), messages.when(d.date(), d.steps().getFirst().time(), all.getFirst().zone().getId()), d.email().strip());
        });
    }

    private static final String OVER = "The time we kept for you is over. Please choose a time again.";

    @PostMapping("/page/{code}/book")
    ResponseEntity<Booked> book(@PathVariable String code, @RequestBody Details d, HttpServletRequest request) {
        return inside(code, request, () -> {
            page(code);
            if (d.website() != null && !d.website().isBlank()) return new Booked("", "", "", "");
            check(d.name(), d.email(), d.phone());
            if (d.note() != null && d.note().length() > 2000) throw Problem.invalidField("note", "Use at most 2,000 characters.");
            // Only what would be saved counts, so a typing mistake does not use up a turn.
            once("book", request);
            var hold = d.hold() == null ? null : holds.find(d.hold());
            if (hold == null) throw Problem.conflict(OVER);
            // Nobody pays for something that was not clear to them before they booked.
            var fee = hold.quotedFee();
            if (fee != null && !Boolean.TRUE.equals(d.agreed())) throw Problem.invalidField("agreed", "Tick this to book. You pay it only when you do not come and do not tell us before.");
            var phone = line(d.phone());
            var made = book(hold, contact(d.name(), d.email(), d.phone()), line(d.name()) + (phone == null ? "" : ", " + phone), clean(d.note(), 2000));
            if (fee != null) records.set(BOOKING, made.id(), Map.of("noShowFee", fee, "agreedAt", java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)), "agreed to pay " + money(fee) + " when they do not come");
            return new Booked(made.text("number"), made.labels().get("serviceId"), messages.when(made.date("date"), made.text("time"), made.text("timeZone")), d.email().strip());
        });
    }

    @PostMapping("/page/{code}/wait")
    ResponseEntity<Booked> wait(@PathVariable String code, @RequestBody Wait w, HttpServletRequest request) {
        return inside(code, request, () -> {
            page(code);
            if (w.website() != null && !w.website().isBlank()) return new Booked("", "", "", "");
            var s = service(w.service());
            check(w.name(), w.email(), w.phone());
            var today = com.modulyard.platform.Today.in(s.zone());
            if (!s.isClass()) {
                if (w.from() == null || w.from().isBefore(today)) throw Problem.invalidField("from", "Choose a day from today.");
                if (w.to() == null || w.to().isBefore(w.from())) throw Problem.invalidField("to", "Choose a day after the first one.");
                if (w.to().isAfter(today.plusDays(s.windowDays()))) throw Problem.invalidField("to", "This can be booked at most " + s.windowDays() + " days ahead.");
            }
            once("wait", request);
            var contact = contact(w.name(), w.email(), w.phone());
            var values = new HashMap<String, Object>(Map.of("serviceId", s.id(), "contactId", contact, "people", w.people() == null ? 1 : w.people()));
            if (s.isClass()) values.put("sessionId", w.session());
            else {
                values.put("fromDate", w.from());
                values.put("toDate", w.to());
            }
            // Pressing the button twice is still one place in the line.
            if (db.fetchOne("SELECT 1 FROM bookings.waiting WHERE contact_id = ?::uuid AND service_id = ?::uuid AND session_id IS NOT DISTINCT FROM ?::uuid AND state = 'WAITING' AND archived_at IS NULL LIMIT 1", contact, s.id(), values.get("sessionId")) == null) records.make(WAITING, values);
            return new Booked("", s.name(), "", w.email().strip());
        });
    }

    // ---- an offer from the waiting list

    @GetMapping("/offer/{token}")
    ResponseEntity<Offer> offer(@PathVariable String token, HttpServletRequest request) {
        return inside(token, request, () -> {
            var hold = holds.find(token);
            if (hold == null || hold.waiting() == null) throw Problem.notFound();
            var s = places.service(hold.service());
            var price = price(s, hold);
            return new Offer(companies.get().name(), s.name(), messages.when(hold.date(), hold.time(), s.zone().getId()), hold.people(), money(price), money(rules.deposit(s, price)), hold.until());
        });
    }

    @PostMapping("/offer/{token}")
    ResponseEntity<Booked> take(@PathVariable String token, HttpServletRequest request) {
        return inside(token, request, () -> {
            var hold = holds.find(token);
            if (hold == null || hold.waiting() == null) throw Problem.conflict("This offer has ended.");
            var contact = db.fetchSingle("SELECT contact_id FROM bookings.waiting WHERE id = ?::uuid", hold.waiting()).get(0, UUID.class);
            var made = book(hold, contact, null, null);
            waiting.booked(hold.waiting(), made.id());
            return new Booked(made.text("number"), made.labels().get("serviceId"), messages.when(made.date("date"), made.text("time"), made.text("timeZone")), null);
        });
    }

    // ---- "my booking", through the platform's private link

    private Rec mine(String token) {
        var row = db.fetchOne("SELECT record_id FROM platform.open_link WHERE token_hash = ? AND record_type = ? AND ends_at > now()", Tokens.hash(token), BOOKING);
        if (row == null) throw Problem.notFound();
        return records.lock(BOOKING, row.get(0, UUID.class));
    }

    private static final String CONTACT_US = " Please contact us.";

    private String noChange(Rec r) {
        if (!r.is("state", "BOOKED")) return "This booking cannot be changed any more.";
        return BookingSteps.started(r) ? "It has started already." : null;
    }

    private String noCancel(Rec r) {
        var no = noChange(r);
        return no != null ? no : steps.late(r) && steps.rule(r.link("serviceId")).ask() ? "It is too late to cancel online." + CONTACT_US : null;
    }

    private String noMove(Rec r) {
        var no = noChange(r);
        if (no != null) return no;
        var rule = steps.rule(r.link("serviceId"));
        if (steps.late(r)) return "It is too late to move it online." + CONTACT_US;
        return rule.mostMoves() != null && (Integer) r.get("moves") >= rule.mostMoves() ? "It cannot be moved again online." + CONTACT_US : null;
    }

    private Mine view(Rec r) {
        var s = places.service(r.link("serviceId"));
        var paid = money.paid(r.id());
        var kept = steps.late(r) ? steps.kept(r) : BigDecimal.ZERO;
        var due = money.payable(r);
        var left = r.number("price").subtract(paid);
        return new Mine(companies.get().name(), r.text("number"), s.id(), s.name(), s.isClass(), messages.when(r.date("date"), r.text("time"), r.text("timeZone")), r.date("date"), r.text("time"), (Integer) r.get("minutes"), (Integer) r.get("people"), r.text("state"),
                money(r.number("price")), money(r.number("deposit")), money(paid), noMove(r), noCancel(r), money(kept), rule(s.id()), noArrive(r) == null, money(r.number("noShowFee")), r.is("state", "BOOKED") ? forms.form(s.id(), r.id()) : null, r.is("state", "BOOKED") || r.is("state", "ARRIVED") ? r.text("meetingLink") : null, money(due), due == null || left.compareTo(due) <= 0 ? null : money(left),
                paid.signum() > 0 ? null : passes.offer(r), r.get("passId") != null);
    }

    @PostMapping("/my/{token}/pay")
    ResponseEntity<Address> pay(@PathVariable String token, @RequestBody Way way, HttpServletRequest request) {
        var page = inside(token, request, () -> money.page(mine(token), webUrl + "/open/bookings/my/" + token, way.all())).getBody();
        // The service is asked after the transaction, as its answer can take a while.
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Address(money.open(page)));
        }
    }

    @GetMapping("/my/{token}")
    ResponseEntity<Mine> my(@PathVariable String token, HttpServletRequest request) { return inside(token, request, () -> view(mine(token))); }

    @GetMapping("/my/{token}/free")
    ResponseEntity<Free> myFree(@PathVariable String token, @RequestParam(required = false) LocalDate from, HttpServletRequest request) {
        return inside(token, request, () -> {
            var r = mine(token);
            return free(places.service(r.link("serviceId")), from, Except.booking(r.id()));
        });
    }

    @PostMapping("/my/{token}/move")
    ResponseEntity<Mine> move(@PathVariable String token, @RequestBody Choice to, HttpServletRequest request) {
        return inside(token, request, () -> {
            var r = mine(token);
            var no = noMove(r);
            if (no != null) throw Problem.conflict(no);
            once("move", request);
            var s = places.service(r.link("serviceId"));
            var values = new HashMap<String, Object>();
            Places.Reason why;
            if (s.isClass()) {
                if (to.session() == null) throw Problem.invalidField("session", "Choose a date.");
                var session = places.session(to.session(), false);
                why = places.rule(s, session.date(), session.from());
                values.put("sessionId", to.session());
            } else {
                if (to.date() == null || !Places.isTime(to.time())) throw Problem.invalidField("time", "Choose one of the free times.");
                why = places.why(s, to.date(), to.time(), (Integer) r.get("minutes"), List.of(), true, Except.booking(r.id())).stream().findFirst().orElse(null);
                values.put("date", to.date());
                values.put("time", to.time());
                values.put("resources", List.of());
                values.put("outsideHours", false);
            }
            if (why != null) throw Problem.conflict(why.neutral());
            try {
                records.change(BOOKING, r.id(), r.version(), values);
            } catch (Problem p) {
                // The full reason names people and other bookings. That is for staff only.
                throw Problem.conflict("This is not free any more. Please choose another one.");
            }
            records.set(BOOKING, r.id(), Map.of("moves", (Integer) r.get("moves") + 1), "moved by the customer");
            return view(records.get(BOOKING, r.id()));
        });
    }

    /** From half an hour before the start until the end. */
    private String noArrive(Rec r) {
        var now = java.time.Instant.now();
        if (!r.is("state", "BOOKED") || now.isAfter(Places.instant(r.get("endsAt")))) return "You cannot check in any more." + CONTACT_US;
        return now.isBefore(Places.instant(r.get("startsAt")).minusSeconds(30 * 60)) ? "You can check in from 30 minutes before the start." : null;
    }

    @PostMapping("/my/{token}/arrive")
    ResponseEntity<Mine> arrive(@PathVariable String token, HttpServletRequest request) {
        return inside(token, request, () -> {
            var r = mine(token);
            var no = noArrive(r);
            if (no != null) throw Problem.conflict(no);
            steps.arrive(r);
            return view(records.get(BOOKING, r.id()));
        });
    }

    /** The link was sent to the customer's own address, so whoever opens it may use the customer's pass. */
    @PostMapping("/my/{token}/pass")
    ResponseEntity<Mine> pass(@PathVariable String token, HttpServletRequest request) {
        return inside(token, request, () -> {
            var r = records.lock(BOOKING, mine(token).id());
            if (money.paid(r.id()).signum() > 0) throw Problem.conflict("You have paid for this already." + CONTACT_US);
            if (passes.offer(r) == null) throw Problem.conflict("There is no pass with a visit left for this." + CONTACT_US);
            passes.use(r);
            return view(records.get(BOOKING, r.id()));
        });
    }

    @PostMapping("/my/{token}/form")
    ResponseEntity<Mine> form(@PathVariable String token, @RequestBody VisitForms.Sent sent, HttpServletRequest request) {
        return inside(token, request, () -> {
            var r = mine(token);
            if (!r.is("state", "BOOKED")) throw Problem.conflict("The form is closed." + CONTACT_US);
            forms.send(r, sent);
            return view(r);
        });
    }

    @PostMapping("/my/{token}/cancel")
    ResponseEntity<Mine> cancel(@PathVariable String token, HttpServletRequest request) {
        return inside(token, request, () -> {
            var r = mine(token);
            var no = noCancel(r);
            if (no != null) throw Problem.conflict(no);
            steps.cancel(r, BookingSteps.BY_CUSTOMER, false, true);
            return view(records.get(BOOKING, r.id()));
        });
    }
}
