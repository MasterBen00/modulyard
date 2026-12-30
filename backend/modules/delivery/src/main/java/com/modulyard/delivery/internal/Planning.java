package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;
import static com.modulyard.delivery.Delivery.ROUTE;

import com.modulyard.delivery.internal.Geo.Point;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Which driver brings what, in which order, and when they should arrive.
 * Everything that changes a route first locks its driver, then the route, then the jobs, so two people never wait for each other.
 */
@Component
class Planning {

    record Stop(UUID id, UUID job, String number, String kind, String recipient, String address, int position, String state, String windowFrom, String windowTo, LocalDate date, int parcels, BigDecimal weight, BigDecimal cashDue,
            Point place, boolean near, Instant plannedAt, Instant arrivedAt, Instant finishedAt, boolean addedLate) {
        boolean open() { return state.equals("OPEN") || state.equals("ARRIVED"); }
        boolean collects() { return kind.equals("COLLECT"); }
    }
    record Route(UUID id, int version, String number, LocalDate date, UUID driver, String driverName, UUID vehicle, String vehicleName, BigDecimal mostKg, Integer mostParcels, String state, String startTime, Instant acceptedAt, Instant startedAt, Instant endedAt, BigDecimal plannedKm) {}
    /** @param km from the stop before; @param eta when the driver should arrive */
    record Step(Stop stop, Instant eta, double km, List<String> warnings) {}
    /** @param km includes the return to the depot; @param kg and parcels are the most that is on board at once */
    record Plan(Route route, List<Step> steps, Instant start, Instant end, double km, BigDecimal kg, int parcels, boolean road, List<String> warnings) {}
    /** @param why what speaks for and against this driver */
    record Suggestion(UUID driver, String name, int score, List<String> why) {}

    static final String STOPS = """
            SELECT s.id, s.job_id, j.number, j.kind, j.recipient, j.address, s.position, s.state, j.window_from, j.window_to, j.date, j.parcels, j.weight, j.cash_due, coalesce(j.lat, a.lat) AS lat, coalesce(j.lng, a.lng) AS lng, j.lat IS NULL AS near,
                   s.planned_at, s.arrived_at, s.finished_at, s.added_late, s.route_id
              FROM delivery.stop s JOIN delivery.job j ON j.id = s.job_id LEFT JOIN delivery.area a ON a.id = j.area_id\s""";
    private static final String ROUTES = """
            SELECT r.id, r.version, r.number, r.date, r.driver_id, d.name, r.vehicle_id, v.name, v.most_kg, v.most_parcels, r.state, r.start_time, r.accepted_at, r.started_at, r.ended_at, r.planned_km
              FROM delivery.route r JOIN delivery.driver d ON d.id = r.driver_id LEFT JOIN delivery.vehicle v ON v.id = r.vehicle_id\s""";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Settings settings;
    private final Areas areas;
    private final JobRules jobs;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Messages messages;
    private final RoadRouting routing;

    Planning(DSLContext db, ObjectProvider<Records> records, Settings settings, Areas areas, JobRules jobs, Numbers numbers, Company.Current companies, Messages messages, RoadRouting routing) {
        this.db = db;
        this.records = records;
        this.settings = settings;
        this.areas = areas;
        this.jobs = jobs;
        this.numbers = numbers;
        this.companies = companies;
        this.messages = messages;
        this.routing = routing;
    }

    // ---- reading

    static Instant moment(Record r, int column) { return Clock.instant(r.get(column, OffsetDateTime.class)); }

    static Stop stop(Record r) {
        return new Stop(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, Integer.class), r.get(7, String.class), r.get(8, String.class), r.get(9, String.class),
                r.get(10, LocalDate.class), r.get(11, Integer.class), r.get(12, BigDecimal.class), r.get(13, BigDecimal.class), Point.of(r.get(14, BigDecimal.class), r.get(15, BigDecimal.class)), r.get(16, Boolean.class), moment(r, 17), moment(r, 18), moment(r, 19), r.get(20, Boolean.class));
    }

    private static Route route(Record r) {
        return new Route(r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, UUID.class), r.get(5, String.class), r.get(6, UUID.class), r.get(7, String.class), r.get(8, BigDecimal.class), r.get(9, Integer.class),
                r.get(10, String.class), r.get(11, String.class), moment(r, 12), moment(r, 13), moment(r, 14), r.get(15, BigDecimal.class));
    }

    Route route(UUID id) {
        var row = db.fetchOne(ROUTES + "WHERE r.id = ?::uuid", id);
        if (row == null) throw Problem.notFound();
        return route(row);
    }

    /** Of this day, and older ones that nobody finished. */
    List<Route> routes(LocalDate date) { return db.fetch(ROUTES + "WHERE r.archived_at IS NULL AND r.state <> 'CANCELLED' AND (r.date = ?::date OR (r.state IN ('PLANNED', 'RUNNING') AND r.date < ?::date)) ORDER BY d.name, r.number", date, date).map(Planning::route); }

    /** What a driver still has to do, and the routes that ended today. */
    List<Route> routesOf(UUID driver, LocalDate today) { return db.fetch(ROUTES + "WHERE r.archived_at IS NULL AND r.driver_id = ?::uuid AND (r.state IN ('PLANNED', 'RUNNING') OR (r.state = 'DONE' AND r.date >= ?::date)) ORDER BY r.date, r.number", driver, today).map(Planning::route); }

    List<Stop> stops(UUID route) { return db.fetch(STOPS + "WHERE s.route_id = ?::uuid AND s.state <> 'REMOVED' ORDER BY s.position, s.id", route).map(Planning::stop); }

    // ---- when and how far

    Plan plan(Route route) { return plan(route, stops(route.id()), settings.get(), companies.get().timeZone()); }

    /** Handled stops keep their real times. The rest follows from there, or from now when that is later. */
    Plan plan(Route route, List<Stop> stops, Settings.Values s, ZoneId zone) {
        var handled = stops.stream().filter(x -> x.finishedAt() != null).sorted(java.util.Comparator.comparing(Stop::finishedAt)).toList();
        var open = stops.stream().filter(Stop::open).toList();
        var start = route.startedAt() != null ? route.startedAt() : Clock.at(route.date(), route.startTime(), zone);
        var steps = new ArrayList<Step>();
        var here = s.depot();
        var legs = roadLegs(here, handled, open);
        boolean road = !legs.isEmpty();
        double km = 0;
        for (var x : handled) {
            double way = road ? legs.get(steps.size()).km() : Geo.km(here, x.place());
            steps.add(new Step(x, x.arrivedAt() != null ? x.arrivedAt() : x.finishedAt(), way, List.of()));
            km += way;
            if (x.place() != null) here = x.place();
        }
        var time = handled.isEmpty() ? start : handled.getLast().finishedAt();
        var now = Instant.now();
        for (var x : open) {
            var warnings = new ArrayList<String>();
            var leg = road ? legs.get(steps.size()) : null;
            double way = road ? leg.km() : Geo.km(here, x.place());
            km += way;
            var eta = x.arrivedAt() != null ? x.arrivedAt() : time.plusSeconds(road ? leg.seconds() : s.seconds(time, way, zone));
            if (route.state().equals("RUNNING") && x.arrivedAt() == null && eta.isBefore(now)) eta = now;
            if (x.place() == null) warnings.add("It has no place on the map, so its distance is not counted.");
            else if (x.near()) warnings.add("Only its area is known, so its place on the map is a guess.");
            if (!x.date().equals(route.date())) warnings.add("It is meant for " + companies.get().date(x.date()) + ".");
            else if (x.windowTo() != null && eta.isAfter(Clock.at(x.date(), x.windowTo(), zone))) warnings.add("It would arrive at " + Clock.time(eta, zone) + ", but the customer expects it " + Clock.window(x.windowFrom(), x.windowTo()) + ".");
            var ready = eta;
            if (x.windowFrom() != null && x.date().equals(route.date())) {
                var opens = Clock.at(x.date(), x.windowFrom(), zone);
                if (eta.isBefore(opens) && x.arrivedAt() == null) {
                    warnings.add("It would arrive " + Clock.minutes(eta, opens) + " minutes too early, and wait.");
                    ready = opens;
                }
            }
            steps.add(new Step(x, eta, way, warnings));
            time = ready.plusSeconds(s.stopMinutes() * 60L);
            if (x.place() != null) here = x.place();
        }
        double home = road ? legs.getLast().km() : steps.isEmpty() ? 0 : Geo.km(here, s.depot());
        km += home;
        var end = route.endedAt() != null ? route.endedAt() : steps.isEmpty() ? start : time.plusSeconds(road ? legs.getLast().seconds() : s.seconds(time, home, zone));

        // Deliveries are on board from the start and leave one by one; what is collected comes on board on the way.
        var kg = BigDecimal.ZERO;
        int parcels = 0;
        for (var x : steps) if (!x.stop().collects()) { kg = kg.add(weight(x.stop())); parcels += x.stop().parcels(); }
        var mostKg = kg;
        int mostParcels = parcels;
        for (var x : steps) {
            int way = x.stop().collects() ? 1 : -1;
            kg = kg.add(weight(x.stop()).multiply(BigDecimal.valueOf(way)));
            parcels += way * x.stop().parcels();
            mostKg = mostKg.max(kg);
            mostParcels = Math.max(mostParcels, parcels);
        }
        return new Plan(route, steps, start, end, km, mostKg, mostParcels, road, route.state().equals("DONE") ? List.of() : warnings(route, end, mostKg, mostParcels, zone, open.isEmpty(), s));
    }

    private List<RoadRouting.Leg> roadLegs(Point depot, List<Stop> handled, List<Stop> open) {
        if (!routing.enabled() || depot == null || handled.isEmpty() && open.isEmpty()) return List.of();
        var points = new ArrayList<Point>();
        points.add(depot);
        for (var stop : handled) points.add(stop.near() ? null : stop.place());
        for (var stop : open) points.add(stop.near() ? null : stop.place());
        points.add(depot);
        return routing.legs(points);
    }

    private static BigDecimal weight(Stop s) { return s.weight() == null ? BigDecimal.ZERO : s.weight(); }

    private List<String> warnings(Route r, Instant end, BigDecimal kg, int parcels, ZoneId zone, boolean empty, Settings.Values s) {
        var found = new ArrayList<String>();
        var company = companies.get();
        if (!empty && r.state().equals("PLANNED") && r.date().equals(company.today()) && Instant.now().isAfter(Clock.at(r.date(), r.startTime(), zone).plusSeconds(900)))
            found.add("It should have left at " + r.startTime() + ", so the times below are too early.");
        if (r.mostKg() != null && kg.compareTo(r.mostKg()) > 0) found.add("Too heavy: " + company.number(kg) + " kg on board, and " + r.vehicleName() + " may carry " + company.number(r.mostKg()) + " kg.");
        if (r.mostParcels() != null && parcels > r.mostParcels()) found.add("Too many parcels: " + parcels + " on board, and " + r.vehicleName() + " has room for " + r.mostParcels() + ".");
        if (r.vehicle() != null && r.state().equals("PLANNED")) {
            var bad = db.fetchOne("SELECT problems FROM delivery.vehicle_check WHERE vehicle_id = ?::uuid AND state = 'PROBLEM' AND archived_at IS NULL ORDER BY checked_at DESC LIMIT 1", r.vehicle());
            if (bad != null) found.add("A driver found a problem with " + r.vehicleName() + ", and nobody has solved it yet: " + bad.get(0, String.class).replace("\n", ", ") + ".");
        }
        if (r.vehicle() == null) found.add("No vehicle is chosen, so the load is not checked.");
        if (s.depot() == null && !empty) found.add("The depot has no place on the map yet, so the first and last distance are missing.");
        var hours = hours(r.driver(), r.date());
        if (hours.off() != null) found.add(r.driverName() + " " + hours.off() + ".");
        else if (hours.ends() != null) {
            if (r.startTime().compareTo(hours.starts()) < 0) found.add(r.driverName() + " starts work at " + hours.starts() + ".");
            if (!empty && end.isAfter(Clock.at(r.date(), hours.ends(), zone))) found.add("The route ends at " + Clock.time(end, zone) + ", but " + r.driverName() + " works until " + hours.ends() + ".");
        }
        return found;
    }

    /** @param off why the driver does not work on this day, or null; without any hours, every day is fine */
    record Hours(String off, String starts, String ends) {}

    Hours hours(UUID driver, LocalDate date) {
        var off = db.fetchOne("SELECT why FROM delivery.driver_off WHERE parent_id = ?::uuid AND ?::date BETWEEN from_date AND to_date LIMIT 1", driver, date);
        if (off != null) return new Hours("is off on this day" + (off.get(0) == null ? "" : ": " + off.get(0)), null, null);
        var row = db.fetchSingle("SELECT count(*), min(starts) FILTER (WHERE weekday = ?), max(ends) FILTER (WHERE weekday = ?) FROM delivery.driver_hours WHERE parent_id = ?::uuid", date.getDayOfWeek().name(), date.getDayOfWeek().name(), driver);
        boolean any = row.get(0, Long.class) > 0;
        if (any && row.get(1) == null) return new Hours("does not work on a " + date.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH), null, null);
        return new Hours(null, row.get(1, String.class), row.get(2, String.class));
    }

    // ---- changing

    void lockDrivers(Collection<UUID> drivers) {
        for (var id : drivers.stream().distinct().sorted().toList()) if (db.fetchOne("SELECT 1 FROM delivery.driver WHERE id = ?::uuid FOR UPDATE", id) == null) throw Problem.notFound();
    }

    private void lockRoute(UUID route) { db.fetch("SELECT 1 FROM delivery.route WHERE id = ?::uuid FOR UPDATE", route); }

    /** The driver whose route a job is on, or null. */
    private UUID driverOf(UUID job) {
        var row = db.fetchOne("SELECT r.driver_id FROM delivery.stop s JOIN delivery.route r ON r.id = s.route_id WHERE s.job_id = ?::uuid AND s.state IN ('OPEN', 'ARRIVED')", job);
        return row == null ? null : row.get(0, UUID.class);
    }

    /**
     * Gives jobs to a driver for a day. They join the route that is running or planned then, or start a new one.
     *
     * @param handed the parcels were given to this driver directly by the one who had them
     * @return the route
     */
    UUID assign(UUID driver, LocalDate date, Collection<UUID> ids, boolean handed) {
        if (ids == null || ids.isEmpty() || ids.size() > 200) throw Problem.invalid("Choose between 1 and 200 jobs.");
        if (date == null) throw Problem.invalidField("date", "Choose a day.");
        if (driver == null) throw Problem.invalidField("driver", "Choose a driver.");
        var drivers = new HashSet<UUID>(List.of(driver));
        for (var id : ids) if (driverOf(id) != null) drivers.add(driverOf(id));
        lockDrivers(drivers);
        var d = db.fetchSingle("SELECT name, user_id, vehicle_id, archived_at IS NOT NULL FROM delivery.driver WHERE id = ?::uuid", driver);
        if (d.get(3, Boolean.class)) throw Problem.conflict(d.get(0) + " no longer drives for you.");
        var name = d.get(0, String.class);
        var known = db.fetchOne("SELECT id FROM delivery.route WHERE driver_id = ?::uuid AND date = ?::date AND state IN ('PLANNED', 'RUNNING') AND archived_at IS NULL ORDER BY state = ? DESC, id DESC LIMIT 1", driver, date, handed ? "RUNNING" : "PLANNED");
        UUID route;
        if (known != null) route = known.get(0, UUID.class);
        else {
            var values = new HashMap<String, Object>(Map.of("number", numbers.next("RTE", date), "date", date, "driverId", driver, "state", "PLANNED", "startTime", settings.get().startTime()));
            var hours = hours(driver, date);
            if (hours.starts() != null && hours.starts().compareTo(settings.get().startTime()) > 0) values.put("startTime", hours.starts());
            values.put("vehicleId", d.get(2, UUID.class));
            values.put("ownerId", d.get(1, UUID.class));
            route = records.getObject().make(ROUTE, values);
        }
        lockRoute(route);
        var r = route(route);
        boolean running = r.state().equals("RUNNING");
        var added = new ArrayList<UUID>();
        for (var id : ids.stream().distinct().sorted().toList()) {
            var job = records.getObject().lock(JOB, id);
            if (route.equals(job.link("routeId"))) continue;
            // Somebody else moved it between our first look and the lock.
            var before = driverOf(id);
            if (before != null && !drivers.contains(before)) throw Problem.conflict("Someone else just changed " + job.text("number") + ". Look at the board again.");
            if (!List.of("NEW", "PLANNED", "FAILED", "OUT").contains(job.text("state")) || job.archived()) throw Problem.conflict(job.text("number") + " is finished, so it cannot be planned.");
            if (job.is("state", "OUT") && job.get("courierId") != null) throw Problem.conflict(job.text("number") + " is with " + job.labels().get("courierId") + ". Say how that ended first.");
            if (job.is("state", "OUT") && !handed) throw Problem.conflict(job.text("number") + " is on the way with " + job.labels().get("driverId") + ". Say that the parcel was handed to " + name + ", or take it off that route first.");
            var holder = db.fetchOne("SELECT driver_id FROM delivery.parcel WHERE job_id = ?::uuid AND place = 'DRIVER' LIMIT 1", id);
            if (holder != null && !holder.get(0, UUID.class).equals(driver)) {
                if (!handed) throw Problem.conflict("The parcel of " + job.text("number") + " is still with " + jobs.withDriver(id) + ". Say when it is back at the depot, or that it was handed to " + name + ".");
                if (!running) throw Problem.conflict("A parcel can only be handed over to a driver who has started. " + name + " has not.");
            }
            if (running) jobs.canLeave(id);
            db.execute("UPDATE delivery.stop SET state = 'REMOVED' WHERE job_id = ?::uuid AND state IN ('OPEN', 'ARRIVED')", id);
            db.execute("INSERT INTO delivery.stop (company_id, route_id, job_id, position, added_late) SELECT platform.current_company(), ?::uuid, ?::uuid, coalesce(max(position), 0) + 1, ? FROM delivery.stop WHERE route_id = ?::uuid", route, id, running, route);
            var values = new HashMap<String, Object>(Map.of("state", running ? "OUT" : "PLANNED", "driverId", driver, "routeId", route));
            values.put("ownerId", d.get(1, UUID.class));
            records.getObject().set(JOB, id, values, "given to " + name);
            if (running && !job.is("kind", "COLLECT")) db.execute("UPDATE delivery.parcel SET place = 'DRIVER', driver_id = ?::uuid WHERE job_id = ?::uuid", driver, id);
            jobs.event(id, route, "PLANNED", (job.get("routeId") == null ? "Given to " : "Moved to ") + name + " for " + companies.get().date(date) + ", route " + r.number() + (running ? ", which had started already" : "") + ".", Instant.now());
            added.add(id);
        }
        if (running) fixTimes(route, false);
        for (var id : added) {
            if (running) messages.onWay(id); else messages.planned(id);
        }
        return route;
    }

    /** Remembers the plan as it is now, to explain later what went differently. */
    void fixTimes(UUID route, boolean all) {
        for (var step : plan(route(route)).steps()) if (all || step.stop().plannedAt() == null) db.execute("UPDATE delivery.stop SET planned_at = ?::timestamptz WHERE id = ?::uuid", Clock.utc(step.eta()), step.stop().id());
    }

    /** @param back the driver already had the parcel, and it is at the depot again */
    void takeOff(UUID job, boolean back) {
        var driver = driverOf(job);
        if (driver == null) throw Problem.conflict("This job is not on a route.");
        lockDrivers(List.of(driver));
        records.getObject().lock(JOB, job);
        var stop = db.fetchOne("SELECT s.id, s.route_id, r.number, d.name FROM delivery.stop s JOIN delivery.route r ON r.id = s.route_id JOIN delivery.driver d ON d.id = r.driver_id WHERE s.job_id = ?::uuid AND s.state IN ('OPEN', 'ARRIVED') AND r.driver_id = ?::uuid", job, driver);
        if (stop == null) throw Problem.conflict("Someone else just changed this. Look at the board again.");
        var holder = jobs.withDriver(job);
        if (holder != null && !back) throw Problem.conflict(holder + " has the parcel. Say when it is back at the depot.");
        db.execute("UPDATE delivery.stop SET state = 'REMOVED' WHERE id = ?::uuid", stop.get(0));
        if (holder != null) db.execute("UPDATE delivery.parcel SET place = 'DEPOT', driver_id = NULL WHERE job_id = ?::uuid AND place = 'DRIVER'", job);
        jobs.free(job, "NEW", "taken off route " + stop.get(2), Map.of());
        jobs.event(job, stop.get(1, UUID.class), "TAKEN_OFF", "Taken off route " + stop.get(2) + " of " + stop.get(3) + (holder == null ? "." : ". The parcel is at the depot."), Instant.now());
    }

    /** @param ids every stop that is still open, in the new order */
    void reorder(UUID route, List<UUID> ids) {
        lockDrivers(List.of(route(route).driver()));
        lockRoute(route);
        var r = route(route);
        if (!List.of("PLANNED", "RUNNING").contains(r.state())) throw Problem.conflict("This route is finished.");
        var stops = stops(route);
        var open = stops.stream().filter(Stop::open).map(Stop::id).toList();
        if (ids == null || ids.size() != open.size() || !new HashSet<>(open).equals(new HashSet<>(ids))) throw Problem.conflict("This route has changed in the meantime. Look at it again, then change the order.");
        if (open.equals(ids)) return;
        int position = stops.stream().filter(x -> !x.open()).mapToInt(Stop::position).max().orElse(0);
        for (var id : ids) db.execute("UPDATE delivery.stop SET position = ? WHERE id = ?::uuid", ++position, id);
        records.getObject().set(ROUTE, route, Map.of(), "order changed");
        if (r.state().equals("RUNNING")) for (var x : stops) if (x.open()) jobs.event(x.job(), route, "ORDER", "The order of route " + r.number() + " was changed while the driver was on the way.", Instant.now());
    }

    /** Finds a short order by itself, inside the promised times and what fits. A stop where the driver is standing stays first. */
    void shortest(UUID route) {
        lockDrivers(List.of(route(route).driver()));
        var stops = stops(route);
        var depot = settings.get().depot();
        var here = stops.stream().filter(x -> x.finishedAt() != null && x.place() != null).max(java.util.Comparator.comparing(Stop::finishedAt)).map(Stop::place).orElse(depot);
        var r = route(route);
        var s = settings.get();
        var hours = hours(r.driver(), r.date());
        boolean running = r.state().equals("RUNNING");
        double begins = running ? Instant.now().atZone(companies.get().timeZone()).toLocalTime().toSecondOfDay() / 60.0 : DayPlanner.minute(r.startTime(), 0);
        var van = new DayPlan.Van(r.driver(), here, begins, DayPlanner.minute(hours.ends(), 1440), r.mostKg() == null ? 1e9 : r.mostKg().doubleValue(), r.mostParcels() == null ? 1e9 : r.mostParcels(), java.util.Set.of(), running);
        var tasks = stops.stream().filter(x -> x.open() && (x.place() != null || x.state().equals("ARRIVED"))).map(x -> DayPlanner.task(x, r.date(), java.util.Set.of(), r.driver())).sorted(java.util.Comparator.comparing(DayPlan.Task::first).reversed()).toList();
        var ids = new LinkedHashSet<UUID>();
        var byJob = stops.stream().filter(Stop::open).collect(java.util.stream.Collectors.toMap(Stop::job, Stop::id));
        for (var t : new DayPlan(depot, s.stopMinutes(), s::minutes).make(List.of(van), java.util.Map.of(r.driver(), tasks), List.of()).ways().get(r.driver())) ids.add(byJob.get(t.id()));
        // What has no place on the map comes last.
        for (var x : stops) if (x.open()) ids.add(x.id());
        reorder(route, List.copyOf(ids));
    }

    void cancelRoute(Rec route) {
        if (stops(route.id()).stream().anyMatch(Stop::open)) throw Problem.conflict("There are still jobs on this route. Take them off or give them to another driver first.");
        records.getObject().set(ROUTE, route.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    // ---- who should take it

    /** The best driver first. Only our own numbers count: hours, room, how much there is to do, and how near the route passes. */
    List<Suggestion> suggest(UUID job, LocalDate date) {
        var row = db.fetchOne("SELECT coalesce(j.lat, a.lat), coalesce(j.lng, a.lng), j.weight, j.parcels, j.needs FROM delivery.job j LEFT JOIN delivery.area a ON a.id = j.area_id WHERE j.id = ?::uuid", job);
        if (row == null) throw Problem.notFound();
        var place = Point.of(row.get(0, BigDecimal.class), row.get(1, BigDecimal.class));
        var weight = row.get(2, BigDecimal.class) == null ? BigDecimal.ZERO : row.get(2, BigDecimal.class);
        var company = companies.get();
        var s = settings.get();
        var found = new ArrayList<Suggestion>();
        for (var d : db.fetch("SELECT d.id, d.name, v.name, v.most_kg, v.most_parcels, d.skills FROM delivery.driver d LEFT JOIN delivery.vehicle v ON v.id = d.vehicle_id WHERE d.archived_at IS NULL ORDER BY d.name, d.id")) {
            var why = new ArrayList<String>();
            int score = 100;
            var hours = hours(d.get(0, UUID.class), date);
            if (hours.off() != null) { score -= 100; why.add(Character.toUpperCase(hours.off().charAt(0)) + hours.off().substring(1)); }
            else if (hours.ends() != null) why.add("Works " + hours.starts() + " to " + hours.ends());
            var missing = new ArrayList<>(DayPlanner.tags(row.get(4, String[].class)));
            missing.removeAll(DayPlanner.tags(d.get(5, String[].class)));
            if (!missing.isEmpty()) { score -= 80; why.add("Cannot do this: " + String.join(", ", missing)); }
            var kg = weight;
            int parcels = row.get(3, Integer.class), stops = 0;
            double near = place == null || s.depot() == null ? Double.MAX_VALUE : Geo.km(s.depot(), place);
            boolean passes = false;
            for (var x : db.fetch(STOPS + "JOIN delivery.route r ON r.id = s.route_id WHERE r.driver_id = ?::uuid AND r.date = ?::date AND r.state IN ('PLANNED', 'RUNNING') AND s.state IN ('OPEN', 'ARRIVED') AND s.job_id <> ?::uuid", d.get(0), date, job).map(Planning::stop)) {
                stops++;
                kg = kg.add(weight(x));
                parcels += x.parcels();
                if (place != null && x.place() != null && Geo.km(place, x.place()) < near) { near = Geo.km(place, x.place()); passes = true; }
            }
            if (d.get(3, BigDecimal.class) != null && kg.compareTo(d.get(3, BigDecimal.class)) > 0) { score -= 60; why.add("Too heavy for " + d.get(2) + ": " + company.number(kg) + " of " + company.number(d.get(3, BigDecimal.class)) + " kg"); }
            else if (d.get(4, Integer.class) != null && parcels > d.get(4, Integer.class)) { score -= 60; why.add("No room in " + d.get(2) + ": " + parcels + " of " + d.get(4) + " parcels"); }
            else if (d.get(2) != null) why.add("Has room in " + d.get(2));
            why.add(stops == 0 ? "Nothing planned yet" : stops + (stops == 1 ? " stop" : " stops") + " to do");
            score -= stops * 2;
            if (near != Double.MAX_VALUE) {
                score -= (int) Math.min(40, Math.round(near * 2));
                why.add(company.number(Geo.rounded(near)) + " km from " + (passes ? "the nearest stop" : "the depot"));
            }
            found.add(new Suggestion(d.get(0, UUID.class), d.get(1, String.class), Math.max(score, 0), why));
        }
        found.sort(java.util.Comparator.comparingInt(Suggestion::score).reversed().thenComparing(Suggestion::name));
        return found;
    }
}
