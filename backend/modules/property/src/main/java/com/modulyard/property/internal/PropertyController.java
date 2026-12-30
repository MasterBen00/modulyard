package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Photo;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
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

/** What the screens of property need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/property")
class PropertyController {

    record Id(UUID id) {}
    record Why(String reason) {}
    record Leaving(LocalDate day, LocalDate last, String reason) {}
    record Content(String content) {}
    record Check(UUID id, String name, String state) {}
    record LeaseView(List<Leases.Rent> rents, List<Leases.FeeRate> fees, Money.Overview money, List<Check> checks, boolean over, boolean canPay, boolean canCharge, boolean canBill) {}
    record LeaseLine(UUID id, String number, String tenant, String state, LocalDate from, LocalDate until, BigDecimal rent) {}
    record Person(UUID id, String name, String role, int people, String phone) {}
    record MeterLine(UUID id, String name, String kind, String measure, BigDecimal value, LocalDate date) {}
    record RepairLine(UUID id, String number, String name, String state) {}
    record UnitView(LeaseLine now, List<LeaseLine> others, List<Person> people, List<MeterLine> meters, List<RepairLine> repairs, List<Bed> beds) {}
    /** @param tenant null when it is empty, or when this person may not see leases */
    record Bed(UUID id, String name, BigDecimal rent, String tenant, LocalDate until, boolean taken) {}
    record MoreBeds(Integer count, BigDecimal rent) {}
    record Vacant(UUID id, String name, String property, String floor, String kind, BigDecimal size, Integer rooms, BigDecimal rent, LocalDate from, boolean empty, int enquiries, String about) {}
    record Numbers(int units, int let, int leaving, BigDecimal size, int repairs) {}
    record Late(UUID contact, String name, UUID lease, String place, UUID invoice, String number, LocalDate dueOn, BigDecimal balance) {}
    record Bills(List<Money.Ready> ready, List<Late> late, List<Money.Account> accounts, boolean automatic, boolean email) {}
    record Guest(UUID id, String name, String unit, String property, String why, String vehicle, int people, String state, String approvedBy, OffsetDateTime cameAt, LocalDate expectedOn) {}
    record Pick(UUID contact, UUID lease, UUID unit) {}
    record Make(List<Pick> picks, boolean post) {}
    record Made(int count, UUID first) {}
    record OwnPay(UUID contactId, UUID leaseId, BigDecimal amount, UUID accountId, String method, String reference, LocalDate date) {}

    private static final Map<String, String> PICTURED = Map.of("repair", REPAIR, "inspection", INSPECTION, "reading", READING, "cost", COST);

    private final Records records;
    private final DSLContext db;
    private final FrontDesk desk;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final FileContents files;
    private final Leases leases;
    private final Costs costs;
    private final Money money;
    private final Places places;
    private final Settings settings;
    private final Access access;
    private final Meetings meetings;

    PropertyController(FrontDesk desk, Records records, DSLContext db, TransactionTemplate transaction, Company.Current companies, FileContents files, Leases leases, Costs costs, Money money, Places places, Settings settings, Access access, Meetings meetings) {
        this.records = records;
        this.db = db;
        this.desk = desk;
        this.transaction = transaction;
        this.companies = companies;
        this.files = files;
        this.leases = leases;
        this.costs = costs;
        this.money = money;
        this.places = places;
        this.settings = settings;
        this.access = access;
        this.meetings = meetings;
    }

    private void change(String permission, UUID lease, Consumer<Rec> work) {
        if (permission != null) Actor.current().require(permission);
        transaction.executeWithoutResult(t -> {
            var r = records.lock(LEASE, lease);
            access.edit(LEASE, r);
            work.accept(r);
        });
    }

    // ---- leases

    @GetMapping("/leases/{id}")
    LeaseView lease(@PathVariable UUID id) {
        return transaction.execute(t -> {
            var r = records.get(LEASE, id);
            var me = Actor.current();
            boolean edit = me.can(LEASE + ".edit") && !r.archived();
            var checks = db.resultQuery("SELECT id, name, state FROM property.inspection WHERE lease_id = ?::uuid AND archived_at IS NULL ORDER BY date, id", id).fetch(c -> new Check(c.get(0, UUID.class), c.get(1, String.class), c.get(2, String.class)));
            var last = r.date("lastOn") != null ? r.date("lastOn") : r.date("endsOn");
            return new LeaseView(leases.rents(id), leases.feeRates(id), money.overview(r), checks, Leases.LIVE.contains(r.text("state")) && last != null && last.isBefore(companies.get().today()), edit && me.can(Money.PAY), edit && me.can(Money.CHARGE), edit && me.can(Money.BILL));
        });
    }
    @PostMapping("/leases/{id}/notice") void notice(@PathVariable UUID id, @RequestBody Leaving l) { change(null, id, r -> leases.notice(r, l.day(), l.last())); }
    @PostMapping("/leases/{id}/end") void end(@PathVariable UUID id, @RequestBody Leaving l) { change(null, id, r -> leases.end(r, l.last(), l.reason())); }
    @PostMapping("/leases/{id}/change") void change(@PathVariable UUID id, @RequestBody Leases.Change c) { change(null, id, r -> leases.change(r, c)); }
    @PostMapping("/leases/{id}/charges") void charge(@PathVariable UUID id, @RequestBody Money.Extra e) { change(Money.CHARGE, id, r -> money.extra(r, e)); }
    @PostMapping("/leases/{id}/charges/{charge}/undo") void undo(@PathVariable UUID id, @PathVariable UUID charge, @RequestBody Why w) { change(Money.CHARGE, id, r -> money.undo(r, charge, w.reason())); }
    @PostMapping("/leases/{id}/payments") void pay(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.PAY, id, r -> money.pay(r.link("contactId"), id, p, false)); }
    @PostMapping("/leases/{id}/refunds") void refund(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.PAY, id, r -> money.pay(r.link("contactId"), id, p, true)); }
    @PostMapping("/leases/{id}/deposit/receive") void receive(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.PAY, id, r -> money.deposit(r, "RECEIVED", p)); }
    @PostMapping("/leases/{id}/deposit/return") void giveBack(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.PAY, id, r -> money.deposit(r, "RETURNED", p)); }
    @PostMapping("/leases/{id}/deposit/keep") void keep(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.CHARGE, id, r -> money.deposit(r, "KEPT", p)); }

    /** @return the new draft, or null when the charges cancelled each other out */
    @PostMapping("/leases/{id}/invoice")
    Id invoice(@PathVariable UUID id) {
        Actor.current().require(Money.BILL);
        return transaction.execute(t -> {
            var r = records.lock(LEASE, id);
            access.edit(LEASE, r);
            return new Id(money.invoice(r.link("contactId"), id, r.link("unitId"), false));
        });
    }

    // ---- places

    @PostMapping("/units/{id}/beds")
    void addBeds(@PathVariable UUID id, @RequestBody MoreBeds ask) {
        Actor.current().require(UNIT + ".create");
        transaction.executeWithoutResult(t -> places.addBeds(records.lock(UNIT, id), ask.count() == null ? 0 : ask.count(), ask.rent()));
    }

    @GetMapping("/units/{id}")
    UnitView unit(@PathVariable UUID id) {
        return transaction.execute(t -> {
            records.get(UNIT, id);
            var me = Actor.current();
            var today = companies.get().today();
            var all = !me.can(LEASE + ".view") ? List.<LeaseLine>of() : db.resultQuery("SELECT l.id, l.number, c.name, l.state, l.starts_on, coalesce(l.last_on, l.ends_on), l.rent FROM property.lease l JOIN contacts.contact c ON c.id = l.contact_id WHERE l.unit_id = ?::uuid AND l.state <> 'CANCELLED' AND l.archived_at IS NULL ORDER BY l.starts_on DESC LIMIT 20", id)
                    .fetch(l -> new LeaseLine(l.get(0, UUID.class), l.get(1, String.class), l.get(2, String.class), l.get(3, String.class), l.get(4, LocalDate.class), l.get(5, LocalDate.class), l.get(6, BigDecimal.class)));
            var now = all.stream().filter(l -> Leases.LIVE.contains(l.state()) && !l.from().isAfter(today)).findFirst().orElse(null);
            var people = !me.can(RESIDENT + ".view") ? List.<Person>of() : db.resultQuery("SELECT s.id, c.name, s.role, s.people, c.phone FROM property.resident s JOIN contacts.contact c ON c.id = s.contact_id WHERE s.unit_id = ?::uuid AND s.archived_at IS NULL AND s.starts_on <= ?::date AND (s.ends_on IS NULL OR s.ends_on >= ?::date) ORDER BY s.role = 'STAFF', c.name", id, today, today)
                    .fetch(p -> new Person(p.get(0, UUID.class), p.get(1, String.class), p.get(2, String.class), p.get(3, Integer.class), p.get(4, String.class)));
            var meters = !me.can(METER + ".view") ? List.<MeterLine>of() : db.resultQuery("SELECT m.id, m.name, x.kind, x.measure, coalesce(g.value, m.start_value), coalesce(g.date, m.start_date) FROM property.meter m JOIN property.tariff x ON x.id = m.tariff_id LEFT JOIN LATERAL (SELECT value, date FROM property.reading WHERE meter_id = m.id AND archived_at IS NULL ORDER BY date DESC LIMIT 1) g ON true WHERE m.unit_id = ?::uuid AND m.archived_at IS NULL ORDER BY x.kind, m.name", id)
                    .fetch(m -> new MeterLine(m.get(0, UUID.class), m.get(1, String.class), m.get(2, String.class), m.get(3, String.class), m.get(4, BigDecimal.class), m.get(5, LocalDate.class)));
            var repairs = !me.can(REPAIR + ".view") ? List.<RepairLine>of() : db.resultQuery("SELECT id, number, name, state FROM property.repair WHERE unit_id = ?::uuid AND state NOT IN ('DONE', 'CANCELLED') AND archived_at IS NULL ORDER BY id DESC LIMIT 10", id).fetch(p -> new RepairLine(p.get(0, UUID.class), p.get(1, String.class), p.get(2, String.class), p.get(3, String.class)));
            boolean leases = me.can(LEASE + ".view");
            var beds = db.resultQuery("SELECT b.id, b.name, b.rent, c.name, coalesce(l.last_on, l.ends_on), l.id IS NOT NULL FROM property.unit b LEFT JOIN property.lease l ON l.unit_id = b.id AND l.state IN ('ACTIVE', 'NOTICE') AND l.starts_on <= ?::date LEFT JOIN contacts.contact c ON c.id = l.contact_id WHERE b.room_id = ?::uuid AND b.archived_at IS NULL ORDER BY length(b.name), b.name", today, id)
                    .fetch(b -> new Bed(b.get(0, UUID.class), b.get(1, String.class), b.get(2, BigDecimal.class), leases ? b.get(3, String.class) : null, b.get(4, LocalDate.class), b.get(5, Boolean.class)));
            return new UnitView(now, all.stream().filter(l -> l != now).toList(), people, meters, repairs, beds);
        });
    }

    @GetMapping("/properties/{id}")
    Numbers numbers(@PathVariable UUID id) {
        return transaction.execute(t -> {
            records.get(PROPERTY, id);
            var today = companies.get().today();
            return db.resultQuery("""
                    SELECT count(*), count(l.id), count(*) FILTER (WHERE l.state = 'NOTICE'), sum(u.size), (SELECT count(*) FROM property.repair r WHERE r.property_id = ?::uuid AND r.state NOT IN ('DONE', 'CANCELLED') AND r.archived_at IS NULL)
                      FROM property.unit u LEFT JOIN property.lease l ON l.unit_id = u.id AND l.state IN ('ACTIVE', 'NOTICE') AND l.starts_on <= ?::date AND coalesce(l.last_on, l.ends_on, 'infinity') >= ?::date WHERE u.property_id = ?::uuid AND u.kind <> 'SHARED' AND NOT property.divided(u.id) AND u.archived_at IS NULL""", id, today, today, id)
                    .fetchSingle(n -> new Numbers(n.get(0, Integer.class), n.get(1, Integer.class), n.get(2, Integer.class), n.get(3, BigDecimal.class), n.get(4, Integer.class)));
        });
    }

    /** Units that are empty, or will be within these days and have no next tenant. */
    @GetMapping("/vacant")
    List<Vacant> vacant(@RequestParam(defaultValue = "60") int days, @RequestParam(required = false) UUID property) {
        Actor.current().require(UNIT + ".view");
        if (days < 0 || days > 730) throw Problem.invalid("Choose 0 to 730 days.");
        return transaction.execute(t -> {
            var today = companies.get().today();
            return db.resultQuery("""
                    SELECT u.id, u.name, p.name, u.floor, u.kind, u.size, u.rooms, u.rent, l.last, l.last IS NULL OR l.last < ?::date, (SELECT count(*) FROM property.enquiry e WHERE e.unit_id = u.id AND e.state IN ('NEW', 'VISIT', 'OFFERED') AND e.archived_at IS NULL), u.about
                      FROM property.unit u JOIN property.property p ON p.id = u.property_id LEFT JOIN LATERAL (SELECT max(coalesce(last_on, ends_on, 'infinity')) AS last FROM property.lease WHERE unit_id = u.id AND state IN ('ACTIVE', 'NOTICE')) l ON true
                     WHERE u.kind <> 'SHARED' AND NOT property.divided(u.id) AND u.archived_at IS NULL AND (?::uuid IS NULL OR u.property_id = ?::uuid) AND (l.last IS NULL OR l.last <= ?::date) ORDER BY l.last NULLS FIRST, p.name, u.name LIMIT 500""", today, property, property, today.plusDays(days))
                    .fetch(v -> new Vacant(v.get(0, UUID.class), v.get(1, String.class), v.get(2, String.class), v.get(3, String.class), v.get(4, String.class), v.get(5, BigDecimal.class), v.get(6, Integer.class), v.get(7, BigDecimal.class), v.get(9, Boolean.class) ? null : v.get(8, LocalDate.class).plusDays(1), v.get(9, Boolean.class), v.get(10, Integer.class), v.get(11, String.class)));
        });
    }

    @PostMapping("/enquiries/{id}/lease")
    Id leaseFrom(@PathVariable UUID id) {
        return new Id(transaction.execute(t -> {
            var e = records.lock(ENQUIRY, id);
            access.edit(ENQUIRY, e);
            return places.lease(e);
        }));
    }

    /** Who is expected today, and everyone who is still inside. */
    @GetMapping("/gate")
    List<Guest> gate() {
        Actor.current().require(VISITOR + ".view");
        return transaction.execute(t -> db.resultQuery("""
                SELECT v.id, v.name, u.name, p.name, v.why, v.vehicle, v.people, v.state, v.approved_by, v.came_at, v.expected_on FROM property.visitor v JOIN property.unit u ON u.id = v.unit_id JOIN property.property p ON p.id = u.property_id
                 WHERE v.archived_at IS NULL AND (v.state = 'INSIDE' OR v.state <> 'LEFT' AND v.expected_on = ?::date) ORDER BY array_position(ARRAY['WAITING', 'APPROVED', 'INSIDE', 'REFUSED'], v.state), v.id DESC LIMIT 300""", companies.get().today())
                .fetch(v -> new Guest(v.get(0, UUID.class), v.get(1, String.class), v.get(2, String.class), v.get(3, String.class), v.get(4, String.class), v.get(5, String.class), v.get(6, Integer.class), v.get(7, String.class), v.get(8, String.class), v.get(9, OffsetDateTime.class), v.get(10, LocalDate.class))));
    }

    /** Whose vehicle is this? */
    @GetMapping("/vehicles")
    List<FrontDesk.Vehicle> vehicles(@org.springframework.web.bind.annotation.RequestParam String plate) {
        Actor.current().require(PASS + ".view");
        return transaction.execute(t -> desk.vehicles(plate));
    }

    // ---- bills

    @GetMapping("/bills")
    Bills bills() {
        Actor.current().require(Money.BILL);
        return transaction.execute(t -> {
            var today = companies.get().today();
            var late = db.resultQuery("""
                    SELECT i.contact_id, c.name, x.lease_id, x.place, i.id, i.number, i.due_on, i.balance FROM accounting.invoice i JOIN contacts.contact c ON c.id = i.contact_id
                      JOIN LATERAL (SELECT g.lease_id, coalesce(u.name || ', ', '') || p.name AS place FROM property.charge g JOIN property.property p ON p.id = g.property_id LEFT JOIN property.unit u ON u.id = g.unit_id WHERE g.invoice_id = i.id LIMIT 1) x ON true
                     WHERE i.state = 'OPEN' AND i.kind <> 'CREDIT' AND i.due_on < ?::date ORDER BY i.due_on, i.number LIMIT 500""", today)
                    .fetch(l -> new Late(l.get(0, UUID.class), l.get(1, String.class), l.get(2, UUID.class), l.get(3, String.class), l.get(4, UUID.class), l.get(5, String.class), l.get(6, LocalDate.class), l.get(7, BigDecimal.class)));
            return new Bills(money.ready(), late, money.accounts(), settings.get().automatic(), settings.get().emailBills());
        });
    }

    /** Adds the rent of every period that has begun. The morning does it too. */
    @PostMapping("/bills/charge")
    void chargeAll() {
        Actor.current().require(Money.BILL);
        transaction.executeWithoutResult(t -> Actor.withModuleRights(() -> {
            leases.chargeAll();
            return null;
        }));
    }

    @PostMapping("/bills")
    Made make(@RequestBody Make m) {
        Actor.current().require(Money.BILL);
        if (m.picks() == null || m.picks().isEmpty() || m.picks().size() > 1000) throw Problem.invalid("Choose what to make.");
        return transaction.execute(t -> {
            int count = 0;
            UUID first = null;
            for (var p : m.picks()) {
                var id = money.invoice(p.contact(), p.lease(), p.unit(), m.post());
                if (id == null) continue;
                count++;
                if (first == null) first = id;
            }
            return new Made(count, first);
        });
    }

    /** For owners, who have no lease. */
    @PostMapping("/payments")
    void payment(@RequestBody OwnPay p) {
        Actor.current().require(Money.PAY);
        if (p.contactId() == null) throw Problem.invalidField("contactId", "Choose who paid.");
        transaction.executeWithoutResult(t -> {
            if (p.leaseId() != null && !records.get(LEASE, p.leaseId()).link("contactId").equals(p.contactId())) throw Problem.invalid("This lease belongs to someone else.");
            if (db.fetchOne("SELECT 1 FROM property.charge WHERE contact_id = ?::uuid LIMIT 1", p.contactId()) == null) throw Problem.notFound();
            money.pay(p.contactId(), p.leaseId(), new Money.Pay(p.amount(), p.accountId(), p.method(), p.reference(), p.date(), null), false);
        });
    }

    // ---- shared costs

    @GetMapping("/costs/{id}") Costs.Division division(@PathVariable UUID id) { return transaction.execute(t -> costs.view(records.get(COST, id))); }

    // ---- pictures

    private static String pictured(String of) {
        var type = PICTURED.get(of);
        if (type == null) throw Problem.notFound();
        return type;
    }

    @GetMapping("/{of}/{id}/pictures")
    List<Id> pictures(@PathVariable String of, @PathVariable UUID id) {
        var type = pictured(of);
        return transaction.execute(t -> {
            records.get(type, id);
            return db.resultQuery("SELECT id FROM property.picture WHERE " + of + "_id = ?::uuid ORDER BY made_at, id", id).fetch(p -> new Id(p.get(0, UUID.class)));
        });
    }

    /** Stores the picture first, and removes it again when the rest is refused. */
    @PostMapping("/{of}/{id}/pictures")
    void addPicture(@PathVariable String of, @PathVariable UUID id, @RequestBody Content c) {
        var type = pictured(of);
        Actor.current().require(type + ".edit");
        var photo = Photo.of(c.content());
        var company = Actor.current().requireCompany();
        files.save(company, photo.id(), photo.content(), photo.type());
        boolean kept = false;
        try {
            transaction.executeWithoutResult(t -> {
                var r = records.lock(type, id);
                access.edit(type, r);
                if (type.equals(INSPECTION) && r.is("state", "DONE") || type.equals(COST) && !r.is("state", "DRAFT")) throw Problem.conflict("This is finished, so nothing can be added.");
                if (db.fetchSingle("SELECT count(*) FROM property.picture WHERE " + of + "_id = ?::uuid", id).get(0, Integer.class) >= 100) throw Problem.conflict("Use at most 100 photos.");
                db.execute("INSERT INTO property.picture (id, company_id, " + of + "_id, content_type, size) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?)", photo.id(), company, id, photo.type(), photo.content().length);
            });
            kept = true;
        } finally {
            if (!kept) files.delete(company, photo.id());
        }
    }

    @GetMapping("/pictures/{id}")
    ResponseEntity<InputStreamResource> picture(@PathVariable UUID id) {
        var type = transaction.execute(t -> {
            var p = db.fetchOne("SELECT repair_id, inspection_id, reading_id, cost_id, content_type FROM property.picture WHERE id = ?::uuid", id);
            if (p == null) throw Problem.notFound();
            var of = List.of(REPAIR, INSPECTION, READING, COST);
            for (int i = 0; i < 4; i++) if (p.get(i) != null) records.get(of.get(i), p.get(i, UUID.class));
            return p.get(4, String.class);
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type)).cacheControl(CacheControl.noStore()).header("Content-Security-Policy", "default-src 'none'").body(new InputStreamResource(files.open(Actor.current().requireCompany(), id)));
    }

    // ---- settings

    @GetMapping("/settings")
    Settings.Values settings() {
        Actor.current().require(PropertyTypes.SETTINGS);
        return transaction.execute(t -> settings.get());
    }
    @PutMapping("/settings")
    void saveSettings(@RequestBody Settings.Values v) {
        Actor.current().require(PropertyTypes.SETTINGS);
        transaction.executeWithoutResult(t -> settings.save(v));
    }

    @GetMapping("/meetings/{id}") Meetings.View meeting(@PathVariable UUID id) { return transaction.execute(t -> meetings.view(id)); }
    @PutMapping("/meetings/{id}/votes") void vote(@PathVariable UUID id, @RequestBody Meetings.Votes votes) { transaction.executeWithoutResult(t -> meetings.vote(id, votes)); }
    @PostMapping("/meetings/{id}/close") void close(@PathVariable UUID id, @RequestBody Meetings.Close close) { transaction.executeWithoutResult(t -> meetings.close(id, close)); }
}
