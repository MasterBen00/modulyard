package com.modulyard.helpdesk.internal;

import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.helpdesk.Helpdesk;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.Report.Answers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class HelpdeskReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field BY = by("QUEUE", "Queue", "PERSON", "Person", "PRIORITY", "Priority", "TYPE", "Type", "MONTH", "Month");

    private final DSLContext db;
    private final Company.Current companies;

    HelpdeskReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private static Field by(String... choices) { return Field.choice("by", "Add up by", choices).startingWith(choices[0]); }

    private static String chosen(Answers a, String usual) { return a.text("by") == null ? usual : a.text("by"); }

    private static String title(String by) {
        return switch (by) { case "PERSON" -> "Person"; case "PRIORITY" -> "Priority"; case "TYPE" -> "Type"; case "SOURCE" -> "Came by"; case "DAY" -> "Day"; case "MONTH" -> "Month"; default -> "Queue"; };
    }

    /** SQL for the group's name. It holds only our own words. @param moment the column that says in which month a row belongs */
    private static String name(String by, String moment) {
        return switch (by) {
            case "PERSON" -> "coalesce((SELECT u.name FROM platform.app_user u WHERE u.id = t.assignee_id), 'Nobody')";
            case "PRIORITY" -> words("t.priority", HelpdeskTypes.PRIORITIES);
            case "TYPE" -> words("t.kind", HelpdeskTypes.KINDS);
            case "SOURCE" -> words("t.source", HelpdeskTypes.SOURCES);
            case "DAY" -> "to_char(" + moment + " AT TIME ZONE z.zone, 'YYYY-MM-DD')";
            case "MONTH" -> "to_char(" + moment + " AT TIME ZONE z.zone, 'YYYY-MM')";
            default -> "coalesce((SELECT q.name FROM helpdesk.queue q WHERE q.id = t.queue_id), 'No queue')";
        };
    }

    private static String words(String column, String[] pairs) {
        var sql = new StringBuilder("CASE " + column);
        for (int i = 0; i < pairs.length; i += 2) sql.append(" WHEN '").append(pairs[i]).append("' THEN '").append(pairs[i + 1]).append("'");
        return sql.append(" ELSE 'Not set' END").toString();
    }

    /** Runs with the company's time zone as z.zone and the chosen days as z.first and z.last. */
    private Result<Record> ask(Answers a, String sql, Object... more) {
        var values = new java.util.ArrayList<Object>(java.util.Arrays.asList(companies.get().timeZone().getId(), a.date("from"), a.date("to")));
        values.addAll(List.of(more));
        return db.fetch("WITH z AS (SELECT zone, coalesce(first, '-infinity') AS first, coalesce(last, 'infinity') AS last FROM (SELECT ?::text AS zone, ?::date AS first, ?::date AS last) x) " + sql, values.toArray());
    }

    private static String inside(String moment) { return " (" + moment + " AT TIME ZONE z.zone)::date BETWEEN z.first AND z.last "; }

    private static BigDecimal percent(long part, long all) { return all == 0 ? null : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(all), 1, RoundingMode.HALF_UP); }

    @Bean
    Report ticketVolume() {
        return new Report("helpdesk.volume", "Tickets", "How many requests came in, and what happened to them.", HelpdeskTypes.REPORTS,
                List.of(FROM, TO, by("QUEUE", "Queue", "SOURCE", "Came by", "TYPE", "Type", "PRIORITY", "Priority", "PERSON", "Person", "DAY", "Day", "MONTH", "Month")), a -> {
            var by = chosen(a, "QUEUE");
            var rows = ask(a, "SELECT " + name(by, "t.created_at") + ", count(*), count(*) FILTER (WHERE t.state = 'SOLVED'), count(*) FILTER (WHERE t.state IN ('NEW', 'OPEN', 'WAITING')), count(*) FILTER (WHERE t.state = 'CLOSED')"
                    + " FROM helpdesk.ticket t, z WHERE t.state <> 'MERGED' AND" + inside("t.created_at") + "GROUP BY 1 ORDER BY 1");
            var sheet = sheet(text(title(by)), number("Came in"), number("Solved"), number("Still open"), number("Closed without answer")).note("Merged tickets count once, as the ticket they became.");
            var sums = new long[4];
            for (var r : rows) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
                for (int i = 0; i < 4; i++) sums[i] += r.get(i + 1, Long.class);
            }
            return sheet.total("Total", sums[0], sums[1], sums[2], sums[3]).done();
        });
    }

    @Bean
    Report ticketSpeed() {
        return new Report("helpdesk.speed", "Speed", "How long customers waited, in working hours.", HelpdeskTypes.REPORTS, List.of(FROM, TO, BY), a -> {
            var by = chosen(a, "QUEUE");
            var sheet = sheet(text(title(by)), number("First replies"), number("Average hours to first reply"), number("Solutions"), number("Average hours to solution"))
                    .note("Counted when the reply or solution was given, for tickets with a service target. Nights, holidays and waiting for the customer are left out.");
            var sql = """
                    , count(*) FILTER (WHERE c.kind = 'FIRST_REPLY'), round(avg(c.used_minutes) FILTER (WHERE c.kind = 'FIRST_REPLY') / 60, 1), count(*) FILTER (WHERE c.kind = 'SOLUTION'), round(avg(c.used_minutes) FILTER (WHERE c.kind = 'SOLUTION') / 60, 1)
                      FROM helpdesk.target_clock c JOIN helpdesk.ticket t ON t.id = c.ticket_id, z WHERE c.met IS NOT NULL AND""" + inside("c.stopped_at");
            for (var r : ask(a, "SELECT " + name(by, "c.stopped_at") + sql + "GROUP BY 1 ORDER BY 1")) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
            var all = ask(a, "SELECT 'All'" + sql).getFirst();
            return sheet.total("All", all.get(1), all.get(2), all.get(3), all.get(4)).done();
        });
    }

    @Bean
    Report ticketTargets() {
        return new Report("helpdesk.targets", "Targets", "Which promises were kept.", HelpdeskTypes.REPORTS, List.of(FROM, TO, BY), a -> {
            var by = chosen(a, "QUEUE");
            // A promise belongs to the period in which it was due, whether it was kept or not.
            var rows = ask(a, "SELECT " + name(by, "c.due_at") + ", c.kind, count(*) FILTER (WHERE c.met), count(*) FILTER (WHERE NOT c.met OR (c.stopped_at IS NULL AND c.due_at < now())) FROM helpdesk.target_clock c JOIN helpdesk.ticket t ON t.id = c.ticket_id, z"
                    + " WHERE (c.met IS NOT NULL OR (c.stopped_at IS NULL AND t.state <> 'WAITING' AND c.due_at < now())) AND" + inside("c.due_at") + "GROUP BY 1, 2 ORDER BY 1, 2");
            var sheet = sheet(text(title(by)), text("Target"), number("Kept"), number("Missed"), number("Kept, %")).note("Missed includes open tickets that are late now. Each ticket is judged by the target it was given at the time.");
            long kept = 0, missed = 0;
            for (var r : rows) {
                sheet.row(0, null, r.get(0), r.get(1, String.class).equals("SOLUTION") ? "Solution" : "First reply", r.get(2), r.get(3), percent(r.get(2, Long.class), r.get(2, Long.class) + r.get(3, Long.class)));
                kept += r.get(2, Long.class);
                missed += r.get(3, Long.class);
            }
            return sheet.total("All", "", kept, missed, percent(kept, kept + missed)).done();
        });
    }

    @Bean
    Report ticketReopened() {
        return new Report("helpdesk.reopened", "Reopened", "Tickets that were solved but not finished.", HelpdeskTypes.REPORTS, List.of(FROM, TO), a -> {
            var where = " FROM helpdesk.ticket t, z WHERE t.state <> 'MERGED' AND (t.solved_at IS NOT NULL OR t.reopened > 0) AND" + inside("t.created_at");
            var counts = ask(a, "SELECT count(*), count(*) FILTER (WHERE t.reopened > 0)" + where).getFirst();
            var sheet = sheet(text("Ticket"), text("Queue"), text("Person"), number("Times reopened"))
                    .note(counts.get(1) + " of " + counts.get(0) + " solved tickets that came in then were opened again" + (counts.get(0, Long.class) == 0 ? "." : ", " + percent(counts.get(1, Long.class), counts.get(0, Long.class)).toPlainString() + "%."));
            for (var r : ask(a, "SELECT t.id, t.number || ': ' || t.subject, " + name("QUEUE", "") + ", " + name("PERSON", "") + ", t.reopened" + where + "AND t.reopened > 0 ORDER BY t.reopened DESC, t.number DESC LIMIT 500"))
                sheet.row(0, "/r/" + Helpdesk.TICKET + "/" + r.get(0, UUID.class), r.get(1), r.get(2), r.get(3), r.get(4));
            return sheet.done();
        });
    }

    @Bean
    Report ticketSatisfaction() {
        return new Report("helpdesk.satisfaction", "Satisfaction", "What customers said after their request was solved.", HelpdeskTypes.REPORTS, List.of(FROM, TO, BY), a -> {
            var by = chosen(a, "QUEUE");
            var sql = ", count(*), count(s.score), round(avg(s.score), 1), count(*) FILTER (WHERE s.score >= 4) FROM helpdesk.survey s JOIN helpdesk.ticket t ON t.id = s.ticket_id, z WHERE" + inside("s.asked_at");
            var sheet = sheet(text(title(by)), number("Asked"), number("Answered"), number("Average, of 5"), number("Happy (4 or 5), %")).note("Comments are in the list of survey answers.");
            for (var r : ask(a, "SELECT " + name(by, "s.asked_at") + sql + "GROUP BY 1 ORDER BY 1")) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), percent(r.get(4, Long.class), r.get(2, Long.class)));
            var all = ask(a, "SELECT 'All'" + sql).getFirst();
            return sheet.total("All", all.get(1), all.get(2), all.get(3), percent(all.get(4, Long.class), all.get(2, Long.class))).done();
        });
    }
}
