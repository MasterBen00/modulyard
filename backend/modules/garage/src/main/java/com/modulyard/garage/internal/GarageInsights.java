package com.modulyard.garage.internal;

import static com.modulyard.garage.Garage.*;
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
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GarageInsights {

    @Bean
    Insights garageFigures(DSLContext db) {
        var see = GarageTypes.REPORTS;
        var car = " JOIN repairs.device d ON d.id = t.device_id";
        return new Insights("garage", List.of(
                new Watch("garage.answers", "Checks without an answer", Watch.Kind.LATE, "The owner was asked more than two hours ago, and the car is waiting. Call them.", CHECK + ".edit", d -> Watch.rows(db, CHECK, "SELECT c.number || ', ' || d.name, c.id FROM garage.check_up c JOIN repairs.device d ON d.id = c.device_id JOIN repairs.job j ON j.id = c.job_id AND j.state NOT IN ('READY', 'RETURNED', 'CANCELLED') WHERE c.archived_at IS NULL AND c.state = 'SENT' AND c.sent_at < now() - interval '2 hours' ORDER BY c.sent_at, c.id")),
                new Watch("garage.cars_late", "Courtesy cars that are late", Watch.Kind.LATE, "They should be back by now.", DRIVE + ".edit", d -> Watch.rows(db, DRIVE, "SELECT r.number || ', ' || k.name, r.id FROM garage.drive r JOIN garage.courtesy k ON k.id = r.courtesy_id WHERE r.archived_at IS NULL AND r.state = 'OUT' AND r.until_at < now() ORDER BY r.until_at, r.id")),
                new Watch("garage.cars_paper", "Papers of courtesy cars", Watch.Kind.CHECK, "The inspection or the insurance ends within a month, or has ended.", COURTESY + ".edit", d -> Watch.rows(db, COURTESY, "SELECT k.name || ', ' || k.plate, k.id FROM garage.courtesy k WHERE k.archived_at IS NULL AND least(k.test_on, k.insured_until) <= ?::date + 30 ORDER BY least(k.test_on, k.insured_until), k.id", d)),
                new Watch("garage.red", "Dangerous and not done", Watch.Kind.CHECK, "Found in red more than a week ago, and the owner has not decided. Call them once more.", LATER + ".edit", d -> Watch.rows(db, LATER, "SELECT t.name || ', ' || d.name, t.id FROM garage.later t" + car + " WHERE t.archived_at IS NULL AND t.state = 'OPEN' AND t.colour = 'RED' AND t.remind_on IS NOT NULL AND t.found_on < ?::date - 7 ORDER BY t.found_on, t.id", d)),
                new Watch("garage.no_place", "Tyres without a place", Watch.Kind.CHECK, "They are here, but nobody wrote down where.", TYRES + ".edit", d -> Watch.rows(db, TYRES, "SELECT t.number || ', ' || d.name, t.id FROM garage.tyres t" + car + " WHERE t.archived_at IS NULL AND t.state = 'STORED' AND t.place IS NULL ORDER BY t.number"))),
                List.of(
                        new Figure("garage.sold", "Sold by checks", "What owners said yes to after a check in this time.", see, Kind.MONEY, Better.MORE, false, "/reports/garage.checks?from={from}&to={to}", between(db, "SELECT coalesce(sum(c.sold), 0) FROM garage.check_up c WHERE " + GarageReports.SENT)),
                        new Figure("garage.checked", "Cars checked", "Checks that were finished in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/garage.checks?from={from}&to={to}", between(db, "SELECT count(*) FROM garage.check_up c WHERE " + GarageReports.SENT)),
                        new Figure("garage.lift_hours", "Hours on the lifts", "Planned time that began in this time.", see, Kind.DECIMAL, Better.MORE, false, "/reports/garage.bays?from={from}&to={to}", between(db, "SELECT coalesce(round((sum(extract(epoch FROM s.ends_at - s.starts_at)) / 3600)::numeric, 1), 0) FROM garage.slot s WHERE s.starts_at::date BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(CHECK, r -> r.is("state", "SENT") ? Step.by("reopen", "The owner sees it again after you send it once more.") : r.is("state", "OPEN") ? Step.never("Go on checking. Nothing was sent yet.") : Step.never("The owner has answered. Start another check on the repair.")),
                        new Undo(DRIVE, r -> r.is("state", "BOOKED") ? Step.by("cancel", "The car is free again.") : r.is("state", "OUT") ? Step.never("Take the car back on its page.") : Step.never("Start a new agreement.")),
                        new Undo(LATER, r -> r.is("state", "OPEN") ? Step.by("drop", "Nobody is asked about it any more.") : Step.never("Write it down again."))),
                new Dashboard("Car workshop", List.of(number("garage.sold"), number("garage.checked"), number("garage.lift_hours"), trend("garage.sold", "BAR"), report("garage.bays", "TABLE", Map.of()), report("garage.checks", "TABLE", Map.of()))));
    }
}
