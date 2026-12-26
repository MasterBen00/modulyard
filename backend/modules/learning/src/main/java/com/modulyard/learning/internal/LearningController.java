package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.ASSIGNMENT;
import static com.modulyard.learning.Learning.ATTEMPT;
import static com.modulyard.learning.Learning.CERTIFICATE;
import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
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
import org.springframework.web.multipart.MultipartFile;

/** For trainers: writing and publishing courses, learners, sessions and marking. */
@RestController
@RequestMapping("/api/m/learning")
class LearningController {

    record Save(int saved, Content content) {}
    record Publish(int saved, String note) {}
    record Published(int number) {}
    record Role(UUID id, String name) {}
    record Options(boolean hr, List<Role> roles) {}
    record Made(UUID id) {}
    record Link(String url) {}
    record Attendance(Map<UUID, String> people) {}
    record QuizLine(UUID lesson, Quizzes.Line attempt) {}
    record WorkLine(UUID lesson, Assignments.Work work) {}
    record Said(int stars, String text) {}
    record EnrolmentView(UUID id, UUID course, String state, int version, int newest, boolean outside, boolean canEdit, List<Progress.Part> parts, List<String> missing, List<QuizLine> attempts, List<WorkLine> works, List<Practice> practice, UUID certificate, Said feedback) {}
    record Practice(UUID lesson, boolean passed, String note, String signedBy, java.time.OffsetDateTime signedAt) {}
    /** @param kind ATTEMPT or ASSIGNMENT */
    record ToMark(String kind, UUID id, String learner, String course, String title, OffsetDateTime since) {}
    record MarkAttempt(Map<UUID, Quizzes.Mark> marks) {}
    record MarkWork(BigDecimal points, String feedback) {}
    record SettingsView(Settings.Values values, String page) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Access access;
    private final Courses courses;
    private final Enrolments enrolments;
    private final Progress progress;
    private final Quizzes quizzes;
    private final Assignments assignments;
    private final ClassDates dates;
    private final Certificates certificates;
    private final Files files;
    private final Packages packages;
    private final Messages messages;
    private final Settings settings;
    private final Company.Current companies;
    private final History history;

    LearningController(DSLContext db, TransactionTemplate transaction, Access access, Courses courses, Enrolments enrolments, Progress progress, Quizzes quizzes, Assignments assignments, ClassDates dates, Certificates certificates, Files files, Packages packages, Messages messages, Settings settings,
            Company.Current companies, History history) {
        this.db = db;
        this.transaction = transaction;
        this.access = access;
        this.courses = courses;
        this.enrolments = enrolments;
        this.progress = progress;
        this.quizzes = quizzes;
        this.assignments = assignments;
        this.dates = dates;
        this.certificates = certificates;
        this.files = files;
        this.packages = packages;
        this.messages = messages;
        this.settings = settings;
        this.companies = companies;
        this.history = history;
    }

    // ---- courses

    @GetMapping("/courses/{course}")
    @Transactional(readOnly = true)
    public Courses.Editor course(@PathVariable UUID course) { return courses.editor(course); }

    @PutMapping("/courses/{course}")
    @Transactional
    public Courses.Saved save(@PathVariable UUID course, @RequestBody Save s) { return courses.save(course, s.saved(), s.content()); }

    @PostMapping("/courses/{course}/publish")
    @Transactional
    public Published publish(@PathVariable UUID course, @RequestBody Publish p) { return new Published(courses.publish(course, p.saved(), p.note())); }

    @PostMapping("/courses/{course}/move")
    @Transactional
    public Enrolments.Moved move(@PathVariable UUID course) { return enrolments.moveAll(course); }

    @GetMapping("/enrol-options")
    @Transactional(readOnly = true)
    public Options options() {
        Actor.current().require(ENROLMENT + ".create");
        return new Options(enrolments.hr(), db.fetch("SELECT id, name FROM platform.role ORDER BY name, id").map(r -> new Role(r.get(0, UUID.class), r.get(1, String.class))));
    }

    @PostMapping("/courses/{course}/enrol/look")
    @Transactional(readOnly = true)
    public List<Enrolments.Candidate> look(@PathVariable UUID course, @RequestBody Enrolments.Ask ask) {
        Actor.current().require(ENROLMENT + ".create");
        access.edit(COURSE, course);
        return enrolments.candidates(course, ask);
    }

    @PostMapping("/courses/{course}/enrol")
    @Transactional
    public Enrolments.Added enrol(@PathVariable UUID course, @RequestBody Enrolments.Ask ask) { return enrolments.add(course, ask); }

    // ---- sessions

    @GetMapping("/courses/{course}/topics")
    @Transactional(readOnly = true)
    public List<ClassDates.Topic> topics(@PathVariable UUID course) {
        access.see(COURSE, course);
        return dates.topics(course);
    }

    @PostMapping("/courses/{course}/sessions")
    @Transactional
    public Made plan(@PathVariable UUID course, @RequestBody ClassDates.Plan plan) { return new Made(dates.plan(course, plan)); }

    @GetMapping("/sessions/{session}")
    @Transactional(readOnly = true)
    public ClassDates.People people(@PathVariable UUID session) { return dates.people(session); }

    @PostMapping("/sessions/{session}/people/{enrolment}")
    @Transactional
    public void put(@PathVariable UUID session, @PathVariable UUID enrolment) { dates.put(session, enrolment); }

    @DeleteMapping("/sessions/{session}/people/{enrolment}")
    @Transactional
    public void remove(@PathVariable UUID session, @PathVariable UUID enrolment) { dates.remove(session, enrolment); }

    @PutMapping("/sessions/{session}/attendance")
    @Transactional
    public void attendance(@PathVariable UUID session, @RequestBody Attendance a) { dates.attendance(session, a.people()); }

    // ---- one learner

    @GetMapping("/enrolments/{enrolment}")
    @Transactional(readOnly = true)
    public EnrolmentView enrolment(@PathVariable UUID enrolment) {
        access.see(ENROLMENT, enrolment);
        var e = progress.get(enrolment);
        var version = courses.version(e.version());
        var standing = progress.standing(e, version);
        var attempts = new ArrayList<QuizLine>();
        var works = new ArrayList<WorkLine>();
        // Also of lessons that are not in this version any more.
        for (var l : db.fetch("SELECT lesson FROM learning.attempt WHERE enrolment_id = ?::uuid GROUP BY lesson ORDER BY min(started_at)", enrolment).getValues(0, UUID.class)) quizzes.lines(enrolment, l).forEach(a -> attempts.add(new QuizLine(l, a)));
        for (var l : db.fetch("SELECT lesson FROM learning.assignment WHERE enrolment_id = ?::uuid GROUP BY lesson ORDER BY min(handed_in_at)", enrolment).getValues(0, UUID.class)) assignments.of(enrolment, l).forEach(w -> works.add(new WorkLine(l, w)));
        var certificate = db.fetchOne("SELECT id FROM learning.certificate WHERE enrolment_id = ?::uuid", enrolment);
        var said = db.fetchOne("SELECT stars, text FROM learning.feedback WHERE enrolment_id = ?::uuid", enrolment);
        return new EnrolmentView(e.id(), e.course(), e.state(), version.number(), courses.newest(e.course()).number(), e.who().user() == null, access.may(ENROLMENT, enrolment, ".edit"), standing.parts(), standing.missing(), attempts, works,
                db.resultQuery("SELECT p.lesson, p.passed, p.note, u.name, p.signed_at FROM learning.practice p JOIN platform.app_user u ON u.id = p.signed_by WHERE p.enrolment_id = ?::uuid ORDER BY p.id", enrolment).fetch(r -> new Practice(r.get(0, UUID.class), r.get(1, Boolean.class), r.get(2, String.class), r.get(3, String.class), r.get(4, java.time.OffsetDateTime.class))),
                certificate == null ? null : certificate.get(0, UUID.class), said == null ? null : new Said(said.get(0, Integer.class), said.get(1, String.class)));
    }

    @PostMapping("/enrolments/{enrolment}/move")
    @Transactional
    public void moveOne(@PathVariable UUID enrolment) {
        access.edit(ENROLMENT, enrolment);
        enrolments.move(enrolment);
    }

    @PostMapping("/enrolments/{enrolment}/extra/{lesson}")
    @Transactional
    public void extra(@PathVariable UUID enrolment, @PathVariable UUID lesson) { enrolments.extra(enrolment, lesson); }

    @PostMapping("/enrolments/{enrolment}/sign/{lesson}")
    @Transactional
    public void sign(@PathVariable UUID enrolment, @PathVariable UUID lesson, @RequestBody Enrolments.Signed signed) { enrolments.sign(enrolment, lesson, signed); }

    /** To give to somebody outside in another way than by email. It opens everything they learn here, so history says who made it. */
    @PostMapping("/enrolments/{enrolment}/link")
    @Transactional
    public Link link(@PathVariable UUID enrolment) {
        access.edit(ENROLMENT, enrolment);
        var e = progress.get(enrolment);
        if (e.who().contact() == null) throw Problem.conflict("This person signs in, and needs no link.");
        history.add(ENROLMENT, enrolment, "private link made");
        return new Link(messages.address(e.who(), enrolment));
    }

    @DeleteMapping("/enrolments/{enrolment}/link")
    @Transactional
    public void stopLinks(@PathVariable UUID enrolment) {
        access.edit(ENROLMENT, enrolment);
        messages.stopLinks(progress.get(enrolment).who().contact());
        history.add(ENROLMENT, enrolment, "private links stopped");
    }

    // ---- marking

    @GetMapping("/marking")
    @Transactional(readOnly = true)
    public List<ToMark> marking() {
        var all = new ArrayList<ToMark>();
        for (var type : List.of(ATTEMPT, ASSIGNMENT)) {
            if (!Actor.current().can(type + ".edit")) continue;
            var limit = access.limit(type + ".edit");
            db.fetch("SELECT t.id, e.learner, c.name, t." + (type.equals(ATTEMPT) ? "quiz, t.submitted_at" : "task, t.handed_in_at") + " FROM " + type + " t JOIN learning.enrolment e ON e.id = t.enrolment_id JOIN learning.course c ON c.id = t.course_id WHERE t.state = 'WAITING' AND t.archived_at IS NULL" + limit.sql()
                    + " ORDER BY 5, 1 LIMIT 500", limit.values().toArray()).forEach(r -> all.add(new ToMark(type.equals(ATTEMPT) ? "ATTEMPT" : "ASSIGNMENT", r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, OffsetDateTime.class))));
        }
        all.sort(java.util.Comparator.comparing(ToMark::since));
        return all;
    }

    @GetMapping("/attempts/{attempt}")
    @Transactional(readOnly = true)
    public Quizzes.Marking attempt(@PathVariable UUID attempt) { return quizzes.marking(attempt); }

    @PostMapping("/attempts/{attempt}/mark")
    @Transactional
    public void mark(@PathVariable UUID attempt, @RequestBody MarkAttempt m) { quizzes.mark(attempt, m.marks()); }

    @GetMapping("/assignments/{assignment}")
    @Transactional(readOnly = true)
    public Assignments.Marking assignment(@PathVariable UUID assignment) { return assignments.marking(assignment); }

    @PostMapping("/assignments/{assignment}/mark")
    @Transactional
    public void mark(@PathVariable UUID assignment, @RequestBody MarkWork m) { assignments.mark(assignment, m.points(), m.feedback()); }

    // ---- files and certificates. Not in one transaction, as the storage and the printer are slow.

    @PostMapping("/courses/{course}/files")
    Files.Started startFile(@PathVariable UUID course, @RequestBody Files.New file) { return files.startForCourse(course, file); }

    record PackageFile(UUID file) {}

    /** Looks into a zip file that was sent, and says what courses are in it. */
    @PostMapping("/courses/{course}/packages")
    Packages.Made readPackage(@PathVariable UUID course, @RequestBody PackageFile ask) throws IOException { return packages.read(course, ask.file()); }

    @PostMapping("/files/{file}/{part}")
    void sendPart(@PathVariable UUID file, @PathVariable int part, @RequestParam("file") MultipartFile content) throws IOException { files.part(file, part, content.getBytes(), () -> files.forStaff(file, true)); }

    @GetMapping("/files/{file}")
    ResponseEntity<Resource> file(@PathVariable UUID file) { return files.read(file, () -> files.forStaff(file, false)); }

    @GetMapping("/certificates/{certificate}/pdf")
    ResponseEntity<byte[]> pdf(@PathVariable UUID certificate) {
        return LearnerController.pdf(certificates.pdf(transaction.execute(s -> {
            access.see(CERTIFICATE, certificate);
            return certificates.page(certificate, null);
        })));
    }

    @GetMapping("/certificates/{certificate}/address")
    @Transactional(readOnly = true)
    public Link address(@PathVariable UUID certificate) {
        access.see(CERTIFICATE, certificate);
        return new Link(certificates.address(db.fetchSingle("SELECT code FROM learning.certificate WHERE id = ?::uuid", certificate).get(0, String.class)));
    }

    // ---- settings

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public SettingsView settings() {
        Actor.current().require(LearningTypes.SETTINGS);
        return new SettingsView(settings.get(), settings.page());
    }

    @PutMapping("/settings")
    @Transactional
    public SettingsView save(@RequestBody Settings.Values v) {
        Actor.current().require(LearningTypes.SETTINGS);
        var problems = new LinkedHashMap<String, String>();
        if (Content.line(v.title(), 200) == null) problems.put("title", "Enter a title.");
        if (v.remindBefore() < 0 || v.remindBefore() > 90) problems.put("remindBefore", "Enter between 0 and 90 days.");
        if (v.remindAfter() < 0 || v.remindAfter() > 90) problems.put("remindAfter", "Enter between 0 and 90 days.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        settings.save(new Settings.Values(null, v.pageOn(), Content.line(v.title(), 200), Content.text(v.intro(), 5000), v.remindBefore(), v.remindAfter(), v.points()));
        return settings();
    }
}
