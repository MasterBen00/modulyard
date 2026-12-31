package com.modulyard.restaurant.internal;

import static com.modulyard.restaurant.Restaurant.*;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Pages for guests who do not sign in: booking a table, the menu with its allergens, and saying how it was. */
@RestController
@RequestMapping("/api/open/restaurant/{company}")
class OpenRestaurant {

    record Slot(String time, String service) {}
    record Page(String company, String note, LocalDate today, LocalDate last, int most, List<String> areas, Integer depositFrom, String depositEach, boolean menu, List<Slot> slots) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Wish(LocalDate date, String time, Integer people, String area, String occasion, String name, String email, String phone, String allergies, String wishes, Integer chairs, String website) {}
    record Booked(String number, String time, LocalDate date, int people, String deposit) {}
    record Allergen(String name, boolean traces) {}
    record Dish(String part, String name, String about, String price, String diet, boolean halal, Integer spicy, String portion, BigDecimal calories, BigDecimal protein, BigDecimal carbs, BigDecimal fat, BigDecimal salt, List<Allergen> allergens, LocalDate checkedOn) {}
    record Menu(String company, List<Dish> dishes, List<String> allergens) {}
    record Visit(String company, LocalDate date, boolean answered) {}
    record Opinion(Integer food, Integer service, Integer place, String comment) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Tables tables;
    private final Settings settings;
    private final Throttle throttle;
    private final Visitors visitors;

    OpenRestaurant(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Tables tables, Settings settings, Throttle throttle, Visitors visitors) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.tables = tables;
        this.settings = settings;
        this.throttle = throttle;
        this.visitors = visitors;
    }

    private <T> ResponseEntity<T> inside(UUID company, HttpServletRequest request, Predicate<Settings.Values> open, Supplier<T> work) {
        throttle.use("restaurant page", request.getRemoteAddr(), 300);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'restaurant' = ANY(modules_off) LIMIT 1") == null || !open.test(settings.get())) throw Problem.notFound();
                return work.get();
            }));
        }
    }
    private String money(BigDecimal amount) { return amount == null ? null : companies.get().currencyCode() + " " + companies.get().money(amount); }

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, @RequestParam(required = false) LocalDate date, @RequestParam(required = false) Integer people, @RequestParam(required = false) String area, HttpServletRequest request) {
        return inside(company, request, Settings.Values::online, () -> {
            var s = settings.get();
            var today = companies.get().today();
            var last = today.plusDays(s.windowDays());
            var slots = date == null || people == null ? List.<Slot>of() : slots(date, people, area, s, today, last);
            return new Page(companies.get().name(), s.note(), today, last, s.mostOnline(), tables.tables().stream().filter(Tables.Table::online).map(Tables.Table::area).filter(a -> a != null && !a.isBlank()).distinct().toList(), s.depositFrom(), money(s.depositEach()), s.menuOnline(), slots);
        });
    }
    private List<Slot> slots(LocalDate date, int people, String area, Settings.Values s, LocalDate today, LocalDate last) {
        if (people < 1 || people > s.mostOnline()) throw Problem.invalidField("people", "Call us for more than " + s.mostOnline() + " people.");
        if (date.isBefore(today) || date.isAfter(last)) throw Problem.invalidField("date", "Choose a day from today until " + companies.get().date(last) + ".");
        // Guests see only the area they asked for, if they asked for one.
        return tables.day(date, null).slots(people, null, true, Reservations.now().plusMinutes(s.noticeMinutes())).stream().filter(x -> x.free() > 0).map(x -> new Slot(x.time(), x.serviceName())).toList();
    }

    @PostMapping
    ResponseEntity<Booked> book(@PathVariable UUID company, @RequestBody Wish w, HttpServletRequest request) {
        return inside(company, request, Settings.Values::online, () -> {
            throttle.use("restaurant book " + company, request.getRemoteAddr(), 10);
            Visitors.check(w.name(), w.email());
            if (w.website() != null && !w.website().isBlank()) return new Booked("", w.time(), w.date(), 1, null);
            var s = settings.get();
            if (w.date() == null) throw Problem.invalidField("date", "Choose a day.");
            if (w.people() == null) throw Problem.invalidField("people", "Choose how many you are.");
            var today = companies.get().today();
            if (slots(w.date(), w.people(), null, s, today, today.plusDays(s.windowDays())).stream().noneMatch(x -> x.time().equals(w.time()))) throw Problem.conflict("This time was just taken. Choose another one.");
            var contact = visitors.customer(w.name(), w.email(), w.phone(), "booked a table online");
            if (db.fetchSingle("SELECT count(*) FROM restaurant.reservation WHERE contact_id = ?::uuid AND date = ?::date AND state IN ('BOOKED', 'CONFIRMED') AND archived_at IS NULL", contact, w.date()).get(0, Integer.class) > 1) throw Problem.conflict("You have two tables on this day already. Call us if you need another one.");
            var values = new HashMap<String, Object>(Map.of("contactId", contact, "date", w.date(), "time", w.time(), "people", w.people(), "channel", "ONLINE", "bookedAs", Visitors.text(w.name(), 200)));
            put(values, "area", w.area(), 100);
            put(values, "allergies", w.allergies(), 500);
            put(values, "wishes", w.wishes(), 1000);
            if (w.chairs() != null && w.chairs() > 0) values.put("chairs", Math.min(w.chairs(), w.people()));
            if (w.occasion() != null && List.of("BIRTHDAY", "ANNIVERSARY", "BUSINESS", "DATE", "FAMILY", "OTHER").contains(w.occasion())) values.put("occasion", w.occasion());
            var r = records.get(RESERVATION, records.make(RESERVATION, values));
            return new Booked(r.text("number"), r.text("time"), r.date("date"), w.people(), money(r.number("deposit")));
        });
    }
    private static void put(Map<String, Object> values, String name, String text, int most) { if (!Visitors.text(text, most).isEmpty()) values.put(name, Visitors.text(text, most)); }

    @GetMapping("/menu")
    ResponseEntity<Menu> menu(@PathVariable UUID company, HttpServletRequest request) {
        return inside(company, request, Settings.Values::menuOnline, () -> {
            var names = new HashMap<String, String>();
            for (int i = 0; i < RestaurantTypes.ALLERGENS.length; i += 2) names.put(RestaurantTypes.ALLERGENS[i], RestaurantTypes.ALLERGENS[i + 1]);
            Map<UUID, List<Allergen>> allergens = db.resultQuery("SELECT parent_id, allergen, traces FROM restaurant.dish_allergen ORDER BY traces, allergen").fetchGroups(r -> r.get(0, UUID.class), r -> new Allergen(names.get(r.get(1, String.class)), r.get(2, Boolean.class)));
            var dishes = db.resultQuery("""
                    SELECT d.id, d.part, d.name, d.about, i.sales_price, d.diet, d.halal, d.spicy, d.portion, d.calories, d.protein, d.carbs, d.fat, d.salt, d.checked_on FROM restaurant.dish d JOIN catalogue.item i ON i.id = d.item_id
                     WHERE d.online AND d.archived_at IS NULL AND i.archived_at IS NULL AND i.state = 'ACTIVE' ORDER BY min(d.place) OVER (PARTITION BY d.part), d.part NULLS LAST, d.place, d.name LIMIT 500""")
                    .fetch(r -> new Dish(r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), money(r.get(4, BigDecimal.class)), r.get(5, String.class), r.get(6, Boolean.class), r.get(7, Integer.class), r.get(8, String.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), r.get(11, BigDecimal.class), r.get(12, BigDecimal.class), r.get(13, BigDecimal.class),
                            allergens.getOrDefault(r.get(0, UUID.class), List.of()), r.get(14, LocalDate.class)));
            return new Menu(companies.get().name(), dishes, dishes.stream().flatMap(d -> d.allergens().stream()).map(Allergen::name).distinct().sorted().toList());
        });
    }

    private org.jooq.Record visit(UUID key) {
        var r = db.fetchOne("SELECT id, contact_id, date, coalesce(booked_as, (SELECT name FROM contacts.contact c WHERE c.id = contact_id)) FROM restaurant.reservation WHERE feedback_key = ?::uuid AND state = 'DONE' AND feedback_asked_at > now() - interval '60 days'", key);
        if (r == null) throw Problem.notFound();
        return r;
    }
    @GetMapping("/feedback/{key}")
    ResponseEntity<Visit> asked(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return inside(company, request, s -> true, () -> { var v = visit(key); return new Visit(companies.get().name(), v.get(2, LocalDate.class), db.fetchOne("SELECT 1 FROM restaurant.feedback WHERE reservation_id = ?::uuid LIMIT 1", v.get(0)) != null); });
    }
    @PostMapping("/feedback/{key}")
    ResponseEntity<Visit> answer(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Opinion o, HttpServletRequest request) {
        return inside(company, request, s -> true, () -> {
            var v = visit(key);
            for (var e : new Object[][] {{"food", o.food()}, {"service", o.service()}}) if (!(e[1] instanceof Integer n) || n < 1 || n > 5) throw Problem.invalidField((String) e[0], "Choose 1 to 5 stars.");
            if (o.place() != null && (o.place() < 1 || o.place() > 5)) throw Problem.invalidField("place", "Choose 1 to 5 stars.");
            if (db.fetchOne("SELECT 1 FROM restaurant.feedback WHERE reservation_id = ?::uuid LIMIT 1", v.get(0)) != null) throw Problem.conflict("You answered already. Thank you!");
            var values = new HashMap<String, Object>(Map.of("name", v.get(3), "reservationId", v.get(0), "contactId", v.get(1), "date", v.get(2), "food", o.food(), "service", o.service()));
            values.put("place", o.place());
            put(values, "comment", o.comment(), 2000);
            records.make(FEEDBACK, values);
            return new Visit(companies.get().name(), v.get(2, LocalDate.class), true);
        });
    }
}
