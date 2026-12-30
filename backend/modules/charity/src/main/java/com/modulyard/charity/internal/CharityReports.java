package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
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
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CharityReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    static final String GOT = "g.state = 'RECEIVED' AND g.archived_at IS NULL AND g.date BETWEEN ?::date AND ?::date";

    private final DSLContext db;

    CharityReports(DSLContext db) { this.db = db; }

    @Bean
    Report charityFundsReport() {
        return new Report("charity.funds", "Funds", "What each fund had, what came in and went out in these days, and what is left. From the books, so bills and wages on the cost centre of a fund count too.", CharityTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Fund"), text("Only for its purpose"), money("Before"), money("Came in"), money("Went out"), money("Left"));
            LocalDate from = a.date("from"), to = a.date("to");
            BigDecimal before = BigDecimal.ZERO, in = BigDecimal.ZERO, out = BigDecimal.ZERO;
            for (var r : db.fetch(Funds.MONEY + "(f.archived_at IS NULL OR m.came <> 0 OR m.went <> 0) ORDER BY f.usual DESC, f.name", from, from, from, to)) {
                BigDecimal had = r.get(3, BigDecimal.class).add(r.get(7, BigDecimal.class)), came = r.get(4, BigDecimal.class), went = r.get(5, BigDecimal.class);
                sheet.row(0, "/r/" + FUND + "/" + r.get(0), r.get(1), r.get(2, Boolean.class) ? "Yes" : "", had, came, went, had.add(came).subtract(went));
                before = before.add(had);
                in = in.add(came);
                out = out.add(went);
            }
            sheet.row(0, null, "Together", "", before, in, out, before.add(in).subtract(out));
            return sheet.done();
        });
    }
    @Bean
    Report charityAppealsReport() {
        return new Report("charity.appeals", "Appeals", "Gifts of these days for each appeal, and what the appeal cost.", CharityTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Appeal"), number("Givers"), number("Gifts"), money("Gave"), money("On average"), money("Goal"), money("Cost of the appeal"));
            for (var r : db.fetch("SELECT p.id, coalesce(p.name, 'Without an appeal'), count(DISTINCT g.contact_id)::int, count(*)::int, sum(g.amount), round(avg(g.amount), 2), p.goal, p.cost FROM charity.gift g LEFT JOIN charity.appeal p ON p.id = g.appeal_id WHERE " + GOT + " GROUP BY p.id, p.name, p.goal, p.cost ORDER BY 5 DESC, 2", a.date("from"), a.date("to")))
                sheet.row(0, r.get(0) == null ? null : "/r/" + APPEAL + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7));
            return sheet.done();
        });
    }
    @Bean
    Report charityMonthsReport() {
        return new Report("charity.months", "Gifts by month", "What came in these days, and how.", CharityTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Month"), number("Givers"), number("New givers"), money("Once"), money("Regular"), money("Boxes"), money("Grants"), money("Things"), money("Together"));
            for (var r : db.fetch("""
                    SELECT date_trunc('month', g.date)::date, count(DISTINCT g.contact_id)::int, count(DISTINCT g.contact_id) FILTER (WHERE NOT EXISTS (SELECT 1 FROM charity.gift b WHERE b.contact_id = g.contact_id AND b.state = 'RECEIVED' AND b.date < date_trunc('month', g.date)))::int,
                           coalesce(sum(g.amount) FILTER (WHERE g.kind = 'MONEY' AND g.promise_id IS NULL AND g.channel IN ('ONLINE', 'DESK')), 0), coalesce(sum(g.amount) FILTER (WHERE g.promise_id IS NOT NULL), 0), coalesce(sum(g.amount) FILTER (WHERE g.channel = 'BOX'), 0),
                           coalesce(sum(g.amount) FILTER (WHERE g.channel = 'GRANT'), 0), coalesce(sum(g.amount) FILTER (WHERE g.kind = 'GOODS'), 0), sum(g.amount) FROM charity.gift g WHERE\s""" + GOT + " GROUP BY 1 ORDER BY 1", a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0, LocalDate.class), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
            return sheet.done();
        });
    }
    @Bean
    Report charityGiversReport() {
        return new Report("charity.givers", "Who came back", "Everybody who gave in the same days a year before or now. Those who did not come back stand first, with the largest gifts on top.", CharityTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Giver"), text("What happened"), money("A year before"), money("Now"), date("Last gift"));
            LocalDate from = a.date("from"), to = a.date("to");
            for (var r : db.fetch("""
                    SELECT p.id, p.name, x.before, x.now, p.last_on, EXISTS (SELECT 1 FROM charity.gift o WHERE o.contact_id = p.contact_id AND o.state = 'RECEIVED' AND o.date < ?::date) FROM charity.giver p JOIN LATERAL (
                        SELECT coalesce(sum(g.amount) FILTER (WHERE g.date BETWEEN ?::date AND ?::date), 0) AS before, coalesce(sum(g.amount) FILTER (WHERE g.date BETWEEN ?::date AND ?::date), 0) AS now FROM charity.gift g WHERE g.contact_id = p.contact_id AND g.state = 'RECEIVED' AND g.archived_at IS NULL) x ON x.before + x.now > 0
                     WHERE p.archived_at IS NULL AND p.thank_by <> 'NOTHING' ORDER BY x.now > 0, x.before + x.now DESC, p.name LIMIT 2000""", from, from.minusYears(1), to.minusYears(1), from, to)) {
                BigDecimal before = r.get(2, BigDecimal.class), now = r.get(3, BigDecimal.class);
                sheet.row(0, "/r/" + GIVER + "/" + r.get(0), r.get(1), now.signum() == 0 ? "Did not give again" : before.signum() == 0 ? r.get(5, Boolean.class) ? "Came back after a break" : "New" : now.compareTo(before) > 0 ? "Gave more" : now.compareTo(before) < 0 ? "Gave less" : "Gave the same", before, now, r.get(4, LocalDate.class));
            }
            return sheet.done();
        });
    }
    @Bean
    Report charityHelpReport() {
        return new Report("charity.help", "Help given", "What people got in these days, by kind of request.", CharityTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Kind"), number("Requests"), number("People"), money("Money"), money("Things and time, worth"), money("Together"));
            for (var r : db.fetch("""
                    SELECT coalesce(h.kind, 'Other'), count(DISTINCT h.id)::int, (SELECT sum(coalesce(x.people, 1)) FROM charity.help x WHERE x.id = ANY(array_agg(h.id)))::int, coalesce(sum(v.amount) FILTER (WHERE v.kind = 'MONEY'), 0), coalesce(sum(v.amount) FILTER (WHERE v.kind <> 'MONEY'), 0), sum(v.amount)
                      FROM charity.given v JOIN charity.help h ON h.id = v.help_id WHERE v.state = 'GIVEN' AND v.date BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 6 DESC, 1""", a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            return sheet.done();
        });
    }
    @Bean
    Report charityHoursReport() {
        return new Report("charity.hours", "Hours of volunteers", "Who helped in these days, and how long.", CharityTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Volunteer"), number("Times"), number("Hours"), number("Did not come"));
            for (var r : db.fetch("""
                    SELECT v.id, v.name, count(*) FILTER (WHERE s.state = 'CAME')::int, coalesce(sum(s.hours), 0), count(*) FILTER (WHERE s.state = 'MISSED')::int FROM charity.signup s JOIN charity.volunteer v ON v.id = s.volunteer_id JOIN charity.shift h ON h.id = s.shift_id
                     WHERE s.state IN ('CAME', 'MISSED') AND (h.starts_at AT TIME ZONE (SELECT z.time_zone FROM platform.company z WHERE z.id = platform.current_company()))::date BETWEEN ?::date AND ?::date GROUP BY v.id, v.name ORDER BY 4 DESC, v.name""", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + VOLUNTEER + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
            return sheet.done();
        });
    }
}
