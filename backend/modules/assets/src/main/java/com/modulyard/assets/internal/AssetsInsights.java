package com.modulyard.assets.internal;

import static com.modulyard.assets.Assets.*;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AssetsInsights {

    @Bean
    Insights assetsFigures(DSLContext db) {
        return new Insights("assets", List.of(
                new Watch("assets.overdue", "Overdue maintenance", Watch.Kind.LATE, "The work order is past its day. Finish it, or give it to someone who can.", WORK_ORDER + ".view", day -> Watch.rows(db, WORK_ORDER,
                        "SELECT w.number || ', ' || w.title || ', ' || a.name || ', due ' || to_char(w.due_on, 'FMDD Mon'), w.id FROM assets.work_order w JOIN assets.asset a ON a.id = w.asset_id WHERE w.state IN ('OPEN', 'STARTED') AND w.archived_at IS NULL AND w.due_on < ?::date ORDER BY w.due_on, w.id", day)),
                new Watch("assets.nobody", "Breakdowns nobody took", Watch.Kind.LATE, "Someone reported this and nobody has answered yet. Open it and take it, or make a work order.", Orders.HANDLE, day -> Watch.rows(db, REQUEST,
                        "SELECT r.number || ', ' || r.title || ', ' || a.name, r.id FROM assets.request r JOIN assets.asset a ON a.id = r.asset_id WHERE r.state = 'NEW' AND r.archived_at IS NULL ORDER BY array_position(ARRAY['URGENT', 'HIGH', 'NORMAL', 'LOW'], r.priority), r.reported_at, r.id")),
                new Watch("assets.warranty", "Warranty ends soon", Watch.Kind.UNUSUAL, "The warranty ends within 30 days. Check the asset now, while the supplier still repairs it.", ASSET + ".view", day -> Watch.rows(db, ASSET,
                        "SELECT number || ', ' || name || ', until ' || to_char(warranty_until, 'FMDD Mon'), id FROM assets.asset WHERE warranty_until BETWEEN ?::date AND ?::date + 30 AND state <> 'DISPOSED' AND archived_at IS NULL ORDER BY warranty_until, id", day, day)),
                new Watch("assets.permits_open", "Work permits that ran out and were not closed", Watch.Kind.LATE, "Look whether the work is over and the place is safe.", Permits.PERMIT + ".view", day -> Watch.rows(db, Permits.PERMIT,
                        "SELECT name, id FROM assets.permit WHERE state = 'APPROVED' AND archived_at IS NULL AND ends_at < ?::date ORDER BY ends_at, id", day)),
                new Watch("assets.papers", "Vehicle papers that run out", Watch.Kind.LATE, "Renew them before the vehicle goes out without them.", VEHICLE + ".view", day -> Watch.rows(db, VEHICLE, """
                        SELECT x.name || ': ' || x.what || ' until ' || x.until_on, x.id FROM (SELECT v.id, v.name, CASE p.kind WHEN 'REGISTRATION' THEN 'registration' WHEN 'FITNESS' THEN 'fitness check' WHEN 'TAX' THEN 'road tax' WHEN 'INSURANCE' THEN 'insurance' WHEN 'ROUTE' THEN 'route permit' ELSE coalesce(p.note, 'paper') END AS what, p.until_on, p.remind_days
                                 FROM assets.vehicle v JOIN assets.vehicle_paper p ON p.parent_id = v.id WHERE v.archived_at IS NULL UNION ALL SELECT id, name, 'licence of the driver', licence_until, 30 FROM assets.vehicle WHERE archived_at IS NULL AND licence_until IS NOT NULL) x
                         WHERE x.until_on - x.remind_days <= ?::date ORDER BY x.until_on, x.name""", day)),
                new Watch("assets.fines", "Fines to pay or answer", Watch.Kind.LATE, "The last day is near or has passed.", INCIDENT + ".view", day -> Watch.rows(db, INCIDENT,
                        "SELECT name, id FROM assets.incident WHERE state = 'OPEN' AND archived_at IS NULL AND pay_until <= ?::date + 5 ORDER BY pay_until, id", day)),
                new Watch("assets.stopped", "Assets nobody may use", Watch.Kind.UNUSUAL, "Repair or check them, then empty the reason on the asset.", ASSET + ".view", day -> Watch.rows(db, ASSET,
                        "SELECT number || ' ' || name || ': ' || stopped_because, id FROM assets.asset WHERE stopped_because IS NOT NULL AND state <> 'DISPOSED' AND archived_at IS NULL ORDER BY number", new Object[0])),
                new Watch("assets.conditions", "Outside the normal range", Watch.Kind.UNUSUAL, "A value of this asset is too low or too high. Look at the asset, or correct the normal range.", Conditions.CONDITION + ".view", day -> Watch.rows(db, Conditions.CONDITION,
                        "SELECT a.name || ', ' || c.name || ': ' || trim_scale(c.last_value) || ' ' || c.unit, c.id FROM assets.condition c JOIN assets.asset a ON a.id = c.asset_id WHERE c.state IN ('LOW', 'HIGH') AND c.archived_at IS NULL AND a.state <> 'DISPOSED' ORDER BY c.since, c.id", new Object[0])),
                new Watch("assets.silent", "Sensors that went silent", Watch.Kind.CHECK, "No value came for longer than you allow. Look at the sensor, its power and its connection.", Conditions.CONDITION + ".view", day -> Watch.rows(db, Conditions.CONDITION,
                        "SELECT a.name || ', ' || c.name, c.id FROM assets.condition c JOIN assets.asset a ON a.id = c.asset_id WHERE c.silent_hours IS NOT NULL AND coalesce(c.last_at, c.created_at) < now() - make_interval(hours => c.silent_hours) AND c.archived_at IS NULL AND a.state <> 'DISPOSED' ORDER BY c.last_at NULLS FIRST, c.id", new Object[0])),
                new Watch("assets.back", "Not brought back", Watch.Kind.LATE, "It should have come back by now. Ask who has it, or give it to them for longer.", Holding.GIVE, day -> Watch.rows(db, ASSET,
                        "SELECT a.number || ', ' || a.name || ', with ' || coalesce(u.name, c.name), a.id FROM assets.assignment h JOIN assets.asset a ON a.id = h.asset_id LEFT JOIN platform.app_user u ON u.id = h.holder_id LEFT JOIN contacts.contact c ON c.id = h.holder_contact_id WHERE h.ended_at IS NULL AND h.due_back_on < ?::date AND a.archived_at IS NULL ORDER BY h.due_back_on, a.id", day)),
                new Watch("assets.missing", "Assets nobody can find", Watch.Kind.CHECK, "They were not found at an audit. Hand them over when they turn up, or record them as lost.", ASSET + ".view", day -> Watch.rows(db, ASSET,
                        "SELECT number || ', ' || name, id FROM assets.asset WHERE missing_since <= ?::date AND state <> 'DISPOSED' AND archived_at IS NULL ORDER BY missing_since, id", day)),
                new Watch("assets.books", "Asset accounts that differ from the register", Watch.Kind.CHECK, "Someone posted to an asset account without the register. The report Register and books shows how much.", Values.SEE, day -> db.fetch(AssetsReports.BOOKS + " ORDER BY 2", day, day, day).stream()
                        .filter(r -> r.get(2, BigDecimal.class).compareTo(r.get(3, BigDecimal.class)) != 0).map(r -> new Watch.Finding(r.get(1, String.class), "/reports/assets.books?on=" + day)).toList())),
                List.of(
                        new Figure("assets.book_value", "Book value of assets", "What all assets cost, less what is depreciated, on the last day.", Values.SEE, Kind.MONEY, Better.NEITHER, true, "/reports/assets.value?on={to}",
                                p -> db.fetchSingle("WITH " + AssetsReports.WORTH + " SELECT sum(cost - depreciated) FROM worth", p.to(), p.to()).get(0, BigDecimal.class)),
                        new Figure("assets.maintenance_cost", "Maintenance cost", "Labour, parts and outside costs of work orders finished on these days.", Values.SEE, Kind.MONEY, Better.LESS, false, "/reports/assets.cost?from={from}&to={to}",
                                between(db, "SELECT sum(total_cost) FROM assets.work_order WHERE state = 'DONE' AND archived_at IS NULL AND finished_on BETWEEN ?::date AND ?::date")),
                        new Figure("assets.downtime_hours", "Downtime hours", "Hours that assets could not be used, from work orders finished on these days.", AssetsTypes.REPORTS, Kind.DECIMAL, Better.LESS, false, "/reports/assets.downtime?from={from}&to={to}",
                                between(db, "SELECT sum(downtime_hours) FROM assets.work_order WHERE state = 'DONE' AND archived_at IS NULL AND finished_on BETWEEN ?::date AND ?::date")),
                        new Figure("assets.breakdowns", "Breakdowns", "Breakdowns reported on these days, without the ones that were not needed.", AssetsTypes.REPORTS, Kind.WHOLE_NUMBER, Better.LESS, false, null,
                                between(db, "SELECT count(*) FROM assets.request WHERE archived_at IS NULL AND state <> 'REFUSED' AND (reported_at AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date BETWEEN ?::date AND ?::date"))),
                List.of(
                        new Undo(ASSET, r -> r.is("state", "DISPOSED") ? Step.never("Open its line under Sold and disposed and press Undo there.") : Step.never("Hand it over again, or undo the last line of its value. Both are on this page.")),
                        new Undo(DISPOSAL, r -> r.is("state", "DONE") ? Step.by("undo", "The asset is ours again with the value it had.", "The entry in the books is reversed", "Depreciation that was posted until that day stays") : Step.never("This was undone already.")),
                        new Undo(REQUEST, r -> switch (r.text("state")) {
                            case "DONE", "REFUSED" -> Step.by("again", "The breakdown is open again, as if nobody had taken it.");
                            case "ORDERED" -> Step.never("Cancel its work order. Then the breakdown is open again.");
                            default -> Step.by("refuse", "The breakdown is closed, and whoever reported it hears that nothing has to be done.");
                        }),
                        new Undo(WORK_ORDER, r -> Orders.ACTIVE.contains(r.text("state")) ? Step.by("cancel", "The work order is cancelled.", "Its breakdown is open again", "Its maintenance plan counts to the next time") : Step.never("The parts left the stock and the plan went on. Make a new work order for what is still wrong.")),
                        new Undo(AUDIT, r -> r.is("state", "OPEN") ? null : Step.never("Start a new audit. Each asset it corrected can be handed over again.")),
                        new Undo(ASSIGNMENT, r -> Step.never("Hand the asset over again. The history then shows both."))),
                new Dashboard("Assets", List.of(number("assets.book_value"), number("assets.maintenance_cost"), number("assets.downtime_hours"), number("assets.breakdowns"), trend("assets.maintenance_cost", "BAR"), trend("assets.breakdowns", "BAR"),
                        report("assets.overdue", "TABLE", Map.of()), report("assets.cost", "BAR", Map.of()))));
    }
}
