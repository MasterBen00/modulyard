package com.modulyard.delivery.internal;

import com.modulyard.delivery.internal.DayPlan.Task;
import com.modulyard.delivery.internal.DayPlan.Van;
import com.modulyard.delivery.internal.Geo.Point;
import com.modulyard.delivery.internal.Planning.Stop;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Proposes routes for a whole day, or a better way from here on when something changed. Nothing changes before a person agrees. */
@RestController
@RequestMapping("/api/delivery/day-plan")
class DayPlanner {

    /** @param drivers only these, or null for everybody who works; @param move also give planned jobs to other drivers */
    record Ask(LocalDate date, List<UUID> drivers, boolean move) {}
    /** @param from the driver who has it now, or null */
    record Job(UUID id, String number, String recipient, String address, String eta, String window, boolean late, String from) {}
    record Way(UUID driver, String name, boolean running, List<Job> jobs, BigDecimal km, BigDecimal before, String ends, boolean changed) {}
    record Left(UUID id, String number, String recipient, String why) {}
    record Plan(LocalDate date, List<Way> routes, List<Left> left, BigDecimal km, BigDecimal before) {}
    record Chosen(UUID driver, List<UUID> jobs) {}
    record Use(LocalDate date, List<Chosen> routes) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Planning planning;
    private final Settings settings;
    private final Records records;
    private final Company.Current companies;

    DayPlanner(DSLContext db, TransactionTemplate transaction, Planning planning, Settings settings, Records records, Company.Current companies) {
        this.db = db;
        this.transaction = transaction;
        this.planning = planning;
        this.settings = settings;
        this.records = records;
        this.companies = companies;
    }

    static Set<String> tags(String[] all) { return all == null ? Set.of() : Arrays.stream(all).map(t -> t.strip().toLowerCase(Locale.ROOT)).collect(Collectors.toSet()); }

    static double minute(String time, double otherwise) { return time == null ? otherwise : Integer.parseInt(time.substring(0, 2)) * 60 + Integer.parseInt(time.substring(3)); }

    /** An old promise is broken already, so only the promises of this day count. */
    static Task task(Stop x, LocalDate date, Set<String> needs, UUID only) {
        boolean today = x.date().equals(date);
        return new Task(x.job(), x.place(), today ? minute(x.windowFrom(), 0) : 0, today ? minute(x.windowTo(), 1e6) : 1e6, x.weight() == null ? 0 : x.weight().doubleValue(), x.parcels(), x.collects(), needs, only, x.state().equals("ARRIVED"));
    }

    private static String clock(double minute) {
        long all = Math.round(Math.max(0, minute));
        return String.format("%02d:%02d", all / 60 % 24, all % 60) + (all >= 1440 ? " next day" : "");
    }

    /** What is asked of a driver, for jobs that are planned already. */
    private Map<UUID, Set<String>> needs(List<UUID> jobs) {
        return db.fetch("SELECT id, needs FROM delivery.job WHERE id = ANY(?::uuid[]) AND needs IS NOT NULL", (Object) jobs.toArray(UUID[]::new)).intoMap(r -> r.get(0, UUID.class), r -> tags(r.get(1, String[].class)));
    }

    @PostMapping("/try")
    Plan propose(@RequestBody Ask ask) {
        Actor.current().require(DeliveryTypes.PLAN);
        return Actor.withModuleRights(() -> transaction.execute(t -> work(ask)));
    }

    private Plan work(Ask ask) {
        var company = companies.get();
        var date = ask.date() == null ? company.today() : ask.date();
        if (date.isBefore(company.today())) throw Problem.invalidField("date", "This day has already passed.");
        var s = settings.get();
        if (s.depot() == null) throw Problem.conflict("Say where the depot is first, in the delivery settings.");
        var zone = company.timeZone();
        double now = date.equals(company.today()) ? Instant.now().atZone(zone).toLocalTime().toSecondOfDay() / 60.0 : 0;
        var vans = new ArrayList<Van>();
        var known = new HashMap<UUID, List<Task>>();
        var open = new ArrayList<Task>();
        var names = new HashMap<UUID, String>();
        var infos = new HashMap<UUID, Job>();
        var windows = new HashMap<UUID, Double>();
        var hidden = new ArrayList<Left>();
        var routes = planning.routes(date).stream().filter(r -> r.date().equals(date) && List.of("PLANNED", "RUNNING").contains(r.state())).toList();
        for (var d : db.fetch("SELECT d.id, d.name, v.most_kg, v.most_parcels, d.skills FROM delivery.driver d LEFT JOIN delivery.vehicle v ON v.id = d.vehicle_id WHERE d.archived_at IS NULL ORDER BY d.name, d.id")) {
            var id = d.get(0, UUID.class);
            names.put(id, d.get(1, String.class));
            if (ask.drivers() != null && !ask.drivers().contains(id)) continue;
            var hours = planning.hours(id, date);
            // The same route that new jobs of this driver join.
            var route = routes.stream().filter(r -> r.driver().equals(id)).max(java.util.Comparator.comparing((Planning.Route r) -> r.state().equals("PLANNED")).thenComparing(Planning.Route::id)).orElse(null);
            boolean running = route != null && route.state().equals("RUNNING");
            if (hours.off() != null && route == null) continue;
            var stops = route == null ? List.<Stop>of() : planning.stops(route.id());
            var here = s.depot();
            double begins = Math.max(now, route != null ? minute(route.startTime(), 0) : Math.max(minute(s.startTime(), 0), minute(hours.starts(), 0)));
            if (running) {
                begins = now;
                here = stops.stream().filter(x -> x.finishedAt() != null && x.place() != null).max(java.util.Comparator.comparing(Stop::finishedAt)).map(Stop::place).orElse(here);
            }
            var kg = route != null ? route.mostKg() : d.get(2, BigDecimal.class);
            var parcels = route != null ? route.mostParcels() : d.get(3, Integer.class);
            // Somebody who is off keeps nothing when jobs may move. Otherwise a person decides.
            boolean gone = hours.off() != null && !running;
            var mine = new ArrayList<Task>();
            var asked = needs(stops.stream().map(Stop::job).toList());
            for (var x : stops) if (x.open()) {
                boolean free = ask.move() && !running && x.place() != null;
                var task = task(x, date, asked.getOrDefault(x.job(), Set.of()), free ? null : id);
                infos.put(x.job(), new Job(x.job(), x.number(), x.recipient(), x.address(), null, x.date().equals(date) ? Clock.window(x.windowFrom(), x.windowTo()) : null, false, names.get(id)));
                windows.put(x.job(), task.to());
                if (free && gone) open.add(task); else mine.add(task);
            }
            if (gone && ask.move() && mine.isEmpty()) continue;
            vans.add(new Van(id, here, begins, minute(hours.ends(), 1440), kg == null ? 1e9 : kg.doubleValue(), parcels == null ? 1e9 : parcels, tags(d.get(4, String[].class)), running));
            mine.sort(java.util.Comparator.comparing(Task::first).reversed());
            known.put(id, mine);
        }
        for (var r : db.fetch("""
                SELECT j.id, j.number, j.recipient, j.address, j.date, j.window_from, j.window_to, j.weight, j.parcels, j.kind, j.needs, coalesce(j.lat, a.lat), coalesce(j.lng, a.lng)
                  FROM delivery.job j LEFT JOIN delivery.area a ON a.id = j.area_id
                 WHERE j.archived_at IS NULL AND j.state = 'NEW' AND j.date <= ?::date AND NOT EXISTS (SELECT 1 FROM delivery.parcel p WHERE p.job_id = j.id AND p.place = 'DRIVER') ORDER BY j.date, j.id LIMIT 500""", date)) {
            var id = r.get(0, UUID.class);
            var place = Point.of(r.get(11, BigDecimal.class), r.get(12, BigDecimal.class));
            if (place == null) {
                hidden.add(new Left(id, r.get(1, String.class), r.get(2, String.class), "It has no place on the map. Give it an area or a place first."));
                continue;
            }
            // An old promise is broken already, so the job goes wherever it fits.
            boolean today = r.get(4, LocalDate.class).equals(date);
            var task = new Task(id, place, today ? minute(r.get(5, String.class), 0) : 0, today ? minute(r.get(6, String.class), 1e6) : 1e6, r.get(7) == null ? 0 : r.get(7, BigDecimal.class).doubleValue(), r.get(8, Integer.class), "COLLECT".equals(r.get(9, String.class)), tags(r.get(10, String[].class)), null, false);
            infos.put(id, new Job(id, r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), null, today ? Clock.window(r.get(5, String.class), r.get(6, String.class)) : null, false, null));
            windows.put(id, task.to());
            open.add(task);
        }
        var maker = new DayPlan(s.depot(), s.stopMinutes(), s::minutes);
        var result = maker.make(vans, known, open);
        var ways = new ArrayList<Way>();
        double km = 0, before = 0;
        for (var van : vans) {
            var tasks = result.ways().get(van.id());
            var was = known.get(van.id());
            double old = maker.way(van, was).km();
            before += old;
            if (tasks.isEmpty() && was.isEmpty()) continue;
            var way = maker.way(van, tasks);
            km += way.km();
            var jobs = new ArrayList<Job>();
            for (int i = 0; i < tasks.size(); i++) {
                var j = infos.get(tasks.get(i).id());
                jobs.add(new Job(j.id(), j.number(), j.recipient(), j.address(), clock(way.etas().get(i)), j.window(), way.etas().get(i) > windows.get(j.id()) + 0.5, names.get(van.id()).equals(j.from()) ? null : j.from() == null ? "" : j.from()));
            }
            ways.add(new Way(van.id(), names.get(van.id()), van.running(), jobs, Geo.rounded(way.km()), Geo.rounded(old), clock(way.end()), !tasks.stream().map(Task::id).toList().equals(was.stream().map(Task::id).toList())));
        }
        for (var l : result.left().entrySet()) hidden.add(new Left(l.getKey(), infos.get(l.getKey()).number(), infos.get(l.getKey()).recipient(), l.getValue()));
        return new Plan(date, ways, hidden, Geo.rounded(km), Geo.rounded(before));
    }

    @PostMapping("/use")
    void use(@RequestBody Use use) {
        Actor.current().require(DeliveryTypes.PLAN);
        if (use.date() == null || use.date().isBefore(companies.get().today())) throw Problem.invalidField("date", "This day has already passed.");
        if (use.routes() == null || use.routes().size() > 200) throw Problem.invalid("Choose the routes to use.");
        Actor.withModuleRights(() -> transaction.execute(t -> {
            var chosen = use.routes().stream().filter(r -> r.driver() != null && r.jobs() != null && !r.jobs().isEmpty()).toList();
            var all = chosen.stream().flatMap(r -> r.jobs().stream()).toList();
            if (new HashSet<>(all).size() != all.size()) throw Problem.invalid("A job can only be on one route.");
            var drivers = new HashSet<UUID>(chosen.stream().map(Chosen::driver).toList());
            db.fetch("SELECT DISTINCT r.driver_id FROM delivery.stop s JOIN delivery.route r ON r.id = s.route_id WHERE s.job_id = ANY(?::uuid[]) AND s.state IN ('OPEN', 'ARRIVED')", (Object) all.toArray(UUID[]::new)).forEach(r -> drivers.add(r.get(0, UUID.class)));
            planning.lockDrivers(drivers);
            // First everybody gets their jobs, then the order: a job may come from a driver further down the list.
            var routes = new HashMap<UUID, UUID>();
            for (var c : chosen) routes.put(c.driver(), planning.assign(c.driver(), use.date(), c.jobs(), false));
            for (var c : chosen) {
                var stops = planning.stops(routes.get(c.driver())).stream().filter(Stop::open).collect(Collectors.toMap(Stop::job, Stop::id));
                if (!stops.keySet().equals(new HashSet<>(c.jobs()))) throw Problem.conflict("The routes have changed in the meantime. Make a new proposal.");
                planning.reorder(routes.get(c.driver()), c.jobs().stream().map(stops::get).toList());
            }
            for (var r : planning.routes(use.date())) if (r.state().equals("PLANNED") && r.date().equals(use.date()) && drivers.contains(r.driver()) && planning.stops(r.id()).isEmpty()) planning.cancelRoute(records.lock(com.modulyard.delivery.Delivery.ROUTE, r.id()));
            return null;
        }));
    }
}
