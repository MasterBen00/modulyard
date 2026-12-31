package com.modulyard.learning.internal;

import com.modulyard.learning.internal.Progress.Enrolment;
import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Everything a learner does. Staff come here signed in, and customers with the private link in their emails. Both get the same
 * answers, and nobody finds anything here that is not their own.
 */
@RestController
@RequestMapping({"/api/m/learning/my", "/api/open/learning/my/{token}"})
class LearnerController {

    record CourseLine(UUID id, String name, String state, int progress, LocalDate due, boolean overdue, BigDecimal score, LocalDate completedOn, String next) {}
    record Joinable(UUID id, String name, String about, boolean finished) {}
    record Home(String company, List<CourseLine> courses, List<Joinable> open, List<Certificates.Mine> certificates, Badges.Praise praise) {}
    record Feedback(Integer stars, String text) {}
    record CourseView(UUID id, String company, String name, String about, String learner, String state, int progress, LocalDate due, boolean overdue, BigDecimal score, LocalDate completedOn, boolean inOrder, boolean certificate,
            List<Progress.Part> parts, List<String> missing, UUID resume, Feedback feedback, Feedback later, Certificates.Mine issued) {}
    record FileView(String name, String type, long size) {}
    record QuizView(int questions, Integer minutes, BigDecimal pass, Integer attempts, Integer left, List<Quizzes.Line> tries) {}
    record TaskView(BigDecimal most, BigDecimal pass, boolean files, List<Assignments.Work> works) {}
    record LessonView(Progress.Step step, boolean active, List<Content.Block> blocks, Map<UUID, FileView> files, QuizView quiz, TaskView task, List<ClassDates.Choice> sessions, boolean talk, Packages.Result played) {}
    record Answers(Map<UUID, Quizzes.Answer> answers, long seq) {}
    record HandIn(String text, List<UUID> files) {}
    record Made(UUID id) {}
    /** @param blocks what a page says, or null when it needs a connection or something else has to be done first */
    record KeptLesson(UUID key, String kind, String title, boolean required, Integer minutes, boolean done, List<Content.Block> blocks) {}
    record KeptCourse(UUID id, String name, LocalDate due, boolean inOrder, List<KeptLesson> lessons) {}
    record Kept(List<KeptCourse> courses) {}

    /** Enough for a class behind one address, with answers saved while they type. */
    private static final int REQUESTS = 3000;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Settings settings;
    private final Progress progress;
    private final Courses courses;
    private final Enrolments enrolments;
    private final Quizzes quizzes;
    private final Assignments assignments;
    private final ClassDates dates;
    private final Certificates certificates;
    private final Files files;
    private final Throttle throttle;
    private final Talk talk;

    private final Badges badges;
    private final Packages packages;

    LearnerController(DSLContext db, TransactionTemplate transaction, Company.Current companies, Settings settings, Progress progress, Courses courses, Enrolments enrolments, Quizzes quizzes, Assignments assignments, ClassDates dates, Certificates certificates, Files files, Throttle throttle, Talk talk, Badges badges, Packages packages) {
        this.badges = badges;
        this.packages = packages;
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.settings = settings;
        this.progress = progress;
        this.courses = courses;
        this.enrolments = enrolments;
        this.quizzes = quizzes;
        this.assignments = assignments;
        this.dates = dates;
        this.certificates = certificates;
        this.files = files;
        this.throttle = throttle;
        this.talk = talk;
    }

    // ---- who is it

    /** Runs outside a transaction, for work with stored files. */
    private <T> T as(String token, HttpServletRequest request, Function<Who, T> work) {
        if (token == null) {
            Actor.current().require(LearningTypes.LEARN);
            return work.apply(new Who(Actor.current().userId(), null));
        }
        throttle.use("learning", request.getRemoteAddr(), REQUESTS);
        try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
            return work.apply(transaction.execute(s -> outsider(token)));
        }
    }

    /** Two contact cards that became one are still the same person. */
    private Who outsider(String token) {
        if (settings.off()) throw Problem.notFound();
        var row = db.fetchOne("""
                WITH RECURSIVE card (id, merged_into_id, archived_at, blocked) AS (
                    SELECT c.id, c.merged_into_id, c.archived_at, c.blocked FROM learning.link l JOIN contacts.contact c ON c.id = l.contact_id WHERE l.token_hash = ? AND l.ends_at > now()
                    UNION SELECT c.id, c.merged_into_id, c.archived_at, c.blocked FROM contacts.contact c JOIN card ON card.merged_into_id = c.id)
                SELECT id FROM card WHERE merged_into_id IS NULL AND archived_at IS NULL AND NOT blocked""", Tokens.hash(token));
        if (row == null) throw Problem.notFound();
        return new Who(null, row.get(0, UUID.class));
    }

    private static <T> ResponseEntity<T> answer(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex").body(body); }

    private <T> ResponseEntity<T> in(String token, HttpServletRequest request, Function<Who, T> work) { return answer(as(token, request, who -> transaction.execute(s -> work.apply(who)))); }

    // ---- the list

    @GetMapping
    ResponseEntity<Home> home(@PathVariable(required = false) String token, HttpServletRequest request) {
        return in(token, request, who -> {
            var today = companies.get().today();
            var mine = progress.of(who);
            var active = new HashSet<UUID>();
            var finished = new HashSet<UUID>();
            for (var e : mine) (e.active() ? active : e.state().equals("DONE") ? finished : new HashSet<UUID>()).add(e.course());
            var open = who.user() == null ? List.<Joinable>of() : db.fetch("SELECT id, name, about FROM learning.course WHERE staff_join AND state = 'LIVE' AND archived_at IS NULL ORDER BY name, id").map(r -> new Joinable(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), finished.contains(r.get(0, UUID.class))))
                    .stream().filter(c -> !active.contains(c.id())).toList();
            return new Home(companies.get().name(), mine.stream().map(e -> new CourseLine(e.id(), e.courseName(), e.state(), e.progress(), e.due(), late(e, today), e.score(), e.completedOn(), e.active() ? next(progress.standing(e)) : null)).toList(), open, certificates.of(who), badges.of(who));
        });
    }

    private static boolean late(Enrolment e, LocalDate today) { return e.active() && e.due() != null && e.due().isBefore(today); }
    private static String next(Progress.Standing s) { return s.missing().isEmpty() ? null : s.missing().getFirst(); }

    @PostMapping("/join/{course}")
    ResponseEntity<Made> join(@PathVariable(required = false) String token, @PathVariable UUID course, HttpServletRequest request) {
        return in(token, request, who -> {
            if (who.user() == null || db.fetchOne("SELECT 1 FROM learning.course WHERE id = ?::uuid AND staff_join AND archived_at IS NULL LIMIT 1", course) == null) throw Problem.notFound();
            return new Made(enrolments.join(course, who, db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", who.user()).get(0, String.class), "SELF"));
        });
    }

    /** What a phone keeps, so pages can be read without a connection. */
    @GetMapping("/offline")
    ResponseEntity<Kept> offline(@PathVariable(required = false) String token, HttpServletRequest request) {
        return in(token, request, who -> new Kept(progress.of(who).stream().filter(Enrolment::active).limit(30).map(e -> {
            var version = courses.version(e.version());
            var standing = progress.standing(e, version);
            var inOrder = version.content().inOrder();
            var lessons = new ArrayList<KeptLesson>();
            // In a course with an order, a phone gets the pages that can be reached by reading alone.
            boolean reach = standing.needs().isEmpty();
            for (var l : version.content().lessons()) {
                boolean done = standing.step(l.key()).state().equals("DONE"), page = l.kind().equals("PAGE");
                lessons.add(new KeptLesson(l.key(), l.kind(), l.title(), l.required(), l.minutes(), done, page && (done || reach) ? l.blocks() : null));
                if (inOrder && l.required() && !done && !page) reach = false;
            }
            return new KeptCourse(e.id(), e.courseName(), e.due(), inOrder, lessons);
        }).toList()));
    }

    // ---- one course

    @GetMapping("/{enrolment}")
    ResponseEntity<CourseView> course(@PathVariable(required = false) String token, @PathVariable UUID enrolment, HttpServletRequest request) {
        return in(token, request, who -> {
            var e = progress.mine(who, enrolment);
            var version = courses.version(e.version());
            var standing = progress.standing(e, version);
            var steps = standing.parts().stream().flatMap(p -> p.lessons().stream()).toList();
            // Where they were, unless that is done. Then the first lesson that is still open.
            var resume = steps.stream().filter(s -> s.key().equals(e.last()) && s.state().equals("OPEN")).findFirst().or(() -> steps.stream().filter(s -> s.state().equals("OPEN") && s.required()).findFirst()).or(() -> steps.stream().filter(s -> !s.state().equals("LOCKED")).findFirst());
            var said = db.fetchOne("SELECT stars, text FROM learning.feedback WHERE enrolment_id = ?::uuid", enrolment);
            var later = db.fetchOne("SELECT stars, text FROM learning.later_answer WHERE enrolment_id = ?::uuid", enrolment);
            var issued = db.fetchOne("SELECT id FROM learning.certificate WHERE enrolment_id = ?::uuid", enrolment);
            return new CourseView(e.id(), companies.get().name(), e.courseName(), db.fetchSingle("SELECT about FROM learning.course WHERE id = ?::uuid", e.course()).get(0, String.class), e.learner(), e.state(), e.progress(), e.due(), late(e, companies.get().today()), e.score(), e.completedOn(), version.content().inOrder(),
                    version.content().certificate(), standing.parts(), standing.missing(), resume.map(Progress.Step::key).orElse(null), said == null ? null : new Feedback(said.get(0, Integer.class), said.get(1, String.class)), later == null ? null : new Feedback(later.get(0, Integer.class), later.get(1, String.class)),
                    issued == null ? null : certificates.of(who).stream().filter(c -> c.id().equals(issued.get(0))).findFirst().orElse(null));
        });
    }

    @GetMapping("/{enrolment}/lessons/{key}")
    ResponseEntity<LessonView> lesson(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID key, HttpServletRequest request) {
        return in(token, request, who -> {
            var e = progress.mine(who, enrolment);
            var lesson = progress.open(e, key);
            if (e.active() && !key.equals(e.last())) db.execute("UPDATE learning.enrolment SET last_lesson = ?::uuid WHERE id = ?::uuid", key, enrolment);
            var named = new HashMap<UUID, FileView>();
            db.fetch("SELECT id, name, content_type, size FROM learning.file WHERE id = ANY(?::uuid[])", (Object) lesson.blocks().stream().map(Content.Block::file).filter(java.util.Objects::nonNull).toArray(UUID[]::new))
                    .forEach(r -> named.put(r.get(0, UUID.class), new FileView(r.get(1, String.class), r.get(2, String.class), r.get(3, Long.class))));
            QuizView quiz = null;
            if (lesson.quiz() != null) {
                var tries = quizzes.lines(enrolment, key);
                var most = Progress.most(e, lesson);
                quiz = new QuizView(courses.pools(e.version(), key).stream().mapToInt(p -> p.count() == null ? p.questions().size() : p.count()).sum(), lesson.quiz().minutes(), lesson.quiz().pass(), most, most == null ? null : Math.max(0, most - tries.size()), tries);
            }
            var task = lesson.task() == null ? null : new TaskView(lesson.task().most(), lesson.task().pass(), lesson.task().files(), assignments.of(enrolment, key));
            return new LessonView(progress.standing(e).step(key), e.active(), lesson.blocks(), named, quiz, task, lesson.kind().equals("SESSION") ? dates.choices(e, key) : List.of(), talk.on(e.course()), lesson.kind().equals("PACKAGE") ? packages.result(enrolment, key) : null);
        });
    }

    @PostMapping("/{enrolment}/lessons/{key}/done")
    ResponseEntity<Void> done(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID key, HttpServletRequest request) {
        return in(token, request, who -> {
            var e = progress.lockMine(who, enrolment);
            var lesson = progress.open(e, key);
            // The other kinds are done by passing, or by being there.
            if (!lesson.kind().equals("PAGE")) throw Problem.notFound();
            if (e.active()) progress.done(e, key);
            return null;
        });
    }

    @PostMapping("/{enrolment}/lessons/{key}/play")
    ResponseEntity<Packages.Start> play(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID key, HttpServletRequest request) {
        return in(token, request, who -> {
            var e = progress.lockMine(who, enrolment);
            return packages.start(e, progress.open(e, key));
        });
    }

    @GetMapping("/{enrolment}/lessons/{key}/talk")
    ResponseEntity<List<Talk.Said>> talk(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID key, HttpServletRequest request) {
        return in(token, request, who -> {
            var e = progress.mine(who, enrolment);
            progress.open(e, key);
            return talk.of(e, key);
        });
    }

    @PostMapping("/{enrolment}/lessons/{key}/talk")
    ResponseEntity<Void> say(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID key, @RequestBody Talk.Wish wish, HttpServletRequest request) {
        return in(token, request, who -> {
            var e = progress.lockMine(who, enrolment);
            talk.say(e, key, progress.open(e, key).title(), wish);
            return null;
        });
    }

    @PutMapping("/{enrolment}/feedback")
    ResponseEntity<Void> feedback(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @RequestBody Feedback f, HttpServletRequest request) {
        return in(token, request, who -> {
            if (!progress.lockMine(who, enrolment).state().equals("DONE")) throw Problem.conflict("Finish the course first, then say what you think of it.");
            if (f.stars() == null || f.stars() < 1 || f.stars() > 5) throw Problem.invalidField("stars", "Choose between 1 and 5 stars.");
            db.execute("INSERT INTO learning.feedback (company_id, enrolment_id, stars, text) VALUES (?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, enrolment_id) DO UPDATE SET stars = excluded.stars, text = excluded.text, given_at = now()", Actor.current().requireCompany(), enrolment, f.stars(), Content.text(f.text(), 5000));
            return null;
        });
    }

    @PutMapping("/{enrolment}/later")
    ResponseEntity<Void> later(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @RequestBody Feedback f, HttpServletRequest request) {
        return in(token, request, who -> {
            progress.lockMine(who, enrolment);
            if (f.stars() == null || f.stars() < 1 || f.stars() > 5) throw Problem.invalidField("stars", "Choose between 1 and 5 stars.");
            if (db.execute("UPDATE learning.later_answer SET stars = ?, text = ?, given_at = now() WHERE enrolment_id = ?::uuid", f.stars(), Content.text(f.text(), 5000), enrolment) == 0) throw Problem.conflict("This is asked some weeks after the end.");
            return null;
        });
    }

    // ---- quizzes

    @PostMapping("/{enrolment}/lessons/{key}/attempts")
    ResponseEntity<Made> start(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID key, HttpServletRequest request) {
        return in(token, request, who -> new Made(quizzes.start(who, enrolment, key)));
    }

    @GetMapping("/attempts/{attempt}")
    ResponseEntity<Object> attempt(@PathVariable(required = false) String token, @PathVariable UUID attempt, HttpServletRequest request) {
        return in(token, request, who -> quizzes.show(who, attempt));
    }

    @PutMapping("/attempts/{attempt}/answers")
    ResponseEntity<Quizzes.Kept> keep(@PathVariable(required = false) String token, @PathVariable UUID attempt, @RequestBody Answers a, HttpServletRequest request) {
        return in(token, request, who -> quizzes.keep(who, attempt, a.answers(), a.seq()));
    }

    @PostMapping("/attempts/{attempt}/submit")
    ResponseEntity<Quizzes.Result> submit(@PathVariable(required = false) String token, @PathVariable UUID attempt, @RequestBody Answers a, HttpServletRequest request) {
        return in(token, request, who -> quizzes.submit(who, attempt, a.answers(), a.seq()));
    }

    // ---- assignments and sessions

    @PostMapping("/{enrolment}/lessons/{key}/assignment")
    ResponseEntity<Void> handIn(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID key, @RequestBody HandIn h, HttpServletRequest request) {
        return in(token, request, who -> {
            assignments.handIn(who, enrolment, key, h.text(), h.files());
            return null;
        });
    }

    @PostMapping("/{enrolment}/sessions/{session}")
    ResponseEntity<Void> choose(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID session, HttpServletRequest request) {
        return in(token, request, who -> {
            var lesson = db.fetchOne("SELECT lesson FROM learning.session WHERE id = ?::uuid", session);
            if (lesson == null) throw Problem.notFound();
            progress.open(progress.mine(who, enrolment), lesson.get(0, UUID.class));
            dates.choose(who, enrolment, session);
            return null;
        });
    }

    @PostMapping("/{enrolment}/sessions/{session}/leave")
    ResponseEntity<Void> leave(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID session, HttpServletRequest request) {
        return in(token, request, who -> {
            dates.giveBack(who, enrolment, session);
            return null;
        });
    }

    // ---- files and certificates

    @PostMapping("/{enrolment}/files")
    ResponseEntity<Files.Started> startFile(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @RequestBody Files.New file, HttpServletRequest request) {
        return answer(as(token, request, who -> files.startForLearner(who, enrolment, file)));
    }

    @PostMapping("/{enrolment}/files/{file}/{part}")
    ResponseEntity<Void> sendPart(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID file, @PathVariable int part, @RequestParam("file") MultipartFile content, HttpServletRequest request) throws IOException {
        var bytes = content.getBytes();
        return answer(as(token, request, who -> {
            files.part(file, part, bytes, () -> files.forLearner(who, enrolment, file, true));
            return null;
        }));
    }

    @GetMapping("/{enrolment}/files/{file}")
    ResponseEntity<Resource> file(@PathVariable(required = false) String token, @PathVariable UUID enrolment, @PathVariable UUID file, HttpServletRequest request) {
        return as(token, request, who -> files.read(file, () -> files.forLearner(who, enrolment, file, false)));
    }

    @GetMapping("/certificates/{certificate}/pdf")
    ResponseEntity<byte[]> certificate(@PathVariable(required = false) String token, @PathVariable UUID certificate, HttpServletRequest request) {
        return as(token, request, who -> pdf(certificates.pdf(transaction.execute(s -> certificates.page(certificate, who)))));
    }

    static ResponseEntity<byte[]> pdf(byte[] content) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex").header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("certificate.pdf").build().toString()).body(content);
    }
}
