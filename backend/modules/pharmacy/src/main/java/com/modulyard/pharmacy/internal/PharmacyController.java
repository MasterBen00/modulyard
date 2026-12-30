package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.pharmacy.internal.Care.blank;
import static com.modulyard.pharmacy.internal.Care.with;

import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What the screens of the pharmacy need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/pharmacy")
@Transactional
class PharmacyController {

    record Id(UUID id) {}
    record Count(int count) {}
    record Named(UUID id, String name) {}
    record Options(Settings.Values values, List<Named> warehouses) {}
    /** @param open findings without an answer */
    record Card(UUID id, String number, String patient, String state, OffsetDateTime since, int medicines, int open, boolean controlled, boolean cold, BigDecimal toPay) {}
    record Due(UUID id, String number, String patient, LocalDate on, boolean asked) {}
    record Asked(UUID id, String about, String patient, String text, OffsetDateTime at, UUID prescription) {}
    record Board(List<Card> preparing, List<Card> ready, List<Due> due, List<Asked> requests, int fridges, int books) {}
    record RxLine(UUID id, UUID medicine, String name, String strength, BigDecimal quantity, BigDecimal left, int refills, String dose, Integer days, boolean noSwap, boolean controlled, BigDecimal free, List<Named> same) {}
    record Before(UUID id, String number, LocalDate date, String state) {}
    record RxView(UUID id, boolean usable, String why, UUID current, List<RxLine> lines, List<Before> fills) {}
    record Batch(String number, LocalDate expiresOn, BigDecimal free) {}
    record FillLine(UUID id, UUID medicine, String name, String form, String strength, BigDecimal quantity, String dose, Integer days, List<String> lots, BigDecimal price, BigDecimal patientPays, BigDecimal planPays, BigDecimal free, boolean controlled, boolean cold, String place, String warnings, UUID leaflet, List<Named> same, List<Batch> batches) {}
    record Findings(int all, int open, boolean serious, List<Care.Finding> list) {}
    record FillView(UUID id, String number, String state, UUID patientId, String patient, LocalDate bornOn, String prescription, UUID prescriptionId, String doctor, String plan, List<FillLine> lines, Findings findings, BigDecimal total, BigDecimal patientPays, BigDecimal planPays, BigDecimal toPay, boolean controlled, boolean canCheck, boolean canGive, boolean canPrice, String pharmacy, String labelNote, LocalDate date, String givenTo, OffsetDateTime givenAt) {}
    record Taking(String name, String dose, LocalDate since, LocalDate until, String prescription) {}
    record PatientView(String address, OffsetDateTime seenAt, List<Taking> takes, List<Before> fills) {}
    record Answer(String text) {}
    record Collect(UUID planId, LocalDate until) {}
    record BookLine(UUID id, String name, BigDecimal balance, BigDecimal stock, OffsetDateTime countedAt) {}
    record BookView(UUID id, String name, BigDecimal balance, boolean canWrite, List<Book.Line> lines) {}
    record Read(BigDecimal degrees, String note) {}
    record FridgeCard(UUID id, String name, BigDecimal lowest, BigDecimal highest, int everyHours, BigDecimal degrees, Boolean good, OffsetDateTime at, boolean late) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Counter counter;
    private final Care care;
    private final Book book;
    private final Claims claims;
    private final Access access;
    private final Settings settings;
    private final Starter starter;

    PharmacyController(DSLContext db, Company.Current companies, Records records, Counter counter, Care care, Book book, Claims claims, Access access, Settings settings, Starter starter) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.counter = counter;
        this.care = care;
        this.book = book;
        this.claims = claims;
        this.access = access;
        this.settings = settings;
        this.starter = starter;
    }

    private Rec edit(String type, UUID id) {
        records.get(type, id);
        var r = counter.hold(type, id);
        access.edit(type, r);
        return r;
    }
    private static String name(String name, String strength) { return strength == null || name.toLowerCase().contains(strength.toLowerCase()) ? name : name + ", " + strength; }
    private List<Named> same(UUID medicine) { return care.same(medicine).stream().map(m -> db.fetchSingle("SELECT name, strength FROM pharmacy.medicine WHERE id = ?::uuid", m).map(r -> new Named(m, name(r.get(0, String.class), r.get(1, String.class))))).toList(); }

    // ---- the counter

    private List<Card> cards(String state) {
        var limit = access.limit(FILL + ".view");
        var values = new ArrayList<Object>(List.of(state));
        values.addAll(limit.values());
        return db.fetch("SELECT t.id, t.number, p.name, t.state, coalesce(t.checked_at, t.created_at), (SELECT count(*)::int FROM pharmacy.fill_line l WHERE l.parent_id = t.id), (SELECT count(*)::int FROM pharmacy.finding x WHERE x.fill_id = t.id AND x.answer IS NULL),"
                + " EXISTS (SELECT 1 FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = t.id AND m.controlled), EXISTS (SELECT 1 FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = t.id AND m.cold)"
                + " FROM pharmacy.fill t JOIN pharmacy.patient p ON p.id = t.patient_id WHERE t.archived_at IS NULL AND t.state = ?" + limit.sql() + " ORDER BY 5, t.id LIMIT 200", values.toArray())
                .map(r -> new Card(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, Boolean.class), r.get(8, Boolean.class),
                        state.equals("READY") ? counter.toPay(records.get(FILL, r.get(0, UUID.class))) : null));
    }
    @GetMapping("/board")
    Board board() {
        var actor = Actor.current();
        actor.require(FILL + ".view");
        var today = companies.get().today();
        var due = new ArrayList<Due>();
        if (actor.can(PRESCRIPTION + ".view")) {
            var limit = access.limit(PRESCRIPTION + ".view");
            var values = new ArrayList<Object>(List.of(settings.get().remindDays(), today, today, today));
            values.addAll(limit.values());
            db.fetch("SELECT t.id, t.number, p.name, t.next_on, EXISTS (SELECT 1 FROM pharmacy.request q WHERE q.prescription_id = t.id AND q.state = 'NEW') FROM pharmacy.prescription t JOIN pharmacy.patient p ON p.id = t.patient_id WHERE t.archived_at IS NULL AND t.state = 'OPEN' AND t.next_on - ? <= ?::date AND t.next_on > ?::date - 30 AND t.valid_until >= ?::date" + limit.sql() + " ORDER BY t.next_on, t.id LIMIT 100", values.toArray())
                    .forEach(r -> due.add(new Due(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, Boolean.class))));
        }
        var asked = new ArrayList<Asked>();
        if (actor.can(REQUEST + ".view")) {
            var limit = access.limit(REQUEST + ".view");
            db.fetch("SELECT t.id, t.name, p.name, t.text, t.created_at, t.prescription_id FROM pharmacy.request t JOIN pharmacy.patient p ON p.id = t.patient_id WHERE t.archived_at IS NULL AND t.state = 'NEW'" + limit.sql() + " ORDER BY t.id LIMIT 100", limit.values().toArray())
                    .forEach(r -> asked.add(new Asked(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, UUID.class))));
        }
        return new Board(cards("PREPARING"), cards("READY"), due, asked, actor.can(FRIDGE + ".view") ? (int) fridgeCards().stream().filter(f -> f.late() || Boolean.FALSE.equals(f.good())).count() : 0,
                actor.can(PharmacyTypes.BOOK) ? (int) books().stream().filter(b -> b.stock() != null && b.stock().compareTo(b.balance()) != 0).count() : 0);
    }

    // ---- prescriptions

    @GetMapping("/prescriptions/{id}")
    RxView prescription(@PathVariable UUID id) {
        var rx = records.get(PRESCRIPTION, id);
        var stock = counter.stock();
        var place = settings.get().warehouseId();
        var lines = new ArrayList<RxLine>();
        for (var l : rx.lines("lines")) {
            var m = db.fetchSingle("SELECT name, strength, controlled, item_id FROM pharmacy.medicine WHERE id = ?::uuid", l.get("medicineId"));
            var quantity = (BigDecimal) l.get("quantity");
            var left = quantity.multiply(BigDecimal.valueOf(1L + (Integer) l.get("refills"))).subtract((BigDecimal) l.get("used"));
            lines.add(new RxLine((UUID) l.get("id"), (UUID) l.get("medicineId"), name(m.get(0, String.class), m.get(1, String.class)), m.get(1, String.class), quantity, left, (Integer) l.get("refills"), (String) l.get("dose"), (Integer) l.get("days"), Boolean.TRUE.equals(l.get("noSwap")), m.get(2, Boolean.class), stock == null ? null : stock.level(m.get(3, UUID.class), place).available(), Boolean.TRUE.equals(l.get("noSwap")) ? List.of() : same((UUID) l.get("medicineId"))));
        }
        var fills = fills("f.prescription_id", id);
        var current = fills.stream().filter(f -> List.of("PREPARING", "READY").contains(f.state())).map(Before::id).findFirst().orElse(null);
        boolean over = rx.date("validUntil").isBefore(companies.get().today());
        var why = rx.is("state", "CANCELLED") ? "It was cancelled." : rx.is("state", "DONE") ? "Everything on it was handed out." : over ? "It was valid until " + companies.get().date(rx.date("validUntil")) + "." : null;
        return new RxView(id, why == null && !rx.archived() && current == null, why, current, lines, fills);
    }
    private List<Before> fills(String column, UUID id) {
        if (!Actor.current().can(FILL + ".view")) return List.of();
        return db.fetch("SELECT f.id, f.number, f.date, f.state FROM pharmacy.fill f WHERE " + column + " = ?::uuid ORDER BY f.id DESC LIMIT 50", id).map(r -> new Before(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class)));
    }
    @PostMapping("/prescriptions/{id}/prepare")
    Id prepare(@PathVariable UUID id, @RequestBody List<Counter.Want> wants) {
        records.get(PRESCRIPTION, id);
        Actor.current().require(FILL + ".edit");
        return new Id(counter.prepare(id, wants));
    }

    // ---- making ready and handing out

    @GetMapping("/fills/{id}")
    FillView fill(@PathVariable UUID id) {
        var f = records.get(FILL, id);
        var actor = Actor.current();
        var stock = counter.stock();
        var place = settings.get().warehouseId();
        var lines = new ArrayList<FillLine>();
        boolean open = f.is("state", "PREPARING");
        for (var l : f.lines("lines")) {
            var m = db.fetchSingle("SELECT name, form, strength, controlled, cold, place, warnings, leaflet, item_id FROM pharmacy.medicine WHERE id = ?::uuid", l.get("medicineId"));
            var item = m.get(8, UUID.class);
            var batches = !open || stock == null || !stock.tracked().containsKey(item) ? List.<Batch>of() : stock.numbered(item, null, place).stream().filter(n -> !n.held() && n.free().signum() > 0).map(n -> new Batch(n.number(), n.expiresOn(), n.free())).toList();
            // What the doctor wrote decides what may be given instead.
            var written = db.fetchSingle("SELECT medicine_id, no_swap FROM pharmacy.prescription_line WHERE id = ?::uuid", l.get("rxLineId"));
            var same = new ArrayList<Named>();
            if (open && !written.get(1, Boolean.class)) {
                var first = written.get(0, UUID.class);
                same.add(new Named(first, db.fetchSingle("SELECT name FROM pharmacy.medicine WHERE id = ?::uuid", first).get(0, String.class)));
                same.addAll(same(first));
            }
            lines.add(new FillLine((UUID) l.get("id"), (UUID) l.get("medicineId"), m.get(0, String.class), m.get(1, String.class), m.get(2, String.class), (BigDecimal) l.get("quantity"), (String) l.get("dose"), (Integer) l.get("days"), Counter.tags(l.get("lots")), (BigDecimal) l.get("price"), (BigDecimal) l.get("patientPays"), (BigDecimal) l.get("planPays"),
                    stock == null || !open ? null : stock.level(item, place).available(), m.get(3, Boolean.class), m.get(4, Boolean.class), m.get(5, String.class), m.get(6, String.class), m.get(7, UUID.class), same.size() < 2 ? List.of() : same, batches));
        }
        var found = care.findings(id);
        var more = db.fetchSingle("SELECT p.name, p.born_on, r.number, d.name, (SELECT n.name FROM pharmacy.plan n WHERE n.id = f.plan_id), f.patient_id, f.prescription_id FROM pharmacy.fill f JOIN pharmacy.patient p ON p.id = f.patient_id JOIN pharmacy.prescription r ON r.id = f.prescription_id JOIN pharmacy.prescriber d ON d.id = r.prescriber_id WHERE f.id = ?::uuid", id);
        // Findings tell about allergies and illnesses, so only the pharmacist reads them.
        boolean checks = actor.can(PharmacyTypes.CHECK);
        return new FillView(id, f.text("number"), f.text("state"), more.get(5, UUID.class), more.get(0, String.class), more.get(1, LocalDate.class), more.get(2, String.class), more.get(6, UUID.class), more.get(3, String.class), more.get(4, String.class), lines,
                new Findings(found.size(), (int) found.stream().filter(x -> x.answer() == null).count(), found.stream().anyMatch(Care.Finding::serious), checks ? found : List.of()), f.number("total"), f.number("patientPays"), f.number("planPays"), counter.toPay(f), counter.controlled(f),
                checks, actor.can(PharmacyTypes.GIVE), actor.can(PharmacyTypes.MONEY), companies.get().name(), settings.get().labelNote(), f.date("date"), f.text("givenTo"), (OffsetDateTime) f.get("givenAt"));
    }
    @PutMapping("/fills/{id}/lines")
    void change(@PathVariable UUID id, @RequestBody List<Counter.Change> changes) { counter.change(edit(FILL, id), changes); }
    @PostMapping("/fills/{id}/findings/{finding}")
    void answer(@PathVariable UUID id, @PathVariable UUID finding, @RequestBody Answer a) {
        Actor.current().require(PharmacyTypes.CHECK);
        records.get(FILL, id);
        if (!counter.hold(FILL, id).is("state", "PREPARING")) throw Problem.conflict("This was checked already.");
        care.answer(id, finding, a.text());
    }
    /** Something changed in the file of the patient: look again. */
    @PostMapping("/fills/{id}/look")
    void look(@PathVariable UUID id) {
        if (!edit(FILL, id).is("state", "PREPARING")) throw Problem.conflict("This was checked already.");
        care.look(id);
    }
    @PostMapping("/fills/{id}/give")
    void give(@PathVariable UUID id, @RequestBody Counter.Give g) {
        Actor.current().require(PharmacyTypes.GIVE);
        records.get(FILL, id);
        if (g.later()) Actor.current().require(PharmacyTypes.MONEY);
        counter.give(counter.hold(FILL, id), g);
    }

    // ---- patients

    @GetMapping("/patients/{id}")
    PatientView patient(@PathVariable UUID id) {
        records.get(PATIENT, id);
        var today = companies.get().today();
        var takes = !Actor.current().can(PharmacyTypes.HEALTH) ? List.<Taking>of() : db.fetch("SELECT m.name, l.dose, f.date, f.date + coalesce(l.days, 30), r.number FROM pharmacy.fill f JOIN pharmacy.fill_line l ON l.parent_id = f.id JOIN pharmacy.medicine m ON m.id = l.medicine_id JOIN pharmacy.prescription r ON r.id = f.prescription_id WHERE f.patient_id = ?::uuid AND f.state = 'GIVEN' AND f.date + coalesce(l.days, 30) >= ?::date ORDER BY m.name, f.date DESC", id, today)
                .map(r -> new Taking(r.get(0, String.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(4, String.class)));
        return new PatientView(counter.page(id), db.fetchSingle("SELECT seen_at FROM pharmacy.page_key WHERE patient_id = ?::uuid", id).get(0, OffsetDateTime.class), takes, fills("f.patient_id", id));
    }
    /** The old address stops working at once. */
    @PostMapping("/patients/{id}/page")
    void newPage(@PathVariable UUID id) {
        edit(PATIENT, id);
        db.execute("UPDATE pharmacy.page_key SET key = gen_random_uuid(), seen_at = NULL WHERE patient_id = ?::uuid", id);
    }
    @PostMapping("/requests/{id}/prepare")
    Id prepareAsked(@PathVariable UUID id) {
        var q = edit(REQUEST, id);
        if (!q.is("state", "NEW") || q.link("prescriptionId") == null) throw Problem.conflict("There is nothing to make ready for this question.");
        var made = prepare(q.link("prescriptionId"), List.of());
        records.set(REQUEST, id, with("state", "DONE", "fillId", made.id()), "is being made ready");
        return made;
    }
    @PostMapping("/requests/{id}/answer")
    void answerAsked(@PathVariable UUID id, @RequestBody Answer a) {
        var q = edit(REQUEST, id);
        if (!q.is("state", "NEW")) throw Problem.conflict("This was answered already.");
        if (blank(a.text()) == null || a.text().length() > 2000) throw Problem.invalidField("text", "Write an answer.");
        records.set(REQUEST, id, with("state", "DONE", "answer", a.text().strip()), "answered");
        counter.write(q.link("patientId"), "We answered your question", "we answered your question. Read it on your page.", "question " + id);
    }

    // ---- insurers

    @PostMapping("/claims")
    Id collect(@RequestBody Collect c) {
        Actor.current().require(CLAIM + ".edit");
        return new Id(claims.collect(c.planId(), c.until()));
    }
    @GetMapping("/claims/{id}")
    List<Claims.Line> claim(@PathVariable UUID id) { records.get(CLAIM, id); return claims.lines(id); }
    @PostMapping("/claims/{id}/refuse")
    void refuse(@PathVariable UUID id, @RequestBody Claims.Refuse r) { claims.refuse(edit(CLAIM, id), r); }

    // ---- the book and the fridges

    @GetMapping("/books")
    List<BookLine> books() {
        Actor.current().require(PharmacyTypes.BOOK);
        var stock = counter.stock();
        // What lies ready for somebody left the shelf, and is still in the book.
        return db.fetch("SELECT m.id, m.name, (SELECT max(r.at) FROM pharmacy.register r WHERE r.medicine_id = m.id AND r.kind = 'COUNT'), m.item_id, (SELECT coalesce(sum(l.quantity), 0) FROM pharmacy.fill f JOIN pharmacy.fill_line l ON l.parent_id = f.id WHERE f.state = 'READY' AND l.medicine_id = m.id) FROM pharmacy.medicine m WHERE m.controlled AND m.archived_at IS NULL ORDER BY m.name")
                .map(r -> new BookLine(r.get(0, UUID.class), r.get(1, String.class), book.balance(r.get(0, UUID.class)), stock == null ? null : stock.level(r.get(3, UUID.class), null).onHand().add(r.get(4, BigDecimal.class)), r.get(2, OffsetDateTime.class)));
    }
    @GetMapping("/books/{medicine}")
    BookView book(@PathVariable UUID medicine) {
        Actor.current().require(PharmacyTypes.BOOK);
        var m = db.fetchOne("SELECT name FROM pharmacy.medicine WHERE id = ?::uuid", medicine);
        if (m == null) throw Problem.notFound();
        return new BookView(medicine, m.get(0, String.class), book.balance(medicine), Actor.current().can(PharmacyTypes.WRITE), book.lines(medicine));
    }
    @PostMapping("/books/{medicine}")
    void write(@PathVariable UUID medicine, @RequestBody Book.Entry e) { Actor.current().require(PharmacyTypes.WRITE); book.enter(medicine, e); }

    private List<FridgeCard> fridgeCards() {
        return db.fetch("SELECT f.id, f.name, f.lowest, f.highest, f.every_hours, r.degrees, r.good, r.at, r.at IS NULL OR r.at < now() - f.every_hours * interval '1 hour' FROM pharmacy.fridge f LEFT JOIN LATERAL (SELECT x.degrees, x.good, x.at FROM pharmacy.reading x WHERE x.fridge_id = f.id ORDER BY x.at DESC LIMIT 1) r ON true WHERE f.archived_at IS NULL ORDER BY f.name")
                .map(r -> new FridgeCard(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, Integer.class), r.get(5, BigDecimal.class), r.get(6, Boolean.class), r.get(7, OffsetDateTime.class), r.get(8, Boolean.class)));
    }
    @GetMapping("/fridges")
    List<FridgeCard> fridges() { Actor.current().require(FRIDGE + ".view"); return fridgeCards(); }
    @GetMapping("/fridges/{id}/readings")
    List<Book.Reading> readings(@PathVariable UUID id) { records.get(FRIDGE, id); return book.readings(id); }
    /** Whoever sees the fridge may write down its temperature. */
    @PostMapping("/fridges/{id}/readings")
    void read(@PathVariable UUID id, @RequestBody Read r) { records.get(FRIDGE, id); book.read(id, r.degrees(), r.note()); }

    // ---- settings

    @GetMapping("/settings")
    Options settings() {
        Actor.current().require(PharmacyTypes.SETTINGS);
        return new Options(settings.get(), counter.stock() == null ? List.of() : db.fetch("SELECT id, name FROM inventory.warehouse WHERE archived_at IS NULL ORDER BY name").map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))));
    }
    @PutMapping("/settings")
    void save(@RequestBody Settings.Values v) {
        Actor.current().require(PharmacyTypes.SETTINGS);
        if (v.warehouseId() != null && (counter.stock() == null || db.fetchOne("SELECT 1 FROM inventory.warehouse WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", v.warehouseId()) == null)) throw Problem.invalidField("warehouseId", "Choose a warehouse.");
        settings.save(v);
    }
    @PostMapping("/starter")
    Count starter() { Actor.current().require(PharmacyTypes.SETTINGS); return new Count(starter.add()); }
}
