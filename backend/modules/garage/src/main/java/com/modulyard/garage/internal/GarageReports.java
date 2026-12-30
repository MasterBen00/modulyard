package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GarageReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);

    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Planner planner;

    GarageReports(DSLContext db, Company.Current companies, Settings settings, Planner planner) {
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.planner = planner;
    }

    private static BigDecimal hours(long minutes) { return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP); }
    private static Object percent(long part, long whole) { return whole == 0 ? null : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(whole), 0, RoundingMode.HALF_UP); }

    @Bean
    Report garageBaysReport() {
        return new Report("garage.bays", "Use of the lifts", "How long cars stood on each lift in these days, and how much of the open time that was.", GarageTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Lift or place"), number("Cars"), number("Hours"), number("Open hours"), number("Used, %"));
            LocalDate from = a.date("from"), to = a.date("to");
            var s = settings.get();
            long open = from.datesUntil(to.plusDays(1)).filter(d -> Planner.open(s, d)).count() * Duration.between(s.opens(), s.closes()).toMinutes();
            var start = planner.at(from, LocalTime.MIN);
            var end = planner.at(to.plusDays(1), LocalTime.MIN);
            for (var r : db.fetch("SELECT b.id, b.name, count(DISTINCT x.job_id)::int, coalesce(sum(extract(epoch FROM least(x.ends_at, ?::timestamptz) - greatest(x.starts_at, ?::timestamptz)) / 60), 0)::bigint FROM garage.bay b LEFT JOIN garage.slot x ON x.bay_id = b.id AND x.starts_at < ?::timestamptz AND x.ends_at > ?::timestamptz WHERE b.archived_at IS NULL GROUP BY b.id, b.name, b.place ORDER BY b.place, b.name", end, start, end, start))
                sheet.row(0, "/r/" + BAY + "/" + r.get(0), r.get(1), r.get(2), hours(r.get(3, Long.class)), hours(open), percent(r.get(3, Long.class), open));
            return sheet.done();
        });
    }
    @Bean
    Report garageChecksReport() {
        return new Report("garage.checks", "What the checks brought", "The checks of these days for each person: what they found, what it was worth, and what the owners said yes to.", GarageTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Checked by"), number("Checks"), number("Now"), number("Soon"), money("Offered"), money("Sold"), number("Sold, %"));
            for (var r : db.fetch("SELECT coalesce(u.name, 'Nobody'), count(*)::int, sum(c.red)::int, sum(c.amber)::int, sum(c.offered), sum(c.sold) FROM garage.check_up c LEFT JOIN platform.app_user u ON u.id = c.person_id WHERE " + SENT + " GROUP BY u.id, u.name ORDER BY 6 DESC, 1", a.date("from"), a.date("to"))) {
                var offered = r.get(4, BigDecimal.class);
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), offered, r.get(5), offered.signum() == 0 ? null : r.get(5, BigDecimal.class).multiply(BigDecimal.valueOf(100)).divide(offered, 0, RoundingMode.HALF_UP));
            }
            return sheet.done();
        });
    }
    static final String SENT = "c.archived_at IS NULL AND c.state <> 'OPEN' AND c.sent_at::date BETWEEN ?::date AND ?::date";
    @Bean
    Report garageHoursReport() {
        return new Report("garage.hours", "Hours sold and hours worked", "For repairs of cars that were ready in these days: the time in the price list against the time on the clock. Above 100 % somebody was faster than planned.", GarageTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Who"), number("Repairs"), number("Hours sold"), number("Hours on the clock"), number("Sold for each worked, %"));
            for (var r : db.fetch("SELECT coalesce(u.name, 'Nobody'), count(*)::int, coalesce(sum(" + GarageController.PLANNED + "), 0)::bigint, coalesce(sum((SELECT sum(w.minutes) FROM repairs.work w WHERE w.job_id = j.id AND w.archived_at IS NULL)), 0)::bigint FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN repairs.kind k ON k.id = d.kind_id AND k.plate LEFT JOIN platform.app_user u ON u.id = j.technician_id"
                    + " WHERE j.archived_at IS NULL AND j.state IN ('READY', 'RETURNED') AND j.outcome = 'FIXED' AND j.ready_at::date BETWEEN ?::date AND ?::date GROUP BY u.id, u.name ORDER BY 3 DESC, 1", a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0), r.get(1), hours(r.get(2, Long.class)), hours(r.get(3, Long.class)), percent(r.get(2, Long.class), r.get(3, Long.class)));
            return sheet.done();
        });
    }
    @Bean
    Report garageTyresReport() {
        return new Report("garage.stored", "Tyres on the shelves", "Every set that is here, by its place, with the lowest depth.", GarageTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Place"), text("Number"), text("Car"), text("Customer"), text("For"), number("Pieces"), number("Lowest, mm"), date("Here since"), money("Price"));
            for (var r : db.fetch("SELECT t.id, coalesce(t.place, 'No place'), t.number, d.name, c.name, t.season, t.pieces, " + Tyres.LEAST + ", t.stored_on, t.price FROM garage.tyres t JOIN repairs.device d ON d.id = t.device_id JOIN contacts.contact c ON c.id = d.contact_id WHERE t.state = 'STORED' AND t.archived_at IS NULL ORDER BY t.place NULLS FIRST, t.number"))
                sheet.row(0, "/r/" + TYRES + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), Tyres.SEASONS.get(r.get(5, String.class)), r.get(6), r.get(7), r.get(8), r.get(9));
            return sheet.done();
        });
    }
    @Bean
    Report garageDrivesReport() {
        return new Report("garage.drives", "Who drove our cars", "Every courtesy car that was out in these days, with driver and time. Useful when a fine arrives.", DRIVE + ".view", List.of(FROM, TO), a -> {
            var sheet = sheet(text("Car"), text("Agreement"), text("Customer"), text("Driver"), text("Out"), text("Back"), number("Distance"), money("Total"));
            var c = companies.get();
            for (var r : db.fetch("SELECT d.id, k.name || ', ' || k.plate, d.number, o.name, d.driver, d.out_at, d.back_at, d.meter_in - d.meter_out, d.total FROM garage.drive d JOIN garage.courtesy k ON k.id = d.courtesy_id JOIN contacts.contact o ON o.id = d.contact_id WHERE d.archived_at IS NULL AND d.out_at IS NOT NULL AND d.out_at < ?::timestamptz AND coalesce(d.back_at, now()) >= ?::timestamptz ORDER BY 2, d.out_at", planner.at(a.date("to").plusDays(1), LocalTime.MIN), planner.at(a.date("from"), LocalTime.MIN)))
                sheet.row(0, "/r/" + DRIVE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), c.moment(r.get(5, java.time.OffsetDateTime.class)), r.get(6) == null ? "Still out" : c.moment(r.get(6, java.time.OffsetDateTime.class)), r.get(7), r.get(8));
            return sheet.done();
        });
    }
    @Bean
    Report garageDuesReport() {
        return new Report("garage.dues", "What is due", "Inspections and other days of the cars of your customers in these days, and work that was put off.", GarageTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("On"), text("What"), text("Car"), text("Customer"), text("Phone"), text("Told"));
            for (var r : db.fetch("""
                    SELECT * FROM (SELECT l.on_date AS on_day, l.text, d.name, c.name AS who, c.phone, l.told_for = l.on_date AS told, 'garage.vehicle/' || v.id FROM garage.vehicle_date l JOIN garage.vehicle v ON v.id = l.parent_id AND v.archived_at IS NULL JOIN repairs.device d ON d.id = v.device_id AND d.archived_at IS NULL JOIN contacts.contact c ON c.id = d.contact_id
                    UNION ALL SELECT t.remind_on, 'Put off: ' || t.name, d.name, c.name, c.phone, t.reminded_on IS NOT NULL, 'garage.later/' || t.id FROM garage.later t JOIN repairs.device d ON d.id = t.device_id AND d.archived_at IS NULL JOIN contacts.contact c ON c.id = d.contact_id WHERE t.state = 'OPEN' AND t.archived_at IS NULL) x WHERE x.on_day BETWEEN ?::date AND ?::date ORDER BY 1, 4, 2""", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + r.get(6), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), Boolean.TRUE.equals(r.get(5)) ? "Yes" : "");
            return sheet.done();
        });
    }
}
