package com.modulyard.risk.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RiskReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final Map<String, String> LEVELS = Map.of("LOW", "Low", "MEDIUM", "Medium", "HIGH", "High", "EXTREME", "Extreme");
    private static final List<String> EFFECTS = List.of("1, small", "2, minor", "3, serious", "4, very serious", "5, disaster");

    private final DSLContext db;
    private final Company.Current companies;

    RiskReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Bean
    Report riskDuties() {
        return new Report("risk.duties", "Duties and overdue duties", "What is overdue now, and for each duty how often it was done in time on these days.", RiskTypes.REPORTS, List.of(FROM, TO), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Duty"), text("Who does it"), date("Due on"), number("Days late"), number("Due"), number("In time"), number("Late or open"), number("Excused"));
            var late = db.fetch("SELECT t.id, t.name, u.name, t.due_on FROM risk.task t LEFT JOIN platform.app_user u ON u.id = t.assignee_id WHERE t.state = 'OPEN' AND t.archived_at IS NULL AND t.due_on < ?::date ORDER BY t.due_on, t.id", today);
            sheet.heading("Overdue now");
            for (var r : late) sheet.row(1, "/r/" + TASK + "/" + r.get(0), r.get(1), r.get(2), r.get(3), BigDecimal.valueOf(today.toEpochDay() - r.get(3, LocalDate.class).toEpochDay()), null, null, null, null);
            sheet.heading("By duty");
            long due = 0, good = 0, bad = 0, excused = 0;
            for (var r : db.fetch("""
                    SELECT d.id, d.name, u.name, count(*), count(*) FILTER (WHERE t.state = 'DONE' AND (t.done_at AT TIME ZONE ?)::date <= t.due_on), count(*) FILTER (WHERE t.state = 'EXCUSED')
                      FROM risk.task t JOIN risk.duty d ON d.id = t.duty_id LEFT JOIN platform.app_user u ON u.id = d.assignee_id WHERE t.archived_at IS NULL AND t.due_on BETWEEN ?::date AND ?::date AND (t.state <> 'OPEN' OR t.due_on < ?::date)
                     GROUP BY d.id, d.name, u.name ORDER BY d.name, d.id""", companies.get().timeZone().getId(), a.date("from"), a.date("to"), today)) {
                long all = r.get(3, Long.class), inTime = r.get(4, Long.class), ex = r.get(5, Long.class), rest = all - inTime - ex;
                sheet.row(1, "/r/" + DUTY + "/" + r.get(0), r.get(1), r.get(2), null, null, BigDecimal.valueOf(all), BigDecimal.valueOf(inTime), BigDecimal.valueOf(rest), BigDecimal.valueOf(ex));
                due += all;
                good += inTime;
                bad += rest;
                excused += ex;
            }
            sheet.total("Total", null, null, null, BigDecimal.valueOf(due), BigDecimal.valueOf(good), BigDecimal.valueOf(bad), BigDecimal.valueOf(excused));
            return sheet.note(late.isEmpty() ? "Nothing is overdue." : late.size() + " overdue now.").done();
        });
    }

    @Bean
    Report riskLicences() {
        return new Report("risk.licences", "Licences and when they end", "Every licence, permit, insurance and certificate, the first to end on top.", RiskTypes.REPORTS, List.of(), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Name"), text("Number"), date("Valid until"), number("Days left"), text("State"), text("Who renews it"));
            for (var r : db.fetch("SELECT l.id, l.name, l.number, l.valid_until, l.state, u.name FROM risk.licence l LEFT JOIN platform.app_user u ON u.id = l.assignee_id WHERE l.archived_at IS NULL ORDER BY l.valid_until NULLS LAST, l.name")) {
                var until = r.get(3, LocalDate.class);
                sheet.row(0, "/r/" + LICENCE + "/" + r.get(0), r.get(1), r.get(2), until, until == null ? null : BigDecimal.valueOf(until.toEpochDay() - today.toEpochDay()), r.get(4).equals("RENEWING") ? "Being renewed" : until != null && until.isBefore(today) ? "Ended" : "Valid", r.get(5));
            }
            return sheet.done();
        });
    }

    @Bean
    Report riskActions() {
        return new Report("risk.actions", "Open actions", "What still has to be put right, and what waits for someone to see whether it worked.", RiskTypes.REPORTS, List.of(Field.link("person", "Only", Field.MEMBER)), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Action"), text("Number"), text("Who does it"), date("Due on"), number("Days late"), text("State"), text("Because of"));
            for (var r : db.fetch("""
                    SELECT x.id, x.title, x.number, u.name, x.due_on, x.state, coalesce(i.number || ' ' || i.title, f.number || ' ' || f.title, n.number || ' ' || n.name, k.number || ' ' || k.name, q.name)
                      FROM risk.action x LEFT JOIN platform.app_user u ON u.id = x.assignee_id LEFT JOIN risk.incident i ON i.id = x.incident_id LEFT JOIN risk.finding f ON f.id = x.finding_id LEFT JOIN risk.inspection n ON n.id = x.inspection_id
                      LEFT JOIN risk.risk k ON k.id = x.risk_id LEFT JOIN risk.requirement q ON q.id = x.requirement_id
                     WHERE x.state IN ('OPEN', 'DONE') AND x.archived_at IS NULL AND (?::uuid IS NULL OR x.assignee_id = ?::uuid) ORDER BY x.state DESC, x.due_on, x.number""", a.link("person"), a.link("person"))) {
                var due = r.get(4, LocalDate.class);
                boolean open = r.get(5).equals("OPEN");
                sheet.row(0, "/r/" + ACTION + "/" + r.get(0), r.get(1), r.get(2), r.get(3), due, open && due.isBefore(today) ? BigDecimal.valueOf(today.toEpochDay() - due.toEpochDay()) : null, open ? "Open" : "To be confirmed", r.get(6));
            }
            return sheet.done();
        });
    }

    @Bean
    Report riskIncidents() {
        return new Report("risk.incidents", "Incidents by month", "Accidents, incidents and near misses for each month, with the serious ones, days away from work, and the causes that were found.", RiskTypes.REPORTS, List.of(FROM, TO), a -> {
            var zone = companies.get().timeZone().getId();
            var sheet = sheet(text("Month"), number("Accidents"), number("Incidents"), number("Near misses"), number("Serious"), number("Days away"));
            var found = db.fetch("""
                    SELECT date_trunc('month', i.happened_at AT TIME ZONE ?)::date, count(*) FILTER (WHERE i.kind = 'ACCIDENT'), count(*) FILTER (WHERE i.kind = 'INCIDENT'), count(*) FILTER (WHERE i.kind = 'NEAR_MISS'), count(*) FILTER (WHERE i.severity IN ('SERIOUS', 'VERY_SERIOUS')),
                           coalesce(sum((SELECT sum(p.days_away) FROM risk.incident_person p WHERE p.parent_id = i.id)), 0)
                      FROM risk.incident i WHERE (i.happened_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date GROUP BY 1""", zone, zone, a.date("from"), a.date("to")).intoMap(r -> YearMonth.from(r.get(0, LocalDate.class)));
            var sums = new long[5];
            for (var month = YearMonth.from(a.date("from")); !month.isAfter(YearMonth.from(a.date("to"))); month = month.plusMonths(1)) {
                var values = new Object[6];
                values[0] = MONTH.format(month);
                for (int i = 0; i < 5; i++) {
                    long n = found.containsKey(month) ? found.get(month).get(i + 1, Long.class) : 0;
                    sums[i] += n;
                    values[i + 1] = BigDecimal.valueOf(n);
                }
                sheet.row(0, null, values);
            }
            sheet.total("Total", BigDecimal.valueOf(sums[0]), BigDecimal.valueOf(sums[1]), BigDecimal.valueOf(sums[2]), BigDecimal.valueOf(sums[3]), BigDecimal.valueOf(sums[4]));
            var causes = db.fetch("SELECT cause_kind, count(*) FROM risk.incident WHERE cause_kind IS NOT NULL AND (happened_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 2 DESC, 1", zone, a.date("from"), a.date("to"));
            var names = Map.of("PEOPLE", "people", "EQUIPMENT", "machines and tools", "WAY_OF_WORKING", "the way of working", "MATERIAL", "material", "SURROUNDINGS", "the surroundings", "MANAGEMENT", "management");
            return sheet.note(causes.isEmpty() ? null : "Causes found: " + String.join(", ", causes.map(r -> names.get(r.get(0, String.class)) + " " + r.get(1))) + ".").done();
        });
    }

    @Bean
    Report riskMap() {
        return new Report("risk.map", "Risk map", "How many risks there are for each chance and effect, with their controls, and the highest ones below.", RiskTypes.REPORTS, List.of(Field.of("before", "Without the controls", Kind.YES_NO)), a -> {
            var suffix = a.yes("before") ? "" : "_now";
            var sheet = sheet(text("Effect"), number("Chance 1, rare"), number("Chance 2"), number("Chance 3"), number("Chance 4"), number("Chance 5, almost sure"));
            var counts = db.fetch("SELECT chance" + suffix + ", effect" + suffix + ", count(*) FROM risk.risk WHERE archived_at IS NULL GROUP BY 1, 2");
            for (int effect = 5; effect >= 1; effect--) {
                var values = new Object[6];
                values[0] = EFFECTS.get(effect - 1);
                for (int chance = 1; chance <= 5; chance++) {
                    int c = chance, e = effect;
                    values[chance] = counts.stream().filter(r -> r.get(0).equals(c) && r.get(1).equals(e)).map(r -> r.get(2, BigDecimal.class)).findFirst().orElse(null);
                }
                sheet.row(0, "/risk/map" + (a.yes("before") ? "?before=1" : ""), values);
            }
            var top = db.fetch("SELECT number || ' ' || name, score, level FROM risk.risk WHERE archived_at IS NULL ORDER BY score DESC, number LIMIT 3");
            return sheet.note(top.isEmpty() ? "No risks are recorded yet." : "Highest now: " + String.join("; ", top.map(r -> r.get(0) + ", " + r.get(1) + " " + LEVELS.get(r.get(2, String.class)).toLowerCase(Locale.ROOT))) + ".").done();
        });
    }
}
