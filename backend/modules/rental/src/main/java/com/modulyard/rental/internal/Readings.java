package com.modulyard.rental.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What the meter and the tank show when a unit leaves and comes back, and what that costs. */
@Component
class Readings {

    /** @param fuel eighths of the tank, 8 is full */
    record Reading(UUID hire, Integer meter, Integer fuel) {}
    /** @param last what the unit showed the last time */
    record Shown(String unit, boolean fuel, Integer last, Integer outMeter, Integer outFuel) {}

    private final DSLContext db;
    private final Contracts contracts;
    private final Charges charges;

    Readings(DSLContext db, Contracts contracts, Charges charges) {
        this.db = db;
        this.contracts = contracts;
        this.charges = charges;
    }

    static Reading of(List<Reading> all, UUID hire) { return all == null ? null : all.stream().filter(r -> hire.equals(r.hire())).findFirst().orElse(null); }

    Shown shown(Contracts.Hire h) {
        if (!h.terms().metered() || h.unit() == null) return null;
        var last = db.fetchOne("SELECT max(greatest(out_meter, back_meter)) FROM rental.reading WHERE unit_id = ?::uuid", h.unit()).get(0, Integer.class);
        var out = db.fetchOne("SELECT out_meter, out_fuel FROM rental.reading WHERE hire_id = ?::uuid AND back_at IS NULL LIMIT 1", h.id());
        return new Shown(h.terms().meter() == null ? null : h.terms().meter().word, h.terms().fuelPrice() != null, last, out == null ? null : out.get(0, Integer.class), out == null ? null : out.get(1, Integer.class));
    }

    private static void check(Contracts.Hire h, String name, Reading r) {
        if (h.terms().meter() != null && (r == null || r.meter() == null || r.meter() < 0)) throw Problem.invalidField("readings", "Enter what the meter of " + name + " shows.");
        if (h.terms().fuelPrice() != null && (r == null || r.fuel() == null || r.fuel() < 0 || r.fuel() > 8)) throw Problem.invalidField("readings", "Choose how full the tank of " + name + " is.");
    }

    void left(Contracts.Hire h, UUID unit, Reading r) {
        if (!h.terms().metered()) return;
        check(h, h.text(), r);
        db.execute("INSERT INTO rental.reading (company_id, hire_id, unit_id, out_meter, out_fuel) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?)", Actor.current().requireCompany(), h.id(), unit, h.terms().meter() == null ? null : r.meter(), h.terms().fuelPrice() == null ? null : r.fuel());
    }

    void came(Contracts.Hire h, Reading r, ZonedDateTime at) {
        if (!h.terms().metered()) return;
        var out = db.fetchOne("SELECT id, out_meter FROM rental.reading WHERE hire_id = ?::uuid AND back_at IS NULL LIMIT 1", h.id());
        if (out == null) return;
        check(h, h.text(), r);
        if (h.terms().meter() != null && r.meter() < out.get(1, Integer.class)) throw Problem.invalidField("readings", "The meter of " + h.text() + " showed " + out.get(1) + " when it left. It cannot show less now.");
        db.execute("UPDATE rental.reading SET back_meter = ?, back_fuel = ?, back_at = ?::timestamptz WHERE id = ?::uuid", h.terms().meter() == null ? null : r.meter(), h.terms().fuelPrice() == null ? null : r.fuel(), Contracts.utc(at), out.get(0));
    }

    /** After the last return: all units of this line count together, so a swap does not cost anybody free kilometres. */
    void charge(Rec r, Contracts.Hire h, ZonedDateTime at) {
        var t = h.terms();
        if (!t.metered()) return;
        var used = db.fetchSingle("SELECT coalesce(sum(back_meter - out_meter), 0), coalesce(sum(greatest(out_fuel - back_fuel, 0)), 0) FROM rental.reading WHERE hire_id = ?::uuid AND back_at IS NOT NULL", h.id());
        long meter = used.get(0, Long.class), eighths = used.get(1, Long.class);
        if (t.meter() != null) {
            // The free part is for the days they pay for.
            var end = at.isAfter(h.to()) || t.early().equals("RECALCULATE") ? at : h.to();
            long days = Math.max(1, (Duration.between(h.from(), end).toMinutes() + 1439) / 1440);
            long free = days * (t.meterFree() == null ? 0 : t.meterFree()), more = meter - free;
            if (more > 0) {
                var amount = t.meterPrice().multiply(BigDecimal.valueOf(more));
                var steps = new ArrayList<>(List.of(new Charges.Step(more + " " + t.meter().word + " more: " + meter + " used, " + free + " free in " + days + (days == 1 ? " day" : " days"), 1, amount, amount)));
                charges.add(r.id(), h, "METER", more + " " + t.meter().word + " more: " + h.text(), h.from(), at, contracts.round(amount), steps, null);
            }
        }
        if (t.fuelPrice() != null && eighths > 0) charges.add(r.id(), h, "FUEL", "Fuel: " + h.text(), h.from(), at, contracts.round(t.fuelPrice().multiply(BigDecimal.valueOf(eighths))),
                List.of(new Charges.Step("Missing eighths of the tank", (int) eighths, t.fuelPrice(), t.fuelPrice().multiply(BigDecimal.valueOf(eighths)))), null);
    }
}
