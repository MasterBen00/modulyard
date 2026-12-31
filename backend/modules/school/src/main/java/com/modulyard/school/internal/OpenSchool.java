package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Pages without signing in: applying for a place, and the page of a family or a student behind its own address. */
@RestController
@RequestMapping("/api/open/school/{company}")
class OpenSchool {

    record Option(UUID id, String name) {}
    record ApplyPage(String company, String note, List<Option> levels, List<Option> years) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Apply(String child, LocalDate born, String sex, UUID level, UUID year, String name, String relation, String email, String phone, String address, String beforeSchool, String health, String wishes, boolean agreed, String website) {}
    record Applied(String number) {}
    record Lesson(String day, String starts, String ends, String subject, String teacher, String room, String colour) {}
    record Change(LocalDate date, String starts, String subject, boolean cancelled, String teacher, String room, String note) {}
    record Work(UUID id, String name, String subject, String text, LocalDate dueOn, boolean file, boolean online, String answer, String state, String comment) {}
    record Exam(String name, String subject, LocalDate date, String time, String room, String about) {}
    record Mark(String name, String subject, LocalDate date, String points, String most, boolean missed, String remark) {}
    record Subject(String name, BigDecimal percent, String grade) {}
    record CardLine(String subject, BigDecimal percent, String grade, String teacher, String remark) {}
    record Card(UUID id, String term, List<CardLine> subjects, BigDecimal average, String grade, Boolean passed, Integer place, Integer outOf, int absent, int late, String remark) {}
    record Missed(LocalDate date, String state, Integer minutes) {}
    record Note(LocalDate firstDay, LocalDate lastDay, String reason, String state) {}
    record Behaviour(LocalDate date, String kind, String name, String text, int points) {}
    record Notice(UUID id, String name, String text, LocalDate date, boolean file, String question, LocalDate answerBy, Boolean yes, String said, boolean open) {}
    record Line(String text, LocalDate on, String amount) {}
    record Bill(UUID enrolment, String year, List<Line> lines, String charged, String paid, String left, String now) {}
    record Child(UUID id, UUID enrolment, String name, String klass, String teacher, String year, List<Lesson> lessons, List<Change> changes, List<Work> homework, List<Exam> exams, List<Mark> marks, List<Subject> subjects, BigDecimal average, List<Card> cards, List<Missed> missed, List<Note> notes, List<Behaviour> behaviour, List<Notice> notices, List<Bill> bills) {}
    record Holiday(String name, LocalDate firstDay, LocalDate lastDay) {}
    /** @param parent somebody of the family, who may write notes, answer and pay; a student may only hand in homework */
    record Family(String company, String name, boolean parent, LocalDate today, List<String> days, List<Holiday> holidays, List<Child> children) {}
    record Absent(UUID student, LocalDate firstDay, LocalDate lastDay, String reason, String text) {}
    record Said(UUID student, UUID notice, boolean yes, String text) {}
    record HandIn(UUID student, UUID homework, String text) {}
    record Pay(UUID enrolment) {}
    record Go(String address) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Throttle throttle;
    private final Students students;
    private final Timetable timetable;
    private final Teach teach;
    private final Families families;
    private final SchoolController school;
    private final RunningBills bills;
    private final FileContents files;

    OpenSchool(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Throttle throttle, Students students, Timetable timetable, Teach teach, Families families, SchoolController school, RunningBills bills, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.throttle = throttle;
        this.students = students;
        this.timetable = timetable;
        this.teach = teach;
        this.families = families;
        this.school = school;
        this.bills = bills;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("school page", request.getRemoteAddr(), 300);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'school' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private <T> ResponseEntity<T> inside(UUID company, HttpServletRequest request, Supplier<T> work) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, work)); }
    private String money(BigDecimal amount) { return amount == null ? null : companies.get().currencyCode() + " " + companies.get().money(amount); }
    private static String plain(BigDecimal n) { return n == null ? null : n.stripTrailingZeros().toPlainString(); }

    // ---- applying

    private List<Option> options(String sql, Object... values) { return db.fetch(sql, values).map(r -> new Option(r.get(0, UUID.class), r.get(1, String.class))); }
    private ApplyPage page() {
        return new ApplyPage(companies.get().name(), settings.get().note(), options("SELECT id, name FROM school.level WHERE open AND archived_at IS NULL ORDER BY place, name"), options("SELECT id, name FROM school.year WHERE archived_at IS NULL AND last_day > ?::date ORDER BY first_day", companies.get().today()));
    }
    @GetMapping("/apply") ResponseEntity<ApplyPage> apply(@PathVariable UUID company, HttpServletRequest request) { return inside(company, request, () -> { if (!settings.get().applyOpen()) throw Problem.notFound(); return page(); }); }

    @PostMapping("/apply")
    ResponseEntity<Applied> apply(@PathVariable UUID company, @RequestBody Apply a, HttpServletRequest request) {
        if (a.website() != null && !a.website().isBlank()) return ResponseEntity.ok(new Applied("APPLY-0"));
        throttle.use("school application", request.getRemoteAddr(), 10);
        return inside(company, request, () -> {
            if (!settings.get().applyOpen()) throw Problem.notFound();
            Visitors.check(a.name(), a.email());
            var child = Visitors.text(a.child(), 200);
            if (child.length() < 2) throw Problem.invalidField("child", "Enter the name of the child.");
            if (a.born() == null) throw Problem.invalidField("born", "Enter the date of birth.");
            var p = page();
            if (p.levels().stream().noneMatch(l -> l.id().equals(a.level()))) throw Problem.invalidField("level", "Choose a level.");
            if (a.year() != null && p.years().stream().noneMatch(y -> y.id().equals(a.year()))) throw Problem.invalidField("year", "Choose a year.");
            if (!a.agreed()) throw Problem.invalidField("agreed", "Please agree that we keep these details.");
            if (db.fetchOne("SELECT 1 FROM school.application WHERE lower(name) = lower(?) AND lower(email) = lower(?) AND state IN ('NEW', 'INVITED', 'WAITING', 'OFFERED', 'ACCEPTED') AND archived_at IS NULL LIMIT 1", child, Visitors.text(a.email(), 200)) != null) throw Problem.conflict("We have an application for this child already. We write to you soon.");
            var id = records.make(APPLICATION, Students.with("name", child, "born", a.born(), "sex", Timetable.blank(a.sex()), "levelId", a.level(), "yearId", a.year(), "parentName", Visitors.text(a.name(), 200), "relation", a.relation() == null || a.relation().isBlank() ? "GUARDIAN" : a.relation(), "email", Visitors.text(a.email(), 200), "phone", Timetable.blank(Visitors.text(a.phone(), 40)),
                    "address", Timetable.blank(Visitors.text(a.address(), 500)), "beforeSchool", Timetable.blank(Visitors.text(a.beforeSchool(), 200)), "health", Timetable.blank(Visitors.text(a.health(), 2000)), "wishes", Timetable.blank(Visitors.text(a.wishes(), 2000)), "online", true));
            var number = records.get(APPLICATION, id).text("number");
            students.mail(a.email(), "We got your application " + number, "Hello " + Visitors.text(a.name(), 200) + ",\n\nthank you. We got the application for " + child + ", number " + number + ", and write to you as soon as we have read it.");
            return new Applied(number);
        });
    }

    // ---- the page of a family

    private record Who(UUID contact, UUID student, String name) {}
    private Who who(UUID key) {
        var r = db.fetchOne("SELECT p.contact_id, p.student_id, coalesce(c.name, s.name) FROM school.page_key p LEFT JOIN contacts.contact c ON c.id = p.contact_id LEFT JOIN school.student s ON s.id = p.student_id WHERE p.key = ?::uuid", key);
        if (r == null) throw Problem.notFound();
        return new Who(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class));
    }
    private static final String CHILDREN = "SELECT s.id, s.name FROM school.student s WHERE s.archived_at IS NULL AND (s.id = ?::uuid OR EXISTS (SELECT 1 FROM school.guardian g WHERE g.parent_id = s.id AND g.contact_id = ?::uuid)) AND (s.state = 'ACTIVE' OR s.left_on > ?::date - 180) ORDER BY s.born, s.name";
    private void child(Who w, UUID student) { if (student == null || db.fetch(CHILDREN, w.student(), w.contact(), companies.get().today()).stream().noneMatch(r -> student.equals(r.get(0)))) throw Problem.notFound(); }
    private void parent(Who w) { if (w.contact() == null) throw Problem.notAllowed("Please ask your family to do this."); }
    private org.jooq.Record year(UUID student) { return db.fetchOne("SELECT e.id, k.id, k.name, u.name, y.name, y.first_day FROM school.enrolment e JOIN school.class k ON k.id = e.class_id JOIN school.year y ON y.id = e.year_id LEFT JOIN platform.app_user u ON u.id = k.teacher_id WHERE e.student_id = ?::uuid AND e.archived_at IS NULL ORDER BY y.last_day < ?::date, abs(y.first_day - ?::date) LIMIT 1", student, companies.get().today(), companies.get().today()); }

    @GetMapping("/family/{key}")
    ResponseEntity<Family> family(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return inside(company, request, () -> {
            var w = who(key);
            var today = companies.get().today();
            var holidays = db.fetch("SELECT name, first_day, last_day FROM school.holiday WHERE archived_at IS NULL AND last_day >= ?::date ORDER BY first_day LIMIT 6", today).map(r -> new Holiday(r.get(0, String.class), r.get(1, LocalDate.class), r.get(2, LocalDate.class)));
            return new Family(companies.get().name(), w.name(), w.contact() != null, today, settings.get().lessonDays(), holidays, db.fetch(CHILDREN, w.student(), w.contact(), today).map(r -> child(w, r.get(0, UUID.class), r.get(1, String.class), today)));
        });
    }
    private Child child(Who w, UUID id, String name, LocalDate today) {
        var s = settings.get();
        var notes = db.fetch("SELECT first_day, last_day, reason, state FROM school.absence WHERE student_id = ?::uuid AND archived_at IS NULL AND last_day >= ?::date - 60 ORDER BY first_day DESC", id, today).map(r -> new Note(r.get(0, LocalDate.class), r.get(1, LocalDate.class), r.get(2, String.class), r.get(3, String.class)));
        var behaviour = db.fetch("SELECT date, kind, name, text, points FROM school.behaviour WHERE student_id = ?::uuid AND share AND archived_at IS NULL ORDER BY date DESC LIMIT 20", id).map(r -> new Behaviour(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class)));
        var bill = w.contact() == null ? List.<Bill>of() : bills(id, w.contact());
        var e = year(id);
        if (e == null) return new Child(id, null, name, null, null, null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, List.of(), List.of(), notes, behaviour, List.of(), bill);
        var enrolment = e.get(0, UUID.class);
        var klass = e.get(1, UUID.class);
        var times = timetable.periods().stream().collect(java.util.stream.Collectors.toMap(Timetable.Period::id, p -> p));
        var lessons = timetable.ofClass(klass).stream().filter(l -> times.containsKey(l.period())).map(l -> new Lesson(l.day(), times.get(l.period()).starts(), times.get(l.period()).ends(), l.subject(), l.teacherName(), l.room(), l.colour())).toList();
        var changes = new ArrayList<Change>();
        for (int i = 0; i < 7; i++) for (var l : timetable.day(today.plusDays(i), "AND s.class_id = ?::uuid AND x.id IS NOT NULL", klass)) changes.add(new Change(today.plusDays(i), l.starts(), l.lesson().subject(), l.cancelled(), l.coverName(), l.lesson().room(), l.note()));
        var work = db.fetch("SELECT h.id, h.name, j.name, h.text, h.due_on, h.file IS NOT NULL, h.answer, i.text, i.state, i.comment FROM school.homework h JOIN school.course c ON c.id = h.course_id JOIN school.subject j ON j.id = c.subject_id LEFT JOIN school.hand_in i ON i.homework_id = h.id AND i.enrolment_id = ?::uuid WHERE c.class_id = ?::uuid AND h.archived_at IS NULL AND h.given_on <= ?::date AND h.due_on >= ?::date - 14 ORDER BY h.due_on, h.id", enrolment, klass, today, today)
                .map(r -> new Work(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, String.class), r.get(8, String.class), r.get(9, String.class)));
        var exams = db.fetch("SELECT x.name, j.name, x.date, x.time, x.room, x.about FROM school.exam x JOIN school.course c ON c.id = x.course_id JOIN school.subject j ON j.id = c.subject_id WHERE c.class_id = ?::uuid AND x.archived_at IS NULL AND x.kind <> 'HOMEWORK' AND x.date >= ?::date ORDER BY x.date, x.time LIMIT 30", klass, today).map(r -> new Exam(r.get(0, String.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class)));
        var marks = !s.showMarks() ? List.<Mark>of() : db.fetch("SELECT x.name, j.name, x.date, m.points, x.most, m.missed, m.remark FROM school.mark m JOIN school.exam x ON x.id = m.exam_id JOIN school.course c ON c.id = x.course_id JOIN school.subject j ON j.id = c.subject_id WHERE m.enrolment_id = ?::uuid AND x.published AND x.archived_at IS NULL ORDER BY x.date DESC, x.id LIMIT 100", enrolment)
                .map(r -> new Mark(r.get(0, String.class), r.get(1, String.class), r.get(2, LocalDate.class), plain(r.get(3, BigDecimal.class)), plain(r.get(4, BigDecimal.class)), r.get(5, Boolean.class), r.get(6, String.class)));
        var subjects = !s.showMarks() ? List.<Subject>of() : school.subjects(enrolment, klass, true).stream().map(x -> new Subject(x.name(), x.percent(), x.grade())).toList();
        var cards = db.fetch("SELECT r.id, r.term, r.average, r.grade, r.passed, r.place, r.out_of, r.days_absent, r.days_late, r.remark FROM school.report_card r JOIN school.enrolment n ON n.id = r.enrolment_id WHERE n.student_id = ?::uuid AND r.state = 'PUBLISHED' AND r.archived_at IS NULL ORDER BY r.last_day DESC, r.first_day DESC LIMIT 20", id)
                .map(r -> new Card(r.get(0, UUID.class), r.get(1, String.class), db.fetch("SELECT subject, percent, grade, teacher, remark FROM school.card_line WHERE parent_id = ?::uuid ORDER BY position", r.get(0)).map(l -> new CardLine(l.get(0, String.class), l.get(1, BigDecimal.class), l.get(2, String.class), l.get(3, String.class), l.get(4, String.class))),
                        r.get(2, BigDecimal.class), r.get(3, String.class), r.get(4, Boolean.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, Integer.class), r.get(9, String.class)));
        var missed = db.fetch("SELECT date, min(state), max(minutes) FROM school.attendance WHERE enrolment_id = ?::uuid AND state <> 'HERE' GROUP BY date ORDER BY date DESC LIMIT 40", enrolment).map(r -> new Missed(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, Integer.class)));
        var notices = db.fetch("SELECT n.id, n.name, n.text, n.date, n.file IS NOT NULL, n.question, n.answer_by, a.yes, a.text FROM school.notice n JOIN school.class k ON k.id = ?::uuid LEFT JOIN school.answer a ON a.notice_id = n.id AND a.student_id = ?::uuid WHERE n.state = 'SENT' AND n.archived_at IS NULL AND (n.level_id IS NULL OR n.level_id = k.level_id) AND (n.class_id IS NULL OR n.class_id = k.id) AND n.date >= greatest(?::date, ?::date - 120) ORDER BY n.date DESC, n.id DESC LIMIT 40", klass, id, e.get(5, LocalDate.class).minusDays(60), today)
                .map(r -> new Notice(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, Boolean.class), r.get(5, String.class), r.get(6, LocalDate.class), r.get(7, Boolean.class), r.get(8, String.class), r.get(5) != null && (r.get(6) == null || !r.get(6, LocalDate.class).isBefore(today))));
        return new Child(id, enrolment, name, e.get(2, String.class), e.get(3, String.class), e.get(4, String.class), lessons, changes, work, exams, marks, subjects, s.showMarks() ? school.average(enrolment, true) : null, cards, missed, notes, behaviour, notices, bill);
    }
    /** Only the person who pays sees the money. */
    private List<Bill> bills(UUID student, UUID contact) {
        var all = new ArrayList<Bill>();
        for (var r : db.fetch("SELECT e.id, y.name FROM school.enrolment e JOIN school.year y ON y.id = e.year_id WHERE e.student_id = ?::uuid AND e.payer_id = ?::uuid AND e.archived_at IS NULL ORDER BY y.first_day DESC LIMIT 4", student, contact)) {
            var id = r.get(0, UUID.class);
            var lines = bills.charges(ENROLMENT, id).stream().filter(l -> !l.undone() && !l.undoes()).map(l -> new Line(l.text(), l.on(), money(l.amount()))).toList();
            if (lines.isEmpty()) continue;
            var charged = bills.charged(ENROLMENT, id);
            var paid = bills.paid(ENROLMENT, id);
            var left = charged.subtract(paid);
            all.add(new Bill(id, r.get(1, String.class), lines, money(charged), money(paid), left.signum() > 0 ? money(left) : null, left.signum() > 0 ? money(bills.payable(ENROLMENT, records.get(ENROLMENT, id), left)) : null));
        }
        return all;
    }

    @PostMapping("/family/{key}/absent")
    ResponseEntity<Void> absent(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Absent a, HttpServletRequest request) {
        throttle.use("school note", request.getRemoteAddr(), 30);
        return inside(company, request, () -> {
            var w = who(key);
            parent(w);
            child(w, a.student());
            var today = companies.get().today();
            if (a.firstDay() == null) throw Problem.invalidField("firstDay", "Choose the first day.");
            if (a.firstDay().isBefore(today.minusDays(14))) throw Problem.invalidField("firstDay", "This is too long ago. Please call the school.");
            if (a.reason() == null || !List.of("ILL", "DOCTOR", "FAMILY", "TRIP", "OTHER").contains(a.reason())) throw Problem.invalidField("reason", "Choose a reason.");
            var last = a.lastDay() == null ? a.firstDay() : a.lastDay();
            if (db.fetchOne("SELECT 1 FROM school.absence WHERE student_id = ?::uuid AND archived_at IS NULL AND first_day <= ?::date AND last_day >= ?::date LIMIT 1", a.student(), last, a.firstDay()) != null) throw Problem.conflict("You told us about these days already.");
            var id = records.make(ABSENCE, Students.with("studentId", a.student(), "firstDay", a.firstDay(), "lastDay", last, "reason", a.reason(), "text", Timetable.blank(Visitors.text(a.text(), 2000)), "online", true));
            teach.asked(id, a.student(), w.name() + " wrote a note about absence: " + records.get(ABSENCE, id).text("name"));
            return null;
        });
    }
    @PostMapping("/family/{key}/answer") ResponseEntity<Void> answer(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Said a, HttpServletRequest request) {
        return inside(company, request, () -> { var w = who(key); parent(w); child(w, a.student()); families.answer(records.get(NOTICE, a.notice()), a.student(), w.contact(), a.yes(), a.text()); return null; });
    }
    @PostMapping("/family/{key}/homework") ResponseEntity<Void> homework(@PathVariable UUID company, @PathVariable UUID key, @RequestBody HandIn h, HttpServletRequest request) {
        return inside(company, request, () -> { var w = who(key); child(w, h.student()); var e = year(h.student()); if (e == null) throw Problem.notFound(); teach.handIn(h.homework(), e.get(0, UUID.class), h.text()); return null; });
    }
    @PostMapping("/family/{key}/pay") ResponseEntity<Go> pay(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Pay p, HttpServletRequest request) {
        var ask = work(company, request, () -> {
            var w = who(key);
            parent(w);
            var e = records.get(ENROLMENT, p.enrolment());
            if (!w.contact().equals(e.link("payerId"))) throw Problem.notFound();
            return bills.ask(ENROLMENT, e, bills.charged(ENROLMENT, e.id()).subtract(bills.paid(ENROLMENT, e.id())), students.page(w.contact(), null));
        });
        try (var ignored = Actor.enter(Actor.system(company))) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Go(bills.start(ask))); }
    }

    /** The file of a notice or of homework, for families it is meant for. */
    @GetMapping("/family/{key}/file/{kind}/{id}")
    ResponseEntity<InputStreamResource> file(@PathVariable UUID company, @PathVariable UUID key, @PathVariable String kind, @PathVariable UUID id, HttpServletRequest request) {
        var file = work(company, request, () -> {
            var w = who(key);
            for (var c : db.fetch(CHILDREN, w.student(), w.contact(), companies.get().today())) {
                var e = year(c.get(0, UUID.class));
                if (e == null) continue;
                var f = kind.equals("homework") ? db.fetchOne("SELECT f.id, f.name, f.content_type FROM school.homework h JOIN school.course c ON c.id = h.course_id JOIN platform.stored_file f ON f.id = h.file WHERE h.id = ?::uuid AND c.class_id = ?::uuid AND h.archived_at IS NULL", id, e.get(1))
                        : db.fetchOne("SELECT f.id, f.name, f.content_type FROM school.notice n JOIN school.class k ON k.id = ?::uuid JOIN platform.stored_file f ON f.id = n.file WHERE n.id = ?::uuid AND n.state = 'SENT' AND n.archived_at IS NULL AND (n.level_id IS NULL OR n.level_id = k.level_id) AND (n.class_id IS NULL OR n.class_id = k.id)", e.get(1), id);
                if (f != null) return f;
            }
            throw Problem.notFound();
        });
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).cacheControl(CacheControl.noStore()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", ContentDisposition.attachment().filename(file.get(1, String.class), java.nio.charset.StandardCharsets.UTF_8).build().toString()).body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }
}
