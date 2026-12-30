package com.modulyard.repairs.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.repairs.Repairs.*;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RepairReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    /** The day in the shop's own time zone. */
    static final String ZONE = "(SELECT z.time_zone FROM platform.company z WHERE z.id = platform.current_company())";
    static String day(String moment) { return "(" + moment + " AT TIME ZONE " + ZONE + ")::date"; }
    private static final String DONE = "j.archived_at IS NULL AND j.state IN ('READY', 'RETURNED') AND " + day("j.ready_at") + " BETWEEN ?::date AND ?::date";
    /** What the parts of a repair cost us, at the cost in the catalogue. */
    private static final String PARTS_COST = "(SELECT coalesce(sum(l.quantity * coalesce(i.cost, 0)), 0) FROM repairs.job_line l JOIN catalogue.item i ON i.id = l.item_id WHERE l.parent_id = j.id AND l.kind = 'PART' AND " + Parts.COUNTS + ")";
    private static final String MINUTES = "(SELECT coalesce(sum(w.minutes), 0) FROM repairs.work w WHERE w.job_id = j.id AND w.archived_at IS NULL)";
    private static final String DAYS = "extract(epoch FROM j.ready_at - j.received_at) / 86400";
    private static final Map<String, String> STATES = Map.of("READY", "Ready", "QUOTED", "Waits for an answer");

    private final DSLContext db;

    RepairReports(DSLContext db) { this.db = db; }

    private static BigDecimal n(Object value) { return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString()); }
    private static BigDecimal by(Object part, Object all, int digits) { return n(all).signum() == 0 || part == null ? null : n(part).divide(n(all), digits, RoundingMode.HALF_UP); }
    private static BigDecimal percent(Object part, Object all) { return by(n(part).movePointRight(2), all, 1); }
    private static BigDecimal hours(Object minutes) { return by(minutes, 60, 1); }
    private static BigDecimal one(Object value) { return value == null ? null : n(value).setScale(1, RoundingMode.HALF_UP); }

    @Bean
    Report shopRepairKinds() {
        return new Report("repairs.kinds", "Repairs by kind", "What was finished, how long it took from the day it came in, and what is left after the parts. The cost of parts is the one in the catalogue.", RepairTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Kind"), number("Finished"), number("Repaired"), number("Repaired, %"), number("Days, middle"), number("Hours"), money("Customers pay"), money("Paid by warranty"), money("Parts cost"), money("Left"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT k.id, k.name, count(*), count(*) FILTER (WHERE j.outcome = 'FIXED'), percentile_cont(0.5) WITHIN GROUP (ORDER BY " + DAYS + "), sum(" + MINUTES + "), sum(j.total), sum(j.worth - j.total), sum(" + PARTS_COST + ") FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN repairs.kind k ON k.id = d.kind_id WHERE " + DONE + " GROUP BY k.id, k.name ORDER BY 3 DESC, 2", a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/" + KIND + "/" + r.get(0), r.get(1), r.get(2), r.get(3), percent(r.get(3), r.get(2)), one(r.get(4)), hours(r.get(5)), r.get(6), r.get(7), r.get(8), n(r.get(6)).subtract(n(r.get(8))));
                for (int i = 0; i < 6; i++) sum[i] = sum[i].add(n(r.get(new int[] {2, 3, 5, 6, 7, 8}[i])));
            }
            return sheet.total("Total", sum[0], sum[1], percent(sum[1], sum[0]), null, hours(sum[2]), sum[3], sum[4], sum[5], sum[3].subtract(sum[5])).done();
        });
    }

    @Bean
    Report shopRepairFaults() {
        return new Report("repairs.faults", "Most common repairs", "How often each line of the price list was done, what it brought in, and how the clock compares with the planned time.", RepairTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Repair"), text("Kind"), number("Times"), money("Customers pay"), number("Planned minutes"), number("Minutes on average"), number("Came back"));
            for (var r : db.fetch("SELECT f.id, f.name, k.name, count(DISTINCT j.id), coalesce(sum(round(l.quantity * l.price, 2)) FILTER (WHERE NOT l.free), 0), f.minutes, avg(" + MINUTES + ") FILTER (WHERE l.kind = 'WORK' AND " + MINUTES + " > 0 AND (SELECT count(DISTINCT x.fault_id) FROM repairs.job_line x WHERE x.parent_id = j.id) = 1), count(DISTINCT j.id) FILTER (WHERE EXISTS (SELECT 1 FROM repairs.job b WHERE b.again_id = j.id AND b.warranty = 'OURS' AND b.archived_at IS NULL))"
                    + " FROM repairs.job j JOIN repairs.job_line l ON l.parent_id = j.id JOIN repairs.fault f ON f.id = l.fault_id JOIN repairs.kind k ON k.id = f.kind_id WHERE " + Parts.COUNTS + " AND " + DONE + " GROUP BY f.id, f.name, k.name, f.minutes ORDER BY 4 DESC, 2", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + FAULT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6) == null ? null : n(r.get(6)).setScale(0, RoundingMode.HALF_UP), r.get(7));
            return sheet.done();
        });
    }

    @Bean
    Report shopRepairPeople() {
        return new Report("repairs.people", "Repairs by person", "Finished repairs count for whoever repaired them. Hours come from the clock. On time means ready before the promised hour.", RepairTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Who"), number("Finished"), number("Repaired, %"), number("On time, %"), number("Came back"), number("Hours"), money("Customers pay"), money("For each hour"), number("Stars"));
            for (var r : db.fetch("SELECT coalesce(u.name, 'Nobody'), count(j.id), count(j.id) FILTER (WHERE j.outcome = 'FIXED'), count(j.id) FILTER (WHERE j.promised_at IS NOT NULL), count(j.id) FILTER (WHERE j.ready_at <= j.promised_at), count(j.id) FILTER (WHERE EXISTS (SELECT 1 FROM repairs.job b WHERE b.again_id = j.id AND b.warranty = 'OURS' AND b.archived_at IS NULL)), coalesce(sum(j.total), 0), avg(j.stars),"
                    + " (SELECT coalesce(sum(w.minutes), 0) FROM repairs.work w WHERE w.person_id = j.technician_id AND w.archived_at IS NULL AND " + day("w.started_at") + " BETWEEN ?::date AND ?::date) FROM repairs.job j LEFT JOIN platform.app_user u ON u.id = j.technician_id WHERE " + DONE + " GROUP BY j.technician_id, u.name ORDER BY 2 DESC, 1", a.date("from"), a.date("to"), a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0), r.get(1), percent(r.get(2), r.get(1)), percent(r.get(4), r.get(3)), r.get(5), hours(r.get(8)), r.get(6), by(n(r.get(6)).multiply(BigDecimal.valueOf(60)), r.get(8), 2), one(r.get(7)));
            return sheet.done();
        });
    }

    @Bean
    Report shopRepairPrices() {
        return new Report("repairs.answers", "Answers to prices", "What customers said to the prices sent in this time.", RepairTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Kind"), number("Prices sent"), number("Yes"), number("No"), number("No answer yet"), number("Yes, %"), money("Agreed"), number("Hours to an answer, middle"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT k.id, k.name, count(*), count(*) FILTER (WHERE j.answered_at IS NOT NULL AND j.outcome IS DISTINCT FROM 'DECLINED'), count(*) FILTER (WHERE j.outcome = 'DECLINED'), count(*) FILTER (WHERE j.answered_at IS NULL), coalesce(sum(j.agreed) FILTER (WHERE j.outcome IS DISTINCT FROM 'DECLINED'), 0), percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM j.answered_at - j.quoted_at) / 3600)"
                    + " FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN repairs.kind k ON k.id = d.kind_id WHERE j.archived_at IS NULL AND " + day("j.quoted_at") + " BETWEEN ?::date AND ?::date GROUP BY k.id, k.name ORDER BY 3 DESC, 2", a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/" + KIND + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), percent(r.get(3), n(r.get(3)).add(n(r.get(4)))), r.get(6), one(r.get(7)));
                for (int i = 0; i < 5; i++) sum[i] = sum[i].add(n(r.get(i + 2)));
            }
            return sheet.total("Total", sum[0], sum[1], sum[2], sum[3], percent(sum[1], sum[1].add(sum[2])), sum[4], null).done();
        });
    }

    @Bean
    Report shopRepairParts() {
        return new Report("repairs.parts", "Parts used in repairs", "Parts on finished repairs. The cost is the one in the catalogue today.", RepairTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Part"), number("Used"), number("Under warranty"), money("Customers pay"), money("Cost"));
            for (var r : db.fetch("SELECT i.id, coalesce(i.name, l.text), sum(l.quantity), coalesce(sum(l.quantity) FILTER (WHERE l.free), 0), coalesce(sum(round(l.quantity * l.price, 2)) FILTER (WHERE NOT l.free), 0), sum(l.quantity * coalesce(i.cost, 0)) FROM repairs.job j JOIN repairs.job_line l ON l.parent_id = j.id LEFT JOIN catalogue.item i ON i.id = l.item_id WHERE l.kind = 'PART' AND " + Parts.COUNTS + " AND " + DONE + " GROUP BY i.id, coalesce(i.name, l.text) ORDER BY 3 DESC, 2", a.date("from"), a.date("to")))
                sheet.row(0, r.get(0) == null ? null : "/r/catalogue.item/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            return sheet.done();
        });
    }

    @Bean
    Report shopRepairBack() {
        return new Report("repairs.back", "Repairs that came back", "Repairs our own warranty paid for, with the first repair and who did it.", RepairTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Repair"), date("Came in"), text("What"), text("First repair"), text("Who did it"), number("Days after"), text("What is wrong"), money("Costs us"));
            for (var r : db.fetch("SELECT j.id, j.number, " + day("j.received_at") + ", d.name, o.number, u.name, " + day("j.received_at") + " - " + day("o.returned_at") + ", j.problem, " + PARTS_COST + " FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id LEFT JOIN repairs.job o ON o.id = j.again_id LEFT JOIN platform.app_user u ON u.id = o.technician_id WHERE j.archived_at IS NULL AND j.warranty = 'OURS' AND " + day("j.received_at") + " BETWEEN ?::date AND ?::date ORDER BY j.received_at", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + JOB + "/" + r.get(0), r.get(1), r.get(2, LocalDate.class), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
            return sheet.done();
        });
    }

    @Bean
    Report shopRepairShelf() {
        return new Report("repairs.shelf", "Waiting for the customer", "What is ready and not collected, and prices without an answer, the oldest first.", RepairTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Repair"), text("Customer"), text("Phone"), text("What"), text("Waits"), number("Days"), number("Reminders"), text("Shelf"), money("Price"));
            for (var r : db.fetch("SELECT j.id, j.number, c.name, c.phone, d.name, j.state, (extract(epoch FROM now() - coalesce(j.ready_at, j.quoted_at, j.moved_at)) / 86400)::int, j.reminders, j.shelf, j.total FROM repairs.job j JOIN repairs.device d ON d.id = j.device_id JOIN contacts.contact c ON c.id = j.contact_id WHERE j.archived_at IS NULL AND j.state IN ('READY', 'QUOTED') ORDER BY 7 DESC, 2"))
                sheet.row(0, "/r/" + JOB + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), STATES.get(r.get(5, String.class)), r.get(6), r.get(7), r.get(8), r.get(9));
            return sheet.done();
        });
    }

    @Bean
    Report shopRepairService() {
        return new Report("repairs.service", "Services to come", "Things of customers whose next service is in this time, or whose distance or hours are reached.", RepairTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("What"), text("Owner"), text("Phone"), date("Service on"), number("Service at"), number("Now"), text("Reminder"));
            for (var r : db.fetch("SELECT d.id, d.name, c.name, c.phone, d.service_on, d.service_meter, d.meter, d.service_for IS NOT DISTINCT FROM d.service_on AND d.service_on IS NOT NULL FROM repairs.device d JOIN contacts.contact c ON c.id = d.contact_id WHERE d.archived_at IS NULL AND (d.service_on BETWEEN ?::date AND ?::date OR d.meter >= d.service_meter) ORDER BY d.service_on NULLS LAST, d.name", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + DEVICE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7, Boolean.class) ? "Sent" : null);
            return sheet.done();
        });
    }
}
