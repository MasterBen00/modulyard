package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class HrInsights {

    @Bean
    Insights peopleInsights(DSLContext db) {
        return new Insights("hr", List.of(
                new Watch("hr.leave_waiting", "Leave that waits for an answer", Watch.Kind.LATE, "It was asked for more than 3 days ago, or starts within a week.", LEAVE_REQUEST + ".view", day -> Watch.rows(db, LEAVE_REQUEST,
                        "SELECT name, id FROM hr.leave_request WHERE state = 'WAITING' AND archived_at IS NULL AND (created_at < now() - interval '3 days' OR starts_on <= ?::date + 7) ORDER BY starts_on", day)),
                new Watch("hr.applicants_waiting", "Applicants nobody answered", Watch.Kind.LATE, "They applied more than a week ago. Talk to them, or tell them that you chose somebody else.", APPLICANT + ".view", day -> Watch.rows(db, APPLICANT,
                        "SELECT a.name || ', ' || o.name, a.id FROM hr.applicant a JOIN hr.opening o ON o.id = a.opening_id WHERE a.state = 'NEW' AND a.archived_at IS NULL AND a.applied_on < ?::date - 7 ORDER BY a.applied_on", day)),
                new Watch("hr.reviews_late", "Reviews that are late", Watch.Kind.LATE, "They were to be shared by now. Ask the person who writes them.", com.modulyard.hr.Hr.REVIEW + ".view", day -> Watch.rows(db, com.modulyard.hr.Hr.REVIEW,
                        "SELECT r.name || ', by ' || u.name, r.id FROM hr.review r JOIN platform.app_user u ON u.id = r.reviewer_id WHERE r.state = 'WRITING' AND r.archived_at IS NULL AND r.due_on < ?::date ORDER BY r.due_on, r.name", day)),
                new Watch("hr.cases_late", "Staff cases to answer", Watch.Kind.LATE, "An answer was promised by now.", com.modulyard.hr.Hr.STAFF_CASE + ".view", day -> Watch.rows(db, com.modulyard.hr.Hr.STAFF_CASE,
                        "SELECT name, id FROM hr.staff_case WHERE state = 'OPEN' AND archived_at IS NULL AND answer_by < ?::date ORDER BY answer_by, id", day)),
                new Watch("hr.benefits_end", "Benefit agreements that end soon", Watch.Kind.LATE, "People may lose their cover. Renew the agreement.", Benefits.BENEFIT + ".view", day -> Watch.rows(db, Benefits.BENEFIT,
                        "SELECT name || ' until ' || ends_on, id FROM hr.benefit b WHERE archived_at IS NULL AND ends_on <= ?::date + 45 AND EXISTS (SELECT 1 FROM hr.benefit_holder h WHERE h.benefit_id = b.id AND h.archived_at IS NULL AND (h.ends_on IS NULL OR h.ends_on >= ?::date)) ORDER BY ends_on, id", day, day)),
                new Watch("hr.claims_waiting", "Expense claims that wait for an answer", Watch.Kind.LATE, "They were sent more than a week ago.", CLAIM + ".view", day -> Watch.rows(db, CLAIM,
                        "SELECT number || ', ' || name, id FROM hr.claim WHERE state = 'WAITING' AND archived_at IS NULL AND updated_at < now() - interval '7 days' ORDER BY updated_at")),
                new Watch("hr.no_contract", "People without a contract today", Watch.Kind.CHECK, "They cannot be paid. Add a contract that holds today.", CONTRACT + ".view", day -> Watch.rows(db, EMPLOYEE, """
                        SELECT e.name, e.id FROM hr.employee e WHERE e.state = 'ACTIVE' AND e.archived_at IS NULL
                           AND NOT EXISTS (SELECT 1 FROM hr.contract c WHERE c.employee_id = e.id AND c.archived_at IS NULL AND c.starts_on <= ?::date AND coalesce(c.ends_on >= ?::date, true)) ORDER BY e.name""", day, day))),
                List.of(
                        new Figure("hr.people", "People employed", "Everybody with a job on the last of these days.", HrTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, true, "/r/hr.employee", Figure.on(db,
                                "SELECT count(*) FROM hr.employee, (SELECT ?::date AS day) d WHERE archived_at IS NULL AND joined_on <= d.day AND coalesce(left_on >= d.day, true)")),
                        new Figure("hr.leave_days", "Leave days", "Approved leave that falls in these days.", HrTypes.REPORTS, Kind.DECIMAL, Better.LESS, false, "/reports/hr.balances?on={to}", between(db,
                                "SELECT sum(CASE l.part WHEN 'FULL' THEN 1 ELSE 0.5 END) FROM hr.leave_day l JOIN hr.leave_request r ON r.id = l.request_id WHERE r.state = 'APPROVED' AND l.day BETWEEN ?::date AND ?::date"))),
                List.of(), new Dashboard("People", List.of(number("hr.people"), number("hr.leave_days"), trend("hr.leave_days", "BAR"), report("hr.ending", "TABLE", Map.of()), report("hr.claims_owed", "TABLE", Map.of()))));
    }
}
