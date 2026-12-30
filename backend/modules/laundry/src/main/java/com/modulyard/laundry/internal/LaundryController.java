package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;
import static com.modulyard.laundry.internal.LaundryStore.*;
import static com.modulyard.laundry.internal.LaundryTypes.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/laundry")
@Transactional
class LaundryController {

    record Hand(List<String> tags, boolean all) {}

    private final DSLContext db;
    private final LaundryStore store;
    private final LaundrySettings settings;
    private final Counter counter;
    private final Floor floor;
    private final LaundryMoney money;
    private final Rounds rounds;
    private final Linen linen;

    LaundryController(DSLContext db, LaundryStore store, LaundrySettings settings, Counter counter, Floor floor, LaundryMoney money, Rounds rounds, Linen linen) {
        this.db = db;
        this.store = store;
        this.settings = settings;
        this.counter = counter;
        this.floor = floor;
        this.money = money;
        this.rounds = rounds;
        this.linen = linen;
    }

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    Map<String, Object> settings() {
        Actor.current().require(SETTINGS);
        return with("values", settings.get(), "bookingKey", settings.bookingKey(), "company", company());
    }
    @PutMapping("/settings") void settings(@RequestBody LaundrySettings.Values v) { Actor.current().require(SETTINGS); settings.save(v); }
    @GetMapping("/rates") @Transactional(readOnly = true)
    List<Counter.Rate> rates() {
        if (!Actor.current().can(COUNTER)) Actor.current().require(MONEY);
        return counter.rates();
    }
    @GetMapping("/orders") @Transactional(readOnly = true)
    Map<String, Object> orders() {
        Actor.current().require(COUNTER);
        across(TICKET);
        return with("today", store.today(), "storageText", settings.get().storageText(), "orders", db.fetch("""
                SELECT t.id,t.number,t.state,t.promised_on AS "promisedOn",t.ready_on AS "readyOn",t.total,
                       t.piece_count AS "pieceCount",c.name AS customer,
                       (SELECT count(*)::int FROM laundry.piece p WHERE p.ticket_id = t.id AND p.missing AND NOT p.written_off) AS missing
                 FROM laundry.ticket t JOIN contacts.contact c ON c.id = t.contact_id WHERE t.state NOT IN ('OUT', 'CANCELLED')
                 ORDER BY t.promised_on,t.number LIMIT 250
                """).map(Rows::plain));
    }
    @PostMapping("/orders") Counter.Ticket take(@RequestBody Counter.Take form) { return counter.take(form); }
    @GetMapping("/orders/{id}") @Transactional(readOnly = true)
    Counter.Ticket order(@PathVariable UUID id) { Actor.current().require(COUNTER); return counter.read(store.get(TICKET, id), true); }
    @PostMapping("/orders/{id}/cancel") void cancelOrder(@PathVariable UUID id, @RequestBody Counter.Cancel form) { counter.cancel(id, form.reason()); }
    @PostMapping("/orders/{id}/hand-out")
    void hand(@PathVariable UUID id, @RequestBody Hand form) { counter.handOut(id, form.tags(), form.all(), COUNTER); }

    @GetMapping("/tags") @Transactional(readOnly = true)
    Floor.Tag tag(@RequestParam String tag) { return floor.tag(tag); }
    @PostMapping("/scan") Floor.Tag scan(@RequestBody Floor.Scan form) { return floor.scan(form); }
    @PostMapping("/pieces/{id}/photo") void piecePhoto(@PathVariable UUID id, @RequestParam("file") MultipartFile file) { floor.damagePhoto(id, file); }
    @GetMapping("/loads/{id}") @Transactional(readOnly = true)
    Map<String, Object> load(@PathVariable UUID id) { return floor.load(id); }
    @PostMapping("/loads") Made load(@RequestBody Floor.Start form) { return new Made(floor.load(form)); }
    @PostMapping("/loads/{id}/finish") Map<String, Object> finishLoad(@PathVariable UUID id, @RequestBody Floor.Temperature form) { return floor.finish(id, form.checkedHeat()); }

    @GetMapping("/cash") @Transactional(readOnly = true)
    List<Map<String, Object>> cash() {
        Actor.current().require(MONEY);
        return db.fetch("SELECT id,name FROM accounting.account WHERE kind = 'BANK' AND currency IS NULL AND archived_at IS NULL ORDER BY code").map(Rows::plain);
    }
    @PostMapping("/packages") Made sell(@RequestBody LaundryMoney.Package form) { return new Made(money.sell(form)); }
    @PostMapping("/claims") Made claim(@RequestBody LaundryMoney.OpenClaim form) { return new Made(money.claim(form)); }
    @PostMapping("/claims/{id}/decide") void decide(@PathVariable UUID id, @RequestBody LaundryMoney.Decide form) { money.decide(id, form); }

    @GetMapping("/windows") @Transactional(readOnly = true)
    List<Rounds.Window> windows(@RequestParam(required = false) LocalDate from) { Actor.current().require(COUNTER); return rounds.windows(from, false); }
    @GetMapping("/rounds") @Transactional(readOnly = true)
    Map<String, Object> rounds(@RequestParam(required = false) LocalDate day, @RequestParam(defaultValue = "false") boolean planned) {
        across(ROUND);
        across(STOP);
        return rounds.board(day, planned);
    }
    @PostMapping("/rounds") Made round(@RequestBody Rounds.Round form) { return new Made(rounds.round(form)); }
    @PostMapping("/stops") Made stop(@RequestBody Rounds.Visit form) { return new Made(rounds.visit(form, false)); }
    @PostMapping("/stops/{id}/assign") void assign(@PathVariable UUID id, @RequestBody Rounds.Assign form) { rounds.assign(id, form.roundId()); }
    @PostMapping("/stops/{id}/cancel") void cancel(@PathVariable UUID id) { rounds.cancel(id); }
    @PostMapping("/stops/{id}/finish") void finishStop(@PathVariable UUID id, @RequestBody Rounds.Finish form) { rounds.finish(id, form); }
    @PostMapping("/stops/{id}/photo") void proof(@PathVariable UUID id, @RequestParam("file") MultipartFile file) { rounds.photo(id, file); }

    @GetMapping("/linen/{id}") @Transactional(readOnly = true)
    Linen.Pocket linen(@PathVariable UUID id) { return linen.read(id); }
    @PostMapping("/linen") Made count(@RequestBody Linen.Count form) { return new Made(linen.count(form)); }
    @PostMapping("/linen/{id}/bill") Made bill(@PathVariable UUID id, @RequestBody Linen.Month form) { return new Made(linen.bill(id, form.month())); }

    private static void across(String type) {
        if (Actor.current().require(type + ".view") != Scope.ALL) throw Problem.notAllowed("This list needs access to all records of this kind.");
    }
}
