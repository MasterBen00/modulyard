package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Marks, averages, grades and report cards. */
@Component
class Grades {

    record Test(UUID id, String name, String kind, LocalDate date, BigDecimal most, BigDecimal weight, boolean published) {}
    record Given(UUID exam, BigDecimal points, boolean missed, String remark) {}
    record Row(UUID enrolment, UUID student, String name, Integer roll, List<Given> marks, BigDecimal average, String grade) {}
    record Sheet(UUID course, String name, List<Test> tests, List<Row> rows, BigDecimal average, boolean canEdit) {}
    record Entry(UUID exam, UUID enrolment, BigDecimal points, boolean missed, String remark) {}
    record Step(BigDecimal least, String grade, BigDecimal points) {}
    record Made(int made, int kept) {}

    /** The mark of each student in each subject, in percent. A missed test counts zero, one without any mark does not count. */
    static final String AVERAGE = """
            SELECT m.enrolment_id, x.course_id, sum(coalesce(m.points, 0) / x.most * 100 * x.weight) / nullif(sum(x.weight), 0) AS percent
              FROM school.mark m JOIN school.exam x ON x.id = m.exam_id AND x.archived_at IS NULL JOIN school.enrolment e ON e.id = m.enrolment_id JOIN school.course c ON c.id = x.course_id AND c.archived_at IS NULL AND c.class_id = e.class_id
             WHERE (m.missed OR m.points IS NOT NULL)\s""";
    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Settings settings;
    private final Teach teach;
    private final Students students;

    Grades(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Settings settings, Teach teach, Students students) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.settings = settings;
        this.teach = teach;
        this.students = students;
    }

    void may(UUID course) { teach.needCourse(course); }
    static BigDecimal round(BigDecimal n) { return n == null ? null : n.setScale(1, RoundingMode.HALF_UP); }

    /** The grades of the level of this class, best first. */
    List<Step> steps(UUID klass) {
        return db.fetch("SELECT s.least, s.grade, s.points FROM school.scale_step s WHERE s.parent_id = coalesce((SELECT l.scale_id FROM school.class k JOIN school.level l ON l.id = k.level_id WHERE k.id = ?::uuid), (SELECT id FROM school.scale WHERE standard AND archived_at IS NULL)) ORDER BY s.least DESC", klass).map(r -> new Step(r.get(0, BigDecimal.class), r.get(1, String.class), r.get(2, BigDecimal.class)));
    }
    static String grade(List<Step> steps, BigDecimal percent) { return percent == null ? null : steps.stream().filter(s -> round(percent).compareTo(s.least()) >= 0).map(Step::grade).findFirst().orElse(null); }

    // ---- tests

    void checkExam(Draft d) {
        may(d.link("courseId"));
        if (!d.isNew()) may(d.before().link("courseId"));
        d.setIfEmpty("kind", "TEST");
        d.setIfEmpty("most", BigDecimal.valueOf(100));
        d.setIfEmpty("weight", BigDecimal.ONE);
        if (d.number("most").signum() <= 0) d.problem("most", "Use more than zero.");
        if (d.number("weight").signum() < 0) d.problem("weight", "This cannot be below zero.");
        if (d.text("time") != null && !d.text("time").matches("([01][0-9]|2[0-3]):[0-5][0-9]")) d.problem("time", "Enter a time such as 10:15.");
        if (d.link("courseId") == null || d.get("date") == null) return;
        var y = db.fetchSingle("SELECT y.first_day, y.last_day, y.name FROM school.course c JOIN school.class k ON k.id = c.class_id JOIN school.year y ON y.id = k.year_id WHERE c.id = ?::uuid", d.link("courseId"));
        if (d.date("date").isBefore(y.get(0, LocalDate.class)) || d.date("date").isAfter(y.get(1, LocalDate.class))) d.problem("date", "This day is not in the school year " + y.get(2) + ".");
        if (d.isNew()) return;
        var best = db.fetchSingle("SELECT max(points), count(*) FROM school.mark WHERE exam_id = ?::uuid", d.before().id());
        if (best.get(0) != null && best.get(0, BigDecimal.class).compareTo(d.number("most")) > 0) d.problem("most", "Somebody has " + best.get(0, BigDecimal.class).stripTrailingZeros().toPlainString() + " already.");
        if (best.get(1, Integer.class) > 0 && !d.link("courseId").equals(d.before().link("courseId"))) d.problem("courseId", "There are marks already.");
    }
    void publish(Rec x) {
        may(x.link("courseId"));
        if (db.fetchOne("SELECT 1 FROM school.mark WHERE exam_id = ?::uuid AND (missed OR points IS NOT NULL) LIMIT 1", x.id()) == null) throw Problem.conflict("There are no marks yet.");
        records.getObject().set(EXAM, x.id(), Map.of("published", true), "marks published");
    }
    void hide(Rec x) {
        may(x.link("courseId"));
        records.getObject().set(EXAM, x.id(), Map.of("published", false), "marks hidden");
    }

    Sheet sheet(Rec course, LocalDate from, LocalDate to) {
        var tests = db.fetch("SELECT id, name, kind, date, most, weight, published FROM school.exam WHERE course_id = ?::uuid AND archived_at IS NULL AND date BETWEEN ?::date AND ?::date ORDER BY date, id", course.id(), from, to)
                .map(r -> new Test(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, Boolean.class)));
        var marks = db.fetch("SELECT m.enrolment_id, m.exam_id, m.points, m.missed, m.remark FROM school.mark m JOIN school.exam x ON x.id = m.exam_id WHERE x.course_id = ?::uuid AND x.archived_at IS NULL AND x.date BETWEEN ?::date AND ?::date", course.id(), from, to).stream()
                .collect(Collectors.groupingBy(r -> r.get(0, UUID.class), Collectors.mapping(r -> new Given(r.get(1, UUID.class), r.get(2, BigDecimal.class), r.get(3, Boolean.class), r.get(4, String.class)), Collectors.toList())));
        var averages = db.fetch(AVERAGE + "AND x.course_id = ?::uuid AND x.date BETWEEN ?::date AND ?::date GROUP BY 1, 2", course.id(), from, to).intoMap(r -> r.get(0, UUID.class), r -> r.get(2) == null ? BigDecimal.ZERO : r.get(2, BigDecimal.class));
        var steps = steps(course.link("classId"));
        var rows = db.fetch("SELECT e.id, s.id, s.name, e.roll FROM school.enrolment e JOIN school.student s ON s.id = e.student_id WHERE e.class_id = ?::uuid AND e.archived_at IS NULL AND (e.state <> 'LEFT' OR EXISTS (SELECT 1 FROM school.mark m JOIN school.exam x ON x.id = m.exam_id WHERE m.enrolment_id = e.id AND x.course_id = ?::uuid)) ORDER BY e.roll NULLS LAST, s.name", course.link("classId"), course.id())
                .map(r -> new Row(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, Integer.class), marks.getOrDefault(r.get(0, UUID.class), List.of()), round(averages.get(r.get(0, UUID.class))), grade(steps, averages.get(r.get(0, UUID.class)))));
        var all = averages.values();
        return new Sheet(course.id(), course.text("name"), tests, rows, all.isEmpty() ? null : round(all.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(all.size()), 4, RoundingMode.HALF_UP)), teach.mayCourse(course.id()));
    }

    void enter(Rec course, List<Entry> all) {
        may(course.id());
        var tests = db.fetch("SELECT id, most, name FROM school.exam WHERE course_id = ?::uuid AND archived_at IS NULL", course.id()).intoMap(r -> r.get(0, UUID.class), r -> r);
        var known = db.fetch("SELECT id FROM school.enrolment WHERE class_id = ?::uuid AND archived_at IS NULL", course.link("classId")).intoSet(r -> r.get(0, UUID.class));
        for (var e : all) {
            var t = tests.get(e.exam());
            if (t == null || !known.contains(e.enrolment())) throw Problem.notFound();
            if (e.points() != null && (e.points().signum() < 0 || e.points().compareTo(t.get(1, BigDecimal.class)) > 0)) throw Problem.invalidField("points", t.get(2) + " has marks from 0 to " + t.get(1, BigDecimal.class).stripTrailingZeros().toPlainString() + ".");
            var remark = Timetable.blank(e.remark());
            if (remark != null && remark.length() > 500) throw Problem.invalidField("remark", "Use up to 500 characters.");
            if (e.points() == null && !e.missed() && remark == null) db.execute("DELETE FROM school.mark WHERE exam_id = ?::uuid AND enrolment_id = ?::uuid", e.exam(), e.enrolment());
            else db.execute("INSERT INTO school.mark (company_id, exam_id, enrolment_id, points, missed, remark, by_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::numeric, ?, ?, ?::uuid) ON CONFLICT (company_id, exam_id, enrolment_id) DO UPDATE SET points = excluded.points, missed = excluded.missed, remark = excluded.remark, by_id = excluded.by_id, at = now()",
                    Actor.current().requireCompany(), e.exam(), e.enrolment(), e.missed() ? null : e.points(), e.missed(), remark, Actor.current().userId());
        }
    }

    // ---- report cards

    /** Makes a card for everybody in the class, or brings the drafts up to date. Remarks stay, and so do cards that families can see. @param term one term, or null for the whole year */
    Made cards(Rec klass, UUID term) {
        teach.needClass(klass.id(), companies.get().today());
        if (!Actor.current().can(Teach.ALL) && !Actor.current().userId().equals(klass.link("teacherId"))) throw Problem.notAllowed("The class teacher makes the report cards.");
        var year = db.fetchSingle("SELECT name, first_day, last_day FROM school.year WHERE id = ?::uuid", klass.link("yearId"));
        var terms = db.fetch("SELECT name, first_day, last_day, weight, id FROM school.term WHERE parent_id = ?::uuid ORDER BY position", klass.link("yearId"));
        var one = term == null ? null : terms.stream().filter(t -> term.equals(t.get(4))).findFirst().orElseThrow(Problem::notFound);
        var name = one == null ? year.get(0, String.class) : one.get(0, String.class);
        var from = (one == null ? year : one).get(1, LocalDate.class);
        var to = (one == null ? year : one).get(2, LocalDate.class);
        var percents = new HashMap<UUID, Map<UUID, BigDecimal>>();
        if (one != null || terms.isEmpty()) for (var r : db.fetch(AVERAGE + "AND e.class_id = ?::uuid AND x.date BETWEEN ?::date AND ?::date GROUP BY 1, 2", klass.id(), from, to)) { if (r.get(2) != null) percents.computeIfAbsent(r.get(0, UUID.class), k -> new HashMap<>()).put(r.get(1, UUID.class), r.get(2, BigDecimal.class)); }
        else {
            // The mark of the year is made of the terms by their weight. A term without marks does not count.
            var sums = new HashMap<List<UUID>, BigDecimal[]>();
            for (var t : terms) for (var r : db.fetch(AVERAGE + "AND e.class_id = ?::uuid AND x.date BETWEEN ?::date AND ?::date GROUP BY 1, 2", klass.id(), t.get(1), t.get(2))) {
                if (r.get(2) == null) continue;
                var s = sums.computeIfAbsent(List.of(r.get(0, UUID.class), r.get(1, UUID.class)), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                s[0] = s[0].add(r.get(2, BigDecimal.class).multiply(t.get(3, BigDecimal.class)));
                s[1] = s[1].add(t.get(3, BigDecimal.class));
            }
            sums.forEach((k, s) -> { if (s[1].signum() > 0) percents.computeIfAbsent(k.get(0), x -> new HashMap<>()).put(k.get(1), s[0].divide(s[1], 6, RoundingMode.HALF_UP)); });
        }
        if (percents.isEmpty()) throw Problem.conflict("There are no marks in this time yet.");
        var courses = db.fetch("SELECT c.id, j.name, c.weight, u.name FROM school.course c JOIN school.subject j ON j.id = c.subject_id LEFT JOIN platform.app_user u ON u.id = c.teacher_id WHERE c.class_id = ?::uuid AND c.archived_at IS NULL ORDER BY j.name", klass.id());
        var steps = steps(klass.id());
        var people = db.fetch("""
                SELECT e.id, s.name, (SELECT count(DISTINCT a.date) FROM school.attendance a WHERE a.enrolment_id = e.id AND a.date BETWEEN ?::date AND ?::date AND a.state IN ('ABSENT', 'EXCUSED')), (SELECT count(*) FROM school.attendance a WHERE a.enrolment_id = e.id AND a.date BETWEEN ?::date AND ?::date AND a.state = 'LATE')
                  FROM school.enrolment e JOIN school.student s ON s.id = e.student_id WHERE e.class_id = ?::uuid AND e.archived_at IS NULL AND e.state <> 'LEFT' AND e.starts_on <= ?::date ORDER BY e.roll NULLS LAST, s.name""", from, to, from, to, klass.id(), to);
        var averages = new HashMap<UUID, BigDecimal>();
        for (var p : people) {
            BigDecimal sum = BigDecimal.ZERO, weight = BigDecimal.ZERO;
            for (var c : courses) { var n = percents.getOrDefault(p.get(0, UUID.class), Map.of()).get(c.get(0, UUID.class)); if (n != null) { sum = sum.add(n.multiply(c.get(2, BigDecimal.class))); weight = weight.add(c.get(2, BigDecimal.class)); } }
            if (weight.signum() > 0) averages.put(p.get(0, UUID.class), round(sum.divide(weight, 6, RoundingMode.HALF_UP)));
        }
        int made = 0, kept = 0;
        for (var p : people) {
            var id = p.get(0, UUID.class);
            var old = db.fetchOne("SELECT id, state FROM school.report_card WHERE enrolment_id = ?::uuid AND first_day = ?::date AND last_day = ?::date AND archived_at IS NULL", id, from, to);
            if (old != null && old.get(1).equals("PUBLISHED")) { kept++; continue; }
            var remarks = old == null ? Map.<String, Object>of() : records.getObject().get(CARD, old.get(0, UUID.class)).lines("subjects").stream().filter(l -> l.get("remark") != null).collect(Collectors.toMap(l -> (String) l.get("subject"), l -> l.get("remark"), (a, b) -> a));
            var lines = new ArrayList<Map<String, Object>>();
            for (var c : courses) {
                var n = round(percents.getOrDefault(id, Map.of()).get(c.get(0, UUID.class)));
                if (n == null && remarks.get(c.get(1, String.class)) == null) continue;
                lines.add(Students.with("subject", c.get(1), "percent", n, "grade", grade(steps, n), "teacher", c.get(3), "remark", remarks.get(c.get(1, String.class))));
            }
            var average = averages.get(id);
            int place = average == null ? 0 : 1 + (int) averages.values().stream().filter(a -> a.compareTo(average) > 0).count();
            var values = Students.with("name", p.get(1) + ", " + name, "enrolmentId", id, "term", name, "firstDay", from, "lastDay", to, "subjects", lines, "average", average, "grade", grade(steps, average), "passed", average != null && average.compareTo(settings.get().passPercent()) >= 0,
                    "place", settings.get().showPlace() && average != null ? place : null, "outOf", settings.get().showPlace() && average != null ? averages.size() : null, "daysAbsent", p.get(2, Integer.class), "daysLate", p.get(3, Integer.class));
            if (old == null) { values.put("state", "DRAFT"); records.getObject().make(CARD, values); } else records.getObject().set(CARD, old.get(0, UUID.class), values, "brought up to date");
            made++;
        }
        return new Made(made, kept);
    }
    private void mayCard(Rec card) {
        if (Actor.current().can(Teach.ALL)) return;
        if (db.fetchOne("SELECT 1 FROM school.enrolment e JOIN school.class k ON k.id = e.class_id WHERE e.id = ?::uuid AND k.teacher_id = ?::uuid LIMIT 1", card.link("enrolmentId"), Actor.current().userId()) == null) throw Problem.notAllowed("The class teacher does this.");
    }
    void publishCard(Rec card) {
        mayCard(card);
        records.getObject().set(CARD, card.id(), Students.with("state", "PUBLISHED", "publishedAt", java.time.OffsetDateTime.now()), "published");
        var s = db.fetchSingle("SELECT s.id, s.name FROM school.enrolment e JOIN school.student s ON s.id = e.student_id WHERE e.id = ?::uuid", card.link("enrolmentId"));
        for (var g : teach.family(s.get(0, UUID.class))) students.mail(g.email(), "Report card of " + s.get(1), "Hello " + g.name() + ",\n\nthe report card of " + s.get(1) + ", " + card.text("term") + ", is on your page:\n" + students.page(g.id(), null));
    }
    void takeBackCard(Rec card) {
        mayCard(card);
        records.getObject().set(CARD, card.id(), Students.with("state", "DRAFT", "publishedAt", null), "taken back");
    }
}
