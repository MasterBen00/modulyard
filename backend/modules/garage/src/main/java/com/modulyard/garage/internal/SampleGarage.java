package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
import static com.modulyard.garage.internal.Settings.with;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import com.modulyard.repairs.RepairDesk;
import com.modulyard.repairs.Repairs;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small workshop with cars on two lifts, a check that waits for its owner, tyres on shelves and two courtesy cars. All of it is invented. */
@Component
class SampleGarage implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Starter starter;
    private final Planner planner;
    private final Checks checks;
    private final Cars cars;
    private final Drives drives;
    private final RepairDesk desk;
    private final Visitors visitors;

    SampleGarage(Records records, DSLContext db, Company.Current companies, Settings settings, Starter starter, Planner planner, Checks checks, Cars cars, Drives drives, RepairDesk desk, Visitors visitors) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.starter = starter;
        this.planner = planner;
        this.checks = checks;
        this.cars = cars;
        this.drives = drives;
        this.desk = desk;
        this.visitors = visitors;
    }

    @Override public int order() { return 108; }

    private static BigDecimal n(String number) { return new BigDecimal(number); }
    private UUID kind() { return db.fetchSingle("SELECT id FROM repairs.kind WHERE name = 'Car' AND archived_at IS NULL LIMIT 1").get(0, UUID.class); }
    private UUID fault(String name) { return db.fetchSingle("SELECT id FROM repairs.fault WHERE name = ? AND kind_id = ?::uuid AND archived_at IS NULL LIMIT 1", name, kind()).get(0, UUID.class); }
    private UUID owner(String name) { return visitors.customer(name, name.toLowerCase().replace(' ', '.') + "@example.com", "+44 20 7946 0" + (100 + name.length()), "customer of the workshop"); }
    private UUID car(String owner, String brand, String model, String plate, int year, int meter) { return records.create(Repairs.DEVICE, with("contactId", owner(owner), "kindId", kind(), "brand", brand, "model", model, "plate", plate, "year", year, "meter", meter, "reminders", true)); }
    private UUID here(UUID device, String problem, List<UUID> faults) {
        var job = desk.book(db.fetchSingle("SELECT contact_id FROM repairs.device WHERE id = ?::uuid", device).get(0, UUID.class), device, faults, problem, null, false);
        records.act(Repairs.JOB, job, "arrive");
        return job;
    }
    private void plan(UUID job, UUID bay, LocalDate day, int hour, int minutes, boolean waits) { var at = planner.at(day, LocalTime.of(hour, 0)); planner.put(new Planner.Put(null, job, bay, at, at.plusMinutes(minutes), null, waits, null), false); }
    private Checks.Look look(Map<String, Object> l, String value, String colour, String note, String price) { return new Checks.Look((UUID) l.get("id"), value == null ? null : n(value), colour, note, price == null ? null : n(price), (UUID) l.get("faultId")); }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM garage.bay LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null || db.fetchOne("SELECT 1 FROM repairs.kind WHERE name = 'Car' AND archived_at IS NULL LIMIT 1") == null) return;
        var today = companies.get().today();
        settings.save(new Settings.Values(true, "Book a time on our lift. You can wait here with a coffee, or drive one of our cars.", LocalTime.of(8, 0), LocalTime.of(17, 0), List.of(1, 2, 3, 4, 5, 6), List.of(), 12, 60, null, 60, true, false, 30, 3, n("1.6"), n("3"), "The driver pays fines and damage that nobody else caused. Please bring the car back with as much fuel as it had."));
        starter.add();
        Object[][] prices = {{"Service", 189, 90, "With oil, filters and a check of the whole car"}, {"Oil and filter", 95, 45, null}, {"New brake pads", 160, 75, "One axle"}, {"Change the tyres", 45, 30, "Summer to winter, or back"}, {"New battery", 140, 30, null}, {"Read the fault memory", 49, 30, null}, {"Air conditioning service", 99, 60, null}};
        for (var p : prices) records.set(Repairs.FAULT, fault((String) p[0]), with("price", p[1], "minutes", p[2], "about", p[3], "open", true), "price set");
        var sheet = db.fetchSingle("SELECT id FROM garage.sheet LIMIT 1").get(0, UUID.class);
        db.execute("UPDATE garage.sheet_line SET fault_id = ?::uuid WHERE parent_id = ?::uuid AND text LIKE 'Brake pads%'", fault("New brake pads"), sheet);
        db.execute("UPDATE garage.sheet_line SET fault_id = ?::uuid WHERE parent_id = ?::uuid AND text LIKE 'Battery%'", fault("New battery"), sheet);
        var bays = db.fetch("SELECT id FROM garage.bay ORDER BY place").getValues(0, UUID.class);

        var golf = car("Mia Berger", "Volkswagen", "Golf", "MB 1204", 2019, 78_400);
        var corolla = car("Omar Farouk", "Toyota", "Corolla", "OF 77 KLM", 2021, 41_250);
        var fiesta = car("Lucy Hart", "Ford", "Fiesta", "LH19 XYZ", 2017, 102_900);
        var clio = car("Jean Morel", "Renault", "Clio", "JM 456 AB", 2020, 55_300);
        var leaf = car("Priya Nair", "Nissan", "Leaf", "PN22 EVA", 2022, 23_800);
        Object[][] files = {{golf, "PETROL", "1.5 TSI", "205/55 R16", 200}, {corolla, "HYBRID", "1.8 Hybrid", "205/55 R16", 40}, {fiesta, "PETROL", "1.0 EcoBoost", "195/60 R15", -3}, {clio, "DIESEL", "1.5 Blue dCi", "195/55 R16", 25}, {leaf, "ELECTRIC", "110 kW", "215/50 R17", 300}};
        for (var f : files) records.change(VEHICLE, cars.of((UUID) f[0]), records.get(VEHICLE, cars.of((UUID) f[0])).version(), with("fuel", f[1], "engine", f[2], "tyreSize", f[3], "wheelTorque", 120, "dates", List.of(with("text", "Safety inspection", "onDate", today.plusDays((int) f[4]), "everyMonths", 12))));

        // The lifts today and tomorrow.
        var one = here(golf, "Service is due. The brakes squeak when it is cold.", List.of(fault("Service")));
        var two = here(fiesta, "A warning light is on since Monday", List.of(fault("Read the fault memory")));
        var three = desk.book(owner("Jean Morel"), clio, List.of(fault("Oil and filter")), "Oil and filter", null, true);
        plan(one, bays.get(0), today, 9, 120, false);
        plan(two, bays.get(1), today, 10, 60, true);
        plan(three, bays.get(0), today.plusDays(1), 8, 60, true);

        var first = records.get(CHECK, checks.start(one, null));
        checks.look(first, first.lines("lines").stream().map(l -> switch ((String) l.get("text")) {
            case "Tyre front left" -> look(l, "2.4", null, "Worn on the outside", null);
            case "Tyre front right" -> look(l, "2.6", null, null, null);
            case "Tyre rear left", "Tyre rear right" -> look(l, "5.5", null, null, null);
            case "Brake pads in front" -> look(l, "1.8", null, "They touch the disc soon", null);
            case "Brake pads behind" -> look(l, "6", null, null, null);
            case "Water in the brake fluid" -> look(l, "1.2", null, null, null);
            case "Battery, health" -> look(l, "61", null, "May fail in a cold winter", null);
            case "Wipers" -> look(l, null, "AMBER", "They leave lines", "24");
            default -> look(l, null, "GREEN", null, null);
        }).toList(), 78_455, "The car is in good shape. Only the front brakes cannot wait.");
        checks.send(records.get(CHECK, first.id()), false);
        checks.start(two, null);

        Object[][] sets = {{golf, "WINTER", "A-01", "Nordic Grip", "6.5"}, {corolla, "SUMMER", "A-02", "Eco Touring", "4.8"}, {fiesta, "SUMMER", "A-03", "City Line", "2.1"}, {leaf, "WINTER", "B-01", "Silent Snow", "7"}};
        for (var s : sets) records.create(TYRES, with("deviceId", s[0], "season", s[1], "place", s[2], "brand", s[3], "size", "205/55 R16", "rims", "ALLOY", "pieces", 4, "frontLeft", s[4], "frontRight", s[4], "rearLeft", n((String) s[4]).add(n("0.3")), "rearRight", n((String) s[4]).add(n("0.3")), "price", 35, "state", "STORED"));
        records.create(TYRES, with("deviceId", golf, "season", "SUMMER", "brand", "Eco Touring", "size", "205/55 R16", "rims", "ALLOY", "pieces", 4, "price", 35, "state", "ON_CAR"));
        records.create(LATER, with("name", "New windscreen, a small crack", "deviceId", corolla, "colour", "AMBER", "foundOn", today.minusDays(80), "remindOn", today.plusDays(10), "price", 320, "told", "Omar Farouk: later"));

        var polo = records.create(COURTESY, with("name", "Volkswagen Polo", "plate", "BS 1", "fuel", "PETROL", "gearbox", "MANUAL", "meter", 31_200, "fuelNow", 8, "testOn", today.plusDays(220), "insuredUntil", today.plusDays(150), "dayPrice", 0, "freeDistance", 100, "distancePrice", "0.25", "fuelPrice", 9));
        records.create(COURTESY, with("name", "Toyota Yaris", "plate", "BS 2", "fuel", "HYBRID", "gearbox", "AUTOMATIC", "meter", 12_050, "fuelNow", 6, "testOn", today.plusDays(20), "insuredUntil", today.plusDays(150), "dayPrice", 15, "freeDistance", 100, "distancePrice", "0.25", "fuelPrice", 9));
        var now = OffsetDateTime.now();
        var drive = records.create(DRIVE, with("courtesyId", polo, "jobId", one, "fromAt", now, "untilAt", now.plusHours(26)));
        drives.out(records.get(DRIVE, drive), new Drives.Out("Mia Berger", "BERGE904215MB9IJ", today.plusYears(4), true, 31_200, 8, "Scratch on the rear bumper", null));
    }
}
