package com.modulyard.inventory.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.inventory.Inventory;
import com.modulyard.inventory.Stock;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import com.modulyard.platform.reports.Report.Answers;
import com.modulyard.platform.reports.Report.Result;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Every figure is added up from movements, except what is on hand and promised now. */
@Configuration
class StockReports {

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field ON = Field.of("on", "On", Kind.DATE);
    private static final Field WAREHOUSE = Field.link("warehouse", "Warehouse", Inventory.WAREHOUSE);
    /** How much a movement changed our stock. A move between two places changes nothing. */
    private static final String SIGNED = "CASE WHEN m.from_id IS NULL THEN m.quantity WHEN m.to_id IS NULL THEN -m.quantity ELSE 0 END";

    private final DSLContext db;
    private final Company.Current companies;
    private final Stock stock;
    private final org.springframework.beans.factory.ObjectProvider<com.modulyard.catalogue.DeliveryDays> deliveryDays;

    StockReports(DSLContext db, Company.Current companies, Stock stock, org.springframework.beans.factory.ObjectProvider<com.modulyard.catalogue.DeliveryDays> deliveryDays) {
        this.deliveryDays = deliveryDays;
        this.db = db;
        this.companies = companies;
        this.stock = stock;
    }

    private static Report report(String name, String title, String about, String permission, List<Field> questions, Function<Answers, Result> make) {
        return new Report("inventory." + name, title, about, permission, questions, make);
    }

    private static String card(Object item) { return "/reports/inventory.stock_card?item=" + item; }
    private static String source(Object type, Object id) { return "/r/" + type + "/" + id; }

    @Bean
    Report stockOnHand() {
        return report("on_hand", "Stock on hand", "What is where now, and how much of it is promised.", InventoryTypes.SEE, List.of(WAREHOUSE, Field.link("item", "Item", Catalogue.ITEM)), a -> {
            var sheet = sheet(text("Item"), text("Place"), text("Batch or serial"), date("Expires"), text("Belongs to"), number("On hand"), number("Promised"), number("Free"), text("Unit"));
            for (var r : db.fetch("""
                    SELECT i.name, p.name, b.number, b.expires_on, c.name, s.quantity, s.reserved, u.symbol, i.id FROM inventory.stock s JOIN catalogue.item i ON i.id = s.item_id JOIN catalogue.unit u ON u.id = i.unit_id
                      JOIN inventory.location p ON p.id = s.location_id LEFT JOIN inventory.lot b ON b.id = s.lot_id LEFT JOIN contacts.contact c ON c.id = s.owner_contact_id
                     WHERE s.quantity <> 0 AND (?::uuid IS NULL OR p.warehouse_id = ?::uuid) AND (?::uuid IS NULL OR i.id = ?::uuid) ORDER BY i.name, p.name, b.number""", a.link("warehouse"), a.link("warehouse"), a.link("item"), a.link("item"))) {
                sheet.row(0, card(r.get(8)), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(5, BigDecimal.class).subtract(r.get(6, BigDecimal.class)), r.get(7));
            }
            return sheet.done();
        });
    }

    @Bean
    Report stockCard() {
        return report("stock_card", "Stock card", "Everything that happened to one item, with what was left each time.", InventoryTypes.REPORTS, List.of(Field.link("item", "Item", Catalogue.ITEM).asRequired(), FROM, TO, WAREHOUSE), a -> {
            var w = a.link("warehouse");
            // Seen from one warehouse, a transfer to another one is a change too.
            var change = "CASE WHEN t.id IS NOT NULL AND (?::uuid IS NULL OR t.warehouse_id = ?::uuid) THEN m.quantity ELSE 0 END - CASE WHEN f.id IS NOT NULL AND (?::uuid IS NULL OR f.warehouse_id = ?::uuid) THEN m.quantity ELSE 0 END";
            var from = " FROM inventory.move m LEFT JOIN inventory.location f ON f.id = m.from_id LEFT JOIN inventory.location t ON t.id = m.to_id LEFT JOIN inventory.lot b ON b.id = m.lot_id LEFT JOIN contacts.contact c ON c.id = m.contact_id WHERE m.item_id = ?::uuid AND ";
            var left = db.fetchSingle("SELECT coalesce(sum(" + change + "), 0)" + from + "m.date < ?::date", w, w, w, w, a.link("item"), a.date("from")).get(0, BigDecimal.class);
            var sheet = sheet(date("Date"), text("Document"), text("What"), text("With"), text("From"), text("To"), text("Batch or serial"), number("Change"), number("Left"), money("Value"));
            sheet.row(0, null, a.date("from"), null, "Before", null, null, null, null, null, left, null);
            for (var r : db.fetch("SELECT m.date, m.source_number, m.reason, c.name, f.name, t.name, b.number, " + change + ", m.value, m.source_type, m.source_id, m.quantity" + from
                    + "m.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR ?::uuid IN (f.warehouse_id, t.warehouse_id)) ORDER BY m.date, m.id", w, w, w, w, a.link("item"), a.date("from"), a.date("to"), w, w)) {
                left = left.add(r.get(7, BigDecimal.class));
                sheet.row(0, source(r.get(9), r.get(10)), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), left, r.get(8));
            }
            return sheet.done();
        });
    }

    @Bean
    Report stockValue() {
        return report("value", "Stock value", "What our own stock was worth on any day. Goods that belong to others are left out.", InventoryTypes.REPORTS, List.of(ON), a -> {
            var sheet = sheet(text("Item"), text("Code"), number("Amount"), text("Unit"), money("One costs"), money("Value"));
            var total = ZERO;
            for (var r : db.fetch("SELECT i.id, i.name, i.code, sum(" + SIGNED + "), u.symbol, sum(m.value) FROM inventory.move m JOIN catalogue.item i ON i.id = m.item_id JOIN catalogue.unit u ON u.id = i.unit_id"
                    + " WHERE m.owner_contact_id IS NULL AND m.date <= ?::date GROUP BY i.id, u.symbol HAVING sum(" + SIGNED + ") <> 0 OR sum(m.value) <> 0 ORDER BY i.name", a.date("on"))) {
                var amount = r.get(3, BigDecimal.class);
                var value = r.get(5, BigDecimal.class);
                total = total.add(value);
                sheet.row(0, card(r.get(0)), r.get(1), r.get(2), amount, r.get(4), amount.signum() == 0 ? null : value.divide(amount, 4, java.math.RoundingMode.HALF_UP).stripTrailingZeros(), value);
            }
            sheet.total("Total", null, null, null, null, total);
            var booked = db.fetchSingle("""
                    SELECT sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id WHERE e.state = 'POSTED' AND a.role = 'STOCK'""").get(0, BigDecimal.class);
            if (booked != null && !a.date("on").isBefore(companies.get().today()) && booked.compareTo(total) != 0) {
                sheet.problem("The stock account in the books says " + companies.get().number(booked) + ". Look for entries someone made by hand on that account.");
            }
            return sheet.done();
        });
    }

    @Bean
    Report stockAgeing() {
        return report("ageing", "Stock ageing", "How long our own stock has been here, oldest first out.", InventoryTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Item"), number("Up to 30 days"), number("31 to 90"), number("91 to 180"), number("181 to 365"), number("Over a year"), number("All"));
            var rows = new LinkedHashMap<UUID, Object[]>();
            for (var r : db.fetch("SELECT i.id, i.name, l.date, l.quantity FROM inventory.cost_layer l JOIN catalogue.item i ON i.id = l.item_id WHERE l.quantity > 0 ORDER BY i.name, l.id")) {
                var row = rows.computeIfAbsent(r.get(0, UUID.class), id -> new Object[] {r.get(1), null, null, null, null, null, null});
                var days = ChronoUnit.DAYS.between(r.get(2, LocalDate.class), companies.get().today());
                int column = days <= 30 ? 1 : days <= 90 ? 2 : days <= 180 ? 3 : days <= 365 ? 4 : 5;
                row[column] = Report.sum((BigDecimal) row[column], r.get(3, BigDecimal.class));
                row[6] = Report.sum((BigDecimal) row[6], r.get(3, BigDecimal.class));
            }
            rows.forEach((id, row) -> sheet.row(0, card(id), row));
            return sheet.done();
        });
    }

    @Bean
    Report slowItems() {
        return report("slow", "Slow items", "In stock, but nothing was delivered since the day you choose.", InventoryTypes.REPORTS, List.of(FROM), a -> {
            var sheet = sheet(text("Item"), number("On hand"), money("Value"), date("Last delivered"), date("Last received"));
            var total = ZERO;
            for (var r : db.fetch("""
                    SELECT i.id, i.name, v.quantity, v.value, max(m.date) FILTER (WHERE m.reason = 'Delivered') AS last, max(m.date) FILTER (WHERE m.from_id IS NULL) FROM inventory.item_value v JOIN catalogue.item i ON i.id = v.item_id
                      JOIN inventory.move m ON m.item_id = i.id WHERE v.quantity > 0 GROUP BY i.id, v.quantity, v.value HAVING coalesce(max(m.date) FILTER (WHERE m.reason = 'Delivered') < ?::date, true) ORDER BY v.value DESC, i.name""", a.date("from"))) {
                total = total.add(r.get(3, BigDecimal.class));
                sheet.row(0, card(r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            }
            return sheet.total("Total", null, total, null, null).done();
        });
    }

    @Bean
    Report expiringStock() {
        return report("expiry", "Expiring stock", "Batches in stock with an expiry day, the most pressing first.", InventoryTypes.SEE, List.of(Field.of("until", "Expires before", Kind.DATE)), a -> {
            var today = companies.get().today();
            var sheet = sheet(date("Expires"), number("Days left"), text("Item"), text("Batch or serial"), text("Place"), number("On hand"), number("Promised"));
            for (var r : db.fetch("""
                    SELECT b.expires_on, i.name, b.number, p.name, s.quantity, s.reserved, b.id FROM inventory.stock s JOIN inventory.lot b ON b.id = s.lot_id JOIN catalogue.item i ON i.id = s.item_id JOIN inventory.location p ON p.id = s.location_id
                     WHERE s.quantity > 0 AND b.expires_on IS NOT NULL AND (?::date IS NULL OR b.expires_on < ?::date) ORDER BY b.expires_on, i.name, p.name""", a.date("until"), a.date("until"))) {
                sheet.row(0, source(Inventory.LOT, r.get(6)), r.get(0), BigDecimal.valueOf(ChronoUnit.DAYS.between(today, r.get(0, LocalDate.class))), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            }
            return sheet.done();
        });
    }

    @Bean
    Report shortages() {
        return report("shortages", "Shortages", "Deliveries that wait for goods, and stock that is below zero.", InventoryTypes.SEE, List.of(WAREHOUSE), a -> {
            var sheet = sheet(text("Item"), text("Warehouse"), number("On hand"), number("Asked for"), number("Missing"), number("Expected to come"));
            var found = db.fetch("""
                    SELECT i.id, i.name, w.id, w.name FROM catalogue.item i CROSS JOIN inventory.warehouse w WHERE (?::uuid IS NULL OR w.id = ?::uuid) AND (
                        EXISTS (SELECT 1 FROM inventory.delivery_line l JOIN inventory.delivery d ON d.id = l.parent_id WHERE l.item_id = i.id AND d.warehouse_id = w.id AND d.state = 'WAITING' AND d.archived_at IS NULL)
                        OR EXISTS (SELECT 1 FROM inventory.stock s JOIN inventory.location p ON p.id = s.location_id WHERE s.item_id = i.id AND p.warehouse_id = w.id AND s.quantity < 0)) ORDER BY i.name, w.name""", a.link("warehouse"), a.link("warehouse"));
            var levels = stock.levelsByWarehouse(found.intoGroups(r -> r.get(2, UUID.class), r -> r.get(0, UUID.class)));
            for (var r : found) {
                var level = levels.get(r.get(2, UUID.class)).get(r.get(0, UUID.class));
                var missing = level.outgoing().subtract(level.onHand());
                if (missing.signum() > 0) sheet.row(0, card(r.get(0)), r.get(1), r.get(3), level.onHand(), level.outgoing(), missing, level.incoming());
            }
            return sheet.done();
        });
    }

    @Bean
    Report reorder() {
        return report("reorder", "What to buy", "Items that will fall below their lowest amount once every expected receipt and delivery has happened.", InventoryTypes.SEE, List.of(), a -> {
            var sheet = sheet(text("Item"), text("Warehouse"), text("Buy from"), number("Will be left"), number("Keep at least"), number("Get"));
            for (var s : stock.toReorder()) sheet.row(0, "/r/" + Catalogue.ITEM + "/" + s.item(), s.itemName(), s.warehouseName(), s.supplierName(), s.projected(), s.atLeast(), s.amount());
            return sheet.done();
        });
    }

    @Bean
    Report trace() {
        return report("trace", "Batch and serial trace", "Where a batch or serial number came from and who has it now.", InventoryTypes.REPORTS, List.of(Field.link("lot", "Batch or serial number", Inventory.LOT).asRequired()), a -> {
            var sheet = sheet(date("Date"), text("What"), text("Document"), text("With"), text("From"), text("To"), number("Amount"));
            for (var r : db.fetch("""
                    SELECT m.date, m.reason, m.source_number, c.name, f.name, t.name, m.quantity, m.source_type, m.source_id FROM inventory.move m LEFT JOIN contacts.contact c ON c.id = m.contact_id
                      LEFT JOIN inventory.location f ON f.id = m.from_id LEFT JOIN inventory.location t ON t.id = m.to_id WHERE m.lot_id = ?::uuid ORDER BY m.id""", a.link("lot"))) {
                sheet.row(0, source(r.get(7), r.get(8)), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
            }
            var left = db.fetchSingle("SELECT coalesce(sum(quantity), 0) FROM inventory.stock WHERE lot_id = ?::uuid", a.link("lot")).get(0, BigDecimal.class);
            return sheet.total("Still in stock", null, null, null, null, null, left).done();
        });
    }

    @Bean
    Report losses() {
        return report("losses", "Losses and differences", "What was damaged, lost, used or found, by reason.", InventoryTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Reason"), text("Item"), number("Change"), money("Value"));
            var total = ZERO;
            for (var r : db.fetch("SELECT m.reason, i.name, sum(" + SIGNED + "), sum(m.value), i.id FROM inventory.move m JOIN catalogue.item i ON i.id = m.item_id WHERE m.source_type IN ('" + Inventory.ADJUSTMENT + "', '" + Inventory.COUNT
                    + "') AND m.date BETWEEN ?::date AND ?::date GROUP BY m.reason, i.id ORDER BY m.reason, sum(m.value)", a.date("from"), a.date("to"))) {
                total = total.add(r.get(3, BigDecimal.class));
                sheet.row(0, card(r.get(4)), r.get(0), r.get(1), r.get(2), r.get(3));
            }
            return sheet.total("Total", null, null, total).done();
        });
    }

    @Bean
    Report pickList() {
        return report("pick_list", "Pick list", "What to fetch for deliveries with reserved goods, in the order you walk past it.", InventoryTypes.SEE, List.of(WAREHOUSE, Field.link("delivery", "Only this delivery", Inventory.DELIVERY)), a -> {
            var sheet = sheet(text("Place"), text("Item"), text("Code"), text("Batch or serial"), number("Take"), text("Unit"), text("For"), date("Day"));
            for (var r : db.fetch("""
                    SELECT p.name, i.name, i.code, b.number, r.quantity, u.symbol, c.name, d.date, d.id FROM inventory.reservation r JOIN inventory.delivery d ON d.id = r.delivery_id JOIN inventory.stock s ON s.id = r.stock_id
                      JOIN inventory.location p ON p.id = s.location_id JOIN catalogue.item i ON i.id = s.item_id JOIN catalogue.unit u ON u.id = i.unit_id JOIN contacts.contact c ON c.id = d.contact_id LEFT JOIN inventory.lot b ON b.id = s.lot_id
                     WHERE (?::uuid IS NULL OR d.warehouse_id = ?::uuid) AND (?::uuid IS NULL OR d.id = ?::uuid) ORDER BY d.urgent DESC, p.name, i.name, b.number""", a.link("warehouse"), a.link("warehouse"), a.link("delivery"), a.link("delivery"))) {
                sheet.row(0, source(Inventory.DELIVERY, r.get(8)), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7));
            }
            return sheet.done();
        });
    }

    /** What sells in the last 13 weeks goes on, changed by how the same weeks went a year ago. */
    @Bean
    Report stockForecast() {
        var days = java.math.MathContext.DECIMAL64;
        return report("forecast", "Stock forecast", "What to order now, from how fast items were delivered or used, the season, and how long new goods take to come.", InventoryTypes.REPORTS,
                List.of(Field.of("plan", "Order enough for this many days", Kind.WHOLE_NUMBER).startingWith("30"), Field.of("safety", "Extra days to be safe", Kind.WHOLE_NUMBER).startingWith("7"), Field.of("lead", "Days until new goods come, when not known", Kind.WHOLE_NUMBER).startingWith("14")), a -> {
            var sheet = sheet(text("Item"), number("Out each day"), number("Season"), number("On hand"), number("Coming"), number("Promised"), date("Lasts until"), number("Days to get it"), number("Keep at least"), number("Order now"));
            var today = companies.get().today();
            int plan = whole(a, "plan", 30), safety = whole(a, "safety", 7), other = whole(a, "lead", 14);
            var known = deliveryDays.orderedStream().findFirst().map(com.modulyard.catalogue.DeliveryDays::usual).orElse(java.util.Map.of());
            var moved = db.fetch("""
                    SELECT i.id, i.name, coalesce(sum(m.quantity) FILTER (WHERE m.date > d.day - 91), 0), coalesce(sum(m.quantity) FILTER (WHERE m.date > d.day - 456 AND m.date <= d.day - 365), 0), coalesce(sum(m.quantity) FILTER (WHERE m.date > d.day - 365 AND m.date <= d.day - 274), 0), d.day - min(m.date) + 1
                      FROM inventory.move m JOIN catalogue.item i ON i.id = m.item_id AND i.archived_at IS NULL, (SELECT ?::date AS day) d WHERE m.to_id IS NULL AND m.owner_contact_id IS NULL AND m.reason IN ('Delivered', 'Used in production') AND m.date <= d.day
                     GROUP BY i.id, d.day HAVING sum(m.quantity) FILTER (WHERE m.date > d.day - 91) > 0 ORDER BY i.name""", today);
            var levels = stock.levels(moved.getValues(0, UUID.class), null);
            for (var r : moved) {
                // An item that is new gets the pace of its own days, but never of less than two weeks.
                var pace = r.get(2, BigDecimal.class).divide(BigDecimal.valueOf(Math.clamp(r.get(5, Integer.class), 14, 91)), days);
                var before = r.get(3, BigDecimal.class);
                // A single odd month should not order ten times as much.
                var season = before.signum() == 0 || r.get(4, BigDecimal.class).signum() == 0 ? null : r.get(4, BigDecimal.class).divide(before, 2, java.math.RoundingMode.HALF_UP).max(new BigDecimal("0.25")).min(new BigDecimal("4"));
                var daily = season == null ? pace : pace.multiply(season);
                var level = levels.get(r.get(0, UUID.class));
                int lead = known.getOrDefault(r.get(0, java.util.UUID.class), other);
                var least = daily.multiply(BigDecimal.valueOf(lead + safety)).setScale(0, java.math.RoundingMode.CEILING);
                var get = least.add(daily.multiply(BigDecimal.valueOf(plan))).subtract(level.onHand().add(level.incoming()).subtract(level.outgoing())).setScale(0, java.math.RoundingMode.CEILING).max(ZERO);
                var left = level.onHand().max(ZERO).divide(daily, 0, java.math.RoundingMode.DOWN).min(BigDecimal.valueOf(3650)).intValue();
                sheet.row(0, card(r.get(0)), r.get(1), daily.setScale(2, java.math.RoundingMode.HALF_UP), season, level.onHand(), level.incoming(), level.outgoing(), today.plusDays(left), lead, least, get);
            }
            return sheet.note("Out each day is the average of the last 13 weeks times the season. The season compares the next 13 weeks of last year with the 13 weeks before them, and is empty without a year of history. A sale or an offer that is new this year is not known here.").done();
        });
    }

    private static int whole(Answers a, String name, int usual) {
        return a.values().get(name) instanceof Integer n ? Math.clamp(n, 0, 365) : usual;
    }

    /** The usual split: the items that make up the first 80% of the value, the next 15% and the rest. */
    @Bean
    Report stockGroups() {
        return report("abc", "Important items", "Items grouped by the value of what was delivered or used. A are the few that make up 80%, B the next 15% and C the rest. Count the important ones more often.", InventoryTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Item"), text("Group"), money("Value"), number("Share %"), date("Last counted"), date("Count again by"));
            var today = companies.get().today();
            var rows = db.fetch("""
                    SELECT i.id, i.name, x.value, (SELECT max(c.date) FROM inventory.stock_count c JOIN inventory.stock_count_line l ON l.parent_id = c.id WHERE l.item_id = i.id AND l.counted IS NOT NULL AND c.state = 'DONE')
                      FROM (SELECT item_id, -sum(value) AS value FROM inventory.move WHERE to_id IS NULL AND owner_contact_id IS NULL AND reason IN ('Delivered', 'Used in production') AND date BETWEEN ?::date AND ?::date GROUP BY item_id) x
                      JOIN catalogue.item i ON i.id = x.item_id WHERE x.value > 0 ORDER BY x.value DESC, i.name""", a.date("from"), a.date("to"));
            var total = rows.stream().map(r -> r.get(2, BigDecimal.class)).reduce(ZERO, BigDecimal::add);
            var before = ZERO;
            for (var r : rows) {
                var value = r.get(2, BigDecimal.class);
                // By what came before it, so the biggest item is always an A.
                var share = before.multiply(BigDecimal.valueOf(100)).divide(total, 4, java.math.RoundingMode.HALF_UP);
                var group = share.compareTo(BigDecimal.valueOf(80)) < 0 ? "A" : share.compareTo(BigDecimal.valueOf(95)) < 0 ? "B" : "C";
                var counted = r.get(3, LocalDate.class);
                var next = counted == null ? today : counted.plusMonths(switch (group) { case "A" -> 1; case "B" -> 3; default -> 12; });
                sheet.row(0, card(r.get(0)), r.get(1), group, value, value.multiply(BigDecimal.valueOf(100)).divide(total, 1, java.math.RoundingMode.HALF_UP), counted, next);
                before = before.add(value);
            }
            return sheet.total("Total", null, total, null, null, null).note("Count A items every month, B every three months and C every year.").done();
        });
    }
}
