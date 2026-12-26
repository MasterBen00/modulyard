package com.modulyard.purchasing.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.purchasing.Purchasing;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PurchasingReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field SUPPLIER = Field.link("supplier", "Supplier", Contacts.CONTACT).choosingFrom("supplier=true");

    private final DSLContext db;
    private final Company.Current companies;

    PurchasingReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private static String order(Object id) { return "/r/" + Purchasing.ORDER + "/" + id; }

    @Bean
    Report purchaseSpend() {
        return new Report("purchasing.spend", "Spend", "What was billed, before tax and less credits.", PurchasingTypes.REPORTS, List.of(FROM, TO,
                Field.choice("by", "Add up by", "SUPPLIER", "Supplier", "ITEM", "Item", "CATEGORY", "Category", "MONTH", "Month").startingWith("SUPPLIER")), a -> {
            var by = a.text("by") == null ? "SUPPLIER" : a.text("by");
            var name = switch (by) { case "ITEM" -> "coalesce(i.name, l.description)"; case "CATEGORY" -> "coalesce(g.name, 'No category')"; case "MONTH" -> "to_char(b.date, 'YYYY-MM')"; default -> "c.name"; };
            var sheet = sheet(text(switch (by) { case "ITEM" -> "Item"; case "CATEGORY" -> "Category"; case "MONTH" -> "Month"; default -> "Supplier"; }), number("Bills"), money("Spend"), number("Share %"));
            var rows = db.fetch("SELECT " + name + """
                    , count(DISTINCT b.id), sum((l.amount - CASE WHEN b.tax_included THEN l.tax ELSE 0 END) * CASE WHEN b.kind = 'CREDIT' THEN -1 ELSE 1 END) FROM accounting.bill b JOIN accounting.bill_line l ON l.parent_id = b.id JOIN contacts.contact c ON c.id = b.contact_id
                      LEFT JOIN catalogue.item i ON i.id = l.item_id LEFT JOIN catalogue.category g ON g.id = i.category_id WHERE b.state <> 'DRAFT' AND b.archived_at IS NULL AND b.date BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY
                    """ + (by.equals("MONTH") ? " 1" : " 3 DESC, 1"), a.date("from"), a.date("to"));
            var total = rows.stream().map(r -> r.get(2, BigDecimal.class)).reduce(BigDecimal.ZERO, BigDecimal::add);
            for (var r : rows) sheet.row(0, null, r.get(0), r.get(1), r.get(2), total.signum() == 0 ? null : r.get(2, BigDecimal.class).multiply(BigDecimal.valueOf(100)).divide(total, 1, RoundingMode.HALF_UP));
            return sheet.total("Total", null, total, null).done();
        });
    }

    @Bean
    Report openPurchaseOrders() {
        return new Report("purchasing.open_orders", "Open purchase orders", "What was ordered and has not come yet, or was not billed yet.", PurchasingTypes.REPORTS, List.of(SUPPLIER), a -> {
            var sheet = sheet(text("Order"), text("Supplier"), text("Item"), date("Expected"), number("Ordered"), number("Received"), number("Billed"), money("Still to come"));
            var total = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT o.id, o.number, c.name, l.description, coalesce(l.expected_on, o.expected_on), l.quantity, coalesce(l.received, 0), coalesce(l.billed, 0), greatest(l.quantity - coalesce(l.received, 0), 0) * l.amount / l.quantity
                      FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id JOIN contacts.contact c ON c.id = o.contact_id
                     WHERE o.state = 'ORDERED' AND o.archived_at IS NULL AND (?::uuid IS NULL OR c.id = ?::uuid) AND (coalesce(l.received, 0) < l.quantity OR coalesce(l.billed, 0) < coalesce(l.received, 0) - coalesce(l.returned, 0)) ORDER BY 5 NULLS LAST, o.number, l.position""", a.link("supplier"), a.link("supplier"))) {
                sheet.row(0, order(r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
                total = total.add(r.get(8, BigDecimal.class));
            }
            return sheet.total("Total", null, null, null, null, null, null, total).done();
        });
    }

    @Bean
    Report lateDeliveries() {
        return new Report("purchasing.late", "Late deliveries", "What came after the day it was expected, or should be here by now.", PurchasingTypes.REPORTS, List.of(FROM, TO, SUPPLIER), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Supplier"), text("Order"), text("Item"), date("Expected"), date("Came on"), number("Days late"), number("Quantity"));
            for (var r : db.fetch("""
                    WITH came AS (SELECT k.order_line_id AS line, k.quantity, k.moved_on AS came_on FROM accounting.order_link k WHERE k.order_type = 'purchasing.order' AND k.way = 'MOVED' AND k.state = 'DONE'),
                         late AS (SELECT o.id, o.number, o.contact_id, l.description, coalesce(l.expected_on, o.expected_on) AS wanted, m.came_on, m.quantity FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id JOIN came m ON m.line = l.id
                                  UNION ALL SELECT o.id, o.number, o.contact_id, l.description, coalesce(l.expected_on, o.expected_on), NULL, l.quantity - coalesce(l.received, 0) FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id WHERE o.state = 'ORDERED' AND l.quantity > coalesce(l.received, 0))
                    SELECT c.name, t.number, t.description, t.wanted, t.came_on, t.quantity, t.id FROM late t JOIN contacts.contact c ON c.id = t.contact_id
                     WHERE t.wanted BETWEEN ?::date AND ?::date AND coalesce(t.came_on, ?::date) > t.wanted AND (?::uuid IS NULL OR c.id = ?::uuid) ORDER BY t.wanted, c.name""", a.date("from"), a.date("to"), today, a.link("supplier"), a.link("supplier"))) {
                var end = r.get(4, LocalDate.class) == null ? today : r.get(4, LocalDate.class);
                sheet.row(0, order(r.get(6)), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), ChronoUnit.DAYS.between(r.get(3, LocalDate.class), end), r.get(5));
            }
            return sheet.done();
        });
    }

    @Bean
    Report priceChanges() {
        return new Report("purchasing.price_changes", "Price changes", "Each time a supplier's price on an order differs from the order before it. Prices are for the item's own unit.", PurchasingTypes.REPORTS, List.of(FROM, TO, SUPPLIER, Field.link("item", "Item", Catalogue.ITEM)), a -> {
            var sheet = sheet(text("Item"), text("Supplier"), text("Order"), date("Date"), money("Before"), money("Now"), number("Change %"));
            for (var r : db.fetch("""
                    WITH paid AS (SELECT o.id, o.number, o.date, o.contact_id, l.item_id, l.price * (100 - coalesce(l.discount, 0)) / 100 / coalesce(k.quantity, 1) AS price FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id
                                    LEFT JOIN catalogue.item_pack k ON k.parent_id = l.item_id AND k.unit_id = l.unit_id WHERE o.state IN ('ORDERED', 'DONE') AND l.item_id IS NOT NULL),
                         steps AS (SELECT *, lag(price) OVER (PARTITION BY contact_id, item_id ORDER BY date, id) AS before FROM paid)
                    SELECT i.name, c.name, s.number, s.date, s.before, s.price, CASE WHEN s.before > 0 THEN round((s.price - s.before) * 100 / s.before, 1) END, s.id FROM steps s JOIN catalogue.item i ON i.id = s.item_id JOIN contacts.contact c ON c.id = s.contact_id
                     WHERE s.before IS NOT NULL AND s.before <> s.price AND s.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR c.id = ?::uuid) AND (?::uuid IS NULL OR i.id = ?::uuid) ORDER BY s.date DESC, i.name""",
                    a.date("from"), a.date("to"), a.link("supplier"), a.link("supplier"), a.link("item"), a.link("item"))) sheet.row(0, order(r.get(7)), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
            return sheet.done();
        });
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal of) { return of == null || of.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(of, 1, RoundingMode.HALF_UP); }

    @Bean
    Report supplierScore() {
        return new Report("purchasing.supplier_score", "Supplier score", "How reliable each supplier was, for orders placed in this time.", PurchasingTypes.REPORTS, List.of(FROM, TO), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Supplier"), number("Orders"), number("On time %"), number("Kept %"), number("Price held %"), number("Score"));
            for (var r : db.fetch("""
                    WITH lines AS (SELECT o.id AS order_id, o.contact_id, o.date, l.id, coalesce(l.expected_on, o.expected_on) AS wanted, l.quantity, coalesce(l.received, 0) AS received, coalesce(l.returned, 0) AS returned, l.item_id,
                                          l.price * (1 - coalesce(l.discount, 0) / 100) AS price, lag(l.price * (1 - coalesce(l.discount, 0) / 100)) OVER (PARTITION BY o.contact_id, l.item_id, l.unit_id ORDER BY o.date, o.id, l.position) AS earlier
                                     FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id WHERE o.state IN ('ORDERED', 'DONE') AND o.archived_at IS NULL),
                         came AS (SELECT order_line_id AS line, max(moved_on) AS last FROM accounting.order_link WHERE order_type = 'purchasing.order' AND way = 'MOVED' AND state = 'DONE' AND quantity > 0 GROUP BY 1)
                    SELECT c.id, c.name, count(DISTINCT n.order_id),
                           count(*) FILTER (WHERE n.wanted IS NOT NULL AND (n.received >= n.quantity OR n.wanted < ?::date)) AS judged,
                           count(*) FILTER (WHERE n.wanted IS NOT NULL AND n.received >= n.quantity AND m.last <= n.wanted) AS in_time,
                           sum(n.received), sum(n.returned), count(*) FILTER (WHERE n.item_id IS NOT NULL AND n.earlier IS NOT NULL), count(*) FILTER (WHERE n.item_id IS NOT NULL AND n.price <= n.earlier)
                      FROM lines n JOIN contacts.contact c ON c.id = n.contact_id LEFT JOIN came m ON m.line = n.id WHERE n.date BETWEEN ?::date AND ?::date GROUP BY c.id ORDER BY c.name""", today, a.date("from"), a.date("to"))) {
                var time = percent(r.get(4, BigDecimal.class), r.get(3, BigDecimal.class));
                var received = r.get(5, BigDecimal.class);
                var kept = percent(received.subtract(r.get(6, BigDecimal.class)).max(BigDecimal.ZERO), received);
                var held = percent(r.get(8, BigDecimal.class), r.get(7, BigDecimal.class));
                var known = java.util.stream.Stream.of(time, kept, held).filter(java.util.Objects::nonNull).toList();
                var score = known.isEmpty() ? null : known.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(known.size()), 0, RoundingMode.HALF_UP);
                sheet.row(0, "/r/" + Contacts.CONTACT + "/" + r.get(0), r.get(1), r.get(2), time, kept, held, score);
            }
            return sheet.note("On time: came in full by the expected day. Kept: not sent back. Price held: not dearer than the order before. The score is the average of what is known, up to 100.").done();
        });
    }

    @Bean
    Report whereToSave() {
        return new Report("purchasing.savings", "Where to save", "Items bought from more than one supplier, and what was paid above the cheapest of them.", PurchasingTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Item"), text("Bought from"), money("Average price"), text("Cheapest"), money("Its average price"), number("Quantity"), money("Paid too much"));
            var total = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    WITH bought AS (SELECT l.item_id, l.unit_id, o.contact_id, sum(l.quantity) AS quantity, sum(l.amount - CASE WHEN o.tax_included THEN l.tax ELSE 0 END) / sum(l.quantity) AS price
                                      FROM purchasing.purchase_order o JOIN purchasing.purchase_order_line l ON l.parent_id = o.id WHERE o.state IN ('ORDERED', 'DONE') AND o.archived_at IS NULL AND l.item_id IS NOT NULL AND l.quantity > 0 AND o.date BETWEEN ?::date AND ?::date GROUP BY 1, 2, 3),
                         best AS (SELECT DISTINCT ON (item_id, unit_id) * FROM bought ORDER BY item_id, unit_id, price, contact_id)
                    SELECT i.id, i.name, c.name, b.price, k.name, e.price, b.quantity, (b.price - e.price) * b.quantity FROM bought b JOIN best e ON e.item_id = b.item_id AND e.unit_id = b.unit_id AND e.price < b.price
                      JOIN catalogue.item i ON i.id = b.item_id JOIN contacts.contact c ON c.id = b.contact_id JOIN contacts.contact k ON k.id = e.contact_id ORDER BY 8 DESC, i.name""", a.date("from"), a.date("to"))) {
                sheet.row(0, "/r/catalogue.item/" + r.get(0), r.get(1), r.get(2), r.get(3, BigDecimal.class).setScale(2, RoundingMode.HALF_UP), r.get(4), r.get(5, BigDecimal.class).setScale(2, RoundingMode.HALF_UP), r.get(6), r.get(7, BigDecimal.class).setScale(2, RoundingMode.HALF_UP));
                total = total.add(r.get(7, BigDecimal.class).setScale(2, RoundingMode.HALF_UP));
            }
            return sheet.total("Total", null, null, null, null, null, total).note("A higher price can still be right, for example for a faster delivery or a better quality.").done();
        });
    }
}
