package com.modulyard.school.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.school.School.*;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SchoolReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    private final DSLContext db;

    SchoolReports(DSLContext db) { this.db = db; }

    private static BigDecimal n(Object value) { return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString()); }
    private static BigDecimal percent(BigDecimal part, BigDecimal all) { return all.signum() <= 0 ? null : part.movePointRight(2).divide(all, 1, RoundingMode.HALF_UP); }

    @Bean
    Report schoolClasses() {
        return new Report("school.classes", "Classes", "How many students each class of this year has, and how many places are free.", SchoolTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Class"), text("Level"), text("Class teacher"), number("Students"), number("Girls"), number("Boys"), number("Seats"), number("Free"));
            BigDecimal students = BigDecimal.ZERO, girls = BigDecimal.ZERO, boys = BigDecimal.ZERO, seats = BigDecimal.ZERO, free = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT k.id, k.name, l.name, u.name, count(s.id), count(s.id) FILTER (WHERE s.sex = 'GIRL'), count(s.id) FILTER (WHERE s.sex = 'BOY'), k.seats FROM school.class k JOIN school.level l ON l.id = k.level_id LEFT JOIN platform.app_user u ON u.id = k.teacher_id LEFT JOIN school.enrolment e ON e.class_id = k.id AND e.state = 'ACTIVE' AND e.archived_at IS NULL LEFT JOIN school.student s ON s.id = e.student_id"
                    + " WHERE k.archived_at IS NULL AND k.year_id = (SELECT id FROM school.year WHERE archived_at IS NULL ORDER BY last_day < current_date, abs(first_day - current_date) LIMIT 1) GROUP BY k.id, l.id, u.name ORDER BY l.place, k.name")) {
                var left = r.get(7) == null ? null : n(r.get(7)).subtract(n(r.get(4)));
                sheet.row(0, "/r/" + CLASS + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), left);
                students = students.add(n(r.get(4)));
                girls = girls.add(n(r.get(5)));
                boys = boys.add(n(r.get(6)));
                seats = seats.add(n(r.get(7)));
                free = free.add(n(left));
            }
            return sheet.total("Total", null, null, students, girls, boys, seats, free).done();
        });
    }

    @Bean
    Report schoolAttendance() {
        return new Report("school.attendance", "Attendance by class", "How much of the time students were at school. A day counts once, also when the register is taken in every lesson.", SchoolTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Class"), number("Days marked"), number("At school, %"), number("Absent"), number("Excused"), number("Late"));
            var sum = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("SELECT k.id, k.name, count(*), count(*) FILTER (WHERE d.state = 'ABSENT'), count(*) FILTER (WHERE d.state = 'EXCUSED'), count(*) FILTER (WHERE d.state = 'LATE') FROM (SELECT enrolment_id, date, min(state) AS state FROM school.attendance WHERE date BETWEEN ?::date AND ?::date GROUP BY 1, 2) d JOIN school.enrolment e ON e.id = d.enrolment_id JOIN school.class k ON k.id = e.class_id GROUP BY k.id, k.name ORDER BY k.name", a.date("from"), a.date("to"))) {
                var here = n(r.get(2)).subtract(n(r.get(3))).subtract(n(r.get(4)));
                sheet.row(0, "/r/" + CLASS + "/" + r.get(0), r.get(1), r.get(2), percent(here, n(r.get(2))), r.get(3), r.get(4), r.get(5));
                for (int i = 0; i < 4; i++) sum[i] = sum[i].add(n(r.get(i + 2)));
            }
            return sheet.total("Total", sum[0], percent(sum[0].subtract(sum[1]).subtract(sum[2]), sum[0]), sum[1], sum[2], sum[3]).done();
        });
    }

    @Bean
    Report schoolAbsent() {
        return new Report("school.absent", "Who misses the most", "Students with the most days away in this time, those without a reason first.", SchoolTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Student"), text("Class"), number("Absent"), number("Excused"), number("Late"), number("At school, %"), date("Last day away"));
            for (var r : db.fetch("SELECT s.id, s.name, k.name, count(*) FILTER (WHERE d.state = 'ABSENT'), count(*) FILTER (WHERE d.state = 'EXCUSED'), count(*) FILTER (WHERE d.state = 'LATE'), count(*), max(d.date) FILTER (WHERE d.state IN ('ABSENT', 'EXCUSED')) FROM (SELECT enrolment_id, date, min(state) AS state FROM school.attendance WHERE date BETWEEN ?::date AND ?::date GROUP BY 1, 2) d JOIN school.enrolment e ON e.id = d.enrolment_id JOIN school.student s ON s.id = e.student_id JOIN school.class k ON k.id = e.class_id"
                    + " GROUP BY s.id, s.name, k.name HAVING count(*) FILTER (WHERE d.state <> 'HERE') > 0 ORDER BY 4 DESC, 5 DESC, 6 DESC, s.name LIMIT 500", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + STUDENT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), percent(n(r.get(6)).subtract(n(r.get(3))).subtract(n(r.get(4))), n(r.get(6))), r.get(7));
            return sheet.done();
        });
    }

    @Bean
    Report schoolMarks() {
        return new Report("school.marks", "Marks by subject", "The average of every subject of every class, and how many students are below the mark to pass.", SchoolTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Subject of a class"), text("Teacher"), number("Tests"), number("Students"), number("Average, %"), number("Best, %"), number("Lowest, %"), number("Below pass"));
            var pass = db.fetchSingle("SELECT coalesce((SELECT pass_percent FROM school.settings), 40)").get(0, BigDecimal.class);
            for (var r : db.fetch("SELECT c.id, c.name, u.name, (SELECT count(*) FROM school.exam x WHERE x.course_id = c.id AND x.archived_at IS NULL AND x.date BETWEEN ?::date AND ?::date), count(*), round(avg(p.percent), 1), round(max(p.percent), 1), round(min(p.percent), 1), count(*) FILTER (WHERE round(p.percent, 1) < ?::numeric) FROM (" + Grades.AVERAGE
                    + "AND x.date BETWEEN ?::date AND ?::date GROUP BY 1, 2) p JOIN school.course c ON c.id = p.course_id LEFT JOIN platform.app_user u ON u.id = c.teacher_id GROUP BY c.id, u.name ORDER BY c.name", a.date("from"), a.date("to"), pass, a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + COURSE + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
            return sheet.done();
        });
    }

    @Bean
    Report schoolFees() {
        return new Report("school.fees", "Fees and payments", "What each student was charged and what came in, whole years that touch this time. Open amounts first.", SchoolTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Student"), text("Who pays"), money("Charged"), money("Paid"), money("Open"));
            BigDecimal charged = BigDecimal.ZERO, paid = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT e.id, e.name, c.name, x.charged, x.paid FROM school.enrolment e JOIN school.year y ON y.id = e.year_id JOIN accounting.running_bill b ON b.record_type = 'school.enrolment' AND b.record_id = e.id JOIN contacts.contact c ON c.id = b.contact_id
                      CROSS JOIN LATERAL (SELECT coalesce((SELECT sum(k.amount) FROM accounting.running_charge k WHERE k.bill_id = b.id), 0) AS charged, coalesce((SELECT sum(CASE t.kind WHEN 'REFUND' THEN -t.amount ELSE t.amount END) FROM accounting.running_payment p JOIN accounting.receipt t ON t.id = p.receipt_id AND t.state = 'POSTED' WHERE p.bill_id = b.id), 0) AS paid) x
                     WHERE e.archived_at IS NULL AND y.first_day <= ?::date AND y.last_day >= ?::date AND (x.charged <> 0 OR x.paid <> 0) ORDER BY x.charged - x.paid DESC, e.name""", a.date("to"), a.date("from"))) {
                sheet.row(0, "/r/" + ENROLMENT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), n(r.get(3)).subtract(n(r.get(4))));
                charged = charged.add(n(r.get(3)));
                paid = paid.add(n(r.get(4)));
            }
            return sheet.total("Total", null, charged, paid, charged.subtract(paid)).done();
        });
    }

    @Bean
    Report schoolApplications() {
        return new Report("school.applications", "Applications by level", "How many families applied in this time and what became of it.", SchoolTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Level"), number("Applications"), number("Still open"), number("Offered or accepted"), number("Students now"), number("Refused"), number("Withdrawn"), number("Became students, %"));
            for (var r : db.fetch("SELECT l.id, l.name, count(*), count(*) FILTER (WHERE t.state IN ('NEW', 'INVITED', 'WAITING')), count(*) FILTER (WHERE t.state IN ('OFFERED', 'ACCEPTED')), count(*) FILTER (WHERE t.state = 'ENROLLED'), count(*) FILTER (WHERE t.state = 'REFUSED'), count(*) FILTER (WHERE t.state = 'WITHDRAWN') FROM school.application t JOIN school.level l ON l.id = t.level_id WHERE t.archived_at IS NULL AND t.created_at::date BETWEEN ?::date AND ?::date GROUP BY l.id ORDER BY l.place, l.name", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + LEVEL + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), percent(n(r.get(5)), n(r.get(2))));
            return sheet.done();
        });
    }

    @Bean
    Report schoolTeachers() {
        return new Report("school.teachers", "Lessons by teacher", "Lessons each week as planned and on the timetable, and how many lessons of others they gave in this time.", SchoolTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Teacher"), number("Classes"), number("Planned each week"), number("On the timetable"), number("For others"), number("Days away"));
            for (var r : db.fetch("""
                    SELECT u.id, u.name, count(DISTINCT c.class_id), sum(c.lessons), (SELECT count(*) FROM school.slot s WHERE s.teacher_id = u.id AND s.year_id = k.year_id), (SELECT count(*) FROM school.cover x WHERE x.teacher_id = u.id AND x.date BETWEEN ?::date AND ?::date),
                           (SELECT coalesce(sum(least(w.last_day, ?::date) - greatest(w.first_day, ?::date) + 1), 0) FROM school.away w WHERE w.member_id = u.id AND w.archived_at IS NULL AND w.first_day <= ?::date AND w.last_day >= ?::date)
                      FROM school.course c JOIN school.class k ON k.id = c.class_id AND k.archived_at IS NULL JOIN platform.app_user u ON u.id = c.teacher_id WHERE c.archived_at IS NULL AND k.year_id = (SELECT id FROM school.year WHERE archived_at IS NULL ORDER BY last_day < current_date, abs(first_day - current_date) LIMIT 1)
                     GROUP BY u.id, u.name, k.year_id ORDER BY 4 DESC, u.name""", a.date("from"), a.date("to"), a.date("to"), a.date("from"), a.date("to"), a.date("from")))
                sheet.row(0, null, r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
            return sheet.done();
        });
    }
}
