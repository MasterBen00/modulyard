package com.modulyard.manufacturing.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.manufacturing.Manufacturing;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ManufacturingReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE);
    private static final Field TO = Field.of("to", "To", Kind.DATE);
    private static final Field ITEM = Field.link("item", "Product", Catalogue.ITEM);
    private static final Field CENTRE = Field.link("centre", "Work centre", Manufacturing.CENTRE);

    private final DSLContext db;
    private final Company.Current companies;

    ManufacturingReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private static String link(Object order) { return order == null ? null : "/r/" + Manufacturing.ORDER + "/" + order; }

    static BigDecimal percent(BigDecimal part, BigDecimal of) { return of == null || of.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(of, 1, RoundingMode.HALF_UP); }

    @Bean
    Report productionProgress() {
        return new Report("manufacturing.progress", "Production progress", "Open production orders: how far they are, and how late. The order that is due first comes first.", ManufacturingTypes.REPORTS, List.of(ITEM, Field.of("late", "Only late orders", Kind.YES_NO)), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Order"), text("Product"), text("Status"), date("Start"), date("Due"), number("Days late"), number("Quantity"), number("Made"), number("Scrap"), number("Done %"), text("Now at"));
            for (var r : db.fetch("""
                    SELECT o.id, o.number, i.name, o.state, o.starts_on, o.due_on, o.quantity, o.made, o.scrapped, (SELECT string_agg(substr(w.name, length(o.number) + 3), ', ' ORDER BY w.step) FROM manufacturing.work_order w WHERE w.order_id = o.id AND w.state IN ('READY', 'DOING', 'PAUSED'))
                      FROM manufacturing.production_order o JOIN catalogue.item i ON i.id = o.item_id WHERE o.state IN ('PLANNED', 'RELEASED', 'DOING') AND o.archived_at IS NULL AND (?::uuid IS NULL OR o.item_id = ?::uuid) AND (NOT ? OR o.due_on < ?::date) ORDER BY o.due_on, o.number LIMIT 5000""", a.link("item"), a.link("item"), a.yes("late"), today)) {
                var due = r.get(5, LocalDate.class);
                sheet.row(0, link(r.get(0)), r.get(1), r.get(2), switch (r.get(3, String.class)) { case "PLANNED" -> "Planned"; case "RELEASED" -> "Released"; default -> "Being made"; }, r.get(4), due, due.isBefore(today) ? ChronoUnit.DAYS.between(due, today) : null, r.get(6), r.get(7), r.get(8),
                        percent(r.get(7, BigDecimal.class).add(r.get(8, BigDecimal.class)), r.get(6, BigDecimal.class)), r.get(9));
            }
            return sheet.done();
        });
    }

    @Bean
    Report productionOutput() {
        return new Report("manufacturing.output", "Output and scrap", "What was made and what went wrong, for each product. Pieces to rework count when they are made again.", ManufacturingTypes.REPORTS, List.of(FROM, TO, ITEM), a -> {
            var sheet = sheet(text("Product"), text("Unit"), number("Made"), number("Scrap"), number("Scrap %"), money("Cost of products"), money("Cost of scrap"));
            BigDecimal made = BigDecimal.ZERO, lost = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT i.name, u.symbol, sum(x.good), sum(x.bad), sum(x.good_value), sum(x.bad_value), i.id FROM (
                        SELECT o.item_id, p.quantity AS good, 0 AS bad, p.value AS good_value, 0 AS bad_value FROM manufacturing.output p JOIN manufacturing.production_order o ON o.id = p.order_id WHERE p.date BETWEEN ?::date AND ?::date
                        UNION ALL SELECT o.item_id, 0, s.quantity, 0, s.value FROM manufacturing.scrap s JOIN manufacturing.production_order o ON o.id = s.order_id WHERE s.date BETWEEN ?::date AND ?::date) x
                      JOIN catalogue.item i ON i.id = x.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE (?::uuid IS NULL OR i.id = ?::uuid) GROUP BY i.id, u.symbol ORDER BY 5 DESC, i.name""", a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.link("item"), a.link("item"))) {
                var good = r.get(2, BigDecimal.class);
                var bad = r.get(3, BigDecimal.class);
                sheet.row(0, "/r/" + Catalogue.ITEM + "/" + r.get(6), r.get(0), r.get(1), good, bad, percent(bad, good.add(bad)), r.get(4), r.get(5));
                made = made.add(r.get(4, BigDecimal.class));
                lost = lost.add(r.get(5, BigDecimal.class));
            }
            return sheet.total("Together", null, null, null, null, made, lost).done();
        });
    }

    @Bean
    Report productionScrap() {
        return new Report("manufacturing.scrap", "Why things went wrong", "Scrap in production and goods thrown away after a check, by reason.", ManufacturingTypes.REPORTS, List.of(FROM, TO, ITEM, Field.choice("by", "Add up by", "REASON", "Reason", "STEP", "Work centre", "ITEM", "Product").startingWith("REASON")), a -> {
            var by = a.text("by") == null ? "REASON" : a.text("by");
            var name = switch (by) { case "STEP" -> "coalesce(c.name, 'No work centre')"; case "ITEM" -> "i.name"; default -> "coalesce(r.name, 'No reason chosen')"; };
            var sheet = sheet(text(switch (by) { case "STEP" -> "Work centre"; case "ITEM" -> "Product"; default -> "Reason"; }), number("Times"), number("Pieces"), text("Latest notes"));
            for (var r : db.fetch("SELECT " + name + ", count(*), sum(x.quantity), array_agg(DISTINCT x.note) FILTER (WHERE x.note <> '') " + """
                      FROM (SELECT s.quantity, s.reason_id, s.note, s.date, o.item_id, w.centre_id FROM manufacturing.scrap s JOIN manufacturing.production_order o ON o.id = s.order_id LEFT JOIN manufacturing.work_order w ON w.id = s.work_order_id WHERE s.quantity > 0
                            UNION ALL SELECT q.scrapped, q.reason_id, q.note, q.decided_on, q.item_id, NULL FROM manufacturing.quality_check q WHERE q.state = 'DONE' AND q.moment <> 'STEP' AND q.scrapped > 0) x
                      JOIN catalogue.item i ON i.id = x.item_id LEFT JOIN manufacturing.scrap_reason r ON r.id = x.reason_id LEFT JOIN manufacturing.work_centre c ON c.id = x.centre_id
                     WHERE x.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR x.item_id = ?::uuid) GROUP BY 1 ORDER BY 3 DESC, 1""", a.date("from"), a.date("to"), a.link("item"), a.link("item"))) {
                var notes = r.get(3, String[].class);
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), notes == null ? null : String.join("; ", java.util.Arrays.stream(notes).limit(3).toList()));
            }
            return sheet.done();
        });
    }

    @Bean
    Report productionCosts() {
        return new Report("manufacturing.costs", "Planned and real cost", "Finished orders: what they should have cost, and what they did. The plan counts for the pieces that were really made.", ManufacturingTypes.COSTS, List.of(FROM, TO, ITEM), a -> {
            var sheet = sheet(text("Order"), text("Product"), date("Finished"), number("Made"), number("Scrap"), money("Planned cost"), money("Materials"), money("Labour"), money("Machines and outside work"), money("Overhead"), money("Real cost"), money("Difference"), money("Cost of one"));
            BigDecimal plan = BigDecimal.ZERO, real = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT o.id, o.number, i.name, o.done_on, o.made, o.scrapped, (o.planned_materials + o.planned_work + o.planned_overhead) * o.made / o.quantity, c.materials, c.labour, c.machine + c.outside, c.overhead, c.finished FROM manufacturing.production_order o JOIN catalogue.item i ON i.id = o.item_id JOIN manufacturing.order_cost c ON c.order_id = o.id
                     WHERE o.state = 'DONE' AND o.done_on BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR o.item_id = ?::uuid) ORDER BY o.done_on, o.number LIMIT 5000""", a.date("from"), a.date("to"), a.link("item"), a.link("item"))) {
                var planned = r.get(6, BigDecimal.class).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
                var cost = r.get(7, BigDecimal.class).add(r.get(8, BigDecimal.class)).add(r.get(9, BigDecimal.class)).add(r.get(10, BigDecimal.class));
                var made = r.get(4, BigDecimal.class);
                sheet.row(0, link(r.get(0)), r.get(1), r.get(2), r.get(3), made, r.get(5), planned, r.get(7), r.get(8), r.get(9), r.get(10), cost, cost.subtract(planned), made.signum() == 0 ? null : r.get(11, BigDecimal.class).divide(made, 4, RoundingMode.HALF_UP));
                plan = plan.add(planned);
                real = real.add(cost);
            }
            return sheet.total("Together", null, null, null, null, plan, null, null, null, null, real, real.subtract(plan), null).done();
        });
    }

    @Bean
    Report piecePay() {
        return new Report("manufacturing.pieces", "Piece pay", "What each person did with bundles, and what that pays before anything is taken off. Enter it as an extra on the payslip.", ManufacturingTypes.COSTS, List.of(FROM, TO, Field.link("person", "Person", Field.MEMBER)), a -> {
            var sheet = sheet(text("Person"), text("Work"), number("Bundles"), number("Good"), number("Went wrong"), number("Wrong %"), money("Pay"));
            var all = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT u.name, substr(w.name, length(o.number) + 3), count(*), sum(b.good), sum(b.lost), sum(b.pay) FROM manufacturing.bundle_work b JOIN manufacturing.work_order w ON w.id = b.work_id JOIN manufacturing.production_order o ON o.id = w.order_id JOIN platform.app_user u ON u.id = b.person_id
                     WHERE b.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR u.id = ?::uuid) GROUP BY u.id, u.name, 2 ORDER BY u.name, 2""", a.date("from"), a.date("to"), a.link("person"), a.link("person"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), percent(r.get(4, BigDecimal.class), r.get(3, BigDecimal.class).add(r.get(4, BigDecimal.class))), r.get(5));
                all = all.add(r.get(5, BigDecimal.class));
            }
            return sheet.total("Together", null, null, null, null, null, all).done();
        });
    }

    @Bean
    Report productionOutside() {
        return new Report("manufacturing.outside", "Outside work", "What other companies did on our products: how much came back good, how much was lost, and how late it was.", ManufacturingTypes.REPORTS, List.of(FROM, TO, Field.link("supplier", "Done by", com.modulyard.contacts.Contacts.CONTACT)), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Done by"), text("Work"), number("Times"), number("Sent"), number("Back and good"), number("Lost or bad"), number("Lost %"), number("Still there"), number("Days late, on average"));
            for (var r : db.fetch("""
                    SELECT p.name, x.work, count(*), sum(x.quantity), sum(x.good), sum(x.lost), sum(CASE WHEN x.state = 'SENT' THEN x.quantity - x.good - x.lost ELSE 0 END), round(avg(greatest(coalesce(x.back_on, ?::date) - x.due_on, 0)), 1), p.id
                      FROM manufacturing.outside x JOIN contacts.contact p ON p.id = x.supplier_id WHERE x.sent_on BETWEEN ?::date AND ?::date AND x.archived_at IS NULL AND (?::uuid IS NULL OR p.id = ?::uuid) GROUP BY p.id, x.work ORDER BY p.name, x.work""", today, a.date("from"), a.date("to"), a.link("supplier"), a.link("supplier")))
                sheet.row(0, "/r/" + com.modulyard.contacts.Contacts.CONTACT + "/" + r.get(8), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), percent(r.get(5, BigDecimal.class), r.get(4, BigDecimal.class).add(r.get(5, BigDecimal.class))), r.get(6), r.get(7));
            return sheet.done();
        });
    }

    @Bean
    Report productionUnfinished() {
        return new Report("manufacturing.unfinished", "Unfinished work", "What was put into open orders and has not come out yet. Together it equals the account \"Work in progress\".", ManufacturingTypes.COSTS, List.of(), a -> {
            var sheet = sheet(text("Order"), text("Product"), date("Due"), money("Put in"), money("Came out"), money("Unfinished"));
            var total = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT o.id, o.number, i.name, o.due_on, c.unfinished + c.finished + c.scrap, c.finished + c.scrap, c.unfinished FROM manufacturing.production_order o JOIN catalogue.item i ON i.id = o.item_id JOIN manufacturing.order_cost c ON c.order_id = o.id
                     WHERE o.state = 'DOING' ORDER BY c.unfinished DESC, o.number LIMIT 5000""")) {
                sheet.row(0, link(r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
                total = total.add(r.get(6, BigDecimal.class));
            }
            return sheet.total("Together", null, null, null, null, total).done();
        });
    }

    @Bean
    Report productionTrace() {
        return new Report("manufacturing.trace", "Follow a batch", "Enter a batch or serial number. You see what it was made of, and which products it went into.", ManufacturingTypes.REPORTS, List.of(Field.text("number", "Batch or serial number")), a -> {
            var sheet = sheet(text("Order"), date("Day"), text("Material"), text("Its number"), number("Quantity"), text("Went into"), text("Product numbers"));
            var number = a.text("number") == null ? "" : a.text("number").strip();
            if (number.isEmpty()) return sheet.note("Enter a number first.").done();
            // A material taken for exactly one report belongs to those products. Otherwise it can be in any product of the order.
            for (var r : db.fetch("""
                    SELECT o.id, o.number, min(g.date), m.name, g.lot_number, sum(g.quantity), i.name, coalesce(p.lots, (SELECT array_agg(DISTINCT l ORDER BY l) FROM manufacturing.output q, unnest(q.lots) l WHERE q.order_id = o.id))
                      FROM manufacturing.issue g JOIN manufacturing.production_order o ON o.id = g.order_id JOIN catalogue.item m ON m.id = g.item_id JOIN catalogue.item i ON i.id = o.item_id LEFT JOIN manufacturing.output p ON p.id = g.output_id
                     WHERE lower(g.lot_number) = lower(?) OR (p.id IS NOT NULL AND EXISTS (SELECT 1 FROM unnest(p.lots) l WHERE lower(l) = lower(?)))
                        OR (p.id IS NULL AND EXISTS (SELECT 1 FROM manufacturing.output q, unnest(q.lots) l WHERE q.order_id = o.id AND lower(l) = lower(?)))
                     GROUP BY o.id, m.name, g.lot_number, i.name, p.lots HAVING sum(g.quantity) > 0 ORDER BY 3, o.number, m.name, g.lot_number LIMIT 5000""", number, number, number)) {
                var lots = r.get(7, String[].class);
                sheet.row(0, link(r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), lots == null ? null : String.join(", ", lots));
            }
            return sheet.done();
        });
    }

    @Bean
    Report productionTime() {
        return new Report("manufacturing.time", "Planned and real time", "Minutes at each work centre: what the steps should have taken for what was reported, and what people recorded.", ManufacturingTypes.REPORTS, List.of(FROM, TO, CENTRE), a -> {
            var sheet = sheet(text("Work centre"), text("Step"), number("Pieces"), number("Planned minutes"), number("Recorded minutes"), number("Real against plan %"));
            for (var r : db.fetch("""
                    SELECT coalesce(c.name, 'No work centre'), substr(w.name, length(o.number) + 3), sum(w.good + w.scrapped), sum(w.setup_minutes + w.run_minutes * (w.good + w.scrapped)), sum(t.minutes) FROM manufacturing.work_order w JOIN manufacturing.production_order o ON o.id = w.order_id LEFT JOIN manufacturing.work_centre c ON c.id = w.centre_id
                      CROSS JOIN LATERAL (SELECT sum(k.minutes) AS minutes FROM manufacturing.work_cost k WHERE k.work_order_id = w.id AND k.kind = 'LABOUR' AND NOT k.planned AND k.date BETWEEN ?::date AND ?::date) t
                     WHERE t.minutes IS NOT NULL AND (?::uuid IS NULL OR w.centre_id = ?::uuid) GROUP BY 1, 2 ORDER BY 1, 2""", a.date("from"), a.date("to"), a.link("centre"), a.link("centre"))) {
                var planned = r.get(3, BigDecimal.class).setScale(1, RoundingMode.HALF_UP);
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), planned, r.get(4), percent(r.get(4, BigDecimal.class), planned));
            }
            return sheet.note("Only steps where somebody recorded time are in this report.").done();
        });
    }
}
