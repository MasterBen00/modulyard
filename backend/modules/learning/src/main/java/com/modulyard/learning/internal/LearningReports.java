package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;
import static com.modulyard.learning.Learning.SESSION;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A trainer who sees only their own courses finds only those in the reports too. */
@Configuration
class LearningReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE), WHICH = Field.link("course", "Course", COURSE);
    private static final int MOST = 1000;

    private final DSLContext db;
    private final Access access;
    private final Progress progress;
    private final Company.Current companies;

    LearningReports(DSLContext db, Access access, Progress progress, Company.Current companies) {
        this.db = db;
        this.access = access;
        this.progress = progress;
        this.companies = companies;
    }

    private static BigDecimal percent(long part, long all) { return all == 0 ? null : BigDecimal.valueOf(100 * part).divide(BigDecimal.valueOf(all), 1, RoundingMode.HALF_UP); }
    private static BigDecimal whole(long n) { return BigDecimal.valueOf(n); }
    private static String link(String type, Object id) { return "/r/" + type + "/" + id; }

    /** Adds the person's own limit and one course to a query about enrolments called t. */
    private org.jooq.Result<org.jooq.Record> learners(String select, UUID course, String rest, Object... values) {
        var limit = access.limit(ENROLMENT + ".view");
        var bound = new ArrayList<Object>(java.util.Arrays.asList(course, course));
        bound.addAll(limit.values());
        bound.addAll(java.util.Arrays.asList(values));
        return db.fetch(select + " WHERE t.archived_at IS NULL AND (?::uuid IS NULL OR t.course_id = ?::uuid)" + limit.sql() + rest, bound.toArray());
    }

    @Bean
    Report learningPaths() {
        return new Report("learning.paths", "Learning paths", "How far each person is on a learning path. Only people who began one of its courses are here.", LearningTypes.REPORTS, List.of(Field.link("path", "Learning path", Rules.PATH).asRequired()), a -> {
            var sheet = sheet(text("Learner"), number("Finished"), number("Of"), text("Now at"));
            for (var r : learners("""
                    SELECT max(t.learner), count(DISTINCT t.course_id) FILTER (WHERE t.state = 'DONE'), (SELECT count(*) FROM learning.path_course WHERE parent_id = '%s'::uuid),
                           (array_agg(c.name ORDER BY s.position) FILTER (WHERE t.state = 'ACTIVE'))[1]
                      FROM learning.enrolment t JOIN learning.path_course s ON s.course_id = t.course_id AND s.parent_id = '%s'::uuid JOIN learning.course c ON c.id = t.course_id""".formatted(a.link("path"), a.link("path")), null, " AND t.state <> 'STOPPED' GROUP BY coalesce(t.user_id, t.contact_id, t.id) ORDER BY 2 DESC, 1"))
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3));
            return sheet.done();
        });
    }

    @Bean
    Report learningProgress() {
        return new Report("learning.progress", "Learning progress", "How far people are in each course, or each person in one course. People who were stopped do not count as learners.", LearningTypes.REPORTS, List.of(WHICH), a -> {
            var today = companies.get().today();
            if (a.link("course") != null) {
                var sheet = sheet(text("Learner"), text("State"), number("Progress %"), number("Quiz score %"), date("Due"), date("Finished"));
                learners("SELECT t.id, t.learner, t.state, t.progress, t.score, t.due_on, t.completed_on FROM learning.enrolment t", a.link("course"), " ORDER BY t.learner, t.id").forEach(r -> sheet.row(0, link(ENROLMENT, r.get(0)), r.get(1), switch (r.get(2, String.class)) {
                    case "DONE" -> "Finished";
                    case "STOPPED" -> "Stopped";
                    default -> r.get(5) != null && r.get(5, LocalDate.class).isBefore(today) ? "Overdue" : "Learning";
                }, r.get(3, BigDecimal.class), r.get(4), r.get(5), r.get(6)));
                return sheet.done();
            }
            var sheet = sheet(text("Course"), number("Learners"), number("Learning"), number("Overdue"), number("Finished"), number("Finished %"), number("Average progress %"));
            var sum = new long[4];
            for (var r : learners("""
                    SELECT c.id, c.name, count(*) FILTER (WHERE t.state <> 'STOPPED'), count(*) FILTER (WHERE t.state = 'ACTIVE'), count(*) FILTER (WHERE t.state = 'ACTIVE' AND t.due_on < '%s'::date), count(*) FILTER (WHERE t.state = 'DONE'),
                           round(avg(t.progress) FILTER (WHERE t.state <> 'STOPPED'), 1) FROM learning.enrolment t JOIN learning.course c ON c.id = t.course_id""".formatted(today), null, " GROUP BY c.id ORDER BY c.name, c.id")) {
                var n = new long[4];
                for (int i = 0; i < 4; i++) sum[i] += n[i] = r.get(i + 2, Long.class);
                sheet.row(0, "/reports/learning.progress?course=" + r.get(0), r.get(1), whole(n[0]), whole(n[1]), whole(n[2]), whole(n[3]), percent(n[3], n[0]), r.get(6));
            }
            return sheet.total("Total", whole(sum[0]), whole(sum[1]), whole(sum[2]), whole(sum[3]), percent(sum[3], sum[0]), null).done();
        });
    }

    @Bean
    Report learningScores() {
        return new Report("learning.scores", "Quiz scores", "Marked attempts that were submitted on these days. The average is of each person's best score.", LearningTypes.REPORTS, List.of(FROM, TO, WHICH), a -> {
            var sheet = sheet(text("Course"), text("Quiz"), number("People"), number("Attempts"), number("Passed"), number("Passed %"), number("Average best %"), number("Lowest best %"));
            var zone = companies.get().timeZone();
            for (var r : learners("""
                    SELECT course_id, course, (array_agg(quiz ORDER BY last DESC))[1], count(*), sum(tries), count(*) FILTER (WHERE passed), round(avg(best), 1), min(best) FROM (
                        SELECT t.course_id, c.name AS course, a.lesson, a.enrolment_id, max(a.quiz) AS quiz, max(a.submitted_at) AS last, count(*) AS tries, bool_or(a.passed) AS passed, max(a.score) AS best
                          FROM learning.enrolment t JOIN learning.course c ON c.id = t.course_id JOIN learning.attempt a ON a.enrolment_id = t.id""", a.link("course"),
                    " AND a.state = 'MARKED' AND a.submitted_at >= ?::timestamptz AND a.submitted_at < ?::timestamptz GROUP BY t.course_id, c.name, a.lesson, a.enrolment_id) x GROUP BY course_id, course, lesson ORDER BY course, 3",
                    a.date("from").atStartOfDay(zone).toOffsetDateTime(), a.date("to").plusDays(1).atStartOfDay(zone).toOffsetDateTime())) {
                sheet.row(0, link(COURSE, r.get(0)), r.get(1), r.get(2), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), percent(r.get(5, Long.class), r.get(3, Long.class)), r.get(6), r.get(7));
            }
            return sheet.done();
        });
    }

    @Bean
    Report learningOverdue() {
        return new Report("learning.overdue", "Overdue learning", "Who should have finished by now, and exactly what they still need.", LearningTypes.REPORTS, List.of(WHICH), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Learner"), text("Course"), date("Due"), number("Days late"), number("Progress %"), text("Still needed"));
            var rows = learners("SELECT t.id FROM learning.enrolment t", a.link("course"), " AND t.state = 'ACTIVE' AND t.due_on < ?::date ORDER BY t.due_on, t.learner, t.id LIMIT " + (MOST + 1), today).getValues(0, UUID.class);
            for (var id : rows.stream().limit(MOST).toList()) {
                var e = progress.get(id);
                sheet.row(0, link(ENROLMENT, id), e.learner(), e.courseName(), e.due(), whole(ChronoUnit.DAYS.between(e.due(), today)), whole(e.progress()), String.join("; ", progress.standing(e).missing()));
            }
            return (rows.size() > MOST ? sheet.note("Only the " + MOST + " longest overdue are shown. Choose a course to see fewer.") : sheet).done();
        });
    }

    @Bean
    Report learningLater() {
        return new Report("learning.later", "Did the course help", "What people say some weeks after the end, next to what they said on the last day.", LearningTypes.REPORTS, List.of(WHICH), a -> {
            var sheet = sheet(text("Course"), text("Learner"), date("Finished"), number("Stars at the end"), number("Stars later"), text("What they said later"));
            for (var r : learners("SELECT t.id, c.name, t.learner, t.completed_on, f.stars, l.stars, l.text, l.given_at FROM learning.enrolment t JOIN learning.course c ON c.id = t.course_id JOIN learning.later_answer l ON l.enrolment_id = t.id LEFT JOIN learning.feedback f ON f.enrolment_id = t.id",
                    a.link("course"), " ORDER BY c.name, c.id, l.asked_at DESC LIMIT 5000"))
                sheet.row(0, link(ENROLMENT, r.get(0)), r.get(1), r.get(2), r.get(3), r.get(4) == null ? null : whole(r.get(4, Integer.class)), r.get(5) == null ? null : whole(r.get(5, Integer.class)), r.get(7) == null ? "No answer yet" : r.get(6));
            return sheet.done();
        });
    }

    /** For the head of a department. No scores and no answers: only how far people are. */
    @Bean
    Report learningTeam() {
        return new Report("learning.team", "Courses of my team", "How far the people of your own department are, without their scores.", LearningTypes.TEAM, List.of(), a -> {
            var today = companies.get().today();
            var sheet = sheet(text("Person"), text("Course"), text("State"), number("Progress %"), date("Due"), date("Finished"));
            for (var r : db.fetch("""
                    SELECT u.name, c.name, t.state, t.progress, t.due_on, t.completed_on FROM learning.enrolment t JOIN learning.course c ON c.id = t.course_id JOIN platform.app_user u ON u.id = t.user_id
                      JOIN platform.membership o ON o.user_id = t.user_id AND o.company_id = t.company_id AND o.active JOIN platform.membership me ON me.company_id = o.company_id AND me.user_id = ?::uuid AND me.department_id = o.department_id
                     WHERE t.archived_at IS NULL AND t.state <> 'STOPPED' ORDER BY lower(u.name), u.id, t.state, t.due_on, t.id LIMIT 5000""", com.modulyard.platform.Actor.current().userId()))
                sheet.row(0, null, r.get(0), r.get(1), r.get(2).equals("DONE") ? "Finished" : r.get(4) != null && r.get(4, LocalDate.class).isBefore(today) ? "Overdue" : "Learning", whole(r.get(3, Integer.class)), r.get(4), r.get(5));
            return sheet.note("Everybody who has the same department as you under Settings, People.").done();
        });
    }

    @Bean
    Report learningFeedback() {
        return new Report("learning.feedback", "Course feedback", "What people said after they finished.", LearningTypes.REPORTS, List.of(WHICH), a -> {
            var sheet = sheet(text("Course"), text("Learner"), date("Finished"), number("Stars"), text("What they said"));
            String now = null;
            long stars = 0, count = 0;
            for (var r : learners("SELECT t.id, c.name, t.learner, t.completed_on, f.stars, f.text, round(avg(f.stars) OVER (PARTITION BY c.id), 1), count(*) OVER (PARTITION BY c.id), c.id::text FROM learning.enrolment t JOIN learning.course c ON c.id = t.course_id JOIN learning.feedback f ON f.enrolment_id = t.id",
                    a.link("course"), " ORDER BY c.name, c.id, f.given_at DESC LIMIT 5000")) {
                if (!r.get(8).equals(now)) sheet.heading(r.get(1) + ": " + r.get(6) + " of 5 stars, from " + r.get(7) + (r.get(7, Integer.class) == 1 ? " person" : " people"));
                now = r.get(8, String.class);
                sheet.row(1, link(ENROLMENT, r.get(0)), r.get(1), r.get(2), r.get(3), whole(r.get(4, Integer.class)), r.get(5));
                stars += r.get(4, Integer.class);
                count++;
            }
            return (count == 0 ? sheet : sheet.total("Average", null, null, BigDecimal.valueOf(stars).divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP), null)).done();
        });
    }

    @Bean
    Report learningAttendance() {
        return new Report("learning.attendance", "Attendance", "Sessions on these days, and who came. The percentage is of those for whom it was filled in.", LearningTypes.REPORTS, List.of(FROM, TO, WHICH), a -> {
            var limit = access.limit(SESSION + ".view");
            var bound = new ArrayList<Object>(java.util.Arrays.asList(a.date("from"), a.date("to"), a.link("course"), a.link("course")));
            bound.addAll(limit.values());
            var sheet = sheet(text("Session"), text("Course"), number("Places"), number("Taken"), number("Came"), number("Did not come"), number("Came %"));
            var sum = new long[4];
            for (var r : db.fetch("""
                    SELECT t.id, t.name, c.name, t.places, t.taken, count(p.id) FILTER (WHERE p.state = 'CAME'), count(p.id) FILTER (WHERE p.state = 'MISSED')
                      FROM learning.session t JOIN learning.course c ON c.id = t.course_id LEFT JOIN learning.session_place p ON p.session_id = t.id
                     WHERE t.archived_at IS NULL AND t.state = 'PLANNED' AND t.date BETWEEN ?::date AND ?::date AND (?::uuid IS NULL OR t.course_id = ?::uuid)""" + limit.sql() + " GROUP BY t.id, c.name ORDER BY t.starts_at, t.id", bound.toArray())) {
                var n = new long[4];
                for (int i = 0; i < 4; i++) sum[i] += n[i] = r.get(i + 3, Long.class);
                sheet.row(0, link(SESSION, r.get(0)), r.get(1), r.get(2), whole(n[0]), whole(n[1]), whole(n[2]), whole(n[3]), percent(n[2], n[2] + n[3]));
            }
            return sheet.total("Total", null, whole(sum[0]), whole(sum[1]), whole(sum[2]), whole(sum[3]), percent(sum[2], sum[2] + sum[3])).done();
        });
    }
}
