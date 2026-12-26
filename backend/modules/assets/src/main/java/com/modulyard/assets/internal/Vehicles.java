package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Cars, vans and other vehicles: papers that run out, trips, fuel, fines and accidents. Costs here are for comparing and post nothing, as the bills are in the books already. */
@Configuration
class Vehicles {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Vehicles(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    private static final Field THE_VEHICLE = Field.link("vehicleId", "Vehicle", VEHICLE).asRequired(), DATE = Field.of("date", "Date", Kind.DATE).startingWith("TODAY").asRequired();

    @Bean
    RecordType assetsVehicle() {
        return new RecordType(VEHICLE, "Vehicle", "Vehicles", "assets.vehicle", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.text("plate", "Number plate").asRequired().searchable(), Field.link("assetId", "Asset", ASSET),
                Field.choice("fuel", "Fuel", "PETROL", "Petrol", "DIESEL", "Diesel", "GAS", "Gas", "ELECTRIC", "Electric", "OTHER", "Other"), Field.link("driverId", "Usual driver", Field.MEMBER), Field.of("licenceUntil", "The driver's licence counts until", Kind.DATE).hiddenInList(),
                Field.of("firstKm", "Kilometres when you started here", Kind.DECIMAL).startingWith("0").hiddenInList(), Field.lines("papers", "Papers that run out", "assets.vehicle_paper",
                        Field.choice("kind", "Paper", "REGISTRATION", "Registration", "FITNESS", "Fitness check", "TAX", "Road tax", "INSURANCE", "Insurance", "ROUTE", "Route permit", "OTHER", "Other").asRequired(), Field.of("untilOn", "Counts until", Kind.DATE).asRequired(),
                        Field.of("remindDays", "Remind days before", Kind.WHOLE_NUMBER).startingWith("30"), Field.text("note", "Note")), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> {
                    d.lines("papers").forEach(p -> p.putIfAbsent("remindDays", 30));
                    if (d.get("plate") == null) return;
                    d.set("plate", d.text("plate").strip().toUpperCase(java.util.Locale.ROOT));
                    if (db.fetchOne("SELECT 1 FROM assets.vehicle WHERE plate = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("plate"), d.isNew() ? null : d.before().id()) != null) d.problem("plate", "There is a vehicle with this plate already.");
                    if (d.get("assetId") != null && db.fetchOne("SELECT 1 FROM assets.vehicle WHERE asset_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.get("assetId"), d.isNew() ? null : d.before().id()) != null) d.problem("assetId", "Another vehicle has this asset.");
                    var asset = d.get("assetId") == null ? null : db.fetchOne("SELECT name FROM assets.asset WHERE id = ?::uuid", d.get("assetId"));
                    d.set("name", d.text("plate") + (asset == null ? "" : ", " + asset.get(0, String.class)));
                });
    }

    /** The highest reading of a vehicle, leaving out one trip or filling. */
    private BigDecimal reading(UUID vehicle, UUID without) {
        return db.fetchOne("""
                SELECT greatest(v.first_km, (SELECT max(to_km) FROM assets.trip t WHERE t.vehicle_id = v.id AND t.archived_at IS NULL AND t.id IS DISTINCT FROM ?::uuid), (SELECT max(km) FROM assets.fuel f WHERE f.vehicle_id = v.id AND f.archived_at IS NULL AND f.id IS DISTINCT FROM ?::uuid))
                  FROM assets.vehicle v WHERE v.id = ?::uuid FOR UPDATE OF v""", without, without, vehicle).get(0, BigDecimal.class);
    }

    private void past(Draft d) { if (d.get("date") != null && d.date("date").isAfter(companies.get().today())) d.problem("date", "This day has not come yet."); }

    @Bean
    RecordType assetsTrip() {
        return new RecordType(TRIP, "Trip", "Trips", "assets.trip", "name", Field.text("name", "Where to and why").asRequired().searchable(), THE_VEHICLE, Field.link("driverId", "Driver", Field.MEMBER), DATE,
                Field.of("fromKm", "Kilometres at the start, empty for the last reading", Kind.DECIMAL).hiddenInList(), Field.of("toKm", "Kilometres at the end", Kind.DECIMAL).asRequired(), Field.of("private", "Private", Kind.YES_NO))
                .sortedBy("-date").beforeSave(d -> {
                    past(d);
                    d.setIfEmpty("driverId", Actor.current().userId());
                    if (d.get("vehicleId") == null) return;
                    if (d.isNew()) {
                        var stopped = db.fetchOne("SELECT a.stopped_because FROM assets.vehicle v JOIN assets.asset a ON a.id = v.asset_id WHERE v.id = ?::uuid AND a.stopped_because IS NOT NULL", d.get("vehicleId"));
                        if (stopped != null) d.problem("vehicleId", "Nobody may use this now: " + stopped.get(0, String.class));
                    }
                    if (d.get("fromKm") == null) d.set("fromKm", reading(d.link("vehicleId"), d.isNew() ? null : d.before().id()));
                    if (d.get("toKm") != null && d.number("toKm").compareTo(d.number("fromKm")) < 0) d.problem("toKm", "This is less than at the start, " + companies.get().number(d.number("fromKm")) + ".");
                    else if (db.fetchOne("SELECT 1 FROM assets.trip WHERE vehicle_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND from_km < ? AND to_km > ? LIMIT 1", d.get("vehicleId"), d.isNew() ? null : d.before().id(), d.get("toKm"), d.get("fromKm")) != null)
                        d.problem("toKm", "Another trip has some of these kilometres already.");
                });
    }

    @Bean
    RecordType assetsFuel() {
        return new RecordType(FUEL, "Fuel or charge", "Fuel and charges", "assets.fuel", "name", Field.text("name", "Name").asReadOnly().searchable(), THE_VEHICLE, DATE, Field.of("km", "Kilometres", Kind.DECIMAL).asRequired(), Field.of("amount", "Litres or kWh", Kind.DECIMAL).asRequired(),
                Field.of("cost", "Cost", Kind.MONEY), Field.of("fullTank", "Filled up", Kind.YES_NO).startingWith("true").hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-date").beforeSave(d -> {
                    past(d);
                    d.setIfEmpty("cost", BigDecimal.ZERO);
                    if (d.get("amount") != null && d.number("amount").signum() <= 0) d.problem("amount", "This must be more than zero.");
                    if (d.number("cost").signum() < 0) d.problem("cost", "This cannot be below zero.");
                    if (d.get("vehicleId") == null || d.get("date") == null) return;
                    if (d.get("km") != null && db.fetchOne("SELECT 1 FROM assets.fuel WHERE vehicle_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND (date < ?::date AND km > ? OR date > ?::date AND km < ?) LIMIT 1", d.get("vehicleId"), d.isNew() ? null : d.before().id(), d.get("date"), d.get("km"), d.get("date"), d.get("km")) != null)
                        d.problem("km", "This does not fit between the fillings before and after it.");
                    d.set("name", db.fetchOne("SELECT plate FROM assets.vehicle WHERE id = ?::uuid", d.get("vehicleId")).get(0, String.class) + ", " + companies.get().date(d.date("date")));
                });
    }

    private void close(Rec r, String state) { records.getObject().set(INCIDENT, r.id(), Map.of("state", state), state.equals("CLOSED") ? "closed" : "opened again"); }

    @Bean
    RecordType assetsIncident() {
        return new RecordType(INCIDENT, "Fine or accident", "Fines and accidents", "assets.incident", "name", Field.text("name", "What happened").asRequired().searchable(), Field.choice("kind", "Kind", "FINE", "Fine", "ACCIDENT", "Accident", "THEFT", "Theft or damage").asRequired(), THE_VEHICLE, Field.link("driverId", "Driver", Field.MEMBER), DATE,
                Field.choice("state", "State", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(), Field.of("cost", "Cost", Kind.MONEY), Field.choice("paidBy", "Paid by", "COMPANY", "Us", "DRIVER", "The driver", "INSURANCE", "The insurance", "OTHER", "Somebody else").hiddenInList(),
                Field.of("payUntil", "Pay or answer until", Kind.DATE).hiddenInList(), Field.of("about", "Details", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("-date").beforeSave(d -> {
                    d.setIfEmpty("state", "OPEN");
                    d.setIfEmpty("cost", BigDecimal.ZERO);
                    if (d.number("cost").signum() < 0) d.problem("cost", "This cannot be below zero.");
                    past(d);
                }).lockedWhen(r -> r.is("state", "OPEN") ? Optional.empty() : Optional.of("This is closed. Open it again to change it."))
                .action(new Action("close", "Close", INCIDENT + ".edit", false, r -> r.is("state", "OPEN"), r -> close(r, "CLOSED")))
                .action(new Action("again", "Open again", INCIDENT + ".edit", false, r -> r.is("state", "CLOSED"), r -> close(r, "OPEN")));
    }

    @Bean
    Report assetsVehicleCosts() {
        return new Report("assets.vehicles", "Vehicles", "How far each vehicle went, what it used and what it cost. Use per 100 km counts from one full tank to the next. Costs are for comparing and are not posted.", Values.SEE, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
            var sheet = sheet(text("Vehicle"), text("Usual driver"), number("Km"), number("Private km"), number("Litres or kWh"), number("Per 100 km"), money("Fuel"), money("Repairs"), money("Fines and accidents"), money("Cost of one km"));
            LocalDate from = a.date("from"), to = a.date("to");
            for (var r : db.fetch("""
                    SELECT v.id, v.name, u.name, t.km, t.own, f.amount, e.per, f.cost, w.cost, i.cost FROM assets.vehicle v LEFT JOIN platform.app_user u ON u.id = v.driver_id
                      CROSS JOIN LATERAL (SELECT coalesce(sum(to_km - from_km), 0) AS km, coalesce(sum(to_km - from_km) FILTER (WHERE private), 0) AS own FROM assets.trip x WHERE x.vehicle_id = v.id AND x.archived_at IS NULL AND x.date BETWEEN ?::date AND ?::date) t
                      CROSS JOIN LATERAL (SELECT coalesce(sum(amount), 0) AS amount, coalesce(sum(cost), 0) AS cost FROM assets.fuel x WHERE x.vehicle_id = v.id AND x.archived_at IS NULL AND x.date BETWEEN ?::date AND ?::date) f
                      -- Everything filled after the first full tank, up to the last one, drove the way between them.
                      CROSS JOIN LATERAL (SELECT round(100 * sum(x.amount) FILTER (WHERE x.km > b.first AND x.km <= b.last) / nullif(b.last - b.first, 0), 1) AS per FROM assets.fuel x
                             CROSS JOIN (SELECT min(km) AS first, max(km) AS last FROM assets.fuel y WHERE y.vehicle_id = v.id AND y.full_tank AND y.archived_at IS NULL AND y.date BETWEEN ?::date AND ?::date) b
                             WHERE x.vehicle_id = v.id AND x.archived_at IS NULL GROUP BY b.first, b.last) e
                      CROSS JOIN LATERAL (SELECT coalesce(sum(o.total_cost), 0) AS cost FROM assets.work_order o WHERE o.asset_id = v.asset_id AND o.state = 'DONE' AND o.archived_at IS NULL AND o.finished_on BETWEEN ?::date AND ?::date) w
                      CROSS JOIN LATERAL (SELECT coalesce(sum(x.cost), 0) AS cost FROM assets.incident x WHERE x.vehicle_id = v.id AND x.archived_at IS NULL AND coalesce(x.paid_by, 'COMPANY') = 'COMPANY' AND x.date BETWEEN ?::date AND ?::date) i
                     WHERE v.archived_at IS NULL ORDER BY v.name""".replaceAll("--[^\\n]*\\n", "\n"), from, to, from, to, from, to, from, to, from, to)) {
                var n = new BigDecimal[10];
                for (int i = 3; i < 10; i++) n[i] = r.get(i, BigDecimal.class);
                var cost = n[7].add(n[8]).add(n[9]);
                sheet.row(0, "/r/" + VEHICLE + "/" + r.get(0), r.get(1), r.get(2), n[3], n[4], n[5], n[6], n[7], n[8], n[9], n[3].signum() == 0 ? null : cost.divide(n[3], 2, RoundingMode.HALF_UP));
            }
            return sheet.done();
        });
    }
}
