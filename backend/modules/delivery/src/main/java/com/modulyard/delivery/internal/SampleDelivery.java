package com.modulyard.delivery.internal;

import static com.modulyard.delivery.Delivery.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Two drivers, some areas, a week of finished routes, and work for today. Addresses are invented, near real streets. */
@Component
class SampleDelivery implements SampleData.Part {

    private record Door(String name, String address, String lat, String lng, String phone) {}

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Planning planning;
    private final DriverWork work;
    private final Cash cash;

    SampleDelivery(Records records, DSLContext db, Company.Current companies, Settings settings, Planning planning, DriverWork work, Cash cash) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.planning = planning;
        this.work = work;
        this.cash = cash;
    }

    @Override public int order() { return 99; }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM delivery.driver LIMIT 1") != null) return;
        boolean bd = company.startsWith("Harbour");
        settings.save(values(bd, false));
        int money = bd ? 60 : 4;
        var charges = List.of(Map.of("upToKg", 5, "charge", money), Map.of("upToKg", 20, "charge", money * 2), Map.of("charge", money * 4));
        var windows = List.of(Map.of("starts", "09:00", "ends", "13:00", "capacity", 12), Map.of("starts", "13:00", "ends", "18:00", "capacity", 12));
        for (var a : bd ? List.of(List.of("Gulshan and Banani", "Gulshan,Banani", "23.7925", "90.4078"), List.of("Dhanmondi", "Dhanmondi", "23.7461", "90.3742"), List.of("Uttara", "Uttara", "23.8759", "90.3795"), List.of("Mirpur", "Mirpur", "23.8069", "90.3687"))
                : List.of(List.of("Camden and Islington", "NW1,N1,Camden,Islington", "51.5390", "-0.1260"), List.of("Hackney", "E8,E9,Hackney", "51.5450", "-0.0553"), List.of("Southwark", "SE1,Southwark", "51.5030", "-0.0900"), List.of("Westminster", "W1,SW1,Westminster", "51.4975", "-0.1357")))
            records.create(AREA, Map.of("name", a.get(0), "places", a.get(1), "lat", a.get(2), "lng", a.get(3), "charges", charges, "windows", windows, "freeFrom", bd ? 5000 : 80, "dailyCapacity", 20));
        var bike = records.create(VEHICLE, Map.of("name", bd ? "Motorbike" : "Cargo bike", "plate", bd ? "DHAKA-M-1201" : "No plate", "mostKg", 40, "mostParcels", 12, "costPerKm", bd ? 6 : "0.1"));
        var van = records.create(VEHICLE, Map.of("name", "Van", "plate", bd ? "DHAKA-V-4410" : "BR19 HTS", "mostKg", 600, "mostParcels", 80, "costPerKm", bd ? 22 : "0.45"));
        var hours = new ArrayList<Map<String, Object>>();
        for (var d : java.time.DayOfWeek.values()) hours.add(Map.of("weekday", d.name(), "starts", "08:30", "ends", "18:30"));
        var one = records.create(DRIVER, Map.of("name", bd ? "Jamal Hossain" : "Sam Carter", "userId", Actor.current().userId(), "phone", bd ? "+880 1700 000101" : "+44 7700 900101", "vehicleId", bike, "hours", hours));
        var two = records.create(DRIVER, Map.of("name", bd ? "Rubel Mia" : "Jo Bennett", "phone", bd ? "+880 1700 000102" : "+44 7700 900102", "vehicleId", van, "hours", hours));
        var nobody = records.create(REASON, Map.of("name", "Nobody at home", "advice", "RETRY"));
        records.create(REASON, Map.of("name", "Wrong address", "advice", "RETRY"));
        records.create(REASON, Map.of("name", "Did not want it", "advice", "RETURN"));
        records.create(REASON, Map.of("name", "Could not pay", "advice", "RETRY"));

        var doors = bd ? List.of(new Door("Farhana Akter", "House 14, Road 11, Banani, Dhaka", "23.7937", "90.4066", "+880 1700 000201"), new Door("Corner Pantry", "Shop 5, Gulshan 1 Circle, Gulshan, Dhaka", "23.7806", "90.4163", "+880 1700 000202"), new Door("Imran Chowdhury", "House 32, Road 9A, Dhanmondi, Dhaka", "23.7465", "90.3713", "+880 1700 000203"),
                new Door("Green Leaf Cafe", "Road 27, Dhanmondi, Dhaka", "23.7553", "90.3746", "+880 1700 000204"), new Door("Sadia Islam", "Sector 7, Road 18, Uttara, Dhaka", "23.8691", "90.3963", "+880 1700 000205"), new Door("Mita Store", "Section 10, Mirpur, Dhaka", "23.8069", "90.3687", "+880 1700 000206"),
                new Door("Tanvir Ahmed", "House 8, Road 4, Banani, Dhaka", "23.7896", "90.4022", "+880 1700 000207"), new Door("Lakeside Office", "Gulshan 2, Dhaka", "23.7947", "90.4144", "+880 1700 000208"))
                : List.of(new Door("Maya Collins", "18 Upper Street, Islington, London N1", "51.5362", "-0.1033", "+44 7700 900201"), new Door("Canal Books", "4 Camden Road, London NW1", "51.5407", "-0.1400", "+44 7700 900202"), new Door("Leo Harris", "77 Mare Street, Hackney, London E8", "51.5395", "-0.0570", "+44 7700 900203"),
                new Door("Bankside Studio", "30 Southwark Street, London SE1", "51.5050", "-0.0931", "+44 7700 900204"), new Door("Ivy Walker", "9 Marylebone Lane, London W1", "51.5160", "-0.1500", "+44 7700 900205"), new Door("Park Lane Print", "12 Victoria Street, London SW1", "51.4985", "-0.1337", "+44 7700 900206"),
                new Door("Noah Green", "51 Dalston Lane, Hackney, London E8", "51.5478", "-0.0680", "+44 7700 900207"), new Door("Harbour Tea Room", "2 Essex Road, London N1", "51.5385", "-0.1000", "+44 7700 900208"));
        var today = companies.get().today();
        for (int back = 6; back >= 1; back--) {
            if (back == 4) continue;
            week(today.minusDays(back), back % 2 == 0 ? two : one, back, doors, nobody, bd);
        }
        // The first driver keeps the cash of yesterday, so there is something to hand over.
        var held = cash.of(two).held();
        if (held.signum() > 0) cash.handOver(two, held, "Counted together", UUID.randomUUID());

        var mine = new ArrayList<UUID>();
        for (int i = 0; i < 4; i++) mine.add(job(doors.get(i * 2), today, i, bd, i == 3 ? "14:00" : null));
        planning.shortest(planning.assign(one, today, mine, false));
        planning.shortest(planning.assign(two, today, List.of(job(doors.get(1), today, 5, bd, null), job(doors.get(5), today, 6, bd, null), job(doors.get(3), today, 7, bd, null)), false));
        job(doors.get(7), today, 8, bd, "13:00");
        job(doors.get(2), today, 9, bd, null);
        job(doors.get(4), today.plusDays(1), 10, bd, null);
        records.create(JOB, Map.of("kind", "COLLECT", "recipient", doors.get(6).name(), "phone", doors.get(6).phone(), "address", doors.get(6).address(), "lat", doors.get(6).lat(), "lng", doors.get(6).lng(), "date", today, "parcels", 1, "goods", "One box with a broken lid"));
        settings.save(values(bd, true));
    }

    private static Settings.Values values(boolean bd, boolean tell) {
        return bd ? new Settings.Values("Tejgaon warehouse", "Tejgaon Industrial Area, Dhaka", new BigDecimal("23.7639"), new BigDecimal("90.3990"), "09:30", 18, 6, "ANY", 3, 14, 30, tell, tell, tell, false, tell, "Questions? Call our office, open every day from 9 to 6.", tell, java.util.List.of("Tyres", "Brakes", "Lights", "Papers in the van"), java.util.List.of(new Settings.Slow("08:00", "10:00", 60), new Settings.Slow("17:00", "20:00", 60)))
                : new Settings.Values("Studio", "Kings Cross, London", new BigDecimal("51.5320"), new BigDecimal("-0.1233"), "09:00", 16, 4, "ANY", 2, 14, 30, tell, tell, tell, false, false, null, tell, null, null);
    }

    private UUID job(Door door, LocalDate date, int i, boolean bd, String from) {
        var values = new HashMap<String, Object>(Map.of("recipient", door.name(), "phone", door.phone(), "address", door.address(), "lat", door.lat(), "lng", door.lng(), "date", date, "parcels", 1 + i % 3, "weight", 2 + i * 1.5,
                "goods", bd ? List.of("Snack cartons", "Tea and biscuits", "Bottled water").get(i % 3) : List.of("Printed posters", "Business cards", "Framed print").get(i % 3)));
        values.put("goodsValue", (bd ? 900 : 25) * (1 + i % 4));
        if (i % 2 == 0) values.put("cashDue", (bd ? 900 : 25) * (1 + i % 4));
        if (from != null) {
            values.put("windowFrom", from);
            values.put("windowTo", "18:00");
        }
        if (i % 3 == 1) values.put("instructions", "Ring twice. The bell is on the left.");
        return records.create(JOB, values);
    }

    /** One finished route with a late stop here and there. */
    private void week(LocalDate date, UUID driver, int back, List<Door> doors, UUID nobody, boolean bd) {
        var jobs = new ArrayList<UUID>();
        for (int i = 0; i < 4; i++) jobs.add(job(doors.get((back + i * 3) % doors.size()), date, back + i, bd, null));
        if (back % 2 == 1) for (var id : jobs) records.set(JOB, id, Map.of("windowFrom", "09:00", "windowTo", "13:00"), "changed");
        var route = planning.assign(driver, date, jobs, false);
        planning.shortest(route);
        var zone = companies.get().timeZone();
        var who = new DriverWork.Driver(driver, planning.route(route).driverName(), true);
        Instant time = Clock.at(date, bd ? "09:40" : "09:05", zone);
        act(who, "CHECK", time.minusSeconds(420), route, null, null, null);
        act(who, "START", time, route, null, null, null);
        int i = 0;
        for (var stop : planning.stops(route)) {
            time = time.plusSeconds(60L * (back == 1 && i == 1 ? 175 : 24 + i * 5));
            act(who, "ARRIVE", time, route, stop.id(), null, null);
            time = time.plusSeconds(60L * (4 + i));
            boolean fails = back == 2 && i == 2;
            act(who, fails ? "FAILED" : "DONE", time, route, stop.id(), fails ? nobody : null, stop.cashDue());
            i++;
        }
        act(who, "END", time.plusSeconds(1500), route, null, null, null);
        records.set(ROUTE, route, Map.of("meterKm", planning.route(route).plannedKm().multiply(new BigDecimal("1.4")).setScale(1, java.math.RoundingMode.HALF_UP), "otherCost", bd ? 40 : 2), "changed");
    }

    private void act(DriverWork.Driver who, String kind, Instant at, UUID route, UUID stop, UUID reason, BigDecimal cash) {
        work.act(who, new DriverWork.Act(UUID.randomUUID(), kind, at.toString(), route, stop, reason, null, null, kind.equals("DONE") ? cash : null, null, null, null, null, null, null, null));
    }
}
