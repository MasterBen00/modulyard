package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What the screens of the gym need besides the usual lists and forms. */
@RestController
@RequestMapping("/api/gym")
@Transactional
class GymController {

    record ClassToday(UUID id, String name, String time, int minutes, int booked, int capacity, String who) {}
    record Person(UUID id, String name) {}
    record Coming(UUID id, String name, OffsetDateTime at, String state, String phone) {}
    /** @param usual visits of this weekday on average */
    record Desk(List<Visits.Here> inside, Integer places, int today, BigDecimal usual, List<ClassToday> classes, List<Person> birthdays, List<Coming> trials, int freeLockers, int risks, List<BigDecimal> busy) {}
    record Found(UUID id, String name, String number, UUID photo, String plan, String state, String phone) {}
    record Enter(String why) {}
    record Lift(UUID exercise, String name, BigDecimal weight, Integer reps, BigDecimal once, LocalDate date) {}
    record Body(LocalDate date, BigDecimal weight, BigDecimal fat, BigDecimal muscle, BigDecimal waist) {}
    record Goal(UUID id, String name, String kind, BigDecimal first, BigDecimal target, BigDecimal now, LocalDate until, String state) {}
    record Subscription(UUID id, String plan, String state, LocalDate until, boolean ends, boolean unpaid) {}
    record Locker(UUID id, String name, LocalDate lastDay) {}
    record About(Subscription subscription, List<Visits.Warning> warnings, LocalDate last, int month, int weeks, Locker locker, UUID plan, String planName, LocalDate planEnds, List<Goal> goals, List<Body> body, List<Lift> lifts, List<Training.Muscle> muscles, List<Training.Used> exercises, UUID health, boolean canTrain, boolean canDesk, List<LocalDate> days) {}
    record Leave(LocalDate on, String why) {}
    record Address(String address) {}
    record Trainee(UUID id, String name, UUID photo, LocalDate last, String plan, LocalDate planEnds, int workouts, String healthState, String aim) {}
    record Talk(UUID id, UUID member, String name, LocalDate date, String day, String bests, String text, String feeling, boolean answered) {}
    record Train(List<Trainee> members, List<Talk> workouts, boolean canSeeAll) {}
    record Reply(String text) {}
    record Give(UUID member, LocalDate startsOn) {}
    record Id(UUID id) {}
    record Health(List<Members.Said> answers, String signed, String text) {}
    record Board(List<Training.Place> places, boolean over, boolean canEdit) {}
    record Join(UUID member) {}
    record Box(UUID id, String name, String area, String size, BigDecimal price, boolean broken, UUID rent, UUID member, String memberName, LocalDate since, LocalDate lastDay, String key) {}
    record Lockers(List<Box> lockers, boolean canRent, boolean canCharge) {}
    record Count(int count) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Access access;
    private final Visits visits;
    private final Members members;
    private final Training training;
    private final Settings settings;
    private final RunningBills bills;
    private final Starter starter;

    GymController(DSLContext db, Company.Current companies, Records records, Access access, Visits visits, Members members, Training training, Settings settings, RunningBills bills, Starter starter) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.access = access;
        this.visits = visits;
        this.members = members;
        this.training = training;
        this.settings = settings;
        this.bills = bills;
        this.starter = starter;
    }

    private LocalDate today() { return companies.get().today(); }
    private static void see(String type) { Actor.current().require(type + ".view"); }

    // ---- the front desk

    List<ClassToday> classes(LocalDate day) {
        return db.fetch("SELECT s.id, v.name, s.time, s.minutes, s.booked, s.capacity, (SELECT string_agg(r.name, ', ' ORDER BY r.name) FROM bookings.session_resource x JOIN bookings.resource r ON r.id = x.resource_id AND r.kind = 'PERSON' WHERE x.parent_id = s.id) FROM bookings.session s JOIN bookings.service v ON v.id = s.service_id WHERE s.date = ?::date AND s.state = 'PLANNED' AND s.archived_at IS NULL ORDER BY s.time, v.name LIMIT 100", day)
                .map(r -> new ClassToday(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, String.class)));
    }

    @GetMapping("/desk")
    public Desk desk() {
        Actor.current().require(Visits.DESK);
        var today = today();
        int day = today.getDayOfWeek().getValue() - 1;
        var busy = List.of(visits.busy()[day]);
        return new Desk(visits.inside(), settings.get().places(), db.fetchSingle("SELECT count(*)::int FROM " + Visits.DAYS + " d WHERE d.day = ?::date", today).get(0, Integer.class), busy.stream().reduce(BigDecimal.ZERO, BigDecimal::add), classes(today),
                db.fetch("SELECT id, name FROM gym.member WHERE state = 'ACTIVE' AND archived_at IS NULL AND to_char(born, 'MMDD') = to_char(?::date, 'MMDD') ORDER BY name LIMIT 50", today).map(r -> new Person(r.get(0, UUID.class), r.get(1, String.class))),
                !Actor.current().can(TRIAL + ".view") ? List.of() : db.fetch("SELECT id, name, visit_at, state, phone FROM gym.trial WHERE archived_at IS NULL AND (state = 'NEW' OR state IN ('BOOKED', 'CAME') AND visit_at >= ?::timestamptz AND visit_at < ?::timestamptz) ORDER BY visit_at NULLS LAST, number LIMIT 30", today.atStartOfDay(companies.get().timeZone()).toOffsetDateTime(), today.plusDays(1).atStartOfDay(companies.get().timeZone()).toOffsetDateTime())
                        .map(r -> new Coming(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, String.class), r.get(4, String.class))),
                db.fetchSingle("SELECT count(*)::int FROM gym.locker l WHERE l.archived_at IS NULL AND NOT l.broken AND NOT EXISTS (SELECT 1 FROM gym.rent r WHERE r.locker_id = l.id AND r.state = 'ACTIVE' AND r.archived_at IS NULL)").get(0, Integer.class), Actor.current().can(CARE + ".view") ? visits.risks(today, null).size() : 0, busy);
    }

    /** By name, number, phone, or the code of a card that a reader types. */
    @GetMapping("/find")
    public List<Found> find(@RequestParam String q) {
        Actor.current().require(Visits.DESK);
        var text = q.strip();
        if (text.length() < 2) return List.of();
        var like = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return db.fetch("SELECT m.id, m.name, m.number, m.photo, p.name, coalesce(s.state, 'NONE'), c.phone FROM gym.member m JOIN contacts.contact c ON c.id = m.contact_id LEFT JOIN subscriptions.subscription s ON s.id = m.subscription_id LEFT JOIN subscriptions.plan p ON p.id = s.plan_id LEFT JOIN subscriptions.card k ON k.id = m.card_id"
                        + " WHERE m.archived_at IS NULL AND (m.name ILIKE ? OR m.number ILIKE ? OR replace(c.phone, ' ', '') LIKE replace(?, ' ', '') OR k.code = upper(regexp_replace(?, '[\\s-]', '', 'g'))) ORDER BY (k.code = upper(?)) DESC NULLS LAST, m.state = 'LEFT', m.name LIMIT 12", like, like, like, text, text)
                .map(r -> new Found(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class)));
    }
    @PostMapping("/members/{id}/in")
    public Visits.In enter(@PathVariable UUID id, @RequestBody Enter e) {
        var in = visits.enter(id, e.why());
        if (in.in() && !in.again()) members.goals(id);
        return in;
    }
    @PostMapping("/visits/{id}/out") public void out(@PathVariable UUID id) { visits.leave(id); }
    @DeleteMapping("/visits/{id}") public void remove(@PathVariable UUID id) { visits.remove(id); }
    @GetMapping("/busy") public BigDecimal[][] busy() { Actor.current().require(Visits.DESK); return visits.busy(); }

    // ---- one member

    List<Goal> goals(UUID member, boolean all) {
        return db.fetch("SELECT id, name, kind, first, target, now, until, state FROM gym.goal WHERE member_id = ?::uuid AND archived_at IS NULL AND (? OR state = 'OPEN' OR reached_on > ?::date - 90) ORDER BY state = 'OPEN' DESC, until NULLS LAST, starts_on DESC LIMIT 30", member, all, today())
                .map(r -> new Goal(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, LocalDate.class), r.get(7, String.class)));
    }
    List<Body> body(UUID member) { return db.fetch("SELECT * FROM (SELECT date, weight, fat, muscle, waist FROM gym.measure WHERE member_id = ?::uuid AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 100) x ORDER BY 1", member).map(r -> new Body(r.get(0, LocalDate.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class))); }
    List<Lift> lifts(UUID member) {
        return db.fetch("SELECT * FROM (SELECT DISTINCT ON (e.id) e.id, e.name, l.weight, l.reps, round(" + Training.ONCE + ", 1) AS once, w.date FROM gym.workout w JOIN gym.workout_line l ON l.parent_id = w.id JOIN gym.exercise e ON e.id = l.exercise_id WHERE w.member_id = ?::uuid AND w.archived_at IS NULL AND e.kind = 'WEIGHT' AND " + Training.ONCE + " IS NOT NULL ORDER BY e.id, " + Training.ONCE + " DESC, w.date) x ORDER BY once DESC LIMIT 30", member)
                .map(r -> new Lift(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, Integer.class), r.get(4, BigDecimal.class), r.get(5, LocalDate.class)));
    }
    Subscription subscription(UUID id) {
        var s = id == null ? null : db.fetchOne("SELECT s.id, p.name, s.state, s.period_end, s.at_end, s.unpaid FROM subscriptions.subscription s JOIN subscriptions.plan p ON p.id = s.plan_id WHERE s.id = ?::uuid", id);
        return s == null ? null : new Subscription(s.get(0, UUID.class), s.get(1, String.class), s.get(2, String.class), s.get(3, LocalDate.class), "END".equals(s.get(4)), s.get(5, Boolean.class));
    }
    List<LocalDate> days(UUID member) { return db.fetch("SELECT d.day FROM " + Visits.DAYS + " d WHERE d.member_id = ?::uuid AND d.day > ?::date - 84 ORDER BY 1", member, today()).getValues(0, LocalDate.class); }

    @GetMapping("/members/{id}")
    public About about(@PathVariable UUID id) {
        var m = records.get(MEMBER, id);
        var today = today();
        var last = db.fetchSingle("SELECT max(d.day) FROM " + Visits.DAYS + " d WHERE d.member_id = ?::uuid", id).get(0, LocalDate.class);
        var locker = db.fetchOne("SELECT r.id, l.name, r.last_day FROM gym.rent r JOIN gym.locker l ON l.id = r.locker_id WHERE r.member_id = ?::uuid AND r.state = 'ACTIVE' AND r.archived_at IS NULL ORDER BY r.first_day LIMIT 1", id);
        var plan = db.fetchOne("SELECT id, name, ends_on FROM gym.plan WHERE member_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", id);
        var me = Actor.current();
        // Weight and health are only for those who may open these lists.
        var health = me.can(HEALTH + ".view") ? db.fetchOne("SELECT id FROM gym.health WHERE member_id = ?::uuid AND archived_at IS NULL ORDER BY date DESC, id DESC LIMIT 1", id) : null;
        boolean train = me.can(WORKOUT + ".view");
        return new About(subscription(m.link("subscriptionId")), visits.warnings(m), last, visits.count(id, today.minusDays(29), today), visits.weeks(id, today), locker == null ? null : new Locker(locker.get(0, UUID.class), locker.get(1, String.class), locker.get(2, LocalDate.class)),
                plan == null ? null : plan.get(0, UUID.class), plan == null ? null : plan.get(1, String.class), plan == null ? null : plan.get(2, LocalDate.class), me.can(GOAL + ".view") ? goals(id, false) : List.of(), me.can(MEASURE + ".view") ? body(id) : List.of(), train ? lifts(id) : List.of(), train ? training.muscles(id) : List.of(), train ? training.used(id) : List.of(),
                health == null ? null : health.get(0, UUID.class), training.trains(id), me.can(Visits.DESK), days(id));
    }
    @PostMapping("/members/{id}/leave") public void leave(@PathVariable UUID id, @RequestBody Leave l) { access.edit(MEMBER, records.get(MEMBER, id)); members.left(id, l.on(), l.why()); }
    @GetMapping("/members/{id}/page") public Address page(@PathVariable UUID id) { access.edit(MEMBER, records.get(MEMBER, id)); return new Address(members.page(id)); }
    @PostMapping("/members/{id}/new-page") public Address newPage(@PathVariable UUID id) { access.edit(MEMBER, records.get(MEMBER, id)); members.page(id); members.renewPage(id); return new Address(members.page(id)); }
    @GetMapping("/questions") public List<Members.Question> questions() { see(MEMBER); return members.questions(); }
    @PostMapping("/members/{id}/health") public Id health(@PathVariable UUID id, @RequestBody Health h) { Actor.current().require(HEALTH + ".create"); records.get(MEMBER, id); return new Id(members.health(id, h.answers(), h.signed(), h.text(), false)); }

    @GetMapping("/members/{id}/today") public Training.Session session(@PathVariable UUID id, @RequestParam(required = false) String day) { see(PLAN); records.get(MEMBER, id); return training.session(id, day); }
    @GetMapping("/members/{id}/progress") public List<Training.Point> progress(@PathVariable UUID id, @RequestParam UUID exercise) { see(WORKOUT); records.get(MEMBER, id); return training.progress(id, exercise); }
    @PostMapping("/members/{id}/workouts") public Training.Saved log(@PathVariable UUID id, @RequestBody Training.Log log) { Actor.current().require(WORKOUT + ".create"); records.get(MEMBER, id); return training.log(id, log, false); }

    // ---- trainers

    @GetMapping("/train")
    public Train train(@RequestParam(defaultValue = "false") boolean all) {
        see(MEMBER);
        var me = Actor.current();
        boolean every = me.can(Training.EVERY);
        var who = all && every ? null : me.userId();
        var list = db.fetch("SELECT m.id, m.name, m.photo, (SELECT max(d.day) FROM " + Visits.DAYS + " d WHERE d.member_id = m.id), p.name, p.ends_on, (SELECT count(*)::int FROM gym.workout w WHERE w.member_id = m.id AND w.archived_at IS NULL AND w.date > ?::date - 28), m.health_state, m.aim FROM gym.member m LEFT JOIN gym.plan p ON p.member_id = m.id AND p.state = 'ACTIVE' AND p.archived_at IS NULL WHERE m.state = 'ACTIVE' AND m.archived_at IS NULL AND (?::uuid IS NULL OR m.trainer_id = ?::uuid) ORDER BY p.ends_on NULLS FIRST, m.name LIMIT 300", today(), who, who)
                .map(r -> new Trainee(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, LocalDate.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, Integer.class), r.get(7, String.class), r.get(8, String.class)));
        var talks = !me.can(WORKOUT + ".view") ? List.<Talk>of() : db.fetch("SELECT w.id, m.id, m.name, w.date, w.day, w.bests, w.text, w.feeling, w.reply IS NOT NULL FROM gym.workout w JOIN gym.member m ON m.id = w.member_id WHERE w.archived_at IS NULL AND m.archived_at IS NULL AND w.date > ?::date - 14 AND (?::uuid IS NULL OR m.trainer_id = ?::uuid) ORDER BY (w.text IS NOT NULL AND w.reply IS NULL) DESC, w.date DESC, w.id DESC LIMIT 40", today(), who, who)
                .map(r -> new Talk(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, Boolean.class)));
        return new Train(list, talks, every);
    }
    @PostMapping("/workouts/{id}/reply")
    public void reply(@PathVariable UUID id, @RequestBody Reply r) {
        var w = records.get(WORKOUT, id);
        if (!training.trains(w.link("memberId"))) throw Problem.notAllowed("You can write only for members you train.");
        var text = Members.cut(r.text(), 2000);
        if (text == null) throw Problem.invalidField("text", "Write an answer.");
        members.set(WORKOUT, id, Members.with("reply", text), "answered");
    }
    @PostMapping("/programmes/{id}/give")
    public Id give(@PathVariable UUID id, @RequestBody Give g) {
        records.get(PROGRAMME, id);
        records.get(MEMBER, g.member());
        return new Id(records.create(PLAN, Members.with("memberId", g.member(), "programmeId", id, "startsOn", g.startsOn() == null ? today() : g.startsOn())));
    }

    // ---- people who stay away, trials, challenges and lockers

    @GetMapping("/care") public List<Visits.Risk> care(@RequestParam(defaultValue = "false") boolean mine) { see(CARE); return visits.risks(today(), mine ? Actor.current().userId() : null); }
    @PostMapping("/trials/{id}/join") public Id join(@PathVariable UUID id) { Actor.current().require(MEMBER + ".create"); var t = records.get(TRIAL, id); access.edit(TRIAL, t); return new Id(members.join(t)); }

    @GetMapping("/challenges/{id}") public Board board(@PathVariable UUID id) { var c = records.get(CHALLENGE, id); return new Board(training.board(c), c.date("lastDay").isBefore(today()), Actor.current().can(CHALLENGE + ".edit")); }
    @PostMapping("/challenges/{id}/join") public void enter(@PathVariable UUID id, @RequestBody Join j) { access.edit(CHALLENGE, records.get(CHALLENGE, id)); training.enter(id, j.member()); }
    @DeleteMapping("/challenges/{id}/members/{member}") public void withdraw(@PathVariable UUID id, @PathVariable UUID member) { access.edit(CHALLENGE, records.get(CHALLENGE, id)); training.withdraw(id, member); }

    @GetMapping("/lockers")
    public Lockers lockers() {
        see(LOCKER);
        return new Lockers(db.fetch("SELECT l.id, l.name, l.area, l.size, l.price, l.broken, r.id, m.id, m.name, r.first_day, r.last_day, r.key_number FROM gym.locker l LEFT JOIN gym.rent r ON r.locker_id = l.id AND r.state = 'ACTIVE' AND r.archived_at IS NULL LEFT JOIN gym.member m ON m.id = r.member_id WHERE l.archived_at IS NULL ORDER BY l.area NULLS FIRST, length(l.name), l.name LIMIT 2000")
                .map(r -> new Box(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, Boolean.class), r.get(6, UUID.class), r.get(7, UUID.class), r.get(8, String.class), r.get(9, LocalDate.class), r.get(10, LocalDate.class), r.get(11, String.class))),
                Actor.current().can(RENT + ".create"), Actor.current().can(GymTypes.MONEY));
    }
    @PostMapping("/lockers/charge") public Count charge() { Actor.current().require(GymTypes.MONEY); return new Count(members.chargeLockers(today())); }

    @GetMapping("/settings") public Settings.Values settings() { Actor.current().require(GymTypes.SETTINGS); return settings.get(); }
    @PutMapping("/settings") public void settings(@RequestBody Settings.Values v) { Actor.current().require(GymTypes.SETTINGS); settings.save(v); }
    /** Adds the usual exercises, health questions and two programmes. What is there already stays as it is. */
    @PostMapping("/starter") public Count starter() { Actor.current().require(GymTypes.SETTINGS); return new Count(starter.add()); }
    /** Units for everybody who sees weights. */
    @GetMapping("/units") public java.util.Map<String, String> units() { see(MEMBER); return java.util.Map.of("weight", settings.get().weight(), "length", settings.get().lengthUnit().toLowerCase()); }
}
