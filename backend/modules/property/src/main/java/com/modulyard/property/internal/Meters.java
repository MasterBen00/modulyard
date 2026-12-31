package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.property.internal.Charges.Step;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What meters show, and what that costs by the price steps. */
@Component
class Meters {

    private record Before(LocalDate date, BigDecimal value) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Charges charges;
    private final Company.Current companies;

    Meters(DSLContext db, ObjectProvider<Records> records, Charges charges, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.charges = charges;
        this.companies = companies;
    }

    void checkTariff(Draft d) {
        d.setIfEmpty("fixed", BigDecimal.ZERO);
        var steps = d.lines("steps");
        if (steps.isEmpty()) d.problem("steps", "Add at least one price.");
        BigDecimal before = BigDecimal.ZERO;
        for (int i = 0; i < steps.size(); i++) {
            var to = (BigDecimal) steps.get(i).get("upTo");
            if (to == null && i < steps.size() - 1) d.problem("steps." + i + ".upTo", "Only the last step has no end.");
            if (to != null && i == steps.size() - 1) d.problem("steps." + i + ".upTo", "Leave this empty in the last step.");
            if (to != null && to.compareTo(before) <= 0) d.problem("steps." + i + ".upTo", "This has to be more than the step before.");
            if (to != null) before = to;
        }
    }

    void checkMeter(Draft d) {
        d.setIfEmpty("startValue", BigDecimal.ZERO);
        if (d.link("unitId") != null) d.set("propertyId", db.fetchSingle("SELECT property_id FROM property.unit WHERE id = ?::uuid", d.link("unitId")).get(0));
        if (d.before() != null && (!d.before().number("startValue").equals(d.number("startValue")) || !d.before().date("startDate").equals(d.date("startDate"))) && db.fetchOne("SELECT 1 FROM property.reading WHERE meter_id = ?::uuid LIMIT 1", d.before().id()) != null)
            d.problem("startValue", "There are readings already.");
    }

    private Before before(UUID meter, LocalDate date, UUID without) {
        var row = db.fetchOne("SELECT date, value FROM property.reading WHERE meter_id = ?::uuid AND date < ?::date AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL ORDER BY date DESC LIMIT 1", meter, date, without);
        if (row == null) row = db.fetchSingle("SELECT start_date, start_value FROM property.meter WHERE id = ?::uuid", meter);
        return new Before(row.get(0, LocalDate.class), row.get(1, BigDecimal.class));
    }

    void check(Draft d) {
        if (d.link("meterId") == null || d.date("date") == null || d.number("value") == null) return;
        var self = d.before() == null ? null : d.before().id();
        // Two people who read the same meter wait for each other.
        var meter = db.fetchSingle("SELECT m.name, t.measure FROM property.meter m JOIN property.tariff t ON t.id = m.tariff_id WHERE m.id = ?::uuid FOR NO KEY UPDATE OF m", d.link("meterId"));
        if (d.date("date").isAfter(companies.get().today())) d.problem("date", "This is still to come.");
        if (db.fetchOne("SELECT 1 FROM property.reading WHERE meter_id = ?::uuid AND date >= ?::date AND id IS DISTINCT FROM ?::uuid AND archived_at IS NULL LIMIT 1", d.link("meterId"), d.date("date"), self) != null) {
            d.problem("date", "There is a reading on this day or later.");
            return;
        }
        var last = before(d.link("meterId"), d.date("date"), self);
        if (!d.date("date").isAfter(last.date())) d.problem("date", "The meter counts from " + companies.get().date(last.date()) + ".");
        var from = d.number("restartValue") == null ? last.value() : d.number("restartValue");
        if (d.number("value").compareTo(from) < 0) d.problem("value", d.number("restartValue") != null ? "This is less than the first value of the new meter." : "The last value was " + last.value().stripTrailingZeros().toPlainString() + ". If the meter was replaced, fill in where the new one started.");
        else d.set("used", d.number("value").subtract(from));
        d.set("name", meter.get(0) + ", " + d.date("date"));
        if (d.isNew()) d.set("state", "OPEN");
    }

    void archive(Rec r) {
        if (r.is("state", "CHARGED")) throw Problem.conflict("Take the charge back first.");
        if (db.fetchOne("SELECT 1 FROM property.reading WHERE meter_id = ?::uuid AND date > ?::date AND archived_at IS NULL LIMIT 1", r.link("meterId"), r.date("date")) != null) throw Problem.conflict("There is a later reading. Archive that first.");
    }

    boolean chargeable(Rec r) { return r.is("state", "OPEN") && db.fetchOne("SELECT 1 FROM property.meter WHERE id = ?::uuid AND unit_id IS NOT NULL LIMIT 1", r.link("meterId")) != null; }

    void charge(Rec r) {
        var m = db.fetchSingle("SELECT m.unit_id, m.property_id, t.id, t.kind, t.measure, t.fixed, t.tax_group_id FROM property.meter m JOIN property.tariff t ON t.id = m.tariff_id WHERE m.id = ?::uuid", r.link("meterId"));
        var unit = m.get(0, UUID.class);
        var day = r.date("date");
        var payer = db.fetchOne("SELECT id, contact_id FROM property.lease WHERE unit_id = ?::uuid AND state IN ('ACTIVE', 'NOTICE', 'ENDED') AND daterange(starts_on, coalesce(last_on, ends_on), '[]') @> ?::date", unit, day);
        // The reading on the day after somebody left is still theirs, when nobody else has moved in.
        if (payer == null) payer = db.fetchOne("SELECT id, contact_id FROM property.lease WHERE unit_id = ?::uuid AND state = 'ENDED' AND last_on >= ?::date ORDER BY last_on DESC LIMIT 1", unit, before(r.link("meterId"), day, r.id()).date());
        int decimals = Company.decimals(companies.get().currencyCode());
        var steps = new ArrayList<Step>();
        var used = r.number("used");
        var total = BigDecimal.ZERO;
        BigDecimal from = BigDecimal.ZERO;
        for (var s : db.fetch("SELECT up_to, price FROM property.tariff_step WHERE parent_id = ?::uuid ORDER BY position", m.get(2, UUID.class))) {
            var to = s.get(0, BigDecimal.class);
            var part = (to == null ? used : used.min(to)).subtract(from);
            if (part.signum() <= 0) break;
            var amount = part.multiply(s.get(1, BigDecimal.class)).setScale(decimals, RoundingMode.HALF_UP);
            steps.add(new Step(part.stripTrailingZeros().toPlainString() + " " + m.get(4) + " at " + s.get(1, BigDecimal.class).stripTrailingZeros().toPlainString(), amount));
            total = total.add(amount);
            if (to == null) break;
            from = to;
        }
        if (m.get(5, BigDecimal.class).signum() > 0) {
            var fixed = m.get(5, BigDecimal.class).setScale(decimals, RoundingMode.HALF_UP);
            steps.add(new Step("Fixed fee", fixed));
            total = total.add(fixed);
        }
        var text = switch (m.get(3, String.class)) { case "ELECTRICITY" -> "Electricity"; case "GAS" -> "Gas"; case "WATER" -> "Water"; default -> "Heat"; } + ", " + used.stripTrailingZeros().toPlainString() + " " + m.get(4);
        var start = before(r.link("meterId"), day, r.id()).date();
        if (total.signum() > 0) {
            var beds = payer != null ? List.<org.jooq.Record>of() : db.fetch("""
                    SELECT l.id, l.contact_id, l.unit_id, (least(coalesce(l.last_on, l.ends_on, ?::date), ?::date) - greatest(l.starts_on, ?::date) + 1)::numeric FROM property.lease l JOIN property.unit b ON b.id = l.unit_id
                     WHERE b.room_id = ?::uuid AND l.state IN ('ACTIVE', 'NOTICE', 'ENDED') AND l.starts_on <= ?::date AND coalesce(l.last_on, l.ends_on, ?::date) >= ?::date ORDER BY l.starts_on, l.id""", day, day, start, unit, day, day, start);
            if (!beds.isEmpty()) {
                // Who had a bed for more days pays more.
                var days = beds.stream().map(b -> b.get(3, BigDecimal.class)).toList();
                var parts = Split.of(total, days, decimals);
                var all = days.stream().reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString();
                for (int i = 0; i < beds.size(); i++) if (parts.get(i).signum() > 0) charges.add(new Charges.New(m.get(1, UUID.class), beds.get(i).get(2, UUID.class), beds.get(i).get(0, UUID.class), beds.get(i).get(1, UUID.class), "UTILITY", text + " for the room", start, day, parts.get(i),
                        List.of(new Step("Part of " + total.toPlainString() + " for the room: " + days.get(i).toPlainString() + " of " + all + " days", parts.get(i))), null, m.get(6, UUID.class), r.id(), null, false));
            } else if (payer != null) charges.add(new Charges.New(m.get(1, UUID.class), unit, payer.get(0, UUID.class), payer.get(1, UUID.class), "UTILITY", text, start, day, total, steps, null, m.get(6, UUID.class), r.id(), null, false));
            else {
                var owners = db.fetch("SELECT contact_id, share FROM property.unit_owner WHERE parent_id = (SELECT coalesce(room_id, id) FROM property.unit WHERE id = ?::uuid) ORDER BY position", unit);
                if (owners.isEmpty()) throw Problem.conflict("This unit has no tenant on this day, and no owner.");
                var parts = Split.of(total, owners.getValues(1, BigDecimal.class), decimals);
                for (int i = 0; i < owners.size(); i++) charges.add(new Charges.New(m.get(1, UUID.class), unit, null, owners.get(i).get(0, UUID.class), "UTILITY", text, start, day, parts.get(i), steps, null, m.get(6, UUID.class), r.id(), null, false));
            }
        }
        records.getObject().set(READING, r.id(), Map.of("state", "CHARGED"), "charged");
    }

    void takeBack(Rec r) {
        db.fetch("SELECT id FROM property.charge c WHERE reading_id = ?::uuid AND undoes_id IS NULL AND NOT EXISTS (SELECT 1 FROM property.charge u WHERE u.undoes_id = c.id) ORDER BY id", r.id()).getValues(0, UUID.class).forEach(c -> charges.undo(c, "The reading was corrected"));
        records.getObject().set(READING, r.id(), Map.of("state", "OPEN"), "charge taken back");
    }
}
