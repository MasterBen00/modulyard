package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.pharmacy.internal.Care.with;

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

/** A small pharmacy with invented people. Doses and warnings are examples, and not advice. */
@Component
class SamplePharmacy implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Starter starter;
    private final Counter counter;
    private final Care care;
    private final Book book;
    private final Claims claims;

    SamplePharmacy(Records records, DSLContext db, Company.Current companies, Settings settings, Starter starter, Counter counter, Care care, Book book, Claims claims) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.starter = starter;
        this.counter = counter;
        this.care = care;
        this.book = book;
        this.claims = claims;
    }

    @Override public int order() { return 105; }

    private UUID substance(String name) { return db.fetchSingle("SELECT id FROM pharmacy.substance WHERE name = ?", name).get(0, UUID.class); }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM pharmacy.medicine LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = companies.get().today();
        starter.add();
        settings.save(new Settings.Values(180, 5, null, "Keep medicines away from children.", false, new BigDecimal("1.50"), true, false));
        records.create(INTERACTION, with("firstId", substance("Warfarin"), "secondId", substance("Ibuprofen"), "severity", "AVOID", "text", "More risk of bleeding. Call the doctor about another painkiller.", "source", "Example text"));
        records.create(INTERACTION, with("firstId", substance("Simvastatin"), "secondId", substance("Amlodipine"), "severity", "CARE", "text", "Ask about pain in the muscles, and look at the dose.", "source", "Example text"));

        var unit = records.create(Catalogue.UNIT, with("name", "Tablet or dose", "symbol", "dose", "decimals", 0));
        var category = records.create(Catalogue.CATEGORY, with("name", "Medicines"));
        // Name, substance, amount, form, who may get it, price, cost, place, warning.
        Object[][] list = {
                {"Amoxicillin 500 mg", "Amoxicillin", "500 mg", "Capsule", "PRESCRIPTION", "0.45", "0.21", "Drawer A1", "Finish the whole course"},
                {"Paracetamol 500 mg", "Paracetamol", "500 mg", "Tablet", "FREE", "0.08", "0.02", "Counter", "No other medicine with paracetamol"},
                {"Ibuprofen 400 mg", "Ibuprofen", "400 mg", "Tablet", "PHARMACIST", "0.18", "0.05", "Counter", "Take with food"},
                {"Warfarin 5 mg", "Warfarin", "5 mg", "Tablet", "PRESCRIPTION", "0.12", "0.05", "Drawer W2", "Same time each day"},
                {"Simvastatin 20 mg", "Simvastatin", "20 mg", "Tablet", "PRESCRIPTION", "0.14", "0.05", "Drawer S1", "Take in the evening"},
                {"Simvastatin 20 mg, Northern Labs", "Simvastatin", "20 mg", "Tablet", "PRESCRIPTION", "0.09", "0.03", "Drawer S1", "Take in the evening"},
                {"Amlodipine 5 mg", "Amlodipine", "5 mg", "Tablet", "PRESCRIPTION", "0.11", "0.04", "Drawer A2", null},
                {"Insulin pen 3 ml", "Insulin", "300 units", "Pen", "PRESCRIPTION", "9.80", "6.90", "Fridge", "Keep unopened pens in the fridge"},
                {"Morphine 10 mg", "Morphine", "10 mg", "Tablet", "PRESCRIPTION", "0.60", "0.28", "Safe", "May make you sleepy. Do not drive"}};
        var medicine = new HashMap<String, UUID>();
        var goods = new ArrayList<Goods.Line>();
        for (var m : list) {
            var item = records.create(Catalogue.ITEM, with("name", m[0], "kind", "GOODS", "state", "ACTIVE", "unitId", unit, "categoryId", category, "salesPrice", new BigDecimal((String) m[5]), "cost", new BigDecimal((String) m[6])));
            medicine.put((String) m[0], records.create(MEDICINE, with("itemId", item, "supply", m[4], "controlled", m[1].equals("Morphine"), "cold", m[1].equals("Insulin"), "form", m[3], "strength", m[2], "place", m[7], "warnings", m[8], "most", m[4].equals("FREE") ? BigDecimal.valueOf(40) : null, "minAge", m[1].equals("Simvastatin") ? 10 : null,
                    "lines", List.of(with("substanceId", substance((String) m[1]), "amount", m[2])))));
            goods.add(new Goods.Line(item, null, BigDecimal.valueOf(m[1].equals("Insulin") ? 40 : m[1].equals("Morphine") ? 200 : 1200), new BigDecimal((String) m[6])));
        }
        var supplier = records.create(Contacts.CONTACT, with("name", "Meadow Medical Supplies", "kind", "ORGANISATION", "supplier", true, "email", "orders@meadowmedical.example.test"));
        var stock = counter.stock();
        if (stock != null) Actor.withModuleRights(() -> {
            var made = stock.start(new Goods.Order(Goods.Way.RECEIVE, supplier, today.minusDays(60), null, "Opening", "First stock of medicines", null, false, goods));
            stock.finish(made.type(), made.id());
            return null;
        });
        var morphine = medicine.get("Morphine 10 mg");
        if (book.balance(morphine).signum() == 0) book.enter(morphine, new Book.Entry("IN", BigDecimal.valueOf(200), "Delivery of Meadow Medical Supplies", null));

        var insurer = records.create(PLAN, with("name", "Riverside Health Fund", "contactId", records.create(Contacts.CONTACT, with("name", "Riverside Health Fund", "kind", "ORGANISATION", "customer", true, "email", "claims@riversidehealth.example.test")), "patientPercent", 20, "patientFixed", 0, "claimDays", 30));
        var doctor = records.create(PRESCRIBER, with("name", "Dr Hana Weiss", "licence", "HW-20418", "practice", "Lakeside Practice", "phone", "+1 555 0144"));
        var hospital = records.create(PRESCRIBER, with("name", "Dr Omar Reyes", "licence", "OR-11873", "practice", "City Hospital"));
        var people = new HashMap<String, UUID>();
        Object[][] patients = {{"Nora Fields", 71, null, List.of(with("substanceId", substance("Warfarin"), "text", "5 mg each evening, from the hospital")), true}, {"Peter Lang", 58, null, List.of(), true}, {"Mia Torres", 34, List.of(with("substanceId", substance("Phenoxymethylpenicillin"), "text", "Rash as a child")), List.of(), false}, {"Samuel Okoro", 46, null, List.of(), false}};
        for (var p : patients) people.put((String) p[0], records.create(PATIENT, with("contactId", records.create(Contacts.CONTACT, with("name", p[0], "kind", "PERSON", "customer", true, "email", ((String) p[0]).toLowerCase().replace(' ', '.') + "@example.test")), "bornOn", today.minusYears((Integer) p[1]).minusDays(100),
                "noAllergies", p[2] == null, "allergies", p[2] == null ? List.of() : p[2], "takes", p[3], "planId", p[4].equals(true) ? insurer : null, "memberNumber", p[4].equals(true) ? "RHF-" + (4000 + (Integer) p[1]) : null)));

        // Handed out four weeks ago, and nearly used up.
        var heart = rx(people.get("Peter Lang"), doctor, 28, line(medicine.get("Simvastatin 20 mg"), 30, "1 tablet in the evening", 30, 5), line(medicine.get("Amlodipine 5 mg"), 30, "1 tablet in the morning", 30, 5));
        given(heart, "Peter Lang", 27);
        given(rx(people.get("Samuel Okoro"), hospital, 12, line(morphine, 20, "1 tablet every 12 hours when needed", 10, 0)), "Samuel Okoro", 11);
        // Lies ready.
        var insulin = counter.prepare(rx(people.get("Samuel Okoro"), doctor, 1, line(medicine.get("Insulin pen 3 ml"), 5, "As shown, before meals", 30, 5)), List.of());
        counter.checked(records.get(FILL, insulin));
        // The checks find something about both of these.
        counter.prepare(rx(people.get("Mia Torres"), doctor, 0, line(medicine.get("Amoxicillin 500 mg"), 21, "1 capsule 3 times a day", 7, 0)), List.of());
        counter.prepare(rx(people.get("Nora Fields"), hospital, 0, line(medicine.get("Ibuprofen 400 mg"), 20, "1 tablet with food, when it hurts", 7, 0)), List.of());
        rx(people.get("Nora Fields"), doctor, 2, line(medicine.get("Warfarin 5 mg"), 90, "1 tablet at 18:00", 90, 1));
        claims.collect(insurer, today);
        records.make(REQUEST, with("name", "More of " + records.get(PRESCRIPTION, heart).text("number"), "patientId", people.get("Peter Lang"), "prescriptionId", heart, "text", "Can I collect it on Friday?", "state", "NEW"));
        var fridge = db.fetchSingle("SELECT id FROM pharmacy.fridge ORDER BY id LIMIT 1").get(0, UUID.class);
        for (int ago = 6; ago >= 0; ago--) {
            book.read(fridge, new BigDecimal(ago == 3 ? "9.4" : "4." + (ago + 2)), ago == 3 ? "The door was open. Closed it, and the medicines were moved for two hours." : null);
            db.execute("UPDATE pharmacy.reading SET at = now() - ? * interval '1 day' - interval '2 hours' WHERE id = (SELECT id FROM pharmacy.reading ORDER BY id DESC LIMIT 1)", ago);
        }
    }
    private static Map<String, Object> line(UUID medicine, int quantity, String dose, int days, int refills) { return with("medicineId", medicine, "quantity", BigDecimal.valueOf(quantity), "dose", dose, "days", days, "refills", refills); }
    @SafeVarargs
    private UUID rx(UUID patient, UUID doctor, int ago, Map<String, Object>... lines) { return records.create(PRESCRIPTION, with("patientId", patient, "prescriberId", doctor, "date", companies.get().today().minusDays(ago), "lines", List.of(lines))); }
    private void given(UUID rx, String to, int ago) {
        var fill = counter.prepare(rx, List.of());
        for (var f : care.findings(fill)) care.answer(fill, f.id(), "Talked to the doctor, and it is fine.");
        counter.checked(records.get(FILL, fill));
        counter.give(records.get(FILL, fill), new Counter.Give(to, "Passport", true, true, null));
        db.execute("UPDATE pharmacy.fill SET date = date - ?, given_at = given_at - ? * interval '1 day' WHERE id = ?::uuid", ago, ago, fill);
        db.execute("UPDATE pharmacy.prescription SET next_on = next_on - ? WHERE id = ?::uuid", ago, rx);
    }
}
