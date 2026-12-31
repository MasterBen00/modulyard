package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.CONTRACT;

import com.modulyard.accounting.OnlinePayments;
import com.modulyard.accounting.RunningBills;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import com.modulyard.storerooms.internal.StorageContracts.Contract;
import com.modulyard.storerooms.internal.StorageContracts.Start;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Renting a room, the page of each renter, and the question of the gate. Nobody signs in here. */
@RestController
@RequestMapping("/api/open/storerooms/{company}")
class OpenStorage {

    record House(UUID id, String name, String address, String terms, String opens, String closes, int noticeDays, boolean pays, BigDecimal coverBasic, BigDecimal coverExtended) {}
    record Page(String company, String currency, LocalDate today, List<House> houses) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Rent(UUID roomId, LocalDate startsOn, String insurance, BigDecimal goodsValue, String name, String email, String phone, String secondName, String secondEmail, String terms, String signature, boolean agreed, UUID requestKey, String website) {}
    record Rented(String number, String state, OffsetDateTime until, BigDecimal first, String pay, String page) {}
    record Bill(String number, LocalDate due, BigDecimal total, BigDecimal open, boolean late) {}
    record Mine(String company, String currency, LocalDate today, String number, String state, String house, String address, String opens, String closes, String room, LocalDate start, LocalDate end, BigDecimal price, StoreroomsController.Change change, BigDecimal deposit, BigDecimal held,
                String insurance, BigDecimal goodsValue, String email, String phone, String secondName, String secondEmail, String code, boolean blocked, String terms, String signature, LocalDate noticeFrom, List<Bill> bills, BigDecimal toPay, boolean canPay, List<Kept.Goods> goods, List<Kept.Order> orders) {}
    record Details(String email, String phone) {}
    record Until(LocalDate until) {}
    record Second(String name, String email) {}
    record Url(String url) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Throttle throttle;
    private final StorageContracts contracts;
    private final StorageMoney money;
    private final LatePayers late;
    private final Rooms rooms;
    private final Kept kept;
    private final Gate gate;
    private final RunningBills bills;
    private final OnlinePayments online;
    private final Records records;
    private final Visitors visitors;
    private final History history;

    OpenStorage(DSLContext db, TransactionTemplate transaction, Company.Current companies, Throttle throttle, StorageContracts contracts, StorageMoney money, LatePayers late, Rooms rooms, Kept kept, Gate gate, RunningBills bills, OnlinePayments online, Records records, Visitors visitors, History history) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.throttle = throttle;
        this.contracts = contracts;
        this.money = money;
        this.late = late;
        this.rooms = rooms;
        this.kept = kept;
        this.gate = gate;
        this.bills = bills;
        this.online = online;
        this.records = records;
        this.visitors = visitors;
        this.history = history;
    }

    private <T> T work(UUID company, Supplier<T> work) {
        return transaction.execute(s -> {
            if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'storerooms' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
            return work.get();
        });
    }
    private <T> ResponseEntity<T> answer(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("storage page", request.getRemoteAddr(), 600);
        try (var ignored = Actor.enter(Actor.system(company))) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, work)); }
    }
    /** The page of the payment service is asked for after our own work is saved. */
    private Url pay(UUID company, HttpServletRequest request, Supplier<OnlinePayments.Ask> work) {
        throttle.use("storage pay", request.getRemoteAddr(), 30);
        try (var ignored = Actor.enter(Actor.system(company))) { return new Url(bills.start(work(company, work))); }
    }

    // ---- renting

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, HttpServletRequest request) {
        return answer(company, request, () -> {
            boolean pays = online.ready();
            var houses = db.fetch("SELECT id, name, address, terms, opens, closes, notice_days, pay_online, cover_basic, cover_extended FROM storerooms.house WHERE online AND terms IS NOT NULL AND archived_at IS NULL ORDER BY name")
                    .map(r -> new House(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, Integer.class), pays && r.get(7, Boolean.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class)));
            if (houses.isEmpty()) throw Problem.notFound();
            var c = companies.get();
            return new Page(c.name(), c.currencyCode(), c.today(), houses);
        });
    }
    private void online(UUID house) { if (house == null || !contracts.house(house).get("online", Boolean.class)) throw Problem.notFound(); }

    @GetMapping("/rooms")
    ResponseEntity<List<Rooms.Offer>> rooms(@PathVariable UUID company, @RequestParam UUID house, @RequestParam LocalDate from, HttpServletRequest request) {
        return answer(company, request, () -> { online(house); return rooms.offers(house, from); });
    }

    @PostMapping("/rent")
    ResponseEntity<Rented> rent(@PathVariable UUID company, @RequestBody Rent r, HttpServletRequest request) {
        if (r.website() != null && !r.website().isBlank()) return ResponseEntity.ok(new Rented("STC-0", "HELD", null, null, null, null));
        throttle.use("storage rent", request.getRemoteAddr(), 10);
        return answer(company, request, () -> {
            Visitors.check(r.name(), r.email());
            if (r.roomId() == null) throw Problem.invalidField("roomId", "Choose a room.");
            var house = contracts.house(contracts.room(r.roomId(), false).house());
            var contact = visitors.customer(r.name(), r.email(), r.phone(), "rented a storage room online");
            boolean pays = house.get("pay_online", Boolean.class) && online.ready();
            var c = contracts.start(new Start(r.roomId(), contact, r.startsOn(), null, null, null, null, null, r.insurance(), r.goodsValue(), r.name(), r.email(), r.phone(), r.secondName(), r.secondEmail(), r.terms(), r.signature(), r.agreed(), r.requestKey()), contact, true, pays);
            if (c.state().equals("HELD")) {
                bills.open(CONTRACT, c.id(), c.contact(), c.number(), null);
                history.add(CONTRACT, c.id(), "reserved online");
            }
            return rented(c);
        });
    }
    private Rented rented(Contract c) {
        boolean waits = c.state().equals("HELD");
        return new Rented(c.number(), c.state(), c.expires(), waits ? c.deposit().add(money.first(c)) : null, waits && c.paidHold() ? "/rent/" + requestKey(c) + "/pay" : null, c.state().equals("ACTIVE") ? contracts.renterPage(c) : null);
    }
    private String requestKey(Contract c) { return db.fetchSingle("SELECT request_key::text FROM storerooms.contract WHERE id = ?::uuid", c.id()).get(0, String.class); }
    /** Only the browser that asked for the room knows this key. */
    private Contract asked(UUID request) {
        return contracts.get(db.fetchOptional("SELECT id FROM storerooms.contract WHERE request_key = ?::uuid", request).orElseThrow(Problem::notFound).get(0, UUID.class), false);
    }

    @GetMapping("/rent/{key}")
    ResponseEntity<Rented> rented(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return answer(company, request, () -> {
            var c = asked(key);
            if (c.state().equals("HELD") && c.paidHold()) online.ask(bills.key(), db.fetchSingle("SELECT id FROM accounting.running_bill WHERE record_type = ? AND record_id = ?::uuid", CONTRACT, c.id()).get(0, UUID.class));
            return rented(c);
        });
    }
    @PostMapping("/rent/{key}/pay")
    Url payRent(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return pay(company, request, () -> {
            contracts.serialize();
            var c = asked(key);
            if (!c.state().equals("HELD") || !c.paidHold()) throw Problem.conflict("There is nothing to pay here.");
            if (!c.expires().isAfter(OffsetDateTime.now())) throw Problem.conflict("This reservation has ended. Please start again.");
            contracts.keep(c);
            return bills.ask(CONTRACT, records.get(CONTRACT, c.id()), null, contracts.bookingPage() + "?rented=" + key);
        });
    }
    /** From the link in the mail, so the address is really theirs. */
    @PostMapping("/confirm/{key}")
    ResponseEntity<Rented> confirm(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return answer(company, request, () -> {
            contracts.serialize();
            var c = contracts.get(db.fetchOptional("SELECT id FROM storerooms.contract WHERE key = ?::uuid AND NOT paid_hold", key).orElseThrow(Problem::notFound).get(0, UUID.class), true);
            if (c.state().equals("ACTIVE")) return rented(c);
            c = contracts.activate(c);
            history.add(CONTRACT, c.id(), "confirmed by mail");
            money.bill(c.id());
            return rented(c);
        });
    }
    @PostMapping("/waiting")
    ResponseEntity<Void> wait(@PathVariable UUID company, @RequestBody Rooms.Wait w, HttpServletRequest request) {
        throttle.use("storage waiting", request.getRemoteAddr(), 10);
        answer(company, request, () -> { online(w.houseId()); return rooms.wait(w); });
        return ResponseEntity.noContent().build();
    }

    // ---- the page of a renter

    private Contract locked(UUID key) {
        contracts.serialize();
        return contracts.get(contracts.byKey(key).id(), true);
    }

    @GetMapping("/mine/{key}")
    ResponseEntity<Mine> mine(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return answer(company, request, () -> {
            var c = contracts.byKey(key);
            var h = db.fetchSingle("SELECT name, address, opens, closes FROM storerooms.house WHERE id = ?::uuid", c.house());
            var today = contracts.today();
            var stay = db.fetchSingle("SELECT r.name, s.from_on, s.price FROM storerooms.stay s JOIN storerooms.room r ON r.id = s.room_id WHERE s.contract_id = ?::uuid AND s.live ORDER BY s.from_on DESC LIMIT 1", c.id());
            var changes = db.fetch("SELECT starts_on, price, told_on FROM storerooms.price_change WHERE contract_id = ?::uuid AND starts_on >= ?::date ORDER BY starts_on", c.id(), stay.get(1)).map(r -> new StoreroomsController.Change(r.get(0, LocalDate.class), r.get(1, BigDecimal.class), r.get(2, LocalDate.class)));
            var price = changes.stream().filter(x -> !x.from().isAfter(today)).reduce((a, b) -> b).map(StoreroomsController.Change::price).orElse(stay.get(2, BigDecimal.class));
            var open = db.fetch("""
                    SELECT i.number, i.due_on, i.total, i.balance FROM accounting.invoice i WHERE i.kind <> 'CREDIT' AND i.state IN ('OPEN', 'PAID') AND i.archived_at IS NULL
                       AND i.id IN (SELECT l.invoice_id FROM accounting.running_charge l JOIN accounting.running_bill b ON b.id = l.bill_id WHERE b.record_type = ? AND b.record_id = ?::uuid) ORDER BY i.date DESC, i.id DESC LIMIT 60""", CONTRACT, c.id())
                    .map(r -> new Bill(r.get(0, String.class), r.get(1, LocalDate.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(3, BigDecimal.class).signum() > 0 && r.get(1, LocalDate.class).isBefore(today)));
            var rec = records.get(CONTRACT, c.id());
            var left = money.worth(rec).subtract(bills.paid(CONTRACT, c.id())).max(BigDecimal.ZERO);
            boolean active = c.state().equals("ACTIVE"), blocked = late.blocked(c.id());
            return new Mine(companies.get().name(), companies.get().currencyCode(), today, c.number(), c.state(), h.get(0, String.class), h.get(1, String.class), h.get(2, String.class), h.get(3, String.class), stay.get(0, String.class), c.start(), c.end(), price, changes.stream().filter(x -> x.from().isAfter(today)).findFirst().orElse(null),
                    c.deposit(), c.held(), c.insurance(), c.goodsValue(), c.email(), c.phone(), c.secondName(), c.secondEmail(), active && !blocked ? contracts.primaryCode(c) : null, active && blocked, c.terms(), c.signature(), today.plusDays(c.noticeDays()), open, left, bills.payable(CONTRACT, rec, null) != null, kept.goods(c.id()), kept.orders(c.id()));
        });
    }
    @PostMapping("/mine/{key}/pay")
    Url payMine(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return pay(company, request, () -> { var c = contracts.byKey(key); return bills.ask(CONTRACT, records.get(CONTRACT, c.id()), null, contracts.renterPage(c)); });
    }
    @PostMapping("/mine/{key}/notice")
    ResponseEntity<Boolean> notice(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Until u, HttpServletRequest request) {
        return answer(company, request, () -> {
            var c = locked(key);
            contracts.notice(c, u.until());
            history.add(CONTRACT, c.id(), "notice given by the customer");
            contracts.mail(c.email(), "We have your notice", "Your rental " + c.number() + " ends on " + companies.get().date(u.until()) + ". Please empty the room before this day.");
            money.bill(c.id());
            return true;
        });
    }
    @PostMapping("/mine/{key}/details")
    ResponseEntity<Boolean> details(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Details d, HttpServletRequest request) {
        return answer(company, request, () -> {
            var c = locked(key);
            contracts.active(c);
            Visitors.check(c.number(), d.email());
            var email = Visitors.text(d.email(), 200);
            db.execute("UPDATE storerooms.contract SET email = ?, phone = ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid", email, StorageContracts.optional(d.phone(), 40), c.id());
            history.add(CONTRACT, c.id(), "details changed by the customer");
            if (c.email() != null && !c.email().equalsIgnoreCase(email)) contracts.mail(c.email(), "Your storage details changed", "The email address for " + c.number() + " was changed. If this was not you, please call us.");
            return true;
        });
    }
    @PostMapping("/mine/{key}/second")
    ResponseEntity<Boolean> second(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Second s, HttpServletRequest request) {
        return answer(company, request, () -> { var c = locked(key); contracts.second(c, s.name(), s.email()); history.add(CONTRACT, c.id(), "second person changed by the customer"); return true; });
    }
    @PostMapping("/mine/{key}/goods/{goods}")
    ResponseEntity<Boolean> order(@PathVariable UUID company, @PathVariable UUID key, @PathVariable UUID goods, @RequestBody Kept.Ask a, HttpServletRequest request) {
        return answer(company, request, () -> { kept.order(goods, locked(key).id(), a); return true; });
    }

    // ---- the gate

    @PostMapping("/gate/{house}")
    ResponseEntity<Gate.Answer> gate(@PathVariable UUID company, @PathVariable UUID house, @RequestBody Gate.Question q, HttpServletRequest request) {
        throttle.use("storage gate", request.getRemoteAddr() + house, 1200);
        return answer(company, request, () -> gate.ask(house, q));
    }
}
