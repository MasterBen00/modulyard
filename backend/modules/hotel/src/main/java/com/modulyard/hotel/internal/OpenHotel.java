package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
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

/** Pages for guests who do not sign in: booking a room, checking in from home, and everything about their stay. */
@RestController
@RequestMapping("/api/open/hotel/{company}")
class OpenHotel {

    /** @param amount without the tax of the town, which is named beside it */
    record Choice(UUID plan, String name, String about, String board, String total, String night, BigDecimal amount, String cancel, String deposit) {}
    record Kind(UUID type, String name, String about, String beds, BigDecimal size, List<String> things, int most, int left, List<Integer> photos, List<Choice> choices, String why) {}
    record Extra(UUID id, String name, String about, String price, BigDecimal amount, String per) {}
    record Page(String company, String note, String terms, String comes, String leaves, LocalDate today, LocalDate last, int mostRooms, String currency, String tax, boolean codes, List<Extra> extras, List<Kind> rooms) {}
    record RoomWish(UUID type, UUID plan, Integer adults, Integer children) {}
    record ExtraWish(UUID id, Integer quantity) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Wish(LocalDate arrival, LocalDate departure, List<RoomWish> rooms, List<ExtraWish> extras, String code, String name, String email, String phone, String comesAt, String wishes, boolean agreed, String website) {}
    record Booked(String number, LocalDate arrival, LocalDate departure, String total, String deposit, List<String> stays) {}
    record Line(String text, LocalDate on, String amount) {}
    record Person(UUID id, String name, boolean complete) {}
    record Asked(String name, LocalDate date, String time, boolean done) {}
    record Stay(String company, String number, String guest, String state, LocalDate arrival, LocalDate departure, int nights, int people, String room, String type, String plan, String comes, String leaves, String houseRules, String comesAt, String car, boolean register, boolean registered, List<Person> guests, String total, List<Line> charges, String paid, String left, String payNow,
            LocalDate freeUntil, String cancelCosts, boolean canCancel, boolean here, boolean doNotDisturb, List<Asked> requests) {}
    record GuestForm(String name, LocalDate born, String nationality, String document, String documentNumber, LocalDate documentEnds, String address, String purpose) {}
    record CheckIn(String comesAt, String car, List<GuestForm> guests, boolean agreed) {}
    record Ask(String kind, String text, LocalDate date, String time) {}
    record Quiet(boolean on) {}
    record Go(String address) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Prices prices;
    private final Stock stock;
    private final Stays stays;
    private final Desk desk;
    private final Settings settings;
    private final Throttle throttle;
    private final Visitors visitors;
    private final RunningBills bills;
    private final Jobs jobs;
    private final FileContents files;

    OpenHotel(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Prices prices, Stock stock, Stays stays, Desk desk, Settings settings, Throttle throttle, Visitors visitors, RunningBills bills, Jobs jobs, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.prices = prices;
        this.stock = stock;
        this.stays = stays;
        this.desk = desk;
        this.settings = settings;
        this.throttle = throttle;
        this.visitors = visitors;
        this.bills = bills;
        this.jobs = jobs;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Predicate<Settings.Values> open, Supplier<T> work) {
        throttle.use("hotel page", request.getRemoteAddr(), 300);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'hotel' = ANY(modules_off) LIMIT 1") == null || !open.test(settings.get())) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private <T> ResponseEntity<T> inside(UUID company, HttpServletRequest request, Predicate<Settings.Values> open, Supplier<T> work) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, open, work)); }
    private String money(BigDecimal amount) { return amount == null ? null : companies.get().currencyCode() + " " + companies.get().money(amount); }

    // ---- booking

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, @RequestParam(required = false) LocalDate arrival, @RequestParam(required = false) LocalDate departure, @RequestParam(defaultValue = "2") int adults, @RequestParam(defaultValue = "0") int children, @RequestParam(required = false) String code, HttpServletRequest request) {
        return inside(company, request, Settings.Values::online, () -> {
            var s = settings.get();
            var today = companies.get().today();
            var extras = db.resultQuery("SELECT id, name, about, price, per FROM hotel.extra WHERE online AND archived_at IS NULL ORDER BY name").fetch(r -> new Extra(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), money(r.get(3, BigDecimal.class)), r.get(3, BigDecimal.class), r.get(4, String.class)));
            var tax = s.taxEach() == null ? null : s.taxName() + ": " + money(s.taxEach()) + " for each " + (s.taxChildren() ? "person" : "adult") + " and night" + (s.taxNights() == null ? "" : ", for at most " + s.taxNights() + " nights");
            return new Page(companies.get().name(), s.note(), s.terms(), s.comes(), s.leaves(), today, today.plusDays(s.windowDays()), s.mostRooms(), companies.get().currencyCode(), tax, db.fetchOne("SELECT 1 FROM hotel.plan WHERE online AND code IS NOT NULL AND archived_at IS NULL LIMIT 1") != null, extras,
                    arrival == null || departure == null ? List.of() : kinds(arrival, departure, adults, children, code));
        });
    }
    private void checkDays(LocalDate arrival, LocalDate departure) {
        var today = companies.get().today();
        if (arrival == null || arrival.isBefore(today)) throw Problem.invalidField("arrival", "Choose today or a later day.");
        if (departure == null || !departure.isAfter(arrival)) throw Problem.invalidField("departure", "Choose a day after the arrival.");
        if (departure.isAfter(today.plusDays(settings.get().windowDays()))) throw Problem.invalidField("departure", "You can book until " + companies.get().date(today.plusDays(settings.get().windowDays())) + ".");
        if (ChronoUnit.DAYS.between(arrival, departure) > 90) throw Problem.invalidField("departure", "Call us for more than 90 nights.");
    }
    private static boolean fits(Prices.Plan p, String code) { return p.online() && (p.code() == null || code != null && p.code().strip().equalsIgnoreCase(code.strip())); }
    private List<Kind> kinds(LocalDate arrival, LocalDate departure, int adults, int children, String code) {
        checkDays(arrival, departure);
        if (adults < 1 || adults > 100 || children < 0 || children > 100) throw Problem.invalidField("adults", "Choose how many you are.");
        var book = prices.book(arrival, departure);
        var left = stock.left(arrival, departure, null, null);
        var nights = BigDecimal.valueOf(ChronoUnit.DAYS.between(arrival, departure));
        var all = new ArrayList<Kind>();
        for (var r : db.fetch("SELECT id, name, about, beds, size, things, most, photo, photo_two, photo_three FROM hotel.room_type WHERE online AND archived_at IS NULL ORDER BY place, name")) {
            var id = r.get(0, UUID.class);
            var photos = new ArrayList<Integer>();
            for (int i = 0; i < 3; i++) if (r.get(7 + i) != null) photos.add(i);
            var choices = new ArrayList<Choice>();
            String why = adults + children > r.get(6, Integer.class) ? "For at most " + r.get(6) + (r.get(6, Integer.class) == 1 ? " person" : " people") : Stock.least(left.get(id)) <= 0 ? "Fully booked on these days" : null;
            if (why == null) for (var p : book.plans().values()) {
                if (!fits(p, code) || !book.sells(p.id(), id)) continue;
                var q = book.quote(id, p.id(), arrival, departure, adults, children, null);
                if (q.why() != null) { if (choices.isEmpty()) why = q.why(); continue; }
                var free = p.freeDays() == null ? null : arrival.minusDays(p.freeDays());
                choices.add(new Choice(p.id(), p.name(), p.about(), p.board(), money(q.total()), money(q.total().divide(nights, Company.decimals(companies.get().currencyCode()), java.math.RoundingMode.HALF_UP)), q.total(), free == null || free.isBefore(companies.get().today()) ? "Cancelling costs " + cost(p.fee()) : "Cancel free of charge until " + companies.get().date(free),
                        p.deposit() == null || p.deposit().signum() == 0 ? null : p.deposit().stripTrailingZeros().toPlainString() + "% deposit"));
            }
            all.add(new Kind(id, r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5) == null ? List.of() : r.get(5, String.class).lines().map(String::strip).filter(x -> !x.isEmpty()).toList(), r.get(6, Integer.class), Math.max(Stock.least(left.get(id)), 0), photos, choices, choices.isEmpty() ? why == null ? "Not sold on these days" : why : null));
        }
        return all;
    }
    static String cost(String fee) { return fee.equals("ALL") ? "the whole stay" : fee.equals("HALF") ? "half of the stay" : "the first night"; }

    @PostMapping
    ResponseEntity<Booked> book(@PathVariable UUID company, @RequestBody Wish w, HttpServletRequest request) {
        return inside(company, request, Settings.Values::online, () -> {
            throttle.use("hotel book " + company, request.getRemoteAddr(), 10);
            Visitors.check(w.name(), w.email());
            if (w.website() != null && !w.website().isBlank()) return new Booked("", w.arrival(), w.departure(), null, null, List.of());
            checkDays(w.arrival(), w.departure());
            var s = settings.get();
            if (w.rooms() == null || w.rooms().isEmpty()) throw Problem.invalidField("rooms", "Choose a room.");
            if (w.rooms().size() > s.mostRooms()) throw Problem.invalidField("rooms", "Call us for more than " + s.mostRooms() + " rooms.");
            if (s.terms() != null && !w.agreed()) throw Problem.invalidField("agreed", "Accept our terms first.");
            if (w.comesAt() != null && !w.comesAt().isBlank() && !Settings.isTime(w.comesAt())) throw Problem.invalidField("comesAt", "Enter a time such as 18:00.");
            var book = prices.book(w.arrival(), w.departure());
            for (var r : w.rooms()) {
                var p = r.plan() == null ? null : book.plans().get(r.plan());
                if (p == null || !fits(p, w.code()) || r.type() == null || db.fetchOne("SELECT 1 FROM hotel.room_type WHERE id = ?::uuid AND online AND archived_at IS NULL LIMIT 1", r.type()) == null || !book.sells(p.id(), r.type())) throw Problem.conflict("This price is not offered any more. Search again.");
                if (r.adults() == null || r.adults() < 1 || r.children() != null && r.children() < 0) throw Problem.invalidField("adults", "Choose how many you are.");
            }
            var contact = visitors.customer(w.name(), w.email(), w.phone(), "booked a room online");
            // Anybody can type the email address of somebody else, so the page of the stay shows the name that was typed.
            var known = db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", contact).get(0, String.class);
            var typed = Visitors.text(w.name(), 200);
            UUID group = null;
            if (w.rooms().size() > 1) group = records.make(GROUP, new HashMap<>(Map.of("name", Visitors.text(w.name(), 150) + ", " + w.rooms().size() + " rooms", "contactId", contact, "arrival", w.arrival(), "departure", w.departure(), "pays", "NOTHING")));
            if (group != null) records.set(GROUP, group, Map.of("state", "SURE"), "booked online");
            var extras = new ArrayList<Map<String, Object>>();
            for (var e : w.extras() == null ? List.<ExtraWish>of() : w.extras()) {
                if (e.quantity() == null || e.quantity() < 1) continue;
                if (e.quantity() > 100 || e.id() == null || db.fetchOne("SELECT 1 FROM hotel.extra WHERE id = ?::uuid AND online AND archived_at IS NULL LIMIT 1", e.id()) == null) throw Problem.conflict("This extra is not offered any more. Search again.");
                extras.add(new HashMap<>(Map.of("extraId", e.id(), "quantity", BigDecimal.valueOf(e.quantity()))));
            }
            BigDecimal total = BigDecimal.ZERO, deposit = BigDecimal.ZERO;
            var links = new ArrayList<String>();
            String number = null;
            for (var r : w.rooms()) {
                var values = new HashMap<String, Object>(Map.of("contactId", contact, "arrival", w.arrival(), "departure", w.departure(), "typeId", r.type(), "planId", r.plan(), "adults", r.adults(), "children", r.children() == null ? 0 : r.children(), "channel", "ONLINE"));
                if (group != null) values.put("groupId", group);
                if (!typed.equals(known)) values.put("guest", typed);
                if (links.isEmpty()) values.put("extras", extras);
                if (w.comesAt() != null && !w.comesAt().isBlank()) values.put("comesAt", w.comesAt());
                if (!Visitors.text(w.wishes(), 1000).isEmpty()) values.put("wishes", Visitors.text(w.wishes(), 1000));
                // In a group the usual checks of prices are left out, so they are made here.
                var why = book.quote(r.type(), r.plan(), w.arrival(), w.departure(), r.adults(), r.children() == null ? 0 : r.children(), null).why();
                if (why != null) throw Problem.conflict(why);
                var made = records.get(RESERVATION, records.make(RESERVATION, values));
                total = total.add(made.number("total"));
                if (made.number("deposit") != null) deposit = deposit.add(made.number("deposit"));
                links.add(stays.address(made));
                if (number == null) number = group == null ? made.text("number") : records.get(GROUP, group).text("number");
            }
            if (group != null) jobs.add(Email.KIND, new Email(w.email().strip(), "Your reservation " + number, "Hello " + Visitors.text(w.name(), 200) + ",\n\n" + w.rooms().size() + " rooms, " + companies.get().date(w.arrival()) + " to " + companies.get().date(w.departure()) + ".\nPrice: " + money(total) + ".\n" + (deposit.signum() > 0 ? "Deposit: " + money(deposit) + ".\n" : "") + "\nYour rooms, one address for each:\n" + String.join("\n", links) + "\n\n" + companies.get().name()));
            return new Booked(number, w.arrival(), w.departure(), money(total), deposit.signum() > 0 ? money(deposit) : null, links);
        });
    }

    @GetMapping("/photos/{type}/{place}")
    ResponseEntity<InputStreamResource> photo(@PathVariable UUID company, @PathVariable UUID type, @PathVariable int place, HttpServletRequest request) {
        if (place < 0 || place > 2) throw Problem.notFound();
        var file = work(company, request, Settings.Values::online, () -> {
            var r = db.fetchOne("SELECT f.id, f.content_type FROM hotel.room_type t JOIN platform.stored_file f ON f.id = " + List.of("t.photo", "t.photo_two", "t.photo_three").get(place) + " WHERE t.id = ?::uuid AND t.online AND t.archived_at IS NULL", type);
            if (r == null || !List.of("image/jpeg", "image/png", "image/webp").contains(r.get(1, String.class))) throw Problem.notFound();
            return r;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePublic()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff").body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }
    @GetMapping("/calendar/{key}.ics")
    ResponseEntity<String> calendar(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8")).cacheControl(CacheControl.noStore()).body(work(company, request, s -> true, () -> desk.file(key)));
    }

    // ---- my stay

    private Rec stay(UUID key, boolean lock) {
        var r = db.fetchOne("SELECT id FROM hotel.reservation WHERE stay_key = ?::uuid AND archived_at IS NULL AND departure > current_date - 60", key);
        if (r == null) throw Problem.notFound();
        return lock ? records.lock(RESERVATION, r.get(0, UUID.class)) : records.get(RESERVATION, r.get(0, UUID.class));
    }
    @GetMapping("/stay/{key}")
    ResponseEntity<Stay> show(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) { return inside(company, request, s -> true, () -> view(stay(key, false))); }

    private Stay view(Rec r) {
        var s = settings.get();
        var today = companies.get().today();
        var more = db.fetchSingle("SELECT y.name, m.name, p.name, coalesce(r.guest, c.name) FROM hotel.reservation r JOIN hotel.room_type y ON y.id = r.type_id JOIN contacts.contact c ON c.id = r.contact_id LEFT JOIN hotel.room m ON m.id = r.room_id LEFT JOIN hotel.plan p ON p.id = r.plan_id WHERE r.id = ?::uuid", r.id());
        boolean here = r.is("state", "IN_HOUSE"), coming = r.is("state", "BOOKED");
        // The names are shown so people see who is missing. What they typed about their documents is not shown again.
        var guests = db.resultQuery("SELECT id, name, document_number IS NOT NULL FROM hotel.guest_card WHERE reservation_id = ?::uuid AND archived_at IS NULL ORDER BY id", r.id()).fetch(g -> new Person(g.get(0, UUID.class), g.get(1, String.class), g.get(2, Boolean.class)));
        var charges = bills.charges(RESERVATION, r.id()).stream().filter(l -> !l.undone() && !l.undoes()).map(l -> new Line(l.text(), l.on(), money(l.amount()))).toList();
        var owes = stays.owes(r);
        var fee = stays.fee(r);
        var now = Stays.OPEN.contains(r.text("state")) && !r.is("state", "OFFER") || r.is("state", "OUT") ? bills.payable(RESERVATION, r, HotelTypes.first(bills).apply(r)) : null;
        var asked = db.resultQuery("SELECT name, date, time, state = 'DONE' FROM hotel.request WHERE reservation_id = ?::uuid AND archived_at IS NULL ORDER BY id DESC LIMIT 20", r.id()).fetch(q -> new Asked(q.get(0, String.class), q.get(1, LocalDate.class), q.get(2, String.class), q.get(3, Boolean.class)));
        return new Stay(companies.get().name(), r.text("number"), more.get(3, String.class), r.text("state"), r.date("arrival"), r.date("departure"), (Integer) r.get("nights"), (Integer) r.get("adults") + (Integer) r.get("children"), here ? more.get(1, String.class) : null, more.get(0, String.class), more.get(2, String.class), s.comes(), s.leaves(), s.houseRules(), r.text("comesAt"), r.text("car"),
                s.register() && (coming || here), r.get("registeredAt") != null, guests, money(stays.worth(r)), charges, money(bills.paid(RESERVATION, r.id())), owes.signum() > 0 ? money(owes) : null, money(now), r.date("freeUntil"), fee.signum() > 0 ? money(fee) : null, Stays.COMING.contains(r.text("state")) && today.isBefore(r.date("arrival").plusDays(1)), here, r.yes("doNotDisturb"), asked);
    }

    @PostMapping("/stay/{key}/check-in")
    ResponseEntity<Stay> checkIn(@PathVariable UUID company, @PathVariable UUID key, @RequestBody CheckIn c, HttpServletRequest request) {
        return inside(company, request, Settings.Values::register, () -> {
            throttle.use("hotel check-in " + company, request.getRemoteAddr(), 30);
            var r = stay(key, true);
            if (!r.is("state", "BOOKED") && !r.is("state", "IN_HOUSE")) throw Problem.conflict("This stay does not need a check-in any more.");
            if (c.comesAt() != null && !c.comesAt().isBlank() && !Settings.isTime(c.comesAt())) throw Problem.invalidField("comesAt", "Enter a time such as 18:00.");
            if (!c.agreed()) throw Problem.invalidField("agreed", "Say that this is right.");
            int people = (Integer) r.get("adults") + (Integer) r.get("children");
            int there = db.fetchSingle("SELECT count(*) FROM hotel.guest_card WHERE reservation_id = ?::uuid AND archived_at IS NULL", r.id()).get(0, Integer.class);
            var given = c.guests() == null ? List.<GuestForm>of() : c.guests();
            if (given.isEmpty() && there == 0) throw Problem.invalidField("guests", "Enter at least one guest.");
            if (there + given.size() > people) throw Problem.invalidField("guests", "This reservation is for " + people + (people == 1 ? " person." : " people."));
            for (var g : given) {
                if (Visitors.text(g.name(), 200).isEmpty()) throw Problem.invalidField("name", "Enter the full name.");
                var values = new HashMap<String, Object>(Map.of("name", Visitors.text(g.name(), 200), "reservationId", r.id(), "signedAt", Stays.now(), "online", true));
                values.put("born", g.born());
                put(values, "nationality", g.nationality(), 100);
                put(values, "documentNumber", g.documentNumber(), 50);
                put(values, "address", g.address(), 500);
                values.put("documentEnds", g.documentEnds());
                if (g.document() != null && List.of("PASSPORT", "ID", "LICENCE", "OTHER").contains(g.document())) values.put("document", g.document());
                if (g.purpose() != null && List.of("HOLIDAY", "WORK", "OTHER").contains(g.purpose())) values.put("purpose", g.purpose());
                records.make(CARD, values);
            }
            var values = new HashMap<String, Object>(Map.of("registeredAt", Stays.now()));
            if (c.comesAt() != null && !c.comesAt().isBlank()) values.put("comesAt", c.comesAt());
            put(values, "car", c.car(), 30);
            records.set(RESERVATION, r.id(), values, "checked in online");
            return view(stay(key, false));
        });
    }
    private static void put(Map<String, Object> values, String name, String text, int most) { if (!Visitors.text(text, most).isEmpty()) values.put(name, Visitors.text(text, most)); }

    @PostMapping("/stay/{key}/requests")
    ResponseEntity<Stay> request(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Ask a, HttpServletRequest request) {
        return inside(company, request, s -> true, () -> {
            throttle.use("hotel request " + company, request.getRemoteAddr(), 20);
            var r = stay(key, false);
            if (!r.is("state", "BOOKED") && !r.is("state", "IN_HOUSE")) throw Problem.conflict("This stay is over. Please call us.");
            if (a.kind() == null || !List.of("WAKE_UP", "TAXI", "THING", "CLEANING", "REPAIR", "COMPLAINT", "OTHER").contains(a.kind())) throw Problem.invalidField("kind", "Choose what you need.");
            if (List.of("WAKE_UP", "TAXI").contains(a.kind()) && !Settings.isTime(a.time())) throw Problem.invalidField("time", "Enter a time such as 07:30.");
            var values = new HashMap<String, Object>(Map.of("kind", a.kind(), "reservationId", r.id()));
            var date = a.date() == null ? companies.get().today() : a.date();
            if (date.isBefore(companies.get().today()) || date.isAfter(r.date("departure"))) throw Problem.invalidField("date", "Choose a day of your stay.");
            values.put("date", date);
            if (a.time() != null && !a.time().isBlank()) values.put("time", a.time());
            put(values, "name", a.text(), 200);
            if (!List.of("WAKE_UP", "TAXI", "CLEANING").contains(a.kind()) && !values.containsKey("name")) throw Problem.invalidField("text", "Tell us what you need.");
            records.make(REQUEST, values);
            return view(stay(key, false));
        });
    }
    @PostMapping("/stay/{key}/quiet")
    ResponseEntity<Stay> quiet(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Quiet q, HttpServletRequest request) {
        return inside(company, request, s -> true, () -> {
            var r = stay(key, true);
            if (!r.is("state", "IN_HOUSE")) throw Problem.conflict("You can use this while you are here.");
            records.set(RESERVATION, r.id(), Map.of("doNotDisturb", q.on()), q.on() ? "does not want to be disturbed" : "can be disturbed again");
            return view(stay(key, false));
        });
    }
    @PostMapping("/stay/{key}/cancel")
    ResponseEntity<Stay> cancel(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return inside(company, request, s -> true, () -> {
            var r = stay(key, true);
            if (!Stays.COMING.contains(r.text("state")) || companies.get().today().isAfter(r.date("arrival"))) throw Problem.conflict("This stay cannot be cancelled here. Please call us.");
            stays.cancel(r, "By the guest, online");
            return view(stay(key, false));
        });
    }
    @PostMapping("/stay/{key}/pay")
    ResponseEntity<Go> pay(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        var ask = work(company, request, s -> true, () -> { var r = stay(key, true); if (r.is("state", "OFFER")) throw Problem.conflict("Accept the offer first."); return bills.ask(RESERVATION, r, HotelTypes.first(bills).apply(r), stays.address(r)); });
        try (var ignored = Actor.enter(Actor.system(company))) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Go(bills.start(ask))); }
    }
}
