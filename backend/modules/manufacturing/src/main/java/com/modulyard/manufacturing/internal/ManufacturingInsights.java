package com.modulyard.manufacturing.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.manufacturing.Manufacturing;
import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.insight.Watch.Finding;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ManufacturingInsights {

    @Bean
    Insights productionInsights(DSLContext db, Schedule schedule) {
        return new Insights("manufacturing", List.of(
                new Watch("manufacturing.late", "Late production orders", Watch.Kind.LATE, "They should be finished by now. Look where they stand, or give them a new day.", Manufacturing.ORDER + ".view", day -> Watch.rows(db, Manufacturing.ORDER, """
                        SELECT o.number || ', ' || i.name || ': ' || trim_scale(o.quantity - o.made - o.scrapped) || ' to make', o.id FROM manufacturing.production_order o JOIN catalogue.item i ON i.id = o.item_id WHERE o.state IN ('PLANNED', 'RELEASED', 'DOING') AND o.archived_at IS NULL AND o.due_on < ?::date AND o.made + o.scrapped < o.quantity ORDER BY o.due_on, o.number""", day)),
                new Watch("manufacturing.promises", "Customer orders that will be late", Watch.Kind.LATE, "Stock, purchases and planned production do not bring the goods in time. Change the schedule, make more, or tell the customer.", ManufacturingTypes.RUN, day -> schedule.now().late().stream().limit(200)
                        .map(p -> new Finding(p.order() + ", " + p.name() + ": " + (p.expectedOn() == null ? "nothing planned" : p.daysLate() + (p.daysLate() == 1 ? " day" : " days") + " late"), "/manufacturing/schedule")).toList()),
                new Watch("manufacturing.outside", "Outside work that is late", Watch.Kind.LATE, "Another company should have sent this back by now. Ask where it is.", Manufacturing.OUTSIDE + ".view", day -> Watch.rows(db, Manufacturing.OUTSIDE,
                        "SELECT x.number || ', ' || p.name || ': ' || x.work, x.id FROM manufacturing.outside x JOIN contacts.contact p ON p.id = x.supplier_id WHERE x.state = 'SENT' AND x.due_on < ?::date AND x.archived_at IS NULL ORDER BY x.due_on, x.id", day)),
                new Watch("manufacturing.missing", "Orders that miss materials", Watch.Kind.LOW, "They are released, but something they need is not in stock. Buy or make it.", Manufacturing.ORDER + ".view", day -> Watch.rows(db, Manufacturing.ORDER, """
                        SELECT o.number || ': ' || string_agg(i.name, ', ' ORDER BY m.position), o.id FROM manufacturing.production_order o JOIN manufacturing.order_material m ON m.parent_id = o.id JOIN catalogue.item i ON i.id = m.item_id
                         WHERE o.state IN ('RELEASED', 'DOING') AND m.quantity - m.used > (SELECT coalesce(sum(r.quantity), 0) FROM inventory.reservation r WHERE r.line_id = m.id) GROUP BY o.id ORDER BY o.due_on, o.number""")),
                new Watch("manufacturing.checks", "Goods that wait for a check", Watch.Kind.LATE, "Nobody can sell or use them before somebody decides.", Manufacturing.CHECK + ".view", day -> Watch.rows(db, Manufacturing.CHECK, """
                        SELECT q.number || ', ' || i.name || ': ' || trim_scale(q.quantity), q.id FROM manufacturing.quality_check q JOIN catalogue.item i ON i.id = q.item_id WHERE q.state = 'WAITING' ORDER BY q.id""")),
                new Watch("manufacturing.close", "Orders to finish", Watch.Kind.CHECK, "Everything is made. Finish the order, so the products get their real cost and materials that were kept become free.", ManufacturingTypes.RUN, day -> Watch.rows(db, Manufacturing.ORDER, """
                        SELECT o.number || ', ' || i.name, o.id FROM manufacturing.production_order o JOIN catalogue.item i ON i.id = o.item_id WHERE o.state = 'DOING' AND o.made + o.scrapped = o.quantity ORDER BY o.number""")),
                new Watch("manufacturing.gauges", "Measuring tools to check", Watch.Kind.LATE, "Their check is due within 30 days, or they are not usable. Quality checks that need them wait.", com.modulyard.manufacturing.Manufacturing.GAUGE + ".view", day -> Watch.rows(db, com.modulyard.manufacturing.Manufacturing.GAUGE, """
                        SELECT name || CASE state WHEN 'GOOD' THEN ', before ' || due_on WHEN 'NEW' THEN ', never checked' ELSE ', not usable' END, id FROM manufacturing.gauge WHERE archived_at IS NULL AND (state <> 'GOOD' OR due_on <= ?::date + 30) ORDER BY due_on NULLS FIRST, id""", day)),
                new Watch("manufacturing.stopped", "Machines that stand still", Watch.Kind.LATE, "Nobody wrote that they run again.", com.modulyard.manufacturing.Manufacturing.STOP + ".view", day -> Watch.rows(db, com.modulyard.manufacturing.Manufacturing.STOP,
                        "SELECT name, id FROM manufacturing.stop WHERE ended_at IS NULL AND archived_at IS NULL ORDER BY started_at, id", new Object[0])),
                new Watch("manufacturing.problem_actions", "Late work on problem reports", Watch.Kind.LATE, "Somebody promised this so the problem does not come back, and the day has passed.", com.modulyard.manufacturing.Manufacturing.PROBLEM + ".view", day -> Watch.rows(db, com.modulyard.manufacturing.Manufacturing.PROBLEM,
                        "SELECT p.number || ': ' || a.what, p.id FROM manufacturing.problem p JOIN manufacturing.problem_action a ON a.parent_id = p.id WHERE p.state = 'OPEN' AND p.archived_at IS NULL AND NOT a.done AND a.until_on < ?::date ORDER BY a.until_on, p.id", day)),
                new Watch("manufacturing.running", "Work that nobody paused", Watch.Kind.UNUSUAL, "The clock has run for more than 12 hours, and that makes the order more expensive. Pause it.", ManufacturingTypes.RUN, day -> Watch.rows(db, Manufacturing.WORK, """
                        SELECT u.name || ', ' || w.name, w.id FROM manufacturing.work_time t JOIN manufacturing.work_order w ON w.id = t.work_order_id JOIN platform.app_user u ON u.id = t.user_id WHERE t.ended_at IS NULL AND t.started_at < now() - interval '12 hours' ORDER BY t.started_at""")),
                new Watch("manufacturing.books", "Unfinished work differs from the books", Watch.Kind.CHECK, "Someone made an entry by hand on the account for work in progress. Reverse it.", ManufacturingTypes.COSTS, day -> db.fetch("""
                        SELECT b.booked, w.value FROM (SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) AS booked, count(*) AS lines FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id JOIN accounting.account a ON a.id = l.account_id WHERE e.state = 'POSTED' AND a.role = 'WORK_IN_PROGRESS') b,
                               (SELECT coalesce(sum(unfinished), 0) AS value FROM manufacturing.order_cost) w WHERE b.lines > 0 AND b.booked <> w.value""").map(r -> new Finding("Books: " + r.get(0) + ", unfinished work: " + r.get(1), "/reports/manufacturing.unfinished")))),
                List.of(
                        new Figure("manufacturing.value", "Value of products made", "What the products that came out of production cost.", ManufacturingTypes.COSTS, Kind.MONEY, Better.MORE, false, "/reports/manufacturing.output?from={from}&to={to}", between(db, "SELECT sum(value) FROM manufacturing.output WHERE date BETWEEN ?::date AND ?::date")),
                        new Figure("manufacturing.scrap", "Cost of scrap", "What was put into pieces that went wrong.", ManufacturingTypes.COSTS, Kind.MONEY, Better.LESS, false, "/reports/manufacturing.scrap?from={from}&to={to}", between(db, "SELECT sum(value) FROM manufacturing.scrap WHERE date BETWEEN ?::date AND ?::date")),
                        new Figure("manufacturing.on_time", "Orders finished on time %", "Orders finished in these days, on or before the day they were due.", ManufacturingTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/manufacturing.costs?from={from}&to={to}",
                                between(db, "SELECT round(100.0 * count(*) FILTER (WHERE done_on <= due_on) / nullif(count(*), 0), 1) FROM manufacturing.production_order WHERE state = 'DONE' AND done_on BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(Manufacturing.ORDER, r -> switch (r.text("state")) {
                            case "RELEASED" -> Step.by("cancel", "The order is cancelled. Nothing was taken yet.", "Materials kept for it are free again");
                            case "DOING" -> Step.never("Work has started. Put materials back that you do not need, then finish the order with what was made.");
                            case "DONE" -> Step.never("The products are in stock. Correct the amount with a stock adjustment.");
                            default -> null;
                        }),
                        new Undo(Manufacturing.CHECK, r -> r.is("state", "DONE") ? Step.never("The goods have moved on. Put them aside with a new check to look again.") : null)),
                new Dashboard("Production", List.of(number("manufacturing.value"), number("manufacturing.scrap"), number("manufacturing.on_time"), trend("manufacturing.value", "BAR"), report("manufacturing.progress", "TABLE", Map.of()), report("manufacturing.output", "TABLE", Map.of()), report("manufacturing.scrap", "TABLE", Map.of()))));
    }
}
