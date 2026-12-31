package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.*;
import static com.modulyard.repairs.internal.Bench.blank;
import static com.modulyard.repairs.internal.Bench.with;

import com.modulyard.accounting.RunningBills;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordFiles;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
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

/** What the screens of the repair shop need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/repairs")
@Transactional
class RepairsController {

    record Card(UUID id, String number, String device, String kind, String contact, String state, String priority, OffsetDateTime promisedAt, boolean late, int days, UUID technician, String technicianName, boolean needsYes, int unseen, BigDecimal total, String shelf, String warranty, boolean running, String outcome, OffsetDateTime comesAt) {}
    record Person(UUID id, String name) {}
    record Board(List<Card> cards, List<Person> people, boolean canBench, boolean canDesk) {}
    record Owned(UUID id, String name, UUID kind, String serial, String plate, LocalDate warrantyUntil, UUID job, String jobNumber) {}
    record Found(UUID contact, String name, String phone, String email, List<Owned> devices) {}
    record KindInfo(UUID id, String name, String numberName, boolean plate, String meter, boolean asksCode, List<String> things, List<String> checks, Integer days) {}
    record FaultInfo(UUID id, UUID kind, String name, String model, BigDecimal price, BigDecimal parts, Integer minutes) {}
    record Start(List<KindInfo> kinds, List<FaultInfo> faults, List<Person> people, String terms, String distanceUnit) {}
    record Device(UUID kindId, String brand, String model, String serial, String plate, String colour, Integer year, LocalDate boughtOn) {}
    record Look(String text, String before, String note) {}
    record Intake(UUID contactId, String name, String email, String phone, UUID deviceId, Device device, String problem, List<UUID> faults, List<String> things, String code, Integer meter, BigDecimal most, String shelf, OffsetDateTime promisedAt, String priority, String how, UUID technicianId, String warranty, List<Look> checks, String signature) {}
    record Id(UUID id) {}
    record Event(UUID id, OffsetDateTime at, String kind, String text, String who, boolean open, boolean fresh) {}
    record Photo(UUID id, UUID file, String moment, boolean open, OffsetDateTime at) {}
    record Clock(UUID id, UUID person, String name, OffsetDateTime startedAt) {}
    record Earlier(UUID id, String number, String problem, String state, String outcome, OffsetDateTime at, LocalDate warrantyUntil, BigDecimal total) {}
    record Lent(UUID id, String name, LocalDate dueOn) {}
    record About(String device, String contact, String phone, String email, boolean needsYes, String code, boolean asksCode, String meter, String distanceUnit, List<Event> events, int unseen, List<Photo> photos, List<Clock> clocks, int minutes, int planned, List<Parts.Part> parts, boolean stock, List<Earlier> earlier, Earlier warranty, Lent loan, String page,
                 BigDecimal left, int warrantyDays, boolean payFirst, boolean service, boolean canBench, boolean canDesk, UUID me) {}
    record To(String to) {}
    record Yes(List<UUID> extras, String by) {}
    record No(String why, String by) {}
    record Outcome(String outcome) {}
    record Say(String text, boolean open) {}
    record Problems(String problem) {}
    record Add(List<UUID> faults, boolean optional) {}
    record Test(String text, String after, String note) {}
    record Code(String code) {}
    record NewPhoto(UUID file, String moment, boolean open) {}
    record Show(boolean open) {}
    record Invoice(UUID invoice) {}
    record Whole(boolean complete) {}
    record Looked(String looked, boolean damaged) {}
    record Waiting(UUID id, String number, String device, String contact, String phone, boolean email, String state, int days, int reminders, BigDecimal left, String shelf) {}
    record Count(int count) {}

    private static final String LATE = "j.promised_at < now() AND j.state NOT IN ('READY', 'RETURNED', 'CANCELLED')";
    static final String NEEDS = "j.total > greatest(coalesce(j.agreed, 0), coalesce(j.most, 0))";

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Bench bench;
    private final Parts parts;
    private final Things things;
    private final Settings settings;
    private final RunningBills bills;
    private final RecordFiles files;
    private final Starter starter;

    RepairsController(DSLContext db, Company.Current companies, Records records, Bench bench, Parts parts, Things things, Settings settings, RunningBills bills, RecordFiles files, Starter starter) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.bench = bench;
        this.parts = parts;
        this.things = things;
        this.settings = settings;
        this.bills = bills;
        this.files = files;
        this.starter = starter;
    }

    private static void desk() { Actor.current().require(Bench.DESK); }
    private static void work() { Actor.current().require(Bench.WORKING); }
    private static void either() { if (!Actor.current().can(Bench.DESK)) work(); }
    /** Stops when the person may not see this repair, or it is put away. */
    private Rec job(UUID id) {
        var job = records.get(JOB, id);
        if (job.archived()) throw Problem.conflict("Restore this record before you change it.");
        return job;
    }
    private List<Person> people() { return db.fetch("SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() ORDER BY u.name").map(r -> new Person(r.get(0, UUID.class), r.get(1, String.class))); }

    // ---- the board

    @GetMapping("/board")
    Board board() {
        Actor.current().require(JOB + ".view");
        // Only the repairs this person may see.
        var seen = Actor.current().require(JOB + ".view") == com.modulyard.platform.Scope.ALL ? null : records.find(JOB, new Records.Query(null, List.of(), "-number", false, 0, 500)).rows().stream().map(Rec::id).toArray(UUID[]::new);
        var cards = db.fetch("SELECT j.id, j.number, d.name, k.name, c.name, j.state, j.priority, j.promised_at, coalesce(" + LATE + ", false), (extract(epoch FROM now() - j.moved_at) / 86400)::int, j.technician_id, u.name, " + NEEDS + ", (SELECT count(*) FROM repairs.event e WHERE e.job_id = j.id AND e.kind = 'FROM' AND e.seen_at IS NULL)::int, j.total, j.shelf, j.warranty,"
                + " EXISTS (SELECT 1 FROM repairs.work w WHERE w.job_id = j.id AND w.ended_at IS NULL AND w.archived_at IS NULL), j.outcome, j.comes_at FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN repairs.kind k ON k.id = d.kind_id JOIN contacts.contact c ON c.id = j.contact_id LEFT JOIN platform.app_user u ON u.id = j.technician_id"
                + " WHERE j.state NOT IN ('RETURNED', 'CANCELLED') AND j.archived_at IS NULL AND (?::uuid[] IS NULL OR j.id = ANY(?::uuid[])) ORDER BY CASE j.priority WHEN 'NOW' THEN 0 WHEN 'SOON' THEN 1 ELSE 2 END, j.promised_at NULLS LAST, j.number LIMIT 500", seen, seen)
                .map(r -> new Card(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, OffsetDateTime.class), r.get(8, Boolean.class), r.get(9, Integer.class), r.get(10, UUID.class), r.get(11, String.class), r.get(12, Boolean.class), r.get(13, Integer.class),
                        r.get(14, BigDecimal.class), r.get(15, String.class), r.get(16, String.class), r.get(17, Boolean.class), r.get(18, String.class), r.get(19, OffsetDateTime.class)));
        return new Board(cards, people(), Actor.current().can(Bench.WORKING), Actor.current().can(Bench.DESK));
    }

    // ---- the counter

    @GetMapping("/find")
    List<Found> find(@RequestParam String q) {
        desk();
        var text = q.strip();
        if (text.length() < 2) return List.of();
        var like = "%" + text.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        var ids = db.fetch("SELECT c.id FROM contacts.contact c WHERE c.archived_at IS NULL AND (lower(c.name) LIKE ? OR lower(c.email) LIKE ? OR replace(c.phone, ' ', '') LIKE replace(?, ' ', '') OR EXISTS (SELECT 1 FROM repairs.device d WHERE d.contact_id = c.id AND d.archived_at IS NULL AND (lower(d.serial) LIKE ? OR lower(d.plate) LIKE ? OR lower(d.name) LIKE ?))) ORDER BY EXISTS (SELECT 1 FROM repairs.device d WHERE d.contact_id = c.id) DESC, c.name LIMIT 8",
                like, like, like, like, like, like).getValues(0, UUID.class);
        return ids.stream().map(this::person).toList();
    }
    private Found person(UUID id) {
        var c = db.fetchSingle("SELECT name, phone, email FROM contacts.contact WHERE id = ?::uuid", id);
        return new Found(id, c.get(0, String.class), c.get(1, String.class), c.get(2, String.class), db.fetch("SELECT d.id, d.name, d.kind_id, d.serial, d.plate, (SELECT max(j.warranty_until) FROM repairs.job j WHERE j.device_id = d.id AND j.archived_at IS NULL), o.id, o.number FROM repairs.device d LEFT JOIN repairs.job o ON o.device_id = d.id AND o.state NOT IN ('RETURNED', 'CANCELLED') AND o.archived_at IS NULL WHERE d.contact_id = ?::uuid AND d.archived_at IS NULL ORDER BY d.id DESC LIMIT 30", id)
                .map(r -> new Owned(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, UUID.class), r.get(7, String.class))));
    }
    /** What the form at the counter needs. @see KindInfo#days how long repairs of this kind took lately, in the middle */
    @GetMapping("/start")
    Start start() {
        either();
        var kinds = db.fetch("SELECT k.id, k.name, k.number_name, k.plate, k.meter, k.asks_code, coalesce(k.things, '{}'), ARRAY(SELECT c.text FROM repairs.kind_check c WHERE c.parent_id = k.id AND c.moment IN ('IN', 'BOTH') ORDER BY c.position), (SELECT ceil(percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM j.ready_at - j.received_at) / 86400))::int FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id WHERE d.kind_id = k.id AND j.outcome = 'FIXED' AND j.ready_at > now() - interval '90 days') FROM repairs.kind k WHERE k.archived_at IS NULL ORDER BY k.place, k.name")
                .map(r -> new KindInfo(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, String.class), r.get(5, Boolean.class), List.of(r.get(6, String[].class)), List.of(r.get(7, String[].class)), r.get(8, Integer.class)));
        return new Start(kinds, faults(false), people(), settings.get().terms(), settings.get().distanceUnit());
    }
    List<FaultInfo> faults(boolean open) {
        return db.fetch("SELECT f.id, f.kind_id, f.name, f.model, f.price, (SELECT coalesce(sum(p.quantity * coalesce(p.price, 0)), 0) FROM repairs.fault_part p WHERE p.parent_id = f.id), f.minutes FROM repairs.fault f JOIN repairs.kind k ON k.id = f.kind_id WHERE f.archived_at IS NULL AND k.archived_at IS NULL AND (NOT ? OR f.open AND k.open) ORDER BY k.place, f.place, f.name", open)
                .map(r -> new FaultInfo(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, Integer.class)));
    }

    @PostMapping("/jobs")
    Id take(@RequestBody Intake t) {
        desk();
        if (blank(t.problem()) == null) throw Problem.invalidField("problem", "Write down what is wrong.");
        var contact = t.contactId() != null ? t.contactId() : things.newContact(t.name(), t.email(), t.phone());
        var device = t.deviceId();
        if (device == null) {
            var d = t.device();
            if (d == null || d.kindId() == null) throw Problem.invalidField("kindId", "Choose what it is.");
            device = records.make(DEVICE, with("reminders", true, "contactId", contact, "kindId", d.kindId(), "brand", blank(d.brand()), "model", blank(d.model()), "serial", blank(d.serial()), "plate", blank(d.plate()), "colour", blank(d.colour()), "year", d.year(), "boughtOn", d.boughtOn()));
        }
        var free = t.warranty() != null && !t.warranty().equals("NONE");
        var checks = new ArrayList<>(db.fetch("SELECT c.text FROM repairs.kind_check c JOIN repairs.device d ON d.kind_id = c.parent_id WHERE d.id = ?::uuid ORDER BY c.position", device).map(r -> with("text", r.get(0))));
        if (t.checks() != null) for (var c : t.checks()) for (var line : checks) if (line.get("text").equals(c.text())) { line.put("before", blank(c.before())); line.put("note", blank(c.note())); }
        var id = records.make(JOB, with("contactId", contact, "deviceId", device, "problem", blank(t.problem()), "things", t.things() == null ? List.of() : t.things(), "meter", t.meter(), "most", t.most(), "shelf", blank(t.shelf()), "promisedAt", t.promisedAt(), "priority", t.priority() == null ? "NORMAL" : t.priority(),
                "how", t.how() == null ? "COUNTER" : t.how(), "technicianId", t.technicianId(), "warranty", t.warranty() == null ? "NONE" : t.warranty(), "lines", t.faults() == null ? List.of() : bench.lines(t.faults(), false, free), "checks", checks));
        code(id, t.code());
        if (blank(t.signature()) != null) sign(id, t.signature(), "SIGNED_IN");
        bench.event(id, "STEP", "It is in our shop", true);
        var job = records.get(JOB, id);
        if (settings.get().tellSteps()) bench.mail(job, "We have your repair", "thank you. We wrote down:\n" + job.text("problem") + (job.get("promisedAt") == null ? "" : "\n\nWe want to be ready on " + companies.get().moment((OffsetDateTime) job.get("promisedAt")) + "."));
        return new Id(id);
    }
    /** The code to open it stays out of the history, and is erased when the thing is given back. */
    private void code(UUID job, String code) {
        var text = blank(code);
        if (text != null && text.length() > 100) throw Problem.invalidField("code", "Use at most 100 characters.");
        db.execute("UPDATE repairs.job SET code = ? WHERE id = ?::uuid", text, job);
    }
    private void sign(UUID job, String picture, String moment) {
        byte[] content;
        try {
            content = Base64.getDecoder().decode(picture);
        } catch (IllegalArgumentException e) {
            throw Problem.invalidField("signature", "Sign again, please.");
        }
        if (content.length > 1_000_000) throw Problem.invalidField("signature", "Sign again, please.");
        photo(job, files.add(JOB, job, "signature-" + (moment.equals("SIGNED_IN") ? "in" : "out") + ".png", content), moment, false);
    }
    void photo(UUID job, UUID file, String moment, boolean open) { db.execute("INSERT INTO repairs.photo (company_id, job_id, file_id, moment, open) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), job, file, moment, open); }

    // ---- one repair

    List<Event> events(UUID job, boolean open) {
        return db.fetch("SELECT e.id, e.at, e.kind, e.text, u.name, e.open, e.kind = 'FROM' AND e.seen_at IS NULL FROM repairs.event e LEFT JOIN platform.app_user u ON u.id = e.user_id WHERE e.job_id = ?::uuid AND (NOT ? OR e.open) ORDER BY e.at DESC, e.id DESC LIMIT 200", job, open)
                .map(r -> new Event(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, String.class), r.get(3, String.class), open ? null : r.get(4, String.class), r.get(5, Boolean.class), r.get(6, Boolean.class)));
    }
    List<Photo> photos(UUID job, boolean open) { return db.fetch("SELECT id, file_id, moment, open, at FROM repairs.photo WHERE job_id = ?::uuid AND (NOT ? OR open) ORDER BY at, id", job, open).map(r -> new Photo(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, OffsetDateTime.class))); }
    BigDecimal left(Rec job) { return job.number("total").max(bills.charged(JOB, job.id())).subtract(bills.paid(JOB, job.id())); }

    @GetMapping("/jobs/{id}")
    About about(@PathVariable UUID id) {
        var job = records.get(JOB, id);
        var me = Actor.current();
        var d = db.fetchSingle("SELECT d.name, c.name, c.phone, c.email, k.asks_code, k.meter, (k.service_months IS NOT NULL OR k.service_meter IS NOT NULL), j.code FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN repairs.kind k ON k.id = d.kind_id JOIN contacts.contact c ON c.id = j.contact_id WHERE j.id = ?::uuid", id);
        var earlier = db.fetch("SELECT id, number, problem, state, outcome, coalesce(returned_at, received_at), warranty_until, total FROM repairs.job WHERE device_id = ?::uuid AND id <> ?::uuid AND archived_at IS NULL ORDER BY number DESC LIMIT 10", job.link("deviceId"), id)
                .map(r -> new Earlier(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, OffsetDateTime.class), r.get(6, LocalDate.class), r.get(7, BigDecimal.class)));
        var today = companies.get().today();
        var clocks = db.fetch("SELECT w.id, w.person_id, u.name, w.started_at FROM repairs.work w JOIN platform.app_user u ON u.id = w.person_id WHERE w.job_id = ?::uuid AND w.ended_at IS NULL AND w.archived_at IS NULL ORDER BY w.started_at", id).map(r -> new Clock(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, OffsetDateTime.class)));
        var minutes = db.fetchSingle("SELECT coalesce(sum(minutes), 0)::int, (SELECT coalesce(sum(f.minutes * l.quantity), 0)::int FROM repairs.job_line l JOIN repairs.fault f ON f.id = l.fault_id WHERE l.parent_id = ?::uuid AND l.kind = 'WORK' AND " + Parts.COUNTS + ") FROM repairs.work WHERE job_id = ?::uuid AND archived_at IS NULL", id, id);
        var loan = db.fetchOne("SELECT n.id, l.name, n.due_on FROM repairs.loan n JOIN repairs.loaner l ON l.id = n.loaner_id WHERE n.job_id = ?::uuid AND n.state = 'OUT' AND n.archived_at IS NULL LIMIT 1", id);
        var events = events(id, false);
        boolean may = me.can(Bench.WORKING) || me.can(Bench.DESK);
        return new About(d.get(0, String.class), d.get(1, String.class), d.get(2, String.class), d.get(3, String.class), Bench.needsYes(job), may ? d.get(7, String.class) : null, d.get(4, Boolean.class), d.get(5, String.class), settings.get().distanceUnit(), events, (int) events.stream().filter(Event::fresh).count(), photos(id, false), clocks, minutes.get(0, Integer.class), minutes.get(1, Integer.class),
                parts.of(job), parts.stock() != null, earlier, earlier.stream().filter(e -> e.warrantyUntil() != null && !e.warrantyUntil().isBefore(today)).findFirst().orElse(null), loan == null ? null : new Lent(loan.get(0, UUID.class), loan.get(1, String.class), loan.get(2, LocalDate.class)), may ? bench.page(id) : null, left(job), bench.warranty(job), settings.get().payFirst(), d.get(6, Boolean.class),
                me.can(Bench.WORKING), me.can(Bench.DESK), me.userId());
    }
    @PostMapping("/jobs/{id}/move") void move(@PathVariable UUID id, @RequestBody To to) { either(); bench.move(job(id), to.to()); }
    @PostMapping("/jobs/{id}/yes") void yes(@PathVariable UUID id, @RequestBody Yes y) { desk(); bench.yes(job(id), y.extras() == null ? List.of() : y.extras(), blank(y.by()) == null ? "The customer" : blank(y.by())); }
    @PostMapping("/jobs/{id}/no") void no(@PathVariable UUID id, @RequestBody No n) { desk(); bench.no(job(id), n.why(), blank(n.by()) == null ? "The customer" : blank(n.by())); }
    @PostMapping("/jobs/{id}/ready") void ready(@PathVariable UUID id, @RequestBody Outcome o) { either(); bench.ready(job(id), o.outcome() == null ? "" : o.outcome()); }
    @PostMapping("/jobs/{id}/return")
    Invoice giveBack(@PathVariable UUID id, @RequestBody Bench.Back b) {
        desk();
        if (b.invoice()) Actor.current().require(RepairTypes.MONEY);
        var job = job(id);
        if (blank(b.signature()) != null) sign(id, b.signature(), "SIGNED_OUT");
        return new Invoice(bench.giveBack(job, b));
    }
    @PostMapping("/jobs/{id}/keep") void keep(@PathVariable UUID id) { desk(); bench.keep(job(id)); }
    @PostMapping("/jobs/{id}/again") Id again(@PathVariable UUID id, @RequestBody Problems p) { desk(); return new Id(bench.again(job(id), p.problem())); }
    @PostMapping("/jobs/{id}/faults") void addFaults(@PathVariable UUID id, @RequestBody Add a) { either(); bench.addFaults(job(id), a.faults() == null ? List.of() : a.faults(), a.optional()); }
    @PostMapping("/jobs/{id}/parts") Whole takeParts(@PathVariable UUID id) {
        work();
        var job = job(id);
        if (Bench.OVER.contains(job.text("state")) || job.is("state", "BOOKED") || job.is("state", "READY")) throw Problem.conflict("This repair is not open.");
        if (Bench.needsYes(job)) throw Problem.conflict("The customer has not agreed to this price yet. Send the price, or write down that they said yes.");
        return new Whole(parts.sync(job, false));
    }
    @PostMapping("/jobs/{id}/start") void startClock(@PathVariable UUID id) { work(); bench.start(job(id)); }
    @PostMapping("/clock/stop") void stopClock() {
        work();
        var mine = db.fetchOne("SELECT id FROM repairs.work WHERE person_id = ?::uuid AND ended_at IS NULL AND archived_at IS NULL", Actor.current().userId());
        if (mine != null) bench.stop(mine.get(0, UUID.class));
    }
    @PostMapping("/jobs/{id}/say") void say(@PathVariable UUID id, @RequestBody Say s) { either(); bench.say(job(id), s.text(), s.open()); }
    @PostMapping("/jobs/{id}/seen") void seen(@PathVariable UUID id) { either(); bench.seen(job(id).id()); }
    @PutMapping("/jobs/{id}/code") void newCode(@PathVariable UUID id, @RequestBody Code c) { either(); if (Bench.OVER.contains(job(id).text("state"))) throw Problem.conflict("This repair is over."); code(id, c.code()); }
    /** Writes down the tests, also when the rest of the repair cannot be typed into any more. */
    @PostMapping("/jobs/{id}/tests")
    void tests(@PathVariable UUID id, @RequestBody List<Test> tests) {
        work();
        var job = job(id);
        if (Bench.OVER.contains(job.text("state"))) throw Problem.conflict("This repair is over.");
        var lines = new ArrayList<java.util.Map<String, Object>>();
        for (var l : job.lines("checks")) {
            var line = new java.util.HashMap<>(l);
            for (var t : tests) if (l.get("text").equals(t.text())) { line.put("after", blank(t.after())); line.put("note", blank(t.note())); }
            lines.add(line);
        }
        bench.set(job, with("checks", lines), "tested");
    }
    @PostMapping("/jobs/{id}/photos")
    void addPhoto(@PathVariable UUID id, @RequestBody NewPhoto p) {
        either();
        job(id);
        if (p.moment() == null || !p.moment().matches("BEFORE|WORK|AFTER")) throw Problem.invalidField("moment", "Choose when.");
        if (db.fetchOne("SELECT 1 FROM platform.stored_file WHERE id = ?::uuid AND record_type = ? AND record_id = ?::uuid AND content_type LIKE 'image/%' LIMIT 1", p.file(), JOB, id) == null) throw Problem.notFound();
        photo(id, p.file(), p.moment(), p.open());
    }
    @PutMapping("/jobs/{id}/photos/{photo}")
    void showPhoto(@PathVariable UUID id, @PathVariable UUID photo, @RequestBody Show s) {
        either();
        job(id);
        if (db.execute("UPDATE repairs.photo SET open = ? WHERE id = ?::uuid AND job_id = ?::uuid AND moment NOT LIKE 'SIGNED%'", s.open(), photo, id) == 0) throw Problem.notFound();
    }
    @PostMapping("/jobs/{id}/new-page") Address newPage(@PathVariable UUID id) { desk(); job(id); db.execute("UPDATE repairs.page_key SET key = gen_random_uuid() WHERE job_id = ?::uuid", id); return new Address(bench.page(id)); }
    record Address(String address) {}

    // ---- lists of their own

    @GetMapping("/parts") List<Parts.Short> missing() { either(); return parts.missing(); }
    @GetMapping("/waiting")
    List<Waiting> waiting() {
        desk();
        return db.fetch("SELECT j.id, j.number, d.name, c.name, c.phone, c.email IS NOT NULL, j.state, (extract(epoch FROM now() - coalesce(j.ready_at, j.quoted_at, j.moved_at)) / 86400)::int, j.reminders, j.shelf FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN contacts.contact c ON c.id = j.contact_id WHERE j.state IN ('READY', 'QUOTED') AND j.archived_at IS NULL ORDER BY coalesce(j.ready_at, j.quoted_at, j.moved_at)")
                .map(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Boolean.class), r.get(6, String.class), r.get(7, Integer.class), r.get(8, Integer.class), left(records.get(JOB, r.get(0, UUID.class))), r.get(9, String.class)));
    }
    @PostMapping("/jobs/{id}/remind") void remind(@PathVariable UUID id) { desk(); bench.remind(job(id)); }
    @PostMapping("/loans/{id}/back") void back(@PathVariable UUID id, @RequestBody Looked l) { desk(); things.back(records.get(LOAN, id), l.looked(), l.damaged()); }

    // ---- settings

    record Warehouse(UUID id, String name) {}
    record Options(Settings.Values values, List<Warehouse> warehouses, List<Warehouse> taxes) {}
    @GetMapping("/settings")
    Options settings() {
        Actor.current().require(RepairTypes.SETTINGS);
        var places = parts.stock() == null ? List.<Warehouse>of() : db.fetch("SELECT id, name FROM inventory.warehouse WHERE archived_at IS NULL ORDER BY name").map(r -> new Warehouse(r.get(0, UUID.class), r.get(1, String.class)));
        return new Options(settings.get(), places, db.fetch("SELECT id, name FROM catalogue.tax_group WHERE archived_at IS NULL ORDER BY name").map(r -> new Warehouse(r.get(0, UUID.class), r.get(1, String.class))));
    }
    @PutMapping("/settings") void settings(@RequestBody Settings.Values v) { Actor.current().require(RepairTypes.SETTINGS); settings.save(v); }
    @PostMapping("/starter") Count starter() { Actor.current().require(RepairTypes.SETTINGS); return new Count(starter.add()); }
}
