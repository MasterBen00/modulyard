package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.JOB;
import static com.modulyard.delivery.Delivery.ROUTE;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The office: the board, what happened to a job, cash and settings. */
@RestController
@RequestMapping("/api/delivery")
class DeliveryController {

    record Waiting(UUID id, String number, String kind, String state, String recipient, String address, UUID area, String areaName, String window, LocalDate date, int parcels, BigDecimal weight, BigDecimal cashDue, Double lat, Double lng, boolean near, String failedBecause, String advice, String holder, boolean late) {}
    record DriverView(UUID id, String name, String vehicle, String hours) {}
    record Place(String name, Double lat, Double lng) {}
    record Here(UUID route, Double lat, Double lng, Instant at) {}
    record AreaUse(UUID id, String name, int jobs, Integer capacity) {}
    record Board(LocalDate today, LocalDate date, Place depot, int speed, List<Waiting> waiting, List<Views.RouteView> routes, List<DriverView> drivers, List<Here> here, List<AreaUse> areas, Room.Day room) {}
    record Assign(UUID driver, LocalDate date, List<UUID> jobs, boolean handed) {}
    record Made(UUID id) {}
    record Off(boolean back) {}
    record Order(List<UUID> stops) {}
    record ProofView(UUID id, String kind, boolean picture) {}
    record AttemptView(String result, String reason, String note, String receivedBy, Instant at, String driver, Double lat, Double lng, List<ProofView> proofs) {}
    record ParcelView(String code, String place, String driver) {}
    /** @param track and code only for people who may change the job */
    record JobView(String state, List<Timeline.Event> events, Timeline.Delay delay, List<AttemptView> attempts, List<ParcelView> parcels, List<String> warnings, String charge, Instant eta, String track, String code, boolean canEdit, boolean canPlan, boolean canCorrect, String sourceType, UUID sourceId, List<Cash.Entry> cash) {}
    record Correct(BigDecimal amount, String why) {}
    record PurseView(Cash.Purse purse, List<Cash.Entry> entries) {}
    record HandOver(UUID driver, BigDecimal amount, String note, UUID key) {}
    record SettingsView(Settings.Values values, boolean smsReady) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final Planning planning;
    private final DriverWork work;
    private final Areas areas;
    private final Room room;
    private final JobRules rules;
    private final Timeline timeline;
    private final Messages messages;
    private final Cash cash;
    private final Sources sources;
    private final Settings settings;
    private final Access access;
    private final FileContents files;
    private final Connections connections;
    private final Company.Current companies;

    DeliveryController(DSLContext db, TransactionTemplate transaction, Records records, Planning planning, DriverWork work, Areas areas, Room room, JobRules rules, Timeline timeline, Messages messages, Cash cash, Sources sources, Settings settings, Access access, FileContents files, Connections connections, Company.Current companies) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.planning = planning;
        this.work = work;
        this.areas = areas;
        this.room = room;
        this.rules = rules;
        this.timeline = timeline;
        this.messages = messages;
        this.cash = cash;
        this.sources = sources;
        this.settings = settings;
        this.access = access;
        this.files = files;
        this.connections = connections;
        this.companies = companies;
    }

    /** One permission for the whole step. What the step changes along the way needs no other. */
    private <T> T allowed(String permission, Supplier<T> step) {
        Actor.current().require(permission);
        return Actor.withModuleRights(() -> transaction.execute(t -> step.get()));
    }

    private void doing(String permission, Runnable step) { allowed(permission, () -> { step.run(); return null; }); }

    // ---- the board

    @GetMapping("/board")
    Board board(@RequestParam(required = false) LocalDate date) {
        return allowed(DeliveryTypes.PLAN, () -> {
            var today = companies.get().today();
            var day = date == null ? today : date;
            var s = settings.get();
            var zone = companies.get().timeZone();
            var waiting = db.resultQuery("""
                    SELECT j.id, j.number, j.kind, j.state, j.recipient, j.address, j.area_id, a.name, j.window_from, j.window_to, j.date, j.parcels, j.weight, j.cash_due, coalesce(j.lat, a.lat), coalesce(j.lng, a.lng), j.lat IS NULL, j.failed_because,
                           (SELECT r.advice FROM delivery.attempt t JOIN delivery.reason r ON r.id = t.reason_id WHERE t.job_id = j.id ORDER BY t.at DESC LIMIT 1), (SELECT d.name FROM delivery.parcel p JOIN delivery.driver d ON d.id = p.driver_id WHERE p.job_id = j.id LIMIT 1), j.tries
                      FROM delivery.job j LEFT JOIN delivery.area a ON a.id = j.area_id WHERE j.archived_at IS NULL AND j.state IN ('NEW', 'FAILED') AND j.date <= ?::date ORDER BY j.date, a.name NULLS LAST, j.window_from NULLS LAST, j.id LIMIT 500""", day).fetch(r -> {
                var point = Geo.Point.of(r.get(14, BigDecimal.class), r.get(15, BigDecimal.class));
                var advice = r.get(18, String.class);
                if (r.get(3, String.class).equals("FAILED") && r.get(20, Integer.class) >= s.mostTries()) advice = "RETURN";
                return new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, UUID.class), r.get(7, String.class), Clock.window(r.get(8, String.class), r.get(9, String.class)), r.get(10, LocalDate.class),
                        r.get(11, Integer.class), r.get(12, BigDecimal.class), r.get(13, BigDecimal.class), Views.lat(point), Views.lng(point), r.get(16, Boolean.class), r.get(17, String.class), advice, r.get(19, String.class), Instant.now().isAfter(Clock.due(r.get(10, LocalDate.class), r.get(9, String.class), zone)));
            });
            var routes = planning.routes(day).stream().map(r -> planning.plan(r, planning.stops(r.id()), s, zone)).map(Views::route).toList();
            var drivers = db.resultQuery("SELECT d.id, d.name, v.name FROM delivery.driver d LEFT JOIN delivery.vehicle v ON v.id = d.vehicle_id WHERE d.archived_at IS NULL ORDER BY d.name, d.id").fetch(r -> {
                var h = planning.hours(r.get(0, UUID.class), day);
                return new DriverView(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), h.off() != null ? h.off() : h.ends() == null ? null : h.starts() + " to " + h.ends());
            });
            var here = db.resultQuery("SELECT DISTINCT ON (l.route_id) l.route_id, l.lat, l.lng, l.at FROM delivery.location l JOIN delivery.route r ON r.id = l.route_id WHERE r.state = 'RUNNING' ORDER BY l.route_id, l.at DESC").fetch(r -> new Here(r.get(0, UUID.class), r.get(1, Double.class), r.get(2, Double.class), Clock.instant(r.get(3, OffsetDateTime.class))));
            var use = db.resultQuery("SELECT a.id, a.name, count(j.id)::integer, a.daily_capacity FROM delivery.area a JOIN delivery.job j ON j.area_id = a.id AND j.date = ?::date AND j.state <> 'CANCELLED' AND j.archived_at IS NULL WHERE a.archived_at IS NULL GROUP BY a.id ORDER BY a.name, a.id", day)
                    .fetch(r -> new AreaUse(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class)));
            var fits = day.isBefore(today) ? List.<Room.Day>of() : room.days(day, 1);
            return new Board(today, day, new Place(s.depotName(), Views.lat(s.depot()), Views.lng(s.depot())), s.speed(), waiting, routes, drivers, here, use, fits.isEmpty() ? null : fits.getFirst());
        });
    }

    @PostMapping("/assign")
    Made assign(@RequestBody Assign a) {
        return new Made(allowed(DeliveryTypes.PLAN, () -> {
            if (a.date() != null && a.date().isBefore(companies.get().today())) throw Problem.invalidField("date", "This day has already passed.");
            return planning.assign(a.driver(), a.date(), a.jobs(), a.handed());
        }));
    }

    @GetMapping("/jobs/{id}/drivers")
    List<Planning.Suggestion> drivers(@PathVariable UUID id, @RequestParam LocalDate date) { return allowed(DeliveryTypes.PLAN, () -> planning.suggest(id, date)); }

    @PostMapping("/jobs/{id}/off")
    void off(@PathVariable UUID id, @RequestBody Off off) { doing(DeliveryTypes.PLAN, () -> planning.takeOff(id, off.back())); }

    @PostMapping("/routes/{id}/order")
    void order(@PathVariable UUID id, @RequestBody Order order) { doing(DeliveryTypes.PLAN, () -> planning.reorder(id, order.stops())); }

    @PostMapping("/routes/{id}/shortest")
    void shortest(@PathVariable UUID id) { doing(DeliveryTypes.PLAN, () -> planning.shortest(id)); }

    @GetMapping("/routes/{id}")
    Views.RouteView route(@PathVariable UUID id) {
        return transaction.execute(t -> {
            records.get(ROUTE, id);
            return Views.route(planning.plan(planning.route(id)));
        });
    }

    /** The office does something for a driver, for example after a phone call or when the phone is broken. */
    @PostMapping("/routes/{id}/act")
    DriverWork.Answer act(@PathVariable UUID id, @RequestBody DriverWork.Act act) {
        var driver = allowed(DeliveryTypes.PLAN, () -> new DriverWork.Driver(planning.route(id).driver(), planning.route(id).driverName(), true));
        return work.act(driver, new DriverWork.Act(act.key(), act.kind(), act.at(), id, act.stopId(), act.reasonId(), act.note(), act.receivedBy(), act.cash(), act.code(), act.barcodes(), act.photos(), act.signature(), null, null, act.wrong()));
    }

    // ---- one job

    @GetMapping("/jobs/{id}")
    JobView job(@PathVariable UUID id) {
        return transaction.execute(t -> {
            var job = records.get(JOB, id);
            boolean plan = Actor.current().can(DeliveryTypes.PLAN), edit = mayEdit(id);
            return Actor.withModuleRights(() -> {
                var proofs = new LinkedHashMap<UUID, List<ProofView>>();
                for (var r : db.fetch("SELECT attempt_id, id, kind FROM delivery.proof WHERE job_id = ?::uuid ORDER BY kind, id", id)) proofs.computeIfAbsent(r.get(0, UUID.class), x -> new java.util.ArrayList<>()).add(new ProofView(r.get(1, UUID.class), r.get(2, String.class), List.of("PHOTO", "SIGNATURE").contains(r.get(2, String.class))));
                var attempts = db.resultQuery("SELECT a.id, a.result, r.name, a.note, a.received_by, a.at, d.name, a.lat, a.lng FROM delivery.attempt a JOIN delivery.driver d ON d.id = a.driver_id LEFT JOIN delivery.reason r ON r.id = a.reason_id WHERE a.job_id = ?::uuid ORDER BY a.at DESC, a.id DESC", id)
                        .fetch(r -> new AttemptView(r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), Clock.instant(r.get(5, OffsetDateTime.class)), r.get(6, String.class), r.get(7, Double.class), r.get(8, Double.class), proofs.getOrDefault(r.get(0, UUID.class), List.of())));
                var parcels = db.resultQuery("SELECT p.code, p.place, coalesce(d.name, CASE WHEN p.place = 'MOVING' THEN t.name ELSE h.name END) || coalesce(', bag ' || b.number, '') FROM delivery.parcel p LEFT JOIN delivery.driver d ON d.id = p.driver_id LEFT JOIN delivery.hub h ON h.id = p.hub_id LEFT JOIN delivery.bag b ON b.id = p.bag_id LEFT JOIN delivery.hub t ON t.id = b.to_id WHERE p.job_id = ?::uuid ORDER BY p.position", id).fetch(r -> new ParcelView(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class)));
                var more = db.fetchSingle("SELECT track_code, source_type, source_id FROM delivery.job WHERE id = ?::uuid", id);
                boolean open = List.of("NEW", "PLANNED", "OUT", "FAILED").contains(job.text("state"));
                Instant eta = !open || job.get("routeId") == null || job.is("state", "FAILED") ? null : planning.plan(planning.route(job.link("routeId"))).steps().stream().filter(s -> s.stop().job().equals(id)).map(Planning.Step::eta).findFirst().orElse(null);
                var entries = db.resultQuery("SELECT e.id, e.amount, e.why, e.at FROM delivery.cash_entry e WHERE e.job_id = ?::uuid ORDER BY e.at, e.id", id).fetch(r -> new Cash.Entry(r.get(0, UUID.class), "COLLECTED", r.get(1, BigDecimal.class), id, job.text("number"), null, null, r.get(2, String.class), Clock.instant(r.get(3, OffsetDateTime.class))));
                return new JobView(job.text("state"), timeline.events(id), timeline.delay(job), attempts, parcels, open ? doubts(job) : List.of(),
                        open ? areas.charge(job.link("areaId"), job.number("weight"), job.number("goodsValue")).why() : null, eta, edit ? messages.link(more.get(0, String.class)) : null, edit && open && job.is("proof", "CODE") ? rules.doorCode(id) : null,
                        edit, plan, job.is("state", "DONE") && job.get("courierId") == null && Actor.current().can(DeliveryTypes.CASH), more.get(1, String.class), more.get(2, UUID.class), entries);
            });
        });
    }

    /** What does not fit on the day of this job. */
    private List<String> doubts(com.modulyard.platform.records.Rec job) {
        var found = new java.util.ArrayList<>(areas.warnings(job.link("areaId"), job.date("date"), job.text("windowFrom"), job.text("windowTo")));
        var full = List.of("NEW", "PLANNED").contains(job.text("state")) ? room.warning(job.link("areaId"), job.date("date"), job.number("weight")) : null;
        if (full != null) found.add(full);
        return found;
    }

    private boolean mayEdit(UUID job) {
        if (!Actor.current().can(JOB + ".edit")) return false;
        var limit = access.limit(JOB + ".edit");
        var values = new java.util.ArrayList<Object>(List.of(job));
        values.addAll(limit.values());
        return db.fetchOne("SELECT 1 FROM delivery.job t WHERE t.id = ?::uuid" + limit.sql() + " LIMIT 1", values.toArray()) != null;
    }

    @PostMapping("/jobs/{id}/tell")
    void tell(@PathVariable UUID id) {
        transaction.executeWithoutResult(t -> {
            access.edit(JOB, records.lock(JOB, id));
            messages.send(id);
        });
    }

    @PostMapping("/jobs/{id}/cash")
    void correct(@PathVariable UUID id, @RequestBody Correct c) { doing(DeliveryTypes.CASH, () -> cash.correct(id, c.amount(), c.why())); }

    /** A photo or signature, only for people who may see the job. */
    @GetMapping("/proofs/{id}")
    ResponseEntity<InputStreamResource> proof(@PathVariable UUID id) {
        var row = transaction.execute(t -> {
            var r = db.fetchOne("SELECT job_id, content_type, size FROM delivery.proof WHERE id = ?::uuid AND content_type IS NOT NULL", id);
            if (r == null) throw Problem.notFound();
            records.get(JOB, r.get(0, UUID.class));
            return r;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(row.get(1, String.class))).contentLength(row.get(2, Integer.class)).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff").header("Content-Disposition", "inline")
                .body(new InputStreamResource(files.open(Actor.current().requireCompany(), id)));
    }

    // ---- jobs for papers of other modules

    @GetMapping("/sources/{type}/{id}")
    List<Sources.Known> source(@PathVariable String type, @PathVariable UUID id) {
        return transaction.execute(t -> sources.jobs(type, id));
    }

    @PostMapping("/sources/{type}/{id}")
    Made make(@PathVariable String type, @PathVariable UUID id, @RequestBody Sources.Ask ask) { return new Made(transaction.execute(t -> sources.make(type, id, ask))); }

    // ---- cash

    @GetMapping("/cash")
    List<Cash.Purse> purses() { return allowed(DeliveryTypes.CASH, cash::all); }

    @GetMapping("/cash/{driver}")
    PurseView purse(@PathVariable UUID driver) { return allowed(DeliveryTypes.CASH, () -> new PurseView(cash.of(driver), cash.entries(driver, 200))); }

    @PostMapping("/handovers")
    Made handOver(@RequestBody HandOver h) { return new Made(allowed(DeliveryTypes.CASH, () -> cash.handOver(h.driver(), h.amount(), h.note(), h.key()))); }

    // ---- settings

    @GetMapping("/settings")
    SettingsView settings() { return allowed(DeliveryTypes.SETTINGS, () -> new SettingsView(settings.get(), connections.ready(Connector.Kind.SMS))); }

    @PutMapping("/settings")
    void save(@RequestBody Settings.Values v) {
        doing(DeliveryTypes.SETTINGS, () -> {
            var problems = new LinkedHashMap<String, String>();
            if (v.depotName() == null || v.depotName().isBlank()) problems.put("depotName", "Enter a name.");
            else if (v.depotName().length() > 200) problems.put("depotName", "Use at most 200 characters.");
            if (v.depotAddress() != null && v.depotAddress().length() > 1000) problems.put("depotAddress", "Use at most 1,000 characters.");
            if (v.note() != null && v.note().length() > 2000) problems.put("note", "Use at most 2,000 characters.");
            range(problems, "depotLat", v.depotLat(), 90);
            range(problems, "depotLng", v.depotLng(), 180);
            if ((v.depotLat() == null) != (v.depotLng() == null)) problems.putIfAbsent(v.depotLat() == null ? "depotLat" : "depotLng", "Enter both numbers of the place, or neither.");
            if (v.checkPoints().size() > 30 || v.checkPoints().stream().anyMatch(p -> p.length() > 120)) problems.put("checkPoints", "Use at most 30 points of at most 120 characters.");
            if (!Clock.isTime(v.startTime())) problems.put("startTime", "Enter a time such as 09:00.");
            var slow = v.slowTimes();
            if (slow.size() > 10) problems.put("slowTimes", "Use at most 10.");
            else for (var x : slow) {
                if (!Clock.isTime(x.from()) || !Clock.isTime(x.to()) || x.from().compareTo(x.to()) >= 0) problems.put("slowTimes", "Enter two times such as 07:30 and 10:00, the earlier one first.");
                else if (x.percent() < 10 || x.percent() > 100) problems.put("slowTimes", "Enter between 10 and 100 percent.");
                else if (slow.stream().anyMatch(o -> o != x && Clock.isTime(o.from()) && Clock.isTime(o.to()) && o.from().compareTo(x.to()) < 0 && x.from().compareTo(o.to()) < 0)) problems.put("slowTimes", "Two of these times are at the same time.");
            }
            between(problems, "speed", v.speed(), 3, 130);
            between(problems, "stopMinutes", v.stopMinutes(), 0, 240);
            between(problems, "mostTries", v.mostTries(), 1, 20);
            between(problems, "locationDays", v.locationDays(), 1, 90);
            between(problems, "trackDays", v.trackDays(), 1, 365);
            if (v.proof() == null || !List.of("NONE", "ANY", "PHOTO", "SIGNATURE", "CODE", "BARCODE").contains(v.proof())) problems.put("proof", "Choose one from the list.");
            if (!problems.isEmpty()) throw Problem.invalidFields(problems);
            settings.save(v);
        });
    }

    private static void between(java.util.Map<String, String> problems, String field, int value, int least, int most) { if (value < least || value > most) problems.put(field, "Enter between " + least + " and " + most + "."); }

    private static void range(java.util.Map<String, String> problems, String field, BigDecimal value, int most) { if (value != null && value.abs().compareTo(BigDecimal.valueOf(most)) > 0) problems.put(field, "Enter between -" + most + " and " + most + "."); }
}
