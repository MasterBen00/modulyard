package com.modulyard.law.internal;

import static com.modulyard.law.Law.MATTER;
import static com.modulyard.law.internal.LawTypes.REPORTS;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.time.LocalDate;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class LawReports {
    private static final List<Field> RANGE = List.of(Field.of("from", "From", Kind.DATE).asRequired(), Field.of("to", "To", Kind.DATE).asRequired());
    private final DSLContext db;
    private final Access access;
    LawReports(DSLContext db, Access access) { this.db = db; this.access = access; }

    @Bean Report lawProgressReport() {
        return new Report("law.progress", "Work in progress", "Time and expenses that are still to be billed.", REPORTS, List.of(), answers -> {
            access.all(REPORTS);
            var sheet = sheet(text("Matter"), number("Minutes"), money("Time at recorded rates"), money("Expenses"));
            db.fetch("""
                    SELECT m.id, m.number || ' ' || m.name, coalesce(sum(w.minutes), 0),
                           coalesce(sum(w.amount) FILTER (WHERE w.kind = 'TIME'), 0), coalesce(sum(w.amount) FILTER (WHERE w.kind = 'EXPENSE'), 0)
                    FROM law.work w JOIN law.matter m ON m.id = w.matter_id
                    LEFT JOIN law.bill b ON b.id = w.bill_id
                    WHERE m.archived_at IS NULL AND (b.id IS NULL OR b.state = 'DRAFT') GROUP BY m.id ORDER BY m.number
                    """).forEach(r -> sheet.row(0, link(r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4)));
            return sheet.done();
        });
    }

    @Bean Report lawHoursReport() {
        return new Report("law.hours", "Hours and goals", "Hours by person and week. Goals are for a full week.", REPORTS, RANGE, answers -> {
            access.all(REPORTS);
            var from = answers.date("from");
            var to = answers.date("to");
            if (from.isAfter(to) || to.isAfter(from.plusYears(2))) throw Problem.invalidField("to", "Choose a range of up to two years.");
            var sheet = sheet(date("Week of"), text("Person"), number("Hours"), number("Goal hours"), number("Hours over goal"));
            db.fetch("""
                    WITH weeks AS (SELECT generate_series(date_trunc('week', ?::date), date_trunc('week', ?::date), interval '1 week')::date AS day),
                    logged AS (SELECT w.person_id, date_trunc('week', w.date)::date AS day, sum(w.minutes)::numeric AS minutes
                         FROM law.work w JOIN law.matter m ON m.id = w.matter_id
                         WHERE m.archived_at IS NULL AND w.kind = 'TIME' AND w.date BETWEEN ?::date AND ?::date GROUP BY 1, 2),
                    pairs AS (SELECT l.person_id, l.day FROM logged l UNION SELECT g.person_id, w.day FROM law.goal g CROSS JOIN weeks w)
                    SELECT p.day, u.name, round(coalesce(l.minutes, 0) / 60, 2), round(g.weekly_minutes::numeric / 60, 2),
                           round((coalesce(l.minutes, 0) - g.weekly_minutes) / 60, 2)
                    FROM pairs p JOIN platform.app_user u ON u.id = p.person_id LEFT JOIN logged l USING (person_id, day)
                    LEFT JOIN law.goal g USING (person_id) ORDER BY p.day, u.name, p.person_id
                    """, from, to, from, to).forEach(r -> sheet.row(0, null, r.get(0, LocalDate.class), r.get(1), r.get(2), r.get(3), r.get(4)));
            return sheet.done();
        });
    }

    @Bean Report lawUnpaidReport() {
        return new Report("law.unpaid", "Unpaid law bills", "Open amounts on issued invoices.", REPORTS, List.of(), answers -> {
            access.all(REPORTS);
            var sheet = sheet(text("Matter"), text("Invoice"), date("Due on"), money("Unpaid"));
            db.fetch("""
                    SELECT m.id, m.number || ' ' || m.name, i.number, i.due_on, i.balance
                    FROM law.bill b JOIN law.matter m ON m.id = b.matter_id JOIN accounting.invoice i ON i.id = b.invoice_id
                    WHERE m.archived_at IS NULL AND i.state = 'OPEN' AND i.balance > 0 AND i.archived_at IS NULL ORDER BY i.due_on, i.number
                    """).forEach(r -> sheet.row(0, link(r.get(0)), r.get(1), r.get(2), r.get(3, LocalDate.class), r.get(4)));
            return sheet.done();
        });
    }

    @Bean Report lawTrustReport() {
        return new Report("law.client_money", "Client money by matter", "Posted client money still held by the office.", REPORTS, List.of(), answers -> {
            access.all(REPORTS);
            var sheet = sheet(text("Matter"), money("Client money held"));
            db.fetch("SELECT id, number || ' ' || name, trust_balance FROM law.matter WHERE trust_balance <> 0 AND archived_at IS NULL ORDER BY number")
                    .forEach(r -> sheet.row(0, link(r.get(0)), r.get(1), r.get(2)));
            return sheet.done();
        });
    }

    @Bean Report lawDeadlinesReport() {
        return new Report("law.deadlines", "Deadlines ahead", "Open deadlines and hearings in the chosen dates.", REPORTS, RANGE, answers -> {
            access.all(REPORTS);
            var sheet = sheet(text("Matter"), text("Date to keep"), date("Due on"), text("Check"));
            db.fetch("""
                    SELECT m.id, m.number || ' ' || m.name, d.name, d.due_on,
                           CASE WHEN NOT d.critical THEN '' WHEN d.confirmed_at IS NULL THEN 'Needs confirmation' ELSE 'Confirmed' END
                    FROM law.diary d JOIN law.matter m ON m.id = d.matter_id WHERE m.archived_at IS NULL AND d.state = 'OPEN'
                    AND d.due_on BETWEEN ?::date AND ?::date ORDER BY d.due_on, d.id
                    """, answers.date("from"), answers.date("to")).forEach(r -> sheet.row(0, link(r.get(0)), r.get(1), r.get(2), r.get(3, LocalDate.class), r.get(4)));
            return sheet.done();
        });
    }

    @Bean Report lawFieldsReport() {
        return new Report("law.fields", "Matters by field of law", "Counts by field and state.", REPORTS, List.of(), answers -> {
            access.all(REPORTS);
            var sheet = sheet(text("Field of law"), text("State"), number("Matters"));
            db.fetch("SELECT field, initcap(state), count(*) FROM law.matter WHERE archived_at IS NULL GROUP BY field, state ORDER BY field, state")
                    .forEach(r -> sheet.row(0, null, r.get(0), r.get(1), r.get(2)));
            return sheet.done();
        });
    }
    private static String link(Object id) { return "/r/" + MATTER + "/" + id; }
}
