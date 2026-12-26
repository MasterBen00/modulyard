package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.*;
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
class LearningInsights {

    @Bean
    Insights learningFigures(DSLContext db) {
        return new Insights("learning", List.of(
                new Watch("learning.overdue", "Overdue learning", Watch.Kind.LATE, "The due date has passed and the course is not finished. Open the learner to see exactly what is still needed.", ENROLMENT + ".view", day -> Watch.rows(db, ENROLMENT,
                        "SELECT name || ', due ' || to_char(due_on, 'FMDD Mon'), id FROM learning.enrolment WHERE state = 'ACTIVE' AND archived_at IS NULL AND due_on < ?::date ORDER BY due_on, id", day)),
                new Watch("learning.assignments", "Assignments to mark", Watch.Kind.LATE, "Somebody handed this in more than 3 days ago and waits for an answer.", ASSIGNMENT + ".view", day -> Watch.rows(db, ASSIGNMENT,
                        "SELECT name, id FROM learning.assignment WHERE state = 'WAITING' AND archived_at IS NULL AND handed_in_at < ?::date - 3 ORDER BY handed_in_at, id", day)),
                new Watch("learning.attempts", "Quiz answers to mark", Watch.Kind.LATE, "Open answers were submitted more than 3 days ago and wait for points.", ATTEMPT + ".view", day -> Watch.rows(db, ATTEMPT,
                        "SELECT name, id FROM learning.attempt WHERE state = 'WAITING' AND archived_at IS NULL AND submitted_at < ?::date - 3 ORDER BY submitted_at, id", day)),
                new Watch("learning.sessions", "Sessions without attendance", Watch.Kind.CHECK, "The session is over, but nobody said who came. Learners cannot finish the lesson without it.", SESSION + ".view", day -> Watch.rows(db, SESSION,
                        "SELECT s.name, s.id FROM learning.session s WHERE s.state = 'PLANNED' AND s.archived_at IS NULL AND s.date < ?::date AND EXISTS (SELECT 1 FROM learning.session_place p WHERE p.session_id = s.id AND p.state = 'BOOKED') ORDER BY s.date DESC, s.id", day))),
                List.of(
                        new Figure("learning.finished", "Courses finished", "How often somebody finished a course on these days.", LearningTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/learning.progress",
                                between(db, "SELECT count(*) FROM learning.enrolment WHERE archived_at IS NULL AND completed_on BETWEEN ?::date AND ?::date")),
                        new Figure("learning.on_time", "Finished on time %", "Of the courses with a due date on these days, how many were finished by then.", LearningTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/learning.overdue",
                                between(db, "SELECT round(100.0 * count(*) FILTER (WHERE completed_on <= due_on) / nullif(count(*), 0), 1) FROM learning.enrolment WHERE archived_at IS NULL AND state <> 'STOPPED' AND due_on BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("learning.stars", "Course feedback, stars", "The average of what people gave the courses they finished on these days.", LearningTypes.REPORTS, Kind.DECIMAL, Better.MORE, false, "/reports/learning.feedback",
                                between(db, "SELECT round(avg(f.stars), 1) FROM learning.feedback f JOIN learning.enrolment e ON e.id = f.enrolment_id WHERE e.completed_on BETWEEN ?::date AND ?::date")).asAverage()),
                List.of(
                        new Undo(COURSE, r -> r.is("state", "LIVE") ? Step.by("close", "Nobody new can start. Whoever is learning can finish.") : r.is("state", "CLOSED") ? Step.by("open", "New learners can start again.") : Step.never("It is not published yet. Change it, or archive it.")),
                        new Undo(ENROLMENT, r -> switch (r.text("state")) {
                            case "ACTIVE" -> Step.by("stop", "They cannot go on, and places in sessions to come are free again.", "What they did is kept");
                            case "STOPPED" -> Step.by("again", "They go on where they were.");
                            default -> Step.never("A finished course stays finished. Withdraw the certificate if it was a mistake.");
                        }),
                        new Undo(SESSION, r -> r.is("state", "PLANNED") ? Step.by("cancel", "Everybody with a place gets an email and can choose another date.") : Step.never("People were told already. Plan a new session instead.")),
                        new Undo(CERTIFICATE, r -> r.is("state", "VALID") ? Step.by("withdraw", "Its public check page says that it was withdrawn.", "The course stays finished") : Step.never("A withdrawn certificate stays withdrawn. Add the person to the course again, so they can earn a new one."))),
                new Dashboard("Learning", List.of(number("learning.finished"), number("learning.on_time"), number("learning.stars"), trend("learning.finished", "BAR"), report("learning.progress", "TABLE", Map.of()), report("learning.overdue", "TABLE", Map.of()))));
    }
}
