package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the screens of the hotel need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/hotel")
class HotelController {

    record Bar(UUID id, String number, String guest, UUID room, UUID type, LocalDate arrival, LocalDate departure, String state, int people, String group, boolean mine) {}
    record Off(UUID id, UUID room, String name, LocalDate firstDay, LocalDate lastDay, String reason) {}
    record Left(UUID type, String name, int[] left) {}
    record Board(LocalDate from, int days, LocalDate today, List<Stock.Room> rooms, List<Bar> stays, List<Off> blocks, List<Left> left, boolean canEdit, boolean canAdd) {}
    /** @param owes what is still to pay, or null when somebody else pays it */
    record Guest(UUID id, String number, String guest, UUID contact, String phone, UUID room, String roomName, String clean, String type, LocalDate arrival, LocalDate departure, int adults, int children, String state, String comesAt, String wishes, String note, String group, UUID groupId, String plan, boolean registered, int cards, int visits, boolean doNotDisturb, BigDecimal deposit, BigDecimal paid, BigDecimal owes, OffsetDateTime inAt, OffsetDateTime outAt) {}
    record Request(UUID id, String name, String kind, String room, String time, String person) {}
    record Day(LocalDate date, LocalDate today, int rooms, int blocked, int sold, int guests, int breakfasts, int dirty, List<Guest> arrivals, List<Guest> departures, List<Guest> inHouse, List<Request> requests, LocalDate closed, boolean canEdit, boolean canAdd, boolean canClose, boolean canOverride) {}
    record Night(LocalDate date, BigDecimal room, BigDecimal board) {}
    record Card(UUID id, String name, String nationality, boolean checked, boolean complete) {}
    record Visit(UUID id, String number, LocalDate arrival, LocalDate departure, String state, String room) {}
    record About(String address, List<Night> nights, List<Card> cards, List<Visit> visits, int stays, BigDecimal spent, List<Stock.Room> free, BigDecimal fee, BigDecimal owes, boolean canOverride) {}
    record Arrive(UUID room, boolean anyway) {}
    record Leave(boolean whole, boolean anyway) {}
    record Room(UUID room) {}
    record Days(LocalDate from, LocalDate to) {}
    record Count(int count) {}
    record PlanPrice(UUID plan, String name, String board, BigDecimal total, BigDecimal night, String why, Integer freeDays, BigDecimal deposit) {}
    record Offer(UUID type, String name, int left, int people, int most, List<PlanPrice> plans) {}
    record PriceDay(LocalDate date, BigDecimal price, String why, int left) {}
    record PriceRow(UUID type, String typeName, UUID plan, String planName, List<PriceDay> days) {}
    record Prices2(LocalDate from, LocalDate today, List<PriceRow> rows, List<Integer> sold, int rooms) {}
    record Clean(LocalDate date, String state) {}
    record Cleaner(LocalDate date, UUID member, String note) {}
    record Share(LocalDate date, List<UUID> members) {}
    record Close(LocalDate date, boolean noShows) {}
    record Address(String address) {}

    /** What a stay still owes; see {@link Stays#worth}. The group may pay the room or everything. */
    static final String PAID = "coalesce((SELECT sum(CASE x.kind WHEN 'REFUND' THEN -x.amount ELSE x.amount END) FROM accounting.running_payment p JOIN accounting.receipt x ON x.id = p.receipt_id AND x.state = 'POSTED' WHERE p.bill_id = b.id), 0)";
    static final String OWES = "CASE WHEN t.state IN ('OFFER', 'BOOKED', 'IN_HOUSE') THEN CASE coalesce(g.pays, 'NOTHING') WHEN 'ALL' THEN 0 WHEN 'ROOM' THEN t.total - (SELECT sum(n.room + n.board) FROM hotel.night n WHERE n.reservation_id = t.id) ELSE t.total END + coalesce((SELECT sum(c.amount) FROM accounting.running_charge c WHERE c.bill_id = b.id AND c.charge_key NOT LIKE 'stay:%'), 0) ELSE coalesce((SELECT sum(c.amount) FROM accounting.running_charge c WHERE c.bill_id = b.id), 0) END - " + PAID;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Stock stock;
    private final Prices prices;
    private final Stays stays;
    private final Desk desk;
    private final Settings settings;
    private final Access access;
    private final String webUrl;

    HotelController(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Stock stock, Prices prices, Stays stays, Desk desk, Settings settings, Access access, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.stock = stock;
        this.prices = prices;
        this.stays = stays;
        this.desk = desk;
        this.settings = settings;
        this.access = access;
        this.webUrl = webUrl;
    }

    private static Object[] values(List<Object> more, Object... first) { var all = new ArrayList<Object>(List.of(first)); all.addAll(more); return all.toArray(); }
    private LocalDate day(LocalDate date) { return date == null ? companies.get().today() : date; }

    // ---- rooms and days

    @GetMapping("/board")
    Board board(@RequestParam(required = false) LocalDate from, @RequestParam(defaultValue = "14") int days) {
        var limit = access.limit(RESERVATION + ".view");
        return transaction.execute(t -> {
            var today = companies.get().today();
            var first = from == null ? today.minusDays(1) : from;
            int n = Math.clamp(days, 1, 62);
            var last = first.plusDays(n);
            var bars = db.resultQuery("""
                    SELECT t.id, t.number, coalesce(t.guest, c.name), t.room_id, t.type_id, t.arrival, t.departure, t.state, t.adults + t.children, g.name FROM hotel.reservation t JOIN contacts.contact c ON c.id = t.contact_id LEFT JOIN hotel.stay_group g ON g.id = t.group_id
                     WHERE t.archived_at IS NULL AND t.state IN ('OFFER', 'BOOKED', 'IN_HOUSE', 'OUT') AND t.arrival < ?::date AND t.departure >= ?::date""" + limit.sql() + " ORDER BY t.arrival, t.id LIMIT 5000", values(limit.values(), last, first))
                    .fetch(r -> new Bar(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, LocalDate.class), r.get(6, LocalDate.class), r.get(7, String.class), r.get(8, Integer.class), r.get(9, String.class), true));
            var off = db.resultQuery("SELECT id, room_id, name, first_day, last_day, reason FROM hotel.block WHERE archived_at IS NULL AND first_day < ?::date AND last_day >= ?::date ORDER BY first_day", last, first)
                    .fetch(r -> new Off(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, String.class)));
            var names = stock.names("room_type");
            var left = stock.left(first, last, null, null).entrySet().stream().map(e -> new Left(e.getKey(), names.get(e.getKey()), e.getValue())).toList();
            var me = Actor.current();
            return new Board(first, n, today, stock.rooms(), bars, off, left, me.can(RESERVATION + ".edit"), me.can(RESERVATION + ".create"));
        });
    }

    private List<Guest> guests(String where, Access.Limit limit, Object... params) {
        return db.resultQuery("""
                SELECT t.id, t.number, coalesce(t.guest, c.name), t.contact_id, c.phone, t.room_id, m.name, m.clean, y.name, t.arrival, t.departure, t.adults, t.children, t.state, t.comes_at, t.wishes, t.note, g.name, t.group_id, p.name, t.registered_at IS NOT NULL,
                       (SELECT count(*) FROM hotel.guest_card k WHERE k.reservation_id = t.id AND k.archived_at IS NULL), (SELECT count(*) FROM hotel.reservation o WHERE o.contact_id = t.contact_id AND o.state = 'OUT' AND o.id <> t.id AND t.group_id IS NULL), t.do_not_disturb, t.deposit,\s"""
                + PAID + ", " + OWES + """
                , t.in_at, t.out_at FROM hotel.reservation t JOIN contacts.contact c ON c.id = t.contact_id JOIN hotel.room_type y ON y.id = t.type_id LEFT JOIN hotel.room m ON m.id = t.room_id LEFT JOIN hotel.stay_group g ON g.id = t.group_id LEFT JOIN hotel.plan p ON p.id = t.plan_id
                  LEFT JOIN accounting.running_bill b ON b.record_type = 'hotel.reservation' AND b.record_id = t.id WHERE t.archived_at IS NULL AND\s""" + where + limit.sql() + " ORDER BY length(m.name), m.name, t.comes_at, t.id LIMIT 1000", values(limit.values(), params))
                .fetch(r -> new Guest(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), r.get(9, LocalDate.class), r.get(10, LocalDate.class), r.get(11, Integer.class), r.get(12, Integer.class),
                        r.get(13, String.class), r.get(14, String.class), r.get(15, String.class), r.get(16, String.class), r.get(17, String.class), r.get(18, UUID.class), r.get(19, String.class), r.get(20, Boolean.class), r.get(21, Integer.class), r.get(22, Integer.class), r.get(23, Boolean.class), r.get(24, BigDecimal.class), r.get(25, BigDecimal.class), r.get(26, BigDecimal.class),
                        r.get(27, OffsetDateTime.class), r.get(28, OffsetDateTime.class)));
    }

    /** The front desk: who comes, who leaves, who is here. */
    @GetMapping("/day")
    Day desk(@RequestParam(required = false) LocalDate date) {
        var limit = access.limit(RESERVATION + ".view");
        return transaction.execute(t -> {
            var today = companies.get().today();
            var on = day(date);
            boolean now = on.equals(today);
            // Late ones of the days before are still work of today.
            var arrivals = guests("(t.arrival = ?::date AND t.state IN ('OFFER', 'BOOKED', 'IN_HOUSE', 'OUT') OR ? AND t.state = 'BOOKED' AND t.arrival < ?::date)", limit, on, now, on);
            var departures = guests("(t.departure = ?::date AND t.state IN ('IN_HOUSE', 'OUT', 'BOOKED') OR ? AND t.state = 'IN_HOUSE' AND t.departure < ?::date)", limit, on, now, on);
            var here = guests("t.state = 'IN_HOUSE' AND t.arrival <= ?::date AND t.departure > ?::date", limit, on, on);
            var n = db.fetchSingle("""
                    SELECT (SELECT count(*) FROM hotel.room WHERE archived_at IS NULL), (SELECT count(DISTINCT room_id) FROM hotel.block WHERE archived_at IS NULL AND d.day BETWEEN first_day AND last_day), count(r.id), coalesce(sum(r.adults + r.children), 0),
                           (SELECT coalesce(sum(b.adults + b.children), 0) FROM hotel.reservation b JOIN hotel.night x ON x.reservation_id = b.id AND x.date = d.day - 1 JOIN hotel.plan p ON p.id = b.plan_id AND p.board <> 'NONE' WHERE b.state IN ('BOOKED', 'IN_HOUSE', 'OUT') AND b.archived_at IS NULL),
                           (SELECT count(*) FROM hotel.room WHERE archived_at IS NULL AND clean = 'DIRTY'), (SELECT max(date) FROM hotel.closed_day)
                      FROM (SELECT ?::date AS day) d LEFT JOIN hotel.reservation r ON r.state IN ('BOOKED', 'IN_HOUSE', 'OUT') AND r.archived_at IS NULL AND r.arrival <= d.day AND r.departure > d.day GROUP BY d.day""", on);
            var requests = !Actor.current().can(REQUEST + ".view") ? List.<Request>of() : db.resultQuery("SELECT q.id, q.name, q.kind, m.name, q.time, u.name FROM hotel.request q LEFT JOIN hotel.room m ON m.id = q.room_id LEFT JOIN platform.app_user u ON u.id = q.member_id WHERE q.state = 'OPEN' AND q.archived_at IS NULL AND (q.date = ?::date OR ? AND q.date < ?::date) ORDER BY q.date, q.time NULLS FIRST, q.id LIMIT 200", on, now, on)
                    .fetch(r -> new Request(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class)));
            var me = Actor.current();
            return new Day(on, today, n.get(0, Integer.class), n.get(1, Integer.class), n.get(2, Integer.class), n.get(3, Integer.class), n.get(4, Integer.class), n.get(5, Integer.class), arrivals, departures, here, requests, n.get(6, LocalDate.class), me.can(RESERVATION + ".edit"), me.can(RESERVATION + ".create"), me.can(HotelTypes.CLOSE), me.can(Stays.OVERRIDE));
        });
    }

    // ---- one stay

    @GetMapping("/stays/{id}")
    About about(@PathVariable UUID id) {
        return transaction.execute(t -> {
            var r = records.get(RESERVATION, id);
            var nights = stays.nights(id).values().stream().map(x -> new Night(x.date(), x.room(), x.board())).toList();
            var cards = !Actor.current().can(CARD + ".view") ? List.<Card>of() : db.resultQuery("SELECT id, name, nationality, checked, document_number IS NOT NULL AND nationality IS NOT NULL AND born IS NOT NULL FROM hotel.guest_card WHERE reservation_id = ?::uuid AND archived_at IS NULL ORDER BY id", id)
                    .fetch(c -> new Card(c.get(0, UUID.class), c.get(1, String.class), c.get(2, String.class), c.get(3, Boolean.class), c.get(4, Boolean.class)));
            var visits = db.resultQuery("SELECT v.id, v.number, v.arrival, v.departure, v.state, m.name FROM hotel.reservation v LEFT JOIN hotel.room m ON m.id = v.room_id WHERE v.contact_id = ?::uuid AND v.id <> ?::uuid AND v.archived_at IS NULL ORDER BY v.arrival DESC LIMIT 8", r.link("contactId"), id)
                    .fetch(v -> new Visit(v.get(0, UUID.class), v.get(1, String.class), v.get(2, LocalDate.class), v.get(3, LocalDate.class), v.get(4, String.class), v.get(5, String.class)));
            var n = db.fetchSingle("SELECT count(*), coalesce(sum(total), 0) FROM hotel.reservation WHERE contact_id = ?::uuid AND state = 'OUT' AND archived_at IS NULL", r.link("contactId"));
            var today = companies.get().today();
            var from = r.is("state", "IN_HOUSE") && today.isAfter(r.date("arrival")) ? today : r.date("arrival");
            var free = Stays.OPEN.contains(r.text("state")) && from.isBefore(r.date("departure")) ? stock.free(from, r.date("departure"), id).stream().sorted(java.util.Comparator.comparing((Stock.Room x) -> !x.type().equals(r.link("typeId"))).thenComparing(x -> x.clean().equals("DIRTY"))).toList() : List.<Stock.Room>of();
            return new About(stays.address(r), nights, cards, visits, n.get(0, Integer.class), n.get(1, BigDecimal.class), free, stays.fee(r), stays.owes(r), Actor.current().can(Stays.OVERRIDE));
        });
    }
    private Rec mine(UUID id) { var r = records.lock(RESERVATION, id); access.edit(RESERVATION, r); return r; }
    @PostMapping("/stays/{id}/arrive") void arrive(@PathVariable UUID id, @RequestBody Arrive a) { transaction.executeWithoutResult(t -> stays.arrive(mine(id), a.room(), a.anyway())); }
    @PostMapping("/stays/{id}/leave") void leave(@PathVariable UUID id, @RequestBody Leave l) { transaction.executeWithoutResult(t -> stays.leave(mine(id), l.whole(), l.anyway())); }
    @PostMapping("/stays/{id}/move") void move(@PathVariable UUID id, @RequestBody Room m) { transaction.executeWithoutResult(t -> stays.move(mine(id), m.room())); }
    @PostMapping("/assign")
    Count assign(@RequestBody Days d) {
        Actor.current().require(RESERVATION + ".edit");
        if (d.from() == null || d.to() == null || d.to().isBefore(d.from()) || ChronoUnit.DAYS.between(d.from(), d.to()) > 62) throw Problem.invalidField("to", "Use at most 62 days.");
        return transaction.execute(t -> new Count(stays.assign(d.from(), d.to())));
    }

    // ---- prices

    @GetMapping("/offers")
    List<Offer> offers(@RequestParam LocalDate arrival, @RequestParam LocalDate departure, @RequestParam(defaultValue = "2") int adults, @RequestParam(defaultValue = "0") int children) {
        Actor.current().require(RESERVATION + ".view");
        return transaction.execute(t -> offer(arrival, departure, Math.clamp(adults, 1, 100), Math.clamp(children, 0, 100)));
    }
    private List<Offer> offer(LocalDate arrival, LocalDate departure, int adults, int children) {
        long nights = ChronoUnit.DAYS.between(arrival, departure);
        if (nights < 1 || nights > 365) throw Problem.invalidField("departure", "Use 1 to 365 nights.");
        var book = prices.book(arrival, departure);
        var left = stock.left(arrival, departure, null, null);
        return book.types().values().stream().map(y -> new Offer(y.id(), y.name(), Stock.least(left.get(y.id())), y.people(), y.most(), book.plans().values().stream().filter(p -> book.sells(p.id(), y.id())).map(p -> {
            var q = book.quote(y.id(), p.id(), arrival, departure, adults, children, null);
            return new PlanPrice(p.id(), p.name(), p.board(), q.total(), q.total().divide(BigDecimal.valueOf(nights), 2, java.math.RoundingMode.HALF_UP), q.why(), p.freeDays(), p.deposit());
        }).toList())).toList();
    }

    @GetMapping("/prices")
    Prices2 priceCalendar(@RequestParam(required = false) LocalDate from, @RequestParam(defaultValue = "14") int days) {
        Actor.current().require(PLAN + ".view");
        return transaction.execute(t -> {
            var first = day(from);
            int n = Math.clamp(days, 1, 62);
            var book = prices.book(first, first.plusDays(n));
            var left = stock.left(first, first.plusDays(n), null, null);
            var rows = new ArrayList<PriceRow>();
            for (var y : book.types().values()) for (var p : book.plans().values()) if (book.sells(p.id(), y.id())) rows.add(new PriceRow(y.id(), y.name(), p.id(), p.name(), java.util.stream.IntStream.range(0, n).mapToObj(i -> {
                var on = first.plusDays(i);
                var q = book.quote(y.id(), p.id(), on, on.plusDays(1), y.people(), 0, null);
                return new PriceDay(on, q.total(), q.why(), left.get(y.id())[i]);
            }).toList()));
            var sold = db.fetch("SELECT count(r.id) FROM generate_series(?::date, ?::date - 1, interval '1 day') d LEFT JOIN hotel.reservation r ON r.state IN ('BOOKED', 'IN_HOUSE', 'OUT') AND r.archived_at IS NULL AND r.arrival <= d::date AND r.departure > d::date GROUP BY d ORDER BY d", first, first.plusDays(n)).getValues(0, Integer.class);
            return new Prices2(first, companies.get().today(), rows, sold, stock.rooms().size());
        });
    }

    // ---- cleaning

    @GetMapping("/cleaning")
    List<Desk.Task> cleaning(@RequestParam(required = false) LocalDate date) { Actor.current().require(Desk.CLEAN); return transaction.execute(t -> desk.cleaning(day(date))); }
    @PostMapping("/cleaning/{room}")
    void clean(@PathVariable UUID room, @RequestBody Clean c) { Actor.current().require(Desk.CLEAN); transaction.executeWithoutResult(t -> desk.clean(room, day(c.date()), String.valueOf(c.state()))); }
    @PostMapping("/cleaning/{room}/person")
    void cleaner(@PathVariable UUID room, @RequestBody Cleaner c) { Actor.current().require(Desk.CLEAN); transaction.executeWithoutResult(t -> desk.cleaner(room, day(c.date()), c.member(), c.note())); }
    @PostMapping("/cleaning/share")
    Count share(@RequestBody Share s) { Actor.current().require(Desk.CLEAN); return transaction.execute(t -> new Count(desk.share(day(s.date()), s.members()))); }

    // ---- the end of the day

    @GetMapping("/closing")
    Desk.Closing closing(@RequestParam(required = false) LocalDate date) { Actor.current().require(HotelTypes.CLOSE); return transaction.execute(t -> desk.closing(day(date))); }
    @PostMapping("/closing")
    void close(@RequestBody Close c) { Actor.current().require(HotelTypes.CLOSE); transaction.executeWithoutResult(t -> desk.close(day(c.date()), c.noShows())); }

    // ---- calendars and settings

    @GetMapping("/calendars/{id}")
    Address calendar(@PathVariable UUID id) {
        return transaction.execute(t -> { records.get(CALENDAR, id); return new Address(webUrl + "/api/open/hotel/" + Actor.current().requireCompany() + "/calendar/" + db.fetchSingle("SELECT out_key FROM hotel.calendar WHERE id = ?::uuid", id).get(0) + ".ics"); });
    }
    @PostMapping("/calendars/{id}/read")
    void read(@PathVariable UUID id) { Actor.current().require(CALENDAR + ".edit"); transaction.executeWithoutResult(t -> { records.get(CALENDAR, id); desk.ask(id, OffsetDateTime.now()); }); }
    @GetMapping("/settings")
    Settings.Values settings() { Actor.current().require(HotelTypes.SETTINGS); return transaction.execute(t -> settings.get()); }
    @PutMapping("/settings")
    void save(@RequestBody Settings.Values v) { Actor.current().require(HotelTypes.SETTINGS); transaction.executeWithoutResult(t -> settings.save(v)); }
}
