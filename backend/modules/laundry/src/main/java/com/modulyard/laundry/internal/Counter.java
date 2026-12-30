package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;
import static com.modulyard.laundry.internal.LaundryStore.*;
import static com.modulyard.laundry.internal.LaundryTypes.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class Counter {

    record Take(UUID requestId, UUID contactId, LocalDate promisedOn, boolean express, boolean accountSale, String note, List<Line> lines) {}
    record Line(UUID rateId, Integer count, BigDecimal kg, String colour, String brand, String stains, String damage, BigDecimal declaredValue,
                List<String> wishes, boolean noTumble, boolean noBleach, List<String> noChemicals, Integer maxHeat, UUID prepaidId) {}
    record Cancel(String reason) {}
    record Rate(UUID id, String name, String service, String unit, BigDecimal minimum, BigDecimal price, UUID item) {
        Family family() { return new Family(name.toLowerCase(Locale.ROOT), service, unit); }
    }
    record Family(String name, String service, String unit) {}
    record Quoted(Line line, Rate rate, int pieces, BigDecimal quantity, BigDecimal amount) {}
    record Ticket(UUID id, String number, String state, LocalDate promisedOn, BigDecimal total, BigDecimal paid, boolean accountSale,
                  String address, String storageText, List<Map<String, Object>> pieces, List<String> missing) {}

    private static final String RATES = "SELECT id, name, service, unit, minimum, price, item_id FROM laundry.rate";
    private final DSLContext db;
    private final LaundryStore store;
    private final LaundrySettings settings;
    private final Numbers numbers;
    private final RunningBills bills;
    private final LaundryLetters letters;
    private final String web;

    Counter(DSLContext db, LaundryStore store, LaundrySettings settings, Numbers numbers, RunningBills bills, LaundryLetters letters, @Value("${modulyard.web-url}") String web) {
        this.db = db;
        this.store = store;
        this.settings = settings;
        this.numbers = numbers;
        this.bills = bills;
        this.letters = letters;
        this.web = web;
    }

    private static Rate rate(org.jooq.Record r) {
        return new Rate(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, UUID.class));
    }

    List<Rate> rates() {
        return db.resultQuery("""
                SELECT DISTINCT ON (lower(name),service,unit) id, name, service, unit, minimum, price, item_id
                  FROM laundry.rate WHERE archived_at IS NULL AND starts_on <= ?::date AND minimum = 0
                 ORDER BY lower(name), service, unit, starts_on DESC
                """, store.today()).fetch(Counter::rate);
    }

    Rate rate(UUID id) {
        var r = db.fetchOne(RATES + " WHERE id = ?::uuid AND archived_at IS NULL AND starts_on <= ?::date", id, store.today());
        if (r == null) throw Problem.invalidField("rateId", "Choose a current laundry price.");
        return rate(r);
    }

    private Rate band(Family f, BigDecimal weight) {
        var r = db.fetchOne(RATES + """
                 WHERE lower(name) = ? AND service = ? AND unit = ? AND minimum <= ? AND starts_on <= ?::date AND archived_at IS NULL
                 ORDER BY starts_on DESC, minimum DESC LIMIT 1
                """, f.name(), f.service(), f.unit(), weight, store.today());
        if (r == null) throw Problem.invalidField("rateId", "There is no price for this quantity.");
        return rate(r);
    }

    private List<Quoted> quote(Take take, LaundrySettings.Values plan) {
        if (take.lines() == null || take.lines().isEmpty() || take.lines().size() > 100) throw Problem.invalidField("lines", "Add 1 to 100 lines.");
        var found = new ArrayList<Quoted>();
        var totals = new HashMap<Family, BigDecimal>();
        for (var line : take.lines()) {
            if (line == null) throw Problem.invalidField("lines", "Fill in each line.");
            var rate = rate(line.rateId());
            int pieces = rate.unit().equals("KG") ? 1 : line.count() == null ? 0 : line.count();
            if (pieces < 1 || pieces > 250) throw Problem.invalidField("count", "Enter 1 to 250 pieces on a line.");
            var units = rate.unit().equals("KG") ? quantity("kg", line.kg(), 3, true) : BigDecimal.valueOf(pieces);
            if (line.prepaidId() != null && !rate.unit().equals("PIECE")) throw Problem.invalidField("prepaidId", "Packages cover individual pieces.");
            wordList("wishes", line.wishes());
            wordList("noChemicals", line.noChemicals());
            if (line.maxHeat() != null && (line.maxHeat() < 0 || line.maxHeat() > 120)) throw Problem.invalidField("maxHeat", "Enter 0 to 120 °C.");
            if (line.declaredValue() != null) store.money("declaredValue", line.declaredValue(), false);
            if (line.prepaidId() == null) totals.merge(rate.family(), units, BigDecimal::add);
            found.add(new Quoted(line, rate, pieces, units, BigDecimal.ZERO));
        }

        var surcharge = take.express() ? plan.expressPercent().movePointLeft(2) : BigDecimal.ZERO;
        return found.stream().map(q -> {
            var rate = band(q.rate().family(), totals.getOrDefault(q.rate().family(), BigDecimal.ZERO));
            var base = q.line().prepaidId() == null ? rate.price() : BigDecimal.ZERO;
            var price = base.add(rate.price().multiply(surcharge));
            var amount = store.round(price.multiply(q.rate().unit().equals("KG") ? q.quantity() : BigDecimal.ONE));
            return new Quoted(q.line(), rate, q.pieces(), q.quantity(), amount);
        }).toList();
    }

    Ticket take(Take take) {
        var actor = Actor.current();
        actor.require(COUNTER);
        if (take.accountSale()) actor.require(CREDIT_SALE);
        store.gate();
        var old = store.request(TICKET, take.requestId());
        if (old != null) return read(store.get(TICKET, old), true);
        if (take.contactId() == null && take.accountSale()) throw Problem.invalidField("contactId", "Choose a customer to put this order on account.");
        var contact = take.contactId() == null ? settings.walkIn() : store.customer(take.contactId());
        var plan = settings.get();
        var quote = quote(take, plan);
        int count = quote.stream().mapToInt(Quoted::pieces).sum();
        if (count > 500) throw Problem.invalidField("lines", "Take up to 500 tagged pieces or bags in one order.");
        var today = store.today();
        var due = promised(today, take.promisedOn(), take.express(), count, plan);
        for (var q : quote) if (q.line().prepaidId() != null) spend(q, contact, today);
        var total = quote.stream().map(q -> q.amount().multiply(BigDecimal.valueOf(q.pieces()))).reduce(BigDecimal.ZERO, BigDecimal::add);
        var number = numbers.next("LDY", today);
        var ticket = store.make(TICKET, "number", number, "contactId", contact, "takenOn", today, "promisedOn", due, "pieceCount", count,
                "express", take.express(), "accountSale", take.accountSale(), "state", "WORK", "total", total, "note", optional("note", take.note(), 2000));
        store.remember(TICKET, ticket, take.requestId());
        db.execute("UPDATE laundry.ticket SET walk_in = ?, steps = ?::text[] WHERE id = ?::uuid", take.contactId() == null, plan.steps().toArray(String[]::new), ticket);
        bills.open(TICKET, ticket, contact, number, null);
        int position = 0;
        for (var q : quote) {
            var line = q.line();
            if (q.amount().signum() > 0) bills.charge(TICKET, ticket, Charge.of("line:" + position, q.rate().name() + " · " + service(q.rate().service()), today, q.amount()).times(BigDecimal.valueOf(q.pieces())).item(q.rate().item()));
            for (int n = 0; n < q.pieces(); n++) {
                var piece = store.make(PIECE, "ticketId", ticket, "rateId", q.rate().id(), "prepaidId", line.prepaidId(), "tag", number + "/" + (++position),
                        "name", q.rate().name(), "service", q.rate().service(), "quantity", q.rate().unit().equals("KG") ? q.quantity() : BigDecimal.ONE, "amount", q.amount(),
                        "colour", optional("colour", line.colour(), 60), "brand", optional("brand", line.brand(), 80), "stains", optional("stains", line.stains(), 1000), "damage", optional("damage", line.damage(), 1000),
                        "declaredValue", line.declaredValue() == null ? BigDecimal.ZERO : line.declaredValue(), "wishes", line.wishes() == null ? new String[0] : line.wishes().toArray(String[]::new),
                        "noTumble", line.noTumble(), "noBleach", line.noBleach(), "noChemicals", line.noChemicals() == null ? null : line.noChemicals().toArray(String[]::new),
                        "maxHeat", line.maxHeat(), "step", "Received");
                event(piece, "Received", null);
            }
        }
        return read(store.get(TICKET, ticket), true);
    }

    private void spend(Quoted q, UUID contact, LocalDate today) {
        var family = q.rate().family();
        int used = db.execute("""
                UPDATE laundry.prepaid p SET remaining = remaining - ?, version = p.version + 1, updated_at = now()
                 FROM laundry.rate r, accounting.receipt a, accounting.invoice i
                 WHERE p.id = ?::uuid AND p.contact_id = ?::uuid AND p.rate_id = r.id AND a.id = p.payment_id AND i.id = p.invoice_id
                   AND a.state = 'POSTED' AND a.archived_at IS NULL AND i.state IN ('OPEN','PAID') AND i.archived_at IS NULL AND i.balance = 0 AND lower(r.name) = ? AND r.service = ? AND r.unit = 'PIECE'
                   AND p.archived_at IS NULL AND p.expires_on >= ?::date AND p.remaining >= ?
                """, q.pieces(), q.line().prepaidId(), contact, family.name(), family.service(), today, q.pieces());
        if (used != 1) throw Problem.invalidField("prepaidId", "This package is expired, unpaid, for different pieces, or has too few pieces left.");
    }

    private static void wordList(String field, List<String> values) {
        if (values != null && (values.size() > 10 || values.stream().anyMatch(v -> v == null || v.isBlank() || v.length() > 40)))
            throw Problem.invalidField(field, "Use up to ten short entries.");
    }

    private LocalDate promised(LocalDate today, LocalDate chosen, boolean express, int count, LaundrySettings.Values plan) {
        if (count > plan.piecesADay()) throw Problem.invalidField("lines", "This order has more pieces than fit in a day.");
        var day = today;
        int left = express ? 0 : plan.leadDays();
        while (left > 0) if (plan.open(day = day.plusDays(1))) left--;
        if (chosen != null) {
            if (chosen.isBefore(day) || chosen.isAfter(today.plusDays(366)) || !plan.open(chosen)) throw Problem.invalidField("promisedOn", "Choose an open day with enough time to finish.");
            if (!fits(chosen, count, plan)) throw Problem.invalidField("promisedOn", "This day is full. Choose another day.");
            return chosen;
        }
        for (var last = today.plusDays(366); !day.isAfter(last); day = day.plusDays(1)) if (plan.open(day) && fits(day, count, plan)) return day;
        throw Problem.invalidField("promisedOn", "There is no room in the calendar.");
    }

    private boolean fits(LocalDate day, int count, LaundrySettings.Values plan) {
        return db.fetchSingle("SELECT coalesce(sum(piece_count),0) FROM laundry.ticket WHERE promised_on = ?::date AND state <> 'CANCELLED'", day).get(0, Long.class) + count <= plan.piecesADay();
    }

    Ticket read(Rec order, boolean atCounter) {
        var pieces = db.fetch("""
                SELECT id, tag, name, service, quantity, step, progress, place, handed_out AS "handedOut", missing, written_off AS "writtenOff", colour, brand, stains, damage, photo,
                       declared_value AS "declaredValue", wishes, no_tumble AS "noTumble", no_bleach AS "noBleach", no_chemicals AS "noChemicals", max_heat AS "maxHeat"
                  FROM laundry.piece WHERE ticket_id = ?::uuid ORDER BY split_part(tag,'/',2)::int
                """, order.id()).map(Rows::plain);
        var missing = pieces.stream().filter(p -> Boolean.TRUE.equals(p.get("missing")) && !Boolean.TRUE.equals(p.get("writtenOff"))).map(p -> p.get("tag").toString()).toList();
        return new Ticket(order.id(), order.text("number"), order.text("state"), order.date("promisedOn"), order.number("total"), paid(order.id()), order.yes("accountSale"),
                atCounter ? address(order.id()) : null, settings.get().storageText(), pieces, missing);
    }

    BigDecimal paid(UUID id) { return bills.paid(TICKET, id); }

    UUID tag(String given) {
        var tag = required("tag", given, 100);
        var r = db.fetchOne("SELECT id FROM laundry.piece WHERE tag = upper(?) AND archived_at IS NULL", tag);
        if (r == null) throw Problem.invalidField("tag", "This tag was not found.");
        return r.get(0, UUID.class);
    }

    List<String> steps(UUID order) {
        return List.of(db.fetchSingle("SELECT steps FROM laundry.ticket WHERE id = ?::uuid", order).get(0, String[].class));
    }

    void event(UUID piece, String verb, String detail) {
        db.execute("""
                INSERT INTO laundry.piece_event (company_id,piece_id,verb,detail,person,person_id,on_date)
                VALUES (?::uuid,?::uuid,?,?,(SELECT name FROM platform.app_user WHERE id = ?::uuid),?::uuid,?::date)
                """, company(), piece, verb, detail, Actor.current().userId(), Actor.current().userId(), store.today());
    }

    void refresh(Rec ticket) {
        var r = db.fetchSingle("""
                SELECT count(*) FILTER (WHERE handed_out OR written_off)::int, count(*) FILTER (WHERE NOT handed_out AND NOT written_off AND (missing OR progress < ?))::int
                  FROM laundry.piece WHERE ticket_id = ?::uuid
                """, steps(ticket.id()).size(), ticket.id());
        int out = r.get(0, Integer.class), work = r.get(1, Integer.class);
        int count = (int) ticket.get("pieceCount");
        String state = out == count ? "OUT" : out > 0 ? "PART" : work == 0 ? "READY" : "WORK";
        var ready = work == 0 && out < count;
        var wasReady = ticket.date("readyOn") != null;
        if (!ticket.is("state", state) || ready != wasReady)
            store.set(TICKET, ticket.id(), "pieces updated", "state", state, "readyOn", ready ? wasReady ? ticket.date("readyOn") : store.today() : null);
        if (ready && !wasReady && db.execute("UPDATE laundry.ticket SET ready_told = true WHERE id = ?::uuid AND NOT ready_told", ticket.id()) == 1)
            letters.order(ticket, "Your laundry is ready", "Your order " + ticket.text("number") + " is ready to collect.", address(ticket.id()), "ready");
    }

    /** For an order that was taken by mistake. Work that has begun cannot be taken back, and money goes back first. */
    void cancel(UUID id, String given) {
        Actor.current().require(COUNTER);
        store.gate();
        var ticket = store.lock(TICKET, id);
        var reason = required("reason", given, 500);
        if (ticket.is("state", "CANCELLED")) throw Problem.conflict("This order is cancelled already.");
        if (paid(id).signum() != 0) throw Problem.conflict("Give the payment back first.");
        var pieces = db.fetch("SELECT id, prepaid_id, progress, handed_out, missing, written_off FROM laundry.piece WHERE ticket_id = ?::uuid ORDER BY id FOR UPDATE", id);
        if (pieces.stream().anyMatch(p -> p.get(2, Integer.class) > 0 || p.get(3, Boolean.class) || p.get(4, Boolean.class) || p.get(5, Boolean.class))
                || db.fetchOne("SELECT 1 FROM laundry.piece_event e JOIN laundry.piece p ON p.id = e.piece_id WHERE p.ticket_id = ?::uuid AND e.verb <> 'Received' LIMIT 1", id) != null
                || db.fetchOne("SELECT 1 FROM laundry.stop WHERE ticket_id = ?::uuid AND state = 'WAITING' LIMIT 1", id) != null
                || db.fetchOne("SELECT 1 FROM laundry.claim c JOIN laundry.piece p ON p.id = c.piece_id WHERE p.ticket_id = ?::uuid LIMIT 1", id) != null)
            throw Problem.conflict("Work on this order has begun, or a driver will deliver it.");
        for (var p : pieces) {
            if (p.get(1) != null) db.execute("UPDATE laundry.prepaid SET remaining = remaining + 1, version = version + 1, updated_at = now() WHERE id = ?::uuid", p.get(1));
            store.set(PIECE, p.get(0, UUID.class), "order cancelled", "writtenOff", true, "step", "Cancelled");
            event(p.get(0, UUID.class), "Cancelled", reason);
        }
        bills.undoAll(TICKET, id, "", reason);
        store.set(TICKET, id, "cancelled: " + reason, "state", "CANCELLED", "total", BigDecimal.ZERO);
    }

    void handOut(UUID id, List<String> tags, boolean all, String permission) {
        Actor.current().require(permission);
        store.gate();
        var ticket = store.lock(TICKET, id);
        if (!ticket.yes("accountSale") && paid(id).compareTo(ticket.number("total")) < 0) throw Problem.conflict("Take payment before handing out laundry.");
        if (!all && (tags == null || tags.isEmpty() || tags.size() > 500)) throw Problem.invalidField("tags", "Scan the tags to hand out.");
        var rows = db.fetch("SELECT id, tag, progress, missing, handed_out, written_off FROM laundry.piece WHERE ticket_id = ?::uuid ORDER BY id FOR UPDATE", id);
        var wanted = all ? new HashSet<String>() : new HashSet<>(tags.stream().map(t -> required("tags", t, 100).toUpperCase(Locale.ROOT)).toList());
        int last = steps(id).size();
        boolean any = false;
        for (var r : rows) {
            if (!all && !wanted.remove(r.get("tag", String.class))) continue;
            if (r.get("handed_out", Boolean.class) || r.get("written_off", Boolean.class)) continue;
            if (r.get("missing", Boolean.class) || r.get("progress", Integer.class) != last) throw Problem.conflict(r.get("tag", String.class) + " is not ready.");
            var piece = r.get("id", UUID.class);
            store.set(PIECE, piece, "handed out", "handedOut", true, "place", null);
            event(piece, "Handed out", null);
            any = true;
        }
        if (!wanted.isEmpty()) throw Problem.invalidField("tags", "A tag belongs to another order.");
        if (!any) throw Problem.conflict("These pieces are already handed out.");
        refresh(ticket);
    }

    String address(UUID order) {
        var key = db.fetchSingle("SELECT public_key FROM laundry.ticket WHERE id = ?::uuid", order).get(0, UUID.class);
        return web + "/laundry-order/" + company() + "/" + key;
    }
    static String service(String code) {
        return switch (code) { case "DRY_CLEAN" -> "Dry clean"; case "IRON" -> "Iron"; case "REPAIR" -> "Repair"; default -> "Wash"; };
    }
}
