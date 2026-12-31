package com.modulyard.assets.internal;

import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Which parts maintenance will need, before a machine stands still for want of them. */
@Configuration
class SpareParts {

    private final DSLContext db;
    private final ObjectProvider<Goods> goods;
    private final Company.Current companies;

    SpareParts(DSLContext db, ObjectProvider<Goods> goods, Company.Current companies) {
        this.db = db;
        this.goods = goods;
        this.companies = companies;
    }

    @Bean
    Report assetsSpareParts() {
        return new Report("assets.spare_parts", "Spare parts to have ready", "Parts for open work orders, for planned maintenance, and for repairs as often as they were needed in the last 12 months.", AssetsTypes.REPORTS, List.of(Field.of("days", "Look ahead, days", Kind.WHOLE_NUMBER)), a -> {
            int days = a.values().get("days") instanceof Number n ? n.intValue() : 90;
            if (days < 1 || days > 730) throw Problem.invalidField("days", "Enter a number from 1 to 730.");
            var today = companies.get().today();
            var stock = goods.getIfAvailable();
            var sheet = sheet(text("Part"), text("Unit"), number("Open orders"), number("Planned maintenance"), number("Repairs, estimate"), number("Needed"), number("In stock"), number("On the way"), number("Missing"));
            // A plan that comes round several times in these days needs its parts each time. While its order is open, that order counts instead.
            var needs = db.fetch("""
                    WITH need AS (
                      SELECT p.item_id, p.quantity AS opened, 0::numeric AS planned, 0::numeric AS repairs FROM assets.work_part p JOIN assets.work_order w ON w.id = p.parent_id WHERE w.state IN ('OPEN', 'STARTED') AND w.archived_at IS NULL
                      UNION ALL
                      SELECT t.item_id, 0, t.quantity * (SELECT count(*) FROM generate_series(greatest(p.next_on, ?::date)::timestamp, ?::timestamp, make_interval(days => CASE p.every_unit WHEN 'DAY' THEN p.every WHEN 'WEEK' THEN p.every * 7 ELSE 0 END, months => CASE p.every_unit WHEN 'MONTH' THEN p.every WHEN 'YEAR' THEN p.every * 12 ELSE 0 END)) g
                               WHERE g > greatest(p.next_on, ?::date) OR NOT EXISTS (SELECT 1 FROM assets.work_order w WHERE w.plan_id = p.id AND w.state IN ('OPEN', 'STARTED') AND w.archived_at IS NULL)), 0
                        FROM assets.plan p JOIN assets.plan_part t ON t.parent_id = p.id JOIN assets.asset a ON a.id = p.asset_id WHERE p.archived_at IS NULL AND a.archived_at IS NULL AND a.state <> 'DISPOSED' AND p.due_by <> 'METER'
                      UNION ALL
                      SELECT p.item_id, 0, 0, sum(p.quantity) * ? / 365 FROM assets.work_part p JOIN assets.work_order w ON w.id = p.parent_id WHERE w.kind = 'REPAIR' AND w.state = 'DONE' AND w.archived_at IS NULL AND w.finished_on > ?::date - 365 GROUP BY p.item_id)
                    SELECT i.id, i.name, u.symbol, sum(n.opened), sum(n.planned), ceil(sum(n.repairs) * power(10, coalesce(u.decimals, 0))) / power(10, coalesce(u.decimals, 0)), i.kind = 'GOODS'
                      FROM need n JOIN catalogue.item i ON i.id = n.item_id JOIN catalogue.unit u ON u.id = i.unit_id GROUP BY i.id, i.name, u.symbol, u.decimals, i.kind HAVING sum(n.opened + n.planned + n.repairs) > 0 ORDER BY i.name, i.id LIMIT 2000""",
                    today, today.plusDays(days), today, days, today);
            var levels = stock == null ? Map.<UUID, com.modulyard.catalogue.Goods.Level>of() : stock.levels(needs.getValues(0, UUID.class), null);
            for (var r : needs) {
                var needed = r.get(3, BigDecimal.class).add(r.get(4, BigDecimal.class)).add(r.get(5, BigDecimal.class));
                var level = r.get(6, Boolean.class) ? levels.get(r.get(0, UUID.class)) : null;
                sheet.row(0, "/r/" + Catalogue.ITEM + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5, BigDecimal.class).stripTrailingZeros(), needed, level == null ? null : level.available(), level == null ? null : level.incoming(),
                        level == null ? null : needed.subtract(level.available()).subtract(level.incoming() == null ? BigDecimal.ZERO : level.incoming()).max(BigDecimal.ZERO));
            }
            return sheet.note("Maintenance that is only due by a meter is left out, as nobody knows the day. In stock is what is free to use in all warehouses.").done();
        });
    }

    /** What the plan says a round needs, as lines of its work order. */
    static List<Map<String, Object>> of(DSLContext db, UUID plan) {
        return db.fetch("SELECT item_id, quantity FROM assets.plan_part WHERE parent_id = ?::uuid ORDER BY position", plan).map(r -> new HashMap<String, Object>(Map.of("itemId", r.get(0, UUID.class), "quantity", r.get(1, BigDecimal.class))));
    }
}
