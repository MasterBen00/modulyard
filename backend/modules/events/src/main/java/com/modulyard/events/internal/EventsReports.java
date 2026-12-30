package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;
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
class EventsReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    /** The day in the company's own time zone. */
    static String day(String moment) { return "(" + moment + " AT TIME ZONE (SELECT z.time_zone FROM platform.company z WHERE z.id = platform.current_company()))::date"; }
    private static final String THEN = "e.archived_at IS NULL AND " + day("e.starts_at") + " BETWEEN ?::date AND ?::date";

    private final DSLContext db;

    EventsReports(DSLContext db) { this.db = db; }

    @Bean
    Report eventsResultReport() {
        return new Report("events.result", "How events went", "Tickets, guests and money of the events in this time. Costs without a real amount count as planned.", EventTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), text("Event"), number("Sold"), number("Came"), number("Came, in %"), money("Tickets"), money("Other income"), money("Costs"), money("Result"), number("Stars"));
            for (var r : db.fetch("""
                    SELECT e.id, %s, e.name || CASE WHEN e.state = 'CANCELLED' THEN ' (called off)' ELSE '' END, t.sold, t.came, coalesce(b.total, 0), coalesce(c.income, 0), coalesce(c.costs, 0), b.stars
                      FROM events.event e LEFT JOIN LATERAL (SELECT count(*) FILTER (WHERE x.state IN ('VALID', 'USED'))::int AS sold, count(*) FILTER (WHERE x.state = 'USED')::int AS came FROM events.ticket x WHERE x.event_id = e.id) t ON true
                      LEFT JOIN LATERAL (SELECT sum(x.total) FILTER (WHERE x.confirmed_at IS NOT NULL) AS total, round(avg(x.stars), 1) AS stars FROM events.booking x WHERE x.event_id = e.id) b ON true
                      LEFT JOIN LATERAL (SELECT sum(coalesce(x.actual, x.planned)) FILTER (WHERE x.income) AS income, sum(coalesce(x.actual, x.planned)) FILTER (WHERE NOT x.income) AS costs FROM events.event_cost x WHERE x.parent_id = e.id) c ON true
                     WHERE """.formatted(day("e.starts_at")) + " " + THEN + " ORDER BY e.starts_at, e.name", a.date("from"), a.date("to"))) {
                int sold = r.get(3, Integer.class);
                BigDecimal tickets = r.get(5, BigDecimal.class), income = r.get(6, BigDecimal.class), costs = r.get(7, BigDecimal.class);
                sheet.row(1, "/r/" + EVENT + "/" + r.get(0), r.get(1, LocalDate.class), r.get(2), sold, r.get(4), sold == 0 ? null : r.get(4, Integer.class) * 100 / sold, tickets, income, costs, tickets.add(income).subtract(costs), r.get(8));
            }
            return sheet.done();
        });
    }
    @Bean
    Report eventsKindsReport() {
        return new Report("events.kinds", "Tickets by kind", "What was sold for the events in this time.", EventTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), text("Event"), text("Kind"), number("Sold"), number("Came"), money("Price together"));
            for (var r : db.fetch("SELECT e.id, " + day("e.starts_at") + ", e.name, t.kind, count(*)::int, count(*) FILTER (WHERE t.state = 'USED')::int, sum(t.price) FROM events.event e JOIN events.ticket t ON t.event_id = e.id AND t.state IN ('VALID', 'USED') WHERE " + THEN + " GROUP BY e.id, t.kind ORDER BY e.starts_at, e.name, t.kind", a.date("from"), a.date("to")))
                sheet.row(1, "/r/" + EVENT + "/" + r.get(0), r.get(1, LocalDate.class), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
            return sheet.done();
        });
    }
    @Bean
    Report eventsSalesReport() {
        return new Report("events.sales", "Sales by day", "What was sold in this time, for any event.", EventTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), number("Bookings"), number("Tickets"), money("Price"), number("Online, in %"));
            for (var r : db.fetch("SELECT " + day("b.confirmed_at") + ", count(*)::int, sum(b.places)::int, sum(b.total), (100 * count(*) FILTER (WHERE b.channel <> 'DESK') / count(*))::int FROM events.booking b WHERE b.archived_at IS NULL AND b.state = 'CONFIRMED' AND " + day("b.confirmed_at") + " BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 1", a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0, LocalDate.class), r.get(1), r.get(2), r.get(3), r.get(4));
            return sheet.done();
        });
    }
    @Bean
    Report eventsCodesReport() {
        return new Report("events.codes", "Discount codes", "How often each code was used for the events in this time, and what it cost.", EventTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Code"), number("Bookings"), number("Tickets"), money("Taken off"), money("Paid"));
            for (var r : db.fetch("SELECT c.id, c.name, count(*)::int, sum(b.places)::int, sum(b.saved), sum(b.total) FROM events.booking b JOIN events.code c ON c.id = b.code_id JOIN events.event e ON e.id = b.event_id WHERE b.state = 'CONFIRMED' AND " + THEN + " GROUP BY c.id, c.name ORDER BY 3 DESC, c.name", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + CODE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            return sheet.done();
        });
    }
    @Bean
    Report eventsGuestsReport() {
        return new Report("events.guests", "Guests and their answers", "Everybody with a ticket for the events in this time.", TICKET + ".view", List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), text("Event"), text("Name"), text("Email"), text("Kind"), text("Seat"), text("Booking"), text("Came"), text("Answers"));
            for (var r : db.fetch("""
                    SELECT t.id, %s, e.name, t.name, coalesce(t.email, b.email), t.kind, concat_ws(', ', t.area, t.seat), b.number, t.state = 'USED',
                           (SELECT string_agg(x.question || ': ' || x.text, '; ' ORDER BY x.id) FROM events.answer x WHERE x.booking_id = b.id AND (x.ticket_id IS NULL OR x.ticket_id = t.id))
                      FROM events.ticket t JOIN events.booking b ON b.id = t.booking_id JOIN events.event e ON e.id = t.event_id WHERE t.state IN ('VALID', 'USED') AND """.formatted(day("e.starts_at")) + " " + THEN + " ORDER BY e.starts_at, e.name, t.name LIMIT 20000", a.date("from"), a.date("to")))
                sheet.row(2, "/r/" + TICKET + "/" + r.get(0), r.get(1, LocalDate.class), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8, Boolean.class) ? "Yes" : "", r.get(9));
            return sheet.done();
        });
    }
}
