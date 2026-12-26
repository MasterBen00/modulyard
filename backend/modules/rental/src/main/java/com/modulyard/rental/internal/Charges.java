package com.modulyard.rental.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Every reason for money on a contract, one row each. Nothing is changed afterwards: a correction is a row too. */
@Component
class Charges {

    /** One part of the calculation, such as "2 days at 600". */
    record Step(String text, long count, BigDecimal price, BigDecimal amount) {}
    record Charge(UUID id, UUID line, String kind, String text, OffsetDateTime from, OffsetDateTime to, int quantity, BigDecimal amount, List<Step> steps, String reason, UUID damage, UUID undoes, UUID bill, UUID taxGroup, OffsetDateTime at, String person) {}

    /** What the customer agreed to about damage. */
    record Cover(String name, BigDecimal percent, BigDecimal most, boolean missing, String about) {
        BigDecimal price(BigDecimal rent, int decimals) { return rent.multiply(percent).divide(BigDecimal.valueOf(100), decimals, java.math.RoundingMode.HALF_UP); }
    }

    private static final List<String> RENT = List.of("RENT", "EXTENSION", "SHORTER", "EARLY");

    private final DSLContext db;
    private final JsonMapper json;

    Charges(DSLContext db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    void add(UUID contract, Contracts.Hire h, String kind, String text, ZonedDateTime from, ZonedDateTime to, BigDecimal amount, List<Step> steps, String reason) {
        if (amount.signum() == 0 && !kind.equals("RENT")) return;
        spread(contract, h, kind, text, from, to, amount, steps, reason);
        // The cover is a part of the rent, so it grows and shrinks with it.
        var cover = RENT.contains(kind) ? cover(contract) : null;
        if (cover == null) return;
        var price = cover.price(amount, amount.scale());
        if (price.signum() != 0) spread(contract, h, "COVER", cover.name(), from, to, price, List.of(new Step(cover.percent().stripTrailingZeros().toPlainString() + "% of the rent", 1, price, price)), null);
    }

    /** Billed by the month, rent becomes one row for each month, due when that month begins. Less rent first takes away what is due last. */
    private void spread(UUID contract, Contracts.Hire h, String kind, String text, ZonedDateTime from, ZonedDateTime to, BigDecimal amount, List<Step> steps, String reason) {
        boolean cover = kind.equals("COVER");
        if (!cover && !RENT.contains(kind) || amount.signum() == 0 || !db.fetchSingle("SELECT billed = 'MONTHLY' FROM rental.contract WHERE id = ?::uuid", contract).get(0, Boolean.class)) {
            row(contract, h.line(), h.item(), h.unit(), kind, text, from, to, h.quantity(), amount, steps, reason, h.terms().taxGroup(), null, null);
            return;
        }
        if (amount.signum() < 0) {
            var rest = amount.negate();
            for (var due : db.fetch("""
                    SELECT due_on, sum(amount) FROM rental.charge WHERE contract_id = ?::uuid AND line_id = ?::uuid AND (kind = 'COVER') = ? AND kind IN ('RENT', 'EXTENSION', 'SHORTER', 'EARLY', 'COVER') AND bill_id IS NULL AND due_on > ?::date
                     GROUP BY due_on HAVING sum(amount) > 0 ORDER BY due_on DESC""", contract, h.line(), cover, LocalDate.now(h.from().getZone()))) {
                var part = rest.min(due.get(1, BigDecimal.class)).negate();
                row(contract, h.line(), h.item(), h.unit(), kind, text, from, to, h.quantity(), part, steps, reason, h.terms().taxGroup(), null, due.get(0, LocalDate.class));
                rest = rest.add(part);
                if (rest.signum() == 0) return;
            }
            row(contract, h.line(), h.item(), h.unit(), kind, text, from, to, h.quantity(), rest.negate(), steps, reason, h.terms().taxGroup(), null, null);
            return;
        }
        var starts = new java.util.ArrayList<>(List.of(from));
        for (int month = 1; h.from().plusMonths(month).isBefore(to); month++) if (h.from().plusMonths(month).isAfter(from)) starts.add(h.from().plusMonths(month));
        starts.add(to);
        var all = BigDecimal.valueOf(java.time.Duration.between(from, to).toSeconds());
        var rest = amount;
        int count = starts.size() - 1;
        for (int i = 0; i < count; i++) {
            var length = BigDecimal.valueOf(java.time.Duration.between(starts.get(i), starts.get(i + 1)).toSeconds());
            var part = i == count - 1 ? rest : amount.multiply(length).divide(all, amount.scale(), java.math.RoundingMode.HALF_UP).min(rest);
            rest = rest.subtract(part);
            if (part.signum() == 0) continue;
            row(contract, h.line(), h.item(), h.unit(), kind, count == 1 ? text : text + ", part " + (i + 1) + " of " + count, starts.get(i), starts.get(i + 1), h.quantity(), part, count == 1 ? steps : List.of(new Step("Part " + (i + 1) + " of " + count, 1, part, part)), reason, h.terms().taxGroup(), null, starts.get(i).toLocalDate());
        }
    }

    /** @return null without one */
    Cover cover(UUID contract) {
        var terms = db.fetchSingle("SELECT cover_terms::text FROM rental.contract WHERE id = ?::uuid", contract).get(0, String.class);
        return terms == null ? null : json.readValue(terms, Cover.class);
    }

    UUID row(UUID contract, UUID line, UUID item, UUID unit, String kind, String text, ZonedDateTime from, ZonedDateTime to, int quantity, BigDecimal amount, List<Step> steps, String reason, UUID taxGroup, UUID damage) {
        return row(contract, line, item, unit, kind, text, from, to, quantity, amount, steps, reason, taxGroup, damage, null);
    }

    private UUID row(UUID contract, UUID line, UUID item, UUID unit, String kind, String text, ZonedDateTime from, ZonedDateTime to, int quantity, BigDecimal amount, List<Step> steps, String reason, UUID taxGroup, UUID damage, LocalDate due) {
        return db.fetchSingle("""
                INSERT INTO rental.charge (company_id, contract_id, line_id, item_id, unit_id, kind, text, from_at, to_at, quantity, amount, steps, reason, tax_group_id, damage_id, due_on, made_by)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?::timestamptz, ?::timestamptz, ?, ?, ?::jsonb, ?, ?::uuid, ?::uuid, ?::date, ?::uuid) RETURNING id""",
                Actor.current().requireCompany(), contract, line, item, unit, kind, text, from == null ? null : Contracts.utc(from), to == null ? null : Contracts.utc(to), quantity, amount, json.writeValueAsString(steps), reason, taxGroup, damage, due, Actor.current().userId()).get(0, UUID.class);
    }

    List<Charge> of(UUID contract) {
        return db.resultQuery("""
                SELECT c.id, c.line_id, c.kind, c.text, c.from_at, c.to_at, c.quantity, c.amount, c.steps::text, c.reason, c.damage_id, c.undoes_id, c.bill_id, c.tax_group_id, c.made_at, u.name
                  FROM rental.charge c LEFT JOIN platform.app_user u ON u.id = c.made_by WHERE c.contract_id = ?::uuid ORDER BY c.id""", contract)
                .fetch(r -> new Charge(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class), r.get(5, OffsetDateTime.class), r.get(6, Integer.class), r.get(7, BigDecimal.class),
                        json.readValue(r.get(8, String.class), new TypeReference<List<Step>>() {}), r.get(9, String.class), r.get(10, UUID.class), r.get(11, UUID.class), r.get(12, UUID.class), r.get(13, UUID.class), r.get(14, OffsetDateTime.class), r.get(15, String.class)));
    }

    /** Takes a charge back with a second row. When the first is on an invoice already, the next one corrects it. */
    void undo(UUID charge, String reason) {
        int done = db.execute("""
                INSERT INTO rental.charge (company_id, contract_id, line_id, item_id, unit_id, kind, text, from_at, to_at, quantity, amount, reason, tax_group_id, damage_id, due_on, undoes_id, made_by)
                SELECT company_id, contract_id, line_id, item_id, unit_id, kind, 'Taken back: ' || text, from_at, to_at, quantity, -amount, ?, tax_group_id, damage_id, due_on, id, ?::uuid FROM rental.charge WHERE id = ?::uuid AND undoes_id IS NULL
                ON CONFLICT (company_id, undoes_id) DO NOTHING""", reason, Actor.current().userId(), charge);
        if (done == 0) throw Problem.conflict("This was taken back already.");
    }

    /** What follows from the signed lines. Charges that somebody typed in stay. */
    void undoAll(UUID contract, String reason) {
        db.fetch("SELECT id FROM rental.charge c WHERE contract_id = ?::uuid AND undoes_id IS NULL AND line_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM rental.charge u WHERE u.undoes_id = c.id) ORDER BY id", contract).getValues(0, UUID.class).forEach(c -> undo(c, reason));
    }

    BigDecimal total(UUID contract) { return db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM rental.charge WHERE contract_id = ?::uuid", contract).get(0, BigDecimal.class); }
    /** What is on no invoice yet. */
    BigDecimal waiting(UUID contract) { return db.fetchSingle("SELECT coalesce(sum(amount), 0) FROM rental.charge WHERE contract_id = ?::uuid AND bill_id IS NULL", contract).get(0, BigDecimal.class); }
    BigDecimal held(UUID contract) { return db.fetchSingle("SELECT rental.deposit_held(?::uuid)", contract).get(0, BigDecimal.class); }

    /** Stops unless nothing is left to do about money. */
    void checkSettled(UUID contract) {
        if (db.fetchOne("SELECT 1 FROM rental.damage WHERE contract_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL LIMIT 1", contract) != null) throw Problem.conflict("A damage case is still open. Charge or drop it first.");
        if (waiting(contract).signum() != 0) throw Problem.conflict("Something is not on an invoice yet. Make the invoice first.");
        if (held(contract).signum() != 0) throw Problem.conflict("A deposit is still held. Return it, or keep it with a reason.");
    }
}
