package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class FieldReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    /** The day in the company's own time zone. */
    static String day(String moment) { return "(" + moment + " AT TIME ZONE (SELECT z.time_zone FROM platform.company z WHERE z.id = platform.current_company()))::date"; }
    private static final String DONE = "v.archived_at IS NULL AND v.state = 'DONE' AND " + day("v.done_at") + " BETWEEN ?::date AND ?::date";
    /** What the parts cost us, at the cost in the catalogue. */
    private static final String PARTS_COST = "(SELECT coalesce(sum(l.quantity * coalesce(i.cost, 0)), 0) FROM fieldservice.visit_line l JOIN catalogue.item i ON i.id = l.item_id WHERE l.parent_id = v.id AND l.kind = 'PART')";
    private static final Map<String, String> STATES = Map.of("ACTIVE", "Runs", "PAUSED", "Paused", "ENDED", "Ended");

    private final DSLContext db;

    FieldReports(DSLContext db) { this.db = db; }

    private static BigDecimal n(Object value) { return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString()); }
    private static BigDecimal by(Object part, Object all, int digits) { return n(all).signum() == 0 || part == null ? null : n(part).divide(n(all), digits, RoundingMode.HALF_UP); }
    private static BigDecimal percent(Object part, Object all) { return by(n(part).movePointRight(2), all, 1); }
    private static BigDecimal hours(Object minutes) { return by(minutes, 60, 1); }

    @Bean
    Report fieldServiceKindsReport() {
        return new Report("fieldservice.kinds", "Visits by kind", "What was done, how long it took, and what is left after the parts. The cost of parts is the one in the catalogue.", FieldTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Kind"), number("Visits"), number("Finished at once, %"), number("Hours"), number("Minutes, middle"), number("Planned minutes"), money("Customers pay"), money("Paid by plan or warranty"), money("Parts cost"), money("Left"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT k.id, k.name, count(*), count(*) FILTER (WHERE v.outcome = 'FIXED' AND v.again_id IS NULL), coalesce(sum(v.worked), 0), percentile_cont(0.5) WITHIN GROUP (ORDER BY v.worked), k.minutes, sum(v.total), sum(v.worth - v.total), sum(" + PARTS_COST + ") FROM fieldservice.visit v JOIN fieldservice.kind k ON k.id = v.kind_id WHERE " + DONE + " GROUP BY k.id, k.name, k.minutes ORDER BY 3 DESC, 2", a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/" + KIND + "/" + r.get(0), r.get(1), r.get(2), percent(r.get(3), r.get(2)), hours(r.get(4)), r.get(5) == null ? null : n(r.get(5)).setScale(0, RoundingMode.HALF_UP), r.get(6), r.get(7), r.get(8), r.get(9), n(r.get(7)).subtract(n(r.get(9))));
                int[] from = {2, 3, 4, 7, 8, 9};
                for (int i = 0; i < 6; i++) sum[i] = sum[i].add(n(r.get(from[i])));
            }
            return sheet.total("Total", sum[0], percent(sum[1], sum[0]), hours(sum[2]), null, null, sum[3], sum[4], sum[5], sum[3].subtract(sum[5])).done();
        });
    }
    @Bean
    Report fieldServicePeopleReport() {
        return new Report("fieldservice.people", "Technicians", "Visits, hours, and how often one visit was enough. On time means that they began at most 15 minutes after the plan.", FieldTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Technician"), number("Visits"), number("Hours"), number("On time, %"), number("Finished at once, %"), number("Nobody there"), number("Stars"), money("Customers pay"));
            for (var r : db.fetch("SELECT w.id, w.name, count(*), coalesce(sum(v.worked), 0), count(*) FILTER (WHERE v.arrived_at <= v.starts_at + interval '15 minutes'), count(*) FILTER (WHERE v.arrived_at IS NOT NULL), count(*) FILTER (WHERE v.outcome = 'FIXED' AND v.again_id IS NULL), count(*) FILTER (WHERE v.outcome = 'NOBODY'), round(avg(v.stars), 1), sum(v.total) FROM fieldservice.visit v JOIN fieldservice.worker w ON w.id = v.worker_id WHERE " + DONE + " GROUP BY w.id, w.name ORDER BY 3 DESC, 2", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + WORKER + "/" + r.get(0), r.get(1), r.get(2), hours(r.get(3)), percent(r.get(4), r.get(5)), percent(r.get(6), r.get(2)), r.get(7), r.get(8), r.get(9));
            return sheet.done();
        });
    }
    @Bean
    Report fieldServicePlansReport() {
        return new Report("fieldservice.plans", "Service plans and what they earn", "What each plan charged in this time, and what its visits would have cost without it.", FieldTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Plan"), text("Customer"), text("Place"), text("State"), date("Next visit"), number("Visits done"), number("Hours"), money("Charged"), money("Worth of the visits"), money("Difference"));
            for (var r : db.fetch("SELECT p.id, p.number, c.name, s.name, p.state, p.next_on, (SELECT count(*) FROM fieldservice.visit v WHERE v.plan_id = p.id AND " + DONE + "), (SELECT sum(v.worked) FROM fieldservice.visit v WHERE v.plan_id = p.id AND " + DONE + "),"
                    + " (SELECT coalesce(sum(k.amount), 0) FROM accounting.running_charge k JOIN accounting.running_bill b ON b.id = k.bill_id WHERE b.record_type = 'fieldservice.plan' AND b.record_id = p.id AND k.on_date BETWEEN ?::date AND ?::date), (SELECT coalesce(sum(v.worth - v.total), 0) FROM fieldservice.visit v WHERE v.plan_id = p.id AND " + DONE + ")"
                    + " FROM fieldservice.plan p JOIN contacts.contact c ON c.id = p.contact_id JOIN fieldservice.site s ON s.id = p.site_id WHERE p.archived_at IS NULL AND (p.state <> 'ENDED' OR p.ends_on >= ?::date) ORDER BY p.number", a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("from")))
                sheet.row(0, "/r/" + PLAN + "/" + r.get(0), r.get(1), r.get(2), r.get(3), STATES.get(r.get(4, String.class)), r.get(5), r.get(6), hours(r.get(7)), r.get(8), r.get(9), n(r.get(8)).subtract(n(r.get(9))));
            return sheet.done();
        });
    }
    @Bean
    Report fieldServiceEquipmentReport() {
        return new Report("fieldservice.equipment", "Equipment with many faults", "What we had to visit most in this time, without the regular visits of a plan.", FieldTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Equipment"), text("Place"), text("Customer"), text("Brand and model"), date("Installed on"), number("Visits"), date("Last visit"), money("Worth"));
            for (var r : db.fetch("SELECT e.id, e.name, s.name, c.name, concat_ws(' ', e.brand, e.model), e.installed_on, count(*), e.serviced_on, sum(v.worth) FROM fieldservice.visit v JOIN fieldservice.equipment e ON e.id = v.equipment_id JOIN fieldservice.site s ON s.id = e.site_id JOIN contacts.contact c ON c.id = s.contact_id WHERE v.pays <> 'PLAN' AND " + DONE + " GROUP BY e.id, e.name, s.name, c.name, e.brand, e.model, e.installed_on, e.serviced_on ORDER BY 7 DESC, 9 DESC LIMIT 200", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + EQUIPMENT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
            return sheet.done();
        });
    }
    @Bean
    Report fieldServicePartsReport() {
        return new Report("fieldservice.parts", "Parts used on visits", "Which parts went into finished visits.", FieldTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Part"), number("Quantity"), number("Visits"), money("Customers pay"), money("Cost"));
            for (var r : db.fetch("SELECT i.id, i.name, sum(l.quantity), count(DISTINCT v.id), coalesce(sum(round(l.quantity * l.price, 2)) FILTER (WHERE NOT l.free), 0), sum(l.quantity * coalesce(i.cost, 0)) FROM fieldservice.visit v JOIN fieldservice.visit_line l ON l.parent_id = v.id JOIN catalogue.item i ON i.id = l.item_id WHERE l.kind = 'PART' AND " + DONE + " GROUP BY i.id, i.name ORDER BY 3 DESC, 2", a.date("from"), a.date("to")))
                sheet.row(0, "/r/catalogue.item/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            return sheet.done();
        });
    }
}
