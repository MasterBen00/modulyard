package com.modulyard.school.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.school.School.*;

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
class SchoolInsights {

    private static final String NOW = "e.state = 'ACTIVE' AND e.archived_at IS NULL AND EXISTS (SELECT 1 FROM school.year y WHERE y.id = e.year_id AND ?::date BETWEEN y.first_day AND y.last_day) ";

    @Bean
    Insights schoolFigures(DSLContext db, Timetable timetable) {
        var see = SchoolTypes.REPORTS;
        return new Insights("school", List.of(
                new Watch("school.register", "Register not taken today", Watch.Kind.CHECK, "Nobody marked who is here in these classes yet.", CLASS + ".view", day -> timetable.closed(day) != null ? List.of() : Watch.rows(db, CLASS, "SELECT k.name || coalesce(', ' || u.name, ''), k.id FROM school.class k JOIN school.year y ON y.id = k.year_id LEFT JOIN platform.app_user u ON u.id = k.teacher_id WHERE k.archived_at IS NULL AND ?::date BETWEEN y.first_day AND y.last_day AND EXISTS (SELECT 1 FROM school.enrolment e WHERE e.class_id = k.id AND e.state = 'ACTIVE' AND e.archived_at IS NULL) AND NOT EXISTS (SELECT 1 FROM school.attendance a JOIN school.enrolment e ON e.id = a.enrolment_id WHERE e.class_id = k.id AND a.date = ?::date) ORDER BY k.name", day, day)),
                new Watch("school.missing", "Away three times without a word", Watch.Kind.UNUSUAL, "These students missed three days or more in the last two weeks, and nobody told us why. Call the family.", STUDENT + ".view", day -> Watch.rows(db, STUDENT, "SELECT s.name || ', ' || count(DISTINCT a.date) || ' days', s.id FROM school.attendance a JOIN school.enrolment e ON e.id = a.enrolment_id AND e.state = 'ACTIVE' JOIN school.student s ON s.id = e.student_id WHERE a.state = 'ABSENT' AND a.date BETWEEN ?::date - 13 AND ?::date GROUP BY s.id, s.name HAVING count(DISTINCT a.date) >= 3 ORDER BY count(DISTINCT a.date) DESC, s.name", day, day)),
                new Watch("school.notes", "Notes from families to answer", Watch.Kind.CHECK, "Families asked for these days. Excuse them or not.", ABSENCE + ".view", day -> Watch.rows(db, ABSENCE, "SELECT name, id FROM school.absence WHERE state = 'ASKED' AND archived_at IS NULL ORDER BY first_day, id")),
                new Watch("school.no_lesson", "Lessons without a teacher", Watch.Kind.LATE, "These teachers are away today or in the next seven days, and some of their lessons have nobody yet.", AWAY + ".view", day -> Watch.rows(db, AWAY, "SELECT w.name || ', ' || to_char(w.first_day, 'FMDD Mon'), w.id FROM school.away w WHERE w.archived_at IS NULL AND EXISTS (SELECT 1 FROM generate_series(greatest(w.first_day, ?::date), least(w.last_day, ?::date + 7), interval '1 day') d JOIN school.slot s ON s.teacher_id = w.member_id AND s.day = trim(to_char(d, 'DAY')) JOIN school.year y ON y.id = s.year_id AND d::date BETWEEN y.first_day AND y.last_day WHERE NOT EXISTS (SELECT 1 FROM school.holiday h WHERE h.archived_at IS NULL AND d::date BETWEEN h.first_day AND h.last_day) AND NOT EXISTS (SELECT 1 FROM school.cover x WHERE x.slot_id = s.id AND x.date = d::date AND (x.cancelled OR x.teacher_id IS NOT NULL))) ORDER BY w.first_day, w.name", day, day)),
                new Watch("school.no_payer", "Nobody pays, or no fee plan", Watch.Kind.CHECK, "No fee goes on a bill for these students. Choose who pays and a fee plan.", ENROLMENT + ".view", day -> Watch.rows(db, ENROLMENT, "SELECT e.name, e.id FROM school.enrolment e WHERE " + NOW + "AND (e.payer_id IS NULL OR e.fee_plan_id IS NULL) AND EXISTS (SELECT 1 FROM school.fee_plan p WHERE p.archived_at IS NULL) ORDER BY e.name", day)),
                new Watch("school.no_marks", "Marks still to enter", Watch.Kind.LATE, "These tests were more than a week ago, and nobody has a mark yet.", EXAM + ".view", day -> Watch.rows(db, EXAM, "SELECT x.name || ', ' || c.name || ', ' || to_char(x.date, 'FMDD Mon'), x.id FROM school.exam x JOIN school.course c ON c.id = x.course_id WHERE x.archived_at IS NULL AND x.date BETWEEN ?::date - 120 AND ?::date - 7 AND NOT EXISTS (SELECT 1 FROM school.mark m WHERE m.exam_id = x.id AND (m.missed OR m.points IS NOT NULL)) ORDER BY x.date, x.id", day, day)),
                new Watch("school.applied", "Applications to read", Watch.Kind.CHECK, "These families applied more than two days ago and heard nothing from us.", APPLICATION + ".view", day -> Watch.rows(db, APPLICATION, "SELECT number || ', ' || name, id FROM school.application WHERE state = 'NEW' AND archived_at IS NULL AND created_at::date < ?::date - 2 ORDER BY number", day)),
                new Watch("school.offer_over", "Offers without an answer", Watch.Kind.LATE, "The day to accept the place is over.", APPLICATION + ".view", day -> Watch.rows(db, APPLICATION, "SELECT number || ', ' || name, id FROM school.application WHERE state = 'OFFERED' AND archived_at IS NULL AND answer_by < ?::date ORDER BY answer_by, id", day)),
                new Watch("school.answers", "Answers that are missing", Watch.Kind.LATE, "The time to answer ends in three days or less, and some families are silent. Open the notice and remind them.", NOTICE + ".view", day -> Watch.rows(db, NOTICE, "SELECT n.name || ', ' || to_char(n.answer_by, 'FMDD Mon'), n.id FROM school.notice n WHERE n.state = 'SENT' AND n.question IS NOT NULL AND n.archived_at IS NULL AND n.answer_by BETWEEN ?::date AND ?::date + 3 AND EXISTS (SELECT 1 FROM school.enrolment e JOIN school.class k ON k.id = e.class_id WHERE " + NOW + "AND (n.level_id IS NULL OR n.level_id = k.level_id) AND (n.class_id IS NULL OR n.class_id = k.id) AND NOT EXISTS (SELECT 1 FROM school.answer a WHERE a.notice_id = n.id AND a.student_id = e.student_id)) ORDER BY n.answer_by, n.id", day, day, day)),
                new Watch("school.no_family", "Students without a family contact", Watch.Kind.CHECK, "We could not reach anybody if something happens.", STUDENT + ".view", day -> Watch.rows(db, STUDENT, "SELECT s.name, s.id FROM school.student s WHERE s.state = 'ACTIVE' AND s.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM school.guardian g JOIN contacts.contact c ON c.id = g.contact_id WHERE g.parent_id = s.id AND (c.phone IS NOT NULL OR c.email IS NOT NULL)) ORDER BY s.name")),
                new Watch("school.follow", "Look at it again", Watch.Kind.LATE, "You wanted to look at these notes about behaviour again by now.", BEHAVIOUR + ".view", day -> Watch.rows(db, BEHAVIOUR, "SELECT b.name || ', ' || s.name, b.id FROM school.behaviour b JOIN school.student s ON s.id = b.student_id WHERE b.next_on <= ?::date AND NOT b.done AND b.archived_at IS NULL ORDER BY b.next_on, b.id", day))),
                List.of(
                        new Figure("school.here", "At school %", "Of all days that were marked, how many students were here.", see, Kind.DECIMAL, Better.MORE, false, "/reports/school.attendance?from={from}&to={to}", between(db, "SELECT round(100.0 * count(*) FILTER (WHERE d.state IN ('HERE', 'LATE')) / nullif(count(*), 0), 1) FROM (SELECT enrolment_id, date, min(state) AS state FROM school.attendance WHERE date BETWEEN ?::date AND ?::date GROUP BY 1, 2) d")).asAverage(),
                        new Figure("school.no_word", "Days missed without a reason", "Students who were away and nobody told us why.", see, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/school.absent?from={from}&to={to}", between(db, "SELECT count(DISTINCT (enrolment_id, date)) FROM school.attendance WHERE state = 'ABSENT' AND date BETWEEN ?::date AND ?::date")),
                        new Figure("school.average", "Average mark %", "All marks of tests on these days, by their weight.", see, Kind.DECIMAL, Better.MORE, false, "/reports/school.marks?from={from}&to={to}", between(db, "SELECT round(sum(coalesce(m.points, 0) / x.most * 100 * x.weight) / nullif(sum(x.weight), 0), 1) FROM school.mark m JOIN school.exam x ON x.id = m.exam_id AND x.archived_at IS NULL WHERE (m.missed OR m.points IS NOT NULL) AND x.date BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("school.fees", "Fees", "Everything that went on the bills of students, with tax.", see, Kind.MONEY, Better.MORE, false, "/reports/school.fees?from={from}&to={to}", between(db, "SELECT coalesce(sum(k.amount), 0) FROM accounting.running_charge k JOIN accounting.running_bill b ON b.id = k.bill_id WHERE b.record_type = 'school.enrolment' AND k.on_date BETWEEN ?::date AND ?::date")),
                        new Figure("school.applied", "Applications", "Children who applied for a place.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/school.applications?from={from}&to={to}", between(db, "SELECT count(*) FROM school.application WHERE archived_at IS NULL AND created_at::date BETWEEN ?::date AND ?::date")),
                        new Figure("school.joined", "New students", "Students whose first day was in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/r/school.student", between(db, "SELECT count(*) FROM school.student WHERE archived_at IS NULL AND joined_on BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(STUDENT, r -> r.is("state", "ACTIVE") ? Step.never("Use Leaves the school when a student goes.") : Step.by("back", "The student is at the school again, in the same class if the year is not over.")),
                        new Undo(EXAM, r -> r.yes("published") ? Step.by("hide", "Families do not see these marks any more.") : Step.never("Nobody outside the school sees these marks.")),
                        new Undo(CARD, r -> r.is("state", "PUBLISHED") ? Step.by("take_back", "The family does not see it any more, and it can be changed.") : Step.never("It is a draft. Change it, or make it again.")),
                        new Undo(APPLICATION, r -> r.is("state", "REFUSED") || r.is("state", "WITHDRAWN") ? Step.by("again", "It is new again.") : Step.never("Refuse it, or say that they do not want to."))),
                new Dashboard("School", List.of(number("school.here"), number("school.no_word"), number("school.average"), number("school.fees"), trend("school.here", "LINE"), report("school.classes", "TABLE", Map.of()), report("school.marks", "TABLE", Map.of()))));
    }
}
