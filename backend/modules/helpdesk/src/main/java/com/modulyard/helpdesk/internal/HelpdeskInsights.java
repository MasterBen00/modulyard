package com.modulyard.helpdesk.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.helpdesk.Helpdesk;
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
class HelpdeskInsights {

    private static final String SEE = Helpdesk.TICKET + ".view";
    private static final String ZONE = "(SELECT time_zone FROM platform.company WHERE id = platform.current_company())";
    private static final String OPEN = "t.state IN ('NEW', 'OPEN', 'WAITING') AND t.archived_at IS NULL";

    private static String day(String column) { return "(" + column + " AT TIME ZONE " + ZONE + ")::date"; }

    /** For the CRM: what may make a customer leave. */
    @Bean
    static com.modulyard.contacts.CustomerSign openComplaints(org.jooq.DSLContext db) {
        return new com.modulyard.contacts.CustomerSign("helpdesk.ticket.view", (today, contact) -> db.resultQuery("""
                SELECT contact_id, (least(count(*), 2) * 15)::int, CASE count(*) WHEN 1 THEN 'A complaint is open' ELSE count(*) || ' complaints are open' END
                  FROM helpdesk.ticket WHERE kind = 'COMPLAINT' AND state IN ('NEW', 'OPEN', 'WAITING') AND archived_at IS NULL AND contact_id IS NOT NULL AND (?::uuid IS NULL OR contact_id = ?::uuid) GROUP BY contact_id""", contact, contact).fetch(r -> new com.modulyard.contacts.CustomerSign.Found(r.get(0, java.util.UUID.class), r.get(1, Integer.class), r.get(2, String.class))));
    }

    @Bean
    Insights ticketInsights(DSLContext db, SupportPlans plans) {
        return new Insights("helpdesk", List.of(plans.ending(), Community.waiting(db),
                new Watch("helpdesk.late", "Tickets past their promise", Watch.Kind.LATE, "The customer was promised an answer before now.", SEE, day -> Watch.rows(db, Helpdesk.TICKET, "SELECT t.number || ': ' || t.subject, t.id FROM helpdesk.ticket t WHERE " + OPEN + " AND t.due_at < now() ORDER BY t.due_at")),
                new Watch("helpdesk.repairs", "Repairs past the promised day", Watch.Kind.LATE, "The customer was told it would be ready by now. Finish it, or agree on another day.", Helpdesk.REPAIR + ".view", day -> Watch.rows(db, Helpdesk.REPAIR,
                        "SELECT number || ', ' || product, id FROM helpdesk.repair WHERE archived_at IS NULL AND state IN ('RECEIVED', 'QUOTED', 'AGREED') AND promised_on < ?::date ORDER BY promised_on, id", day)),
                new Watch("helpdesk.nobody", "Tickets that belong to nobody", Watch.Kind.UNUSUAL, "Nobody will feel responsible. Take them, or give them to somebody.", SEE, day -> Watch.rows(db, Helpdesk.TICKET, "SELECT t.number || ': ' || t.subject, t.id FROM helpdesk.ticket t WHERE " + OPEN + " AND t.assignee_id IS NULL ORDER BY t.id")),
                new Watch("helpdesk.unhappy", "Unhappy customers this week", Watch.Kind.UNUSUAL, "They gave 1 or 2 out of 5. A short call often helps.", SEE, day -> Watch.rows(db, Helpdesk.TICKET, """
                        SELECT t.number || ': ' || s.score || ' of 5' || coalesce(', ' || left(s.comment, 80), ''), t.id FROM helpdesk.survey s JOIN helpdesk.ticket t ON t.id = s.ticket_id WHERE s.score <= 2 AND s.answered_at > now() - interval '7 days' ORDER BY s.answered_at DESC"""))),
                List.of(
                        new Figure("helpdesk.new", "New tickets", "Tickets that came in these days. Joined tickets count once.", HelpdeskTypes.REPORTS, Kind.WHOLE_NUMBER, Better.LESS, false, null, between(db, "SELECT count(*) FROM helpdesk.ticket t WHERE t.state <> 'MERGED' AND t.archived_at IS NULL AND " + day("t.created_at") + " BETWEEN ?::date AND ?::date")),
                        new Figure("helpdesk.solved", "Solved tickets", "Tickets whose last solution was in these days.", HelpdeskTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/helpdesk.speed?from={from}&to={to}", between(db, "SELECT count(*) FROM helpdesk.ticket t WHERE t.archived_at IS NULL AND " + day("t.solved_at") + " BETWEEN ?::date AND ?::date")),
                        new Figure("helpdesk.kept", "Promises kept %", "Of the answers and solutions that were due in these days, how many came in time.", HelpdeskTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/helpdesk.targets?from={from}&to={to}", between(db, """
                                SELECT round(100.0 * count(*) FILTER (WHERE c.met) / nullif(count(*), 0), 1) FROM helpdesk.target_clock c JOIN helpdesk.ticket t ON t.id = c.ticket_id
                                 WHERE (c.met IS NOT NULL OR (c.stopped_at IS NULL AND t.state <> 'WAITING' AND c.due_at < now())) AND """ + " " + day("c.due_at") + " BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("helpdesk.score", "Satisfaction", "The average of what customers gave, from 1 to 5, for answers in these days.", HelpdeskTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/helpdesk.satisfaction?from={from}&to={to}", between(db, "SELECT round(avg(score), 2) FROM helpdesk.survey WHERE " + day("answered_at") + " BETWEEN ?::date AND ?::date")).asAverage()),
                List.of(new Undo(Helpdesk.TICKET, r -> r.is("state", "MERGED") ? Step.never("It was joined with another ticket. Split the message off there instead.") : !r.is("state", "SOLVED") && !r.is("state", "CLOSED") ? null : Step.by("reopen", "The ticket is open again. The customer gets no mail."))),
                new Dashboard("Help desk", List.of(number("helpdesk.new"), number("helpdesk.solved"), number("helpdesk.kept"), number("helpdesk.score"), trend("helpdesk.new", "LINE"), trend("helpdesk.solved", "LINE"), report("helpdesk.targets", "TABLE", Map.of()), report("helpdesk.reopened", "TABLE", Map.of()))));
    }
}
