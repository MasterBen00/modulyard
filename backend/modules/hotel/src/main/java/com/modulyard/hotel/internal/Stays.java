package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.OpenLinks;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** A stay from the first question until the guest has left. One reservation is one room; several belong to a group. */
@Component
class Stays {

    static final String OVERRIDE = "hotel.desk.override", MONEY = "hotel.money.record";
    static final List<String> OPEN = List.of("OFFER", "BOOKED", "IN_HOUSE"), COMING = List.of("OFFER", "BOOKED");
    static final Map<String, String> BOARD = Map.of("BREAKFAST", "Breakfast", "HALF", "Half board", "FULL", "Full board", "ALL", "All inclusive");
    /** The prices of a record that is being saved. They are worked out before it has its id and written after. */
    private static final ThreadLocal<List<Prices.Night>> NIGHTS = new ThreadLocal<>();

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Prices prices;
    private final Stock stock;
    private final Settings settings;
    private final Numbers numbers;
    private final OpenLinks links;
    private final Jobs jobs;
    private final RunningBills bills;
    private final Company.Current companies;
    private final String webUrl;

    private final com.modulyard.platform.connections.Texting texting;

    Stays(DSLContext db, ObjectProvider<Records> records, Prices prices, Stock stock, Settings settings, Numbers numbers, OpenLinks links, Jobs jobs, RunningBills bills, Company.Current companies, com.modulyard.platform.connections.Texting texting, @Value("${modulyard.web-url}") String webUrl) {
        this.texting = texting;
        this.db = db;
        this.records = records;
        this.prices = prices;
        this.stock = stock;
        this.settings = settings;
        this.numbers = numbers;
        this.links = links;
        this.jobs = jobs;
        this.bills = bills;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    static OffsetDateTime now() { return OffsetDateTime.now(ZoneOffset.UTC); }
    private static int n(Object value) { return value instanceof Integer i ? i : 0; }
    private BigDecimal round(BigDecimal x) { return x.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }

    // ---- saving

    void check(Draft d) {
        NIGHTS.remove();
        var today = companies.get().today();
        var before = d.before();
        if (d.isNew()) {
            d.set("number", numbers.next("STAY", today));
            d.setIfEmpty("state", d.get("offerUntil") == null ? "BOOKED" : "OFFER");
            d.setIfEmpty("channel", "PHONE");
        }
        d.setIfEmpty("children", 0);
        if (d.link("roomId") != null && d.link("typeId") == null) d.set("typeId", db.fetchSingle("SELECT type_id FROM hotel.room WHERE id = ?::uuid", d.link("roomId")).get(0));
        if (d.get("adults") != null && (n(d.get("adults")) < 1 || n(d.get("adults")) > 100)) d.problem("adults", "Use 1 to 100.");
        if (n(d.get("children")) < 0 || n(d.get("children")) > 100) d.problem("children", "Use 0 to 100.");
        if (d.text("comesAt") != null && !Settings.isTime(d.text("comesAt"))) d.problem("comesAt", "Enter a time such as 18:00.");
        if (d.number("nightPrice") != null && d.number("nightPrice").signum() < 0) d.problem("nightPrice", "This cannot be below zero.");
        if (d.number("commission") != null && (d.number("commission").signum() < 0 || d.number("commission").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("commission", "Use between 0 and 100.");
        if (d.link("agentId") != null && "PHONE".equals(d.text("channel")) && d.isNew()) d.set("channel", "AGENT");
        if (d.get("offerUntil") != null && "OFFER".equals(d.text("state")) && d.isNew() && d.date("offerUntil").isBefore(today)) d.problem("offerUntil", "This day has passed.");
        var arrival = d.date("arrival");
        var departure = d.date("departure");
        if (arrival == null || departure == null || d.link("typeId") == null || d.get("adults") == null || !d.problems().isEmpty()) return;
        if (!departure.isAfter(arrival)) { d.problem("departure", "This has to be after the arrival."); return; }
        if (ChronoUnit.DAYS.between(arrival, departure) > 730) { d.problem("departure", "Use at most 730 nights."); return; }
        boolean here = before != null && before.is("state", "IN_HOUSE");
        if (here && !arrival.equals(before.date("arrival"))) d.problem("arrival", "The guest is here already.");
        if (here && departure.isBefore(today)) d.problem("departure", "The guest is still here. Use today or later.");
        if (d.isNew() && arrival.isBefore(today.minusDays(1)) && !d.yes("outside")) d.problem("arrival", "This day has passed.");
        boolean outside = d.yes("outside");
        if (outside && (before == null || !before.yes("outside")) && !Actor.current().can(OVERRIDE)) d.problem("outside", "Your role does not allow this.");

        var book = prices.book(arrival, departure);
        var type = book.types().get(d.link("typeId"));
        if (type == null) { d.problem("typeId", "This room type is not used any more."); return; }
        int adults = n(d.get("adults")), children = n(d.get("children"));
        if (adults + children > type.most() && !outside) d.problem("adults", type.name() + " is for at most " + type.most() + " people.");
        if (d.isNew() && d.link("planId") == null && d.link("groupId") != null) {
            var g = db.fetchSingle("SELECT g.plan_id, (SELECT price FROM hotel.group_rooms l WHERE l.parent_id = g.id AND l.type_id = ?::uuid ORDER BY position LIMIT 1) FROM hotel.stay_group g WHERE g.id = ?::uuid", type.id(), d.link("groupId"));
            d.set("planId", g.get(0));
            if (d.get("nightPrice") == null) d.set("nightPrice", g.get(1));
        }
        if (d.link("planId") == null && d.get("nightPrice") == null) d.set("planId", book.plans().values().stream().filter(p -> p.code() == null && book.sells(p.id(), type.id())).map(Prices.Plan::id).findFirst().orElse(null));
        boolean priceChanged = before == null || !Objects.equals(before.link("typeId"), d.link("typeId")) || !Objects.equals(before.link("planId"), d.link("planId")) || n(before.get("adults")) != adults || n(before.get("children")) != children || !same(before.number("nightPrice"), d.number("nightPrice"));
        boolean moved = before == null || !arrival.equals(before.date("arrival")) || !departure.equals(before.date("departure")) || !Objects.equals(before.link("typeId"), d.link("typeId")) || !Objects.equals(before.link("roomId"), d.link("roomId")) || !Objects.equals(before.link("groupId"), d.link("groupId"));
        var quote = book.quote(type.id(), d.link("planId"), arrival, departure, adults, children, d.number("nightPrice"));
        if (quote.nights().isEmpty()) { d.problem("planId", quote.why()); return; }
        boolean datesChanged = before == null || !arrival.equals(before.date("arrival")) || !departure.equals(before.date("departure"));
        if (quote.why() != null && !outside && d.link("groupId") == null && (priceChanged || datesChanged)) d.problem(datesChanged ? "arrival" : "planId", quote.why());
        var nights = quote.nights();
        if (!priceChanged) {
            // What was agreed for a night stays. Only new nights get the price of today.
            var old = nights(before.id());
            nights = nights.stream().map(x -> old.getOrDefault(x.date(), x)).toList();
        }
        if (moved && COMING.contains(d.text("state")) || moved && here) {
            stock.lock();
            var sold = d.link("roomId") == null ? type.id() : db.fetchSingle("SELECT type_id FROM hotel.room WHERE id = ?::uuid", d.link("roomId")).get(0, UUID.class);
            int left = Stock.least(stock.left(arrival, departure, before == null ? null : before.id(), d.link("groupId")).get(sold));
            if (left <= 0 && !outside) d.problem(d.link("roomId") == null ? "typeId" : "roomId", "No room of this kind is free for all these nights.");
        }

        int count = nights.size(), people = adults + children;
        var extras = nights.stream().map(Prices.Night::board).reduce(BigDecimal.ZERO, BigDecimal::add);
        for (var line : d.lines("extras")) {
            if (line.get("extraId") == null) continue;
            var x = db.fetchSingle("SELECT price, per FROM hotel.extra WHERE id = ?::uuid", line.get("extraId"));
            if (line.get("quantity") == null) line.put("quantity", BigDecimal.ONE);
            if (line.get("price") == null) line.put("price", x.get(0));
            if (((BigDecimal) line.get("quantity")).signum() <= 0) d.problem("extras", "Every quantity has to be above zero.");
            extras = extras.add(((BigDecimal) line.get("price")).multiply((BigDecimal) line.get("quantity")).multiply(BigDecimal.valueOf(times(x.get(1, String.class), count, people))));
        }
        var s = settings.get();
        int taxed = s.taxNights() == null ? count : Math.min(count, s.taxNights());
        var tax = s.taxEach() == null ? BigDecimal.ZERO : s.taxEach().multiply(BigDecimal.valueOf((long) taxed * (adults + (s.taxChildren() ? children : 0))));
        var room = nights.stream().map(Prices.Night::room).reduce(BigDecimal.ZERO, BigDecimal::add);
        d.set("nights", count);
        d.set("roomTotal", round(room));
        d.set("extraTotal", round(extras));
        d.set("taxTotal", round(tax));
        d.set("total", round(room.add(extras).add(tax)));
        var plan = d.link("planId") == null ? null : book.plans().get(d.link("planId"));
        if (before == null || datesChanged || priceChanged) d.set("freeUntil", plan == null ? arrival : plan.freeDays() == null ? null : arrival.minusDays(plan.freeDays()));
        if (d.get("deposit") == null && d.isNew() && plan != null && plan.deposit() != null && plan.deposit().signum() > 0) d.set("deposit", round(room.add(extras).add(tax).multiply(plan.deposit()).movePointLeft(2)));
        if (d.number("deposit") != null && d.number("deposit").signum() < 0) d.problem("deposit", "This cannot be below zero.");
        NIGHTS.set(nights);
    }
    private static boolean same(BigDecimal a, BigDecimal b) { return a == null ? b == null : b != null && a.compareTo(b) == 0; }
    static int times(String per, int nights, int people) { return switch (per) { case "NIGHT" -> nights; case "PERSON" -> people; case "PERSON_NIGHT" -> nights * people; default -> 1; }; }

    Map<LocalDate, Prices.Night> nights(UUID reservation) {
        var all = new java.util.TreeMap<LocalDate, Prices.Night>();
        db.fetch("SELECT date, room, board FROM hotel.night WHERE reservation_id = ?::uuid ORDER BY date", reservation).forEach(r -> all.put(r.get(0, LocalDate.class), new Prices.Night(r.get(0, LocalDate.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class))));
        return all;
    }

    void saved(Rec r) {
        var nights = NIGHTS.get();
        NIGHTS.remove();
        if (nights != null) {
            db.execute("DELETE FROM hotel.night WHERE reservation_id = ?::uuid", r.id());
            for (var x : nights) db.execute("INSERT INTO hotel.night (company_id, reservation_id, date, room, board) VALUES (?::uuid, ?::uuid, ?::date, ?, ?)", Actor.current().requireCompany(), r.id(), x.date(), x.room(), x.board());
        }
        stock.give(r.id(), null);
        if (OPEN.contains(r.text("state")) && r.link("roomId") != null && !r.archived()) stock.take(r.link("roomId"), r.id(), null, r.date("arrival"), r.date("departure"));
        bills.open(RESERVATION, r.id(), r.link("contactId"), r.text("number"), null);
        if (r.is("state", "IN_HOUSE")) charge(r, chargedUntil());
        tell(r);
    }

    static Optional<String> locked(Rec r) {
        return switch (r.text("state")) {
            case "OUT" -> Optional.of("The guest has left. Correct the bill with a charge or a discount.");
            case "NO_SHOW", "CANCELLED" -> Optional.of("Put it back to booked to change it.");
            default -> Optional.empty();
        };
    }
    private void set(Rec r, Map<String, Object> values, String did) { NIGHTS.remove(); records.getObject().set(RESERVATION, r.id(), values, did); }
    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    // ---- the bill

    /** The nights before this day are on the bill: every past one, and the last one when its day was closed in the evening. */
    LocalDate chargedUntil() {
        var today = companies.get().today();
        var closed = db.fetchSingle("SELECT max(date) FROM hotel.closed_day").get(0, LocalDate.class);
        return closed != null && !closed.isBefore(today) ? closed.plusDays(1) : today;
    }

    private record Part(boolean room, Charge charge) {}
    /** Everything this stay costs for the nights before a day. */
    private List<Part> parts(Rec r, LocalDate until) {
        var company = companies.get();
        var s = settings.get();
        var all = new ArrayList<Part>();
        var type = db.fetchSingle("SELECT name, item_id FROM hotel.room_type WHERE id = ?::uuid", r.link("typeId"));
        var plan = r.link("planId") == null ? null : db.fetchSingle("SELECT board, board_item_id FROM hotel.plan WHERE id = ?::uuid", r.link("planId"));
        int adults = n(r.get("adults")), children = n(r.get("children")), taxed = adults + (s.taxChildren() ? children : 0), index = 0;
        var extras = new HashMap<Object, org.jooq.Record>();
        for (var e : r.lines("extras")) extras.computeIfAbsent(e.get("extraId"), id -> db.fetchSingle("SELECT name, per, item_id FROM hotel.extra WHERE id = ?::uuid", id));
        for (var x : nights(r.id()).values()) {
            var day = x.date();
            if (!day.isBefore(until)) break;
            all.add(new Part(true, Charge.of("night:" + day, type.get(0) + ", night of " + company.date(day), day, x.room()).item(type.get(1, UUID.class))));
            if (x.board().signum() > 0) all.add(new Part(true, Charge.of("board:" + day, BOARD.getOrDefault(plan == null ? "" : plan.get(0, String.class), "Meals") + ", " + company.date(day), day, x.board()).item(plan == null ? null : plan.get(1, UUID.class))));
            if (s.taxEach() != null && taxed > 0 && (s.taxNights() == null || index < s.taxNights())) all.add(new Part(false, Charge.of("tax:" + day, s.taxName() + ", " + company.date(day), day, s.taxEach()).times(BigDecimal.valueOf(taxed))));
            int line = 0;
            for (var e : r.lines("extras")) {
                var extra = extras.get(e.get("extraId"));
                boolean nightly = extra.get(1, String.class).contains("NIGHT");
                line++;
                if (!nightly && index > 0) continue;
                var quantity = ((BigDecimal) e.get("quantity")).multiply(BigDecimal.valueOf(extra.get(1, String.class).startsWith("PERSON") ? adults + children : 1));
                all.add(new Part(false, Charge.of("extra:" + line + ":" + day, extra.get(0) + (nightly ? ", " + company.date(day) : ""), day, (BigDecimal) e.get("price")).times(quantity).item(extra.get(2, UUID.class))));
            }
            index++;
        }
        return all;
    }
    private String groupPays(Rec r) { return r.link("groupId") == null ? "NOTHING" : db.fetchSingle("SELECT pays FROM hotel.stay_group WHERE id = ?::uuid", r.link("groupId")).get(0, String.class); }

    /** Makes the bill say what the stay cost until this day. A price that changed is taken back and charged again. */
    void charge(Rec r, LocalDate until) {
        var pays = groupPays(r);
        var parts = parts(r, until);
        java.util.function.Predicate<Part> theirs = p -> pays.equals("ALL") || pays.equals("ROOM") && p.room();
        bills.sync(RESERVATION, r.id(), "stay:", parts.stream().filter(theirs.negate()).map(p -> key(p.charge(), "stay:", null)).toList(), "The stay changed");
        if (r.link("groupId") == null) return;
        var who = r.text("guest") == null ? r.text("number") : r.text("guest");
        bills.sync(GROUP, r.link("groupId"), "stay:" + r.text("number") + ":", parts.stream().filter(theirs).map(p -> key(p.charge(), "stay:" + r.text("number") + ":", who)).toList(), "The stay changed");
    }
    private static Charge key(Charge c, String before, String who) { return new Charge(before + c.key(), who == null ? c.text() : who + ": " + c.text(), c.on(), c.quantity(), c.price(), c.item(), c.taxGroup(), c.reason()); }

    /** What the guest pays in the end: everything on the bill, and the nights that are still to come. */
    BigDecimal worth(Rec r) {
        var charged = bills.charged(RESERVATION, r.id());
        if (!OPEN.contains(r.text("state"))) return charged;
        var pays = groupPays(r);
        var whole = parts(r, r.date("departure")).stream().filter(p -> !(pays.equals("ALL") || pays.equals("ROOM") && p.room())).map(p -> round(p.charge().price().multiply(p.charge().quantity()))).reduce(BigDecimal.ZERO, BigDecimal::add);
        var there = bills.charges(RESERVATION, r.id()).stream().filter(l -> !l.undone() && !l.undoes() && l.key().startsWith("stay:")).map(RunningBills.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return charged.add(whole).subtract(there);
    }
    /** For a group: its bill, and what is still to come from the guests it pays for. */
    BigDecimal groupWorth(Rec g) {
        var sum = bills.charged(GROUP, g.id());
        var pays = g.text("pays");
        if (pays.equals("NOTHING")) return sum;
        var there = bills.charges(GROUP, g.id()).stream().filter(l -> !l.undone() && !l.undoes()).map(RunningBills.Line::key).collect(java.util.stream.Collectors.toSet());
        for (var id : db.fetch("SELECT id FROM hotel.reservation WHERE group_id = ?::uuid AND state IN ('BOOKED', 'IN_HOUSE') AND archived_at IS NULL", g.id()).getValues(0, UUID.class)) {
            var r = Actor.withModuleRights(() -> records.getObject().get(RESERVATION, id));
            for (var p : parts(r, r.date("departure"))) if ((pays.equals("ALL") || p.room()) && !there.contains("stay:" + r.text("number") + ":" + p.charge().key())) sum = sum.add(round(p.charge().price().multiply(p.charge().quantity())));
        }
        return sum;
    }
    BigDecimal owes(Rec r) { return worth(r).subtract(bills.paid(RESERVATION, r.id())); }

    // ---- at the desk

    void book(Rec r) { set(r, with("state", "BOOKED"), "booked"); }

    void arrive(Rec r, UUID room, boolean anyway) {
        var today = companies.get().today();
        if (!r.is("state", "BOOKED") && !r.is("state", "OFFER")) throw Problem.conflict("This guest cannot check in any more.");
        if (today.isBefore(r.date("arrival"))) throw Problem.conflict("This stay starts on " + companies.get().date(r.date("arrival")) + ". Change the arrival first.");
        if (!today.isBefore(r.date("departure"))) throw Problem.conflict("This stay is over. Change the departure first.");
        var chosen = room != null ? room : r.link("roomId");
        if (chosen == null) throw Problem.invalidField("room", "Choose a room.");
        var is = db.fetchOne("SELECT name, clean FROM hotel.room WHERE id = ?::uuid AND archived_at IS NULL", chosen);
        if (is == null) throw Problem.notFound();
        boolean ready = is.get(1).equals("CHECKED") || is.get(1).equals("CLEAN") && !settings.get().inspect();
        if (!ready && !(anyway && Actor.current().can(OVERRIDE))) throw Problem.conflict("Room " + is.get(0) + " is not ready: " + (is.get(1).equals("DIRTY") ? "it has to be cleaned." : "somebody has to check it."));
        set(r, with("state", "IN_HOUSE", "roomId", chosen, "inAt", now()), "checked in to room " + is.get(0));
    }

    /** @param whole when they leave early: whether the nights they do not use are still paid; @param anyway let them go although something is not paid */
    void leave(Rec r, boolean whole, boolean anyway) {
        if (!r.is("state", "IN_HOUSE")) throw Problem.conflict("This guest is not here.");
        var today = companies.get().today();
        boolean early = today.isBefore(r.date("departure"));
        charge(r, whole || !early ? r.date("departure") : today.isAfter(r.date("arrival")) ? today : r.date("arrival").plusDays(1));
        var left = bills.charged(RESERVATION, r.id()).subtract(bills.paid(RESERVATION, r.id()));
        if (left.signum() > 0 && !anyway) throw Problem.conflict(companies.get().currencyCode() + " " + companies.get().money(left) + " is not paid yet.");
        set(r, with("state", "OUT", "outAt", now()), early ? "left early" : "checked out");
        db.execute("UPDATE hotel.room SET clean = 'DIRTY' WHERE id = ?::uuid", r.link("roomId"));
    }

    /** They came back to the desk, or somebody pressed too early. */
    void undoLeave(Rec r) {
        if (!companies.get().today().isBefore(r.date("departure").plusDays(1))) throw Problem.conflict("This stay is over. Make a new reservation.");
        set(r, with("state", "IN_HOUSE", "outAt", null), "check-out taken back");
    }
    void undoArrive(Rec r) {
        if (bills.charges(RESERVATION, r.id()).stream().anyMatch(l -> l.invoice() != null)) throw Problem.conflict("There is an invoice already.");
        bills.undoAll(RESERVATION, r.id(), "stay:", "The check-in was taken back");
        if (r.link("groupId") != null) bills.undoAll(GROUP, r.link("groupId"), "stay:" + r.text("number") + ":", "The check-in was taken back");
        set(r, with("state", "BOOKED", "inAt", null), "check-in taken back");
    }

    void move(Rec r, UUID room) {
        if (!OPEN.contains(r.text("state"))) throw Problem.conflict("This stay is over.");
        if (room == null && r.is("state", "IN_HOUSE")) throw Problem.invalidField("room", "Choose a room.");
        var old = r.link("roomId");
        if (Objects.equals(old, room)) return;
        stock.lock();
        // Halfway through a stay the old room was theirs until today, so only the days from now on have to be free.
        if (r.is("state", "IN_HOUSE")) {
            db.execute("UPDATE hotel.room SET clean = 'DIRTY' WHERE id = ?::uuid", old);
            if (stock.free(companies.get().today(), r.date("departure"), r.id()).stream().noneMatch(x -> x.id().equals(room)) && r.date("departure").isAfter(companies.get().today())) throw Problem.conflict("This room is not free until they leave.");
        }
        set(r, with("roomId", room), room == null ? "room taken back" : "moved to room " + db.fetchSingle("SELECT name FROM hotel.room WHERE id = ?::uuid", room).get(0));
    }

    /** Gives every arrival of these days a room: the type they booked, clean ones first. @return how many got one */
    int assign(LocalDate from, LocalDate to) {
        stock.lock();
        int done = 0;
        for (var id : db.fetch("SELECT id FROM hotel.reservation WHERE state = 'BOOKED' AND room_id IS NULL AND archived_at IS NULL AND arrival BETWEEN ?::date AND ?::date ORDER BY departure - arrival DESC, arrival, id", from, to).getValues(0, UUID.class)) {
            var r = records.getObject().lock(RESERVATION, id);
            var room = stock.free(r.date("arrival"), r.date("departure"), id).stream().filter(x -> x.type().equals(r.link("typeId"))).min(java.util.Comparator.comparing((Stock.Room x) -> x.clean().equals("DIRTY")).thenComparing(x -> gap(x.id(), r.date("arrival")))).orElse(null);
            if (room == null) continue;
            set(r, with("roomId", room.id()), "got room " + room.name());
            done++;
        }
        return done;
    }
    /** Days the room stands empty before: the smallest hole is filled first, so long stays still fit elsewhere. */
    private long gap(UUID room, LocalDate day) {
        var last = db.fetchSingle("SELECT max(upper(during)) FROM hotel.taken WHERE room_id = ?::uuid AND upper(during) <= ?::date", room, day).get(0, LocalDate.class);
        return last == null ? 10_000 : ChronoUnit.DAYS.between(last, day);
    }

    /** What cancelling costs now, by the rules of the price they chose. */
    BigDecimal fee(Rec r) {
        if (r.is("state", "OFFER") || r.get("freeUntil") != null && !companies.get().today().isAfter(r.date("freeUntil"))) return BigDecimal.ZERO;
        var nights = nights(r.id()).values().stream().toList();
        if (nights.isEmpty()) return BigDecimal.ZERO;
        var all = nights.stream().map(x -> x.room().add(x.board())).reduce(BigDecimal.ZERO, BigDecimal::add);
        var kind = r.link("planId") == null ? "FIRST" : db.fetchSingle("SELECT fee FROM hotel.plan WHERE id = ?::uuid", r.link("planId")).get(0, String.class);
        return round(kind.equals("ALL") ? all : kind.equals("HALF") ? all.multiply(new BigDecimal("0.5")) : nights.getFirst().room().add(nights.getFirst().board()));
    }
    void cancel(Rec r) { cancel(r, null); }
    void cancel(Rec r, String reason) {
        var fee = fee(r);
        set(r, with("state", "CANCELLED", "cancelledAt", now(), "cancelReason", reason, "cancelFee", fee), "cancelled");
    }
    void noShow(Rec r) {
        if (companies.get().today().isBefore(r.date("arrival"))) throw Problem.conflict("They come on " + companies.get().date(r.date("arrival")) + ".");
        set(r, with("state", "NO_SHOW", "cancelledAt", now(), "cancelFee", fee(r)), "did not come");
    }
    void back(Rec r) {
        bills.undoAll(RESERVATION, r.id(), "fee", "The reservation counts again");
        stock.lock();
        var sold = r.link("roomId") == null ? r.link("typeId") : db.fetchSingle("SELECT type_id FROM hotel.room WHERE id = ?::uuid", r.link("roomId")).get(0, UUID.class);
        if (Stock.least(stock.left(r.date("arrival"), r.date("departure"), r.id(), r.link("groupId")).get(sold)) <= 0) throw Problem.conflict("No room of this kind is free any more for these nights.");
        set(r, with("state", "BOOKED", "cancelledAt", null, "cancelReason", null, "cancelFee", null), "put back to booked");
    }
    static boolean feeOpen(Rec r) { return (r.is("state", "CANCELLED") || r.is("state", "NO_SHOW")) && r.number("cancelFee") != null && r.number("cancelFee").signum() > 0; }
    void chargeFee(Rec r) {
        if (!bills.charge(RESERVATION, r.id(), Charge.of("fee", (r.is("state", "NO_SHOW") ? "Did not come" : "Cancelled late") + ", " + companies.get().date(r.date("arrival")), companies.get().today(), r.number("cancelFee")).item(db.fetchSingle("SELECT item_id FROM hotel.room_type WHERE id = ?::uuid", r.link("typeId")).get(0, UUID.class)))) throw Problem.conflict("This is on the bill already.");
        set(r, with(), "fee charged");
    }

    // ---- messages

    String address(Rec r) { return webUrl + "/stay/" + Actor.current().requireCompany() + "/" + db.fetchSingle("SELECT stay_key FROM hotel.reservation WHERE id = ?::uuid", r.id()).get(0); }
    private String facts(Rec r) {
        var c = companies.get();
        return db.fetchSingle("SELECT name FROM hotel.room_type WHERE id = ?::uuid", r.link("typeId")).get(0) + ", " + c.date(r.date("arrival")) + " to " + c.date(r.date("departure")) + ", " + r.get("nights") + (n(r.get("nights")) == 1 ? " night, " : " nights, ") + (n(r.get("adults")) + n(r.get("children"))) + (n(r.get("adults")) + n(r.get("children")) == 1 ? " person" : " people");
    }

    /** Tells the customer about a new or changed reservation. Guests of a group hear from the person who booked it. */
    private void tell(Rec r) {
        if (r.link("groupId") != null || r.is("channel", "WALK_IN")) return;
        var to = db.fetchSingle("SELECT name, email FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
        if (to.get(1) == null) return;
        var told = db.fetchSingle("SELECT told FROM hotel.reservation WHERE id = ?::uuid", r.id()).get(0, String.class);
        var state = r.text("state");
        if (state.equals("CANCELLED")) {
            if (told == null) return;
            db.execute("UPDATE hotel.reservation SET told = NULL WHERE id = ?::uuid", r.id());
            var fee = r.number("cancelFee");
            jobs.add(Email.KIND, new Email(to.get(1, String.class), "Cancelled: " + r.text("number"), "Hello " + to.get(0) + ",\n\nYour reservation " + r.text("number") + " is cancelled:\n" + facts(r) + ".\n\n" + (fee != null && fee.signum() > 0 ? "By the terms of this price, cancelling now costs " + money(fee) + ".\n\n" : "") + companies.get().name()));
            return;
        }
        if (!COMING.contains(state) || r.date("departure").isBefore(companies.get().today())) return;
        var now = String.join("|", state, String.valueOf(r.date("arrival")), String.valueOf(r.date("departure")), String.valueOf(r.link("typeId")), r.number("total").stripTrailingZeros().toPlainString());
        if (now.equals(told)) return;
        db.execute("UPDATE hotel.reservation SET told = ? WHERE id = ?::uuid", now, r.id());
        var s = settings.get();
        var days = Math.max(1, ChronoUnit.DAYS.between(companies.get().today(), r.date("departure")) + 1);
        links.send(RESERVATION, r.id(), Duration.ofDays(days), to.get(1, String.class), (state.equals("OFFER") ? "Our offer " : told == null || told.startsWith("OFFER") ? "Your reservation " : "Your reservation has changed: ") + r.text("number"), "Hello " + to.get(0) + ",\n\n" + facts(r) + ".\nPrice: " + money(r.number("total")) + ".\n"
                + (state.equals("OFFER") && r.get("offerUntil") != null ? "We keep the room for you until " + companies.get().date(r.date("offerUntil")) + ".\n" : "Rooms are ready from " + s.comes() + ". Please leave by " + s.leaves() + " on the last day.\n")
                + (r.number("deposit") != null && r.number("deposit").signum() > 0 ? "Deposit: " + money(r.number("deposit")) + ".\n" : "") + (r.get("freeUntil") == null ? "This price cannot be cancelled free of charge.\n" : "You can cancel free of charge until " + companies.get().date(r.date("freeUntil")) + ".\n")
                + (s.register() && state.equals("BOOKED") ? "\nCheck in online and save time at the desk:\n" + address(r) + "\n" : "") + "\nSee everything" + (state.equals("OFFER") ? ", and accept it," : "") + " here:");
    }
    private String money(BigDecimal x) { return companies.get().currencyCode() + " " + companies.get().money(x); }

    /** Every morning: a reminder before arrival, and offers that nobody accepted give their rooms back. */
    void daily(LocalDate today) {
        for (var id : db.fetch("SELECT id FROM hotel.reservation WHERE state = 'OFFER' AND offer_until < ?::date AND archived_at IS NULL ORDER BY id LIMIT 1000", today).getValues(0, UUID.class)) cancel(records.getObject().lock(RESERVATION, id), "The offer ended");
        var s = settings.get();
        if (s.remindDays() > 0) for (var id : db.fetch("SELECT id FROM hotel.reservation WHERE state = 'BOOKED' AND arrival = ?::date + ?::int AND (told IS NOT NULL OR ?) AND reminded_at IS NULL AND created_at < now() - interval '1 day' AND archived_at IS NULL ORDER BY id LIMIT 1000", today, s.remindDays(), s.texts()).getValues(0, UUID.class)) {
            var r = records.getObject().lock(RESERVATION, id);
            var to = db.fetchSingle("SELECT name, email, phone FROM contacts.contact WHERE id = ?::uuid", r.link("contactId"));
            if (s.texts()) texting.send(to.get(2, String.class), "We look forward to seeing you on " + companies.get().date(r.date("arrival")) + ". Your room is ready from " + s.comes() + ". " + (s.register() && r.get("registeredAt") == null ? "Check in online: " : "Your stay: ") + address(r) + " " + companies.get().name(), "stay " + id);
            db.execute("UPDATE hotel.reservation SET reminded_at = now() WHERE id = ?::uuid", id);
            if (to.get(1) != null) jobs.add(Email.KIND, new Email(to.get(1, String.class), "We look forward to seeing you on " + companies.get().date(r.date("arrival")), "Hello " + to.get(0) + ",\n\n" + facts(r) + ".\nYour room is ready from " + s.comes() + ".\n\n" + (r.get("registeredAt") == null ? "Check in online and tell us when you arrive:\n" : "Your stay:\n") + address(r) + "\n\n" + companies.get().name()));
        }
        db.execute("DELETE FROM hotel.guest_card WHERE reservation_id IN (SELECT id FROM hotel.reservation WHERE departure < ?::date - ?::int AND state <> 'IN_HOUSE')", today, s.keepCards());
    }
}
