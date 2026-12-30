package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.*;
import static com.modulyard.fieldservice.internal.Visits.with;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A heating and cooling company with a full day, plans, and work behind it. */
@Component
class SampleField implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Starter starter;
    private final Visits visits;
    private final Plans plans;
    private final Planner planner;
    private final Parts parts;

    SampleField(Records records, DSLContext db, Company.Current companies, Settings settings, Starter starter, Visits visits, Plans plans, Planner planner, Parts parts) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.starter = starter;
        this.visits = visits;
        this.plans = plans;
        this.planner = planner;
        this.parts = parts;
    }

    @Override public int order() { return 103; }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM fieldservice.visit LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = companies.get().today();
        settings.save(new Settings.Values(true, "Heating, cooling, water and electricity. Ask for a visit, and follow it on your own page.", "Please keep the way to the equipment free. Our work has a warranty of 90 days.", 90, 14, 15, null, true, true, true, false, false, false));
        starter.add();
        Object[][] prices = {{"Find and repair a fault", 45, 60}, {"Heating service", 129, null}, {"Air conditioning service", 89, null}, {"Installation", 290, null}, {"Electrical safety check", 149, null}, {"Plumbing", 45, 55}, {"Cleaning", 25, 28}, {"Look at it and work out a price", 0, null}};
        for (var p : prices) { var k = records.get(KIND, starter.kind((String) p[0])); records.change(KIND, k.id(), k.version(), with("price", p[1], "hourPrice", p[2])); }
        var piece = db.fetchSingle("SELECT id FROM catalogue.unit WHERE symbol = 'pc' AND archived_at IS NULL ORDER BY id LIMIT 1").get(0, UUID.class);
        Object[][] goods = {{"Heating pump", 189, 96, 6}, {"Thermostat", 59, 24, 14}, {"Air filter", 18, 6, 40}, {"Safety valve", 32, 12, 12}, {"Tap cartridge", 24, 9, 20}};
        var items = new HashMap<String, UUID>();
        var arriving = new ArrayList<Goods.Line>();
        int n = 0;
        for (var g : goods) {
            var item = records.create(Catalogue.ITEM, with("name", g[0], "code", "FS-" + (101 + n++), "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "salesPrice", g[1], "cost", g[2]));
            items.put((String) g[0], item);
            arriving.add(new Goods.Line(item, piece, BigDecimal.valueOf((int) g[3]), BigDecimal.valueOf((int) g[2])));
        }
        var stock = parts.stock();
        if (stock != null) {
            var supplier = records.create(Contacts.CONTACT, with("name", "Warmwell Wholesale", "kind", "ORGANISATION", "supplier", true));
            var started = stock.start(new Goods.Order(Goods.Way.RECEIVE, supplier, today, null, "Opening stock of the vans", null, null, false, arriving));
            stock.finish(started.type(), started.id());
        }
        var staff = db.fetch("SELECT m.user_id FROM platform.membership m WHERE m.company_id = platform.current_company() ORDER BY (m.user_id = ?::uuid) DESC, m.created_at, m.user_id LIMIT 3", Actor.current().userId()).getValues(0, UUID.class);
        var every = List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");
        List<List<String>> skills = List.of(List.of("Heating", "Plumbing", "Electricity"), List.of("Cooling", "Electricity"), List.of("Plumbing", "Heating"));
        var workers = new ArrayList<UUID>();
        for (int i = 0; i < staff.size(); i++) workers.add(records.create(WORKER, with("personId", staff.get(i), "skills", skills.get(i), "starts", "08:00", "ends", "17:00", "days", every, "area", List.of("North", "South", "West").get(i), "plate", "SVC " + (201 + i))));

        // Customer, place, address, area, latitude, longitude, how to get in, equipment, brand, model.
        Object[][] places = {{"Alder House Management", "Alder House", "12 Lake Road", "North", 23.7925, 90.4078, "Key at the porter, ring twice", "Boiler in the cellar", "Thermia", "B40"},
                {"Bluebell Bakery", "Bakery", "4 Market Square", "South", 23.7461, 90.3742, "Through the yard. Closed after 14:00", "Cooling room", "Polar", "CR-8"},
                {"Greta Olsen", "Home", "77 Hill Lane", "West", 23.8103, 90.3654, "Dog in the garden", "Gas heating", "Thermia", "H12"},
                {"Northgate Dental", "Practice", "30 Station Street", "North", 23.7806, 90.4193, "Park behind the house", "Air conditioning", "Polar", "Split 5"},
                {"Ravi Menon", "Flat 6B", "8 River View", "South", 23.7285, 90.3854, "Bell: Menon", "Water heater", "Aqualine", "80 L"},
                {"Cedar Primary School", "School kitchen", "1 School Way", "West", 23.8223, 90.3546, "Report at the office first", "Kitchen ventilation", "Aeron", "V2"}};
        var sites = new ArrayList<UUID>();
        var machines = new ArrayList<UUID>();
        var owners = new ArrayList<UUID>();
        for (var p : places) {
            var contact = records.create(Contacts.CONTACT, with("name", p[0], "kind", p[0].equals("Greta Olsen") || p[0].equals("Ravi Menon") ? "PERSON" : "ORGANISATION", "customer", true, "phone", "+880 1900 " + (100000 + Math.floorMod(p[0].hashCode(), 899999))));
            owners.add(contact);
            var site = records.create(SITE, with("contactId", contact, "name", p[1], "address", p[2], "area", p[3], "lat", BigDecimal.valueOf((double) p[4]), "lng", BigDecimal.valueOf((double) p[5]), "access", p[6]));
            sites.add(site);
            machines.add(records.create(EQUIPMENT, with("siteId", site, "name", p[7], "brand", p[8], "model", p[9], "serial", "SN-" + (4400 + sites.size()), "installedOn", today.minusYears(4))));
        }

        // Finished before today: days ago, hour, technician, place, kind, minutes, part, stars.
        Object[][] done = {{41, 9, 0, 0, "Heating service", 70, null, 5}, {38, 13, 1, 1, "Find and repair a fault", 95, "Thermostat", 5}, {33, 10, 2, 4, "Plumbing", 50, "Tap cartridge", 4}, {27, 8, 0, 2, "Find and repair a fault", 120, "Heating pump", 5}, {22, 14, 1, 3, "Air conditioning service", 55, "Air filter", null}, {15, 9, 2, 5, "Cleaning", 130, null, 4}, {9, 11, 1, 1, "Find and repair a fault", 60, "Air filter", 3}, {4, 9, 0, 0, "Find and repair a fault", 45, "Safety valve", 5}};
        for (var d : done) {
            var on = today.minusDays((int) d[0]);
            var id = made(owners, sites, machines, (int) d[3], (String) d[4], "Does not work as it should", d[6] == null ? null : items.get(d[6]), (String) d[6]);
            var begins = planner.at(on, LocalTime.of((int) d[1], 0));
            records.set(VISIT, id, with("workerId", workers.get((int) d[2] % workers.size()), "startsAt", begins, "state", "PLANNED"), "planned");
            db.execute("UPDATE fieldservice.visit SET state = 'WORKING', arrived_at = ?::timestamptz, way_at = ?::timestamptz WHERE id = ?::uuid", begins.plusMinutes(6), begins.minusMinutes(20), id);
            finish(id, (int) d[5], "FIXED", "Everything was cleaned, set and tested. It works again.", null);
            db.execute("UPDATE fieldservice.visit SET done_at = ?::timestamptz, stars = ? WHERE id = ?::uuid", begins.plusMinutes(6 + (int) d[5]), d[7], id);
            db.execute("UPDATE fieldservice.event SET at = ?::timestamptz WHERE visit_id = ?::uuid", begins, id);
        }

        // Plans: one is charged today and makes its next visit.
        var first = records.create(PLAN, with("siteId", sites.get(0), "equipmentId", machines.get(0), "kindId", starter.kind("Heating service"), "startsOn", today.minusMonths(11), "everyMonths", 12, "nextOn", today.plusDays(8), "price", 180, "billMonths", 12, "partsFree", false));
        records.create(PLAN, with("siteId", sites.get(3), "equipmentId", machines.get(3), "kindId", starter.kind("Air conditioning service"), "startsOn", today.minusMonths(5), "everyMonths", 6, "nextOn", today.plusDays(26), "price", 35, "billMonths", 1, "partsFree", true, "callsFree", true));
        records.create(PLAN, with("siteId", sites.get(5), "equipmentId", machines.get(5), "kindId", starter.kind("Cleaning"), "startsOn", today.minusMonths(11), "endsOn", today.plusDays(30), "everyMonths", 1, "nextOn", today.plusDays(3), "price", 95, "billMonths", 1));
        plans.daily(today);

        // Today: every technician has work.
        plan(made(owners, sites, machines, 2, "Find and repair a fault", "No warm water since this morning.", null, null), workers.get(0), today, 9);
        plan(made(owners, sites, machines, 4, "Plumbing", "The tap in the kitchen drips.", items.get("Tap cartridge"), "Tap cartridge"), workers.get(2 % workers.size()), today, workers.size() < 3 ? 14 : 10);
        plan(made(owners, sites, machines, 1, "Air conditioning service", "Ice at the back wall of the cooling room.", null, null), workers.get(1 % workers.size()), today, workers.size() < 2 ? 12 : 11);
        plan(made(owners, sites, machines, 5, "Electrical safety check", "Yearly check before the holidays.", null, null), workers.get(0), next(today), 13);
        var urgent = made(owners, sites, machines, 3, "Find and repair a fault", "The practice is 29 degrees warm, and patients are waiting.", null, null);
        records.set(VISIT, urgent, with("priority", "NOW"), "urgent");
        var priced = made(owners, sites, machines, 4, "Installation", "A bigger water heater, 120 litres.", null, null);
        visits.quote(visits.visit(priced));
        visits.heard(visits.visit(priced), "Is the old one taken away?");
        var asked = records.make(VISIT, with("contactId", owners.get(2), "siteId", sites.get(2), "kindId", starter.kind("Look at it and work out a price"), "problem", "We think about a heat pump. What would it cost?", "wishOn", today.plusDays(4), "wishPart", "MORNING", "online", true));
        visits.event(asked, "STEP", "Asked for online", true);
        visits.say(visits.visit(asked), "Thank you. We call you tomorrow to find a time.", true);
        if (first != null) for (int i = 0; i < places.length; i++) records.set(Contacts.CONTACT, owners.get(i), with("email", ((String) places[i][0]).toLowerCase().replace(' ', '.') + "@example.com"), "added");
    }
    private static LocalDate next(LocalDate day) { var d = day.plusDays(1); while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) d = d.plusDays(1); return d; }
    private UUID made(List<UUID> owners, List<UUID> sites, List<UUID> machines, int place, String kind, String problem, UUID item, String part) {
        var id = records.create(VISIT, with("contactId", owners.get(place), "siteId", sites.get(place), "equipmentId", machines.get(place), "kindId", starter.kind(kind), "problem", problem, "pays", "CUSTOMER"));
        if (item == null) return id;
        var visit = records.get(VISIT, id);
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : visit.lines("lines")) lines.add(new HashMap<>(l));
        lines.add(with("kind", "PART", "text", part, "itemId", item, "quantity", BigDecimal.ONE));
        records.change(VISIT, id, visit.version(), with("lines", lines));
        return id;
    }
    private void plan(UUID visit, UUID worker, LocalDate day, int hour) { visits.plan(visits.visit(visit), worker, planner.at(day, LocalTime.of(hour, 0)), null); }
    private void finish(UUID id, int minutes, String outcome, String found, String next) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var c : visits.visit(id).lines("checks")) { var line = new HashMap<>(c); line.put("result", "GOOD"); lines.add(line); }
        records.set(VISIT, id, with("checks", lines), "checked");
        visits.yes(visits.visit(id), "The customer");
        visits.finish(visits.visit(id), new Visits.End(outcome, found, "Have it checked once a year.", "The customer", null, next, minutes));
    }
}
