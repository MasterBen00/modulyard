package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the screens of the school need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/school")
class SchoolController {

    record Term(UUID id, String name, LocalDate firstDay, LocalDate lastDay) {}
    record Year(UUID id, String name, LocalDate firstDay, LocalDate lastDay, boolean now, List<Term> terms) {}
    record Course(UUID id, String subject, String code, String colour, UUID teacher, String teacherName, int lessons, int placed, String room, boolean split, boolean mine) {}
    /** @param marked how many are in the register of the day; @param missing of these, absent with or without a reason */
    record Class(UUID id, String name, String level, String teacher, String room, int students, Integer seats, int marked, int missing, int late, boolean mine) {}
    record Exam(UUID id, String name, String kind, LocalDate date, String time, UUID course, String courseName, int marks, int students, boolean published) {}
    record Work(UUID id, String name, LocalDate dueOn, String courseName, int answers, boolean online) {}
    record Birthday(UUID id, String name, String klass) {}
    record Lesson(Timetable.Today today, boolean marked) {}
    record Day(LocalDate date, LocalDate today, String closed, boolean byLesson, boolean all, List<Lesson> lessons, List<Class> classes, List<Exam> exams, List<Work> homework, List<Birthday> birthdays, int uncovered, int applications) {}
    record Register(UUID klass, String name, LocalDate date, String closed, boolean byLesson, List<Timetable.Today> lessons, UUID period, List<Teach.Pupil> pupils, boolean canEdit) {}
    record Marked(UUID klass, LocalDate date, UUID period, List<Teach.Mark> marks) {}
    record Table(List<String> days, List<Timetable.Period> periods, List<Timetable.Lesson> lessons, List<Course> courses, boolean canEdit) {}
    record Put(UUID course, String day, UUID period, UUID moved) {}
    record FillIn(UUID year, UUID klass) {}
    record Cover(UUID slot, LocalDate date, UUID teacher, boolean cancelled, String room, String note) {}
    record CoverDay(LocalDate date, String closed, List<Timetable.Today> lessons, boolean canEdit) {}
    record Marks(UUID course, List<Grades.Entry> marks) {}
    record Cards(UUID klass, UUID term) {}
    record Leave(LocalDate on, String why, boolean finished) {}
    record Count(int count) {}
    record Id(UUID id) {}
    record Address(String address) {}
    record Subject(UUID course, String name, BigDecimal percent, String grade) {}
    record Missed(LocalDate date, String state, String note, Integer minutes) {}
    record Person(UUID contact, String name, String relation, String phone, String email, boolean collects) {}
    record Sibling(UUID id, String name, String klass) {}
    record About(UUID enrolment, UUID klass, String className, String yearName, Integer roll, List<Person> family, List<Sibling> siblings, List<Subject> subjects, BigDecimal average, int days, int absent, int excused, int late, List<Missed> missed, int points, List<Course> courses) {}
    record Mover(UUID enrolment, UUID student, String name, Integer roll, BigDecimal average, Boolean passed, String how, UUID to) {}
    record Next(UUID klass, String name, UUID year, String yearName, UUID nextLevel, String nextLevelName, List<Mover> students, List<Target> targets) {}
    record Target(UUID id, String name, UUID level, UUID year, Integer free) {}
    record Copy(UUID from) {}
    record Enrol(UUID klass) {}
    record Said(UUID student, boolean yes, String text) {}
    record Homework(String name, boolean online, boolean canEdit, List<Teach.Answer> answers) {}
    record Judge(List<Teach.Judged> answers) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Timetable timetable;
    private final Teach teach;
    private final Grades grades;
    private final Students students;
    private final Families families;
    private final Fees fees;
    private final Access access;

    SchoolController(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Timetable timetable, Teach teach, Grades grades, Students students, Families families, Fees fees, Access access) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.timetable = timetable;
        this.teach = teach;
        this.grades = grades;
        this.students = students;
        this.families = families;
        this.fees = fees;
        this.access = access;
    }

    private static void need(String permission) { Actor.current().require(permission); }
    private static UUID me() { return Actor.current().userId(); }

    // ---- years and the day

    @GetMapping("/years")
    List<Year> years() {
        need(CLASS + ".view");
        return transaction.execute(t -> {
            var now = students.year();
            var terms = db.fetch("SELECT parent_id, id, name, first_day, last_day FROM school.term ORDER BY position").intoGroups(r -> r.get(0, UUID.class), r -> new Term(r.get(1, UUID.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, LocalDate.class)));
            return db.fetch("SELECT id, name, first_day, last_day FROM school.year WHERE archived_at IS NULL ORDER BY first_day DESC").map(r -> new Year(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(0).equals(now), terms.getOrDefault(r.get(0, UUID.class), List.of())));
        });
    }

    private List<Class> classes(UUID year, LocalDate date) {
        return db.fetch("""
                SELECT k.id, k.name, l.name, u.name, k.room, k.seats, n.students, a.marked, a.missing, a.late, k.teacher_id = ?::uuid OR EXISTS (SELECT 1 FROM school.course c WHERE c.class_id = k.id AND c.teacher_id = ?::uuid AND c.archived_at IS NULL)
                  FROM school.class k JOIN school.level l ON l.id = k.level_id LEFT JOIN platform.app_user u ON u.id = k.teacher_id
                  CROSS JOIN LATERAL (SELECT count(*) AS students FROM school.enrolment e WHERE e.class_id = k.id AND e.state = 'ACTIVE' AND e.archived_at IS NULL) n
                  CROSS JOIN LATERAL (SELECT count(DISTINCT t.enrolment_id) AS marked, count(DISTINCT t.enrolment_id) FILTER (WHERE t.state IN ('ABSENT', 'EXCUSED')) AS missing, count(DISTINCT t.enrolment_id) FILTER (WHERE t.state = 'LATE') AS late FROM school.attendance t JOIN school.enrolment e ON e.id = t.enrolment_id WHERE e.class_id = k.id AND t.date = ?::date) a
                 WHERE k.year_id = ?::uuid AND k.archived_at IS NULL ORDER BY l.place, k.name""", me(), me(), date, year)
                .map(r -> new Class(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(6, Integer.class), r.get(5, Integer.class), r.get(7, Integer.class), r.get(8, Integer.class), r.get(9, Integer.class), Boolean.TRUE.equals(r.get(10, Boolean.class))));
    }

    @GetMapping("/day")
    Day day(@RequestParam(required = false) LocalDate date, @RequestParam(defaultValue = "false") boolean all) {
        need(CLASS + ".view");
        return transaction.execute(t -> {
            var today = companies.get().today();
            var on = date == null ? today : date;
            boolean mayAll = Actor.current().can(Teach.ALL);
            boolean every = all && mayAll;
            var closed = timetable.closed(on);
            var lessons = every ? timetable.day(on, "") : timetable.day(on, "AND (s.teacher_id = ?::uuid AND x.teacher_id IS NULL OR x.teacher_id = ?::uuid)", me(), me());
            var done = db.fetch("SELECT DISTINCT e.class_id, a.period_id FROM school.attendance a JOIN school.enrolment e ON e.id = a.enrolment_id WHERE a.date = ?::date", on).intoSet(r -> r.get(0) + "|" + r.get(1));
            boolean by = settings.get().byLesson();
            var year = students.year();
            var classes = year == null ? List.<Class>of() : classes(year, on).stream().filter(c -> every || c.mine()).toList();
            var ids = classes.stream().map(Class::id).toArray(UUID[]::new);
            var exams = db.fetch("""
                    SELECT x.id, x.name, x.kind, x.date, x.time, c.id, c.name, (SELECT count(*) FROM school.mark m WHERE m.exam_id = x.id AND (m.missed OR m.points IS NOT NULL)), (SELECT count(*) FROM school.enrolment e WHERE e.class_id = c.class_id AND e.state = 'ACTIVE' AND e.archived_at IS NULL), x.published
                      FROM school.exam x JOIN school.course c ON c.id = x.course_id JOIN school.class k ON k.id = c.class_id WHERE x.archived_at IS NULL AND k.id = ANY(?::uuid[]) AND (? OR c.teacher_id = ?::uuid OR k.teacher_id = ?::uuid) AND (x.date BETWEEN ?::date AND ?::date + 14 OR x.date BETWEEN ?::date - 60 AND ?::date AND NOT x.published) ORDER BY x.date, c.name LIMIT 60""", ids, every, me(), me(), on, on, on, on)
                    .map(r -> new Exam(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, String.class), r.get(7, Integer.class), r.get(8, Integer.class), r.get(9, Boolean.class)));
            var work = db.fetch("SELECT h.id, h.name, h.due_on, c.name, (SELECT count(*) FROM school.hand_in i WHERE i.homework_id = h.id AND i.text IS NOT NULL), h.answer FROM school.homework h JOIN school.course c ON c.id = h.course_id WHERE h.archived_at IS NULL AND c.class_id = ANY(?::uuid[]) AND (? OR c.teacher_id = ?::uuid) AND h.due_on BETWEEN ?::date - 3 AND ?::date + 7 ORDER BY h.due_on, c.name LIMIT 60", ids, every, me(), on, on)
                    .map(r -> new Work(r.get(0, UUID.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, Boolean.class)));
            var born = db.fetch("SELECT s.id, s.name, k.name FROM school.student s JOIN school.enrolment e ON e.student_id = s.id AND e.state = 'ACTIVE' AND e.archived_at IS NULL JOIN school.class k ON k.id = e.class_id WHERE k.id = ANY(?::uuid[]) AND to_char(s.born, 'MMDD') = to_char(?::date, 'MMDD') ORDER BY s.name", ids, on).map(r -> new Birthday(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)));
            int uncovered = Actor.current().can(SchoolTypes.PLAN) ? (int) timetable.day(on, "").stream().filter(l -> l.away() && l.cover() == null && !l.cancelled()).count() : 0;
            int waiting = Actor.current().can(APPLICATION + ".edit") ? db.fetchSingle("SELECT count(*) FROM school.application WHERE state = 'NEW' AND archived_at IS NULL").get(0, Integer.class) : 0;
            return new Day(on, today, closed, by, mayAll, lessons.stream().map(l -> new Lesson(l, done.contains(l.lesson().klass() + "|" + (by ? l.lesson().period() : null)))).toList(), classes, exams, work, born, uncovered, waiting);
        });
    }

    @GetMapping("/classes") List<Class> classes(@RequestParam UUID year) { need(CLASS + ".view"); return transaction.execute(t -> classes(year, companies.get().today())); }

    @GetMapping("/register")
    Register register(@RequestParam UUID klass, @RequestParam LocalDate date, @RequestParam(required = false) UUID period) {
        need(STUDENT + ".view");
        return transaction.execute(t -> {
            var k = records.get(CLASS, klass);
            var closed = timetable.closed(date);
            var lessons = timetable.day(date, "AND s.class_id = ?::uuid", klass).stream().filter(l -> !l.cancelled()).toList();
            boolean by = settings.get().byLesson();
            var at = !by ? null : period != null ? period : lessons.isEmpty() ? null : lessons.getFirst().lesson().period();
            return new Register(klass, k.text("name"), date, closed, by, lessons, at, by && at == null ? List.of() : teach.register(klass, date, at), closed == null && !date.isAfter(companies.get().today()) && teach.mayClass(klass, date));
        });
    }
    @PutMapping("/register") void mark(@RequestBody Marked m) { transaction.executeWithoutResult(t -> teach.mark(m.klass(), m.date(), m.period(), m.marks())); }

    // ---- timetable and cover

    private List<Course> courses(String where, UUID id) {
        return db.fetch("SELECT c.id, j.name, j.code, j.colour, c.teacher_id, u.name, c.lessons, (SELECT count(*) FROM school.slot s WHERE s.course_id = c.id), c.room, c.split, k.name FROM school.course c JOIN school.subject j ON j.id = c.subject_id JOIN school.class k ON k.id = c.class_id LEFT JOIN platform.app_user u ON u.id = c.teacher_id WHERE c.archived_at IS NULL AND " + where + " ORDER BY j.name", id)
                .map(r -> new Course(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, String.class), r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, String.class), r.get(9, Boolean.class), teach.mayCourse(r.get(0, UUID.class))));
    }
    @GetMapping("/timetable")
    Table timetable(@RequestParam(required = false) UUID klass, @RequestParam(required = false) UUID teacher, @RequestParam(required = false) UUID year) {
        need(CLASS + ".view");
        if (klass == null && (teacher == null || year == null)) throw Problem.invalidField("klass", "Choose a class or a teacher.");
        return transaction.execute(t -> new Table(settings.get().lessonDays(), timetable.periods(), klass != null ? timetable.ofClass(klass) : timetable.ofTeacher(teacher, year), klass == null ? List.of() : courses("c.class_id = ?::uuid", klass), Actor.current().can(SchoolTypes.PLAN)));
    }
    @PostMapping("/lessons") Id put(@RequestBody Put p) { need(SchoolTypes.PLAN); return transaction.execute(t -> new Id(timetable.put(p.course(), p.day(), p.period(), p.moved()))); }
    @DeleteMapping("/lessons/{id}") void take(@PathVariable UUID id) { need(SchoolTypes.PLAN); transaction.executeWithoutResult(t -> timetable.take(id)); }
    @PostMapping("/timetable/fill") Timetable.Filled fill(@RequestBody FillIn f) { need(SchoolTypes.PLAN); if (f.year() == null) throw Problem.invalidField("year", "Choose a school year."); return transaction.execute(t -> timetable.fill(f.year(), f.klass())); }
    @PostMapping("/timetable/clear") Count clear(@RequestBody FillIn f) {
        need(SchoolTypes.PLAN);
        if (f.klass() == null) throw Problem.invalidField("klass", "Choose a class.");
        return transaction.execute(t -> new Count(db.execute("DELETE FROM school.slot WHERE class_id = ?::uuid", f.klass())));
    }
    @GetMapping("/cover") CoverDay cover(@RequestParam(required = false) LocalDate date) {
        need(CLASS + ".view");
        return transaction.execute(t -> { var on = date == null ? companies.get().today() : date; return new CoverDay(on, timetable.closed(on), timetable.day(on, "").stream().filter(l -> l.away() || l.cover() != null || l.cancelled() || l.note() != null).toList(), Actor.current().can(SchoolTypes.PLAN)); });
    }
    @GetMapping("/cover/free") List<Timetable.Free> free(@RequestParam UUID slot, @RequestParam LocalDate date) { need(SchoolTypes.PLAN); return transaction.execute(t -> timetable.free(slot, date)); }
    @PutMapping("/cover") void cover(@RequestBody Cover c) { need(SchoolTypes.PLAN); transaction.executeWithoutResult(t -> timetable.cover(c.slot(), c.date(), c.teacher(), c.cancelled(), c.room(), c.note())); }

    // ---- marks and report cards

    @GetMapping("/courses") List<Course> courses(@RequestParam UUID klass) { need(CLASS + ".view"); return transaction.execute(t -> courses("c.class_id = ?::uuid", klass)); }
    @GetMapping("/marks") Grades.Sheet marks(@RequestParam UUID course, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        need(EXAM + ".view");
        return transaction.execute(t -> { var c = records.get(COURSE, course); teach.needCourse(course); return grades.sheet(c, from, to); });
    }
    @PutMapping("/marks") void marks(@RequestBody Marks m) { transaction.executeWithoutResult(t -> grades.enter(records.get(COURSE, m.course()), m.marks())); }
    @PostMapping("/cards") Grades.Made cards(@RequestBody Cards c) { need(CARD + ".edit"); return transaction.execute(t -> grades.cards(records.get(CLASS, c.klass()), c.term())); }
    @PostMapping("/cards/publish") Count publish(@RequestBody Cards c) {
        need(CARD + ".edit");
        return transaction.execute(t -> {
            records.get(CLASS, c.klass());
            var all = db.fetch("SELECT r.id FROM school.report_card r JOIN school.enrolment e ON e.id = r.enrolment_id JOIN school.year y ON y.id = e.year_id LEFT JOIN school.term m ON m.id = ?::uuid WHERE e.class_id = ?::uuid AND r.state = 'DRAFT' AND r.archived_at IS NULL AND r.first_day = coalesce(m.first_day, y.first_day) AND r.last_day = coalesce(m.last_day, y.last_day) ORDER BY e.roll", c.term(), c.klass()).getValues(0, UUID.class);
            if (all.isEmpty()) throw Problem.conflict("There are no report cards to publish.");
            all.forEach(id -> records.act(CARD, id, "publish"));
            return new Count(all.size());
        });
    }

    // ---- homework, notices

    @GetMapping("/homework/{id}") Homework homework(@PathVariable UUID id) { return transaction.execute(t -> { var h = records.get(HOMEWORK, id); return new Homework(h.text("name"), h.yes("answer"), teach.mayCourse(h.link("courseId")), teach.answers(h)); }); }
    @PutMapping("/homework/{id}") void judge(@PathVariable UUID id, @RequestBody Judge j) { transaction.executeWithoutResult(t -> teach.judge(records.get(HOMEWORK, id), j.answers())); }
    @GetMapping("/notices/{id}") List<Families.Reply> replies(@PathVariable UUID id) { return transaction.execute(t -> families.replies(records.get(NOTICE, id))); }
    @PostMapping("/notices/{id}") void answer(@PathVariable UUID id, @RequestBody Said s) { need(NOTICE + ".edit"); transaction.executeWithoutResult(t -> { var n = records.get(NOTICE, id); access.edit(NOTICE, n); families.answer(n, s.student(), null, s.yes(), s.text()); }); }

    // ---- students

    @GetMapping("/students/{id}")
    About about(@PathVariable UUID id) {
        return transaction.execute(t -> {
            records.get(STUDENT, id);
            var family = db.fetch("SELECT c.id, c.name, g.relation, c.phone, c.email, g.collects FROM school.guardian g JOIN contacts.contact c ON c.id = g.contact_id WHERE g.parent_id = ?::uuid ORDER BY g.position", id).map(r -> new Person(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, Boolean.class)));
            var siblings = db.fetch("SELECT DISTINCT s.id, s.name, (SELECT k.name FROM school.enrolment e JOIN school.class k ON k.id = e.class_id WHERE e.student_id = s.id AND e.state = 'ACTIVE' AND e.archived_at IS NULL ORDER BY e.starts_on DESC LIMIT 1) FROM school.guardian g JOIN school.guardian o ON o.contact_id = g.contact_id AND o.parent_id <> g.parent_id JOIN school.student s ON s.id = o.parent_id AND s.state = 'ACTIVE' AND s.archived_at IS NULL WHERE g.parent_id = ?::uuid ORDER BY s.name", id).map(r -> new Sibling(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class)));
            int points = db.fetchSingle("SELECT coalesce(sum(points), 0) FROM school.behaviour WHERE student_id = ?::uuid AND archived_at IS NULL AND date > ?::date - 365", id, companies.get().today()).get(0, Integer.class);
            var e = db.fetchOne("SELECT e.id, k.id, k.name, y.name, e.roll FROM school.enrolment e JOIN school.class k ON k.id = e.class_id JOIN school.year y ON y.id = e.year_id WHERE e.student_id = ?::uuid AND e.archived_at IS NULL ORDER BY y.last_day < ?::date, abs(y.first_day - ?::date) LIMIT 1", id, companies.get().today(), companies.get().today());
            if (e == null) return new About(null, null, null, null, null, family, siblings, List.of(), null, 0, 0, 0, 0, List.of(), points, List.of());
            var enrolment = e.get(0, UUID.class);
            var klass = e.get(1, UUID.class);
            boolean marks = Actor.current().can(EXAM + ".view");
            var subjects = marks ? subjects(enrolment, klass, false) : List.<Subject>of();
            var a = db.fetchSingle("SELECT count(DISTINCT date), count(DISTINCT date) FILTER (WHERE state = 'ABSENT'), count(DISTINCT date) FILTER (WHERE state = 'EXCUSED'), count(*) FILTER (WHERE state = 'LATE') FROM school.attendance WHERE enrolment_id = ?::uuid", enrolment);
            var missed = db.fetch("SELECT date, state, note, minutes FROM school.attendance WHERE enrolment_id = ?::uuid AND state <> 'HERE' ORDER BY date DESC, id LIMIT 12", enrolment).map(r -> new Missed(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class)));
            return new About(enrolment, klass, e.get(2, String.class), e.get(3, String.class), e.get(4, Integer.class), family, siblings, subjects, average(enrolment, false), a.get(0, Integer.class), a.get(1, Integer.class), a.get(2, Integer.class), a.get(3, Integer.class), missed, points, courses("c.class_id = ?::uuid", klass));
        });
    }
    List<Subject> subjects(UUID enrolment, UUID klass, boolean published) {
        var steps = grades.steps(klass);
        return db.fetch("SELECT a.course_id, j.name, a.percent FROM (" + Grades.AVERAGE + (published ? "AND x.published " : "") + "AND e.id = ?::uuid GROUP BY 1, 2) a JOIN school.course c ON c.id = a.course_id JOIN school.subject j ON j.id = c.subject_id ORDER BY j.name", enrolment)
                .map(r -> new Subject(r.get(0, UUID.class), r.get(1, String.class), Grades.round(r.get(2, BigDecimal.class)), Grades.grade(steps, r.get(2, BigDecimal.class))));
    }
    BigDecimal average(UUID enrolment, boolean published) {
        return Grades.round(db.fetchSingle("SELECT sum(a.percent * c.weight) / nullif(sum(c.weight), 0) FROM (" + Grades.AVERAGE + (published ? "AND x.published " : "") + "AND e.id = ?::uuid GROUP BY 1, 2) a JOIN school.course c ON c.id = a.course_id WHERE a.percent IS NOT NULL", enrolment).get(0, BigDecimal.class));
    }

    private Rec mine(String type, UUID id) { need(type + ".edit"); var r = records.lock(type, id); access.edit(type, r); return r; }
    @PostMapping("/students/{id}/leave") void leave(@PathVariable UUID id, @RequestBody Leave l) { transaction.executeWithoutResult(t -> students.leave(mine(STUDENT, id), l.on(), l.why(), l.finished())); }
    @GetMapping("/students/{id}/page") Address page(@PathVariable UUID id) { return transaction.execute(t -> { mine(STUDENT, id); return new Address(students.page(null, id)); }); }
    /** A new address, when the old one got into the wrong hands. */
    @PostMapping("/students/{id}/new-page") Address newPage(@PathVariable UUID id) {
        return transaction.execute(t -> {
            mine(STUDENT, id);
            db.execute("DELETE FROM school.page_key WHERE student_id = ?::uuid OR contact_id IN (SELECT contact_id FROM school.guardian WHERE parent_id = ?::uuid)", id, id);
            return new Address(students.page(null, id));
        });
    }
    @PostMapping("/applications/{id}/enrol") Id enrol(@PathVariable UUID id, @RequestBody Enrol e) { need(STUDENT + ".edit"); return transaction.execute(t -> new Id(students.enrol(mine(APPLICATION, id), e.klass()))); }

    // ---- fees

    @PostMapping("/fees") Count charge() { need(SchoolTypes.MONEY); return transaction.execute(t -> new Count(fees.charge(null, companies.get().today()))); }
    @PostMapping("/fees/{enrolment}") Count charge(@PathVariable UUID enrolment) { need(SchoolTypes.MONEY); return transaction.execute(t -> { var e = records.get(ENROLMENT, enrolment); if (e.link("payerId") == null || e.link("feePlanId") == null) throw Problem.conflict("Choose who pays and the fee plan first."); return new Count(fees.charge(enrolment, companies.get().today())); }); }

    // ---- the next year

    @GetMapping("/move")
    Next next(@RequestParam UUID klass) {
        need(SchoolTypes.NEXT);
        return transaction.execute(t -> {
            var k = records.get(CLASS, klass);
            var y = db.fetchSingle("SELECT id, name, last_day FROM school.year WHERE id = ?::uuid", k.link("yearId"));
            var level = db.fetchSingle("SELECT n.id, n.name FROM school.level l LEFT JOIN school.level n ON n.id = l.next_id AND n.archived_at IS NULL WHERE l.id = ?::uuid", k.link("levelId"));
            var to = db.fetchOne("SELECT id FROM school.year WHERE archived_at IS NULL AND first_day > ?::date ORDER BY first_day LIMIT 1", y.get(2));
            var targets = to == null ? List.<Target>of() : db.fetch("SELECT k.id, k.name, k.level_id, k.year_id, k.seats - (SELECT count(*) FROM school.enrolment e WHERE e.class_id = k.id AND e.state = 'ACTIVE' AND e.archived_at IS NULL) FROM school.class k JOIN school.level l ON l.id = k.level_id WHERE k.year_id = ?::uuid AND k.archived_at IS NULL ORDER BY l.place, k.name", to.get(0)).map(r -> new Target(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, Integer.class)));
            var up = level.get(0, UUID.class);
            // The class with the same letter at the end is suggested, such as 6A after 5A.
            var end = k.text("name").replaceAll("^.*?([A-Za-z]*)$", "$1");
            var best = targets.stream().filter(x -> x.level().equals(up)).sorted(java.util.Comparator.comparing((Target x) -> !x.name().endsWith(end))).map(Target::id).findFirst().orElse(null);
            var pass = settings.get().passPercent();
            var all = db.fetch("SELECT e.id, s.id, s.name, e.roll FROM school.enrolment e JOIN school.student s ON s.id = e.student_id WHERE e.class_id = ?::uuid AND e.state = 'ACTIVE' AND e.archived_at IS NULL ORDER BY e.roll NULLS LAST, s.name", klass).map(r -> {
                var average = average(r.get(0, UUID.class), false);
                var card = db.fetchOne("SELECT passed FROM school.report_card WHERE enrolment_id = ?::uuid AND archived_at IS NULL AND passed IS NOT NULL ORDER BY last_day DESC, first_day LIMIT 1", r.get(0));
                Boolean passed = card != null ? card.get(0, Boolean.class) : average == null ? null : (Boolean) (average.compareTo(pass) >= 0);
                return new Mover(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, Integer.class), average, passed, Boolean.FALSE.equals(passed) ? "WAIT" : up == null ? "FINISHED" : "UP", Boolean.FALSE.equals(passed) || up == null ? null : best);
            });
            return new Next(klass, k.text("name"), to == null ? null : to.get(0, UUID.class), y.get(1, String.class), up, level.get(1, String.class), all, targets);
        });
    }
    @PostMapping("/move") Count move(@RequestBody List<Students.Move> all) { need(SchoolTypes.NEXT); return transaction.execute(t -> new Count(students.move(all))); }
    /** Makes the classes and their subjects of one year again in another. */
    @PostMapping("/years/{id}/copy")
    Count copy(@PathVariable UUID id, @RequestBody Copy c) {
        need(SchoolTypes.NEXT);
        return transaction.execute(t -> {
            records.get(YEAR, id);
            int n = 0;
            for (var k : db.fetch("SELECT id, name, level_id, teacher_id, room, seats FROM school.class k WHERE year_id = ?::uuid AND archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM school.class o WHERE o.year_id = ?::uuid AND lower(o.name) = lower(k.name) AND o.archived_at IS NULL) ORDER BY name", c.from(), id)) {
                var made = records.make(CLASS, Students.with("name", k.get(1), "yearId", id, "levelId", k.get(2), "teacherId", k.get(3), "room", k.get(4), "seats", k.get(5)));
                for (var o : db.fetch("SELECT subject_id, teacher_id, lessons, room, weight, split, book FROM school.course WHERE class_id = ?::uuid AND archived_at IS NULL ORDER BY id", k.get(0)))
                    records.make(COURSE, Students.with("classId", made, "subjectId", o.get(0), "teacherId", o.get(1), "lessons", o.get(2), "room", o.get(3), "weight", o.get(4), "split", o.get(5), "book", o.get(6)));
                n++;
            }
            if (n == 0) throw Problem.conflict("Every class of that year is here already.");
            return new Count(n);
        });
    }

    // ---- settings

    @GetMapping("/settings") Settings.Values settings() { need(SchoolTypes.SETTINGS); return transaction.execute(t -> settings.get()); }
    @PutMapping("/settings") void settings(@RequestBody Settings.Values v) { need(SchoolTypes.SETTINGS); transaction.executeWithoutResult(t -> settings.save(v)); }
}
