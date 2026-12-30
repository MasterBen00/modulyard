package com.modulyard.bookings.internal;

import static com.modulyard.bookings.Bookings.BOOKING;

import com.modulyard.bookings.internal.Places.Except;
import com.modulyard.bookings.internal.Places.Service;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Several services in one visit. Finds the order in which the customer waits least. */
@Configuration
class Visits {

    record Step(UUID service, String name, String time, int minutes) {}
    /** @param waiting minutes between the services, all together; @param price only for the page of customers */
    record Plan(String starts, String ends, int waiting, List<Step> steps, String price, String fee) {
        Plan costs(String price, String fee) { return new Plan(starts, ends, waiting, steps, price, fee); }
    }
    record Wish(UUID service, String time) {}
    record Other(UUID id, String number, String service, String time, String state) {}

    static final int MOST = 4;
    /** Nobody sits around longer than this between two services. */
    private static final int LONGEST_WAIT = 90;

    private final DSLContext db;
    private final Places places;
    private final Records records;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Messages messages;

    Visits(DSLContext db, Places places, Records records, Numbers numbers, Company.Current companies, Messages messages) {
        this.db = db;
        this.places = places;
        this.records = records;
        this.numbers = numbers;
        this.companies = companies;
        this.messages = messages;
    }

    @Bean static NumberSeries visitNumbers() { return new NumberSeries("VIS", "Visits with several services"); }

    static void check(List<Service> services) {
        if (services.size() < 2 || services.size() > MOST) throw Problem.invalid("Choose between 2 and 4 services.");
        for (var s : services) if (s.isClass()) throw Problem.invalid(s.name() + " is a class with its own dates, so it is booked alone.");
        if (services.stream().map(Service::zone).distinct().count() > 1) throw Problem.invalid("These services are in places with different clock times. Book them one by one.");
    }

    private static int minute(String time) { return Integer.parseInt(time.substring(0, 2)) * 60 + Integer.parseInt(time.substring(3, 5)); }
    private static String clock(int minute) { return "%02d:%02d".formatted(minute / 60, minute % 60); }

    /** The pause two services need when the same person or room may do both. */
    private static int between(Service a, Service b) { return Collections.disjoint(a.all(), b.all()) ? 0 : a.clean() + b.prepare(); }

    /** For every time at which a visit can start, the order with the least waiting. */
    List<Plan> plans(List<Service> services, LocalDate date, boolean strict) {
        check(services);
        var free = new ArrayList<TreeSet<Integer>>();
        for (var s : services) {
            var times = new TreeSet<Integer>();
            places.free(s, date, 1, s.minutes(), List.of(), strict, Except.NOTHING).forEach(d -> d.times().forEach(t -> times.add(minute(t))));
            if (times.isEmpty()) return List.of();
            free.add(times);
        }
        var best = new TreeMap<Integer, Plan>();
        order(services, free, new ArrayList<>(), best);
        return List.copyOf(best.values());
    }

    private static void order(List<Service> services, List<TreeSet<Integer>> free, List<Integer> chosen, Map<Integer, Plan> best) {
        if (chosen.size() < services.size()) {
            for (int i = 0; i < services.size(); i++) if (!chosen.contains(i)) {
                chosen.add(i);
                order(services, free, chosen, best);
                chosen.removeLast();
            }
            return;
        }
        for (int start : free.get(chosen.getFirst())) {
            var steps = new ArrayList<Step>();
            int at = start, waiting = 0;
            Service before = null;
            for (int i : chosen) {
                var s = services.get(i);
                var time = before == null ? Integer.valueOf(start) : free.get(i).ceiling(at + between(before, s));
                if (time == null || time - at > LONGEST_WAIT) break;
                waiting += time - at;
                steps.add(new Step(s.id(), s.name(), clock(time), s.minutes()));
                at = time + s.minutes();
                before = s;
            }
            if (steps.size() < services.size() || at > 24 * 60) continue;
            var plan = new Plan(clock(start), clock(at % (24 * 60)), waiting, List.copyOf(steps), null, null);
            best.merge(start, plan, (a, b) -> Comparator.comparingInt(Plan::waiting).compare(a, b) <= 0 ? a : b);
        }
    }

    /**
     * Books all of them or none.
     * @param values what every booking gets, such as the customer
     * @param prices what the customer was shown for each, or null for the usual ones
     * @param strict also keeps to the rules for customers, such as how long before
     */
    String book(List<Wish> wishes, LocalDate date, Map<String, Object> values, List<java.math.BigDecimal> prices, boolean strict) {
        if (date == null) throw Problem.invalidField("date", "Choose a day.");
        if (wishes == null || wishes.stream().anyMatch(w -> w.service() == null || !Places.isTime(w.time()))) throw Problem.invalid("Choose a time first.");
        var services = wishes.stream().map(w -> places.service(w.service())).toList();
        check(services);
        for (int i = 1; i < wishes.size(); i++) if (minute(wishes.get(i).time()) < minute(wishes.get(i - 1).time()) + services.get(i - 1).minutes()) throw Problem.invalid("These services overlap. Choose a time again.");
        var visit = numbers.next("VIS", companies.get().today());
        for (int i = 0; i < wishes.size(); i++) {
            var s = services.get(i);
            var why = places.why(s, date, wishes.get(i).time(), s.minutes(), List.of(), strict, Except.NOTHING);
            if (!why.isEmpty()) throw Problem.conflict(s.name() + ": " + why.getFirst().neutral() + " Choose a time again.");
            var one = new HashMap<>(values);
            one.putAll(Map.of("serviceId", s.id(), "date", date, "time", wishes.get(i).time(), "people", 1, "visit", visit));
            if (prices != null) one.put("price", prices.get(i));
            records.make(BOOKING, one);
        }
        messages.visited(visit);
        return visit;
    }

    List<Other> others(UUID booking) {
        return db.fetch("""
                SELECT o.id, o.number, s.name, o.time, o.state FROM bookings.booking b JOIN bookings.booking o ON o.visit = b.visit AND o.id <> b.id JOIN bookings.service s ON s.id = o.service_id
                 WHERE b.id = ?::uuid AND o.archived_at IS NULL ORDER BY o.starts_at""", booking).map(r -> new Other(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class)));
    }
}
