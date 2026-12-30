package com.modulyard.pharmacy.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Period;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * Medicines, patients, and the checks before something is handed out. The checks compare what the pharmacy itself wrote down:
 * they are a help for the pharmacist and no source of medical knowledge.
 */
@Component
class Care {

    record Finding(UUID id, String kind, boolean serious, String text, String answer, String answeredBy, OffsetDateTime answeredAt) {}
    private record Found(String kind, boolean serious, String text) {}
    private record Substance(UUID id, String name, String family, String from) {}

    private final DSLContext db;
    private final Company.Current companies;

    Care(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static String blank(String text) { return text == null || text.isBlank() ? null : text.strip(); }
    static String plain(BigDecimal n) { return n == null ? "" : n.stripTrailingZeros().toPlainString(); }

    // ---- set up

    void checkMedicine(Draft d) {
        if (d.link("itemId") != null) d.set("name", db.fetchSingle("SELECT name FROM catalogue.item WHERE id = ?::uuid", d.link("itemId")).get(0));
        if (d.yes("controlled") && !"PRESCRIPTION".equals(d.text("supply"))) d.problem("supply", "A controlled medicine needs a prescription.");
        if (d.get("minAge") instanceof Integer n && (n < 0 || n > 120)) d.problem("minAge", "Use 0 to 120.");
        if (d.get("most") != null && d.number("most").signum() <= 0) d.problem("most", "Enter more than 0.");
        once(d, "lines", "substanceId", "This is in the list already.");
        if (!d.isNew() && d.before().yes("controlled") && !d.yes("controlled") && db.fetchOne("SELECT 1 FROM pharmacy.register WHERE medicine_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("controlled", "It has lines in the book of controlled medicines, so it stays controlled.");
        if (!d.isNew() && !Objects.equals(d.before().link("itemId"), d.link("itemId")) && db.fetchOne("SELECT 1 FROM pharmacy.prescription_line WHERE medicine_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("itemId", "It was prescribed already. Make another medicine for the other item.");
    }
    /** An item that is called something else now is a medicine that is called something else. */
    void names() { db.execute("UPDATE pharmacy.medicine m SET name = i.name FROM catalogue.item i WHERE i.id = m.item_id AND i.name <> m.name"); }

    private static void once(Draft d, String lines, String field, String problem) {
        var seen = new HashSet<Object>();
        var all = d.lines(lines);
        for (int i = 0; i < all.size(); i++) if (all.get(i).get(field) != null && !seen.add(all.get(i).get(field))) d.problem(lines + "." + i + "." + field, problem);
    }
    void checkInteraction(Draft d) {
        if (d.link("firstId") == null || d.link("secondId") == null) return;
        if (d.link("firstId").equals(d.link("secondId"))) { d.problem("secondId", "Choose another substance."); return; }
        d.set("name", name(d.link("firstId")) + " and " + name(d.link("secondId")));
        if (db.fetchOne("SELECT 1 FROM pharmacy.interaction WHERE archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND (first_id, second_id) IN ((?::uuid, ?::uuid), (?::uuid, ?::uuid)) LIMIT 1", d.isNew() ? null : d.before().id(), d.link("firstId"), d.link("secondId"), d.link("secondId"), d.link("firstId")) != null)
            d.problem("secondId", "These two are written down already.");
    }
    private String name(UUID substance) { return db.fetchSingle("SELECT name FROM pharmacy.substance WHERE id = ?::uuid", substance).get(0, String.class); }
    void checkPlan(Draft d) {
        if (d.get("patientPercent") != null && (d.number("patientPercent").signum() < 0 || d.number("patientPercent").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("patientPercent", "Use 0 to 100.");
        if (d.get("patientFixed") != null && d.number("patientFixed").signum() < 0) d.problem("patientFixed", "Use 0 or more.");
        if (d.get("claimDays") instanceof Integer n && (n < 1 || n > 365)) d.problem("claimDays", "Use 1 to 365.");
        var lines = d.lines("lines");
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            if (l.get("covered") == null) l.put("covered", true);
            if (l.get("most") instanceof BigDecimal n && n.signum() < 0) d.problem("lines." + i + ".most", "Use 0 or more.");
            if (l.get("patientPercent") instanceof BigDecimal n && (n.signum() < 0 || n.compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("lines." + i + ".patientPercent", "Use 0 to 100.");
        }
        once(d, "lines", "medicineId", "This medicine is in the list already.");
    }
    void checkFridge(Draft d) {
        if (d.get("lowest") != null && d.get("highest") != null && d.number("highest").compareTo(d.number("lowest")) <= 0) d.problem("highest", "This has to be above the lowest.");
        if (d.get("everyHours") instanceof Integer n && (n < 1 || n > 168)) d.problem("everyHours", "Use 1 to 168.");
    }

    // ---- patients

    void checkPatient(Draft d) {
        if (d.link("contactId") != null) {
            var c = db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId"));
            d.set("name", c.get(0));
            if (db.fetchOne("SELECT 1 FROM pharmacy.patient WHERE contact_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("contactId"), d.isNew() ? null : d.before().id()) != null) d.problem("contactId", "This person is a patient already.");
            if (!d.isNew() && !d.before().link("contactId").equals(d.link("contactId")) && db.fetchOne("SELECT 1 FROM pharmacy.prescription WHERE patient_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("contactId", "There are prescriptions of this person already.");
        }
        if (d.date("bornOn") != null && d.date("bornOn").isAfter(companies.get().today())) d.problem("bornOn", "This is in the future.");
        if (d.yes("noAllergies") && !d.lines("allergies").isEmpty()) d.problem("noAllergies", "There are allergies in the list.");
        if (d.link("planId") != null && blank(d.text("memberNumber")) == null) d.problem("memberNumber", "The insurer needs the number of the member.");
    }
    void savedPatient(Rec p) { db.execute("INSERT INTO pharmacy.page_key (company_id, patient_id) VALUES (?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), p.id()); }

    // ---- the checks

    private List<Substance> substances(String sql, Object... values) {
        return db.fetch("SELECT s.id, s.name, s.family, x.name FROM pharmacy.substance s JOIN (" + sql + ") x ON x.substance_id = s.id ORDER BY s.name", values).map(r -> new Substance(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class)));
    }
    /** Looks at everything on it again. Answers to what was found before stay, and what does not apply any more goes. */
    void look(UUID fill) {
        var f = db.fetchSingle("SELECT f.patient_id, f.date, p.born_on, p.no_allergies, EXISTS (SELECT 1 FROM pharmacy.patient_allergy a WHERE a.parent_id = p.id) FROM pharmacy.fill f JOIN pharmacy.patient p ON p.id = f.patient_id WHERE f.id = ?::uuid", fill);
        var patient = f.get(0, UUID.class);
        var today = f.get(1, LocalDate.class);
        var found = new LinkedHashSet<Found>();
        if (!f.get(3, Boolean.class) && !f.get(4, Boolean.class)) found.add(new Found("UNKNOWN", false, "Nobody asked yet about allergies. Ask, and write the answer down."));

        var now = substances("SELECT ms.substance_id, m.name FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id JOIN pharmacy.medicine_substance ms ON ms.parent_id = m.id WHERE l.parent_id = ?::uuid", fill);
        for (var name : db.fetch("SELECT DISTINCT m.name FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = ?::uuid AND NOT EXISTS (SELECT 1 FROM pharmacy.medicine_substance s WHERE s.parent_id = m.id) ORDER BY 1", fill).getValues(0, String.class))
            found.add(new Found("NOT_CHECKED", false, "Nobody wrote down what works in " + name + ", so allergies and other medicines were not compared with it."));
        for (var a : db.fetch("SELECT s.id, s.name, s.family, a.text FROM pharmacy.patient_allergy a JOIN pharmacy.substance s ON s.id = a.substance_id WHERE a.parent_id = ?::uuid ORDER BY a.position", patient)) for (var s : now) {
            boolean same = s.id().equals(a.get(0));
            if (!same && (s.family() == null || !s.family().equalsIgnoreCase(a.get(2, String.class)))) continue;
            found.add(new Found("ALLERGY", true, "Allergic to " + a.get(1) + (a.get(3) == null ? "" : " (" + a.get(3) + ")") + ". " + s.from() + (same ? " has it." : " has " + s.name() + " of the same family.")));
        }

        // What the patient still takes: handed out here and not used up yet, or written down by hand.
        var takes = new ArrayList<>(substances("""
                SELECT DISTINCT ms.substance_id, m.name FROM pharmacy.fill o JOIN pharmacy.fill_line l ON l.parent_id = o.id JOIN pharmacy.medicine m ON m.id = l.medicine_id JOIN pharmacy.medicine_substance ms ON ms.parent_id = m.id
                 WHERE o.patient_id = ?::uuid AND o.id <> ?::uuid AND o.state IN ('READY', 'GIVEN') AND o.date + coalesce(l.days, 30) > ?::date
                   AND NOT EXISTS (SELECT 1 FROM pharmacy.fill_line n WHERE n.parent_id = ?::uuid AND n.rx_line_id = l.rx_line_id)""", patient, fill, today, fill));
        takes.addAll(substances("SELECT t.substance_id, 'medicine from elsewhere'::text AS name FROM pharmacy.patient_takes t WHERE t.parent_id = ?::uuid", patient));
        for (int i = 0; i < now.size(); i++) {
            var s = now.get(i);
            for (int j = i + 1; j < now.size(); j++) if (!now.get(j).from().equals(s.from())) pair(found, s, now.get(j), true);
            for (var t : takes) pair(found, s, t, false);
        }

        var age = f.get(2) == null ? null : Period.between(f.get(2, LocalDate.class), today).getYears();
        for (var l : db.fetch("SELECT m.name, m.min_age, l.rx_line_id, l.days, m.controlled FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = ?::uuid ORDER BY l.position", fill)) {
            if (l.get(1) != null && age == null) found.add(new Found("AGE", false, l.get(0) + " is for people from " + l.get(1) + " years, and the day of birth is not known."));
            else if (l.get(1) != null && age < l.get(1, Integer.class)) found.add(new Found("AGE", true, l.get(0) + " is for people from " + l.get(1) + " years, and the patient is " + age + "."));
            var last = db.fetchOne("SELECT o.date, p.days FROM pharmacy.fill o JOIN pharmacy.fill_line p ON p.parent_id = o.id WHERE p.rx_line_id = ? AND o.id <> ?::uuid AND o.state IN ('READY', 'GIVEN') AND p.days IS NOT NULL ORDER BY o.date DESC, o.id DESC LIMIT 1", l.get(2), fill);
            if (last == null) continue;
            // More than a quarter should still be there.
            var from = last.get(0, LocalDate.class).plusDays(last.get(1, Integer.class) * 3L / 4);
            if (today.isBefore(from)) found.add(new Found("EARLY", l.get(4, Boolean.class), l.get(0) + " was handed out on " + companies.get().date(last.get(0, LocalDate.class)) + " for " + last.get(1) + " days. It is early for more."));
        }

        var keep = new ArrayList<UUID>();
        for (var n : found) keep.add(db.fetchSingle("INSERT INTO pharmacy.finding (company_id, fill_id, kind, serious, text) VALUES (?::uuid, ?::uuid, ?, ?, ?) ON CONFLICT (company_id, fill_id, kind, text) DO UPDATE SET serious = excluded.serious RETURNING id",
                Actor.current().requireCompany(), fill, n.kind(), n.serious(), n.text()).get(0, UUID.class));
        db.execute("DELETE FROM pharmacy.finding WHERE fill_id = ?::uuid AND NOT id = ANY(?::uuid[])", fill, keep.toArray(UUID[]::new));
    }
    private void pair(LinkedHashSet<Found> found, Substance a, Substance b, boolean together) {
        var other = together ? b.from() : b.from().equals("medicine from elsewhere") ? b.name() + ", which the patient takes from elsewhere" : b.from() + ", which the patient still has";
        if (a.id().equals(b.id())) { found.add(new Found("DOUBLE", true, a.name() + " is in " + a.from() + " and also in " + (together ? b.from() : other) + ".")); return; }
        var i = db.fetchOne("SELECT severity, text FROM pharmacy.interaction WHERE archived_at IS NULL AND (first_id, second_id) IN ((?::uuid, ?::uuid), (?::uuid, ?::uuid)) LIMIT 1", a.id(), b.id(), b.id(), a.id());
        if (i != null) found.add(new Found("TOGETHER", i.get(0).equals("AVOID"), a.from() + " with " + other + ": " + i.get(1)));
    }

    List<Finding> findings(UUID fill) {
        return db.fetch("SELECT x.id, x.kind, x.serious, x.text, x.answer, u.name, x.answered_at FROM pharmacy.finding x LEFT JOIN platform.app_user u ON u.id = x.answered_by WHERE x.fill_id = ?::uuid ORDER BY x.serious DESC, x.id", fill)
                .map(r -> new Finding(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, OffsetDateTime.class)));
    }
    void answer(UUID fill, UUID finding, String text) {
        if (blank(text) == null || text.length() > 1000) throw Problem.invalidField("text", "Write what you decided, and why.");
        if (db.execute("UPDATE pharmacy.finding SET answer = ?, answered_by = ?::uuid, answered_at = now() WHERE id = ?::uuid AND fill_id = ?::uuid", text.strip(), Actor.current().userId(), finding, fill) == 0) throw Problem.notFound();
    }

    /** Medicines that work the same: the same substances in the same amounts, in the same form. */
    List<UUID> same(UUID medicine) {
        return db.fetch("""
                WITH w AS (SELECT m.id, lower(coalesce(m.form, '')) AS form, array_agg(s.substance_id || ' ' || lower(btrim(coalesce(s.amount, ''))) ORDER BY s.substance_id) AS what
                             FROM pharmacy.medicine m JOIN pharmacy.medicine_substance s ON s.parent_id = m.id WHERE m.archived_at IS NULL OR m.id = ?::uuid GROUP BY m.id)
                SELECT o.id FROM w JOIN w o ON o.what = w.what AND o.form = w.form AND o.id <> w.id JOIN pharmacy.medicine m ON m.id = o.id WHERE w.id = ?::uuid ORDER BY m.name""", medicine, medicine).getValues(0, UUID.class);
    }
}
