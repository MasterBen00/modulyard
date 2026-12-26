package com.modulyard.bookings.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.bookings.Bookings;
import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BookingsInsights {

    private static final String SEE = Bookings.BOOKING + ".view";
    private static final String NAMED = "SELECT b.number || ', ' || c.name || ': ' || s.name || ', ' || to_char(b.date, 'FMDD Mon') || ' ' || b.time, b.id FROM bookings.booking b JOIN contacts.contact c ON c.id = b.contact_id JOIN bookings.service s ON s.id = b.service_id ";

    @Bean
    Insights bookingsFigures(DSLContext db) {
        return new Insights("bookings", List.of(
                new Watch("bookings.nobody", "Bookings today without a person", Watch.Kind.UNUSUAL, "The service needs a person, but nobody is booked for it, or that person is off today. Open the booking and choose someone else.", SEE, day -> Watch.rows(db, Bookings.BOOKING, NAMED + """
                         WHERE b.date = ?::date AND b.state IN ('BOOKED', 'ARRIVED') AND b.archived_at IS NULL
                           AND EXISTS (SELECT 1 FROM bookings.service_need n JOIN bookings.resource x ON x.id = n.resource_id WHERE n.parent_id = b.service_id AND x.kind = 'PERSON')
                           AND NOT EXISTS (SELECT 1 FROM (SELECT resource_id FROM bookings.booking_resource WHERE parent_id = b.id UNION ALL SELECT resource_id FROM bookings.session_resource WHERE parent_id = b.session_id) l JOIN bookings.resource x ON x.id = l.resource_id
                                            WHERE x.kind = 'PERSON' AND x.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM bookings.day_off o WHERE o.archived_at IS NULL AND b.date BETWEEN o.starts_on AND o.ends_on
                                                  AND (o.resource_id IS NULL OR o.resource_id = x.id) AND (o.branch_id IS NULL OR o.branch_id = x.branch_id)))
                         ORDER BY b.starts_at, b.id""", day)),
                new Watch("bookings.deposits", "Deposits not paid", Watch.Kind.UNPAID, "The booking is within 7 days and its deposit is not paid in full. Ask the customer, and record the payment on the booking.", SEE, day -> Watch.rows(db, Bookings.BOOKING, NAMED
                        + "WHERE b.state = 'BOOKED' AND b.archived_at IS NULL AND b.deposit > 0 AND b.date BETWEEN ?::date AND ?::date + 7 AND " + BookingMoney.PAID + " < b.deposit ORDER BY b.starts_at, b.id", day, day)),
                new Watch("bookings.open", "Bookings that nobody closed", Watch.Kind.CHECK, "The day has passed. Say whether the customer came, so the reports and invoices are right.", SEE, day -> Watch.rows(db, Bookings.BOOKING, NAMED
                        + "WHERE b.state IN ('BOOKED', 'ARRIVED') AND b.archived_at IS NULL AND b.date < ?::date ORDER BY b.date DESC, b.id", day)),
                new Watch("bookings.not_billed", "Finished but no invoice", Watch.Kind.UNPAID, "The booking is finished and has a price, but there is no invoice for it. Open it and start one.", BookingMoney.BILL, day -> Watch.rows(db, Bookings.BOOKING, NAMED
                        + "LEFT JOIN accounting.invoice i ON i.id = b.invoice_id AND i.archived_at IS NULL WHERE b.state = 'DONE' AND b.archived_at IS NULL AND b.price > 0 AND i.id IS NULL AND b.date <= ?::date ORDER BY b.date, b.id", day))),
                List.of(
                        new Figure("bookings.count", "Bookings", "Bookings on these days that were not cancelled.", BookingsTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/bookings.busy_hours?from={from}&to={to}",
                                between(db, "SELECT count(*) FROM bookings.booking WHERE archived_at IS NULL AND state <> 'CANCELLED' AND date BETWEEN ?::date AND ?::date")),
                        new Figure("bookings.income", "Income from bookings", "The price of finished bookings on these days, and the deposits that were kept. With tax.", BookingsTypes.REPORTS, Kind.MONEY, Better.MORE, false, "/reports/bookings.income?from={from}&to={to}",
                                between(db, BookingsReports.EARNED + "SELECT sum(worth) FROM earned")),
                        new Figure("bookings.no_show", "Did not come %", "Of the customers who should have come on these days, how many did not.", BookingsTypes.REPORTS, Kind.DECIMAL, Better.LESS, false, "/reports/bookings.no_shows?from={from}&to={to}",
                                between(db, "SELECT round(100.0 * count(*) FILTER (WHERE state = 'NO_SHOW') / nullif(count(*), 0), 1) FROM bookings.booking WHERE archived_at IS NULL AND state IN ('ARRIVED', 'DONE', 'NO_SHOW') AND date BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("bookings.online", "Booked online", "Bookings on these days that customers made themselves, without the cancelled ones.", BookingsTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, null,
                                between(db, "SELECT count(*) FROM bookings.booking WHERE archived_at IS NULL AND state <> 'CANCELLED' AND channel = 'ONLINE' AND date BETWEEN ?::date AND ?::date"))),
                List.of(
                        new Undo(Bookings.BOOKING, r -> switch (r.text("state")) {
                            case "BOOKED" -> Step.by("cancel", "The booking is cancelled and the customer gets an email. If it is late, the cancellation rule says how much of the deposit stays with us.", "The time is free again", "Money that was paid is given back with a refund");
                            case "CANCELLED" -> Step.never("Its time may belong to someone else now. Make a new booking instead.");
                            default -> r.get("invoiceId") != null ? Step.never("There is an invoice for it. Correct that with a credit note.") : Step.by("back", "The booking is open again, as if nobody had come yet.");
                        }),
                        new Undo(Bookings.SESSION, r -> r.is("state", "PLANNED") ? Step.by("cancel", "The class and every booking in it are cancelled, and all customers get an email.", "Nobody loses a deposit") : Step.never("The customers were told already. Plan a new class instead.")),
                        new Undo(Bookings.WAITING, r -> r.is("state", "WAITING") ? Step.by("close", "They are taken off the list.") : r.is("state", "CLOSED") ? Step.by("again", "They wait again, at their old place in the line.") : Step.never("There is a booking or an offer for it. Cancel the booking instead."))),
                new Dashboard("Bookings", List.of(number("bookings.count"), number("bookings.income"), number("bookings.no_show"), number("bookings.online"), trend("bookings.count", "BAR"), trend("bookings.income", "BAR"),
                        report("bookings.use", "BAR", Map.of()), report("bookings.busy_hours", "BAR", Map.of()))));
    }
}
