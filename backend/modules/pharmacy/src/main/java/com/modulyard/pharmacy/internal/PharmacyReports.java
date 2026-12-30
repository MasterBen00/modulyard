package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PharmacyReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    private static final String GIVEN = "f.state = 'GIVEN' AND f.archived_at IS NULL AND f.date BETWEEN ?::date AND ?::date";
    /** The day in the company's own time zone. */
    static String day(String moment) { return "(" + moment + " AT TIME ZONE (SELECT z.time_zone FROM platform.company z WHERE z.id = platform.current_company()))::date"; }
    private static final Map<String, String> KINDS = Map.of("ALLERGY", "Allergy", "TOGETHER", "Not together", "DOUBLE", "Twice the same", "AGE", "Age", "EARLY", "Too early", "UNKNOWN", "Allergies not known", "NOT_CHECKED", "Substances not known");
    private static final Map<String, String> BOOK = Map.of("IN", "Came in", "OUT", "Handed out or left", "BACK", "Came back", "COUNT", "Counted", "DESTROYED", "Destroyed");

    private final DSLContext db;

    PharmacyReports(DSLContext db) { this.db = db; }

    @Bean
    Report pharmacyMedicinesReport() {
        return new Report("pharmacy.medicines", "Medicines handed out", "What was handed out on prescription in this time. Names no patient.", PharmacyTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Medicine"), number("Times"), number("How many"), money("Price"), money("Patients pay"), money("Insurers pay"));
            BigDecimal price = BigDecimal.ZERO, own = BigDecimal.ZERO, plan = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT m.id, m.name, count(*)::int, sum(l.quantity), sum(l.patient_pays + l.plan_pays), sum(l.patient_pays), sum(l.plan_pays) FROM pharmacy.fill f JOIN pharmacy.fill_line l ON l.parent_id = f.id JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE " + GIVEN + " GROUP BY m.id, m.name ORDER BY 5 DESC, m.name", a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/" + MEDICINE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
                price = price.add(r.get(4, BigDecimal.class));
                own = own.add(r.get(5, BigDecimal.class));
                plan = plan.add(r.get(6, BigDecimal.class));
            }
            sheet.note("Together: " + Care.plain(price) + ", of which patients pay " + Care.plain(own) + " and insurers " + Care.plain(plan) + ", without our own fee.");
            return sheet.done();
        });
    }
    @Bean
    Report pharmacyInsurersReport() {
        return new Report("pharmacy.insurers", "What insurers owe", "For everything that was handed out in this time.", PharmacyTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Insurer"), number("Times"), money("Together"), money("On no claim yet"), money("On an open claim"), money("Sent"), money("Refused"), date("Oldest without a claim"));
            for (var r : db.fetch("""
                    SELECT n.id, n.name, count(*)::int, sum(f.plan_pays), coalesce(sum(f.plan_pays) FILTER (WHERE f.claim_id IS NULL AND f.refused_why IS NULL), 0), coalesce(sum(f.plan_pays) FILTER (WHERE c.state = 'OPEN'), 0),
                           coalesce(sum(f.plan_pays) FILTER (WHERE c.state = 'SENT' AND f.refused_why IS NULL), 0), coalesce(sum(f.plan_pays) FILTER (WHERE f.refused_why IS NOT NULL), 0), min(f.date) FILTER (WHERE f.claim_id IS NULL AND f.refused_why IS NULL)
                      FROM pharmacy.fill f JOIN pharmacy.plan n ON n.id = f.plan_id LEFT JOIN pharmacy.claim c ON c.id = f.claim_id WHERE f.plan_pays > 0 AND """ + " " + GIVEN + " GROUP BY n.id, n.name ORDER BY n.name", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + PLAN + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8, LocalDate.class));
            return sheet.done();
        });
    }
    @Bean
    Report pharmacyChecksReport() {
        return new Report("pharmacy.checks", "What the checks found", "Every finding and what the pharmacist decided.", PharmacyTypes.HEALTH, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), text("Number"), text("Patient"), text("Kind"), text("Serious"), text("Finding"), text("Decision"), text("By"));
            for (var r : db.fetch("SELECT f.id, f.date, f.number, p.name, x.kind, x.serious, x.text, x.answer, u.name FROM pharmacy.finding x JOIN pharmacy.fill f ON f.id = x.fill_id JOIN pharmacy.patient p ON p.id = f.patient_id LEFT JOIN platform.app_user u ON u.id = x.answered_by WHERE f.archived_at IS NULL AND f.date BETWEEN ?::date AND ?::date ORDER BY f.date DESC, f.number, x.id LIMIT 5000", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + FILL + "/" + r.get(0), r.get(1, LocalDate.class), r.get(2), r.get(3), KINDS.getOrDefault(r.get(4, String.class), r.get(4, String.class)), r.get(5, Boolean.class) ? "Yes" : "", r.get(6), r.get(7), r.get(8));
            return sheet.done();
        });
    }
    @Bean
    Report pharmacyBookReport() {
        return new Report("pharmacy.book", "Book of controlled medicines", "Every line of the book in this time, in the order it was written.", PharmacyTypes.BOOK, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Medicine"), number("Line"), date("Day"), text("What"), number("Change"), number("Left"), text("Number"), text("Note"), text("Witness"), text("By"));
            for (var r : db.fetch("SELECT m.id, m.name, r.place, " + day("r.at") + ", r.kind, r.change, r.balance, f.number, r.text, r.witness, u.name FROM pharmacy.register r JOIN pharmacy.medicine m ON m.id = r.medicine_id LEFT JOIN pharmacy.fill f ON f.id = r.fill_id LEFT JOIN platform.app_user u ON u.id = r.user_id WHERE " + day("r.at") + " BETWEEN ?::date AND ?::date ORDER BY m.name, r.place", a.date("from"), a.date("to")))
                sheet.row(0, "/pharmacy/book/" + r.get(0), r.get(1), r.get(2), r.get(3, LocalDate.class), BOOK.get(r.get(4, String.class)), r.get(5), r.get(6), r.get(7), r.get(8), r.get(9), r.get(10));
            return sheet.done();
        });
    }
    @Bean
    Report pharmacyColdReport() {
        return new Report("pharmacy.cold", "Temperatures of the fridges", "Each reading in this time.", FRIDGE + ".view", List.of(FROM, TO), a -> {
            var sheet = sheet(text("Fridge"), date("Day"), text("Time"), number("Degrees"), text("Fine"), text("What was done"), text("By"));
            int bad = 0;
            for (var r : db.fetch("SELECT f.id, f.name, " + day("r.at") + ", to_char(r.at AT TIME ZONE (SELECT z.time_zone FROM platform.company z WHERE z.id = platform.current_company()), 'HH24:MI'), r.degrees, r.good, r.note, u.name FROM pharmacy.reading r JOIN pharmacy.fridge f ON f.id = r.fridge_id LEFT JOIN platform.app_user u ON u.id = r.user_id WHERE " + day("r.at") + " BETWEEN ?::date AND ?::date ORDER BY f.name, r.at DESC LIMIT 5000", a.date("from"), a.date("to"))) {
                if (!r.get(5, Boolean.class)) bad++;
                sheet.row(0, "/r/" + FRIDGE + "/" + r.get(0, UUID.class), r.get(1), r.get(2, LocalDate.class), r.get(3), r.get(4), r.get(5, Boolean.class) ? "Yes" : "No", r.get(6), r.get(7));
            }
            sheet.note(bad == 0 ? "Every reading was fine." : bad + " readings were outside the limits.");
            return sheet.done();
        });
    }
}
