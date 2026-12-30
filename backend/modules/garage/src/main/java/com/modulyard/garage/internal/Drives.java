package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
import static com.modulyard.garage.internal.Settings.blank;
import static com.modulyard.garage.internal.Settings.with;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordFiles;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The cars customers drive while theirs is here. */
@Component
class Drives {

    /** @param fuel in eighths of a full tank or battery; @param seen somebody looked at the licence */
    record Out(String driver, String licence, LocalDate licenceUntil, boolean seen, Integer meter, Integer fuel, String damage, String signature) {}
    record Back(Integer meter, Integer fuel, String damage, boolean broken) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final RunningBills bills;
    private final ObjectProvider<RecordFiles> files;

    Drives(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, RunningBills bills, ObjectProvider<RecordFiles> files) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.bills = bills;
        this.files = files;
    }

    void checkCar(Draft d) {
        if (d.text("plate") != null) d.set("plate", d.text("plate").strip().toUpperCase());
        d.setIfEmpty("meter", 0);
        d.setIfEmpty("fuelNow", 8);
        for (var f : List.of("dayPrice", "distancePrice", "fuelPrice")) {
            d.setIfEmpty(f, BigDecimal.ZERO);
            if (d.number(f).signum() < 0) d.problem(f, "Use 0 or more.");
        }
        if (d.get("meter") instanceof Integer n && n < 0) d.problem("meter", "Use 0 or more.");
        if (d.get("freeDistance") instanceof Integer n && n < 0) d.problem("freeDistance", "Use 0 or more.");
        if (d.get("fuelNow") instanceof Integer n && (n < 0 || n > 8)) d.problem("fuelNow", "Use 0 to 8. 8 is full.");
    }
    void archiveCar(Rec car) { if (db.fetchOne("SELECT 1 FROM garage.drive WHERE courtesy_id = ?::uuid AND state IN ('BOOKED', 'OUT') AND archived_at IS NULL LIMIT 1", car.id()) != null) throw Problem.conflict("Somebody drives this car, or will."); }

    void check(Draft d) {
        if (d.isNew()) { d.set("number", numbers.next("CCR", companies.get().today())); d.setIfEmpty("state", "BOOKED"); }
        if (d.link("contactId") == null && d.link("jobId") != null) d.set("contactId", db.fetchSingle("SELECT contact_id FROM repairs.job WHERE id = ?::uuid", d.link("jobId")).get(0));
        if (d.link("contactId") == null) d.problem("contactId", "Choose who gets it, or the repair.");
        OffsetDateTime from = (OffsetDateTime) d.get("fromAt"), until = (OffsetDateTime) d.get("untilAt");
        if (from == null || until == null || d.link("courtesyId") == null) return;
        if (!until.isAfter(from)) { d.problem("untilAt", "Choose a time after the start."); return; }
        if (!List.of("BOOKED", "OUT").contains(d.text("state"))) return;
        var car = db.fetchSingle("SELECT name, out_of_use, test_on, insured_until FROM garage.courtesy WHERE id = ?::uuid FOR UPDATE", d.link("courtesyId"));
        if (d.text("state").equals("BOOKED")) {
            if (car.get(1, Boolean.class)) d.problem("courtesyId", car.get(0) + " is out of use.");
            var last = until.atZoneSameInstant(companies.get().timeZone()).toLocalDate();
            if (car.get(2) != null && car.get(2, LocalDate.class).isBefore(last)) d.problem("courtesyId", "The inspection of " + car.get(0) + " ends before that.");
            if (car.get(3) != null && car.get(3, LocalDate.class).isBefore(last)) d.problem("courtesyId", "The insurance of " + car.get(0) + " ends before that.");
        }
        var other = db.fetchOne("SELECT number, until_at FROM garage.drive WHERE courtesy_id = ?::uuid AND state IN ('BOOKED', 'OUT') AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND tstzrange(from_at, until_at) && tstzrange(?::timestamptz, ?::timestamptz) ORDER BY from_at LIMIT 1", d.link("courtesyId"), d.isNew() ? null : d.before().id(), from, until);
        if (other != null) d.problem("fromAt", car.get(0) + " is promised until " + companies.get().moment(other.get(1, OffsetDateTime.class)) + ", with " + other.get(0) + ".");
    }
    void saved(Rec drive) { bills.open(DRIVE, drive.id(), drive.link("contactId"), drive.text("number"), null); }

    /** Cars nobody has in that time, ready to drive and insured. */
    List<UUID> free(OffsetDateTime from, OffsetDateTime until) {
        var last = until.atZoneSameInstant(companies.get().timeZone()).toLocalDate();
        return db.fetch("SELECT c.id FROM garage.courtesy c WHERE c.archived_at IS NULL AND NOT c.out_of_use AND coalesce(c.test_on, ?::date) >= ?::date AND coalesce(c.insured_until, ?::date) >= ?::date AND NOT EXISTS (SELECT 1 FROM garage.drive d WHERE d.courtesy_id = c.id AND d.archived_at IS NULL AND (d.state IN ('BOOKED', 'OUT') AND tstzrange(d.from_at, d.until_at) && tstzrange(?::timestamptz, ?::timestamptz) OR d.state = 'OUT' AND d.until_at < now())) ORDER BY c.name, c.id", last, last, last, last, from, until).getValues(0, UUID.class);
    }

    void out(Rec drive, Out o) {
        if (!drive.is("state", "BOOKED")) throw Problem.conflict("This car went out already.");
        var car = db.fetchSingle("SELECT name, meter, out_of_use, damage, test_on, insured_until FROM garage.courtesy WHERE id = ?::uuid FOR UPDATE", drive.link("courtesyId"));
        if (car.get(2, Boolean.class)) throw Problem.conflict(car.get(0) + " is out of use.");
        var today = companies.get().today();
        for (int i : new int[] {4, 5}) if (car.get(i) != null && car.get(i, LocalDate.class).isBefore(today)) throw Problem.conflict("The " + (i == 4 ? "inspection" : "insurance") + " of " + car.get(0) + " has ended.");
        var still = db.fetchOne("SELECT number FROM garage.drive WHERE courtesy_id = ?::uuid AND state = 'OUT'", drive.link("courtesyId"));
        if (still != null) throw Problem.conflict(car.get(0) + " is not back yet, see " + still.get(0) + ".");
        if (blank(o.driver()) == null) throw Problem.invalidField("driver", "Write who drives.");
        if (blank(o.licence()) == null) throw Problem.invalidField("licence", "Write the number of the driving licence.");
        if (o.licenceUntil() != null && o.licenceUntil().isBefore(today)) throw Problem.invalidField("licenceUntil", "This licence has ended.");
        if (!o.seen()) throw Problem.invalidField("seen", "Look at the licence first.");
        int meter = o.meter() == null ? car.get(1, Integer.class) : o.meter();
        if (meter < car.get(1, Integer.class)) throw Problem.invalidField("meter", "It stood at " + car.get(1) + " before.");
        if (o.fuel() == null || o.fuel() < 0 || o.fuel() > 8) throw Problem.invalidField("fuel", "Choose how full it is.");
        var now = OffsetDateTime.now();
        UUID signature = null;
        if (blank(o.signature()) != null) {
            byte[] content;
            try { content = Base64.getDecoder().decode(o.signature()); } catch (IllegalArgumentException e) { throw Problem.invalidField("signature", "Sign again, please."); }
            if (content.length > 1_000_000) throw Problem.invalidField("signature", "Sign again, please.");
            signature = files.getObject().add(DRIVE, drive.id(), "signature.png", content);
        }
        var until = (OffsetDateTime) drive.get("untilAt");
        if (!until.isAfter(now)) throw Problem.conflict("The time of this agreement is over. Change until when they have it first.");
        records.getObject().set(DRIVE, drive.id(), with("state", "OUT", "outAt", now, "driver", blank(o.driver()), "licence", blank(o.licence()), "licenceUntil", o.licenceUntil(), "meterOut", meter, "fuelOut", o.fuel(), "damageOut", blank(o.damage()) == null ? car.get(3) : blank(o.damage()), "signature", signature == null ? null : signature.toString()), "handed over");
        records.getObject().set(COURTESY, drive.link("courtesyId"), with("meter", meter, "fuelNow", o.fuel()), "went out with " + drive.text("number"));
    }
    void back(Rec drive, Back b) {
        if (!drive.is("state", "OUT")) throw Problem.conflict("This car is not out.");
        var car = records.getObject().get(COURTESY, drive.link("courtesyId"));
        int from = (Integer) drive.get("meterOut"), full = (Integer) drive.get("fuelOut");
        if (b.meter() == null || b.meter() < from) throw Problem.invalidField("meter", "Use at least " + from + ", as when it went.");
        if (b.fuel() == null || b.fuel() < 0 || b.fuel() > 8) throw Problem.invalidField("fuel", "Choose how full it is.");
        var now = OffsetDateTime.now();
        var on = companies.get().today();
        long days = Math.max(1, (Duration.between((OffsetDateTime) drive.get("outAt"), now).toMinutes() + 24 * 60 - 60) / (24 * 60));
        int driven = b.meter() - from;
        long extra = car.get("freeDistance") instanceof Integer n ? Math.max(0, driven - n * days) : car.number("distancePrice").signum() > 0 ? driven : 0;
        var wanted = new ArrayList<Charge>();
        charge(wanted, car, "use:days", "Use of " + car.text("name") + ", days", on, car.number("dayPrice"), days);
        charge(wanted, car, "use:distance", "More distance than was free", on, car.number("distancePrice"), extra);
        charge(wanted, car, "use:fuel", "Missing fuel, eighths of a tank", on, car.number("fuelPrice"), Math.max(0, full - b.fuel()));
        var total = wanted.stream().map(c -> c.price().multiply(c.quantity())).reduce(BigDecimal.ZERO, BigDecimal::add);
        records.getObject().set(DRIVE, drive.id(), with("state", "BACK", "backAt", now, "meterIn", b.meter(), "fuelIn", b.fuel(), "damageIn", blank(b.damage()), "total", total), "came back after " + driven);
        bills.sync(DRIVE, drive.id(), "use:", wanted, "the car came back");
        var values = with("meter", b.meter(), "fuelNow", b.fuel());
        if (b.broken()) values.put("outOfUse", true);
        if (blank(b.damage()) != null) values.put("damage", (car.text("damage") == null ? "" : car.text("damage") + "\n") + blank(b.damage()));
        records.getObject().set(COURTESY, car.id(), values, "back from " + drive.text("number"));
    }
    private static void charge(List<Charge> all, Rec car, String key, String text, LocalDate on, BigDecimal price, long times) {
        if (price.signum() > 0 && times > 0) all.add(Charge.of(key, text, on, price).times(BigDecimal.valueOf(times)).item(car.link("itemId")));
    }
    void cancel(Rec drive) {
        if (!drive.is("state", "BOOKED")) throw Problem.conflict("This car went out already. Take it back instead.");
        records.getObject().set(DRIVE, drive.id(), with("state", "CANCELLED"), "cancelled");
    }
}
