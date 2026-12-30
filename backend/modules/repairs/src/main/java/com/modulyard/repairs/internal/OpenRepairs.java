package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.*;
import static com.modulyard.repairs.internal.Bench.blank;
import static com.modulyard.repairs.internal.Bench.with;

import com.modulyard.accounting.RunningBills;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordFiles;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The price list, asking for a repair, and the page of each repair. Nobody signs in here. */
@RestController
@RequestMapping("/api/open/repairs/{company}")
class OpenRepairs {

    record Kind(UUID id, String name, String numberName, boolean plate) {}
    record Price(UUID id, UUID kind, String name, String model, String about, String price, boolean from, Integer minutes) {}
    record Page(String company, String note, String terms, boolean track, List<Kind> kinds, List<Price> prices) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Ask(UUID kindId, String brand, String model, String serial, List<UUID> faults, String problem, String name, String email, String phone, OffsetDateTime comesAt, boolean agreed, String website) {}
    record Asked(String number, String address) {}
    record Track(String number, String contact) {}
    record Line(UUID id, String kind, String text, String amount, String quantity, boolean free, boolean optional, String answer) {}
    record Look(String text, String before, String after) {}
    record Bill(String total, String paid, String left, String now) {}
    record Job(String company, String number, String device, String kind, String serial, String state, String outcome, String problem, String found, String advice, List<String> things, List<Look> checks, List<Line> lines, String total, boolean asks, LocalDate quoteUntil, OffsetDateTime promisedAt, OffsetDateTime comesAt, LocalDate warrantyUntil, String warranty,
               List<RepairsController.Event> events, List<RepairsController.Photo> photos, Bill bill, String loan, LocalDate loanDue, Integer stars, String terms) {}
    record Yes(List<UUID> extras, String name, boolean agreed) {}
    record No(String name, String why) {}
    record Say(String text) {}
    record Stars(int stars, String text) {}
    record Go(String address) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Throttle throttle;
    private final Bench bench;
    private final RepairsController shop;
    private final RunningBills bills;
    private final Visitors visitors;
    private final RecordFiles recordFiles;
    private final FileContents files;

    OpenRepairs(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Throttle throttle, Bench bench, RepairsController shop, RunningBills bills, Visitors visitors, RecordFiles recordFiles, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.throttle = throttle;
        this.bench = bench;
        this.shop = shop;
        this.bills = bills;
        this.visitors = visitors;
        this.recordFiles = recordFiles;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("repair page", request.getRemoteAddr(), 600);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'repairs' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private <T> ResponseEntity<T> inside(UUID company, HttpServletRequest request, Supplier<T> work) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, work)); }
    private void act(UUID company, UUID key, HttpServletRequest request, java.util.function.Consumer<Rec> work) { work(company, request, () -> { work.accept(who(key)); return null; }); }

    // ---- the page of the shop

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, HttpServletRequest request) {
        return inside(company, request, () -> {
            var s = settings.get();
            if (!s.pageOpen() && !s.trackOpen()) throw Problem.notFound();
            if (!s.pageOpen()) return new Page(companies.get().name(), null, null, true, List.of(), List.of());
            var kinds = db.fetch("SELECT id, name, number_name, plate FROM repairs.kind WHERE archived_at IS NULL AND open ORDER BY place, name").map(r -> new Kind(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class)));
            var more = new java.util.HashMap<UUID, org.jooq.Record>();
            db.fetch("SELECT id, about, price_from FROM repairs.fault WHERE archived_at IS NULL").forEach(r -> more.put(r.get(0, UUID.class), r));
            var prices = shop.faults(true).stream().map(f -> new Price(f.id(), f.kind(), f.name(), f.model(), more.get(f.id()).get(1, String.class), f.price().add(f.parts()).signum() == 0 ? null : bench.money(f.price().add(f.parts())), more.get(f.id()).get(2, Boolean.class), f.minutes())).toList();
            return new Page(companies.get().name(), s.note(), s.terms(), s.trackOpen(), kinds, prices);
        });
    }
    @PostMapping("/ask")
    ResponseEntity<Asked> ask(@PathVariable UUID company, @RequestBody Ask t, HttpServletRequest request) {
        if (t.website() != null && !t.website().isBlank()) return ResponseEntity.ok(new Asked("JOB-0", null));
        throttle.use("repair ask", request.getRemoteAddr(), 10);
        return inside(company, request, () -> {
            if (!settings.get().pageOpen()) throw Problem.notFound();
            Visitors.check(t.name(), t.email());
            if (t.kindId() == null || db.fetchOne("SELECT 1 FROM repairs.kind WHERE id = ?::uuid AND open AND archived_at IS NULL LIMIT 1", t.kindId()) == null) throw Problem.invalidField("kindId", "Choose what it is.");
            var faults = t.faults() == null ? List.<UUID>of() : t.faults().stream().distinct().limit(10).toList();
            var known = faults.isEmpty() ? List.<org.jooq.Record>of() : db.fetch("SELECT name FROM repairs.fault WHERE id = ANY(?::uuid[]) AND open AND archived_at IS NULL AND kind_id = ?::uuid ORDER BY name", faults.toArray(UUID[]::new), t.kindId());
            if (known.size() != faults.size()) throw Problem.invalidField("faults", "Choose from the list.");
            var words = blank(Visitors.text(t.problem(), 4000));
            if (words == null && faults.isEmpty()) throw Problem.invalidField("problem", "Tell us what is wrong.");
            if (!t.agreed()) throw Problem.invalidField("agreed", "Please agree that we keep these details.");
            if (t.comesAt() != null && t.comesAt().isBefore(OffsetDateTime.now())) throw Problem.invalidField("comesAt", "Choose a time that has not passed.");
            var contact = visitors.customer(t.name(), t.email(), t.phone(), "asked for a repair online");
            var serial = blank(Visitors.text(t.serial(), 100));
            // The same number of the same person is the same thing. Somebody else's stays theirs, and the shop looks at it.
            var mine = serial == null ? null : db.fetchOne("SELECT id, contact_id FROM repairs.device WHERE lower(serial) = lower(?) AND kind_id = ?::uuid AND archived_at IS NULL LIMIT 1", serial, t.kindId());
            var brand = blank(Visitors.text(t.brand(), 100));
            var model = blank(Visitors.text(t.model(), 100));
            var device = mine != null && mine.get(1).equals(contact) ? mine.get(0, UUID.class) : records.make(DEVICE, with("reminders", true, "contactId", contact, "kindId", t.kindId(), "brand", brand, "model", model, "serial", mine == null ? serial : null, "note", mine == null ? null : "The number " + serial + " belongs to another customer. Please check it."));
            var problem = words != null ? words : String.join(", ", known.stream().map(r -> r.get(0, String.class)).toList());
            var id = records.make(JOB, with("contactId", contact, "deviceId", device, "state", "BOOKED", "problem", problem, "comesAt", t.comesAt(), "online", true, "lines", bench.lines(faults, false, false)));
            bench.event(id, "STEP", "Asked for online", true);
            var job = records.get(JOB, id);
            bench.mail(job, "We got your request", "thank you. We wrote down:\n" + problem + "\n\nPlease bring it to our shop with the number " + job.text("number") + ".");
            return new Asked(job.text("number"), bench.page(id));
        });
    }
    /** With the number and the email address or phone. The answer is the same whether the number or the person is wrong. */
    @PostMapping("/find")
    ResponseEntity<Go> find(@PathVariable UUID company, @RequestBody Track t, HttpServletRequest request) {
        throttle.use("repair find", request.getRemoteAddr(), 20);
        return inside(company, request, () -> {
            if (!settings.get().trackOpen()) throw Problem.notFound();
            var contact = Visitors.text(t.contact(), 200);
            var digits = contact.replaceAll("\\D", "");
            var r = db.fetchOne("SELECT j.id FROM repairs.job j JOIN contacts.contact c ON c.id = j.contact_id WHERE upper(j.number) = upper(?) AND j.archived_at IS NULL AND (lower(c.email) = lower(?) OR (length(?) >= 7 AND right(regexp_replace(c.phone, '\\D', '', 'g'), 7) = right(?, 7)))", Visitors.text(t.number(), 40), contact, digits, digits);
            if (r == null) throw Problem.invalidField("number", "We found nothing with this number and this email address or phone.");
            return new Go(bench.page(r.get(0, UUID.class)));
        });
    }

    // ---- the page of a repair

    private Rec who(UUID key) {
        var r = db.fetchOne("SELECT j.id FROM repairs.page_key p JOIN repairs.job j ON j.id = p.job_id WHERE p.key = ?::uuid AND j.archived_at IS NULL", key);
        if (r == null) throw Problem.notFound();
        return records.get(JOB, r.get(0, UUID.class));
    }
    @GetMapping("/job/{key}")
    ResponseEntity<Job> job(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return inside(company, request, () -> {
            var j = who(key);
            var d = db.fetchSingle("SELECT d.name, k.name, d.serial FROM repairs.device d JOIN repairs.kind k ON k.id = d.kind_id WHERE d.id = ?::uuid", j.link("deviceId"));
            // A price is shown once we sent it, or once it is agreed. Before that somebody may still be typing.
            boolean priced = List.of("QUOTED", "READY", "RETURNED", "BOOKED").contains(j.text("state")) || j.get("agreed") != null;
            var lines = priced ? j.lines("lines").stream().map(l -> new Line((UUID) l.get("id"), (String) l.get("kind"), (String) l.get("text"), bench.money(((BigDecimal) l.get("quantity")).multiply((BigDecimal) l.get("price"))), Parts.plain((BigDecimal) l.get("quantity")), Boolean.TRUE.equals(l.get("free")), Boolean.TRUE.equals(l.get("optional")), (String) l.get("answer"))).toList() : List.<Line>of();
            var paid = bills.paid(JOB, j.id());
            var left = shop.left(j);
            // Paid ahead once the price is agreed, never while it is still open.
            var now = j.is("state", "QUOTED") || j.is("state", "BOOKED") || !priced ? null : bills.payable(JOB, j, null);
            var loan = db.fetchOne("SELECT l.name, n.due_on FROM repairs.loan n JOIN repairs.loaner l ON l.id = n.loaner_id WHERE n.job_id = ?::uuid AND n.state = 'OUT' AND n.archived_at IS NULL LIMIT 1", j.id());
            var things = Bench.tags(j.get("things"));
            return new Job(companies.get().name(), j.text("number"), d.get(0, String.class), d.get(1, String.class), d.get(2, String.class), j.text("state"), j.text("outcome"), j.text("problem"), j.text("found"), j.text("advice"), things,
                    j.lines("checks").stream().filter(c -> c.get("before") != null || c.get("after") != null).map(c -> new Look((String) c.get("text"), (String) c.get("before"), (String) c.get("after"))).toList(), lines, priced ? bench.money(j.number("total")) : null, j.is("state", "QUOTED"), j.date("quoteUntil"), (OffsetDateTime) j.get("promisedAt"), (OffsetDateTime) j.get("comesAt"), j.date("warrantyUntil"), j.text("warranty"),
                    shop.events(j.id(), true), shop.photos(j.id(), true), priced ? new Bill(bench.money(j.number("total")), paid.signum() == 0 ? null : bench.money(paid), left.signum() <= 0 ? null : bench.money(left), now == null ? null : bench.money(now)) : null, loan == null ? null : loan.get(0, String.class), loan == null ? null : loan.get(1, LocalDate.class), (Integer) j.get("stars"), settings.get().terms());
        });
    }
    @PostMapping("/job/{key}/yes")
    void yes(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Yes y, HttpServletRequest request) {
        act(company, key, request, j -> {
            asked(j);
            var name = blank(Visitors.text(y.name(), 200));
            if (name == null) throw Problem.invalidField("name", "Write your name.");
            if (!y.agreed()) throw Problem.invalidField("agreed", "Please confirm this.");
            bench.yes(j, y.extras() == null ? List.of() : y.extras(), name);
        });
    }
    @PostMapping("/job/{key}/no")
    void no(@PathVariable UUID company, @PathVariable UUID key, @RequestBody No n, HttpServletRequest request) { act(company, key, request, j -> { asked(j); bench.no(j, Visitors.text(n.why(), 2000), blank(n.name()) == null ? "The customer" : Visitors.text(n.name(), 200)); }); }
    private void asked(Rec j) {
        if (!j.is("state", "QUOTED")) throw Problem.conflict("This was answered already. Reload the page.");
        if (j.date("quoteUntil") != null && j.date("quoteUntil").isBefore(companies.get().today())) throw Problem.conflict("This price is too old. Please ask us for a new one.");
    }
    @PostMapping("/job/{key}/say")
    void say(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Say s, HttpServletRequest request) {
        throttle.use("repair say", request.getRemoteAddr(), 30);
        act(company, key, request, j -> bench.heard(j, s.text()));
    }
    @PostMapping("/job/{key}/photos")
    void photo(@PathVariable UUID company, @PathVariable UUID key, @RequestParam MultipartFile file, HttpServletRequest request) {
        throttle.use("repair photo", request.getRemoteAddr(), 30);
        act(company, key, request, j -> {
            if (Bench.OVER.contains(j.text("state"))) throw Problem.conflict("This repair is over.");
            if (file.getSize() > 15_000_000) throw Problem.invalidField("file", "Use a photo of at most 15 MB.");
            if (db.fetchSingle("SELECT count(*) FROM repairs.photo WHERE job_id = ?::uuid AND moment = 'CUSTOMER'", j.id()).get(0, Integer.class) >= 10) throw Problem.conflict("You sent ten photos already.");
            var name = String.valueOf(file.getOriginalFilename());
            if (!name.toLowerCase().matches(".*\\.(jpg|jpeg|png|webp|gif)")) throw Problem.invalidField("file", "Choose a photo.");
            try {
                shop.photo(j.id(), recordFiles.add(JOB, j.id(), name, file.getBytes()), "CUSTOMER", true);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            bench.event(j.id(), "FROM", "Sent a photo", true);
        });
    }
    @GetMapping("/job/{key}/photo/{photo}")
    ResponseEntity<InputStreamResource> photo(@PathVariable UUID company, @PathVariable UUID key, @PathVariable UUID photo, HttpServletRequest request) {
        var file = work(company, request, () -> {
            var f = db.fetchOne("SELECT f.id, f.content_type FROM repairs.photo p JOIN platform.stored_file f ON f.id = p.file_id WHERE p.id = ?::uuid AND p.job_id = ?::uuid AND p.open", photo, who(key).id());
            if (f == null || !List.of("image/jpeg", "image/png", "image/webp", "image/gif").contains(f.get(1, String.class))) throw Problem.notFound();
            return f;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePrivate()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff").body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }
    @PostMapping("/job/{key}/stars")
    void stars(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Stars s, HttpServletRequest request) {
        act(company, key, request, j -> {
            if (!j.is("state", "RETURNED")) throw Problem.conflict("Tell us when you have it back.");
            if (s.stars() < 1 || s.stars() > 5) throw Problem.invalidField("stars", "Choose 1 to 5.");
            bench.set(j, with("stars", s.stars(), "starsText", blank(Visitors.text(s.text(), 2000))), "the customer gave " + s.stars() + " stars");
        });
    }
    @PostMapping("/job/{key}/pay")
    ResponseEntity<Go> pay(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        var ask = work(company, request, () -> { var j = who(key); if (j.is("state", "QUOTED") || j.is("state", "BOOKED")) throw Problem.conflict("Please answer the price first."); return bills.ask(JOB, j, null, bench.page(j.id())); });
        try (var ignored = Actor.enter(Actor.system(company))) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Go(bills.start(ask))); }
    }
}
