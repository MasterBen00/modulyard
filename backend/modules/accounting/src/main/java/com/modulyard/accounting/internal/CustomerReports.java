package com.modulyard.accounting.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Where customers are, and whether they come back. Both read best as a picture. */
@Configuration
class CustomerReports {

    private static final int MONTHS = 12;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    @Bean
    Report salesByCountry(DSLContext db) {
        return new Report("accounting.by_country", "Sales by country", "What was invoiced before tax, less credit notes, by the country in the customer's address.", AccountingTypes.REPORTS, List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
            var sheet = Report.sheet(text("Country"), text("Code"), number("Customers"), money("Sales"), number("Part of all, %"));
            var rows = db.fetch("""
                    SELECT upper(a.country_code), count(DISTINCT i.contact_id), sum(CASE WHEN i.kind = 'CREDIT' THEN -i.net ELSE i.net END) FROM accounting.invoice i
                      LEFT JOIN LATERAL (SELECT nullif(btrim(country_code), '') AS country_code FROM contacts.address WHERE parent_id = i.contact_id ORDER BY nullif(btrim(country_code), '') IS NULL, purpose = 'BILLING' DESC, position LIMIT 1) a ON true
                     WHERE i.state <> 'DRAFT' AND i.date BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 3 DESC, 1""", a.date("from"), a.date("to"));
            var total = rows.stream().map(r -> r.get(2, BigDecimal.class)).reduce(BigDecimal.ZERO, BigDecimal::add);
            for (var r : rows) {
                var code = r.get(0, String.class);
                sheet.row(0, null, code == null ? "No country in the address" : Locale.of("", code).getDisplayCountry(Locale.ENGLISH), code, r.get(1, BigDecimal.class), r.get(2), total.signum() <= 0 ? null : r.get(2, BigDecimal.class).movePointRight(2).divide(total, 1, RoundingMode.HALF_UP));
            }
            return sheet.total("Total", null, null, total, null).done();
        });
    }

    @Bean
    Report customersComingBack(DSLContext db, Company.Current companies) {
        return new Report("accounting.coming_back", "Do customers come back", "Customers grouped by the month of their first invoice, and how many of them bought again in each month after it.", AccountingTypes.REPORTS, List.of(Field.of("to", "Up to the month of", Kind.DATE)), a -> {
            LocalDate last = (a.date("to") == null ? companies.get().today() : a.date("to")).withDayOfMonth(1), first = last.minusMonths(MONTHS - 1);
            var columns = new ArrayList<>(List.of(text("First bought in"), number("New customers")));
            for (int i = 1; i < MONTHS; i++) columns.add(number(i == 1 ? "1 month later, %" : i + " months later, %"));
            var sheet = Report.sheet(columns.toArray(Report.Column[]::new));
            var again = new java.util.HashMap<LocalDate, long[]>();
            db.fetch("""
                    WITH bought AS (SELECT DISTINCT contact_id, date_trunc('month', date)::date AS month FROM accounting.invoice WHERE state <> 'DRAFT' AND kind = 'NORMAL' AND net > 0 AND date < ?::date + interval '1 month'),
                         began AS (SELECT contact_id, min(month) AS month FROM bought GROUP BY 1)
                    SELECT g.month, ((extract(year FROM b.month) - extract(year FROM g.month)) * 12 + extract(month FROM b.month) - extract(month FROM g.month))::integer, count(*)
                      FROM began g JOIN bought b ON b.contact_id = g.contact_id WHERE g.month >= ?::date GROUP BY 1, 2""", last, first).forEach(r -> again.computeIfAbsent(r.get(0, LocalDate.class), k -> new long[MONTHS])[r.get(1, Integer.class)] = r.get(2, Long.class));
            for (var month = first; !month.isAfter(last); month = month.plusMonths(1)) {
                var counts = again.get(month);
                if (counts == null) continue;
                var values = new ArrayList<Object>(List.of(MONTH.format(month), BigDecimal.valueOf(counts[0])));
                for (int i = 1; i < MONTHS; i++) values.add(month.plusMonths(i).isAfter(last) ? null : BigDecimal.valueOf(100 * counts[i]).divide(BigDecimal.valueOf(counts[0]), 0, RoundingMode.HALF_UP));
                sheet.row(0, null, values.toArray());
            }
            sheet.note("An empty field is a month that is still to come. The newest month may not be over yet.");
            return sheet.done();
        });
    }
}
