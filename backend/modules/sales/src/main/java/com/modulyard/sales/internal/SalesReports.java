package com.modulyard.sales.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.sales.Sales;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sales count on the day of the order, before tax, for what the customer keeps. */
@Configuration
class SalesReports {

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field CUSTOMER = Field.link("customer", "Customer", Contacts.CONTACT).choosingFrom("customer=true");
    /**
     * Each line of a confirmed order, less what came back. A closed order counts only what was delivered.
     * The cost is what the goods cost when they left; for the rest it is the item's own cost, which may be unknown.
     */
    static final String SOLD = """
            WITH sold AS (
                SELECT o.id, o.number, o.date, o.contact_id, o.owner_id, o.team_id, o.area_id, l.item_id, l.description, k.keeps, (l.amount - CASE WHEN o.tax_included THEN l.tax ELSE 0 END) * k.keeps / l.quantity AS net,
                       CASE WHEN m.moved > 0 THEN m.cost + greatest(k.keeps - m.kept, 0) * i.cost * p.size ELSE k.keeps * i.cost * p.size END AS cost, i.id IS NOT NULL AND i.cost IS NULL AND m.moved = 0 AS unknown
                  FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id LEFT JOIN catalogue.item i ON i.id = l.item_id
                  CROSS JOIN LATERAL (SELECT coalesce((SELECT q.quantity FROM catalogue.item_pack q WHERE q.parent_id = l.item_id AND q.unit_id = l.unit_id), 1) AS size) p
                  CROSS JOIN LATERAL (SELECT coalesce(sum(CASE WHEN x.way = 'MOVED' THEN x.quantity END), 0) / p.size AS moved, coalesce(sum(CASE x.way WHEN 'MOVED' THEN x.quantity WHEN 'BACK' THEN -x.quantity END), 0) / p.size AS kept,
                                             coalesce(sum(CASE x.way WHEN 'MOVED' THEN x.value WHEN 'BACK' THEN -x.value END), 0) AS cost FROM accounting.order_link x WHERE x.order_line_id = l.id AND x.state = 'DONE' AND x.way IN ('MOVED', 'BACK')) m
                  CROSS JOIN LATERAL (SELECT CASE WHEN o.state = 'DONE' AND coalesce(l.delivered, 0) > 0 THEN l.delivered - coalesce(l.returned, 0) ELSE l.quantity - coalesce(l.returned, 0) END AS keeps) k
                 WHERE o.state IN ('CONFIRMED', 'DONE') AND o.archived_at IS NULL AND o.date BETWEEN ?::date AND ?::date)
            """;

    private final DSLContext db;
    private final com.modulyard.platform.Company.Current companies;

    SalesReports(DSLContext db, com.modulyard.platform.Company.Current companies) {
        this.companies = companies;
        this.db = db;
    }

    private static String order(Object id) { return "/r/" + Sales.ORDER + "/" + id; }
    private static BigDecimal percent(BigDecimal part, BigDecimal whole) { return whole.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP); }

    /** The same month of last year, changed by how the last three months went against last year. */
    @Bean
    Report salesForecast() {
        return new Report("sales.forecast", "Sales forecast", "What the next months may bring, from what was sold before.", SalesTypes.REPORTS, List.of(Field.choice("months", "How far", "3", "3 months", "6", "6 months", "12", "12 months").startingWith("6")), a -> {
            var now = companies.get().today().withDayOfMonth(1);
            var sold = new java.util.HashMap<java.time.LocalDate, BigDecimal>();
            for (var r : db.fetch(SOLD + "SELECT date_trunc('month', s.date)::date, sum(s.net) FROM sold s GROUP BY 1", now.minusMonths(24), now.plusMonths(1).minusDays(1))) sold.put(r.get(0, java.time.LocalDate.class), r.get(1, BigDecimal.class));
            var sheet = sheet(text("Month"), money("A year before"), money("Expected"), money("Sold so far"));
            if (sold.keySet().stream().noneMatch(m -> m.isBefore(now))) return sheet.note("There is no full month of sales yet.").done();
            // A company that started last month has one month to go by, not three.
            var first = sold.keySet().stream().min(java.time.LocalDate::compareTo).orElseThrow();
            int back = (int) Math.min(3, java.time.temporal.ChronoUnit.MONTHS.between(first, now));
            BigDecimal lately = ZERO, before = ZERO;
            for (int i = 1; i <= back; i++) {
                lately = lately.add(sold.getOrDefault(now.minusMonths(i), ZERO));
                before = before.add(sold.getOrDefault(now.minusMonths(12 + i), ZERO));
            }
            boolean wholeYear = !first.isAfter(now.minusMonths(15)) && before.signum() > 0;
            var growth = wholeYear ? lately.divide(before, 4, RoundingMode.HALF_UP).max(new BigDecimal("0.5")).min(new BigDecimal("2")) : null;
            var average = lately.divide(BigDecimal.valueOf(back), 6, RoundingMode.HALF_UP);
            int decimals = com.modulyard.platform.Company.decimals(companies.get().currencyCode());
            var total = ZERO;
            for (int i = 0; i < (a.text("months") == null ? 6 : Integer.parseInt(a.text("months"))); i++) {
                var month = now.plusMonths(i);
                var earlier = sold.get(month.minusYears(1));
                var expected = (growth != null && earlier != null ? earlier.multiply(growth) : average).setScale(decimals, RoundingMode.HALF_UP);
                if (i == 0) expected = expected.max(sold.getOrDefault(month, ZERO));
                total = total.add(expected);
                sheet.row(0, null, month.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM")), earlier, expected, i == 0 ? sold.getOrDefault(month, ZERO) : null);
            }
            var quotes = db.fetchSingle("SELECT coalesce(sum(net) FILTER (WHERE state = 'READY'), 0), coalesce(sum(net) FILTER (WHERE state = 'ACCEPTED'), 0), coalesce(sum(net) FILTER (WHERE state IN ('ACCEPTED', 'DECLINED', 'EXPIRED')), 0) FROM sales.quote WHERE archived_at IS NULL AND date > ?::date - 365", now);
            var won = percent(quotes.get(1, BigDecimal.class), quotes.get(2, BigDecimal.class));
            return sheet.total("Total", null, total, null).note((growth == null ? "Without fifteen months of sales, each month is the average of the last " + (back == 1 ? "month" : back + " months") + "."
                    : "Each month is the same month a year before, times " + growth.setScale(2, RoundingMode.HALF_UP).toPlainString() + ". That is how the last three months went against a year before.")
                    + (quotes.get(0, BigDecimal.class).signum() == 0 ? "" : " Quotes worth " + companies.get().money(quotes.get(0, BigDecimal.class)) + " wait for an answer" + (won == null ? "." : "; of the value answered in the last year, " + won.stripTrailingZeros().toPlainString() + "% was accepted."))).done();
        });
    }

    private static final Field BY = Field.choice("by", "Add up by", "CUSTOMER", "Customer", "ITEM", "Item", "CATEGORY", "Category", "PERSON", "Person", "TEAM", "Team", "AREA", "Area", "MONTH", "Month").startingWith("CUSTOMER");

    private static String title(String by) {
        return switch (by) { case "ITEM" -> "Item"; case "CATEGORY" -> "Category"; case "PERSON" -> "Person"; case "TEAM" -> "Team"; case "AREA" -> "Area"; case "MONTH" -> "Month"; default -> "Customer"; };
    }

    private static String grouped(String by) {
        var name = switch (by) {
            case "ITEM" -> "coalesce(i.name, s.description)"; case "CATEGORY" -> "coalesce(g.name, 'No category')"; case "PERSON" -> "coalesce(u.name, 'Nobody')"; case "TEAM" -> "coalesce(t.name, 'No team')";
            case "AREA" -> "coalesce(a.name, 'No area')"; case "MONTH" -> "to_char(s.date, 'YYYY-MM')"; default -> "c.name"; };
        return SOLD + "SELECT " + name + ", count(DISTINCT s.id), sum(s.net), sum(coalesce(s.cost, 0)), bool_or(s.unknown) FROM sold s JOIN contacts.contact c ON c.id = s.contact_id LEFT JOIN catalogue.item i ON i.id = s.item_id LEFT JOIN catalogue.category g ON g.id = i.category_id"
                + " LEFT JOIN platform.app_user u ON u.id = s.owner_id LEFT JOIN sales.team t ON t.id = s.team_id LEFT JOIN sales.area a ON a.id = s.area_id GROUP BY 1 ORDER BY " + (by.equals("MONTH") ? "1" : "3 DESC, 1");
    }

    @Bean
    Report salesByAnything() {
        return new Report("sales.sales", "Sales", "What confirmed orders are worth, before tax and less what came back.", SalesTypes.REPORTS, List.of(FROM, TO, BY), a -> {
            var by = a.text("by") == null ? "CUSTOMER" : a.text("by");
            var sheet = sheet(text(title(by)), number("Orders"), money("Sales"), number("Share %"));
            var rows = db.fetch(grouped(by), a.date("from"), a.date("to"));
            var total = rows.stream().map(r -> r.get(2, BigDecimal.class)).reduce(ZERO, BigDecimal::add);
            for (var r : rows) sheet.row(0, null, r.get(0), r.get(1), r.get(2), percent(r.get(2, BigDecimal.class), total));
            return sheet.total("Total", null, total, null).done();
        });
    }

    @Bean
    Report salesOffers() {
        return new Report("sales.offers", "Offers used", "What each offer sold and what it gave away, in confirmed orders. Free pieces count at the price of the same item in the catalogue.", SalesTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Offer"), number("Orders"), money("Sold with it"), money("Given away"));
            var given = ZERO;
            for (var r : db.fetch("""
                    SELECT f.id, f.name, count(DISTINCT o.id), coalesce(sum(l.amount), 0), round(sum(l.quantity * CASE WHEN l.price = 0 THEN coalesce(i.sales_price, 0) ELSE l.price * coalesce(l.discount, 0) / 100 END), 2)
                      FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id JOIN sales.offer f ON f.id = l.offer_id LEFT JOIN catalogue.item i ON i.id = l.item_id
                     WHERE o.state IN ('CONFIRMED', 'DONE') AND o.date BETWEEN ?::date AND ?::date GROUP BY f.id ORDER BY 4 DESC, 2""", a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/" + com.modulyard.sales.Sales.OFFER + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
                given = given.add(r.get(4, BigDecimal.class));
            }
            return sheet.total("Total", null, null, given).done();
        });
    }

    @Bean
    Report salesMargin() {
        return new Report("sales.margin", "Margin", "What is left of sales after the cost of the goods.", SalesTypes.MARGIN, List.of(FROM, TO, BY), a -> {
            var by = a.text("by") == null ? "CUSTOMER" : a.text("by");
            var sheet = sheet(text(title(by)), money("Sales"), money("Cost"), money("Margin"), number("Margin %"));
            BigDecimal sales = ZERO, costs = ZERO;
            boolean unknown = false;
            for (var r : db.fetch(grouped(by), a.date("from"), a.date("to"))) {
                BigDecimal net = r.get(2, BigDecimal.class), cost = r.get(3, BigDecimal.class);
                sheet.row(0, null, r.get(0), net, cost, net.subtract(cost), percent(net.subtract(cost), net));
                sales = sales.add(net);
                costs = costs.add(cost);
                unknown |= r.get(4, Boolean.class);
            }
            if (unknown) sheet.note("Some items have no cost yet, so their whole price counts as margin.");
            return sheet.total("Total", sales, costs, sales.subtract(costs), percent(sales.subtract(costs), sales)).done();
        });
    }

    @Bean
    Report quoteConversion() {
        return new Report("sales.conversion", "Quotes won and lost", "What became of the quotes made in this time.", SalesTypes.REPORTS, List.of(FROM, TO,
                Field.choice("by", "Add up by", "PERSON", "Person", "TEAM", "Team", "CUSTOMER", "Customer", "MONTH", "Month", "REASON", "Reason for no").startingWith("PERSON")), a -> {
            var by = a.text("by") == null ? "PERSON" : a.text("by");
            var name = switch (by) { case "TEAM" -> "coalesce(t.name, 'No team')"; case "CUSTOMER" -> "c.name"; case "MONTH" -> "to_char(q.date, 'YYYY-MM')"; case "REASON" -> "coalesce(q.lost_reason, 'Not said')"; default -> "coalesce(u.name, 'Nobody')"; };
            var sheet = sheet(text(by.equals("REASON") ? "Reason" : title(by)), number("Quotes"), number("Accepted"), number("Declined"), number("Ended"), number("Won %"), money("Offered"), money("Won"));
            long[] n = new long[4];
            BigDecimal offered = ZERO, won = ZERO;
            for (var r : db.fetch("SELECT " + name + """
                    , count(*), count(*) FILTER (WHERE q.state = 'ACCEPTED'), count(*) FILTER (WHERE q.state = 'DECLINED'), count(*) FILTER (WHERE q.state = 'EXPIRED'), sum(q.net), coalesce(sum(q.net) FILTER (WHERE q.state = 'ACCEPTED'), 0)
                      FROM sales.quote q JOIN contacts.contact c ON c.id = q.contact_id LEFT JOIN platform.app_user u ON u.id = q.owner_id LEFT JOIN sales.team t ON t.id = q.team_id
                     WHERE q.number <> 'Draft' AND q.state <> 'CANCELLED' AND q.archived_at IS NULL AND q.date BETWEEN ?::date AND ?::date AND (? OR q.state = 'DECLINED') GROUP BY 1 ORDER BY 2 DESC, 1""", a.date("from"), a.date("to"), !by.equals("REASON"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), percent(BigDecimal.valueOf(r.get(2, Long.class)), BigDecimal.valueOf(r.get(1, Long.class))), r.get(5), r.get(6));
                for (int i = 0; i < 4; i++) n[i] += r.get(i + 1, Long.class);
                offered = offered.add(r.get(5, BigDecimal.class));
                won = won.add(r.get(6, BigDecimal.class));
            }
            return sheet.total("Total", n[0], n[1], n[2], n[3], percent(BigDecimal.valueOf(n[1]), BigDecimal.valueOf(n[0])), offered, won).done();
        });
    }

    @Bean
    Report openSalesOrders() {
        return new Report("sales.open_orders", "Open sales orders", "What was ordered and is not delivered or not billed yet.", SalesTypes.REPORTS, List.of(CUSTOMER), a -> {
            var sheet = sheet(text("Order"), text("Customer"), text("Item"), date("Promised"), number("Ordered"), number("Delivered"), number("Billed"), money("Still to bill"));
            var total = ZERO;
            for (var r : db.fetch("""
                    SELECT o.id, o.number, c.name, l.description, o.promised_on, l.quantity, coalesce(l.delivered, 0), coalesce(l.billed, 0), greatest(l.quantity - coalesce(l.returned, 0) - coalesce(l.billed, 0), 0) * l.amount / l.quantity
                      FROM sales.sales_order o JOIN sales.sales_order_line l ON l.parent_id = o.id JOIN contacts.contact c ON c.id = o.contact_id
                     WHERE o.state = 'CONFIRMED' AND o.archived_at IS NULL AND (?::uuid IS NULL OR c.id = ?::uuid) ORDER BY o.promised_on NULLS LAST, o.number, l.position""", a.link("customer"), a.link("customer"))) {
                sheet.row(0, order(r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
                total = total.add(r.get(8, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, null, null, null, total).done();
        });
    }

    @Bean
    Report returnsReport() {
        return new Report("sales.returns", "Returns", "What came back, and why.", SalesTypes.REPORTS, List.of(FROM, TO, CUSTOMER), a -> {
            var sheet = sheet(text("Return"), text("Customer"), text("Item"), date("Date"), number("Quantity"), text("Why"), text("Condition"), money("Worth"));
            var total = ZERO;
            for (var r : db.fetch("""
                    SELECT b.id, b.number, c.name, l.description, b.date, l.quantity, CASE l.reason WHEN 'BROKEN' THEN 'Does not work' WHEN 'WRONG' THEN 'Wrong item' WHEN 'LATE' THEN 'Too late' WHEN 'NOT_NEEDED' THEN 'Not needed' ELSE 'Other' END,
                           CASE l.condition WHEN 'GOOD' THEN 'Can be sold again' ELSE 'Damaged' END, o.amount * l.quantity / o.quantity
                      FROM sales.customer_return b JOIN sales.customer_return_line l ON l.parent_id = b.id JOIN sales.sales_order_line o ON o.id::text = l.order_line_id JOIN contacts.contact c ON c.id = b.contact_id
                     WHERE b.state = 'DONE' AND l.quantity > 0 AND b.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR c.id = ?::uuid) ORDER BY b.date DESC, b.number, l.position""", a.date("from"), a.date("to"), a.link("customer"), a.link("customer"))) {
                sheet.row(0, "/r/" + Sales.RETURN + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
                total = total.add(r.get(8, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, null, null, null, total).done();
        });
    }

    @Bean
    Report targetsReport() {
        return new Report("sales.targets", "Targets", "How far each team and person is. Sales count before tax and less what came back.", SalesTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Target"), date("From"), date("Until"), money("To reach"), money("Sold"), number("Reached %"));
            for (var t : db.fetch("SELECT id, name, starts_on, ends_on, amount, team_id, person_id FROM sales.target WHERE archived_at IS NULL AND starts_on <= ?::date AND ends_on >= ?::date ORDER BY starts_on DESC, name", a.date("to"), a.date("from"))) {
                var sold = db.fetchSingle(SOLD + "SELECT coalesce(sum(net), 0) FROM sold WHERE (team_id = ?::uuid OR owner_id = ?::uuid)", t.get(2), t.get(3), t.get(5), t.get(6)).get(0, BigDecimal.class);
                sheet.row(0, "/r/" + Sales.TARGET + "/" + t.get(0), t.get(1), t.get(2), t.get(3), t.get(4), sold, percent(sold, t.get(4, BigDecimal.class)));
            }
            return sheet.done();
        });
    }
}
