package com.modulyard.bookings.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.bookings.Bookings;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BookingsReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    /** Finished bookings count with their price, late cancellations and no-shows with the deposit that was kept. */
    static final String EARNED = "WITH earned AS (SELECT b.*, CASE b.state WHEN 'DONE' THEN b.price ELSE b.kept END AS worth FROM bookings.booking b WHERE b.archived_at IS NULL AND (b.state = 'DONE' OR (b.state IN ('CANCELLED', 'NO_SHOW') AND b.kept > 0)) AND b.date BETWEEN ?::date AND ?::date) ";

    private final DSLContext db;
    private final Places places;
    private final Company.Current companies;

    BookingsReports(DSLContext db, Places places, Company.Current companies) {
        this.db = db;
        this.places = places;
        this.companies = companies;
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal all) { return all.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(all, 1, RoundingMode.HALF_UP); }

    private static BigDecimal hours(long minutes) { return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP); }

    @Bean
    Report bookingsUse() {
        return new Report("bookings.use", "Use of people, rooms and equipment", "How much of the working hours was booked. Preparation and cleaning time is not counted.", BookingsTypes.REPORTS,
                List.of(FROM, TO, Field.choice("kind", "Only", "PERSON", "People", "ROOM", "Rooms", "THING", "Equipment")), a -> {
            LocalDate from = a.date("from"), to = a.date("to");
            if (ChronoUnit.DAYS.between(from, to) > 731) throw Problem.invalidField("to", "Choose at most two years.");
            var booked = new HashMap<UUID, long[]>();
            for (var r : db.fetch("""
                    SELECT x.resource_id, sum(x.minutes), count(*) FROM (
                        SELECT l.resource_id, b.minutes FROM bookings.booking b JOIN bookings.booking_resource l ON l.parent_id = b.id WHERE b.state IN ('BOOKED', 'ARRIVED', 'DONE') AND b.archived_at IS NULL AND b.date BETWEEN ?::date AND ?::date
                        UNION ALL SELECT l.resource_id, s.minutes FROM bookings.session s JOIN bookings.session_resource l ON l.parent_id = s.id WHERE s.state = 'PLANNED' AND s.archived_at IS NULL AND s.date BETWEEN ?::date AND ?::date) x
                     GROUP BY x.resource_id""", from, to, from, to)) booked.put(r.get(0, UUID.class), new long[] {r.get(1, Long.class), r.get(2, Long.class)});
            var ids = db.fetch("SELECT id FROM bookings.resource WHERE (?::text IS NULL OR kind = ?) AND (archived_at IS NULL OR id = ANY(?::uuid[])) ORDER BY kind, name, id", a.text("kind"), a.text("kind"), booked.keySet().toArray(UUID[]::new)).getValues(0, UUID.class);
            var plan = places.plan(ids, from, to, Places.Except.NOTHING, false);
            var sheet = sheet(text("Name"), number("Bookings"), number("Hours open"), number("Hours booked"), number("Booked %"));
            long allOpen = 0, allBooked = 0, count = 0;
            for (var id : ids) {
                long open = 0;
                for (var d = from; !d.isAfter(to); d = d.plusDays(1)) for (var o : plan.day(id, d).open()) open += ChronoUnit.MINUTES.between(o.from(), o.to());
                var b = booked.getOrDefault(id, new long[2]);
                sheet.row(0, "/r/" + Bookings.RESOURCE + "/" + id, plan.resources.get(id).name(), BigDecimal.valueOf(b[1]), hours(open), hours(b[0]), percent(BigDecimal.valueOf(b[0]), BigDecimal.valueOf(open)));
                allOpen += open;
                allBooked += b[0];
                count += b[1];
            }
            return sheet.total("Total", BigDecimal.valueOf(count), hours(allOpen), hours(allBooked), percent(BigDecimal.valueOf(allBooked), BigDecimal.valueOf(allOpen))).note("A booking with a person and a room counts for both.").done();
        });
    }

    @Bean
    Report bookingsIncome() {
        return new Report("bookings.income", "Income from bookings", "Finished bookings with their price, and deposits kept after a late cancellation or a no-show. With tax.", BookingsTypes.REPORTS,
                List.of(FROM, TO, Field.choice("by", "For each", "SERVICE", "Service", "CUSTOMER", "Customer", "DAY", "Day").startingWith("SERVICE")), a -> {
            var by = a.text("by") == null ? "SERVICE" : a.text("by");
            var sheet = sheet(text(switch (by) { case "CUSTOMER" -> "Customer"; case "DAY" -> "Day"; default -> "Service"; }), number("Bookings"), number("People"), money("Income"));
            long count = 0, people = 0;
            var all = BigDecimal.ZERO;
            for (var r : db.fetch(EARNED + switch (by) {
                case "CUSTOMER" -> "SELECT c.id::text, c.name, count(*), sum(e.people), sum(e.worth) FROM earned e JOIN contacts.contact c ON c.id = e.contact_id GROUP BY c.id ORDER BY 5 DESC, 2";
                case "DAY" -> "SELECT NULL::text, e.date::text, count(*), sum(e.people), sum(e.worth) FROM earned e GROUP BY e.date ORDER BY e.date";
                default -> "SELECT s.id::text, s.name, count(*), sum(e.people), sum(e.worth) FROM earned e JOIN bookings.service s ON s.id = e.service_id GROUP BY s.id ORDER BY 5 DESC, 2";
            }, a.date("from"), a.date("to"))) {
                var name = by.equals("DAY") ? companies.get().date(LocalDate.parse(r.get(1, String.class))) : r.get(1, String.class);
                sheet.row(0, r.get(0) == null ? null : "/r/" + (by.equals("CUSTOMER") ? Contacts.CONTACT : Bookings.SERVICE) + "/" + r.get(0), name, r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class));
                count += r.get(2, Long.class);
                people += r.get(3, Long.class);
                all = all.add(r.get(4, BigDecimal.class));
            }
            return sheet.total("Total", BigDecimal.valueOf(count), BigDecimal.valueOf(people), all).done();
        });
    }

    @Bean
    Report bookingsNoShows() {
        return new Report("bookings.no_shows", "No-shows and cancellations", "Customers who did not come, or cancelled. The percentage is of those who should have come.", BookingsTypes.REPORTS,
                List.of(FROM, TO, Field.choice("by", "For each", "SERVICE", "Service", "CUSTOMER", "Customer").startingWith("SERVICE")), a -> {
            boolean customer = "CUSTOMER".equals(a.text("by"));
            var sheet = sheet(text(customer ? "Customer" : "Service"), number("Came"), number("Did not come"), number("Did not come %"), number("Cancelled"), number("Cancelled late"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT x.id, x.name, count(*) FILTER (WHERE b.state IN ('ARRIVED', 'DONE')), count(*) FILTER (WHERE b.state = 'NO_SHOW'), count(*) FILTER (WHERE b.state = 'CANCELLED'), count(*) FILTER (WHERE b.state = 'CANCELLED' AND b.late)"
                    + " FROM bookings.booking b JOIN " + (customer ? "contacts.contact x ON x.id = b.contact_id" : "bookings.service x ON x.id = b.service_id")
                    + " WHERE b.archived_at IS NULL AND b.date BETWEEN ?::date AND ?::date AND b.state <> 'BOOKED' GROUP BY x.id ORDER BY 4 DESC, 5 DESC, 2", a.date("from"), a.date("to"))) {
                var n = new BigDecimal[4];
                for (int i = 0; i < 4; i++) sum[i] = sum[i].add(n[i] = r.get(i + 2, BigDecimal.class));
                sheet.row(0, "/r/" + (customer ? Contacts.CONTACT : Bookings.SERVICE) + "/" + r.get(0), r.get(1, String.class), n[0], n[1], percent(n[1], n[0].add(n[1])), n[2], n[3]);
            }
            return sheet.total("Total", sum[0], sum[1], percent(sum[1], sum[0].add(sum[1])), sum[2], sum[3]).done();
        });
    }

    @Bean
    Report bookingsBusyHours() {
        return new Report("bookings.busy_hours", "Busy hours", "How many bookings start in each hour of the week. Cancelled ones are left out.", BookingsTypes.REPORTS, List.of(FROM, TO, Field.link("service", "Service", Bookings.SERVICE)), a -> {
            var counts = new long[24][8];
            for (var r : db.fetch("SELECT left(time, 2)::int, extract(isodow FROM date)::int, count(*) FROM bookings.booking WHERE archived_at IS NULL AND state <> 'CANCELLED' AND date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR service_id = ?::uuid) GROUP BY 1, 2",
                    a.date("from"), a.date("to"), a.link("service"), a.link("service"))) {
                counts[r.get(0, Integer.class)][r.get(1, Integer.class) - 1] = r.get(2, Long.class);
                counts[r.get(0, Integer.class)][7] += r.get(2, Long.class);
            }
            var sheet = sheet(text("Hour"), number("All"), number("Mon"), number("Tue"), number("Wed"), number("Thu"), number("Fri"), number("Sat"), number("Sun"));
            var sum = new long[8];
            for (int h = 0; h < 24; h++) {
                if (counts[h][7] == 0) continue;
                sheet.row(0, null, row("%02d:00".formatted(h), counts[h]));
                for (int i = 0; i < 8; i++) sum[i] += counts[h][i];
            }
            return sheet.total(row("Total", sum)).done();
        });
    }

    private static Object[] row(String name, long[] n) {
        var row = new Object[9];
        row[0] = name;
        row[1] = BigDecimal.valueOf(n[7]);
        for (int i = 0; i < 7; i++) row[i + 2] = BigDecimal.valueOf(n[i]);
        return row;
    }
}
