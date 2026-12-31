package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
import static com.modulyard.garage.internal.Settings.blank;
import static com.modulyard.garage.internal.Settings.with;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.repairs.RepairDesk;
import com.modulyard.repairs.Repairs;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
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

/** Booking a visit, and the page of each car. Nobody signs in here. */
@RestController
@RequestMapping("/api/open/garage/{company}")
class OpenGarage {

    record Work(UUID id, UUID kind, String name, String about, String price, boolean from, Integer minutes) {}
    record Kind(UUID id, String name) {}
    record Page(String company, String note, String zone, boolean offerCar, List<Kind> kinds, List<Work> work) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Book(UUID kindId, List<UUID> faults, String problem, OffsetDateTime at, String plate, String brand, String model, Integer year, Integer meter, boolean waits, boolean car, String name, String email, String phone, boolean agreed, String website) {}
    record Booked(String number, OffsetDateTime at, String address, boolean car) {}
    record Line(UUID id, String area, String text, String value, String colour, String note, BigDecimal price, String answer, List<UUID> photos) {}
    record Check(UUID id, String number, String state, OffsetDateTime at, String text, String answeredBy, List<Line> lines) {}
    record Now(String number, String state, String problem, OffsetDateTime at, String address) {}
    record Car(String company, String zone, String currency, String car, Integer meter, String distanceUnit, Now now, Check check, List<GarageController.DateLine> dates, List<GarageController.Later> later, List<GarageController.Set> tyres, List<GarageController.Visit> visits, String book) {}
    record Answer(Map<UUID, String> answers, String name, boolean agreed) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Throttle throttle;
    private final Planner planner;
    private final Checks checks;
    private final Cars cars;
    private final Drives drives;
    private final Letters letters;
    private final GarageController inside;
    private final RepairDesk desk;
    private final Visitors visitors;
    private final FileContents files;

    OpenGarage(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Throttle throttle, Planner planner, Checks checks, Cars cars, Drives drives, Letters letters, GarageController inside, RepairDesk desk, Visitors visitors, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.throttle = throttle;
        this.planner = planner;
        this.checks = checks;
        this.cars = cars;
        this.drives = drives;
        this.letters = letters;
        this.inside = inside;
        this.desk = desk;
        this.visitors = visitors;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("garage page", request.getRemoteAddr(), 600);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'garage' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private <T> ResponseEntity<T> answer(UUID company, HttpServletRequest request, Supplier<T> work) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, work)); }
    private Settings.Values open() { var s = settings.get(); if (!s.pageOpen()) throw Problem.notFound(); return s; }
    private List<UUID> chosen(List<UUID> faults, UUID kind) {
        var all = faults == null ? List.<UUID>of() : faults.stream().distinct().limit(10).toList();
        if (!all.isEmpty() && db.fetchSingle("SELECT count(*)::int FROM repairs.fault f JOIN repairs.kind k ON k.id = f.kind_id WHERE f.id = ANY(?::uuid[]) AND f.open AND f.archived_at IS NULL AND k.plate AND k.open AND (?::uuid IS NULL OR k.id = ?::uuid)", all.toArray(UUID[]::new), kind, kind).get(0, Integer.class) != all.size()) throw Problem.invalidField("faults", "Choose from the list.");
        return all;
    }

    // ---- booking a visit

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, HttpServletRequest request) {
        return answer(company, request, () -> {
            var s = open();
            var c = companies.get();
            var kinds = db.fetch("SELECT id, name FROM repairs.kind WHERE plate AND open AND archived_at IS NULL ORDER BY place, name").map(r -> new Kind(r.get(0, UUID.class), r.get(1, String.class)));
            var work = db.resultQuery("SELECT f.id, f.kind_id, f.name, f.about, f.price + coalesce((SELECT sum(p.quantity * coalesce(p.price, 0)) FROM repairs.fault_part p WHERE p.parent_id = f.id), 0), f.price_from, f.minutes FROM repairs.fault f JOIN repairs.kind k ON k.id = f.kind_id AND k.plate AND k.open AND k.archived_at IS NULL WHERE f.open AND f.archived_at IS NULL ORDER BY k.place, f.place, f.name LIMIT 300")
                    .fetch(r -> new Work(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class).signum() == 0 ? null : letters.money(r.get(4, BigDecimal.class)), r.get(5, Boolean.class), r.get(6, Integer.class)));
            return new Page(c.name(), s.note(), c.timeZone().getId(), s.offerCar(), kinds, work);
        });
    }
    @GetMapping("/times")
    ResponseEntity<List<Planner.Day>> times(@PathVariable UUID company, @RequestParam(required = false) LocalDate from, @RequestParam(required = false) List<UUID> faults, HttpServletRequest request) {
        return answer(company, request, () -> { open(); return planner.times(from, planner.minutes(chosen(faults, null))); });
    }
    @PostMapping("/book")
    ResponseEntity<Booked> book(@PathVariable UUID company, @RequestBody Book b, HttpServletRequest request) {
        if (b.website() != null && !b.website().isBlank()) return ResponseEntity.ok(new Booked("JOB-0", b.at(), null, false));
        throttle.use("garage book", request.getRemoteAddr(), 10);
        return answer(company, request, () -> {
            var s = open();
            Visitors.check(b.name(), b.email());
            if (!b.agreed()) throw Problem.invalidField("agreed", "Please agree that we keep these details.");
            if (b.kindId() == null || db.fetchOne("SELECT 1 FROM repairs.kind WHERE id = ?::uuid AND plate AND open AND archived_at IS NULL LIMIT 1", b.kindId()) == null) throw Problem.invalidField("kindId", "Choose what it is.");
            var faults = chosen(b.faults(), b.kindId());
            var words = blank(Visitors.text(b.problem(), 4000));
            if (words == null && faults.isEmpty()) throw Problem.invalidField("problem", "Choose something, or tell us what is wrong.");
            var plate = blank(Visitors.text(b.plate(), 20));
            if (plate == null) throw Problem.invalidField("plate", "Write the number plate.");
            if (b.at() == null) throw Problem.invalidField("at", "Choose a time.");
            int minutes = planner.minutes(faults);
            var bay = planner.bayFor(b.at(), minutes);
            if (bay == null) throw Problem.invalidField("at", "This time is taken now. Please choose another one.");
            var contact = visitors.customer(b.name(), b.email(), b.phone(), "booked a visit online");
            // A car we know under this plate and this person. Somebody else's stays theirs, and we look at it when it comes.
            var mine = db.fetchOne("SELECT id FROM repairs.device WHERE contact_id = ?::uuid AND kind_id = ?::uuid AND regexp_replace(upper(plate), '[^A-Z0-9]', '', 'g') = regexp_replace(upper(?), '[^A-Z0-9]', '', 'g') AND archived_at IS NULL ORDER BY id LIMIT 1", contact, b.kindId(), plate);
            if (mine != null && db.fetchOne("SELECT 1 FROM repairs.job WHERE device_id = ?::uuid AND state NOT IN ('RETURNED', 'CANCELLED') AND archived_at IS NULL LIMIT 1", mine.get(0)) != null) throw Problem.conflict("This car has a visit already. Please call us to change it.");
            var year = b.year() != null && b.year() > 1900 && b.year() <= companies.get().today().getYear() + 1 ? b.year() : null;
            var device = mine != null ? mine.get(0, UUID.class) : records.make(Repairs.DEVICE, with("reminders", true, "contactId", contact, "kindId", b.kindId(), "plate", plate, "brand", blank(Visitors.text(b.brand(), 100)), "model", blank(Visitors.text(b.model(), 100)), "year", year, "meter", b.meter() != null && b.meter() >= 0 && b.meter() < 5_000_000 ? b.meter() : null));
            cars.of(device);
            var names = faults.isEmpty() ? "" : String.join(", ", db.fetch("SELECT name FROM repairs.fault WHERE id = ANY(?::uuid[]) ORDER BY name", (Object) faults.toArray(UUID[]::new)).getValues(0, String.class));
            var wantsCar = s.offerCar() && b.car() && !b.waits();
            var job = desk.book(contact, device, faults, words == null ? names : words, b.at(), true);
            planner.put(new Planner.Put(null, job, bay, b.at(), b.at().plusMinutes(minutes), null, b.waits(), wantsCar ? "Asks for a courtesy car" : null), true);
            boolean car = false;
            if (wantsCar) {
                var until = planner.at(b.at().atZoneSameInstant(companies.get().timeZone()).toLocalDate(), s.closes());
                var free = drives.free(b.at(), until);
                if (!free.isEmpty()) { records.make(DRIVE, with("courtesyId", free.getFirst(), "jobId", job, "contactId", contact, "fromAt", b.at(), "untilAt", until)); car = true; }
            }
            var number = db.fetchSingle("SELECT number FROM repairs.job WHERE id = ?::uuid", job).get(0, String.class);
            letters.booked(device, b.at(), b.waits(), !wantsCar ? null : car ? "One of our cars is ready for you. Please bring your driving licence." : "All our courtesy cars are promised for that day. We call you when one becomes free.", desk.page(job));
            letters.staff(job, "Booked online: " + number + ", " + companies.get().moment(b.at()) + ".", Repairs.JOB, job);
            // The page of a car we knew before is only in the mail, so nobody finds it by typing a plate.
            return new Booked(number, b.at(), mine == null ? letters.car(device) : null, car);
        });
    }

    // ---- the page of a car

    private Rec car(UUID key) { return records.get(VEHICLE, db.fetchOptional("SELECT v.id FROM garage.vehicle v JOIN repairs.device d ON d.id = v.device_id AND d.archived_at IS NULL WHERE v.key = ?::uuid AND v.archived_at IS NULL", key).orElseThrow(Problem::notFound).get(0, UUID.class)); }
    private UUID check(UUID device) { var r = db.fetchOne("SELECT id FROM garage.check_up WHERE device_id = ?::uuid AND state <> 'OPEN' AND archived_at IS NULL ORDER BY number DESC LIMIT 1", device); return r == null ? null : r.get(0, UUID.class); }

    @GetMapping("/car/{key}")
    ResponseEntity<Car> car(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return answer(company, request, () -> {
            var car = car(key);
            var device = car.link("deviceId");
            var c = companies.get();
            var d = db.fetchSingle("SELECT name, meter FROM repairs.device WHERE id = ?::uuid", device);
            var j = db.fetchOne("SELECT j.id, j.number, j.state, j.problem, coalesce((SELECT min(s.starts_at) FROM garage.slot s WHERE s.job_id = j.id), j.comes_at) FROM repairs.job j WHERE j.device_id = ?::uuid AND j.state NOT IN ('RETURNED', 'CANCELLED') AND j.archived_at IS NULL", device);
            var id = check(device);
            Check check = null;
            if (id != null) {
                var k = records.get(CHECK, id);
                check = new Check(id, k.text("number"), k.text("state"), (OffsetDateTime) k.get("sentAt"), k.text("text"), k.text("answeredBy"), inside.lines(k).stream().filter(l -> !"NONE".equals(l.colour()))
                        .map(l -> new Line(l.id(), l.area(), l.text(), l.value() == null ? null : l.value().stripTrailingZeros().toPlainString() + (l.unit() == null ? "" : " " + l.unit()), l.colour(), l.note(), Checks.found(with("colour", l.colour())) ? l.price() : null, l.answer(), l.photos())).toList());
            }
            return new Car(c.name(), c.timeZone().getId(), c.currencyCode(), d.get(0, String.class), d.get(1, Integer.class), desk.distanceUnit(), j == null ? null : new Now(j.get(1, String.class), j.get(2, String.class), j.get(3, String.class), j.get(4, OffsetDateTime.class), desk.page(j.get(0, UUID.class))), check,
                    inside.dates(car, d.get(1, Integer.class)), inside.later(device), inside.sets(device), inside.visits(device, true), settings.get().pageOpen() ? letters.book() : null);
        });
    }
    @PostMapping("/car/{key}/answer")
    void answer(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Answer a, HttpServletRequest request) {
        work(company, request, () -> {
            var id = check(car(key).link("deviceId"));
            if (id == null) throw Problem.notFound();
            var name = blank(Visitors.text(a.name(), 200));
            if (name == null) throw Problem.invalidField("name", "Write your name.");
            if (!a.agreed()) throw Problem.invalidField("agreed", "Please confirm this.");
            checks.answer(records.get(CHECK, id), a.answers() == null ? Map.of() : a.answers(), name);
            return null;
        });
    }
    @GetMapping("/car/{key}/photo/{photo}")
    ResponseEntity<InputStreamResource> photo(@PathVariable UUID company, @PathVariable UUID key, @PathVariable UUID photo, HttpServletRequest request) {
        var file = work(company, request, () -> {
            var f = db.fetchOne("SELECT f.id, f.content_type FROM garage.check_photo p JOIN garage.check_up c ON c.id = p.check_id AND c.state <> 'OPEN' JOIN platform.stored_file f ON f.id = p.file_id WHERE p.id = ?::uuid AND c.device_id = ?::uuid", photo, car(key).link("deviceId"));
            if (f == null || !List.of("image/jpeg", "image/png", "image/webp", "image/gif").contains(f.get(1, String.class))) throw Problem.notFound();
            return f;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePrivate()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff").body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }
}
