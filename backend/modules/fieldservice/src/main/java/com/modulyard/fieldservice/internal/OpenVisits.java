package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.*;
import static com.modulyard.fieldservice.internal.Visits.blank;
import static com.modulyard.fieldservice.internal.Visits.with;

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
import java.util.function.Consumer;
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

/** Asking for a visit, and the page of each visit. Nobody signs in here. */
@RestController
@RequestMapping("/api/open/fieldservice/{company}")
class OpenVisits {

    record Kind(UUID id, String name, String about, String price, String hour) {}
    record Page(String company, String note, String terms, List<Kind> kinds) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Ask(UUID kindId, String problem, String address, String access, LocalDate wishOn, String wishPart, String name, String email, String phone, boolean agreed, String website) {}
    record Asked(String number, String address) {}
    record Line(String text, String quantity, String amount, boolean free) {}
    record Check(String text, String result, String note) {}
    record Bill(String total, String paid, String left, String now) {}
    record Visit(String company, String number, String kind, String state, String outcome, String site, String address, String equipment, String problem, OffsetDateTime startsAt, int minutes, LocalDate wishOn, String wishPart, String worker, String found, String advice, List<Check> checks, List<Line> lines, String total, String hour, boolean asks, String signedBy,
                 LocalDate warrantyUntil, List<FieldController.Event> events, List<FieldController.Photo> photos, Bill bill, Integer stars, String terms, boolean canChange) {}
    record Yes(String name, boolean agreed) {}
    record No(String name, String why) {}
    record Say(String text) {}
    record Other(LocalDate wishOn, String wishPart, String text) {}
    record Stars(int stars, String text) {}
    record Go(String address) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Throttle throttle;
    private final Visits visits;
    private final FieldController inside;
    private final RunningBills bills;
    private final Visitors visitors;
    private final RecordFiles recordFiles;
    private final FileContents files;

    OpenVisits(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Throttle throttle, Visits visits, FieldController inside, RunningBills bills, Visitors visitors, RecordFiles recordFiles, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.throttle = throttle;
        this.visits = visits;
        this.inside = inside;
        this.bills = bills;
        this.visitors = visitors;
        this.recordFiles = recordFiles;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("visit page", request.getRemoteAddr(), 600);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'fieldservice' = ANY(modules_off)") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private <T> ResponseEntity<T> answer(UUID company, HttpServletRequest request, Supplier<T> work) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, work)); }
    private void act(UUID company, UUID key, HttpServletRequest request, Consumer<Rec> work) { work(company, request, () -> { visits.hold(who(key).id()); work.accept(who(key)); return null; }); }

    // ---- the page of the company

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, HttpServletRequest request) {
        return answer(company, request, () -> {
            var s = settings.get();
            if (!s.pageOpen()) throw Problem.notFound();
            return new Page(companies.get().name(), s.note(), s.terms(), db.fetch("SELECT id, name, about, price, hour_price FROM fieldservice.kind WHERE archived_at IS NULL AND open ORDER BY place, name")
                    .map(r -> new Kind(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), price(r.get(3, BigDecimal.class)), price(r.get(4, BigDecimal.class)))));
        });
    }
    private String price(BigDecimal amount) { return amount == null || amount.signum() == 0 ? null : visits.money(amount); }

    @PostMapping("/ask")
    ResponseEntity<Asked> ask(@PathVariable UUID company, @RequestBody Ask t, HttpServletRequest request) {
        if (t.website() != null && !t.website().isBlank()) return ResponseEntity.ok(new Asked("FSV-0", null));
        throttle.use("visit ask", request.getRemoteAddr(), 10);
        return answer(company, request, () -> {
            if (!settings.get().pageOpen()) throw Problem.notFound();
            Visitors.check(t.name(), t.email());
            if (t.kindId() == null || db.fetchOne("SELECT 1 FROM fieldservice.kind WHERE id = ?::uuid AND open AND archived_at IS NULL", t.kindId()) == null) throw Problem.invalidField("kindId", "Choose what it is about.");
            var problem = blank(Visitors.text(t.problem(), 4000));
            if (problem == null) throw Problem.invalidField("problem", "Tell us what we should do.");
            var address = blank(Visitors.text(t.address(), 500));
            if (address == null) throw Problem.invalidField("address", "Where do we have to go?");
            wish(t.wishOn(), t.wishPart());
            if (!t.agreed()) throw Problem.invalidField("agreed", "Please agree that we keep these details.");
            var contact = visitors.customer(t.name(), t.email(), t.phone(), "asked for a visit online");
            // The same address of the same person is the same place.
            var known = db.fetchOne("SELECT id FROM fieldservice.site WHERE contact_id = ?::uuid AND lower(address) = lower(?) AND archived_at IS NULL LIMIT 1", contact, address);
            var site = known != null ? known.get(0, UUID.class) : records.make(SITE, with("contactId", contact, "name", Visitors.text(t.name(), 200), "address", address, "access", blank(Visitors.text(t.access(), 1000)), "phone", blank(Visitors.text(t.phone(), 40))));
            var id = records.make(VISIT, with("contactId", contact, "siteId", site, "kindId", t.kindId(), "problem", problem, "wishOn", t.wishOn(), "wishPart", t.wishPart(), "online", true));
            visits.event(id, "STEP", "Asked for online", true);
            var visit = records.get(VISIT, id);
            visits.mail(visit, "We got your request", "thank you. We wrote down:\n" + problem + "\n\nWe tell you as soon as we know when we can come.");
            return new Asked(visit.text("number"), visits.page(id));
        });
    }
    private void wish(LocalDate on, String part) {
        if (on != null && (on.isBefore(companies.get().today()) || on.isAfter(companies.get().today().plusYears(1)))) throw Problem.invalidField("wishOn", "Choose a day from today, within a year.");
        if (part != null && !part.matches("ANY|MORNING|AFTERNOON")) throw Problem.invalidField("wishPart", "Choose one.");
    }

    // ---- the page of a visit

    private Rec who(UUID key) {
        var r = db.fetchOne("SELECT v.id FROM fieldservice.page_key p JOIN fieldservice.visit v ON v.id = p.visit_id WHERE p.key = ?::uuid AND v.archived_at IS NULL", key);
        if (r == null) throw Problem.notFound();
        return records.get(VISIT, r.get(0, UUID.class));
    }
    private static boolean asks(Rec v) { return v.get("quotedAt") != null && v.get("answeredAt") == null && Visits.OPEN.contains(v.text("state")); }
    @GetMapping("/visit/{key}")
    ResponseEntity<Visit> visit(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return answer(company, request, () -> {
            var v = who(key);
            boolean done = v.is("state", "DONE");
            var r = db.fetchSingle("SELECT k.name, s.name, s.address, e.name, w.name FROM fieldservice.visit v JOIN fieldservice.kind k ON k.id = v.kind_id JOIN fieldservice.site s ON s.id = v.site_id LEFT JOIN fieldservice.equipment e ON e.id = v.equipment_id LEFT JOIN fieldservice.worker w ON w.id = v.worker_id WHERE v.id = ?::uuid", v.id());
            // A price is shown once we sent it, or once it is agreed. Before that somebody may still be typing.
            boolean priced = done || v.get("quotedAt") != null || v.get("agreed") != null;
            var lines = priced ? v.lines("lines").stream().filter(l -> ((BigDecimal) l.get("price")).signum() != 0 || !"WORK".equals(l.get("kind"))).map(l -> new Line((String) l.get("text"), Parts.plain((BigDecimal) l.get("quantity")), visits.money(((BigDecimal) l.get("quantity")).multiply((BigDecimal) l.get("price"))), Boolean.TRUE.equals(l.get("free")))).toList() : List.<Line>of();
            var paid = bills.paid(VISIT, v.id());
            var left = inside.left(v);
            var now = !priced || asks(v) || v.is("state", "CANCELLED") ? null : bills.payable(VISIT, v, null);
            var hour = done ? null : visits.hour(v);
            return new Visit(companies.get().name(), v.text("number"), r.get(0, String.class), v.text("state"), v.text("outcome"), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), v.text("problem"), (OffsetDateTime) v.get("startsAt"), (Integer) v.get("minutes"), v.date("wishOn"), v.text("wishPart"), r.get(4, String.class),
                    done || asks(v) ? v.text("found") : null, done ? v.text("advice") : null, done ? v.lines("checks").stream().filter(c -> c.get("result") != null && !"NONE".equals(c.get("result"))).map(c -> new Check((String) c.get("text"), (String) c.get("result"), (String) c.get("note"))).toList() : List.of(), lines, priced ? visits.money(v.number("total")) : null, priced ? price(hour) : null, asks(v), v.text("signedBy"),
                    v.date("warrantyUntil"), inside.events(v.id(), true), inside.photos(v.id(), true), priced && v.number("total").signum() > 0 ? new Bill(visits.money(v.number("total")), paid.signum() == 0 ? null : visits.money(paid), left.signum() <= 0 ? null : visits.money(left), now == null || now.signum() <= 0 ? null : visits.money(now)) : null,
                    v.get("stars") instanceof Integer n ? n : null, settings.get().terms(), List.of("ASKED", "PLANNED").contains(v.text("state")));
        });
    }
    @PostMapping("/visit/{key}/yes")
    void yes(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Yes y, HttpServletRequest request) {
        act(company, key, request, v -> {
            if (!asks(v)) throw Problem.conflict("This was answered already. Reload the page.");
            var name = blank(Visitors.text(y.name(), 200));
            if (name == null) throw Problem.invalidField("name", "Write your name.");
            if (!y.agreed()) throw Problem.invalidField("agreed", "Please confirm this.");
            visits.yes(v, name);
        });
    }
    @PostMapping("/visit/{key}/no")
    void no(@PathVariable UUID company, @PathVariable UUID key, @RequestBody No n, HttpServletRequest request) {
        act(company, key, request, v -> {
            if (!asks(v)) throw Problem.conflict("This was answered already. Reload the page.");
            visits.no(v, Visitors.text(n.why(), 2000), blank(n.name()) == null ? "The customer" : Visitors.text(n.name(), 200));
        });
    }
    /** Another day suits better. The desk plans it again. */
    @PostMapping("/visit/{key}/other")
    void other(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Other o, HttpServletRequest request) {
        throttle.use("visit other", request.getRemoteAddr(), 20);
        act(company, key, request, v -> {
            if (!List.of("ASKED", "PLANNED").contains(v.text("state"))) throw Problem.conflict("We are on the way already. Please call us.");
            if (o.wishOn() == null) throw Problem.invalidField("wishOn", "Choose a day.");
            wish(o.wishOn(), o.wishPart());
            visits.set(v, with("wishOn", o.wishOn(), "wishPart", o.wishPart() == null ? "ANY" : o.wishPart()), "the customer asks for another time");
            var text = blank(Visitors.text(o.text(), 2000));
            visits.heard(v, "Please come on " + companies.get().date(o.wishOn()) + ("MORNING".equals(o.wishPart()) ? ", in the morning" : "AFTERNOON".equals(o.wishPart()) ? ", in the afternoon" : "") + "." + (text == null ? "" : "\n" + text));
        });
    }
    @PostMapping("/visit/{key}/cancel")
    void cancel(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Say s, HttpServletRequest request) {
        act(company, key, request, v -> {
            if (!List.of("ASKED", "PLANNED").contains(v.text("state"))) throw Problem.conflict("We are on the way already. Please call us.");
            visits.cancel(v, "by the customer" + (blank(s.text()) == null ? "" : ", " + Visitors.text(s.text(), 500)));
        });
    }
    @PostMapping("/visit/{key}/say")
    void say(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Say s, HttpServletRequest request) {
        throttle.use("visit say", request.getRemoteAddr(), 30);
        act(company, key, request, v -> visits.heard(v, s.text()));
    }
    @PostMapping("/visit/{key}/photos")
    void photo(@PathVariable UUID company, @PathVariable UUID key, @RequestParam MultipartFile file, HttpServletRequest request) {
        throttle.use("visit photo", request.getRemoteAddr(), 30);
        act(company, key, request, v -> {
            if (!Visits.OPEN.contains(v.text("state"))) throw Problem.conflict("This visit is over.");
            if (file.getSize() > 15_000_000) throw Problem.invalidField("file", "Use a photo of at most 15 MB.");
            if (db.fetchSingle("SELECT count(*) FROM fieldservice.photo WHERE visit_id = ?::uuid AND moment = 'CUSTOMER'", v.id()).get(0, Integer.class) >= 10) throw Problem.conflict("You sent ten photos already.");
            var name = String.valueOf(file.getOriginalFilename());
            if (!name.toLowerCase().matches(".*\\.(jpg|jpeg|png|webp|gif)")) throw Problem.invalidField("file", "Choose a photo.");
            try {
                inside.photo(v.id(), recordFiles.add(VISIT, v.id(), name, file.getBytes()), "CUSTOMER", true);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            visits.event(v.id(), "FROM", "Sent a photo", true);
        });
    }
    @GetMapping("/visit/{key}/photo/{photo}")
    ResponseEntity<InputStreamResource> photo(@PathVariable UUID company, @PathVariable UUID key, @PathVariable UUID photo, HttpServletRequest request) {
        var file = work(company, request, () -> {
            var f = db.fetchOne("SELECT f.id, f.content_type FROM fieldservice.photo p JOIN platform.stored_file f ON f.id = p.file_id WHERE p.id = ?::uuid AND p.visit_id = ?::uuid AND p.open", photo, who(key).id());
            if (f == null || !List.of("image/jpeg", "image/png", "image/webp", "image/gif").contains(f.get(1, String.class))) throw Problem.notFound();
            return f;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePrivate()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff").body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }
    @PostMapping("/visit/{key}/stars")
    void stars(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Stars s, HttpServletRequest request) {
        act(company, key, request, v -> {
            if (!v.is("state", "DONE")) throw Problem.conflict("Tell us when we are done.");
            if (s.stars() < 1 || s.stars() > 5) throw Problem.invalidField("stars", "Choose 1 to 5.");
            visits.set(v, with("stars", s.stars(), "starsText", blank(Visitors.text(s.text(), 2000))), "the customer gave " + s.stars() + " stars");
        });
    }
    @PostMapping("/visit/{key}/pay")
    ResponseEntity<Go> pay(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        var ask = work(company, request, () -> { var v = who(key); if (asks(v)) throw Problem.conflict("Please answer the price first."); return bills.ask(VISIT, v, null, visits.page(v.id())); });
        try (var ignored = Actor.enter(Actor.system(company))) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Go(bills.start(ask))); }
    }
}
