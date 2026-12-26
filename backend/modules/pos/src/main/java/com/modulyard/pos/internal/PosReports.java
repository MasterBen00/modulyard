package com.modulyard.pos.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.pos.Pos;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sales are before tax, less what came back. */
@Configuration
class PosReports {

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field TILL = Field.link("till", "Till", Pos.TILL);
    private static final Field BY = Field.choice("by", "Add up by", "DAY", "Day", "HOUR", "Hour", "ITEM", "Item", "CATEGORY", "Category", "CASHIER", "Cashier", "TILL", "Till", "MONTH", "Month").startingWith("DAY");

    /** Goods whose cost is not known when they left count with the item's own cost. */
    static final String SOLD = """
            WITH sold AS (
                SELECT s.id, s.date, s.sold_at, s.cashier_id, s.till_id, l.item_id, l.quantity, l.amount - CASE WHEN s.tax_included THEN l.tax ELSE 0 END AS net,
                       coalesce(l.cost, l.quantity * i.cost * coalesce((SELECT q.quantity FROM catalogue.item_pack q WHERE q.parent_id = l.item_id AND q.unit_id = l.unit_id), 1)) AS cost
                  FROM pos.sale s JOIN pos.sale_line l ON l.parent_id = s.id JOIN catalogue.item i ON i.id = l.item_id WHERE s.date BETWEEN ?::date AND ?::date)
            """;

    private final DSLContext db;

    PosReports(DSLContext db) {
        this.db = db;
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal whole) { return whole.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP); }

    private static String title(String by) {
        return switch (by) { case "HOUR" -> "Hour"; case "ITEM" -> "Item"; case "CATEGORY" -> "Category"; case "CASHIER" -> "Cashier"; case "TILL" -> "Till"; case "MONTH" -> "Month"; default -> "Day"; };
    }

    private static String grouped(String by) {
        var name = switch (by) {
            case "HOUR" -> "to_char(s.sold_at AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()), 'HH24') || ':00'";
            case "ITEM" -> "i.name"; case "CATEGORY" -> "coalesce(g.name, 'No category')"; case "CASHIER" -> "k.name"; case "TILL" -> "t.name"; case "MONTH" -> "to_char(s.date, 'YYYY-MM')"; default -> "to_char(s.date, 'YYYY-MM-DD')"; };
        return SOLD + "SELECT " + name + ", count(DISTINCT s.id), sum(s.quantity), sum(s.net), sum(coalesce(s.cost, 0)), bool_or(s.cost IS NULL) FROM sold s JOIN catalogue.item i ON i.id = s.item_id LEFT JOIN catalogue.category g ON g.id = i.category_id"
                + " JOIN pos.cashier k ON k.id = s.cashier_id JOIN pos.till t ON t.id = s.till_id WHERE (?::uuid IS NULL OR t.id = ?::uuid) GROUP BY 1 ORDER BY " + (List.of("DAY", "HOUR", "MONTH").contains(by) ? "1" : "4 DESC, 1");
    }

    @Bean
    Report tillSales() {
        return new Report("pos.sales", "Till sales", "What the tills sold, before tax and less what came back.", PosTypes.REPORTS, List.of(FROM, TO, BY, TILL), a -> {
            var by = a.text("by") == null ? "DAY" : a.text("by");
            var sheet = sheet(text(title(by)), number("Receipts"), number("Quantity"), money("Sales"), number("Share %"));
            var rows = db.fetch(grouped(by), a.date("from"), a.date("to"), a.link("till"), a.link("till"));
            var total = rows.stream().map(r -> r.get(3, BigDecimal.class)).reduce(ZERO, BigDecimal::add);
            for (var r : rows) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), percent(r.get(3, BigDecimal.class), total));
            return sheet.total("Total", null, null, total, null).done();
        });
    }

    @Bean
    Report tillMargin() {
        return new Report("pos.margin", "Till margin", "What is left of till sales after the cost of the goods.", PosTypes.MARGIN, List.of(FROM, TO, BY, TILL), a -> {
            var by = a.text("by") == null ? "DAY" : a.text("by");
            var sheet = sheet(text(title(by)), money("Sales"), money("Cost"), money("Margin"), number("Margin %"));
            BigDecimal sales = ZERO, costs = ZERO;
            boolean unknown = false;
            for (var r : db.fetch(grouped(by), a.date("from"), a.date("to"), a.link("till"), a.link("till"))) {
                BigDecimal net = r.get(3, BigDecimal.class), cost = r.get(4, BigDecimal.class);
                sheet.row(0, null, r.get(0), net, cost, net.subtract(cost), percent(net.subtract(cost), net));
                sales = sales.add(net);
                costs = costs.add(cost);
                unknown |= r.get(5, Boolean.class);
            }
            if (unknown) sheet.note("Some items have no cost yet, so their whole price counts as margin.");
            return sheet.total("Total", sales, costs, sales.subtract(costs), percent(sales.subtract(costs), sales)).done();
        });
    }

    @Bean
    Report tillPayments() {
        return new Report("pos.payments", "Till payments", "How customers paid, with tax and less what they got back.", PosTypes.REPORTS, List.of(FROM, TO, TILL), a -> {
            var sheet = sheet(text("Way to pay"), number("Payments"), money("Received"), money("Given back"), money("Together"));
            BigDecimal in = ZERO, back = ZERO;
            for (var r : db.fetch("""
                    SELECT m.name, count(*), coalesce(sum(p.amount) FILTER (WHERE p.amount > 0), 0), coalesce(-sum(p.amount) FILTER (WHERE p.amount < 0), 0) FROM pos.payment p JOIN pos.sale s ON s.id = p.parent_id JOIN pos.method m ON m.id = p.method_id
                     WHERE s.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR s.till_id = ?::uuid) GROUP BY m.id, m.name, m.place ORDER BY m.place, m.name""", a.date("from"), a.date("to"), a.link("till"), a.link("till"))) {
                BigDecimal got = r.get(2, BigDecimal.class), gave = r.get(3, BigDecimal.class);
                sheet.row(0, null, r.get(0), r.get(1), got, gave, got.subtract(gave));
                in = in.add(got);
                back = back.add(gave);
            }
            return sheet.total("Total", null, in, back, in.subtract(back)).done();
        });
    }

    @Bean
    Report tillTips() {
        return new Report("pos.tips", "Tips", "What customers gave for the staff, by the cashier of the receipt. It is owed to them until you pay it out.", PosTypes.REPORTS, List.of(FROM, TO, TILL), a -> {
            var sheet = sheet(text("Cashier"), number("Receipts with a tip"), money("Tips"), number("% of what they sold"));
            BigDecimal all = ZERO;
            for (var r : db.fetch("SELECT k.name, count(s.tip), coalesce(sum(s.tip), 0), sum(s.total) FROM pos.sale s JOIN pos.cashier k ON k.id = s.cashier_id WHERE s.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR s.till_id = ?::uuid) GROUP BY k.id, k.name HAVING count(s.tip) > 0 ORDER BY 3 DESC, 1", a.date("from"), a.date("to"), a.link("till"), a.link("till"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), percent(r.get(2, BigDecimal.class), r.get(3, BigDecimal.class)));
                all = all.add(r.get(2, BigDecimal.class));
            }
            return sheet.total("Total", null, all, null).done();
        });
    }

    @Bean
    Report kitchenWork() {
        return new Report("pos.kitchen", "Kitchen", "What the kitchen got, what was taken off after that, and how long it took.", PosTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Dish"), number("Ordered"), number("Taken off after sending"), number("Average minutes until ready"));
            for (var r : db.fetch("""
                    SELECT i.name, coalesce(sum(l.quantity) FILTER (WHERE l.quantity > 0), 0), coalesce(-sum(l.quantity) FILTER (WHERE l.quantity < 0), 0), round(avg(extract(epoch FROM t.ready_at - t.sent_at) / 60) FILTER (WHERE l.quantity > 0), 1)
                      FROM pos.kitchen_line l JOIN pos.kitchen_ticket t ON t.id = l.ticket_id JOIN catalogue.item i ON i.id = l.item_id JOIN platform.company c ON c.id = t.company_id
                     WHERE (t.sent_at AT TIME ZONE c.time_zone)::date BETWEEN ?::date AND ?::date GROUP BY i.id, i.name ORDER BY 2 DESC, 1""", a.date("from"), a.date("to"))) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3));
            return sheet.done();
        });
    }

    @Bean
    Report tillShifts() {
        return new Report("pos.shifts", "Shifts and cash", "What each shift sold, and whether the cash was right. Open one to see each receipt and cash movement.", PosTypes.REPORTS, List.of(FROM, TO, TILL), a -> {
            var sheet = sheet(text("Shift"), text("Opened by"), date("Day"), number("Receipts"), money("Sold with tax"), money("Cash expected"), money("Cash counted"), money("Difference"));
            BigDecimal sold = ZERO, difference = ZERO;
            for (var r : db.fetch("""
                    SELECT s.id, s.name || CASE s.state WHEN 'OPEN' THEN ' (open)' ELSE '' END, k.name, (s.opened_at AT TIME ZONE c.time_zone)::date, x.n, x.total, s.expected, s.counted, s.difference
                      FROM pos.shift s JOIN pos.cashier k ON k.id = s.cashier_id JOIN platform.company c ON c.id = s.company_id CROSS JOIN LATERAL (SELECT count(*) AS n, coalesce(sum(total), 0) AS total FROM pos.sale WHERE shift_id = s.id) x
                     WHERE (s.opened_at AT TIME ZONE c.time_zone)::date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR s.till_id = ?::uuid) ORDER BY s.opened_at DESC""", a.date("from"), a.date("to"), a.link("till"), a.link("till"))) {
                sheet.row(0, "/r/" + Pos.SHIFT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
                sold = sold.add(r.get(5, BigDecimal.class));
                difference = difference.add(PosTypes.zero(r.get(8, BigDecimal.class)));
            }
            return sheet.total("Total", null, null, null, sold, null, null, difference).done();
        });
    }

    @Bean
    Report tillActivity() {
        return new Report("pos.activity", "Unusual till activity", "Money back, lower prices, cash taken out and cash differences of each cashier, beside the average of all.", PosTypes.REPORTS, List.of(FROM, TO, TILL), a -> {
            var sheet = sheet(text("Cashier"), number("Receipts"), number("Money back"), money("Given back"), number("Lines below the price"), money("Taken off"), number("Cash taken out"), money("Amount out"), money("Cash difference"), text("Look at"));
            var rows = db.fetch("""
                    WITH s AS (SELECT s.* FROM pos.sale s WHERE s.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR s.till_id = ?::uuid)),
                         sales AS (SELECT cashier_id, count(*) FILTER (WHERE total >= 0 AND return_of_id IS NULL) AS n, count(*) FILTER (WHERE total < 0 OR return_of_id IS NOT NULL) AS back, coalesce(-sum(total) FILTER (WHERE total < 0), 0) AS given FROM s GROUP BY 1),
                         cheap AS (SELECT s.cashier_id, count(*) AS n, sum(coalesce(l.list_price, l.price) * l.quantity - l.price * (1 - coalesce(l.discount, 0) / 100) * l.quantity) AS off FROM s JOIN pos.sale_line l ON l.parent_id = s.id
                                    WHERE l.quantity > 0 AND (l.price < l.list_price OR l.discount > 0) GROUP BY 1),
                         days AS (SELECT h.*, (h.opened_at AT TIME ZONE c.time_zone)::date AS day FROM pos.shift h JOIN platform.company c ON c.id = h.company_id WHERE ?::uuid IS NULL OR h.till_id = ?::uuid),
                         out AS (SELECT m.cashier_id, count(*) AS n, sum(m.amount) AS amount FROM pos.cash_move m JOIN days h ON h.id = m.shift_id WHERE m.way = 'OUT' AND h.day BETWEEN ?::date AND ?::date GROUP BY 1),
                         gap AS (SELECT cashier_id, sum(difference) AS amount FROM days WHERE day BETWEEN ?::date AND ?::date GROUP BY 1)
                    SELECT k.id, k.name, coalesce(sales.n, 0), coalesce(sales.back, 0), coalesce(sales.given, 0), coalesce(cheap.n, 0), coalesce(cheap.off, 0), coalesce(out.n, 0), coalesce(out.amount, 0), coalesce(gap.amount, 0)
                      FROM pos.cashier k LEFT JOIN sales ON sales.cashier_id = k.id LEFT JOIN cheap ON cheap.cashier_id = k.id LEFT JOIN out ON out.cashier_id = k.id LEFT JOIN gap ON gap.cashier_id = k.id
                     WHERE sales.cashier_id IS NOT NULL OR out.cashier_id IS NOT NULL OR gap.cashier_id IS NOT NULL ORDER BY k.name""",
                    a.date("from"), a.date("to"), a.link("till"), a.link("till"), a.link("till"), a.link("till"), a.date("from"), a.date("to"), a.date("from"), a.date("to"));
            double receipts = 0, back = 0, cheap = 0, out = 0;
            for (var r : rows) {
                receipts += r.get(2, Double.class);
                back += r.get(3, Double.class);
                cheap += r.get(5, Double.class);
                out += r.get(7, Double.class);
            }
            for (var r : rows) {
                double n = Math.max(1, r.get(2, Double.class));
                var look = new java.util.ArrayList<String>();
                if (often(r.get(3, Double.class), n, back, receipts)) look.add("money back");
                if (often(r.get(5, Double.class), n, cheap, receipts)) look.add("lower prices");
                if (often(r.get(7, Double.class), n, out, receipts)) look.add("cash taken out");
                if (r.get(9, BigDecimal.class).signum() < 0) look.add("missing cash");
                sheet.row(0, "/r/" + Pos.CASHIER + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6, BigDecimal.class).setScale(2, java.math.RoundingMode.HALF_UP), r.get(7), r.get(8), r.get(9), look.isEmpty() ? null : String.join(", ", look));
            }
            return sheet.note("“Look at” names what a cashier did at least three times, and more than one and a half times as often for each receipt as everybody together. There can be a good reason: ask first.").done();
        });
    }

    private static boolean often(double times, double receipts, double allTimes, double allReceipts) { return times >= 3 && times / receipts > 1.5 * allTimes / Math.max(1, allReceipts); }

    @Bean
    Report tillPoints() {
        return new Report("pos.points", "Points and gift cards", "What customers can still pay with points, and what is left on gift cards.", PosTypes.REPORTS, List.of(), a -> {
            var worth = db.fetchOne("SELECT point_value FROM pos.settings WHERE point_value IS NOT NULL");
            var value = worth == null ? ZERO : worth.get(0, BigDecimal.class);
            var sheet = sheet(text("Who"), number("Points earned"), number("Points used"), number("Points left"), money("Worth"));
            var total = ZERO;
            for (var r : db.fetch("SELECT c.id, c.name, sum(p.earned), sum(p.used), sum(p.earned - p.used) FROM pos.point p JOIN contacts.contact c ON c.id = p.contact_id GROUP BY c.id ORDER BY 5 DESC, 2")) {
                var left = r.get(4, BigDecimal.class).multiply(value);
                total = total.add(left);
                sheet.row(0, "/r/contacts.contact/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), left);
            }
            sheet.total("All points", null, null, null, total);
            for (var r : db.fetch("SELECT id, code, balance FROM pos.gift_card WHERE balance > 0 ORDER BY sold_on, code")) sheet.row(0, "/r/" + Pos.GIFT_CARD + "/" + r.get(0), "Gift card " + r.get(1), null, null, null, r.get(2));
            return sheet.total("All gift cards", null, null, null, db.fetchSingle("SELECT coalesce(sum(balance), 0) FROM pos.gift_card").get(0, BigDecimal.class)).done();
        });
    }
}
