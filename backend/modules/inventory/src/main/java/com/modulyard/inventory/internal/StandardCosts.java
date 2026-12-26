package com.modulyard.inventory.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** What goods should cost, next to what they really cost. The stock value and the books always keep the real cost. */
@Configuration
class StandardCosts {

    static final String STANDARD = "inventory.standard_cost";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final DSLContext db;
    private final Company.Current companies;

    StandardCosts(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Bean
    RecordType standardCost() {
        return RecordType.forSetUp(STANDARD, "Standard cost", "Standard costs", STANDARD, "name", Field.text("name", "Item").asReadOnly().searchable(), Field.link("itemId", "Item", Catalogue.ITEM).choosingFrom("kind=GOODS").asRequired().hiddenInList(),
                Field.of("cost", "Cost of one, in the item's own unit", Kind.DECIMAL).asRequired(), Field.of("fromDate", "From", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("note", "Why", Kind.LONG_TEXT).hiddenInList()).sortedBy("-fromDate")
                .beforeSave(d -> {
                    if (d.get("itemId") == null || d.get("fromDate") == null) return;
                    d.set("name", db.fetchSingle("SELECT name FROM catalogue.item WHERE id = ?::uuid", d.get("itemId")).get(0, String.class));
                    if (d.get("cost") != null && d.number("cost").signum() < 0) d.problem("cost", "Enter 0 or more.");
                    if (db.fetchOne("SELECT 1 FROM inventory.standard_cost WHERE item_id = ?::uuid AND from_date = ?::date AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.get("itemId"), d.get("fromDate"), d.isNew() ? null : d.before().id()) != null)
                        d.problem("fromDate", "This item has a standard cost from this day already.");
                });
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal of) { return of.signum() == 0 ? null : part.multiply(HUNDRED).divide(of, 1, RoundingMode.HALF_UP); }
    private static BigDecimal each(BigDecimal value, BigDecimal quantity) { return quantity.signum() == 0 ? null : value.divide(quantity, 4, RoundingMode.HALF_UP); }

    @Bean
    Report costDifferences() {
        return new Report("inventory.cost_differences", "Differences from standard cost", "What was bought or made, at its real cost and at the standard cost of that day. The largest differences come first.", InventoryTypes.REPORTS,
                List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
            var sheet = sheet(text("Item"), text("How it came"), number("Quantity"), number("Real cost of one"), number("Standard cost of one"), money("Difference"), number("In percent"));
            // Costs that were added or corrected later have no quantity of their own, so they count on top of the goods.
            for (var r : db.fetch("""
                    WITH came AS (
                        SELECT m.item_id, CASE WHEN m.source_type = 'manufacturing.order' THEN 'Made' ELSE 'Bought' END AS how, m.quantity, m.value,
                               (SELECT s.cost FROM inventory.standard_cost s WHERE s.item_id = m.item_id AND s.from_date <= m.date AND s.archived_at IS NULL ORDER BY s.from_date DESC LIMIT 1) AS standard
                          FROM inventory.move m WHERE m.owner_contact_id IS NULL AND m.date BETWEEN coalesce(?::date, '-infinity') AND coalesce(?::date, 'infinity')
                           AND ((m.source_type = 'inventory.receipt' AND m.from_id IS NULL AND m.reason <> 'Opening stock') OR m.source_type = 'inventory.landed_cost' OR (m.source_type = 'manufacturing.order' AND m.reason IN ('Made', 'Cost corrected'))))
                    SELECT i.name, c.how, sum(c.quantity), sum(c.value), sum(c.quantity * c.standard), i.id FROM came c JOIN catalogue.item i ON i.id = c.item_id WHERE c.standard IS NOT NULL
                     GROUP BY i.id, i.name, c.how HAVING sum(c.quantity) <> 0 ORDER BY abs(sum(c.value) - sum(c.quantity * c.standard)) DESC, i.name LIMIT 2000""", a.date("from"), a.date("to"))) {
                BigDecimal quantity = r.get(2, BigDecimal.class), real = r.get(3, BigDecimal.class), standard = r.get(4, BigDecimal.class);
                sheet.row(0, "/reports/inventory.stock_card?item=" + r.get(5), r.get(0), r.get(1), quantity, each(real, quantity), each(standard, quantity), real.subtract(standard), percent(real.subtract(standard), standard));
            }
            sheet.note("More than 0 means it cost more than it should. Items without a standard cost are left out, and so are extra costs that were entered after the goods had left.");
            return sheet.done();
        });
    }

    @Bean
    Report standardValue() {
        return new Report("inventory.standard_value", "Stock at standard cost", "What our stock is worth in the books, and what it would be worth at today's standard cost.", InventoryTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Item"), number("On hand"), number("Real cost of one"), number("Standard cost of one"), date("Standard since"), money("In the books"), money("At standard"), money("Difference"));
            for (var r : db.fetch("""
                    SELECT i.name, v.quantity, v.value, s.cost, s.from_date, i.id FROM inventory.item_value v JOIN catalogue.item i ON i.id = v.item_id
                      LEFT JOIN LATERAL (SELECT cost, from_date FROM inventory.standard_cost s WHERE s.item_id = i.id AND s.from_date <= ?::date AND s.archived_at IS NULL ORDER BY s.from_date DESC LIMIT 1) s ON true
                     WHERE v.quantity > 0 ORDER BY i.name LIMIT 5000""", companies.get().today())) {
                BigDecimal quantity = r.get(1, BigDecimal.class), value = r.get(2, BigDecimal.class), cost = r.get(3, BigDecimal.class);
                var standard = cost == null ? null : quantity.multiply(cost);
                sheet.row(0, "/reports/inventory.stock_card?item=" + r.get(5), r.get(0), quantity, each(value, quantity), cost, r.get(4, LocalDate.class), value, standard, standard == null ? null : value.subtract(standard));
            }
            return sheet.done();
        });
    }

    @RestController
    static class Web {

        record Made(int made) {}
        private final DSLContext db;
        private final Records records;
        private final Company.Current companies;

        Web(DSLContext db, Records records, Company.Current companies) {
            this.db = db;
            this.records = records;
            this.companies = companies;
        }

        /** Takes what goods cost now as the standard from today on. Items that got one today stay as they are. */
        @PostMapping("/api/inventory/standard-costs/from-today")
        @Transactional
        public Made fromToday() {
            Actor.current().require(STANDARD + ".create");
            Actor.current().require(InventoryTypes.REPORTS);
            var today = companies.get().today();
            var rows = db.fetch("""
                    SELECT v.item_id, round(v.value / v.quantity, 4) FROM inventory.item_value v JOIN catalogue.item i ON i.id = v.item_id
                     WHERE v.quantity > 0 AND v.value >= 0 AND i.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM inventory.standard_cost s WHERE s.item_id = v.item_id AND s.from_date = ?::date AND s.archived_at IS NULL)
                       AND round(v.value / v.quantity, 4) IS DISTINCT FROM (SELECT s.cost FROM inventory.standard_cost s WHERE s.item_id = v.item_id AND s.from_date < ?::date AND s.archived_at IS NULL ORDER BY s.from_date DESC LIMIT 1) LIMIT 5000""", today, today);
            for (var r : rows) records.create(STANDARD, Map.of("itemId", r.get(0, UUID.class), "cost", r.get(1, BigDecimal.class), "fromDate", today, "note", "Taken from what it cost on this day."));
            return new Made(rows.size());
        }
    }
}
