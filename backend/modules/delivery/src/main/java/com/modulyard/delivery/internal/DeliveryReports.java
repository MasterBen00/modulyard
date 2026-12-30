package com.modulyard.delivery.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.delivery.Delivery;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class DeliveryReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    /** The meter of the vehicle is best, then the phone, then our own straight lines. */
    static final String KM = "coalesce(r.meter_km, r.phone_km, r.planned_km, 0)";

    private final DSLContext db;

    DeliveryReports(DSLContext db) { this.db = db; }

    private static BigDecimal part(BigDecimal part, BigDecimal all, int times, int decimals) { return all.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(times)).divide(all, decimals, RoundingMode.HALF_UP); }

    private static BigDecimal n(org.jooq.Record r, int i) { return r.get(i) == null ? BigDecimal.ZERO : r.get(i, BigDecimal.class); }

    @Bean
    Report deliveryOnTime() {
        return new Report("delivery.on_time", "Deliveries on time", "Finished jobs by the day they were promised for. On time means before the end of the promised time, or of the day when no time was promised.", DeliveryTypes.REPORTS,
                List.of(FROM, TO, Field.choice("by", "For each", "DRIVER", "Driver", "AREA", "Area", "DAY", "Day").startingWith("DRIVER")), a -> {
            var by = a.text("by") == null ? "DRIVER" : a.text("by");
            var sheet = sheet(by.equals("DAY") ? date("Day") : text(by.equals("AREA") ? "Area" : "Driver"), number("Finished"), number("On time"), number("On time %"), number("Late"), number("Minutes late, on average"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT x.id::text, x.name, x.day, count(*), count(*) FILTER (WHERE x.late = 0), count(*) FILTER (WHERE x.late > 0), sum(x.late) FROM (SELECT j.late_minutes AS late, " + switch (by) {
                case "AREA" -> "a.id, coalesce(a.name, 'No area') AS name, NULL::date AS day";
                case "DAY" -> "NULL::uuid AS id, NULL::text AS name, j.date AS day";
                default -> "d.id, d.name, NULL::date AS day";
            } + " FROM delivery.job j JOIN delivery.driver d ON d.id = j.driver_id LEFT JOIN delivery.area a ON a.id = j.area_id WHERE j.state = 'DONE' AND j.archived_at IS NULL AND j.date BETWEEN ?::date AND ?::date) x GROUP BY x.id, x.name, x.day ORDER BY x.day, x.name", a.date("from"), a.date("to"))) {
                sheet.row(0, r.get(0) == null ? null : "/r/" + (by.equals("AREA") ? Delivery.AREA : Delivery.DRIVER) + "/" + r.get(0), by.equals("DAY") ? r.get(2, LocalDate.class) : r.get(1, String.class), n(r, 3), n(r, 4), part(n(r, 4), n(r, 3), 100, 1), n(r, 5), part(n(r, 6), n(r, 5), 1, 0));
                for (int i = 0; i < 4; i++) sum[i] = sum[i].add(n(r, i + 3));
            }
            return sheet.total("Total", sum[0], sum[1], part(sum[1], sum[0], 100, 1), sum[2], part(sum[3], sum[2], 1, 0)).done();
        });
    }

    @Bean
    Report deliveryFailed() {
        return new Report("delivery.failed", "Tries that did not work", "Every try at a door that failed, by its reason. A job can fail more than once.", DeliveryTypes.REPORTS,
                List.of(FROM, TO, Field.choice("by", "For each", "REASON", "Reason", "DRIVER", "Driver", "AREA", "Area").startingWith("REASON")), a -> {
            var by = a.text("by") == null ? "REASON" : a.text("by");
            var sheet = sheet(text(switch (by) { case "DRIVER" -> "Driver"; case "AREA" -> "Area"; default -> "Reason"; }), number("Failed"), number("Jobs"), number("Delivered later"));
            var all = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT x.id::text, coalesce(x.name, 'No area'), count(*), count(DISTINCT t.job_id), count(DISTINCT t.job_id) FILTER (WHERE j.state = 'DONE') FROM delivery.attempt t JOIN delivery.job j ON j.id = t.job_id JOIN delivery.route r ON r.id = t.route_id "
                    + switch (by) { case "DRIVER" -> "JOIN delivery.driver x ON x.id = t.driver_id"; case "AREA" -> "LEFT JOIN delivery.area x ON x.id = j.area_id"; default -> "JOIN delivery.reason x ON x.id = t.reason_id"; }
                    + " WHERE t.result = 'FAILED' AND r.date BETWEEN ?::date AND ?::date GROUP BY x.id ORDER BY 3 DESC, 2", a.date("from"), a.date("to"))) {
                sheet.row(0, r.get(0) == null ? null : "/r/" + (by.equals("DRIVER") ? Delivery.DRIVER : by.equals("AREA") ? Delivery.AREA : Delivery.REASON) + "/" + r.get(0), r.get(1, String.class), n(r, 2), n(r, 3), n(r, 4));
                all = all.add(n(r, 2));
            }
            return sheet.total("Total", all, null, null).done();
        });
    }

    private static final String ROUTES = " FROM delivery.route r JOIN delivery.driver d ON d.id = r.driver_id LEFT JOIN delivery.vehicle v ON v.id = r.vehicle_id LEFT JOIN LATERAL (SELECT count(*) FILTER (WHERE t.result = 'DONE') AS done, sum(j.charge) FILTER (WHERE t.result = 'DONE') AS charged"
            + " FROM delivery.attempt t JOIN delivery.job j ON j.id = t.job_id WHERE t.route_id = r.id) x ON true WHERE r.state = 'DONE' AND r.date BETWEEN ?::date AND ?::date ";

    @Bean
    Report deliveryCost() {
        return new Report("delivery.cost", "Cost of deliveries", "Kilometres times the cost per km of the vehicle, plus the other cost on each route. Next to it, the delivery charges of the finished jobs.", DeliveryTypes.REPORTS,
                List.of(FROM, TO, Field.choice("by", "For each", "ROUTE", "Route", "DRIVER", "Driver", "VEHICLE", "Vehicle").startingWith("ROUTE")), a -> {
            var by = a.text("by") == null ? "ROUTE" : a.text("by");
            var group = switch (by) { case "DRIVER" -> "d.id, d.name"; case "VEHICLE" -> "v.id, v.name"; default -> "r.id, r.number"; };
            var sheet = sheet(text(switch (by) { case "DRIVER" -> "Driver"; case "VEHICLE" -> "Vehicle"; default -> "Route"; }), number("Finished jobs"), number("Km"), money("Driving"), money("Other"), money("Cost"), money("Cost of one job"), money("Charges"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT " + group + ", sum(x.done), sum(" + KM + "), sum(" + KM + " * coalesce(v.cost_per_km, 0)), sum(coalesce(r.other_cost, 0)), sum(x.charged)" + ROUTES + "GROUP BY " + group + " ORDER BY 2 NULLS LAST", a.date("from"), a.date("to"))) {
                var cost = n(r, 4).add(n(r, 5));
                sheet.row(0, r.get(0) == null ? null : "/r/" + (by.equals("DRIVER") ? Delivery.DRIVER : by.equals("VEHICLE") ? Delivery.VEHICLE : Delivery.ROUTE) + "/" + r.get(0), r.get(1) == null ? "No vehicle" : r.get(1, String.class), n(r, 2), n(r, 3), n(r, 4), n(r, 5), cost, part(cost, n(r, 2), 1, 2), n(r, 6));
                for (int i = 0; i < 5; i++) sum[i] = sum[i].add(n(r, i + 2));
            }
            var cost = sum[2].add(sum[3]);
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3], cost, part(cost, sum[0], 1, 2), sum[4]).note("Kilometres come from the vehicle's meter, else from the driver's phone, else from straight lines between the stops. Wages are not in this report.").done();
        });
    }

    @Bean
    Report deliveryDistance() {
        return new Report("delivery.distance", "Distance of routes", "Planned kilometres next to those of the phone and the vehicle's meter.", DeliveryTypes.REPORTS, List.of(FROM, TO, Field.link("driver", "Driver", Delivery.DRIVER)), a -> {
            var sheet = sheet(text("Route"), date("Day"), text("Driver"), number("Finished jobs"), number("Planned km"), number("Phone km"), number("Meter km"), number("Used km"));
            BigDecimal jobs = BigDecimal.ZERO, planned = BigDecimal.ZERO, used = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT r.id, r.number, r.date, d.name, x.done, r.planned_km, r.phone_km, r.meter_km, " + KM + ROUTES + "AND (?::uuid IS NULL OR r.driver_id = ?::uuid) ORDER BY r.date, r.number", a.date("from"), a.date("to"), a.link("driver"), a.link("driver"))) {
                sheet.row(0, "/r/" + Delivery.ROUTE + "/" + r.get(0), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), n(r, 4), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), n(r, 8));
                jobs = jobs.add(n(r, 4));
                planned = planned.add(n(r, 5));
                used = used.add(n(r, 8));
            }
            return sheet.total("Total", null, null, jobs, planned, null, null, used).note("Planned kilometres use the configured road service when available and straight-line estimates otherwise.").done();
        });
    }

    @Bean
    Report deliveryCash() {
        return new Report("delivery.cash", "Cash of drivers", "What each driver had before, collected and handed over in these days, and still has. The numbers always add up.", DeliveryTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Driver"), money("Had before"), money("Collected"), money("Handed over"), money("Still has"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("""
                    SELECT d.id, d.name, sum(x.amount * x.way) FILTER (WHERE x.day < ?::date), sum(x.amount) FILTER (WHERE x.way = 1 AND x.day >= ?::date), sum(x.amount) FILTER (WHERE x.way = -1 AND x.day >= ?::date), sum(x.amount * x.way)
                      FROM (SELECT e.driver_id, e.amount, CASE e.kind WHEN 'COLLECTED' THEN 1 ELSE -1 END AS way, (e.at AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date AS day FROM delivery.cash_entry e) x
                      JOIN delivery.driver d ON d.id = x.driver_id WHERE x.day <= ?::date GROUP BY d.id ORDER BY d.name, d.id""", a.date("from"), a.date("from"), a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/" + Delivery.DRIVER + "/" + r.get(0), r.get(1, String.class), n(r, 2), n(r, 3), n(r, 4), n(r, 5));
                for (int i = 0; i < 4; i++) sum[i] = sum[i].add(n(r, i + 2));
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3]).done();
        });
    }
}
