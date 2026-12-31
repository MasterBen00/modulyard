package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.*;
import static com.modulyard.storerooms.internal.StoreroomTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.storerooms.internal.StorageContracts.Contract;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Everything that people at the desk, on the floor and in the store do. */
@RestController
@RequestMapping("/api/storerooms")
@Transactional
class StoreroomsController {

    record Move(UUID roomId, LocalDate day) {}
    record Until(LocalDate until) {}
    record Rise(LocalDate day, BigDecimal price) {}
    record Finish(String inspection, List<StorageMoney.Deduction> deductions) {}
    record Second(String name, String email) {}
    record Person(String person) {}
    record Debt(String step, LocalDate on, String proof) {}
    record Back(UUID accountId) {}
    record Place(String place) {}
    record Note(String note) {}
    record Round(UUID floorId, String name, LocalDate dueOn, String note) {}
    record Stay(UUID room, String name, LocalDate from, LocalDate until, BigDecimal price) {}
    record Change(LocalDate from, BigDecimal price, LocalDate toldOn) {}
    record Pass(String person, String name, String code) {}
    record Moved(String kind, BigDecimal amount, LocalDate on) {}
    record Named(UUID id, String name) {}
    record Info(String state, LocalDate today, boolean blocked, List<Stay> stays, List<Change> changes, List<Pass> passes, List<LatePayers.Step> steps, List<Gate.Visit> visits, List<Kept.Goods> goods, List<Kept.Order> orders, List<Moved> deposits, List<Named> accounts,
                BigDecimal deposit, BigDecimal held, LocalDate noticeFrom, LocalDate riseFrom, String page, String secondName, String secondEmail, boolean canDesk, boolean canMoney, boolean canDebt, boolean canStore) {}
    record Task(UUID id, String name, UUID room, LocalDate dueOn, String note) {}
    record Waiting(UUID id, String name, String house, String size, String email, String phone, boolean offered) {}
    record Leaving(UUID id, String number, String customer, String room, LocalDate on, boolean arrives) {}
    record Desk(LocalDate today, int rooms, int taken, List<LatePayers.Late> late, List<Leaving> moves, List<Kept.Order> orders, List<Task> tasks, List<Waiting> waiting, boolean canMoney) {}

    private final DSLContext db;
    private final Records records;
    private final StorageContracts contracts;
    private final StorageMoney money;
    private final LatePayers late;
    private final Gate gate;
    private final Kept kept;
    private final Rooms rooms;
    private final Access access;
    private final History history;

    StoreroomsController(DSLContext db, Records records, StorageContracts contracts, StorageMoney money, LatePayers late, Gate gate, Kept kept, Rooms rooms, Access access, History history) {
        this.db = db;
        this.records = records;
        this.contracts = contracts;
        this.money = money;
        this.late = late;
        this.gate = gate;
        this.kept = kept;
        this.rooms = rooms;
        this.access = access;
        this.history = history;
    }

    /** The contract, locked, for somebody who may do this and may see it. */
    private Contract mine(UUID id, String permission) {
        Actor.current().require(permission);
        records.get(CONTRACT, id);
        contracts.serialize();
        return contracts.get(id, true);
    }
    private Rec seen(String type, UUID id, String permission) {
        Actor.current().require(permission);
        return records.get(type, id);
    }

    // ---- the desk

    @GetMapping("/plan")
    @Transactional(readOnly = true)
    Rooms.Plan plan(@RequestParam(required = false) UUID house, @RequestParam(required = false) LocalDate day) {
        Actor.current().require(ROOM + ".view");
        var plan = rooms.plan(house, day);
        boolean contracts = Actor.current().can(CONTRACT + ".view");
        var limit = contracts ? access.limit(CONTRACT + ".view") : null;
        if (contracts && limit.sql().isEmpty()) return plan;
        // Somebody who sees no contracts or only their own, such as a caretaker, sees that a room is taken and not by whom.
        var own = !contracts ? java.util.Set.<UUID>of() : new java.util.HashSet<>(db.fetch("SELECT t.id FROM storerooms.contract t WHERE true" + limit.sql(), limit.values().toArray()).getValues(0, UUID.class));
        return new Rooms.Plan(plan.houses(), plan.house(), plan.day(), plan.floors(), plan.rooms().stream().map(r -> r.contract() == null || own.contains(r.contract()) ? r
                : new Rooms.Place(r.id(), r.floor(), r.name(), r.kind(), r.size(), r.area(), r.price(), r.deposit(), r.features(), r.row(), r.column(), r.state(), null, null, null, r.until(), r.from())).toList());
    }

    @GetMapping("/desk")
    @Transactional(readOnly = true)
    Desk desk() {
        var limit = access.limit(CONTRACT + ".view");
        var actor = Actor.current();
        var today = contracts.today();
        var counts = db.fetchSingle("SELECT count(*)::int, count(*) FILTER (WHERE EXISTS (SELECT 1 FROM storerooms.stay s WHERE s.room_id = r.id AND " + StorageContracts.LIVE + "))::int FROM storerooms.room r WHERE r.archived_at IS NULL AND NOT r.out_of_use", today);
        var values = new java.util.ArrayList<Object>(List.of(today, today, today.plusDays(14), today, today.plusDays(14)));
        values.addAll(limit.values());
        var moves = db.fetch("""
                SELECT t.id, t.name, k.name, r.name, CASE WHEN t.starts_on >= ?::date THEN t.starts_on ELSE t.ends_on END, t.starts_on >= ?::date FROM storerooms.contract t JOIN contacts.contact k ON k.id = t.contact_id
                  JOIN LATERAL (SELECT s.room_id FROM storerooms.stay s WHERE s.contract_id = t.id AND s.live ORDER BY s.from_on DESC LIMIT 1) s ON true JOIN storerooms.room r ON r.id = s.room_id
                 WHERE t.state = 'ACTIVE' AND (t.ends_on <= ?::date OR t.starts_on BETWEEN ?::date AND ?::date)""" + limit.sql() + " ORDER BY 5, 2 LIMIT 100", values.toArray())
                .map(r -> new Leaving(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, Boolean.class)));
        var tasks = !actor.can(ROUND + ".view") ? List.<Task>of() : db.fetch("SELECT id, name, room_id, due_on, note FROM storerooms.round WHERE done_on IS NULL AND archived_at IS NULL AND due_on <= ?::date ORDER BY due_on, name LIMIT 200", today.plusDays(7))
                .map(r -> new Task(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, LocalDate.class), r.get(4, String.class)));
        var waiting = !actor.can(WAIT + ".view") ? List.<Waiting>of() : db.fetch("SELECT w.id, w.name, h.name, w.size, w.email, w.phone, w.offered_at IS NOT NULL FROM storerooms.waiting w JOIN storerooms.house h ON h.id = w.house_id WHERE w.archived_at IS NULL ORDER BY w.asked_at LIMIT 100")
                .map(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, Boolean.class)));
        return new Desk(today, counts.get(0, Integer.class), counts.get(1, Integer.class), actor.can(MONEY) || actor.can(DEBT) || actor.can(DESK) ? late.list(limit.sql(), limit.values()) : List.of(), moves, actor.can(ORDER + ".view") ? kept.orders(null) : List.of(), tasks, waiting, actor.can(MONEY));
    }

    // ---- contracts

    @PostMapping("/contracts")
    Map<String, UUID> start(@RequestBody StorageContracts.Start a) {
        Actor.current().require(DESK);
        if (a.contactId() == null) throw Problem.invalidField("contactId", "Choose a customer.");
        var c = contracts.start(a, a.contactId(), false, false);
        history.add(CONTRACT, c.id(), "rented at the desk");
        money.bill(c.id());
        return Map.of("id", c.id());
    }

    @GetMapping("/contracts/{id}")
    @Transactional(readOnly = true)
    Info info(@PathVariable UUID id) {
        records.get(CONTRACT, id);
        var actor = Actor.current();
        var c = contracts.get(id, false);
        var house = db.fetchSingle("SELECT rise_days FROM storerooms.house WHERE id = ?::uuid", c.house());
        var stays = db.fetch("SELECT r.id, r.name, s.from_on, s.until_on, s.price FROM storerooms.stay s JOIN storerooms.room r ON r.id = s.room_id WHERE s.contract_id = ?::uuid AND (s.live OR ? = 'EXPIRED') ORDER BY s.from_on", id, c.state())
                .map(r -> new Stay(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(4, BigDecimal.class)));
        var changes = db.fetch("SELECT starts_on, price, told_on FROM storerooms.price_change WHERE contract_id = ?::uuid ORDER BY starts_on", id).map(r -> new Change(r.get(0, LocalDate.class), r.get(1, BigDecimal.class), r.get(2, LocalDate.class)));
        boolean desk = actor.can(DESK);
        var passes = !desk ? List.<Pass>of() : db.fetch("SELECT p.person, p.code FROM storerooms.access_pass p WHERE p.contract_id = ?::uuid AND NOT p.disabled ORDER BY p.person", id)
                .map(r -> new Pass(r.get(0, String.class), "SECOND".equals(r.get(0)) ? c.secondName() : null, r.get(1, String.class)));
        var deposits = db.fetch("SELECT kind, amount, on_date FROM storerooms.deposit_move WHERE contract_id = ?::uuid ORDER BY on_date, id", id).map(r -> new Moved(r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, LocalDate.class)));
        var accounts = !actor.can(MONEY) ? List.<Named>of() : db.fetch("SELECT id, name FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code").map(r -> new Named(r.get(0, UUID.class), r.get(1, String.class)));
        var today = contracts.today();
        return new Info(c.state(), today, late.blocked(id), stays, changes, passes, late.steps(id), desk || actor.can(CARE) ? gate.visits(null, id) : List.of(), kept.goods(id), kept.orders(id), deposits, accounts, c.deposit(), c.held(),
                today.plusDays(c.noticeDays()), today.plusDays(house.get(0, Integer.class)), desk && !List.of("HELD", "EXPIRED").contains(c.state()) ? contracts.renterPage(c) : null, c.secondName(), c.secondEmail(), desk, actor.can(MONEY), actor.can(DEBT), actor.can(STORE));
    }

    @PostMapping("/contracts/{id}/move") void move(@PathVariable UUID id, @RequestBody Move m) {
        var c = mine(id, DESK);
        contracts.move(c, m.roomId(), m.day());
        history.add(CONTRACT, id, "moved to another room");
        money.bill(id);
    }
    @PostMapping("/contracts/{id}/notice") void notice(@PathVariable UUID id, @RequestBody Until u) {
        contracts.notice(mine(id, DESK), u.until());
        history.add(CONTRACT, id, "notice given");
        money.bill(id);
    }
    @PostMapping("/contracts/{id}/rise") void rise(@PathVariable UUID id, @RequestBody Rise r) {
        contracts.rise(mine(id, DESK), r.day(), r.price());
        history.add(CONTRACT, id, "told about a new price");
    }
    @PostMapping("/contracts/{id}/finish") void finish(@PathVariable UUID id, @RequestBody Finish f) {
        money.finish(mine(id, DESK), f.inspection(), f.deductions());
        rooms.offer();
    }
    @PostMapping("/contracts/{id}/second") void second(@PathVariable UUID id, @RequestBody Second s) {
        contracts.second(mine(id, DESK), s.name(), s.email());
        history.add(CONTRACT, id, "second person changed");
    }
    @PostMapping("/contracts/{id}/code") void code(@PathVariable UUID id, @RequestBody Person p) {
        contracts.renew(mine(id, DESK), p.person() == null ? "" : p.person());
        history.add(CONTRACT, id, "new access code");
    }
    @PostMapping("/contracts/{id}/debt") void debt(@PathVariable UUID id, @RequestBody Debt d) {
        late.act(mine(id, DEBT), d.step(), d.on(), d.proof());
        money.bill(id);
    }
    @PostMapping("/contracts/{id}/deposit") void deposit(@PathVariable UUID id, @RequestBody Back b) { money.giveBack(mine(id, MONEY), b.accountId()); }
    @PostMapping("/contracts/{id}/goods") Map<String, UUID> receive(@PathVariable UUID id, @RequestBody Kept.Receive r) { return Map.of("id", kept.receive(mine(id, STORE), r)); }

    @PostMapping("/run")
    Map<String, Integer> run() {
        access.all(MONEY);
        return Map.of("contracts", money.start());
    }

    // ---- the store and the floor

    @PostMapping("/goods/{id}/place") void place(@PathVariable UUID id, @RequestBody Place p) { seen(GOODS, id, STORE); kept.place(id, p.place()); }
    @PostMapping("/goods/{id}/order") Map<String, UUID> order(@PathVariable UUID id, @RequestBody Kept.Ask a) { seen(GOODS, id, STORE); return Map.of("id", kept.order(id, null, a)); }
    @PostMapping("/orders/{id}/done") void orderDone(@PathVariable UUID id) { seen(ORDER, id, STORE); kept.done(id); }
    @PostMapping("/orders/{id}/cancel") void orderCancel(@PathVariable UUID id) { seen(ORDER, id, STORE); kept.cancel(id); }
    @PostMapping("/rounds") Map<String, Integer> round(@RequestBody Round r) { Actor.current().require(CARE); return Map.of("rooms", rooms.round(r.floorId(), r.name(), r.dueOn(), r.note())); }
    @PostMapping("/rounds/{id}/done") void roundDone(@PathVariable UUID id, @RequestBody Note n) { seen(ROUND, id, CARE); rooms.done(id, n.note()); }
    @PostMapping("/waiting") Map<String, UUID> wait(@RequestBody Rooms.Wait w) { Actor.current().require(DESK); return Map.of("id", rooms.wait(w)); }
    @PostMapping("/waiting/{id}/remove") void unwait(@PathVariable UUID id) {
        seen(WAIT, id, DESK);
        db.execute("UPDATE storerooms.waiting SET archived_at = now() WHERE id = ?::uuid", id);
    }

    // ---- the gate

    @GetMapping("/houses/{id}/gate")
    @Transactional(readOnly = true)
    Map<String, Object> gate(@PathVariable UUID id) {
        seen(HOUSE, id, SETTINGS);
        return Map.of("key", gate.key(id), "path", "/api/open/storerooms/" + contracts.company() + "/gate/" + id, "visits", gate.visits(id, null), "page", contracts.bookingPage());
    }
    @PostMapping("/houses/{id}/gate") Map<String, String> renewGate(@PathVariable UUID id) {
        seen(HOUSE, id, SETTINGS);
        history.add(HOUSE, id, "new key for the gate");
        return Map.of("key", gate.renew(id));
    }
}
