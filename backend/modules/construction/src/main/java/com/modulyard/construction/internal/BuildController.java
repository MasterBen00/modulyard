package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.construction.internal.Pages.blank;
import static com.modulyard.construction.internal.Pages.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordFiles;
import com.modulyard.platform.records.Records;
import com.modulyard.projects.Projects;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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

/** What the screens of construction need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/construction")
@Transactional
class BuildController {

    record Id(UUID id) {}
    record Count(int count) {}
    record Address(String address, OffsetDateTime seenAt) {}
    record By(String by, String why) {}
    record Answer(String text, String by, Integer extraDays, boolean changesCost) {}
    record Add(UUID rateId, BigDecimal quantity, String section) {}
    record Check(String result, String note) {}
    record SiteCard(UUID id, String number, String name, String client, String address, LocalDate startsOn, LocalDate endsOn, int defects, int lateDefects, int questions, int lateQuestions, int variations, int sheets, boolean today) {}
    record Line(UUID id, String number, String name, String about, LocalDate due, boolean late, String state) {}
    record Sheet(UUID id, String number, LocalDate date, String state, BigDecimal hours) {}
    record Plan(UUID id, String code, String name, String trade, String revision, LocalDate issuedOn, UUID file, String kind) {}
    record Machine(UUID id, String name, String state, LocalDate hiredUntil, LocalDate checkOn, boolean soon) {}
    /** @param safeDays since the last accident, or since the project began; @param unmeasured how many lines of approved sheets wait to be measured */
    record Overview(UUID id, String number, String name, String client, String address, String state, LocalDate startsOn, LocalDate endsOn, List<Sheet> sheets, List<Line> questions, List<Line> defects, List<Line> inspections, List<Line> variations, List<Plan> drawings, List<Machine> machines, List<Line> incidents, Integer safeDays, int unmeasured, boolean seesMoney) {}
    record Pin(UUID id, String number, String name, String place, String state, boolean urgent, BigDecimal x, BigDecimal y) {}
    record Revision(UUID id, String revision, LocalDate issuedOn, String state) {}
    record DrawingView(UUID id, UUID project, String projectName, String code, String name, String revision, String state, UUID file, String kind, List<Pin> pins, List<Revision> revisions) {}
    /** @param budget expected cost of all agreed work; @param earned what the measured part of it should have cost; @param spent on approved day sheets */
    record Part(String section, BigDecimal value, BigDecimal budget, BigDecimal measuredValue, BigDecimal earned, BigDecimal spent, BigDecimal plannedHours, BigDecimal hours) {}
    /** @param paid all costs with the label of the project in the books; @param toCome expected cost of what is not measured yet; @param committed agreed with subcontractors and not billed yet */
    record Costs(UUID id, String name, List<Part> parts, BigDecimal value, BigDecimal variations, BigDecimal budget, BigDecimal earned, BigDecimal spent, BigDecimal paid, BigDecimal invoiced, BigDecimal toCome, BigDecimal committed, BigDecimal expected, BigDecimal profit) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final RecordFiles files;
    private final Prices prices;
    private final Site site;
    private final Talks talks;
    private final Pages pages;
    private final Access access;
    private final Settings settings;
    private final Starter starter;

    BuildController(DSLContext db, Company.Current companies, Records records, RecordFiles files, Prices prices, Site site, Talks talks, Pages pages, Access access, Settings settings, Starter starter) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.files = files;
        this.prices = prices;
        this.site = site;
        this.talks = talks;
        this.pages = pages;
        this.access = access;
        this.settings = settings;
        this.starter = starter;
    }

    /** The record, held for this change, when the person may change it. */
    private Rec edit(String type, UUID id) {
        records.get(type, id);
        var r = talks.hold(type, id);
        access.edit(type, r);
        return r;
    }
    private static String by(String by) {
        if (blank(by) == null || by.length() > 200) throw Problem.invalidField("by", "Who said it?");
        return by.strip();
    }

    // ---- estimates

    @PostMapping("/estimates/{id}/yes")
    void yes(@PathVariable UUID id, @RequestBody By b) { prices.yes(edit(ESTIMATE, id), by(b.by()), null); }
    @PostMapping("/estimates/{id}/no")
    void no(@PathVariable UUID id, @RequestBody By b) { prices.no(edit(ESTIMATE, id), by(b.by()), b.why()); }
    @PostMapping("/estimates/{id}/copy")
    Id copy(@PathVariable UUID id) { return new Id(prices.copy(records.get(ESTIMATE, id))); }
    @PostMapping("/estimates/{id}/start")
    Id start(@PathVariable UUID id, @RequestBody Prices.Start s) {
        Actor.current().require(Projects.PROJECT + ".create");
        return new Id(prices.start(edit(ESTIMATE, id), s));
    }
    /** Rates from the price book become lines. */
    @PostMapping("/estimates/{id}/add")
    void add(@PathVariable UUID id, @RequestBody List<Add> add) {
        var e = edit(ESTIMATE, id);
        if (add.isEmpty() || add.size() > 500) throw Problem.invalid("Choose at least one rate.");
        var lines = new ArrayList<Map<String, Object>>(e.lines("lines"));
        for (var a : add) {
            if (a.quantity() == null || a.quantity().signum() <= 0) throw Problem.invalid("Enter a quantity for each rate.");
            lines.add(with("rateId", a.rateId(), "quantity", a.quantity(), "section", blank(a.section())));
        }
        records.change(ESTIMATE, id, e.version(), Map.of("lines", lines));
    }

    // ---- what waits for others

    @PostMapping("/questions/{id}/answer")
    void answer(@PathVariable UUID id, @RequestBody Answer a) { talks.answer(edit(QUESTION, id), a.text(), by(a.by()), a.extraDays(), a.changesCost()); }
    @PostMapping("/variations/{id}/yes")
    void agree(@PathVariable UUID id, @RequestBody By b) { talks.agree(edit(VARIATION, id), by(b.by())); }
    @PostMapping("/variations/{id}/no")
    void refuse(@PathVariable UUID id, @RequestBody By b) { talks.refuse(edit(VARIATION, id), by(b.by()), b.why()); }
    @PostMapping("/defects/{id}/fixed")
    void fixed(@PathVariable UUID id, @RequestParam(required = false) MultipartFile file, @RequestParam(required = false) String note) {
        var f = edit(DEFECT, id);
        talks.fixed(f, note, "Somebody of us", file == null ? null : picture(DEFECT, id, file, false));
    }
    private static String linked(String type) {
        if (!List.of("estimate", "question", "variation", "defect").contains(type)) throw Problem.notFound();
        return "construction." + type;
    }
    @GetMapping("/pages/{type}/{id}")
    Address page(@PathVariable String type, @PathVariable UUID id) {
        var key = linked(type);
        records.get(key, id);
        var address = pages.address(key, id);
        return new Address(address, db.fetchSingle("SELECT seen_at FROM construction.page_key WHERE record_type = ? AND record_id = ?::uuid", key, id).get(0, OffsetDateTime.class));
    }
    @PostMapping("/pages/{type}/{id}")
    Address newPage(@PathVariable String type, @PathVariable UUID id) {
        var key = linked(type);
        records.get(key, id);
        Actor.current().require(key + ".edit");
        return new Address(pages.another(key, id), null);
    }

    // ---- the site

    private static final String OPEN_DEFECTS = "f.state <> 'DONE' AND f.archived_at IS NULL", OPEN_QUESTIONS = "q.state IN ('DRAFT', 'SENT', 'ANSWERED') AND q.archived_at IS NULL";

    @GetMapping("/sites")
    @Transactional(readOnly = true)
    List<SiteCard> sites() {
        Actor.current().require(DEFECT + ".view");
        var mine = records.find(Projects.PROJECT, new Records.Query(null, List.of(new Records.Filter("state", "is", "ACTIVE")), "name", false, 0, 200)).rows().stream().map(Rec::id).toArray(UUID[]::new);
        var today = companies.get().today();
        return db.fetch("SELECT p.id, p.number, p.name, c.name, p.description, p.starts_on, p.ends_on, (SELECT count(*) FROM construction.defect f WHERE f.project_id = p.id AND " + OPEN_DEFECTS + ")::int, (SELECT count(*) FROM construction.defect f WHERE f.project_id = p.id AND f.state = 'OPEN' AND f.due_on < ?::date AND f.archived_at IS NULL)::int,"
                + " (SELECT count(*) FROM construction.question q WHERE q.project_id = p.id AND " + OPEN_QUESTIONS + ")::int, (SELECT count(*) FROM construction.question q WHERE q.project_id = p.id AND q.state = 'SENT' AND q.needed_by < ?::date AND q.archived_at IS NULL)::int, (SELECT count(*) FROM construction.variation v WHERE v.project_id = p.id AND v.state IN ('DRAFT', 'SENT') AND v.archived_at IS NULL)::int,"
                + " (SELECT count(*) FROM construction.sheet s WHERE s.project_id = p.id AND s.state = 'OPEN' AND s.archived_at IS NULL)::int, EXISTS (SELECT 1 FROM construction.sheet s WHERE s.project_id = p.id AND s.date = ?::date AND s.archived_at IS NULL)"
                + " FROM projects.project p LEFT JOIN contacts.contact c ON c.id = p.contact_id WHERE p.id = ANY(?::uuid[]) AND (EXISTS (SELECT 1 FROM projects.work_item w WHERE w.project_id = p.id AND w.archived_at IS NULL) OR EXISTS (SELECT 1 FROM construction.sheet s WHERE s.project_id = p.id) OR EXISTS (SELECT 1 FROM construction.defect f WHERE f.project_id = p.id) OR EXISTS (SELECT 1 FROM construction.drawing d WHERE d.project_id = p.id)) ORDER BY p.name", today, today, today, mine)
                .map(r -> new SiteCard(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, LocalDate.class), r.get(7, Integer.class), r.get(8, Integer.class), r.get(9, Integer.class), r.get(10, Integer.class), r.get(11, Integer.class), r.get(12, Integer.class), r.get(13, Boolean.class)));
    }
    private List<Line> lines(String type, String sql, Object... values) {
        if (!Actor.current().can(type + ".view")) return List.of();
        return db.fetch(sql, values).map(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), Boolean.TRUE.equals(r.get(5, Boolean.class)), r.get(6, String.class)));
    }
    @GetMapping("/projects/{id}")
    @Transactional(readOnly = true)
    Overview project(@PathVariable UUID id) {
        var p = records.get(Projects.PROJECT, id);
        Actor.current().require(DEFECT + ".view");
        var today = companies.get().today();
        var client = p.link("contactId") == null ? null : db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", p.link("contactId")).get(0, String.class);
        var me = Actor.current();
        var sheets = !me.can(SHEET + ".view") ? List.<Sheet>of() : db.fetch("SELECT id, number, date, state, hours FROM construction.sheet WHERE project_id = ?::uuid AND archived_at IS NULL ORDER BY date DESC, number DESC LIMIT 7", id).map(r -> new Sheet(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, BigDecimal.class)));
        var plans = !me.can(DRAWING + ".view") ? List.<Plan>of() : db.fetch("SELECT d.id, d.code, d.name, d.trade, d.revision, d.issued_on, d.file, f.content_type FROM construction.drawing d LEFT JOIN platform.stored_file f ON f.id = d.file WHERE d.project_id = ?::uuid AND d.state = 'CURRENT' AND d.archived_at IS NULL ORDER BY d.trade NULLS LAST, d.code LIMIT 200", id)
                .map(r -> new Plan(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, UUID.class), r.get(7, String.class)));
        var machines = !me.can(MACHINE + ".view") ? List.<Machine>of() : db.fetch("SELECT id, name, state, hired_until, check_on, coalesce(least(hired_until, check_on) <= ?::date + 7, false) FROM construction.machine WHERE project_id = ?::uuid AND archived_at IS NULL ORDER BY name", today, id).map(r -> new Machine(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, Boolean.class)));
        var accident = db.fetchSingle("SELECT max(date) FROM construction.incident WHERE project_id = ?::uuid AND kind = 'ACCIDENT' AND archived_at IS NULL", id).get(0, LocalDate.class);
        var since = accident != null ? accident : p.date("startsOn");
        return new Overview(id, p.text("number"), p.text("name"), client, p.text("description"), p.text("state"), p.date("startsOn"), p.date("endsOn"), sheets,
                lines(QUESTION, "SELECT q.id, q.number, q.name, c.name, q.needed_by, q.state = 'SENT' AND q.needed_by < ?::date, q.state FROM construction.question q JOIN contacts.contact c ON c.id = q.contact_id WHERE q.project_id = ?::uuid AND " + OPEN_QUESTIONS + " ORDER BY q.state = 'ANSWERED' DESC, q.needed_by NULLS LAST, q.number LIMIT 50", today, id),
                lines(DEFECT, "SELECT f.id, f.number, f.name, concat_ws(', ', f.place, c.name), f.due_on, f.state = 'OPEN' AND (f.urgent OR f.due_on < ?::date), f.state FROM construction.defect f LEFT JOIN contacts.contact c ON c.id = f.contact_id WHERE f.project_id = ?::uuid AND " + OPEN_DEFECTS + " ORDER BY f.state = 'FIXED' DESC, f.urgent DESC, f.due_on NULLS LAST, f.number LIMIT 100", today, id),
                lines(INSPECTION, "SELECT i.id, i.number, l.name, i.place, i.date, i.state = 'OPEN' AND i.date < ?::date OR i.bad > 0, i.state FROM construction.inspection i JOIN construction.checklist l ON l.id = i.checklist_id WHERE i.project_id = ?::uuid AND i.archived_at IS NULL ORDER BY i.state = 'OPEN' DESC, i.date DESC LIMIT 10", today, id),
                lines(VARIATION, "SELECT v.id, v.number, v.name, NULL, NULL::date, false, v.state FROM construction.variation v WHERE v.project_id = ?::uuid AND v.archived_at IS NULL ORDER BY v.number DESC LIMIT 20", id),
                plans, machines, lines(INCIDENT, "SELECT i.id, i.number, i.name, i.kind, i.date, i.state = 'OPEN' AND i.due_on < ?::date, i.state FROM construction.incident i WHERE i.project_id = ?::uuid AND i.archived_at IS NULL ORDER BY i.date DESC LIMIT 10", today, id),
                since == null || since.isAfter(today) ? null : (int) java.time.temporal.ChronoUnit.DAYS.between(since, today), unmeasured(id), me.can(BuildTypes.MONEY));
    }
    private int unmeasured(UUID project) {
        return db.fetchSingle("SELECT count(*) FROM construction.sheet_done l JOIN construction.sheet s ON s.id = l.parent_id LEFT JOIN projects.measurement m ON m.id = l.measurement_id AND m.archived_at IS NULL WHERE s.project_id = ?::uuid AND s.state = 'APPROVED' AND s.archived_at IS NULL AND m.id IS NULL", project).get(0, Integer.class);
    }
    @PostMapping("/projects/{id}/measure")
    Id measure(@PathVariable UUID id) {
        records.get(Projects.PROJECT, id);
        Actor.current().require(SHEET + ".view");
        return new Id(site.measure(id));
    }

    @GetMapping("/projects/{id}/cost")
    @Transactional(readOnly = true)
    Costs cost(@PathVariable UUID id) {
        Actor.current().require(BuildTypes.MONEY);
        var p = records.get(Projects.PROJECT, id);
        var parts = db.fetch("""
                WITH spent AS (SELECT x.work_item_id, sum(x.money) AS money, sum(x.hours) AS hours FROM (
                           SELECT l.work_item_id, l.people * l.hours * l.cost AS money, l.people * l.hours AS hours FROM construction.sheet_labour l JOIN construction.sheet s ON s.id = l.parent_id WHERE s.project_id = ?::uuid AND s.state = 'APPROVED' AND s.archived_at IS NULL
                           UNION ALL SELECT l.work_item_id, l.hours * l.cost + l.idle * l.idle_cost, 0 FROM construction.sheet_machine l JOIN construction.sheet s ON s.id = l.parent_id WHERE s.project_id = ?::uuid AND s.state = 'APPROVED' AND s.archived_at IS NULL) x GROUP BY 1),
                     planned AS (SELECT lower(l.code) AS code, max(l.hours) AS hours FROM construction.estimate_line l JOIN construction.estimate e ON e.id = l.parent_id WHERE e.project_id = ?::uuid GROUP BY 1),
                     rows AS (SELECT coalesce(w.section, 'Other work') AS section, w.code, w.quantity * coalesce(w.price, 0) AS value, w.quantity * coalesce(w.cost_price, 0) AS budget, w.measured * coalesce(w.price, 0) AS measured, w.measured * coalesce(w.cost_price, 0) AS earned, coalesce(s.money, 0) AS spent, w.quantity * coalesce(n.hours, 0) AS planned, coalesce(s.hours, 0) AS hours
                                FROM projects.work_item w LEFT JOIN spent s ON s.work_item_id = w.id LEFT JOIN planned n ON n.code = lower(w.code) WHERE w.project_id = ?::uuid AND w.archived_at IS NULL
                              UNION ALL SELECT 'Not for a work item', 'zzz', 0, 0, 0, 0, s.money, 0, s.hours FROM spent s WHERE s.work_item_id IS NULL)
                SELECT section, sum(value), sum(budget), sum(measured), sum(earned), sum(spent), sum(planned), sum(hours) FROM rows GROUP BY section ORDER BY min(code)""", id, id, id, id)
                .map(r -> new Part(r.get(0, String.class), round(r.get(1)), round(r.get(2)), round(r.get(3)), round(r.get(4)), round(r.get(5)), hours(r.get(6)), hours(r.get(7))));
        java.util.function.Function<java.util.function.Function<Part, BigDecimal>, BigDecimal> sum = f -> parts.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
        var books = db.fetchSingle("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FILTER (WHERE a.kind IN ('COST_OF_SALES', 'EXPENSE')), 0), coalesce(sum(coalesce(l.credit, 0) - coalesce(l.debit, 0)) FILTER (WHERE a.kind IN ('INCOME', 'OTHER_INCOME')), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' JOIN accounting.account a ON a.id = l.account_id WHERE l.cost_centre_id = ?::uuid", p.link("costCentreId"));
        var agreed = db.fetchSingle("SELECT coalesce(sum(total), 0) FROM construction.variation WHERE project_id = ?::uuid AND state = 'AGREED' AND archived_at IS NULL", id).get(0, BigDecimal.class);
        var committed = db.fetchSingle("SELECT coalesce(sum(greatest(l.quantity * l.price - coalesce((SELECT sum(b.quantity * CASE WHEN k.way = 'CREDITED' THEN -1 ELSE 1 END) FROM accounting.order_link k JOIN accounting.bill_line b ON b.id = k.document_line_id JOIN accounting.bill i ON i.id = b.parent_id AND i.archived_at IS NULL AND i.state <> 'DRAFT' WHERE k.order_line_id = l.id AND k.order_id = s.id AND k.state <> 'CANCELLED'), 0) * l.price, 0)), 0)"
                + " FROM projects.subcontract s JOIN projects.subcontract_line l ON l.parent_id = s.id WHERE s.project_id = ?::uuid AND s.state = 'OPEN' AND s.archived_at IS NULL", id).get(0, BigDecimal.class);
        var value = "FIXED".equals(p.text("billing")) && p.number("price") != null ? p.number("price") : sum.apply(Part::value);
        var toCome = sum.apply(Part::budget).subtract(sum.apply(Part::earned)).max(BigDecimal.ZERO);
        // Bills may come late. While the books know less than the day sheets, what the measured work should have cost is the better guess.
        var paid = round(books.get(0));
        var spent = sum.apply(Part::spent);
        var expected = (paid.compareTo(spent) < 0 ? spent.max(sum.apply(Part::earned)) : paid).add(toCome);
        return new Costs(id, p.text("name"), parts, value, agreed, sum.apply(Part::budget), sum.apply(Part::earned), sum.apply(Part::spent), paid, round(books.get(1)), toCome, round(committed), expected, value.subtract(expected));
    }
    private BigDecimal round(Object n) { return pages.round(new BigDecimal(n.toString())); }
    private static BigDecimal hours(Object n) { return new BigDecimal(n.toString()).setScale(1, java.math.RoundingMode.HALF_UP); }

    // ---- photos and drawings

    /** Adds the file to the record. The rights were checked before. */
    UUID picture(String type, UUID record, MultipartFile file, boolean pdf) {
        if (file.getSize() > 25_000_000) throw Problem.invalidField("file", "Use a file of at most 25 MB.");
        var name = String.valueOf(file.getOriginalFilename());
        if (!name.toLowerCase().matches(pdf ? ".*\\.(jpg|jpeg|png|webp|gif|pdf)" : ".*\\.(jpg|jpeg|png|webp|gif)")) throw Problem.invalidField("file", pdf ? "Choose a picture or a PDF." : "Choose a photo.");
        try {
            return files.add(type, record, name, file.getBytes());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
    /** A defect in one go, as somebody with a phone in the hand writes it down. */
    @PostMapping("/projects/{id}/defects")
    Id defect(@PathVariable UUID id, @RequestParam(required = false) MultipartFile file, @RequestParam String name, @RequestParam(required = false) String place, @RequestParam(required = false) UUID contactId, @RequestParam(required = false) LocalDate dueOn, @RequestParam(defaultValue = "false") boolean urgent, @RequestParam(defaultValue = "BUILDING") String stage,
            @RequestParam(required = false) UUID drawingId, @RequestParam(required = false) BigDecimal x, @RequestParam(required = false) BigDecimal y, @RequestParam(defaultValue = "false") boolean send) {
        records.get(Projects.PROJECT, id);
        var defect = records.create(DEFECT, with("projectId", id, "name", name, "place", blank(place), "contactId", contactId, "dueOn", dueOn, "urgent", urgent, "stage", stage, "drawingId", drawingId, "x", x, "y", y));
        if (file != null) records.set(DEFECT, defect, Map.of("photo", picture(DEFECT, defect, file, false)), "added a photo");
        if (send) talks.send(records.get(DEFECT, defect));
        return new Id(defect);
    }
    @PostMapping("/projects/{id}/drawings")
    Id drawing(@PathVariable UUID id, @RequestParam MultipartFile file, @RequestParam String code, @RequestParam String name, @RequestParam String revision, @RequestParam(required = false) String trade) {
        records.get(Projects.PROJECT, id);
        var drawing = records.create(DRAWING, with("projectId", id, "code", code, "name", name, "revision", revision, "trade", blank(trade)));
        records.set(DRAWING, drawing, Map.of("file", picture(DRAWING, drawing, file, true)), "added the file");
        return new Id(drawing);
    }
    @GetMapping("/drawings/{id}")
    @Transactional(readOnly = true)
    DrawingView drawing(@PathVariable UUID id) {
        var d = records.get(DRAWING, id);
        var about = db.fetchSingle("SELECT p.name, f.content_type FROM projects.project p LEFT JOIN platform.stored_file f ON f.id = ?::uuid WHERE p.id = ?::uuid", Pages.file(d, "file"), d.link("projectId"));
        // A pin stays where it is when a new revision comes.
        var pins = !Actor.current().can(DEFECT + ".view") ? List.<Pin>of() : db.fetch("SELECT f.id, f.number, f.name, f.place, f.state, f.urgent, f.x, f.y FROM construction.defect f JOIN construction.drawing o ON o.id = f.drawing_id WHERE o.project_id = ?::uuid AND lower(o.code) = lower(?) AND f.x IS NOT NULL AND f.archived_at IS NULL ORDER BY f.number", d.link("projectId"), d.text("code"))
                .map(r -> new Pin(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Boolean.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class)));
        return new DrawingView(id, d.link("projectId"), about.get(0, String.class), d.text("code"), d.text("name"), d.text("revision"), d.text("state"), Pages.file(d, "file"), about.get(1, String.class), pins,
                db.fetch("SELECT id, revision, issued_on, state FROM construction.drawing WHERE project_id = ?::uuid AND lower(code) = lower(?) AND archived_at IS NULL ORDER BY issued_on DESC, created_at DESC", d.link("projectId"), d.text("code")).map(r -> new Revision(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class))));
    }

    @PutMapping("/inspections/{id}/lines/{line}")
    void answer(@PathVariable UUID id, @PathVariable int line, @RequestBody Check c) {
        var i = edit(INSPECTION, id);
        if (!i.is("state", "OPEN")) throw Problem.conflict("This inspection is done.");
        var lines = new ArrayList<Map<String, Object>>();
        i.lines("lines").forEach(l -> lines.add(new HashMap<>(l)));
        if (line < 0 || line >= lines.size()) throw Problem.notFound();
        if (c.result() != null && !c.result().matches("GOOD|BAD|NONE")) throw Problem.invalidField("result", "Choose one.");
        if (c.note() != null && c.note().length() > 1000) throw Problem.invalidField("note", "Use at most 1000 characters.");
        lines.get(line).put("result", c.result());
        lines.get(line).put("note", blank(c.note()));
        records.change(INSPECTION, id, i.version(), Map.of("lines", lines));
    }

    // ---- set up

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    Settings.Values settings() { Actor.current().require(BuildTypes.SETTINGS); return settings.get(); }
    @PutMapping("/settings")
    void settings(@RequestBody Settings.Values values) { Actor.current().require(BuildTypes.SETTINGS); settings.save(values); }
    /** Usual rates and checklists. What is there already stays as it is. */
    @PostMapping("/starter")
    Count starter() { Actor.current().require(BuildTypes.SETTINGS); return new Count(starter.add()); }
}
