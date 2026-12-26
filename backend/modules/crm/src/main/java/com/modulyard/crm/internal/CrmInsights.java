package com.modulyard.crm.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.platform.insight.Figure.on;

import com.modulyard.crm.Crm;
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
class CrmInsights {

    private static final String DEALS = Crm.DEAL + ".view";
    private static final String DAY = "(created_at AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date";

    @Bean
    Insights dealInsights(DSLContext db) {
        return new Insights("crm", List.of(
                new Watch("crm.next_step", "Deals with a late next step", Watch.Kind.LATE, "Somebody planned to do this and the day has passed.", DEALS, day -> Watch.rows(db, Crm.DEAL, """
                        SELECT name || coalesce(': ' || next_step, ''), id FROM crm.deal WHERE state = 'OPEN' AND archived_at IS NULL AND next_step_on < ?::date ORDER BY next_step_on, id""", day)),
                new Watch("crm.new_leads", "Leads nobody has answered", Watch.Kind.LATE, "They came more than 2 days ago and are still new. The first to answer often gets the work.", Crm.LEAD + ".view", day -> Watch.rows(db, Crm.LEAD, """
                        SELECT name || coalesce(', ' || organisation, ''), id FROM crm.lead WHERE state = 'NEW' AND archived_at IS NULL AND """ + DAY + " < ?::date - 2 ORDER BY created_at, id", day)),
                new Watch("crm.closing_passed", "Deals that should be closed by now", Watch.Kind.CHECK, "The expected day has passed, so the forecast is wrong. Close the deal, or give it a new day.", DEALS, day -> Watch.rows(db, Crm.DEAL, """
                        SELECT name, id FROM crm.deal WHERE state = 'OPEN' AND archived_at IS NULL AND expected_on < ?::date ORDER BY expected_on, id""", day)),
                new Watch("crm.no_value", "Open deals without a value", Watch.Kind.CHECK, "They count as nothing in the pipeline and the forecast. Add what the deal may be worth.", DEALS, day -> Watch.rows(db, Crm.DEAL, """
                        SELECT name, id FROM crm.deal WHERE state = 'OPEN' AND archived_at IS NULL AND value IS NULL ORDER BY id"""))),
                List.of(
                        new Figure("crm.leads", "New leads", "Leads that were added in these days.", CrmTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/crm.sources?from={from}&to={to}", between(db, "SELECT count(*) FROM crm.lead WHERE archived_at IS NULL AND " + DAY + " BETWEEN ?::date AND ?::date")),
                        new Figure("crm.won", "Won deals", "The value of deals that were won in these days.", CrmTypes.REPORTS, Kind.MONEY, Better.MORE, false, "/reports/crm.reasons?from={from}&to={to}", between(db, "SELECT sum(value) FROM crm.deal WHERE archived_at IS NULL AND state = 'WON' AND closed_on BETWEEN ?::date AND ?::date")),
                        new Figure("crm.win_rate", "Deals won %", "Of the deals that were closed in these days, how many were won.", CrmTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/crm.reasons?from={from}&to={to}", between(db, """
                                SELECT round(100.0 * count(*) FILTER (WHERE state = 'WON') / nullif(count(*), 0), 1) FROM crm.deal WHERE archived_at IS NULL AND state <> 'OPEN' AND closed_on BETWEEN ?::date AND ?::date""")).asAverage(),
                        new Figure("crm.pipeline", "Open deals", "Deals that were open at the end of that day, at the value they have now.", CrmTypes.REPORTS, Kind.MONEY, Better.MORE, true, "/reports/crm.pipeline", on(db, "SELECT sum(value) FROM crm.deal, (SELECT ?::date AS day) d WHERE archived_at IS NULL AND " + DAY + " <= d.day AND (closed_on IS NULL OR closed_on > d.day)"))),
                List.of(
                        new Undo(Crm.LEAD, r -> r.is("state", "CONVERTED") ? Step.never("It became a contact. Archive the deal or the contact when it was a mistake.") : Step.by("reopen", "The lead is open again.")),
                        new Undo(Crm.DEAL, r -> Step.by("reopen", "The deal is open again and counts in the pipeline.", "Pipeline and forecast"))),
                new Dashboard("Customers and deals", List.of(number("crm.leads"), number("crm.pipeline"), number("crm.won"), number("crm.win_rate"), report("crm.pipeline", "TABLE", Map.of()), trend("crm.won", "BAR"), report("crm.sources", "BAR", Map.of()), report("crm.attention", "TABLE", Map.of()))));
    }
}
