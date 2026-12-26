package com.modulyard.delivery.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.delivery.Delivery;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What drivers earn who are paid by stop, distance, route or hour. It works out the amounts; paying them happens elsewhere. */
@Configuration
class DriverPay {

    static final String PAY = "delivery.pay";
    private static final List<String> RATES = List.of("perStop", "perFailed", "perKm", "perRoute", "perHour");

    private final DSLContext db;
    private final Company.Current companies;

    DriverPay(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Bean
    RecordType deliveryPayRate() {
        return RecordType.forSetUp(Delivery.PAY_RATE, "Pay of drivers", "Pay of drivers", "delivery.pay_rate", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("driverId", "Driver. Empty for everybody without their own", Delivery.DRIVER),
                Field.of("fromDate", "From", Kind.DATE).asRequired().startingWith("TODAY"), rate("perStop", "For each finished stop"), rate("perFailed", "For each stop where nobody could take it"), rate("perKm", "For each km"), rate("perRoute", "For each route"), rate("perHour", "For each hour on the road"),
                Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> {
                    var some = false;
                    for (var key : RATES) {
                        d.setIfEmpty(key, BigDecimal.ZERO);
                        if (d.number(key) == null) return;
                        if (d.number(key).signum() < 0) d.problem(key, "This cannot be below zero.");
                        some |= d.number(key).signum() > 0;
                    }
                    if (!some) d.problem("perStop", "Enter at least one amount.");
                    if (d.date("fromDate") != null && db.fetchOne("SELECT 1 FROM delivery.pay_rate WHERE archived_at IS NULL AND from_date = ?::date AND driver_id IS NOT DISTINCT FROM ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.date("fromDate"), d.link("driverId"), d.isNew() ? null : d.before().id()) != null)
                        d.problem("fromDate", "There is one from this day already.");
                });
    }

    private static Field rate(String key, String title) { return Field.of(key, title, Kind.MONEY).startingWith("0"); }

    @Bean
    Report deliveryPay() {
        return new Report("delivery.pay", "Pay of drivers", "Finished routes, times the rates that counted on the day of the route.", PAY, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
            var sheet = sheet(text("Driver"), number("Routes"), number("Without a rate"), number("Finished stops"), number("Failed stops"), number("Km"), number("Hours"), money("Earned"));
            var all = BigDecimal.ZERO;
            int decimals = Company.decimals(companies.get().currencyCode());
            // Each route is rounded by itself, so the parts of a month add up to the month.
            for (var r : db.fetch("""
                    SELECT d.id, d.name, count(*), count(*) FILTER (WHERE p.id IS NULL), sum(t.done), sum(t.failed), sum(x.km), round(sum(x.hours), 2),
                           sum(round(coalesce(t.done * p.per_stop + t.failed * p.per_failed + x.km * p.per_km + p.per_route + x.hours * p.per_hour, 0), ?::int))
                      FROM delivery.route r JOIN delivery.driver d ON d.id = r.driver_id
                      CROSS JOIN LATERAL (SELECT\s""" + DeliveryReports.KM + """
                     AS km, coalesce(extract(epoch FROM r.ended_at - r.started_at), 0) / 3600 AS hours) x
                      CROSS JOIN LATERAL (SELECT count(*) FILTER (WHERE s.state = 'DONE') AS done, count(*) FILTER (WHERE s.state = 'FAILED') AS failed FROM delivery.stop s WHERE s.route_id = r.id) t
                      LEFT JOIN LATERAL (SELECT * FROM delivery.pay_rate q WHERE q.archived_at IS NULL AND q.from_date <= r.date AND (q.driver_id = d.id OR q.driver_id IS NULL) ORDER BY q.driver_id IS NULL, q.from_date DESC LIMIT 1) p ON true
                     WHERE r.state = 'DONE' AND r.archived_at IS NULL AND r.date BETWEEN ?::date AND ?::date GROUP BY d.id, d.name ORDER BY d.name, d.id""", decimals, a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/" + Delivery.DRIVER + "/" + r.get(0), r.get(1), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class).setScale(1, RoundingMode.HALF_UP), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class));
                all = all.add(r.get(8, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, null, null, null, all).note("Before tax and other deductions. It is not paid or booked from here. For new amounts add a rate from a later day, so earlier routes keep theirs.").done();
        });
    }
}
