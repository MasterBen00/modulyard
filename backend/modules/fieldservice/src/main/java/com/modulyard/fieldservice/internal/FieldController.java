package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.*;
import static com.modulyard.fieldservice.internal.Visits.blank;
import static com.modulyard.fieldservice.internal.Visits.with;

import com.modulyard.accounting.RunningBills;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordFiles;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** What the screens of field service need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/fieldservice")
@Transactional
class FieldController {

    record Card(UUID id, String number, String kind, String site, String address, String area, String contact, String phone, String state, String priority, UUID worker, OffsetDateTime startsAt, int minutes, LocalDate dueOn, LocalDate wishOn, String wishPart, boolean late, int unseen, BigDecimal lat, BigDecimal lng, String problem, String access) {}
    record Worker(UUID id, String name, String starts, String ends, List<LocalDate> works, List<String> skills, String area, List<Planner.Span> away) {}
    record Board(LocalDate from, int days, List<Worker> workers, List<Card> planned, List<Card> waiting, boolean canPlan) {}
    record Day(LocalDate day, String worker, List<Card> visits) {}
    record Plan(UUID workerId, OffsetDateTime startsAt, Integer minutes) {}
    record Way(Integer minutes) {}
    record Why(String text) {}
    record By(String by, String why, String signature) {}
    record Say(String text, boolean open) {}
    record Id(UUID id) {}
    record Check(String result, String note) {}
    record Show(boolean open) {}
    record Used(UUID itemId, String text, BigDecimal quantity, BigDecimal price, List<String> lots) {}
    record Event(UUID id, OffsetDateTime at, String kind, String text, String who, boolean open, boolean fresh) {}
    record Photo(UUID id, UUID file, String moment, boolean open, OffsetDateTime at) {}
    record Earlier(UUID id, String number, String kind, String state, OffsetDateTime at, String found, String worker) {}
    record About(String kind, String about, String site, String address, String access, String person, String phone, BigDecimal lat, BigDecimal lng, String contact, String email, String equipment, String equipmentSpot, String equipmentSerial, LocalDate equipmentWarranty, String worker, boolean mine, boolean needsYes, BigDecimal hourPrice, int clock, boolean mustSign,
                 List<Event> events, int unseen, List<Photo> photos, List<Parts.Part> parts, boolean stock, List<Earlier> earlier, String page, BigDecimal left, boolean canWork, boolean canPlan) {}
    record Named(UUID id, String name) {}
    record Options(Settings.Values values, List<Named> warehouses) {}
    record Count(int count) {}
    record Address(String address) {}

    private static final String CARD = "SELECT v.id, v.number, k.name, s.name, s.address, s.area, c.name, coalesce(s.phone, c.phone), v.state, v.priority, v.worker_id, v.starts_at, v.minutes, v.due_on, v.wish_on, v.wish_part, coalesce(v.state = 'PLANNED' AND v.starts_at < now() - interval '15 minutes' OR v.state = 'ASKED' AND v.due_on < ?::date, false),"
            + " (SELECT count(*) FROM fieldservice.event e WHERE e.visit_id = v.id AND e.kind = 'FROM' AND e.seen_at IS NULL)::int, s.lat, s.lng, v.problem, s.access FROM fieldservice.visit v JOIN fieldservice.kind k ON k.id = v.kind_id JOIN fieldservice.site s ON s.id = v.site_id JOIN contacts.contact c ON c.id = v.contact_id WHERE v.archived_at IS NULL AND (?::uuid[] IS NULL OR v.id = ANY(?::uuid[])) AND ";

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Visits visits;
    private final Planner planner;
    private final Parts parts;
    private final Settings settings;
    private final RunningBills bills;
    private final RecordFiles files;
    private final Starter starter;

    FieldController(DSLContext db, Company.Current companies, Records records, Visits visits, Planner planner, Parts parts, Settings settings, RunningBills bills, RecordFiles files, Starter starter) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.visits = visits;
        this.planner = planner;
        this.parts = parts;
        this.settings = settings;
        this.bills = bills;
        this.files = files;
        this.starter = starter;
    }

    private static void desk() { Actor.current().require(Visits.DESK); }
    private static void either() { if (!Actor.current().can(Visits.DESK)) Actor.current().require(Visits.WORKING); }
    /** Stops when the person may not see this visit, or it is put away. */
    private Rec visit(UUID id) {
        visits.hold(id);
        var visit = records.get(VISIT, id);
        if (visit.archived()) throw Problem.conflict("Restore this record before you change it.");
        return visit;
    }
    /** For what is written down at the customer: whoever goes there, or the desk, while the visit is open. */
    private Rec open(UUID id) {
        either();
        var visit = visit(id);
        if (!Visits.OPEN.contains(visit.text("state"))) throw Problem.conflict("This visit is over.");
        if (!Actor.current().can(Visits.DESK) && !mine(visit)) throw Problem.notAllowed("Somebody else goes there.");
        return visit;
    }
    private boolean mine(Rec visit) { return visit.link("workerId") != null && db.fetchOne("SELECT 1 FROM fieldservice.worker WHERE id = ?::uuid AND person_id = ?::uuid LIMIT 1", visit.link("workerId"), Actor.current().userId()) != null; }

    private List<Card> cards(String where, Object... values) {
        var scope = Actor.current().require(VISIT + ".view");
        // Only the visits this person may see.
        var seen = scope == Scope.ALL ? null : records.find(VISIT, new Records.Query(null, List.of(), "-number", false, 0, 500)).rows().stream().map(Rec::id).toArray(UUID[]::new);
        var all = new ArrayList<Object>();
        all.add(companies.get().today());
        all.add(seen);
        all.add(seen);
        all.addAll(List.of(values));
        return db.fetch(CARD + where, all.toArray()).map(r -> new Card(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), r.get(9, String.class), r.get(10, UUID.class), r.get(11, OffsetDateTime.class), r.get(12, Integer.class),
                r.get(13, LocalDate.class), r.get(14, LocalDate.class), r.get(15, String.class), r.get(16, Boolean.class), r.get(17, Integer.class), r.get(18, BigDecimal.class), r.get(19, BigDecimal.class), r.get(20, String.class), r.get(21, String.class)));
    }

    // ---- the plan

    @GetMapping("/board")
    Board board(@RequestParam(required = false) LocalDate from, @RequestParam(defaultValue = "1") int days) {
        var first = from == null ? companies.get().today() : from;
        if (days < 1 || days > 14) throw Problem.invalidField("days", "Use 1 to 14.");
        OffsetDateTime a = planner.at(first, LocalTime.MIN), b = planner.at(first.plusDays(days), LocalTime.MIN);
        var planned = cards("v.state <> 'CANCELLED' AND v.worker_id IS NOT NULL AND v.starts_at >= ?::timestamptz AND v.starts_at < ?::timestamptz ORDER BY v.starts_at LIMIT 1000", a, b);
        var waiting = cards("v.state = 'ASKED' ORDER BY CASE v.priority WHEN 'NOW' THEN 0 WHEN 'SOON' THEN 1 ELSE 2 END, coalesce(v.due_on, v.wish_on) NULLS LAST, v.number LIMIT 200");
        var people = planner.workers();
        var away = planner.away(people.stream().map(Planner.Worker::person).toList(), a, b);
        var workers = people.stream().map(w -> new Worker(w.id(), w.name(), w.starts().toString(), w.ends().toString(), first.datesUntil(first.plusDays(days)).filter(d -> w.works(d.getDayOfWeek())).toList(), w.skills(), w.area(),
                away.stream().filter(s -> s.person().equals(w.person())).map(s -> new Planner.Span(s.from(), s.to())).toList())).toList();
        return new Board(first, days, workers, planned, waiting, Actor.current().can(Visits.DESK));
    }
    @GetMapping("/visits/{id}/times")
    List<Planner.Free> times(@PathVariable UUID id, @RequestParam(required = false) LocalDate from, @RequestParam(defaultValue = "ANY") String part) {
        desk();
        var visit = visit(id);
        var today = companies.get().today();
        var first = from != null ? from : visit.date("wishOn") != null ? visit.date("wishOn") : today;
        return planner.free(id, visit.link("siteId"), visit.link("kindId"), (Integer) visit.get("minutes"), first.isBefore(today) ? today : first, 14, part);
    }
    @PostMapping("/visits/{id}/plan") void plan(@PathVariable UUID id, @RequestBody Plan p) { desk(); visits.plan(visit(id), p.workerId(), p.startsAt(), p.minutes()); }
    @PostMapping("/visits/{id}/cancel") void cancel(@PathVariable UUID id, @RequestBody Why w) { desk(); visits.cancel(visit(id), w.text()); }

    /** The visits of one person on one day, in the order they are planned. */
    @GetMapping("/day")
    Day day(@RequestParam(required = false) LocalDate day, @RequestParam(required = false) UUID worker) {
        either();
        var on = day == null ? companies.get().today() : day;
        if (worker != null) desk();
        var who = worker != null ? db.fetchOne("SELECT id, name FROM fieldservice.worker WHERE id = ?::uuid", worker) : db.fetchOne("SELECT id, name FROM fieldservice.worker WHERE person_id = ?::uuid AND archived_at IS NULL", Actor.current().userId());
        if (who == null) return new Day(on, null, List.of());
        // Work that was begun stays in sight, whatever the day.
        return new Day(on, who.get(1, String.class), cards("v.worker_id = ?::uuid AND v.state <> 'CANCELLED' AND (v.starts_at >= ?::timestamptz AND v.starts_at < ?::timestamptz OR v.state IN ('ON_WAY', 'WORKING')) ORDER BY v.starts_at", who.get(0), planner.at(on, LocalTime.MIN), planner.at(on.plusDays(1), LocalTime.MIN)));
    }

    // ---- one visit

    List<Event> events(UUID visit, boolean open) {
        return db.fetch("SELECT e.id, e.at, e.kind, e.text, u.name, e.open, e.kind = 'FROM' AND e.seen_at IS NULL FROM fieldservice.event e LEFT JOIN platform.app_user u ON u.id = e.user_id WHERE e.visit_id = ?::uuid AND (NOT ? OR e.open) ORDER BY e.at DESC, e.id DESC LIMIT 200", visit, open)
                .map(r -> new Event(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, String.class), r.get(3, String.class), open ? null : r.get(4, String.class), r.get(5, Boolean.class), r.get(6, Boolean.class)));
    }
    List<Photo> photos(UUID visit, boolean open) { return db.fetch("SELECT id, file_id, moment, open, at FROM fieldservice.photo WHERE visit_id = ?::uuid AND (NOT ? OR open) ORDER BY at, id", visit, open).map(r -> new Photo(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, OffsetDateTime.class))); }
    BigDecimal left(Rec visit) { return visit.number("total").max(bills.charged(VISIT, visit.id())).subtract(bills.paid(VISIT, visit.id())); }

    @GetMapping("/visits/{id}")
    About about(@PathVariable UUID id) {
        var v = records.get(VISIT, id);
        var me = Actor.current();
        var r = db.fetchSingle("SELECT k.name, k.about, s.name, s.address, s.access, s.person, coalesce(s.phone, c.phone), s.lat, s.lng, c.name, c.email, e.name, e.spot, e.serial, e.warranty_until, w.name FROM fieldservice.visit v JOIN fieldservice.kind k ON k.id = v.kind_id JOIN fieldservice.site s ON s.id = v.site_id JOIN contacts.contact c ON c.id = v.contact_id"
                + " LEFT JOIN fieldservice.equipment e ON e.id = v.equipment_id LEFT JOIN fieldservice.worker w ON w.id = v.worker_id WHERE v.id = ?::uuid", id);
        var earlier = db.fetch("SELECT v.id, v.number, k.name, v.state, coalesce(v.done_at, v.starts_at), v.found, w.name FROM fieldservice.visit v JOIN fieldservice.kind k ON k.id = v.kind_id LEFT JOIN fieldservice.worker w ON w.id = v.worker_id WHERE v.site_id = ?::uuid AND v.id <> ?::uuid AND v.archived_at IS NULL ORDER BY coalesce(v.done_at, v.starts_at) DESC NULLS FIRST LIMIT 10", v.link("siteId"), id)
                .map(x -> new Earlier(x.get(0, UUID.class), x.get(1, String.class), x.get(2, String.class), x.get(3, String.class), x.get(4, OffsetDateTime.class), x.get(5, String.class), x.get(6, String.class)));
        var events = events(id, false);
        boolean mine = mine(v), plans = me.can(Visits.DESK), works = me.can(Visits.WORKING);
        return new About(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), plans || mine ? r.get(4, String.class) : null, r.get(5, String.class), r.get(6, String.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, String.class), r.get(10, String.class), r.get(11, String.class), r.get(12, String.class), r.get(13, String.class), r.get(14, LocalDate.class), r.get(15, String.class), mine, Visits.needsYes(v), visits.hour(v), Visits.clock(v), settings.get().signature(),
                events, (int) events.stream().filter(Event::fresh).count(), photos(id, false), parts.of(v), parts.stock() != null, earlier, plans || works ? visits.page(id) : null, left(v), works && (mine || plans), plans);
    }
    private Rec doing(UUID id) { Actor.current().require(Visits.WORKING); return visit(id); }
    @PostMapping("/visits/{id}/way") void way(@PathVariable UUID id, @RequestBody Way w) { visits.way(doing(id), w.minutes()); }
    @PostMapping("/visits/{id}/arrive") void arrive(@PathVariable UUID id) { visits.arrive(doing(id)); }
    @PostMapping("/visits/{id}/pause") void pause(@PathVariable UUID id, @RequestBody Way w) { visits.pause(doing(id), w.minutes() == null ? 0 : w.minutes()); }
    @PostMapping("/visits/{id}/finish")
    Id finish(@PathVariable UUID id, @RequestBody Visits.End e) {
        var visit = doing(id);
        if (blank(e.signature()) != null) sign(id, e.signature());
        return new Id(visits.finish(visit, e));
    }
    /** The customer says yes on the phone of whoever is there, or by telephone. */
    @PostMapping("/visits/{id}/yes")
    void yes(@PathVariable UUID id, @RequestBody By b) {
        var visit = open(id);
        if (blank(b.by()) == null) throw Problem.invalidField("by", "Write who said yes.");
        if (blank(b.signature()) != null) sign(id, b.signature());
        visits.yes(visit, blank(b.by()));
    }
    @PostMapping("/visits/{id}/no") void no(@PathVariable UUID id, @RequestBody By b) { visits.no(open(id), b.why(), blank(b.by()) == null ? "The customer" : blank(b.by())); }
    @PostMapping("/visits/{id}/again") Id again(@PathVariable UUID id, @RequestBody Why w) {
        desk();
        var visit = visit(id);
        if (!visit.is("state", "DONE")) throw Problem.conflict("Finish this visit first.");
        if (blank(w.text()) == null) throw Problem.invalidField("text", "Write what is wrong.");
        return new Id(visits.again(visit, blank(w.text()), true));
    }
    @PostMapping("/visits/{id}/invoice") Id invoice(@PathVariable UUID id) {
        Actor.current().require(FieldTypes.MONEY);
        var made = visits.bill(visit(id));
        if (made == null) throw Problem.conflict("Everything is on an invoice already.");
        return new Id(made);
    }

    /** One answer of the checklist, by its place in the list. */
    @PutMapping("/visits/{id}/checks/{place}")
    void check(@PathVariable UUID id, @PathVariable int place, @RequestBody Check c) {
        var visit = open(id);
        if (c.result() != null && !c.result().matches("GOOD|BAD|NONE")) throw Problem.invalidField("result", "Choose one.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : visit.lines("checks")) lines.add(new HashMap<>(l));
        if (place < 0 || place >= lines.size()) throw Problem.notFound();
        lines.get(place).put("result", c.result());
        lines.get(place).put("note", blank(c.note()));
        visits.set(visit, with("checks", lines), "checked");
    }
    /** Something was used. The price is the one in the catalogue, unless somebody at the desk says another. */
    @PostMapping("/visits/{id}/used")
    void used(@PathVariable UUID id, @RequestBody Used u) {
        var visit = open(id);
        if (u.quantity() == null || u.quantity().signum() <= 0) throw Problem.invalidField("quantity", "Enter more than 0.");
        var item = u.itemId() == null ? null : db.fetchOne("SELECT name, coalesce(sales_price, 0) FROM catalogue.item WHERE id = ?::uuid AND archived_at IS NULL", u.itemId());
        if (item == null && blank(u.text()) == null) throw Problem.invalidField("text", "Choose or write what it is.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : visit.lines("lines")) lines.add(new HashMap<>(l));
        var price = u.price() != null && (item == null || Actor.current().can(Visits.DESK)) ? u.price() : item == null ? BigDecimal.ZERO : item.get(1, BigDecimal.class);
        if (price.signum() < 0) throw Problem.invalidField("price", "Use 0 or more.");
        lines.add(with("kind", item == null ? "OTHER" : "PART", "text", item == null ? blank(u.text()) : item.get(0), "itemId", u.itemId(), "quantity", u.quantity(), "price", price, "lots", u.lots() == null ? new String[0] : u.lots().toArray(String[]::new), "free", !visit.is("pays", "CUSTOMER") && !(visit.is("pays", "PLAN") && item != null && !partsFree(visit))));
        put(visit, lines, "added");
    }
    @PostMapping("/visits/{id}/used/{place}/remove")
    void unused(@PathVariable UUID id, @PathVariable int place) {
        var visit = open(id);
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : visit.lines("lines")) lines.add(new HashMap<>(l));
        if (place < 0 || place >= lines.size()) throw Problem.notFound();
        if ("WORK".equals(lines.get(place).get("kind")) && !Actor.current().can(Visits.DESK)) throw Problem.notAllowed("Ask the desk to change the work.");
        lines.remove(place);
        put(visit, lines, "removed");
    }
    private boolean partsFree(Rec visit) { return visit.link("planId") != null && db.fetchSingle("SELECT parts_free FROM fieldservice.plan WHERE id = ?::uuid", visit.link("planId")).get(0, Boolean.class); }
    private void put(Rec visit, List<Map<String, Object>> lines, String did) {
        BigDecimal total = BigDecimal.ZERO, worth = BigDecimal.ZERO;
        int digits = Company.decimals(companies.get().currencyCode());
        for (var l : lines) {
            var amount = ((BigDecimal) l.get("quantity")).multiply((BigDecimal) l.get("price")).setScale(digits, java.math.RoundingMode.HALF_UP);
            worth = worth.add(amount);
            if (!Boolean.TRUE.equals(l.get("free"))) total = total.add(amount);
        }
        visits.set(visit, with("lines", lines, "total", total.max(BigDecimal.ZERO), "worth", worth.max(BigDecimal.ZERO)), did);
    }
    @PostMapping("/visits/{id}/say") void say(@PathVariable UUID id, @RequestBody Say s) { either(); visits.say(visit(id), s.text(), s.open()); }
    @PostMapping("/visits/{id}/seen") void seen(@PathVariable UUID id) { either(); visits.seen(visit(id).id()); }
    @PostMapping("/visits/{id}/photos")
    void addPhoto(@PathVariable UUID id, @RequestParam MultipartFile file, @RequestParam String moment, @RequestParam(defaultValue = "false") boolean open) {
        either();
        visit(id);
        if (!moment.matches("BEFORE|WORK|AFTER")) throw Problem.invalidField("moment", "Choose when.");
        photo(id, picture(id, file), moment, open);
    }
    /** Whoever is there may add photos without the right to change the visit. */
    UUID picture(UUID visit, MultipartFile file) {
        if (file.getSize() > 15_000_000) throw Problem.invalidField("file", "Use a photo of at most 15 MB.");
        var name = String.valueOf(file.getOriginalFilename());
        if (!name.toLowerCase().matches(".*\\.(jpg|jpeg|png|webp|gif)")) throw Problem.invalidField("file", "Choose a photo.");
        try {
            return files.add(VISIT, visit, name, file.getBytes());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
    void photo(UUID visit, UUID file, String moment, boolean open) { db.execute("INSERT INTO fieldservice.photo (company_id, visit_id, file_id, moment, open) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), visit, file, moment, open); }
    private void sign(UUID visit, String picture) {
        byte[] content;
        try { content = Base64.getDecoder().decode(picture); } catch (IllegalArgumentException e) { throw Problem.invalidField("signature", "Sign again, please."); }
        if (content.length > 1_000_000) throw Problem.invalidField("signature", "Sign again, please.");
        photo(visit, files.add(VISIT, visit, "signature.png", content), "SIGNED", false);
    }
    @PutMapping("/visits/{id}/photos/{photo}")
    void showPhoto(@PathVariable UUID id, @PathVariable UUID photo, @RequestBody Show s) {
        either();
        visit(id);
        if (db.execute("UPDATE fieldservice.photo SET open = ? WHERE id = ?::uuid AND visit_id = ?::uuid AND moment <> 'SIGNED'", s.open(), photo, id) == 0) throw Problem.notFound();
    }
    @PostMapping("/visits/{id}/new-page") Address newPage(@PathVariable UUID id) { desk(); visit(id); db.execute("UPDATE fieldservice.page_key SET key = gen_random_uuid() WHERE visit_id = ?::uuid", id); return new Address(visits.page(id)); }

    // ---- settings

    @GetMapping("/settings")
    Options settings() {
        Actor.current().require(FieldTypes.SETTINGS);
        return new Options(settings.get(), parts.stock() == null ? List.of() : db.fetch("SELECT id, name FROM inventory.warehouse WHERE archived_at IS NULL ORDER BY name").map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))));
    }
    @PutMapping("/settings") void settings(@RequestBody Settings.Values v) { Actor.current().require(FieldTypes.SETTINGS); settings.save(v); }
    @PostMapping("/starter") Count starter() { Actor.current().require(FieldTypes.SETTINGS); return new Count(starter.add()); }
}
