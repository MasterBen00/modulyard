package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Paper;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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

/** What the screens of rental need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/rental")
class RentalController {

    record Until(LocalDate endDate, String endTime) {}
    record Signer(String signer) {}
    record Why(String reason) {}
    record Content(String content) {}
    record Id(UUID id) {}
    record Line(UUID id, UUID item, UUID unit, String text, int quantity, boolean kit, boolean free, boolean buy, OffsetDateTime from, OffsetDateTime to, OffsetDateTime out, OffsetDateTime back, Readings.Shown meter) {}
    record Pic(UUID id, String kind, String about) {}
    record Given(UUID id, String kind, OffsetDateTime at, String person, List<Pic> pictures) {}
    record Case(UUID id, String name, String state, BigDecimal amount) {}
    /** @param late whether something is out after its time */
    record View(List<Line> lines, List<String> missing, List<Handovers.Asked> checksOut, List<Handovers.Asked> checksBack, boolean photos, String signer, List<Given> handovers, List<Case> damages, boolean late, boolean canWork, boolean canPay, boolean canCharge, boolean canBill, List<Items.Place> branches, UUID endsIn) {}
    record Taken(UUID id, UUID contract, String number, String customer, String state, UUID block, int quantity, OffsetDateTime from, OffsetDateTime to, OffsetDateTime until) {}
    record Row(UUID item, UUID unit, String name, String state, Integer pieces, List<Taken> taken, String branch) {}
    record Calendar(LocalDate from, int days, String timeZone, OffsetDateTime starts, List<OffsetDateTime> daysStart, List<Row> rows, boolean more) {}
    record Offer(BigDecimal price, List<Charges.Step> steps, long free, BigDecimal deposit, List<Items.Place> branches) {}

    private final Records records;
    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final FileContents files;
    private final Paper paper;
    private final Items items;
    private final Contracts contracts;
    private final Readings readings;
    private final ContractPaper contractPaper;
    private final Handovers handovers;
    private final Money money;
    private final Settings settings;
    private final Access access;

    RentalController(Readings readings, Records records, DSLContext db, TransactionTemplate transaction, Company.Current companies, FileContents files, Paper paper, Items items, Contracts contracts, ContractPaper contractPaper, Handovers handovers, Money money, Settings settings, Access access) {
        this.records = records;
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.files = files;
        this.paper = paper;
        this.items = items;
        this.contracts = contracts;
        this.readings = readings;
        this.contractPaper = contractPaper;
        this.handovers = handovers;
        this.money = money;
        this.settings = settings;
        this.access = access;
    }

    private <T> T read(String type, UUID id, Function<Rec, T> work) { return transaction.execute(t -> work.apply(records.get(type, id))); }
    private void change(String permission, UUID contract, Consumer<Rec> work) {
        if (permission != null) Actor.current().require(permission);
        transaction.executeWithoutResult(t -> {
            var r = records.lock(CONTRACT, contract);
            access.edit(CONTRACT, r);
            work.accept(r);
        });
    }

    // ---- codes on the things themselves

    /** @param contract who has it now, or gets it next; null when nobody does or when it is not for your eyes */
    record Scanned(UUID unit, UUID item, String text, String state, UUID contract) {}

    /** Finds a unit by its number or serial number, whatever a label or scanner writes. */
    @GetMapping("/scan")
    Scanned scan(@RequestParam String code) {
        var limit = access.limit(CONTRACT + ".view");
        return transaction.execute(t -> {
            var text = code.strip();
            var unit = db.fetch("SELECT u.id, u.item_id, i.name || ', ' || u.name, u.state FROM rental.unit u JOIN rental.item i ON i.id = u.item_id WHERE u.archived_at IS NULL AND (lower(u.name) = lower(?) OR lower(u.serial) = lower(?)) ORDER BY lower(u.name) = lower(?) DESC, u.id LIMIT 1", text, text, text);
            if (unit.isEmpty()) throw Problem.conflict("Nothing has the code " + (text.length() > 60 ? text.substring(0, 60) + "…" : text) + ".");
            var values = new java.util.ArrayList<Object>(List.of(unit.getFirst().get(0, UUID.class)));
            values.addAll(limit.values());
            var contract = db.fetchOne("SELECT t.id FROM rental.hire h JOIN rental.contract t ON t.id = h.contract_id WHERE h.unit_id = ?::uuid AND h.back_at IS NULL AND t.state IN ('OUT', 'RESERVED', 'WAITING')" + limit.sql() + " ORDER BY h.out_at IS NULL, h.starts_at LIMIT 1", values.toArray());
            var u = unit.getFirst();
            return new Scanned(u.get(0, UUID.class), u.get(1, UUID.class), u.get(2, String.class), u.get(3, String.class), contract == null ? null : contract.get(0, UUID.class));
        });
    }

    // ---- one contract

    @GetMapping("/contracts/{id}")
    View view(@PathVariable UUID id) {
        return read(CONTRACT, id, r -> {
            var hires = contracts.hires(id);
            var real = hires.stream().filter(h -> !h.kit()).toList();
            var me = Actor.current();
            boolean edit = me.can(CONTRACT + ".edit") && !r.archived();
            var signed = db.fetchOne("SELECT signer FROM rental.signed WHERE contract_id = ?::uuid AND void_at IS NULL", id);
            var pictures = db.resultQuery("SELECT id, kind, about, handover_id FROM rental.picture WHERE contract_id = ?::uuid AND handover_id IS NOT NULL ORDER BY made_at, id", id).fetchGroups(p -> p.get(3, UUID.class), p -> new Pic(p.get(0, UUID.class), p.get(1, String.class), p.get(2, String.class)));
            var given = db.resultQuery("SELECT id, kind, at, person FROM rental.handover WHERE contract_id = ?::uuid ORDER BY at, id", id).fetch(h -> new Given(h.get(0, UUID.class), h.get(1, String.class), h.get(2, OffsetDateTime.class), h.get(3, String.class), pictures.getOrDefault(h.get(0, UUID.class), List.of())));
            var cases = db.resultQuery("SELECT id, name, state, amount FROM rental.damage WHERE contract_id = ?::uuid AND archived_at IS NULL ORDER BY id", id).fetch(d -> new Case(d.get(0, UUID.class), d.get(1, String.class), d.get(2, String.class), d.get(3, BigDecimal.class)));
            boolean photos = db.fetchOne("SELECT 1 FROM rental.hire h JOIN rental.item i ON i.id = h.item_id WHERE h.contract_id = ?::uuid AND i.photos LIMIT 1", id) != null;
            return new View(hires.stream().map(h -> new Line(h.id(), h.item(), h.unit(), h.text(), h.quantity(), h.kit(), h.terms().free(), h.terms().buyPrice() != null && h.partOf() == null, Contracts.utc(h.from()), Contracts.utc(h.to()), h.out() == null ? null : Contracts.utc(h.out()), h.back() == null ? null : Contracts.utc(h.back()), readings.shown(h))).toList(),
                    List.of("QUOTE", "WAITING").contains(r.text("state")) ? contracts.missing(id) : List.of(), handovers.asked(real, "OUT"), handovers.asked(real, "BACK"), photos, signed == null ? null : signed.get(0, String.class), given, cases,
                    real.stream().anyMatch(h -> h.out() != null && h.back() == null && LateFee.late(h.terms().grace(), h.to(), ZonedDateTime.now())), edit && me.can(Handovers.WORK), edit && me.can(Money.PAY), edit && me.can(Money.CHARGE), !r.archived() && me.can(Money.BILL), r.link("branchId") == null ? List.of() : items.branches(), Contracts.end(r));
        });
    }

    /** The signed contract as it was signed, or the quote as it is now. */
    @GetMapping("/contracts/{id}/paper")
    ResponseEntity<byte[]> print(@PathVariable UUID id) {
        record Page(String html, String name) {}
        var page = read(CONTRACT, id, r -> {
            var signed = db.fetchOne("SELECT page FROM rental.signed WHERE contract_id = ?::uuid AND void_at IS NULL", id);
            return new Page(signed != null ? signed.get(0, String.class) : contractPaper.make(r, contracts.hires(id), null), r.text("number"));
        });
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore()).header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(page.name() + ".pdf", StandardCharsets.UTF_8).build().toString()).body(paper.pdf(page.html()));
    }

    @PostMapping("/contracts/{id}/sign") void sign(@PathVariable UUID id, @RequestBody Signer s) { change(Handovers.WORK, id, r -> contracts.sign(r, s.signer())); }
    @PostMapping("/contracts/{id}/until") void until(@PathVariable UUID id, @RequestBody Until u) { change(null, id, r -> contracts.times(r, u.endDate(), u.endTime())); }
    @PostMapping("/contracts/{id}/out") void out(@PathVariable UUID id, @RequestBody Handovers.Handover h) { handovers.out(id, h); }
    @PostMapping("/contracts/{id}/back") void back(@PathVariable UUID id, @RequestBody Handovers.Handover h) { handovers.back(id, h); }
    record Buy(UUID hire, BigDecimal pay) {}

    /** What it would cost now. It does the real thing and then forgets it, so both always give the same amount. */
    @GetMapping("/contracts/{id}/buy/{hire}") Handovers.Purchase price(@PathVariable UUID id, @PathVariable UUID hire) {
        Actor.current().require(Money.CHARGE);
        return transaction.execute(t -> {
            t.setRollbackOnly();
            return handovers.buy(id, hire);
        });
    }
    @PostMapping("/contracts/{id}/buy") void buy(@PathVariable UUID id, @RequestBody Buy ask) {
        Actor.current().require(Money.CHARGE);
        transaction.executeWithoutResult(t -> {
            var done = handovers.buy(id, ask.hire());
            if (ask.pay() == null || done.pay().compareTo(ask.pay()) != 0) throw Problem.conflict("The amount is different now. Look at it again.");
        });
    }
    @PostMapping("/contracts/{id}/swap") void swap(@PathVariable UUID id, @RequestBody Handovers.Swap s) { handovers.swap(id, s); }

    // ---- money

    @GetMapping("/contracts/{id}/money") Money.Overview money(@PathVariable UUID id) { return read(CONTRACT, id, money::overview); }
    @PostMapping("/contracts/{id}/deposit/receive") void receive(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.PAY, id, r -> money.receive(r, p)); }
    @PostMapping("/contracts/{id}/deposit/return") void giveBack(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.PAY, id, r -> money.giveBack(r, p)); }
    @PostMapping("/contracts/{id}/deposit/keep") void keep(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.CHARGE, id, r -> money.keep(r, p)); }
    @PostMapping("/contracts/{id}/payments") void pay(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.PAY, id, r -> money.pay(r, p)); }
    @PostMapping("/contracts/{id}/refunds") void refund(@PathVariable UUID id, @RequestBody Money.Pay p) { change(Money.PAY, id, r -> money.refund(r, p)); }
    @PostMapping("/contracts/{id}/charges") void charge(@PathVariable UUID id, @RequestBody Money.Extra e) { change(Money.CHARGE, id, r -> money.extra(r, e)); }
    @PostMapping("/contracts/{id}/charges/{charge}/undo") void undo(@PathVariable UUID id, @PathVariable UUID charge, @RequestBody Why w) { change(Money.CHARGE, id, r -> money.undo(r, charge, w.reason())); }
    /** @return the new draft, or null when the charges cancelled each other out */
    @PostMapping("/contracts/{id}/invoice")
    Id bill(@PathVariable UUID id) {
        Actor.current().require(Money.BILL);
        return new Id(transaction.execute(t -> {
            var r = records.lock(CONTRACT, id);
            if (r.archived()) throw Problem.conflict("Restore this rental before invoicing it.");
            if (Actor.current().can(CONTRACT + ".edit")) access.edit(CONTRACT, r);
            return money.bill(r);
        }));
    }

    // ---- pictures

    @GetMapping("/damages/{id}/pictures")
    List<Pic> pictures(@PathVariable UUID id) { return read(DAMAGE, id, d -> db.resultQuery("SELECT id, kind, about FROM rental.picture WHERE damage_id = ?::uuid ORDER BY made_at, id", id).fetch(p -> new Pic(p.get(0, UUID.class), p.get(1, String.class), p.get(2, String.class)))); }
    @PostMapping("/damages/{id}/pictures") void addPicture(@PathVariable UUID id, @RequestBody Content c) { handovers.picture(id, c.content()); }

    @GetMapping("/pictures/{id}")
    ResponseEntity<InputStreamResource> picture(@PathVariable UUID id) {
        var type = transaction.execute(t -> {
            var p = db.fetchOne("SELECT contract_id, content_type FROM rental.picture WHERE id = ?::uuid", id);
            if (p == null) throw Problem.notFound();
            records.get(CONTRACT, p.get(0, UUID.class));
            return p.get(1, String.class);
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type)).cacheControl(CacheControl.noStore()).header("Content-Security-Policy", "default-src 'none'").body(new InputStreamResource(files.open(Actor.current().requireCompany(), id)));
    }

    // ---- what is free

    @GetMapping("/offer")
    Offer offer(@RequestParam UUID item, @RequestParam LocalDate startDate, @RequestParam String startTime, @RequestParam LocalDate endDate, @RequestParam String endTime, @RequestParam(required = false) UUID branch) {
        Actor.current().require(CONTRACT + ".view");
        return read(ITEM, item, r -> {
            if (!Terms.clock(startTime) || !Terms.clock(endTime)) throw Problem.invalid("Enter a time such as 09:00.");
            var zone = companies.get().timeZone();
            var from = Contracts.at(startDate, startTime, zone);
            var to = Contracts.at(endDate, endTime, zone);
            if (!to.isAfter(from)) throw Problem.invalidField("endDate", "The end has to be after the start.");
            if (ChronoUnit.DAYS.between(from, to) >= Pricing.MOST_DAYS) throw Problem.invalidField("endDate", "Use at most 5 years.");
            var i = items.get(item);
            var blocks = items.terms(i, false).blocks(from, to);
            return new Offer(blocks == null ? null : contracts.round(Pricing.total(blocks)), blocks == null ? List.of() : Contracts.steps(blocks), contracts.count(i, from, to, branch, branch), i.deposit(), items.branches());
        });
    }

    @GetMapping("/calendar")
    Calendar calendar(@RequestParam LocalDate from, @RequestParam(defaultValue = "14") int days, @RequestParam(required = false) UUID item, @RequestParam(defaultValue = "0") int page) {
        Actor.current().require(CONTRACT + ".view");
        if (days < 1 || days > 62) throw Problem.invalid("Show 1 to 62 days.");
        return transaction.execute(t -> {
            var zone = companies.get().timeZone();
            var starts = java.util.stream.IntStream.rangeClosed(0, days).mapToObj(d -> Contracts.utc(from.plusDays(d).atStartOfDay(zone))).toList();
            var names = db.fetch("""
                    SELECT i.id, u.id, coalesce(u.name, i.name), u.state, CASE WHEN i.kind = 'COUNTED' THEN i.stock - i.held END, i.name, b.name FROM rental.item i LEFT JOIN rental.unit u ON u.item_id = i.id AND u.archived_at IS NULL AND u.state <> 'RETIRED' LEFT JOIN platform.branch b ON b.id = u.branch_id
                     WHERE i.archived_at IS NULL AND (i.kind = 'COUNTED' OR u.id IS NOT NULL) AND (?::uuid IS NULL OR i.id = ?::uuid) ORDER BY i.name, i.id, u.name LIMIT 101 OFFSET ?""", item, item, Math.max(0, page) * 100);
            var ids = names.stream().map(n -> n.get(0, UUID.class)).distinct().toArray(UUID[]::new);
            // Whoever may not open a rental sees that the time is taken, and nothing about whose it is.
            var limit = access.limit(CONTRACT + ".view");
            var values = new java.util.ArrayList<Object>(limit.values());
            values.addAll(List.of(ids, starts.getLast(), starts.getFirst()));
            var taken = db.resultQuery("SELECT k.item_id, k.unit_id, k.id, t.id, t.number, p.name, t.state, k.block_id, k.quantity, k.starts_at, k.ends_at, upper(k.during), b.name FROM rental.taken k LEFT JOIN rental.contract t ON t.id = k.contract_id" + limit.sql()
                    + " LEFT JOIN contacts.contact p ON p.id = t.contact_id LEFT JOIN rental.block b ON b.id = k.block_id WHERE k.item_id = ANY(?::uuid[]) AND k.starts_at < ?::timestamptz AND (upper(k.during) IS NULL OR upper(k.during) > ?::timestamptz) ORDER BY k.starts_at LIMIT 5000", values.toArray()).fetch();
            var rows = names.stream().limit(100).map(n -> new Row(n.get(0, UUID.class), n.get(1, UUID.class), n.get(1) == null ? n.get(2, String.class) : n.get(5, String.class) + ", " + n.get(2, String.class), n.get(3, String.class), n.get(4, Integer.class),
                    taken.stream().filter(k -> k.get(0).equals(n.get(0)) && java.util.Objects.equals(k.get(1), n.get(1))).map(k -> new Taken(k.get(2, UUID.class), k.get(3, UUID.class), k.get(7) != null ? k.get(12, String.class) : k.get(4) == null ? "Rented" : k.get(4, String.class), k.get(5, String.class), k.get(6, String.class), k.get(7, UUID.class), k.get(8, Integer.class),
                            k.get(9, OffsetDateTime.class), k.get(10, OffsetDateTime.class), k.get(11, OffsetDateTime.class))).toList(), n.get(6, String.class))).toList();
            return new Calendar(from, days, zone.getId(), starts.getFirst(), starts, rows, names.size() > 100);
        });
    }

    // ---- settings

    @GetMapping("/settings")
    Settings.Values settings() {
        Actor.current().require(RentalTypes.SETTINGS);
        return transaction.execute(t -> settings.get());
    }
    @PutMapping("/settings")
    void saveSettings(@RequestBody Settings.Values v) {
        Actor.current().require(RentalTypes.SETTINGS);
        transaction.executeWithoutResult(t -> settings.save(v));
    }
}
