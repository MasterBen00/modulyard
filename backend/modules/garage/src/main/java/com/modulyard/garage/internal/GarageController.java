package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
import static com.modulyard.garage.internal.Settings.blank;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.repairs.RepairDesk;
import com.modulyard.repairs.Repairs;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the screens of the car workshop need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/garage")
@Transactional
class GarageController {

    record Named(UUID id, String name) {}
    record Bay(UUID id, String name, String kind, boolean outOfUse) {}
    record Slot(UUID id, UUID bay, UUID job, String number, String car, String contact, String problem, String state, OffsetDateTime startsAt, OffsetDateTime endsAt, UUID person, String personName, boolean waits, String note, boolean online) {}
    record Waiting(UUID job, String number, String car, String contact, String problem, String state, int minutes, OffsetDateTime promisedAt, String priority) {}
    record Plan(LocalDate day, LocalTime opens, LocalTime closes, boolean open, List<Bay> bays, List<Slot> slots, List<Waiting> waiting, List<Named> people, List<Planner.Load> load, boolean canPlan) {}
    record Id(UUID id) {}
    record CheckCard(UUID id, String number, String car, String state, int red, int amber, BigDecimal offered, OffsetDateTime sentAt) {}
    record Out(UUID id, String number, String car, String contact, String phone, OffsetDateTime at, boolean late, String state) {}
    record DueSoon(UUID vehicle, String car, String text, LocalDate on, Integer atMeter, boolean late) {}
    record Today(List<Slot> slots, List<CheckCard> checks, List<Out> drives, List<DueSoon> dues, int stored, int later, boolean ready, boolean canPlan, boolean canFloor, boolean canDesk) {}
    record Line(UUID id, String area, String text, String unit, BigDecimal amber, BigDecimal red, BigDecimal value, String colour, String note, UUID faultId, BigDecimal price, String answer, List<UUID> photos) {}
    record Fault(UUID id, String name, BigDecimal price) {}
    record Sheet(UUID id, String number, String state, UUID job, String jobNumber, UUID device, String car, String contact, Integer meter, String distanceUnit, String text, String answeredBy, OffsetDateTime answeredAt, OffsetDateTime sentAt, List<Line> lines, List<Fault> faults, String page, boolean canFloor, boolean canDesk) {}
    record Looks(List<Checks.Look> lines, Integer meter, String text) {}
    record More(String area, String text) {}
    record Tell(boolean tell) {}
    record Told(boolean told) {}
    record Answers(Map<UUID, String> answers, String by) {}
    record Photo(UUID file) {}
    record Later(UUID id, String text, String colour, LocalDate foundOn, String told, BigDecimal price) {}
    record Set(UUID id, String number, String season, String state, String place, String brand, String size, BigDecimal least, String colour) {}
    record Drive(UUID id, String number, String car, String state, OffsetDateTime until) {}
    record OfJob(boolean car, UUID device, UUID vehicle, String page, boolean booked, boolean open, List<Slot> slots, List<CheckCard> checks, List<Later> later, List<Set> tyres, List<Drive> drives, int minutes, boolean canPlan, boolean canFloor, boolean canDesk) {}
    record Visit(UUID id, String number, String problem, String state, OffsetDateTime at, Integer meter, BigDecimal total) {}
    record DateLine(UUID id, String text, LocalDate onDate, Integer atMeter, boolean late, boolean soon) {}
    record OfCar(UUID device, String car, String plate, Integer meter, String distanceUnit, String page, List<DateLine> dates, List<Visit> visits, List<Later> later, List<Set> tyres) {}
    record Done(LocalDate on, Integer meter) {}
    record Season(String season) {}
    record Mounted(Set set, Set onCar, List<Named> jobs) {}
    record Agreement(String car, String plate, Integer meter, Integer fuel, String damage, String terms, BigDecimal dayPrice, Integer freeDistance, BigDecimal distancePrice, BigDecimal fuelPrice, String distanceUnit, boolean canDesk) {}
    record Free(UUID id, String name, String plate, String gearbox) {}
    record Options(Settings.Values values, String page, boolean started) {}
    record Count(int count) {}

    private static final String SLOTS = "SELECT s.id, s.bay_id, s.job_id, j.number, d.name, c.name, j.problem, j.state, s.starts_at, s.ends_at, s.person_id, u.name, s.waits, s.note, s.online FROM garage.slot s JOIN repairs.job j ON j.id = s.job_id JOIN repairs.device d ON d.id = j.device_id JOIN contacts.contact c ON c.id = j.contact_id LEFT JOIN platform.app_user u ON u.id = s.person_id ";
    private static final String CARDS = "SELECT k.id, k.number, d.name, k.state, k.red, k.amber, k.offered, k.sent_at FROM garage.check_up k JOIN repairs.device d ON d.id = k.device_id WHERE k.archived_at IS NULL ";
    static final String PLANNED = "(SELECT coalesce(sum(f.minutes * l.quantity), 0)::int FROM repairs.job_line l JOIN repairs.fault f ON f.id = l.fault_id WHERE l.parent_id = j.id AND l.kind = 'WORK' AND l.answer <> 'NO')";

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Planner planner;
    private final Checks checks;
    private final Cars cars;
    private final Tyres tyres;
    private final Drives drives;
    private final Letters letters;
    private final Starter starter;
    private final RepairDesk desk;

    GarageController(DSLContext db, Company.Current companies, Records records, Settings settings, Planner planner, Checks checks, Cars cars, Tyres tyres, Drives drives, Letters letters, Starter starter, RepairDesk desk) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.planner = planner;
        this.checks = checks;
        this.cars = cars;
        this.tyres = tyres;
        this.drives = drives;
        this.letters = letters;
        this.starter = starter;
        this.desk = desk;
    }

    private static boolean can(String permission) { return Actor.current().can(permission); }
    private static void need(String permission) { Actor.current().require(permission); }
    private static void any() { if (!can(GarageTypes.PLAN) && !can(GarageTypes.FLOOR)) need(GarageTypes.DESK); }
    /** Stops when the person may not see this record, or it is put away. */
    private Rec get(String type, UUID id) {
        var r = records.get(type, id);
        if (r.archived()) throw Problem.conflict("Restore this record before you change it.");
        return r;
    }
    List<Slot> slots(String where, Object... values) {
        return db.resultQuery(SLOTS + where, values).fetch(r -> new Slot(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, OffsetDateTime.class), r.get(9, OffsetDateTime.class), r.get(10, UUID.class), r.get(11, String.class), r.get(12, Boolean.class), r.get(13, String.class), r.get(14, Boolean.class)));
    }
    private List<CheckCard> cards(String where, Object... values) { return db.resultQuery(CARDS + where, values).fetch(r -> new CheckCard(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, BigDecimal.class), r.get(7, OffsetDateTime.class))); }

    // ---- today

    @GetMapping("/today")
    Today today() {
        any();
        planner.tidy();
        var today = companies.get().today();
        var from = planner.at(today, LocalTime.MIN);
        var drives = db.resultQuery("SELECT d.id, d.number, k.name || ', ' || k.plate, c.name, c.phone, CASE d.state WHEN 'OUT' THEN d.until_at ELSE d.from_at END, d.state = 'OUT' AND d.until_at < now(), d.state FROM garage.drive d JOIN garage.courtesy k ON k.id = d.courtesy_id JOIN contacts.contact c ON c.id = d.contact_id WHERE d.archived_at IS NULL AND (d.state = 'OUT' OR d.state = 'BOOKED' AND d.from_at < ?::timestamptz) ORDER BY 6 LIMIT 50", from.plusDays(1))
                .fetch(r -> new Out(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, OffsetDateTime.class), r.get(6, Boolean.class), r.get(7, String.class)));
        var dues = db.resultQuery("SELECT v.id, v.name, l.text, l.on_date, l.at_meter, coalesce(l.on_date < ?::date, false) OR coalesce(l.at_meter <= d.meter, false) FROM garage.vehicle_date l JOIN garage.vehicle v ON v.id = l.parent_id AND v.archived_at IS NULL JOIN repairs.device d ON d.id = v.device_id AND d.archived_at IS NULL WHERE l.on_date <= ?::date + 14 OR l.at_meter <= d.meter ORDER BY l.on_date NULLS LAST, v.name LIMIT 20", today, today)
                .fetch(r -> new DueSoon(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, Integer.class), r.get(5, Boolean.class)));
        var counts = db.fetchSingle("SELECT (SELECT count(*)::int FROM garage.tyres WHERE state = 'STORED' AND archived_at IS NULL), (SELECT count(*)::int FROM garage.later WHERE state = 'OPEN' AND archived_at IS NULL), EXISTS (SELECT 1 FROM garage.bay WHERE archived_at IS NULL) AND EXISTS (SELECT 1 FROM garage.sheet WHERE archived_at IS NULL)");
        return new Today(slots("WHERE s.starts_at < ?::timestamptz AND s.ends_at > ?::timestamptz ORDER BY s.starts_at, j.number", from.plusDays(1), from), cards("AND k.state <> 'ANSWERED' ORDER BY k.state DESC, k.number LIMIT 50"), drives, dues, counts.get(0, Integer.class), counts.get(1, Integer.class), counts.get(2, Boolean.class), can(GarageTypes.PLAN), can(GarageTypes.FLOOR), can(GarageTypes.DESK));
    }

    // ---- the plan

    @GetMapping("/plan")
    Plan plan(@RequestParam(required = false) LocalDate day) {
        any();
        var s = settings.get();
        var on = day == null ? companies.get().today() : day;
        var from = planner.at(on, LocalTime.MIN);
        var monday = on.minusDays(on.getDayOfWeek().getValue() - 1L);
        var load = planner.load(monday, 14);
        var waiting = db.resultQuery("SELECT j.id, j.number, d.name, c.name, j.problem, j.state, " + PLANNED + ", j.promised_at, j.priority FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN repairs.kind k ON k.id = d.kind_id AND k.plate JOIN contacts.contact c ON c.id = j.contact_id"
                + " WHERE j.archived_at IS NULL AND j.state NOT IN ('READY', 'RETURNED', 'CANCELLED') AND NOT EXISTS (SELECT 1 FROM garage.slot s WHERE s.job_id = j.id AND s.ends_at > ?::timestamptz) ORDER BY CASE j.priority WHEN 'NOW' THEN 0 WHEN 'SOON' THEN 1 ELSE 2 END, j.promised_at NULLS LAST, j.number LIMIT 100", planner.at(companies.get().today(), LocalTime.MIN))
                .fetch(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), Math.max(r.get(6, Integer.class), s.leastMinutes()), r.get(7, OffsetDateTime.class), r.get(8, String.class)));
        return new Plan(on, s.opens(), s.closes(), Planner.open(s, on), db.resultQuery("SELECT id, name, kind, out_of_use FROM garage.bay WHERE archived_at IS NULL ORDER BY place, name").fetch(r -> new Bay(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class))),
                slots("WHERE s.starts_at < ?::timestamptz AND s.ends_at > ?::timestamptz ORDER BY s.starts_at", planner.at(on.plusDays(1), LocalTime.MIN), from), waiting,
                db.fetch("SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() ORDER BY u.name").map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))), load, can(GarageTypes.PLAN));
    }
    @PostMapping("/slots") Id put(@RequestBody Planner.Put p) { need(GarageTypes.PLAN); return new Id(planner.put(p, false)); }
    @DeleteMapping("/slots/{id}") void remove(@PathVariable UUID id) { need(GarageTypes.PLAN); planner.remove(id); }

    // ---- the check

    record Start(UUID job, UUID sheet) {}
    @PostMapping("/checks") Id start(@RequestBody Start s) { need(GarageTypes.FLOOR); records.get(Repairs.JOB, s.job()); return new Id(checks.start(s.job(), s.sheet())); }
    List<Line> lines(Rec c) {
        var photos = db.fetch("SELECT line_id, id FROM garage.check_photo WHERE check_id = ?::uuid ORDER BY id", c.id()).intoGroups(r -> r.get(0, UUID.class), r -> r.get(1, UUID.class));
        return c.lines("lines").stream().map(l -> new Line((UUID) l.get("id"), (String) l.get("area"), (String) l.get("text"), (String) l.get("unit"), (BigDecimal) l.get("amber"), (BigDecimal) l.get("red"), (BigDecimal) l.get("value"), (String) l.get("colour"), (String) l.get("note"), (UUID) l.get("faultId"), (BigDecimal) l.get("price"), (String) l.get("answer"), photos.getOrDefault((UUID) l.get("id"), List.of()))).toList();
    }
    @GetMapping("/checks/{id}")
    Sheet sheet(@PathVariable UUID id) {
        var c = records.get(CHECK, id);
        var d = db.fetchSingle("SELECT j.number, d.name, o.name, d.kind_id FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN contacts.contact o ON o.id = j.contact_id WHERE j.id = ?::uuid", c.link("jobId"));
        var faults = db.resultQuery("SELECT f.id, f.name, f.price + coalesce((SELECT sum(p.quantity * coalesce(p.price, 0)) FROM repairs.fault_part p WHERE p.parent_id = f.id), 0) FROM repairs.fault f WHERE f.kind_id = ?::uuid AND f.archived_at IS NULL ORDER BY f.place, f.name LIMIT 300", d.get(3)).fetch(r -> new Fault(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class)));
        return new Sheet(id, c.text("number"), c.text("state"), c.link("jobId"), d.get(0, String.class), c.link("deviceId"), d.get(1, String.class), d.get(2, String.class), (Integer) c.get("meter"), desk.distanceUnit(), c.text("text"), c.text("answeredBy"), (OffsetDateTime) c.get("answeredAt"), (OffsetDateTime) c.get("sentAt"), lines(c), faults, can(GarageTypes.FLOOR) || can(GarageTypes.DESK) ? letters.car(c.link("deviceId")) : null, can(GarageTypes.FLOOR), can(GarageTypes.DESK));
    }
    @PutMapping("/checks/{id}") Sheet look(@PathVariable UUID id, @RequestBody Looks l) { need(GarageTypes.FLOOR); checks.look(get(CHECK, id), l.lines() == null ? List.of() : l.lines(), l.meter(), l.text()); return sheet(id); }
    @PostMapping("/checks/{id}/lines") Sheet more(@PathVariable UUID id, @RequestBody More m) { need(GarageTypes.FLOOR); checks.add(get(CHECK, id), m.area(), m.text()); return sheet(id); }
    @PostMapping("/checks/{id}/send") Told send(@PathVariable UUID id, @RequestBody Tell t) { need(GarageTypes.FLOOR); return new Told(checks.send(get(CHECK, id), t.tell())); }
    @PostMapping("/checks/{id}/answer") void answer(@PathVariable UUID id, @RequestBody Answers a) { need(GarageTypes.DESK); checks.answer(get(CHECK, id), a.answers() == null ? Map.of() : a.answers(), blank(a.by()) == null ? "The customer" : blank(a.by())); }
    @PostMapping("/checks/{id}/lines/{line}/photos")
    void photo(@PathVariable UUID id, @PathVariable UUID line, @RequestBody Photo p) {
        need(GarageTypes.FLOOR);
        var c = get(CHECK, id);
        if (c.lines("lines").stream().noneMatch(l -> l.get("id").equals(line))) throw Problem.notFound();
        if (db.fetchOne("SELECT 1 FROM platform.stored_file WHERE id = ?::uuid AND record_type = ? AND record_id = ?::uuid AND content_type LIKE 'image/%' LIMIT 1", p.file(), CHECK, id) == null) throw Problem.notFound();
        if (db.fetchSingle("SELECT count(*)::int FROM garage.check_photo WHERE check_id = ?::uuid AND line_id = ?::uuid", id, line).get(0, Integer.class) >= 6) throw Problem.conflict("Six photos are enough for one line.");
        db.execute("INSERT INTO garage.check_photo (company_id, check_id, line_id, file_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), id, line, p.file());
    }
    @DeleteMapping("/checks/{id}/photos/{photo}") void noPhoto(@PathVariable UUID id, @PathVariable UUID photo) { need(GarageTypes.FLOOR); get(CHECK, id); if (db.execute("DELETE FROM garage.check_photo WHERE id = ?::uuid AND check_id = ?::uuid", photo, id) == 0) throw Problem.notFound(); }
    record File(UUID file) {}
    @GetMapping("/checks/{id}/photos/{photo}") File file(@PathVariable UUID id, @PathVariable UUID photo) { records.get(CHECK, id); return new File(db.fetchOptional("SELECT file_id FROM garage.check_photo WHERE id = ?::uuid AND check_id = ?::uuid", photo, id).orElseThrow(Problem::notFound).get(0, UUID.class)); }

    // ---- a repair and a car, seen from the workshop

    List<Later> later(UUID device) { return db.resultQuery("SELECT id, name, colour, found_on, told, price FROM garage.later WHERE device_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL ORDER BY colour DESC, found_on LIMIT 50", device).fetch(r -> new Later(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, String.class), r.get(5, BigDecimal.class))); }
    List<Set> sets(UUID device) { return db.resultQuery("SELECT t.id, t.number, t.season, t.state, t.place, t.brand, t.size, " + Tyres.LEAST + " FROM garage.tyres t WHERE t.device_id = ?::uuid AND t.state <> 'GONE' AND t.archived_at IS NULL ORDER BY t.state, t.number", device).fetch(r -> new Set(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, BigDecimal.class), tyres.colour(r.get(7, BigDecimal.class)))); }

    @GetMapping("/jobs/{id}")
    OfJob job(@PathVariable UUID id) {
        var j = records.get(Repairs.JOB, id);
        var device = j.link("deviceId");
        var state = j.text("state");
        if (!db.fetchSingle("SELECT k.plate FROM repairs.device d JOIN repairs.kind k ON k.id = d.kind_id WHERE d.id = ?::uuid", device).get(0, Boolean.class)) return new OfJob(false, device, null, null, false, false, List.of(), List.of(), List.of(), List.of(), List.of(), 0, false, false, false);
        boolean may = can(GarageTypes.PLAN) || can(GarageTypes.FLOOR) || can(GarageTypes.DESK);
        return new OfJob(true, device, may ? cars.of(device) : null, may ? letters.car(device) : null, state.equals("BOOKED"), desk.open(id), slots("WHERE s.job_id = ?::uuid ORDER BY s.starts_at", id), cards("AND k.job_id = ?::uuid ORDER BY k.number", id), later(device), sets(device),
                db.resultQuery("SELECT d.id, d.number, c.name || ', ' || c.plate, d.state, d.until_at FROM garage.drive d JOIN garage.courtesy c ON c.id = d.courtesy_id WHERE d.job_id = ?::uuid AND d.state <> 'CANCELLED' AND d.archived_at IS NULL ORDER BY d.number", id).fetch(r -> new Drive(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class))),
                Math.max(settings.get().leastMinutes(), db.fetchSingle("SELECT " + PLANNED + " FROM repairs.job j WHERE j.id = ?::uuid", id).get(0, Integer.class)), can(GarageTypes.PLAN), can(GarageTypes.FLOOR), can(GarageTypes.DESK));
    }
    List<DateLine> dates(Rec car, Integer meter) {
        var today = companies.get().today();
        int ahead = settings.get().dueDays();
        return car.lines("dates").stream().map(l -> {
            var on = (LocalDate) l.get("onDate");
            var at = (Integer) l.get("atMeter");
            return new DateLine((UUID) l.get("id"), (String) l.get("text"), on, at, on != null && on.isBefore(today) || at != null && meter != null && meter >= at, on != null && !on.isAfter(today.plusDays(ahead)));
        }).sorted(java.util.Comparator.comparing(DateLine::onDate, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))).toList();
    }
    List<Visit> visits(UUID device, boolean over) {
        return db.resultQuery("SELECT j.id, j.number, j.problem, j.state, coalesce(j.returned_at, j.received_at, j.comes_at, j.created_at), j.meter, j.total FROM repairs.job j WHERE j.device_id = ?::uuid AND j.archived_at IS NULL AND j.state <> 'CANCELLED' AND (NOT ? OR j.state = 'RETURNED') ORDER BY 5 DESC LIMIT 50", device, over)
                .fetch(r -> new Visit(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, Integer.class), r.get(6, BigDecimal.class)));
    }
    @GetMapping("/cars/{id}")
    OfCar car(@PathVariable UUID id) {
        var c = records.get(VEHICLE, id);
        var d = db.fetchSingle("SELECT name, plate, meter FROM repairs.device WHERE id = ?::uuid", c.link("deviceId"));
        return new OfCar(c.link("deviceId"), d.get(0, String.class), d.get(1, String.class), d.get(2, Integer.class), desk.distanceUnit(), can(GarageTypes.DESK) ? letters.car(c.link("deviceId")) : null, dates(c, d.get(2, Integer.class)), can(Repairs.JOB + ".view") ? visits(c.link("deviceId"), false) : List.of(), later(c.link("deviceId")), sets(c.link("deviceId")));
    }
    /** Opens the file of a thing of a customer, and starts it when there is none. */
    @PostMapping("/files/{device}") Id file(@PathVariable UUID device) { any(); records.get(Repairs.DEVICE, device); return new Id(cars.of(device)); }
    @PostMapping("/cars/{id}/dates/{line}") void done(@PathVariable UUID id, @PathVariable UUID line, @RequestBody Done d) {
        any();
        var c = get(VEHICLE, id);
        cars.done(c, line, d.on(), d.meter() != null ? d.meter() : db.fetchSingle("SELECT meter FROM repairs.device WHERE id = ?::uuid", c.link("deviceId")).get(0, Integer.class));
    }
    @PostMapping("/cars/{id}/new-page") void newPage(@PathVariable UUID id) { need(GarageTypes.DESK); get(VEHICLE, id); db.execute("UPDATE garage.vehicle SET key = gen_random_uuid() WHERE id = ?::uuid", id); }

    // ---- tyres

    @GetMapping("/tyres/{id}")
    Mounted mounted(@PathVariable UUID id) {
        var t = records.get(TYRES, id);
        var all = sets(t.link("deviceId"));
        return new Mounted(all.stream().filter(s -> s.id().equals(id)).findFirst().orElse(null), all.stream().filter(s -> s.state().equals("ON_CAR") && !s.id().equals(id)).findFirst().orElse(null),
                db.fetch("SELECT id, number FROM repairs.job WHERE device_id = ?::uuid AND state NOT IN ('READY', 'RETURNED', 'CANCELLED') AND archived_at IS NULL ORDER BY number", t.link("deviceId")).map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))));
    }
    @PostMapping("/tyres/{id}/swap") void swap(@PathVariable UUID id, @RequestBody Tyres.Swap s) { need(GarageTypes.FLOOR); tyres.swap(get(TYRES, id), s); }
    @PostMapping("/tyres/invite") Tyres.Asked invite(@RequestBody Season s) { need(GarageTypes.DESK); return tyres.invite(s.season()); }

    // ---- courtesy cars

    @GetMapping("/drives/{id}")
    Agreement agreement(@PathVariable UUID id) {
        var d = records.get(DRIVE, id);
        var c = db.fetchSingle("SELECT name, plate, meter, fuel_now, damage, day_price, free_distance, distance_price, fuel_price FROM garage.courtesy WHERE id = ?::uuid", d.link("courtesyId"));
        return new Agreement(c.get(0, String.class), c.get(1, String.class), c.get(2, Integer.class), c.get(3, Integer.class), c.get(4, String.class), settings.get().carTerms(), c.get(5, BigDecimal.class), c.get(6, Integer.class), c.get(7, BigDecimal.class), c.get(8, BigDecimal.class), desk.distanceUnit(), can(GarageTypes.DESK));
    }
    @GetMapping("/drives/free") List<Free> free(@RequestParam OffsetDateTime from, @RequestParam OffsetDateTime until) {
        any();
        if (!until.isAfter(from)) throw Problem.invalidField("until", "Choose a time after the start.");
        var ids = drives.free(from, until);
        return db.fetch("SELECT id, name, plate, gearbox FROM garage.courtesy WHERE id = ANY(?::uuid[]) ORDER BY name, id", (Object) ids.toArray(UUID[]::new)).map(r -> new Free(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }
    @PostMapping("/drives/{id}/out") void out(@PathVariable UUID id, @RequestBody Drives.Out o) { need(GarageTypes.DESK); drives.out(get(DRIVE, id), o); }
    @PostMapping("/drives/{id}/back") void back(@PathVariable UUID id, @RequestBody Drives.Back b) { need(GarageTypes.DESK); drives.back(get(DRIVE, id), b); }

    // ---- settings

    @GetMapping("/settings") Options settings() { need(GarageTypes.SETTINGS); return new Options(settings.get(), letters.book(), db.fetchOne("SELECT 1 FROM garage.sheet WHERE archived_at IS NULL LIMIT 1") != null); }
    @PutMapping("/settings") void settings(@RequestBody Settings.Values v) { need(GarageTypes.SETTINGS); settings.save(v); }
    @PostMapping("/starter") Count starter() { need(GarageTypes.SETTINGS); return new Count(starter.add()); }
}
