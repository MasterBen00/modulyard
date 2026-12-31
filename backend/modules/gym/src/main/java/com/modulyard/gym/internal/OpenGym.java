package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;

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
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Pages without signing in: the page of the gym with a form for a trial visit, and the training page of each member behind its own address. */
@RestController
@RequestMapping("/api/open/gym/{company}")
class OpenGym {

    /** @param full how full it is in percent, or null when nobody said how many people fit in; @param busy an average day like today, hour by hour */
    record Page(String company, String note, Integer full, List<BigDecimal> busy, int hour, List<GymController.ClassToday> classes) {}
    /** @param website a trap: people never see this field, but programs that fill in everything do */
    record Try(String name, String email, String phone, String aim, String wishes, String cameFrom, boolean agreed, String website) {}
    record Asked(String number) {}
    record Mine(String name, int place, BigDecimal score, Integer percent) {}
    /** @param joined whether this member takes part */
    record Contest(UUID id, String name, String kind, String about, String prize, LocalDate firstDay, LocalDate lastDay, BigDecimal target, boolean joined, List<Mine> board, Mine me) {}
    record Line(String text, LocalDate on, String amount) {}
    record Bill(List<Line> lines, String left, String now) {}
    record Done(UUID id, LocalDate date, String day, Integer minutes, String bests, String text, String reply, BigDecimal volume) {}
    record Coming(String name, LocalDate date, String time) {}
    record Me(String company, String name, String number, LocalDate today, String weight, String length, boolean board, String healthState, List<Members.Question> questions, GymController.Subscription subscription, Training.Session session, int month, int weeks, List<LocalDate> days, List<Done> workouts, List<GymController.Goal> goals, List<GymController.Body> body, List<GymController.Lift> lifts,
              List<Training.Used> exercises, List<Training.Muscle> muscles, List<Contest> challenges, List<Coming> bookings, Bill bill, String locker) {}
    record Measured(BigDecimal weight, BigDecimal fat, BigDecimal waist, BigDecimal chest, BigDecimal hips, BigDecimal arm, BigDecimal thigh, Integer pulse) {}
    record Show(boolean board) {}
    record Go(String address) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Throttle throttle;
    private final Visits visits;
    private final Members members;
    private final Training training;
    private final GymController gym;
    private final RunningBills bills;
    private final FileContents files;

    OpenGym(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Settings settings, Throttle throttle, Visits visits, Members members, Training training, GymController gym, RunningBills bills, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.settings = settings;
        this.throttle = throttle;
        this.visits = visits;
        this.members = members;
        this.training = training;
        this.gym = gym;
        this.bills = bills;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("gym page", request.getRemoteAddr(), 600);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'gym' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private <T> ResponseEntity<T> inside(UUID company, HttpServletRequest request, Supplier<T> work) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, work)); }
    private String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }
    private LocalDate today() { return companies.get().today(); }

    // ---- the page of the gym

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, HttpServletRequest request) {
        return inside(company, request, () -> {
            var s = settings.get();
            if (!s.pageOpen()) throw Problem.notFound();
            var now = java.time.ZonedDateTime.now(companies.get().timeZone());
            // Only how full it is, never who is there or how many.
            var full = s.places() == null ? null : Math.min(100, Math.round(20f * visits.inside().size() / s.places()) * 5);
            return new Page(companies.get().name(), s.note(), full, List.of(visits.busy()[now.getDayOfWeek().getValue() - 1]), now.getHour(), gym.classes(now.toLocalDate()));
        });
    }
    @PostMapping("/trial")
    ResponseEntity<Asked> trial(@PathVariable UUID company, @RequestBody Try t, HttpServletRequest request) {
        if (t.website() != null && !t.website().isBlank()) return ResponseEntity.ok(new Asked("TRIAL-0"));
        throttle.use("gym trial", request.getRemoteAddr(), 10);
        return inside(company, request, () -> {
            if (!settings.get().pageOpen()) throw Problem.notFound();
            Visitors.check(t.name(), t.email());
            if (!t.agreed()) throw Problem.invalidField("agreed", "Please agree that we keep these details.");
            var email = Visitors.text(t.email(), 200);
            if (db.fetchOne("SELECT 1 FROM gym.trial WHERE lower(email) = lower(?) AND state IN ('NEW', 'BOOKED') AND archived_at IS NULL LIMIT 1", email) != null) throw Problem.conflict("We have your request already. We write to you soon.");
            var id = records.make(TRIAL, Members.with("name", Visitors.text(t.name(), 200), "email", email, "phone", Members.blank(Visitors.text(t.phone(), 40)), "aim", Members.blank(Visitors.text(t.aim(), 200)), "wishes", Members.blank(Visitors.text(t.wishes(), 2000)), "cameFrom", t.cameFrom() == null || !List.of("FRIEND", "WEB", "SOCIAL", "PAPER", "OTHER").contains(t.cameFrom()) ? null : t.cameFrom(), "online", true));
            var number = records.get(TRIAL, id).text("number");
            members.mail(email, "Your trial visit", "Hello " + Visitors.text(t.name(), 200) + ",\n\nthank you, we got your request " + number + ". We write to you soon with a time that suits you.");
            return new Asked(number);
        });
    }

    // ---- the page of a member

    private UUID who(UUID key) {
        var r = db.fetchOne("SELECT m.id FROM gym.page_key p JOIN gym.member m ON m.id = p.member_id WHERE p.key = ?::uuid AND m.archived_at IS NULL AND m.state = 'ACTIVE'", key);
        if (r == null) throw Problem.notFound();
        return r.get(0, UUID.class);
    }

    @GetMapping("/me/{key}")
    ResponseEntity<Me> me(@PathVariable UUID company, @PathVariable UUID key, @RequestParam(required = false) String day, HttpServletRequest request) {
        return inside(company, request, () -> {
            var id = who(key);
            var m = records.get(MEMBER, id);
            var s = settings.get();
            var today = today();
            var state = m.text("healthState");
            var locker = db.fetchOne("SELECT l.name FROM gym.rent r JOIN gym.locker l ON l.id = r.locker_id WHERE r.member_id = ?::uuid AND r.state = 'ACTIVE' AND r.archived_at IS NULL LIMIT 1", id);
            return new Me(companies.get().name(), m.text("name"), m.text("number"), today, s.weight(), s.lengthUnit().toLowerCase(), m.yes("board"), state, state.equals("NONE") ? members.questions() : List.of(), gym.subscription(m.link("subscriptionId")), state.equals("ASK") ? null : training.session(id, day), visits.count(id, today.minusDays(29), today), visits.weeks(id, today), gym.days(id),
                    db.fetch("SELECT id, date, day, minutes, bests, text, reply, volume FROM gym.workout WHERE member_id = ?::uuid AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 30", id).map(r -> new Done(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, BigDecimal.class))),
                    gym.goals(id, true), gym.body(id), gym.lifts(id), training.used(id), training.muscles(id), contests(id, m.yes("board"), today),
                    db.fetch("SELECT v.name, b.date, b.time FROM bookings.booking b JOIN bookings.service v ON v.id = b.service_id WHERE b.contact_id = ?::uuid AND b.state = 'BOOKED' AND b.starts_at > now() AND b.archived_at IS NULL ORDER BY b.starts_at LIMIT 10", m.link("contactId")).map(r -> new Coming(r.get(0, String.class), r.get(1, LocalDate.class), r.get(2, String.class))),
                    bill(id), locker == null ? null : locker.get(0, String.class));
        });
    }
    /** Names of others are shown only when they agreed. Everybody else is counted without a name. */
    private List<Contest> contests(UUID member, boolean board, LocalDate today) {
        return db.fetch("SELECT c.id FROM gym.challenge c WHERE c.archived_at IS NULL AND c.last_day >= ?::date - 7 AND (c.open OR EXISTS (SELECT 1 FROM gym.entry e WHERE e.challenge_id = c.id AND e.member_id = ?::uuid)) ORDER BY c.last_day LIMIT 10", today, member).map(r -> {
            var c = records.get(CHALLENGE, r.get(0, UUID.class));
            var all = training.board(c);
            var agreed = db.fetch("SELECT m.id FROM gym.member m JOIN gym.entry e ON e.member_id = m.id WHERE e.challenge_id = ?::uuid AND m.board", c.id()).getValues(0, UUID.class);
            var mine = all.stream().filter(p -> p.member().equals(member)).findFirst().map(p -> new Mine("You", p.place(), p.score(), p.percent())).orElse(null);
            return new Contest(c.id(), c.text("name"), c.text("kind"), c.text("about"), c.text("prize"), c.date("firstDay"), c.date("lastDay"), c.get("target") == null ? null : c.number("target"), mine != null, mine == null ? List.of() : all.stream().limit(10).map(p -> new Mine(p.member().equals(member) ? "You" : agreed.contains(p.member()) ? p.name() : null, p.place(), p.score(), p.percent())).toList(), mine);
        });
    }
    private Bill bill(UUID member) {
        var lines = bills.charges(MEMBER, member).stream().filter(l -> !l.undone() && !l.undoes()).map(l -> new Line(l.text(), l.on(), money(l.amount()))).toList();
        if (lines.isEmpty()) return null;
        var left = bills.charged(MEMBER, member).subtract(bills.paid(MEMBER, member));
        return new Bill(lines.reversed().stream().limit(24).toList(), left.signum() > 0 ? money(left) : null, left.signum() > 0 ? money(bills.payable(MEMBER, records.get(MEMBER, member), left)) : null);
    }

    @GetMapping("/me/{key}/progress") ResponseEntity<List<Training.Point>> progress(@PathVariable UUID company, @PathVariable UUID key, @RequestParam UUID exercise, HttpServletRequest request) { return inside(company, request, () -> training.progress(who(key), exercise)); }

    @PostMapping("/me/{key}/workouts")
    ResponseEntity<Training.Saved> log(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Training.Log log, HttpServletRequest request) {
        return inside(company, request, () -> {
            var id = who(key);
            // Only a few days back, so nobody writes a whole history to win a challenge.
            if (log.date() != null && log.date().isBefore(today().minusDays(7))) throw Problem.invalidField("date", "Choose a day of the last week, or ask your trainer.");
            if (db.fetchOne("SELECT 1 FROM gym.member WHERE id = ?::uuid AND health_state = 'ASK' LIMIT 1", id) != null) throw Problem.conflict("Please ask your doctor first, and tell us when they say yes.");
            var known = new java.util.HashSet<>(db.fetch("SELECT exercise_id FROM gym.plan_line l JOIN gym.plan p ON p.id = l.parent_id WHERE p.member_id = ?::uuid UNION SELECT l.exercise_id FROM gym.workout_line l JOIN gym.workout w ON w.id = l.parent_id WHERE w.member_id = ?::uuid UNION SELECT id FROM gym.exercise WHERE archived_at IS NULL", id, id).getValues(0, UUID.class));
            if (log.sets() != null && log.sets().stream().anyMatch(s -> !known.contains(s.exercise()))) throw Problem.notFound();
            return training.log(id, log, true);
        });
    }
    record Choice(UUID id, String name, String kind, String muscle) {}
    @GetMapping("/me/{key}/exercises") ResponseEntity<List<Choice>> exercises(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return inside(company, request, () -> { who(key); return db.fetch("SELECT id, name, kind, muscle FROM gym.exercise WHERE archived_at IS NULL ORDER BY name LIMIT 1000").map(r -> new Choice(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class))); });
    }
    /** The picture of an exercise. */
    @GetMapping("/me/{key}/photo/{exercise}")
    ResponseEntity<InputStreamResource> photo(@PathVariable UUID company, @PathVariable UUID key, @PathVariable UUID exercise, HttpServletRequest request) {
        var file = work(company, request, () -> {
            who(key);
            var f = db.fetchOne("SELECT f.id, f.content_type FROM gym.exercise e JOIN platform.stored_file f ON f.id = e.photo WHERE e.id = ?::uuid", exercise);
            if (f == null || !List.of("image/jpeg", "image/png", "image/webp", "image/gif").contains(f.get(1, String.class))) throw Problem.notFound();
            return f;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePrivate()).header("Content-Security-Policy", "default-src 'none'").header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }
    @PostMapping("/me/{key}/measures")
    ResponseEntity<List<GymController.Body>> measure(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Measured m, HttpServletRequest request) {
        return inside(company, request, () -> {
            var id = who(key);
            var values = Members.with("memberId", id, "date", today(), "weight", m.weight(), "fat", m.fat(), "waist", m.waist(), "chest", m.chest(), "hips", m.hips(), "arm", m.arm(), "thigh", m.thigh(), "pulse", m.pulse(), "online", true);
            // Typing it again on the same day corrects it.
            var same = db.fetchOne("SELECT id FROM gym.measure WHERE member_id = ?::uuid AND date = ?::date AND online AND archived_at IS NULL LIMIT 1", id, today());
            if (same == null) records.make(MEASURE, values);
            else { values.values().removeIf(java.util.Objects::isNull); values.keySet().removeAll(List.of("memberId", "date", "online")); if (values.isEmpty()) throw Problem.invalidField("weight", "Fill in at least one thing."); members.correct(same.get(0, UUID.class), values); }
            return gym.body(id);
        });
    }
    @PostMapping("/me/{key}/health")
    ResponseEntity<Asked> health(@PathVariable UUID company, @PathVariable UUID key, @RequestBody GymController.Health h, HttpServletRequest request) {
        return inside(company, request, () -> {
            var id = who(key);
            // After an answer that needs a doctor, only the gym can change it.
            if (!records.get(MEMBER, id).is("healthState", "NONE")) throw Problem.conflict("You answered these questions already. Talk to us when something has changed.");
            members.health(id, h.answers(), h.signed(), h.text(), true);
            return new Asked(records.get(MEMBER, id).text("healthState"));
        });
    }
    @PostMapping("/me/{key}/board") ResponseEntity<Show> board(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Show s, HttpServletRequest request) {
        return inside(company, request, () -> { members.set(MEMBER, who(key), Members.with("board", s.board()), s.board() ? "shows their name in challenges" : "hides their name in challenges"); return s; });
    }
    @PostMapping("/me/{key}/challenges/{id}") ResponseEntity<Asked> join(@PathVariable UUID company, @PathVariable UUID key, @PathVariable UUID id, HttpServletRequest request) {
        return inside(company, request, () -> { var member = who(key); if (db.fetchOne("SELECT 1 FROM gym.challenge WHERE id = ?::uuid AND open AND archived_at IS NULL LIMIT 1", id) == null) throw Problem.notFound(); training.enter(id, member); return new Asked("in"); });
    }
    @PostMapping("/me/{key}/challenges/{id}/leave") ResponseEntity<Asked> leave(@PathVariable UUID company, @PathVariable UUID key, @PathVariable UUID id, HttpServletRequest request) { return inside(company, request, () -> { training.withdraw(id, who(key)); return new Asked("out"); }); }

    @PostMapping("/me/{key}/pay")
    ResponseEntity<Go> pay(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        var ask = work(company, request, () -> { var id = who(key); return bills.ask(MEMBER, records.get(MEMBER, id), bills.charged(MEMBER, id).subtract(bills.paid(MEMBER, id)), members.page(id)); });
        try (var ignored = Actor.enter(Actor.system(company))) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Go(bills.start(ask))); }
    }
}
