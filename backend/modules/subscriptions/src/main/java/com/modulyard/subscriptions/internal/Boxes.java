package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.internal.Store.Sub;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Goods that go to a customer again and again. The price of the plan pays for them, so a box makes no invoice.
 * With the stock module every box is a delivery there; without it somebody ticks the box off.
 */
@Component
class Boxes implements Daily, Jobs.Handler<Boxes.Due> {

    record Due(UUID subscription) {}
    /** @param lead days before the day that the box is made ready */
    record Rhythm(int every, String unit, int lead) {
        /** The first day after another one, counted from the anchor, so that a 31st comes back after a short month. */
        LocalDate after(LocalDate anchor, LocalDate day) {
            int n = 0;
            while (!Pricing.start(anchor, unit, every, n).isAfter(day)) n++;
            return Pricing.start(anchor, unit, every, n);
        }
        String text() { return every == 1 ? "every " + unit.toLowerCase() : "every " + every + " " + unit.toLowerCase() + "s"; }
    }
    record Content(UUID item, String name, String unit, BigDecimal quantity) {}
    record Box(UUID id, int number, LocalDate dueOn, String contents, String state, LocalDate sentOn, String documentType, UUID documentId) {}
    /** @param nextOn or null before the first morning; @param waits why no box goes out now, or null; @param following the day after the next one */
    record View(String rhythm, List<Content> goods, LocalDate nextOn, LocalDate following, LocalDate earliest, String sendTo, String waits, List<Box> boxes, boolean canRun) {}

    /** After a longer break the days are counted anew, so that two boxes do not come shortly after each other. */
    private static final int LATE = 7;
    private static final int AHEAD = 180;

    private final DSLContext db;
    private final Jobs jobs;
    private final Life life;
    private final Store store;
    private final Messages messages;
    private final Notifications notifications;
    private final ObjectProvider<Goods> goods;
    private final Company.Current companies;
    private final TransactionTemplate transaction;

    Boxes(DSLContext db, Jobs jobs, Life life, Store store, Messages messages, Notifications notifications, ObjectProvider<Goods> goods, Company.Current companies, TransactionTemplate transaction) {
        this.db = db;
        this.jobs = jobs;
        this.life = life;
        this.store = store;
        this.messages = messages;
        this.notifications = notifications;
        this.goods = goods;
        this.companies = companies;
        this.transaction = transaction;
    }

    // ---- what is in it

    static void check(Draft d, String field, com.modulyard.catalogue.ItemLookup items) {
        var seen = new HashSet<Object>();
        var lines = d.lines(field);
        for (int i = 0; i < lines.size(); i++) {
            if (!(lines.get(i).get("itemId") instanceof UUID item)) continue;
            if (!items.get(item).stocked()) d.problem(field + "." + i + ".itemId", "Choose an item that is goods.");
            else if (!seen.add(item)) d.problem(field + "." + i + ".itemId", "This is there twice.");
            if (lines.get(i).get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem(field + "." + i + ".quantity", "Enter more than 0.");
        }
    }

    Rhythm rhythm(Sub s) {
        return db.resultQuery("SELECT box_every, box_unit, box_lead FROM subscriptions.plan WHERE id = ?::uuid AND box_every IS NOT NULL", s.main().plan().id()).fetchOne(r -> new Rhythm(r.get(0, Integer.class), r.get(1, String.class), r.get(2, Integer.class)));
    }

    /** What the customer chose, or else what the plan says. For a price per person everybody gets it. */
    List<Content> contents(Sub s) {
        var times = BigDecimal.valueOf(s.main().price().person() ? s.main().quantity() : 1);
        Function<String, List<Content>> read = table -> db.resultQuery("SELECT g.item_id, i.name, u.symbol, g.quantity FROM subscriptions." + table + " g JOIN catalogue.item i ON i.id = g.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE g.parent_id = ?::uuid ORDER BY g.position", table.equals("own_goods") ? s.id() : s.main().plan().id())
                .fetch(r -> new Content(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class).multiply(times).stripTrailingZeros()));
        var own = read.apply("own_goods");
        return own.isEmpty() ? read.apply("plan_goods") : own;
    }

    private LocalDate[] days(UUID id) { return db.fetchSingle("SELECT box_anchor, next_box_on FROM subscriptions.subscription WHERE id = ?::uuid", id).map(r -> new LocalDate[] {r.get(0, LocalDate.class), r.get(1, LocalDate.class)}); }

    private String sendTo(UUID id) { return db.fetchSingle("SELECT send_to FROM subscriptions.subscription WHERE id = ?::uuid", id).get(0, String.class); }

    private void next(Sub s, LocalDate anchor, LocalDate on, String what) {
        db.execute("UPDATE subscriptions.subscription SET box_anchor = ?::date WHERE id = ?::uuid", anchor, s.id());
        store.set(s, Map.of("nextBoxOn", on), what);
    }

    /** Why no box goes out, or null. */
    private String waits(Sub s, LocalDate on) {
        if (s.test()) return "This is only a test.";
        if (s.is("TRIAL")) return "Boxes begin after the free trial.";
        if (!s.is("ACTIVE")) return "The subscription is not running.";
        if (s.unpaid()) return "A payment is late. The next box goes out after it is paid.";
        if (!s.atEnd().equals("RENEW") && on != null && s.nextOn() != null && !on.isBefore(s.nextOn())) return "The subscription stops before the next box.";
        return null;
    }

    // ---- every morning

    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("""
                SELECT s.id FROM subscriptions.subscription s JOIN subscriptions.plan p ON p.id = s.plan_id
                 WHERE NOT s.test AND s.archived_at IS NULL AND s.state = 'ACTIVE' AND p.box_every IS NOT NULL AND (s.next_box_on IS NULL OR s.next_box_on - p.box_lead <= ?::date)""", today).getValues(0, UUID.class)) jobs.add(kind(), new Due(id));
    }

    @Override public String kind() { return "subscriptions.box"; }
    @Override public Class<Due> payloadType() { return Due.class; }

    @Override
    public void run(Due due) {
        try {
            transaction.executeWithoutResult(t -> look(life.lock(due.subscription(), null)));
        } catch (Problem e) {
            // Tried again tomorrow. The list on the home page shows it until then.
            transaction.executeWithoutResult(t -> {
                var s = db.fetchSingle("SELECT number, owner_id FROM subscriptions.subscription WHERE id = ?::uuid", due.subscription());
                if (s.get(1) != null) notifications.remind(Notifications.Kind.ALERT, List.of(s.get(1, UUID.class)), "The next box of " + s.get(0) + " could not be made: " + e.getMessage(), SUBSCRIPTION, due.subscription());
            });
        }
    }

    private void look(Sub s) {
        var rhythm = rhythm(s);
        if (rhythm == null || contents(s).isEmpty()) return;
        var days = days(s.id());
        if (days[1] == null) {
            // A plan may get boxes after customers have it for years. Those start today.
            var first = s.start() != null && !s.start().isBefore(s.today().minusDays(LATE)) ? s.start() : s.today();
            next(s, first, first, "gets its first box");
            days = new LocalDate[] {first, first};
        }
        if (days[1].minusDays(rhythm.lead()).isAfter(s.today()) || waits(s, days[1]) != null) return;
        var on = days[1].isBefore(s.today()) ? s.today() : days[1];
        var anchor = days[1].isBefore(s.today().minusDays(LATE)) ? s.today() : days[0];
        make(s, on);
        next(s, anchor, rhythm.after(anchor, on), "box for " + companies.get().date(on) + " made ready");
    }

    /** One box, as a delivery where there is a stock module. */
    private void make(Sub s, LocalDate on) {
        var all = contents(s);
        var number = db.fetchSingle("SELECT coalesce(max(number), 0) + 1 FROM subscriptions.box WHERE subscription_id = ?::uuid", s.id()).get(0, Integer.class);
        var stock = goods.getIfAvailable();
        var started = stock == null ? null : Actor.withModuleRights(() -> stock.start(new Goods.Order(Goods.Way.DELIVER, s.contact(), on, null, s.number(), "Box " + number, sendTo(s.id()), false,
                all.stream().map(c -> new Goods.Line(c.item(), null, c.quantity(), null)).toList())));
        db.execute("INSERT INTO subscriptions.box (company_id, subscription_id, number, due_on, contents, document_type, document_id) VALUES (?::uuid, ?::uuid, ?, ?::date, ?, ?, ?::uuid)", Actor.current().requireCompany(), s.id(), number, on,
                all.stream().map(c -> c.quantity().toPlainString() + " " + c.unit() + " " + c.name()).collect(Collectors.joining("\n")), started == null ? null : started.type(), started == null ? null : started.id());
    }

    @EventListener
    void went(Goods.Done done) {
        var box = db.fetchOne("SELECT id, subscription_id FROM subscriptions.box WHERE document_id = ?::uuid AND document_type = ? AND state = 'READY' LIMIT 1", done.id(), done.type());
        if (box == null) return;
        if (done.cancelled()) db.execute("UPDATE subscriptions.box SET state = 'CANCELLED' WHERE id = ?::uuid", box.get(0));
        else if (done.restId() != null) db.execute("UPDATE subscriptions.box SET document_id = ?::uuid WHERE id = ?::uuid", done.restId(), box.get(0));
        else sent(box.get(0, UUID.class), done.date());
    }

    private void sent(UUID id, LocalDate on) {
        var box = db.fetchSingle("UPDATE subscriptions.box SET state = 'SENT', sent_on = ?::date WHERE id = ?::uuid RETURNING subscription_id, contents", on, id);
        var s = life.lock(box.get(0, UUID.class), null);
        messages.box(s, box.get(1, String.class), days(s.id())[1]);
    }

    // ---- what people may do

    View view(Sub s, boolean canRun) {
        var rhythm = rhythm(s);
        if (rhythm == null) return null;
        var days = days(s.id());
        var boxes = db.resultQuery("SELECT id, number, due_on, contents, state, sent_on, document_type, document_id FROM subscriptions.box WHERE subscription_id = ?::uuid ORDER BY number DESC LIMIT 24", s.id())
                .fetch(r -> new Box(r.get(0, UUID.class), r.get(1, Integer.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, String.class), r.get(7, UUID.class)));
        return new View(rhythm.text(), contents(s), days[1], days[1] == null ? null : rhythm.after(days[0], days[1]), s.today() == null ? null : s.today().plusDays(rhythm.lead() + 1L), sendTo(s.id()), waits(s, days[1]), boxes, canRun);
    }

    private Rhythm changeable(Sub s) {
        var rhythm = rhythm(s);
        if (rhythm == null || s.test() || !s.is("ACTIVE") || days(s.id())[1] == null) throw Problem.conflict("There is no next box yet.");
        return rhythm;
    }

    /** @param on the day the customer saw, so that a page left open does not skip a second one */
    void skip(Sub s, LocalDate on) {
        var rhythm = changeable(s);
        var days = days(s.id());
        if (!days[1].equals(on)) throw Problem.conflict("The next box has another day now. Look at the page again.");
        next(s, days[0], rhythm.after(days[0], days[1]), "box for " + companies.get().date(days[1]) + " skipped");
    }

    /** The days after it move along. */
    void move(Sub s, LocalDate to) {
        var rhythm = changeable(s);
        if (to == null || !to.isAfter(s.today().plusDays(rhythm.lead())) || to.isAfter(s.today().plusDays(AHEAD))) throw Problem.invalidField("to", "Choose a day from " + companies.get().date(s.today().plusDays(rhythm.lead() + 1L)) + " to " + companies.get().date(s.today().plusDays(AHEAD)) + ".");
        next(s, to, to, "next box moved to " + companies.get().date(to));
    }

    void address(Sub s, String text) {
        var to = text == null || text.isBlank() ? null : text.strip();
        if (to != null && to.length() > 500) throw Problem.invalidField("sendTo", "Use at most 500 letters.");
        var values = new HashMap<String, Object>();
        values.put("sendTo", to);
        store.set(s, values, "another address for boxes");
    }

    void extra(Sub s) {
        if (rhythm(s) == null || contents(s).isEmpty()) throw Problem.conflict("Nothing is in the box.");
        if (s.test() || !s.is("ACTIVE", "TRIAL")) throw Problem.conflict("The subscription is not running.");
        make(s, s.today());
    }

    void tick(UUID id) {
        var box = db.fetchOne("SELECT document_id, state FROM subscriptions.box WHERE id = ?::uuid FOR UPDATE", id);
        if (box == null) throw Problem.notFound();
        if (box.get(0) != null || !"READY".equals(box.get(1))) throw Problem.conflict("This box is not waiting to be ticked off.");
        sent(id, companies.get().today());
    }

    record Skip(LocalDate on) {}
    record Move(LocalDate to) {}
    record Address(String sendTo) {}

    @RestController
    static class Web {

        private final Boxes boxes;
        private final Records records;
        private final Life life;
        private final Store store;
        private final DSLContext db;
        private final Messages messages;
        private final Settings settings;
        private final Throttle throttle;
        private final TransactionTemplate transaction;

        Web(Boxes boxes, Records records, Life life, Store store, DSLContext db, Messages messages, Settings settings, Throttle throttle, TransactionTemplate transaction) {
            this.boxes = boxes;
            this.records = records;
            this.life = life;
            this.store = store;
            this.db = db;
            this.messages = messages;
            this.settings = settings;
            this.throttle = throttle;
            this.transaction = transaction;
        }

        @GetMapping("/api/m/subscriptions/{id}/boxes")
        @Transactional(readOnly = true)
        public ResponseEntity<View> of(@PathVariable UUID id) { return ResponseEntity.ok(boxes.view(store.sub(records.get(SUBSCRIPTION, id)), Actor.current().can(SubscriptionsTypes.RUN))); }

        private Sub own(UUID id) {
            Actor.current().require(SubscriptionsTypes.RUN);
            records.get(SUBSCRIPTION, id);
            return life.lock(id, null);
        }

        @PostMapping("/api/m/subscriptions/{id}/boxes/skip")
        @Transactional
        public void skip(@PathVariable UUID id, @RequestBody Skip ask) { boxes.skip(own(id), ask.on()); }

        @PostMapping("/api/m/subscriptions/{id}/boxes/move")
        @Transactional
        public void move(@PathVariable UUID id, @RequestBody Move ask) { boxes.move(own(id), ask.to()); }

        @PostMapping("/api/m/subscriptions/{id}/boxes/extra")
        @Transactional
        public void extra(@PathVariable UUID id) { boxes.extra(own(id)); }

        @PostMapping("/api/m/subscriptions/boxes/{box}/sent")
        @Transactional
        public void sent(@PathVariable UUID box) {
            var found = db.fetchOne("SELECT subscription_id FROM subscriptions.box WHERE id = ?::uuid", box);
            if (found == null) throw Problem.notFound();
            own(found.get(0, UUID.class));
            boxes.tick(box);
        }

        // ---- the customer's own page

        private ResponseEntity<View> open(String token, HttpServletRequest request, int most, java.util.function.Consumer<Sub> work) {
            throttle.use("subscriptions boxes " + most, request.getRemoteAddr(), most);
            try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(t -> {
                    if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'subscriptions' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                    var id = messages.opened(token);
                    boolean may = settings.get().customerChange();
                    if (work != null) {
                        if (!may) throw Problem.conflict("Please contact us for this change.");
                        work.accept(life.lock(id, null));
                    }
                    var s = store.sub(records.get(SUBSCRIPTION, id));
                    return boxes.view(s, may && s.is("ACTIVE") && !s.test());
                }));
            }
        }

        @GetMapping("/api/open/subscriptions/{token}/boxes")
        ResponseEntity<View> mine(@PathVariable String token, HttpServletRequest request) { return open(token, request, 300, null); }

        @PostMapping("/api/open/subscriptions/{token}/boxes/skip")
        ResponseEntity<View> skipMine(@PathVariable String token, @RequestBody Skip ask, HttpServletRequest request) { return open(token, request, 30, s -> boxes.skip(s, ask.on())); }

        @PostMapping("/api/open/subscriptions/{token}/boxes/move")
        ResponseEntity<View> moveMine(@PathVariable String token, @RequestBody Move ask, HttpServletRequest request) { return open(token, request, 30, s -> boxes.move(s, ask.to())); }

        @PostMapping("/api/open/subscriptions/{token}/boxes/address")
        ResponseEntity<View> addressMine(@PathVariable String token, @RequestBody Address ask, HttpServletRequest request) { return open(token, request, 30, s -> boxes.address(s, ask.sendTo())); }
    }
}
