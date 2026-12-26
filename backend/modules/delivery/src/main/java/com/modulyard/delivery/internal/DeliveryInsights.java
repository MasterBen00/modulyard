package com.modulyard.delivery.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.platform.insight.Figure.on;

import com.modulyard.delivery.Delivery;
import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class DeliveryInsights {

    private static final String NAMED = "SELECT j.number || ', ' || j.recipient || ': ' || to_char(j.date, 'FMDD Mon') || coalesce(', ' || j.failed_because, ''), j.id FROM delivery.job j WHERE j.archived_at IS NULL AND ";

    @Bean
    Insights deliveryFigures(DSLContext db) {
        return new Insights("delivery", List.of(
                new Watch("delivery.late", "Deliveries that are late", Watch.Kind.LATE, "The promised day has passed and the parcel has not arrived. Plan it again, or tell the customer.", DeliveryTypes.PLAN, day -> Watch.rows(db, Delivery.JOB, NAMED + "j.state IN ('NEW', 'PLANNED', 'OUT') AND j.date < ?::date ORDER BY j.date, j.id", day)),
                new Watch("delivery.failed", "Failed deliveries without a decision", Watch.Kind.CHECK, "The driver could not deliver. Decide whether to try again or to give it back to the sender.", DeliveryTypes.PLAN, day -> Watch.rows(db, Delivery.JOB, NAMED + "j.state = 'FAILED' AND j.date <= ?::date ORDER BY j.date, j.id", day)),
                new Watch("delivery.open_routes", "Routes that nobody finished", Watch.Kind.UNUSUAL, "The day has passed, but the route is still open. Ask the driver to finish it, or do it on the board.", DeliveryTypes.PLAN, day -> Watch.rows(db, Delivery.ROUTE,
                        "SELECT r.number || ', ' || d.name || ': ' || to_char(r.date, 'FMDD Mon'), r.id FROM delivery.route r JOIN delivery.driver d ON d.id = r.driver_id WHERE r.archived_at IS NULL AND r.state IN ('PLANNED', 'RUNNING') AND r.date < ?::date ORDER BY r.date, r.id", day)),
                new Watch("delivery.vehicle", "Vehicles with an open problem", Watch.Kind.CHECK, "A driver found it before leaving. Have it repaired, then press Problem is solved on the check.", DeliveryTypes.PLAN, day -> Watch.rows(db, Delivery.CHECK,
                        "SELECT c.name || ': ' || replace(c.problems, E'\\n', ', '), c.id FROM delivery.vehicle_check c WHERE c.archived_at IS NULL AND c.state = 'PROBLEM' AND ?::date IS NOT NULL ORDER BY c.checked_at, c.id", day)),
                new Watch("delivery.cash", "Drivers with cash from before today", Watch.Kind.UNPAID, "They collected it on an earlier day and still have it. Take it from them under Delivery, Driver cash.", DeliveryTypes.CASH, day -> Watch.rows(db, Delivery.DRIVER, """
                        SELECT d.name || ': ' || trim_scale(sum(CASE e.kind WHEN 'COLLECTED' THEN e.amount ELSE -e.amount END))::text, d.id FROM delivery.cash_entry e JOIN delivery.driver d ON d.id = e.driver_id
                         WHERE e.kind = 'HANDED_OVER' OR (e.at AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date < ?::date
                         GROUP BY d.id HAVING sum(CASE e.kind WHEN 'COLLECTED' THEN e.amount ELSE -e.amount END) > 0 ORDER BY d.name""", day))),
                List.of(
                        new Figure("delivery.done", "Deliveries finished", "Jobs that were promised for these days and are finished.", DeliveryTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/delivery.on_time?from={from}&to={to}",
                                between(db, "SELECT count(*) FROM delivery.job WHERE archived_at IS NULL AND state = 'DONE' AND date BETWEEN ?::date AND ?::date")),
                        new Figure("delivery.on_time", "Delivered on time %", "Of the finished jobs of these days, how many came before the promised time ended.", DeliveryTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/delivery.on_time?from={from}&to={to}",
                                between(db, "SELECT round(100.0 * count(*) FILTER (WHERE late_minutes = 0) / nullif(count(*), 0), 1) FROM delivery.job WHERE archived_at IS NULL AND state = 'DONE' AND date BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("delivery.failures", "Tries that did not work", "How often a driver was at the door and could not deliver.", DeliveryTypes.REPORTS, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/delivery.failed?from={from}&to={to}",
                                between(db, "SELECT count(*) FROM delivery.attempt a JOIN delivery.route r ON r.id = a.route_id WHERE a.result = 'FAILED' AND r.date BETWEEN ?::date AND ?::date")),
                        new Figure("delivery.held", "Cash with drivers", "Collected at the door and not handed over yet.", DeliveryTypes.REPORTS, Kind.MONEY, Better.LESS, true, "/reports/delivery.cash",
                                on(db, "SELECT coalesce(sum(CASE kind WHEN 'COLLECTED' THEN amount ELSE -amount END), 0) FROM delivery.cash_entry WHERE (at AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date <= ?::date"))),
                List.of(new Undo(Delivery.HANDOVER, r -> r.is("state", "DONE") ? Step.by("cancel", "Cancel it. The driver then has the cash again, and you can write down the right amount.") : Step.never("This was cancelled already.")),
                        new Undo(Delivery.JOB, r -> r.is("state", "DONE") ? Step.never("A finished delivery stays. For goods that come back, add a job of the kind Collect a return.") : r.is("state", "CANCELLED") ? Step.never("A cancelled job stays. Add a new one instead.") : null)),
                new Dashboard("Delivery", List.of(number("delivery.done"), number("delivery.on_time"), number("delivery.failures"), number("delivery.held"), trend("delivery.done", "BAR"), report("delivery.failed", "BAR", Map.of()))));
    }
}
