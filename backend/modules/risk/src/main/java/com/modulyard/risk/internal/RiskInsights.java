package com.modulyard.risk.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.platform.insight.Figure.on;
import static com.modulyard.risk.Risk.*;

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
class RiskInsights {

    private static final String LOCAL = " AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()))::date";

    @Bean
    Insights riskFigures(DSLContext db) {
        return new Insights("risk", List.of(
                new Watch("risk.drills", "Emergency plans to practise", Watch.Kind.LATE, "The drill is due. Practise, and write down how it went.", com.modulyard.risk.Risk.PLAN + ".edit", day -> Watch.rows(db, com.modulyard.risk.Risk.PLAN,
                        "SELECT name, id FROM risk.plan p WHERE archived_at IS NULL AND drill_months IS NOT NULL AND coalesce(last_drill, created_at::date - 36500) + make_interval(months => drill_months) <= ?::date ORDER BY last_drill NULLS FIRST, name", day)),
                new Watch("risk.breaches", "Data breaches to tell the authority", Watch.Kind.LATE, "The rules of the European Union give 72 hours from the moment you noticed it. Decide whether it can harm people, and tell the authority.", BREACH + ".edit", day -> Watch.rows(db, BREACH,
                        "SELECT name || ', before ' || to_char(tell_by AT TIME ZONE (SELECT time_zone FROM platform.company WHERE id = platform.current_company()), 'FMDD Mon HH24:MI'), id FROM risk.breach WHERE state = 'OPEN' AND archived_at IS NULL AND harm <> 'UNLIKELY' AND office_told_at IS NULL ORDER BY tell_by, id", new Object[0])),
                new Watch("risk.requests", "Privacy requests to answer", Watch.Kind.LATE, "Less than ten days are left. Look the person up under Settings, Personal data, and write down what you did.", DATA_REQUEST + ".edit", day -> Watch.rows(db, DATA_REQUEST,
                        "SELECT name || ', by ' || to_char(answer_by, 'FMDD Mon'), id FROM risk.data_request WHERE state = 'OPEN' AND archived_at IS NULL AND answer_by <= ?::date + 10 ORDER BY answer_by, id", day)),
                new Watch("risk.gear", "Safety equipment to replace", Watch.Kind.LATE, "Give the person a new one, and write that they gave the old one back.", com.modulyard.risk.Risk.GEAR + ".edit", day -> Watch.rows(db, com.modulyard.risk.Risk.GEAR,
                        "SELECT g.name || ', ' || u.name, g.id FROM risk.gear g JOIN platform.app_user u ON u.id = g.person_id WHERE g.archived_at IS NULL AND g.returned_on IS NULL AND g.replace_on <= ?::date ORDER BY g.replace_on, g.id", day)),
                new Watch("risk.exceptions", "Exceptions to decide", Watch.Kind.LATE, "Somebody asked to do something differently for a while.", Cases.CONFIRM, day -> Watch.rows(db, com.modulyard.risk.Risk.EXCEPTION,
                        "SELECT name, id FROM risk.exception WHERE state = 'ASKED' AND archived_at IS NULL ORDER BY id", new Object[0])),
                new Watch("risk.duties", "Overdue duties", Watch.Kind.LATE, "The day it was due is over. Do it and add the proof, or excuse it with a reason.", TASK + ".view", day -> Watch.rows(db, TASK,
                        "SELECT name || ', due ' || to_char(due_on, 'FMDD Mon'), id FROM risk.task WHERE state = 'OPEN' AND archived_at IS NULL AND due_on < ?::date ORDER BY due_on, id", day)),
                new Watch("risk.licences", "Licences that end", Watch.Kind.LATE, "Renew it before the last day. Working without it can be against the law.", LICENCE + ".view", day -> Watch.rows(db, LICENCE,
                        "SELECT name || CASE WHEN valid_until < ?::date THEN ', ended ' ELSE ', ends ' END || to_char(valid_until, 'FMDD Mon YYYY'), id FROM risk.licence WHERE archived_at IS NULL AND valid_until - days_before <= ?::date ORDER BY valid_until, id", day, day)),
                new Watch("risk.actions", "Overdue actions", Watch.Kind.LATE, "What had to be put right is not done yet. Finish it, or agree on another day.", ACTION + ".view", day -> Watch.rows(db, ACTION,
                        "SELECT number || ', ' || title || ', due ' || to_char(due_on, 'FMDD Mon'), id FROM risk.action WHERE state = 'OPEN' AND archived_at IS NULL AND due_on < ?::date ORDER BY due_on, id", day)),
                new Watch("risk.confirm", "Actions to confirm", Watch.Kind.LATE, "It is done. Now someone else has to see whether it worked.", Cases.CONFIRM, day -> Watch.rows(db, ACTION,
                        "SELECT number || ', ' || title, id FROM risk.action WHERE state = 'DONE' AND archived_at IS NULL AND check_on <= ?::date ORDER BY check_on, id", day)),
                new Watch("risk.incidents", "Incidents nobody looks into", Watch.Kind.LATE, "Someone reported this and nobody has taken it yet.", Cases.HANDLE, day -> Watch.rows(db, INCIDENT,
                        "SELECT number || ', ' || title, id FROM risk.incident WHERE state = 'NEW' AND archived_at IS NULL ORDER BY array_position(ARRAY['VERY_SERIOUS', 'SERIOUS', 'MEDIUM', 'SMALL'], severity), happened_at, id")),
                new Watch("risk.review", "Risks to look at again", Watch.Kind.UNUSUAL, "The day to look at this risk again has come. Open it and press Look again.", RISK + ".view", day -> Watch.rows(db, RISK,
                        "SELECT number || ', ' || name, id FROM risk.risk WHERE archived_at IS NULL AND review_on <= ?::date ORDER BY score DESC, id", day)),
                new Watch("risk.bare", "High risks without controls", Watch.Kind.CHECK, "The score is high and nothing is written down that makes it lower. Add a control, or accept the risk.", RISK + ".view", day -> Watch.rows(db, RISK,
                        "SELECT number || ', ' || name, id FROM risk.risk r WHERE archived_at IS NULL AND level IN ('HIGH', 'EXTREME') AND answer <> 'ACCEPT' AND NOT EXISTS (SELECT 1 FROM risk.risk_control c WHERE c.parent_id = r.id) ORDER BY score DESC, id")),
                new Watch("risk.papers", "Proofs that end", Watch.Kind.LATE, "In 30 days or less this no longer counts. Get a new one and add it.", PAPER + ".edit", day -> Watch.rows(db, PAPER,
                        "SELECT name || ', until ' || valid_until, id FROM risk.paper WHERE archived_at IS NULL AND valid_until <= ?::date + 30 ORDER BY valid_until, id", day)),
                new Watch("risk.unmet", "Requirements that are not met", Watch.Kind.CHECK, "Someone found that the company does not do this yet. Plan an action for it.", REQUIREMENT + ".view", day -> Watch.rows(db, REQUIREMENT,
                        "SELECT name, id FROM risk.requirement q WHERE archived_at IS NULL AND state = 'NOT_MET' AND NOT EXISTS (SELECT 1 FROM risk.action a WHERE a.requirement_id = q.id AND a.state IN ('OPEN', 'DONE') AND a.archived_at IS NULL) ORDER BY name, id"))),
                List.of(
                        new Figure("risk.overdue_duties", "Overdue duties", "Duties that were due before the last day and are still open now.", RiskTypes.REPORTS, Kind.WHOLE_NUMBER, Better.LESS, true, "/reports/risk.duties",
                                on(db, "SELECT count(*) FROM risk.task WHERE state = 'OPEN' AND archived_at IS NULL AND due_on < ?::date")),
                        new Figure("risk.on_time", "Duties done in time", "Of the duties due on these days that were not excused, the share that was done on or before its day, in %.", RiskTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/risk.duties?from={from}&to={to}",
                                between(db, "SELECT round(100.0 * count(*) FILTER (WHERE state = 'DONE' AND (done_at" + LOCAL + " <= due_on) / nullif(count(*), 0), 1) FROM risk.task WHERE state <> 'EXCUSED' AND archived_at IS NULL AND due_on BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("risk.incidents", "Accidents and incidents", "Accidents and incidents that happened on these days, without near misses.", RiskTypes.REPORTS, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/risk.incidents?from={from}&to={to}",
                                between(db, "SELECT count(*) FROM risk.incident WHERE kind <> 'NEAR_MISS' AND (happened_at" + LOCAL + " BETWEEN ?::date AND ?::date")),
                        // More reports of near misses are good: people see and tell what almost went wrong.
                        new Figure("risk.near_misses", "Near misses reported", "What almost went wrong on these days and was reported.", RiskTypes.REPORTS, Kind.WHOLE_NUMBER, Better.NEITHER, false, "/reports/risk.incidents?from={from}&to={to}",
                                between(db, "SELECT count(*) FROM risk.incident WHERE kind = 'NEAR_MISS' AND (happened_at" + LOCAL + " BETWEEN ?::date AND ?::date")),
                        new Figure("risk.open_actions", "Open actions", "Actions that are not confirmed yet, counted now.", RiskTypes.REPORTS, Kind.WHOLE_NUMBER, Better.LESS, true, "/reports/risk.actions",
                                on(db, "SELECT count(*) FROM risk.action WHERE state IN ('OPEN', 'DONE') AND archived_at IS NULL AND ?::date IS NOT NULL"))),
                List.of(
                        new Undo(TASK, r -> r.is("state", "OPEN") ? Step.never("It is not done yet. Excuse it when it does not have to be done.") : Step.by("again", "The duty is open again.", "Its proof stays")),
                        new Undo(INSPECTION, r -> switch (r.text("state")) {
                            case "OPEN" -> r.get("taskId") != null || r.get("auditId") != null ? Step.never("A duty or an audit needs it. Excuse the due duty with a reason instead.") : Step.by("cancel", "The inspection is cancelled.");
                            case "DONE" -> Step.never("A finished inspection stays as it was. Make a new one, and say in its note what was wrong.");
                            default -> null;
                        }),
                        new Undo(INCIDENT, r -> r.is("state", "CLOSED") ? Step.by("again", "The incident is open again.") : Step.never("A report stays. Investigate it, write that nothing was wrong as its cause, and close it.")),
                        new Undo(ACTION, r -> r.is("state", "OPEN") ? Step.never("Press Not needed on this page and say why.") : r.is("state", "DONE") ? Step.never("Someone else can say that it did not work. Then it is open again.") : Step.never("This is closed. Make a new action when more has to be done.")),
                        new Undo(AUDIT, r -> r.is("state", "REPORTED") ? Step.never("A report stays as it was. Start a new audit to look again.") : null)),
                new Dashboard("Risk and compliance", List.of(number("risk.overdue_duties"), number("risk.open_actions"), number("risk.incidents"), number("risk.on_time"), trend("risk.incidents", "BAR"), trend("risk.near_misses", "BAR"),
                        report("risk.licences", "TABLE", Map.of()), report("risk.actions", "TABLE", Map.of()))));
    }
}
