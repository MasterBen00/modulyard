package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Actor;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.projects.Projects;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BuildReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    /** The day in the company's own time zone. */
    static String day(String moment) { return "(" + moment + " AT TIME ZONE (SELECT z.time_zone FROM platform.company z WHERE z.id = platform.current_company()))::date"; }
    private static final Map<String, String> STATES = Map.of("DRAFT", "Being worked out", "SENT", "Sent", "WON", "Won", "LOST", "Lost");
    private static final String SHEETS = "s.state = 'APPROVED' AND s.archived_at IS NULL AND s.date BETWEEN ?::date AND ?::date";

    private final DSLContext db;

    BuildReports(DSLContext db) { this.db = db; }

    private static BigDecimal n(Object value) { return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString()); }
    private static BigDecimal by(Object part, Object all, int digits) { return n(all).signum() == 0 || part == null ? null : n(part).divide(n(all), digits, RoundingMode.HALF_UP); }
    private static BigDecimal percent(Object part, Object all) { return by(n(part).movePointRight(2), all, 1); }

    @Bean
    Report constructionEstimatesReport() {
        return new Report("construction.estimates", "Estimates won and lost", "All estimates made in this time, with what would be left above the expected cost.", BuildTypes.MONEY, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Estimate"), text("Work"), text("Client"), text("State"), money("Price"), money("Expected cost"), money("Left"), number("Left, %"), text("Why it was lost"));
            BigDecimal won = BigDecimal.ZERO, answered = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT e.id, e.number, e.name, c.name, e.state, e.total, e.cost, e.lost_why FROM construction.estimate e JOIN contacts.contact c ON c.id = e.contact_id WHERE e.archived_at IS NULL AND " + day("e.created_at") + " BETWEEN ?::date AND ?::date ORDER BY e.number DESC", a.date("from"), a.date("to"))) {
                var left = n(r.get(5)).subtract(n(r.get(6)));
                sheet.row(0, "/r/" + ESTIMATE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), STATES.get(r.get(4, String.class)), r.get(5), r.get(6), left, percent(left, r.get(5)), r.get(7));
                if (List.of("WON", "LOST").contains(r.get(4, String.class))) answered = answered.add(n(r.get(5)));
                if ("WON".equals(r.get(4))) won = won.add(n(r.get(5)));
            }
            if (answered.signum() > 0) sheet.note("Won: " + percent(won, answered) + "% of the value of all estimates with an answer.");
            return sheet.done();
        });
    }
    @Bean
    Report constructionCostsReport(BuildController inside) {
        return new Report("construction.costs", "Projects: price and expected cost", "For each active project with work items. Expected in the end is the cost so far and the budget of what is not measured yet. While the books know less than the day sheets, the budget of the measured work counts as the cost so far.", BuildTypes.MONEY, List.of(), a -> {
            var sheet = sheet(text("Project"), money("Price"), money("Budget"), number("Measured, %"), money("Should have cost so far"), money("On day sheets"), money("In the books"), money("Expected in the end"), money("Profit in the end"));
            for (var id : db.fetch("SELECT p.id FROM projects.project p WHERE p.state = 'ACTIVE' AND p.archived_at IS NULL AND EXISTS (SELECT 1 FROM projects.work_item w WHERE w.project_id = p.id AND w.archived_at IS NULL) ORDER BY p.name").getValues(0, UUID.class)) {
                var c = Actor.withModuleRights(() -> inside.cost(id));
                sheet.row(0, "/construction/cost/" + id, c.name(), c.value(), c.budget(), percent(c.parts().stream().map(BuildController.Part::measuredValue).reduce(BigDecimal.ZERO, BigDecimal::add), c.parts().stream().map(BuildController.Part::value).reduce(BigDecimal.ZERO, BigDecimal::add)), c.earned(), c.spent(), c.paid(), c.expected(), c.profit());
            }
            return sheet.done();
        });
    }
    @Bean
    Report constructionOutputReport() {
        return new Report("construction.output", "Hours for each unit of work", "What approved day sheets say, next to what the estimate expected. Use it to correct your rates.", BuildTypes.REPORTS, List.of(FROM, TO, Field.link("project", "Project", Projects.PROJECT)), a -> {
            var sheet = sheet(text("Work item"), text("Project"), text("Unit"), number("Done"), number("Hours"), number("Hours each"), number("Expected each"), number("Difference, %"));
            for (var r : db.fetch("WITH worked AS (SELECT l.work_item_id AS id, sum(l.people * l.hours) AS hours FROM construction.sheet_labour l JOIN construction.sheet s ON s.id = l.parent_id WHERE " + SHEETS + " GROUP BY 1), made AS (SELECT l.work_item_id AS id, sum(l.quantity) AS quantity FROM construction.sheet_done l JOIN construction.sheet s ON s.id = l.parent_id WHERE " + SHEETS + " GROUP BY 1)"
                    + " SELECT w.id, w.code || ' ' || w.name, p.name, w.unit, m.quantity, h.hours, (SELECT max(l.hours) FROM construction.estimate_line l JOIN construction.estimate e ON e.id = l.parent_id WHERE e.project_id = p.id AND lower(l.code) = lower(w.code)) FROM projects.work_item w JOIN projects.project p ON p.id = w.project_id JOIN made m ON m.id = w.id JOIN worked h ON h.id = w.id WHERE ?::uuid IS NULL OR p.id = ?::uuid ORDER BY p.name, w.code",
                    a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.link("project"), a.link("project"))) {
                var each = by(r.get(5), r.get(4), 3);
                sheet.row(0, "/r/" + Projects.WORK_ITEM + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), each, n(r.get(6)).signum() == 0 ? null : n(r.get(6)).setScale(3, RoundingMode.HALF_UP), n(r.get(6)).signum() == 0 || each == null ? null : percent(each.subtract(n(r.get(6))), r.get(6)));
            }
            return sheet.done();
        });
    }
    @Bean
    Report constructionDefectsReport() {
        return new Report("construction.defects", "Defects by company", "Who has to repair the most, and how fast it happens. Days count from the day it was sent.", BuildTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Who repairs it"), number("Found"), number("Open"), number("Late"), number("To look at"), number("Days until repaired, middle"));
            for (var r : db.fetch("SELECT c.id, coalesce(c.name, 'Nobody was chosen'), count(*), count(*) FILTER (WHERE f.state = 'OPEN'), count(*) FILTER (WHERE f.state = 'OPEN' AND f.due_on < ?::date), count(*) FILTER (WHERE f.state = 'FIXED'), percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM f.fixed_at - f.told_at) / 86400)"
                    + " FROM construction.defect f LEFT JOIN contacts.contact c ON c.id = f.contact_id WHERE f.archived_at IS NULL AND " + day("f.created_at") + " BETWEEN ?::date AND ?::date GROUP BY c.id, c.name ORDER BY 3 DESC, 2", a.date("to"), a.date("from"), a.date("to")))
                sheet.row(0, r.get(0) == null ? null : "/r/contacts.contact/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6) == null ? null : n(r.get(6)).setScale(1, RoundingMode.HALF_UP));
            return sheet.done();
        });
    }
    @Bean
    Report constructionMachinesReport() {
        return new Report("construction.machines", "Machines: at work and waiting", "From approved day sheets. A hired machine that mostly waits can go back.", BuildTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Machine"), text("Whose is it"), text("Stands at"), number("Days"), number("Hours at work"), number("Hours waiting"), number("At work, %"), date("Hired until"));
            for (var r : db.fetch("SELECT m.id, m.name, m.ownership, p.name, count(DISTINCT s.date), sum(l.hours), sum(l.idle), m.hired_until FROM construction.sheet_machine l JOIN construction.sheet s ON s.id = l.parent_id JOIN construction.machine m ON m.id = l.machine_id LEFT JOIN projects.project p ON p.id = m.project_id WHERE " + SHEETS + " GROUP BY m.id, m.name, m.ownership, p.name, m.hired_until ORDER BY 6 DESC, 2", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + MACHINE + "/" + r.get(0), r.get(1), "HIRED".equals(r.get(2)) ? "Hired" : "Ours", r.get(3), r.get(4), r.get(5), r.get(6), percent(r.get(5), n(r.get(5)).add(n(r.get(6)))), r.get(7));
            return sheet.done();
        });
    }
    @Bean
    Report constructionSafetyReport() {
        return new Report("construction.safety", "Safety on site", "Accidents, what almost went wrong, and talks, next to the hours on approved day sheets.", BuildTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Project"), number("Accidents"), number("Almost went wrong"), number("Damage"), number("Safety talks"), number("Working days lost"), number("Still open"), number("Hours worked"), number("Accidents in 100,000 hours"));
            for (var r : db.fetch("SELECT p.id, p.name, count(i.id) FILTER (WHERE i.kind = 'ACCIDENT'), count(i.id) FILTER (WHERE i.kind = 'NEAR_MISS'), count(i.id) FILTER (WHERE i.kind = 'DAMAGE'), count(i.id) FILTER (WHERE i.kind = 'TALK'), coalesce(sum(i.lost_days), 0), count(i.id) FILTER (WHERE i.state = 'OPEN'),"
                    + " (SELECT coalesce(sum(s.hours), 0) FROM construction.sheet s WHERE s.project_id = p.id AND " + SHEETS + ") FROM projects.project p LEFT JOIN construction.incident i ON i.project_id = p.id AND i.archived_at IS NULL AND i.date BETWEEN ?::date AND ?::date WHERE EXISTS (SELECT 1 FROM construction.incident x WHERE x.project_id = p.id) OR EXISTS (SELECT 1 FROM construction.sheet x WHERE x.project_id = p.id) GROUP BY p.id, p.name ORDER BY p.name", a.date("from"), a.date("to"), a.date("from"), a.date("to")))
                sheet.row(0, "/construction/site/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8), by(n(r.get(2)).multiply(BigDecimal.valueOf(100_000)), r.get(8), 1));
            return sheet.done();
        });
    }
}
