package com.modulyard.website.internal;

import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.website.Website;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class WebsiteReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    /** Orders that count as sold. */
    static final String SOLD = "archived_at IS NULL AND state NOT IN ('EXPIRED', 'CANCELLED')";
    /** Baskets with something in them that nobody touched for an hour. */
    static final String LEFT = "c.state = 'OPEN' AND c.updated_at < now() - interval '1 hour' AND EXISTS (SELECT 1 FROM website.cart_line l WHERE l.cart_id = c.id)";

    private final DSLContext db;
    private final Company.Current companies;

    WebsiteReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private static BigDecimal percent(long part, long all) { return all == 0 ? null : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(all), 1, RoundingMode.HALF_UP); }

    @Bean
    Report websiteVisits() {
        return new Report("website.visits", "Visits of the website", "Which pages people look at. A visitor is counted once a day for each page, without cookies. Search engines are left out.", WebsiteTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Page"), number("Visits"), number("Visitors"));
            for (var r : db.fetch("SELECT path, sum(visits), sum(visitors) FROM website.visit WHERE path <> ? AND day BETWEEN ?::date AND ?::date GROUP BY path ORDER BY 2 DESC, 1 LIMIT 500", Visits.ALL, a.date("from"), a.date("to"))) sheet.row(0, null, r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class));
            // Somebody who looked at three pages is one visitor of the website, so the pages do not add up to this.
            var all = db.fetchSingle("SELECT coalesce(sum(visits), 0), coalesce(sum(visitors), 0) FROM website.visit WHERE path = ? AND day BETWEEN ?::date AND ?::date", Visits.ALL, a.date("from"), a.date("to"));
            return sheet.total("Whole website", all.get(0, BigDecimal.class), all.get(1, BigDecimal.class)).note("The last line counts somebody who looked at three pages in one day once.").done();
        });
    }

    @Bean
    Report websiteResult() {
        return new Report("website.result", "From visit to order", "How many visitors put something in a basket, and how many ordered.", WebsiteTypes.REPORTS, List.of(FROM, TO), a -> {
            LocalDate from = a.date("from"), to = a.date("to");
            if (ChronoUnit.DAYS.between(from, to) > 731) throw Problem.invalidField("to", "Choose at most two years.");
            var company = companies.get();
            var zone = company.timeZone().getId();
            var sheet = sheet(text("Day"), number("Visitors"), number("Baskets"), number("Orders"), number("Orders for 100 visitors"), money("Ordered"));
            long visitors = 0, baskets = 0, orders = 0;
            var worth = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT d::date, coalesce(v.n, 0)::bigint, coalesce(b.n, 0), coalesce(o.n, 0), coalesce(o.total, 0) FROM generate_series(?::date, ?::date, interval '1 day') d
                      LEFT JOIN (SELECT day, sum(visitors) AS n FROM website.visit WHERE path = ? GROUP BY day) v ON v.day = d::date
                      LEFT JOIN (SELECT (created_at AT TIME ZONE ?)::date AS day, count(*) AS n FROM website.cart GROUP BY 1) b ON b.day = d::date
                      LEFT JOIN (SELECT date, count(*) AS n, sum(total) AS total FROM website.store_order WHERE\s""" + SOLD + " GROUP BY 1) o ON o.date = d::date WHERE coalesce(v.n, 0) + coalesce(b.n, 0) + coalesce(o.n, 0) > 0 ORDER BY 1", from, to, Visits.ALL, zone)) {
                long v = r.get(1, Long.class), b = r.get(2, Long.class), o = r.get(3, Long.class);
                sheet.row(0, null, company.date(r.get(0, LocalDate.class)), BigDecimal.valueOf(v), BigDecimal.valueOf(b), BigDecimal.valueOf(o), percent(o, v), r.get(4, BigDecimal.class));
                visitors += v;
                baskets += b;
                orders += o;
                worth = worth.add(r.get(4, BigDecimal.class));
            }
            return sheet.total("Total", BigDecimal.valueOf(visitors), BigDecimal.valueOf(baskets), BigDecimal.valueOf(orders), percent(orders, visitors), worth).note("Baskets are kept for 90 days, so older days show none.").done();
        });
    }

    @Bean
    Report websiteLeft() {
        return new Report("website.left", "Baskets people left", "Something was put in a basket, but not ordered. The name is known only if they started the checkout.", WebsiteTypes.REPORTS, List.of(FROM, TO), a -> {
            var company = companies.get();
            var sheet = sheet(text("Left on"), text("Name"), text("Email"), text("What was in it"), money("Worth"));
            var all = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT c.updated_at, coalesce(c.name, ''), coalesce(c.email, ''), (SELECT string_agg(i.name, ', ' ORDER BY l.id) FROM website.cart_line l JOIN catalogue.item i ON i.id = l.item_id WHERE l.cart_id = c.id), c.worth
                      FROM website.cart c WHERE\s""" + LEFT + " AND (c.updated_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date ORDER BY c.updated_at DESC LIMIT 1000", company.timeZone().getId(), a.date("from"), a.date("to"))) {
                sheet.row(0, null, company.moment(r.get(0, OffsetDateTime.class)), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class));
                all = all.add(r.get(4, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, all).note("They did not ask for news from you. Write to them only if the law where they live allows it.").done();
        });
    }

    @Bean
    Report websiteBest() {
        return new Report("website.best", "Best sellers in the store", "What was ordered online, without cancelled orders. Amounts are without tax.", WebsiteTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Product"), number("Orders"), number("Number"), money("Amount"));
            var all = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT p.id, coalesce(p.name, i.name), count(DISTINCT o.id), sum(l.quantity), sum(l.amount - CASE WHEN s.tax_included THEN l.tax ELSE 0 END) FROM website.store_order o JOIN sales.sales_order s ON s.id = o.order_id JOIN sales.sales_order_line l ON l.parent_id = s.id JOIN catalogue.item i ON i.id = l.item_id
                      LEFT JOIN website.product p ON p.item_id = coalesce(i.variant_of_id, i.id)
                     WHERE o.archived_at IS NULL AND o.state NOT IN ('EXPIRED', 'CANCELLED') AND o.date BETWEEN ?::date AND ?::date GROUP BY p.id, coalesce(p.name, i.name) ORDER BY 5 DESC, 2 LIMIT 500""", a.date("from"), a.date("to"))) {
                sheet.row(0, r.get(0) == null ? null : "/r/" + Website.PRODUCT + "/" + r.get(0), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class));
                all = all.add(r.get(4, BigDecimal.class));
            }
            return sheet.total("Total", null, null, all).done();
        });
    }
}
