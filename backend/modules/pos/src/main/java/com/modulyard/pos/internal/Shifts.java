package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.*;

import com.modulyard.accounting.Ledger;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Opening and closing a till, and the cash in it. */
@Component
class Shifts {

    record Method(UUID methodId, String name, String kind, BigDecimal amount) {}
    record Seller(String name, int receipts, BigDecimal total) {}
    /** @param cash what should be in the drawer: the opening cash, cash sales, less cash given back, and what was put in or taken out */
    record Sums(int receipts, int returns, BigDecimal total, BigDecimal tax, BigDecimal opening, BigDecimal in, BigDecimal out, BigDecimal cash, List<Method> methods, List<Seller> sellers, BigDecimal deposits) {}
    record Count(UUID methodId, BigDecimal counted) {}
    record SettlementAmount(String name, BigDecimal expected, BigDecimal counted, BigDecimal difference) {}
    record Settlement(long revision, List<SettlementAmount> amounts, boolean hasDifference, String explanation, OffsetDateTime explainedAt,
                      String reviewNote, OffsetDateTime reviewedAt, boolean canReview) {}
    record CashMove(UUID key, UUID shiftId, UUID cashierId, UUID reasonId, BigDecimal amount, OffsetDateTime movedAt, String note) {}

    private final DSLContext db;
    private final Records records;
    private final Ledger ledger;
    private final PosRules rules;
    private final Company.Current companies;

    Shifts(DSLContext db, Records records, Ledger ledger, PosRules rules, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.ledger = ledger;
        this.rules = rules;
        this.companies = companies;
    }

    private static void money(String field, BigDecimal amount, String currency) {
        if (amount == null || amount.signum() < 0) throw Problem.invalidField(field, "Enter an amount, or 0.");
        if (amount.stripTrailingZeros().scale() > Company.decimals(currency)) throw Problem.invalidField(field, "This has too many digits after the point.");
    }

    UUID open(UUID till, String device, UUID cashier, String pin, BigDecimal opening) {
        var found = records.lock(TILL, till);
        if (found.archived()) throw Problem.conflict("This till is archived.");
        var open = db.fetchOne("SELECT id, device FROM pos.shift WHERE till_id = ?::uuid AND state = 'OPEN'", till);
        if (open != null) {
            if (open.get(1).equals(device)) return open.get(0, UUID.class);
            throw Problem.conflict("This till is open on another device. Close it there, or let a manager close it under Shifts.");
        }
        if (device == null || device.length() < 16 || device.length() > 64) throw Problem.invalid("This device has no name of its own yet. Reload the page.");
        money("opening", opening, companies.get().currencyCode());
        ledger.account("SALES");
        var who = rules.check(cashier, pin);
        int number = db.fetchSingle("SELECT coalesce(max(number), 0) + 1 FROM pos.shift WHERE till_id = ?::uuid", till).get(0, Integer.class);
        return records.make(SHIFT, Map.of("tillId", till, "number", number, "name", found.text("code") + "-" + number, "state", "OPEN", "cashierId", who.id(), "openedAt", OffsetDateTime.now(), "opening", opening, "device", device, "late", 0));
    }

    Sums sums(UUID shift) {
        var head = db.fetchSingle("SELECT opening, (SELECT coalesce(sum(amount) FILTER (WHERE way = 'IN'), 0) FROM pos.cash_move WHERE shift_id = s.id), (SELECT coalesce(sum(amount) FILTER (WHERE way = 'OUT'), 0) FROM pos.cash_move WHERE shift_id = s.id) FROM pos.shift s WHERE id = ?::uuid", shift);
        var all = db.fetchSingle("SELECT count(*) FILTER (WHERE total >= 0), count(*) FILTER (WHERE total < 0), coalesce(sum(total), 0), coalesce(sum(tax), 0) FROM pos.sale WHERE shift_id = ?::uuid", shift);
        var methods = db.resultQuery("SELECT m.id, m.name, m.kind, coalesce(sum(p.amount) FILTER (WHERE s.id IS NOT NULL), 0) + (SELECT coalesce(sum(d.amount), 0) FROM pos.deposit d WHERE d.method_id = m.id AND d.shift_id = ?::uuid) AS amount FROM pos.method m LEFT JOIN pos.payment p ON p.method_id = m.id LEFT JOIN pos.sale s ON s.id = p.parent_id AND s.shift_id = ?::uuid"
                + " GROUP BY m.id, m.name, m.kind, m.place, m.archived_at HAVING m.archived_at IS NULL OR count(s.id) > 0 ORDER BY m.place, m.name", shift, shift).fetch(r -> new Method(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class)));
        var sellers = db.resultQuery("SELECT c.name, count(*), sum(s.total) FROM pos.sale s JOIN pos.cashier c ON c.id = s.cashier_id WHERE s.shift_id = ?::uuid GROUP BY c.id, c.name ORDER BY 3 DESC", shift).fetch(r -> new Seller(r.get(0, String.class), r.get(1, Integer.class), r.get(2, BigDecimal.class)));
        BigDecimal opening = head.get(0, BigDecimal.class), in = head.get(1, BigDecimal.class), out = head.get(2, BigDecimal.class);
        var cash = methods.stream().filter(m -> m.kind().equals("CASH")).map(Method::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Sums(all.get(0, Integer.class), all.get(1, Integer.class), all.get(2, BigDecimal.class), all.get(3, BigDecimal.class), opening, in, out, opening.add(cash).add(in).subtract(out), methods, sellers,
                db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM pos.deposit WHERE shift_id = ?::uuid", shift).get(0, BigDecimal.class));
    }

    void close(UUID id, String device, UUID cashier, String pin, BigDecimal counted, List<Count> counts, String note) {
        var shift = records.lock(SHIFT, id);
        if (!shift.is("state", "OPEN")) throw Problem.conflict("This shift is closed already.");
        var who = rules.check(cashier, pin);
        if (!shift.text("device").equals(device) && !who.manager()) throw Problem.invalidField("cashierId", "Only a manager can close a till from another device.");
        money("counted", counted, companies.get().currencyCode());
        var sums = sums(id);
        var submitted = new HashMap<UUID, BigDecimal>();
        if (counts != null) for (var count : counts) {
            if (count == null || sums.methods().stream().noneMatch(m -> m.methodId().equals(count.methodId()) && List.of("CARD", "WALLET").contains(m.kind())))
                throw Problem.invalidField("counts", "Enter counts for card or wallet methods on this shift.");
            money("counts", count.counted() == null ? null : count.counted().abs(), companies.get().currencyCode());
            if (submitted.putIfAbsent(count.methodId(), count.counted()) != null)
                throw Problem.invalidField("counts", "Enter each payment method once.");
        }
        var values = new HashMap<String, Object>();
        values.put("state", "CLOSED");
        values.put("closedById", who.id());
        values.put("closedAt", OffsetDateTime.now());
        values.put("counted", counted);
        values.put("note", note == null || note.isBlank() ? null : note.strip());
        var lines = new ArrayList<Map<String, Object>>();
        for (var method : sums.methods()) {
            var line = new HashMap<String, Object>(Map.of("methodId", method.methodId(), "expected", method.amount()));
            if (submitted.containsKey(method.methodId())) line.put("counted", submitted.get(method.methodId()));
            lines.add(line);
        }
        values.put("counts", lines);
        records.set(SHIFT, id, values, "closed");
        compare(id);
    }

    /** Works out the difference again and puts it in the books. Also after a sale arrives late. */
    void compare(UUID id) {
        var shift = records.lock(SHIFT, id);
        if (!shift.is("state", "CLOSED")) return;
        var expected = sums(id).cash();
        var difference = shift.number("counted").subtract(expected);
        records.set(SHIFT, id, Map.of("expected", expected, "difference", difference), "cash compared");
        db.execute("UPDATE pos.shift SET settlement_revision = settlement_revision + 1 WHERE id = ?::uuid", id);
        var booked = db.fetchSingle("SELECT booked FROM pos.shift WHERE id = ?::uuid", id).get(0, BigDecimal.class);
        var more = difference.subtract(booked);
        if (more.signum() == 0) return;
        var till = records.get(TILL, shift.link("tillId"));
        ledger.post(new Ledger.Posting(companies.get().today(), "CASH", "Cash counted at " + shift.text("name"), new Ledger.Source(SHIFT, id, shift.text("name")),
                List.of(Ledger.Line.of(till.link("accountId"), more), Ledger.Line.of(ledger.accountOrAdd("CASH_DIFFERENCE", "6990", "Cash differences", "EXPENSE"), more.negate())), List.of()));
        db.execute("UPDATE pos.shift SET booked = ? WHERE id = ?::uuid", difference, id);
    }

    Settlement settlement(UUID id) {
        var shift = records.get(SHIFT, id);
        if (!shift.is("state", "CLOSED")) throw Problem.conflict("Close the shift before settling it.");
        var rows = db.fetch("""
                SELECT s.settlement_revision, a.name, a.expected, a.counted, e.explanation, e.explained_at,
                       e.explained_by, e.review_note, e.reviewed_at
                FROM pos.shift s
                JOIN pos.shift_settlement_amount a ON a.company_id = s.company_id AND a.shift_id = s.id
                LEFT JOIN pos.shift_settlement e ON e.company_id = s.company_id AND e.shift_id = s.id AND e.revision = s.settlement_revision
                WHERE s.id = ?::uuid ORDER BY a.method_id IS NOT NULL, a.name, a.method_id
                """, id);
        var first = rows.getFirst();
        var amounts = rows.map(r -> {
            var expected = r.get("expected", BigDecimal.class);
            var counted = r.get("counted", BigDecimal.class);
            return new SettlementAmount(r.get("name", String.class), expected, counted, counted.subtract(expected));
        });
        var actor = Actor.current();
        var explainedBy = first.get("explained_by", UUID.class);
        var reviewedAt = first.get("reviewed_at", OffsetDateTime.class);
        return new Settlement(first.get("settlement_revision", Long.class), amounts, amounts.stream().anyMatch(a -> a.difference().signum() != 0),
                first.get("explanation", String.class), first.get("explained_at", OffsetDateTime.class), first.get("review_note", String.class), reviewedAt,
                explainedBy != null && !explainedBy.equals(actor.userId()) && reviewedAt == null && actor.can(PosTypes.REVIEW_SHIFT));
    }

    Settlement settle(UUID id, long revision, String note, boolean review) {
        var actor = Actor.current();
        actor.require(review ? PosTypes.REVIEW_SHIFT : PosTypes.EXPLAIN_SHIFT);
        records.lock(SHIFT, id);
        var current = settlement(id);
        if (revision != current.revision()) throw Problem.conflict("New till activity changed this settlement. Refresh and check the amounts.");
        var text = note == null ? "" : note.strip();
        if (text.length() > 2000 || (!review && text.isEmpty())) throw Problem.invalidField("note", "Enter an explanation of up to 2,000 characters.");
        if (!current.hasDifference()) throw Problem.conflict("This shift is balanced.");
        if (review) {
            if (current.reviewedAt() != null && text.equals(current.reviewNote())) return current;
            if (!current.canReview()) throw Problem.conflict("An outstanding explanation from another person is required.");
            db.execute("""
                    UPDATE pos.shift_settlement SET review_note = ?, reviewed_by = ?::uuid, reviewed_at = now()
                    WHERE shift_id = ?::uuid AND revision = ?
                    """, text, actor.userId(), id, revision);
        } else {
            if (text.equals(current.explanation())) return current;
            if (current.explanation() != null) throw Problem.conflict("Someone already explained this settlement.");
            db.execute("""
                    INSERT INTO pos.shift_settlement (company_id, shift_id, revision, amounts, explanation, explained_by)
                    SELECT ?, ?, ?, jsonb_agg(to_jsonb(a) - 'company_id' - 'shift_id' ORDER BY a.method_id), ?, ?
                    FROM pos.shift_settlement_amount a WHERE a.shift_id = ?::uuid
                    """, actor.requireCompany(), id, revision, text, actor.userId(), id);
        }
        return settlement(id);
    }

    UUID moveCash(CashMove move) {
        var known = db.fetchOne("SELECT id FROM pos.cash_move WHERE client_key = ?", move.key().toString());
        if (known != null) return known.get(0, UUID.class);
        var shift = records.lock(SHIFT, move.shiftId());
        known = db.fetchOne("SELECT id FROM pos.cash_move WHERE client_key = ?", move.key().toString());
        if (known != null) return known.get(0, UUID.class);
        money("amount", move.amount(), companies.get().currencyCode());
        if (move.amount().signum() == 0) throw Problem.invalidField("amount", "Enter an amount above zero.");
        var who = rules.cashier(move.cashierId());
        var reason = records.get(REASON, move.reasonId());
        var till = records.get(TILL, shift.link("tillId"));
        boolean in = reason.is("way", "IN");
        int count = db.fetchSingle("SELECT count(*) + 1 FROM pos.cash_move WHERE shift_id = ?::uuid", shift.id()).get(0, Integer.class);
        var number = shift.text("name") + "-C" + count;
        var values = new HashMap<String, Object>(Map.of("clientKey", move.key().toString(), "number", number, "shiftId", shift.id(), "cashierId", who.id(), "reasonId", reason.id(), "way", reason.text("way"), "amount", move.amount(), "movedAt", within(move.movedAt(), shift)));
        values.put("note", move.note());
        UUID id = Actor.withModuleRights(() -> records.make(CASH_MOVE, values));
        var amount = in ? move.amount() : move.amount().negate();
        ledger.post(new Ledger.Posting(openDay(within(move.movedAt(), shift)), "CASH", reason.text("name") + ", " + till.text("name"), new Ledger.Source(CASH_MOVE, id, number),
                List.of(Ledger.Line.of(till.link("accountId"), amount), Ledger.Line.of(reason.link("accountId"), amount.negate()).about(move.note(), null)), List.of()));
        if (shift.is("state", "CLOSED")) compare(shift.id());
        return id;
    }

    /** A till with a wrong clock must not put a sale in another year. */
    static OffsetDateTime within(OffsetDateTime moment, Rec shift) {
        var now = OffsetDateTime.now();
        var opened = (OffsetDateTime) shift.get("openedAt");
        return moment == null || moment.isAfter(now) ? now : moment.isBefore(opened) ? opened : moment;
    }

    /** The day it happened, or today when the books of that day are closed already. */
    LocalDate openDay(OffsetDateTime moment) {
        var company = companies.get();
        var day = moment.atZoneSameInstant(company.timeZone()).toLocalDate();
        var closed = db.fetchOne("SELECT locked_until FROM accounting.settings");
        return closed == null || closed.get(0) == null || day.isAfter(closed.get(0, LocalDate.class)) ? day : company.today();
    }
}
