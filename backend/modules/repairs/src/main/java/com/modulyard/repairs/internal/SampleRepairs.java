package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.*;
import static com.modulyard.repairs.internal.Bench.with;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small repair shop: a price list with parts, two months of finished repairs, and a board with something in every place. */
@Component
class SampleRepairs implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Starter starter;
    private final Bench bench;
    private final Parts parts;

    SampleRepairs(Records records, DSLContext db, Company.Current companies, Settings settings, Starter starter, Bench bench, Parts parts) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.starter = starter;
        this.bench = bench;
        this.parts = parts;
    }

    @Override public int order() { return 102; }

    private UUID fault(String kind, String name) { return db.fetchSingle("SELECT id FROM repairs.fault WHERE name = ? AND kind_id = ?::uuid AND archived_at IS NULL", name, starter.kind(kind)).get(0, UUID.class); }
    /** Moves a finished repair into the past, as if the shop had been open for a while. */
    private void earlier(UUID job, int came, int ready, int back) {
        db.execute("UPDATE repairs.job SET received_at = now() - make_interval(days => ?), quoted_at = quoted_at - make_interval(days => ?), answered_at = answered_at - make_interval(days => ?), ready_at = now() - make_interval(days => ?), returned_at = now() - make_interval(days => ?), promised_at = now() - make_interval(days => ?), warranty_until = warranty_until - ? WHERE id = ?::uuid", came, came - 1, came - 1, ready, back, ready - (came % 5 == 0 ? -1 : 1), back, job);
        db.execute("UPDATE repairs.event SET at = at - make_interval(days => ?) WHERE job_id = ?::uuid", back, job);
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM repairs.job LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = companies.get().today();
        settings.save(new Settings.Values(true, "Phones, computers and bicycles, repaired while you follow every step on your own page.", true, "We keep a thing for 90 days after it is ready. Please save your data before you bring a phone or a computer.", 90, new BigDecimal("15"), null, 14, 7, true, false, false, false, null, "KM", false));
        starter.add();
        var piece = db.fetchSingle("SELECT id FROM catalogue.unit WHERE symbol = 'pc' AND archived_at IS NULL ORDER BY id LIMIT 1").get(0, UUID.class);
        // Name, price, cost, how many are there.
        Object[][] goods = {{"Phone screen", 69, 31, 12}, {"Phone battery", 29, 9, 25}, {"Charging socket", 12, 3, 18}, {"Laptop battery", 74, 38, 4}, {"Laptop keyboard", 58, 24, 0}, {"Drive 1 TB", 89, 52, 6}, {"Bicycle chain", 24, 11, 14}, {"Inner tube", 7, 2, 60}, {"Brake pads, pair", 14, 5, 30}};
        var items = new HashMap<String, UUID>();
        var arriving = new ArrayList<Goods.Line>();
        int n = 0;
        for (var g : goods) {
            var item = records.create(Catalogue.ITEM, with("name", g[0], "code", "RP-" + (101 + n++), "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "salesPrice", g[1], "cost", g[2]));
            items.put((String) g[0], item);
            if ((int) g[3] > 0) arriving.add(new Goods.Line(item, piece, BigDecimal.valueOf((int) g[3]), BigDecimal.valueOf((int) g[2])));
        }
        var stock = parts.stock();
        if (stock != null) {
            var supplier = records.create(Contacts.CONTACT, with("name", "Volt Parts", "kind", "ORGANISATION", "supplier", true));
            var started = stock.start(new Goods.Order(Goods.Way.RECEIVE, supplier, today, null, "Opening stock of the workshop", null, null, false, arriving));
            stock.finish(started.type(), started.id());
        }
        // Kind, repair, price of the work, minutes, part.
        Object[][] prices = {{"Phone", "New screen", 40, 45, "Phone screen", 69}, {"Phone", "New battery", 25, 30, "Phone battery", 29}, {"Phone", "New charging socket", 45, 60, "Charging socket", 12}, {"Phone", "Water damage, cleaning", 60, 90, null, 0}, {"Phone", "Find the fault", 15, 20, null, 0}, {"Computer", "New battery", 25, 30, "Laptop battery", 74}, {"Computer", "New keyboard", 45, 75, "Laptop keyboard", 58}, {"Computer", "Bigger or new drive", 55, 90, "Drive 1 TB", 89},
                {"Computer", "Cleaning and new heat paste", 49, 60, null, 0}, {"Bicycle", "Service", 65, 75, null, 0}, {"Bicycle", "New inner tube", 12, 15, "Inner tube", 7}, {"Bicycle", "New chain", 18, 20, "Bicycle chain", 24}, {"Bicycle", "Set the brakes", 15, 15, null, 0}};
        for (var p : prices) {
            var fault = records.get(FAULT, fault((String) p[0], (String) p[1]));
            records.change(FAULT, fault.id(), fault.version(), with("price", p[2], "minutes", p[3], "open", true, "parts", p[4] == null ? List.of() : List.of(with("itemId", items.get(p[4]), "quantity", 1, "price", p[5]))));
        }
        var staff = db.fetch("SELECT m.user_id FROM platform.membership m WHERE m.company_id = platform.current_company() ORDER BY (m.user_id = ?::uuid) DESC, m.created_at, m.user_id LIMIT 3", Actor.current().userId()).getValues(0, UUID.class);
        // These people get their email address at the end, so that no mail goes out to them now.
        Object[][] people = {{"Laura Finch", "Phone", "Nova", "X12", "353901110001"}, {"Omar Haddad", "Phone", "Pixelon", "7a", "353901110002"}, {"Maya Lindqvist", "Computer", "Slate", "Air 13", "SL-88210"}, {"Tom Becker", "Bicycle", "Velo Nord", "City 3", "VN-5521"}, {"Sofia Rossi", "Computer", "Corvo", "Pro 15", "CV-10472"}, {"Karim Rahman", "Phone", "Nova", "X10", "353901110006"},
                {"Emma Novak", "Bicycle", "Ridgeway", "Trail 29", "RW-3307"}, {"Jonas Weber", "Computer", "Slate", "Book 14", "SL-90015"}, {"Priya Nair", "Phone", "Orchid", "S", "353901110009"}, {"Daniel Costa", "Bicycle", "Velo Nord", "Cargo", "VN-6120"}};
        var devices = new ArrayList<UUID>();
        var owners = new ArrayList<UUID>();
        for (var p : people) {
            var contact = records.create(Contacts.CONTACT, with("name", p[0], "kind", "PERSON", "customer", true, "phone", "+880 1900 " + (100000 + Math.floorMod(p[0].hashCode(), 899999))));
            owners.add(contact);
            devices.add(records.create(DEVICE, with("reminders", true, "contactId", contact, "kindId", starter.kind((String) p[1]), "brand", p[2], "model", p[3], "serial", p[4], "meter", p[1].equals("Bicycle") ? 2400 : null)));
        }

        // Finished before today: who, repair, came, ready, collected, technician, minutes.
        Object[][] done = {{0, "New battery", 58, 57, 56, 0, 28}, {1, "New screen", 55, 53, 53, 1, 50}, {2, "Cleaning and new heat paste", 50, 48, 47, 0, 65}, {3, "Service", 46, 44, 43, 2, 80}, {4, "Bigger or new drive", 41, 37, 36, 0, 95}, {5, "New charging socket", 36, 34, 33, 1, 55}, {6, "New chain", 30, 29, 29, 2, 18}, {7, "New battery", 25, 23, 22, 0, 35}, {8, "New screen", 18, 16, 15, 1, 40}, {9, "Set the brakes", 12, 12, 11, 2, 15}, {1, "New battery", 9, 8, 7, 1, 32}};
        var first = new HashMap<Integer, UUID>();
        for (var r : done) {
            int who = (int) r[0];
            var kind = (String) people[who][1];
            var id = job(owners.get(who), devices.get(who), WORDS.getOrDefault(r[1], "Does not work as it should"), List.of(fault(kind, (String) r[1])), staff.get((int) r[5] % staff.size()), "NONE");
            bench.yes(bench.job(id), List.of(), (String) people[who][0]);
            bench.move(bench.job(id), "WORKING");
            var end = java.time.OffsetDateTime.now().minusDays((int) r[3]);
            records.create(WORK, with("jobId", id, "personId", staff.get((int) r[5] % staff.size()), "startedAt", end.minusMinutes((int) r[6]), "endedAt", end));
            checks(id);
            bench.ready(bench.job(id), "FIXED");
            bench.giveBack(bench.job(id), new Bench.Back((String) people[who][0], null, false, r[1].equals("Service"), true));
            earlier(id, (int) r[2], (int) r[3], (int) r[4]);
            db.execute("UPDATE repairs.job SET stars = ?, stars_text = ? WHERE id = ?::uuid", who % 4 == 3 ? 4 : 5, who == 0 ? "Fast, and I could see every step. Thank you!" : null, id);
            first.put(who, id);
        }

        // On the board today, one or two in every place.
        var screen = job(owners.get(0), devices.get(0), "Fell on the stairs. The glass is broken, touch works in one half.", List.of(fault("Phone", "New screen")), staff.getFirst(), "NONE");
        records.set(JOB, screen, with("promisedAt", java.time.OffsetDateTime.now().minusHours(3), "priority", "NOW", "shelf", "A2"), "planned");
        bench.yes(bench.job(screen), List.of(), "Laura Finch");
        bench.move(bench.job(screen), "WORKING");
        parts.sync(bench.job(screen), false);
        bench.say(bench.job(screen), "The new screen is in. We test it now and call you before six.", true);
        bench.heard(bench.job(screen), "Great! Can you also look at the volume button?");
        var keys = job(owners.get(2), devices.get(2), "Coffee on the keyboard. Some keys stick.", List.of(fault("Computer", "New keyboard")), staff.get(1 % staff.size()), "NONE");
        records.set(JOB, keys, with("found", "Seven keys are dead. The rest of the computer is dry and works.", "shelf", "B1"), "looked at");
        bench.yes(bench.job(keys), List.of(), "Maya Lindqvist");
        bench.move(bench.job(keys), "PARTS");
        var drive = job(owners.get(4), devices.get(4), "Very slow, and it says that the disk is failing.", List.of(fault("Computer", "Bigger or new drive")), staff.getFirst(), "NONE");
        bench.addFaults(bench.job(drive), List.of(fault("Computer", "Cleaning and new heat paste")), true);
        records.set(JOB, drive, with("found", "The drive reports errors. We can still copy everything to a new one.", "shelf", "B2"), "looked at");
        bench.quote(bench.job(drive));
        db.execute("UPDATE repairs.job SET quoted_at = now() - interval '4 days', received_at = now() - interval '5 days' WHERE id = ?::uuid", drive);
        var water = job(owners.get(5), devices.get(5), "Fell into water yesterday. Does not start.", List.of(fault("Phone", "Water damage, cleaning")), staff.get(1 % staff.size()), "NONE");
        records.set(JOB, water, with("shelf", "A1"), "put away");
        bench.move(bench.job(water), "CHECKING");
        var back = bench.again(bench.job(first.get(8)), "The new screen shows a green line on the left side.");
        records.set(JOB, back, with("shelf", "A3"), "put away");
        var trail = job(owners.get(6), devices.get(6), "Yearly service, and the back brake squeaks.", List.of(fault("Bicycle", "Service"), fault("Bicycle", "Set the brakes")), staff.get(2 % staff.size()), "NONE");
        bench.yes(bench.job(trail), List.of(), "Emma Novak");
        records.set(JOB, trail, with("promisedAt", java.time.OffsetDateTime.now().plusDays(1)), "planned");
        var cargo = job(owners.get(9), devices.get(9), "Flat tyre at the back.", List.of(fault("Bicycle", "New inner tube")), staff.get(2 % staff.size()), "NONE");
        bench.yes(bench.job(cargo), List.of(), "Daniel Costa");
        bench.move(bench.job(cargo), "WORKING");
        checks(cargo);
        bench.ready(bench.job(cargo), "FIXED");
        db.execute("UPDATE repairs.job SET ready_at = now() - interval '16 days', received_at = now() - interval '17 days', shelf = 'Yard 4' WHERE id = ?::uuid", cargo);
        var asked = records.make(JOB, with("contactId", owners.get(7), "deviceId", devices.get(7), "state", "BOOKED", "problem", "The fan is loud all the time and the case gets hot.", "comesAt", today.plusDays(1).atTime(10, 0).atZone(companies.get().timeZone()).toOffsetDateTime(), "online", true, "lines", bench.lines(List.of(fault("Computer", "Cleaning and new heat paste")), false, false)));
        bench.event(asked, "STEP", "Asked for online", true);

        records.create(LOANER, with("name", "Loan phone 1", "kindId", starter.kind("Phone"), "serial", "353900000001", "things", "Charger"));
        records.create(LOANER, with("name", "Loan phone 2", "kindId", starter.kind("Phone"), "serial", "353900000002", "things", "Charger"));
        records.create(LOANER, with("name", "City bike to lend", "kindId", starter.kind("Bicycle"), "things", "Lock"));
        records.create(LOAN, with("loanerId", db.fetchSingle("SELECT id FROM repairs.loaner WHERE name = 'Loan phone 1'").get(0), "jobId", water, "dueOn", today.plusDays(5), "looked", "One scratch on the back"));
        db.execute("UPDATE repairs.device SET service_on = ?::date WHERE id = ?::uuid", today.plusDays(9), devices.get(3));
        for (int i = 0; i < people.length; i++) records.set(Contacts.CONTACT, owners.get(i), with("email", ((String) people[i][0]).toLowerCase().replace(' ', '.') + "@example.com"), "added");
    }

    private static final Map<String, String> WORDS = Map.of("New battery", "The battery is empty after two hours", "New screen", "The screen is broken", "New charging socket", "Charges only when the cable is held", "New chain", "The chain jumps", "Service", "Yearly service", "Set the brakes", "The brakes squeak", "Bigger or new drive", "No space left, and it is slow", "Cleaning and new heat paste", "Gets hot and loud");

    private UUID job(UUID contact, UUID device, String problem, List<UUID> faults, UUID who, String warranty) {
        var id = records.make(JOB, with("contactId", contact, "deviceId", device, "problem", problem, "technicianId", who, "warranty", warranty, "lines", bench.lines(faults, false, false)));
        bench.event(id, "STEP", "It is in our shop", true);
        return id;
    }
    private void checks(UUID job) {
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : bench.job(job).lines("checks")) { var line = new HashMap<>(l); line.put("before", "GOOD"); line.put("after", "GOOD"); lines.add(line); }
        records.set(JOB, job, with("checks", lines), "tested");
    }
}
