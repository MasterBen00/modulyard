package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.ROSTER;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Shifts people give away and shifts nobody has yet. A colleague takes one, a manager agrees, and only then the plan changes. */
@RestController
@RequestMapping("/api/hr/swaps")
class ShiftSwaps {

    private static final String LINK = "hr.swap";
    private static final int AHEAD = 42;

    record MyShift(LocalDate day, String shift, boolean offered) {}
    /** @param why why this person cannot take it, or null */
    record Offer(UUID id, LocalDate day, String shift, String from, String department, String taker, String note, String state, String why, boolean mine) {}
    record Choice(UUID id, String name) {}
    record Page(List<MyShift> shifts, List<Offer> offers, List<Offer> mine, List<Offer> decide, boolean canOpen, List<Choice> kinds, List<Choice> departments) {}
    record Give(LocalDate day, String note) {}
    record Open(LocalDate day, UUID shiftId, UUID departmentId, Integer people, String note) {}
    record Decide(boolean yes) {}
    private record Swap(UUID id, UUID giver, UUID department, LocalDate day, UUID shift, UUID taker, String state, String note, UUID madeBy, String shiftName) {}

    private final DSLContext db;
    private final People people;
    private final Planning planning;
    private final Decisions decisions;
    private final Company.Current companies;

    ShiftSwaps(DSLContext db, People people, Planning planning, Decisions decisions, Company.Current companies) {
        this.db = db;
        this.people = people;
        this.planning = planning;
        this.decisions = decisions;
        this.companies = companies;
    }

    private List<Swap> swaps(String where, Object... values) {
        return db.fetch("SELECT s.id, s.giver_id, s.department_id, s.day, s.shift_id, s.taker_id, s.state, s.note, s.created_by, h.name || ', ' || h.starts || ' to ' || h.ends FROM hr.swap s JOIN hr.shift h ON h.id = s.shift_id WHERE " + where, values)
                .map(r -> new Swap(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, LocalDate.class), r.get(4, UUID.class), r.get(5, UUID.class), r.get(6, String.class), r.get(7, String.class), r.get(8, UUID.class), r.get(9, String.class)));
    }

    private boolean plans() { return People.all(ROSTER + ".edit") || !people.myTeam().isEmpty(); }

    @GetMapping
    @Transactional(readOnly = true)
    public Page page() {
        Actor.current().require(People.SELF);
        var today = companies.get().today();
        var me = people.findMe().orElse(null);
        var live = swaps("s.day >= ?::date AND s.state IN ('OPEN', 'TAKEN') ORDER BY s.day, s.id", today);
        var shifts = new ArrayList<MyShift>();
        if (me != null) {
            var book = planning.book(List.of(me.id()), today, today.plusDays(AHEAD));
            for (var day = today; !day.isAfter(today.plusDays(AHEAD)); day = day.plusDays(1)) {
                var shift = book.employed(me, day) ? book.day(me.id(), day).shift() : null;
                var on = day;
                if (shift != null) shifts.add(new MyShift(day, shift.name() + ", " + shift.starts() + " to " + shift.ends(), live.stream().anyMatch(s -> me.id().equals(s.giver()) && s.day().equals(on))));
            }
        }
        boolean plans = plans();
        return new Page(shifts, live.stream().filter(s -> me != null && s.state().equals("OPEN") && !me.id().equals(s.giver()) && near(s, me)).map(s -> offer(s, why(s, me))).toList(),
                live.stream().filter(s -> me != null && (me.id().equals(s.giver()) || me.id().equals(s.taker())) || Actor.current().userId().equals(s.madeBy())).map(s -> offer(s, null)).toList(),
                live.stream().filter(s -> s.state().equals("TAKEN") && may(s)).map(s -> offer(s, null)).toList(), plans, plans ? planning.shifts().stream().map(s -> new Choice(s.id(), s.name())).toList() : List.of(),
                plans ? db.fetch("SELECT id, name FROM platform.department WHERE archived_at IS NULL ORDER BY name").map(r -> new Choice(r.get(0, UUID.class), r.get(1, String.class))) : List.of());
    }

    private Offer offer(Swap s, String why) {
        return new Offer(s.id(), s.day(), s.shiftName(), s.giver() == null ? null : people.get(s.giver()).name(), s.department() == null ? null : db.fetchOne("SELECT name FROM platform.department WHERE id = ?::uuid", s.department()).get(0, String.class),
                s.taker() == null ? null : people.get(s.taker()).name(), s.note(), s.state(), why, Actor.current().userId().equals(s.madeBy()));
    }

    /** People see offers of their own department, and those meant for everybody. */
    private static boolean near(Swap s, People.Person me) { return s.department() == null || s.department().equals(me.departmentId()); }

    private String why(Swap s, People.Person person) {
        var book = planning.book(List.of(person.id()), s.day(), s.day());
        if (!book.employed(person, s.day())) return "Does not work here on that day.";
        if (book.day(person.id(), s.day()).shift() != null) return "Works on that day already.";
        return db.fetchOne("SELECT 1 FROM hr.leave_request WHERE employee_id = ?::uuid AND state = 'APPROVED' AND archived_at IS NULL AND ?::date BETWEEN starts_on AND ends_on LIMIT 1", person.id(), s.day()) != null ? "Is on leave on that day." : null;
    }

    private boolean may(Swap s) {
        var taker = people.get(s.taker());
        return !Actor.current().userId().equals(taker.userId()) && decisions.may(s.giver() == null ? taker : people.get(s.giver()));
    }

    @PostMapping("/give")
    @Transactional
    public void give(@RequestBody Give body) {
        var me = people.lock(people.me().id());
        var shift = future(body.day()) ? planning.book(List.of(me.id()), body.day(), body.day()).day(me.id(), body.day()).shift() : null;
        if (shift == null) throw Problem.invalidField("day", "You have no shift on that day.");
        if (!swaps("s.giver_id = ?::uuid AND s.day = ?::date AND s.state IN ('OPEN', 'TAKEN')", me.id(), body.day()).isEmpty()) throw Problem.conflict("You offered this shift already.");
        var id = insert(me.id(), me.departmentId(), body.day(), shift.id(), body.note());
        var near = people.find("WHERE e.archived_at IS NULL AND e.user_id IS NOT NULL AND e.id <> ?::uuid AND e.department_id = ?::uuid", me.id(), me.departmentId());
        people.tell(near.stream().map(People.Person::userId).toList(), me.name() + " gives away a shift on " + companies.get().date(body.day()), LINK, id);
    }

    private boolean future(LocalDate day) {
        if (day == null || day.isBefore(companies.get().today()) || day.isAfter(companies.get().today().plusDays(366))) throw Problem.invalidField("day", "Choose a day from today on.");
        return true;
    }

    private UUID insert(UUID giver, UUID department, LocalDate day, UUID shift, String note) {
        return db.fetchOne("INSERT INTO hr.swap (company_id, giver_id, department_id, day, shift_id, note, created_by) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::date, ?::uuid, ?, ?::uuid) RETURNING id",
                giver, department, day, shift, note == null || note.isBlank() ? null : note.strip(), Actor.current().userId()).get(0, UUID.class);
    }

    @PostMapping("/open")
    @Transactional
    public void open(@RequestBody Open body) {
        Actor.current().require(People.SELF);
        if (!plans()) throw Problem.notFound();
        future(body.day());
        if (planning.shifts().stream().noneMatch(s -> s.id().equals(body.shiftId()))) throw Problem.invalidField("shiftId", "Choose a shift.");
        if (body.departmentId() != null && db.fetchOne("SELECT 1 FROM platform.department WHERE id = ?::uuid LIMIT 1", body.departmentId()) == null) throw Problem.invalidField("departmentId", "Choose one from the list.");
        int count = body.people() == null ? 1 : body.people();
        if (count < 1 || count > 50) throw Problem.invalidField("people", "Use 1 to 50.");
        UUID last = null;
        for (int i = 0; i < count; i++) last = insert(null, body.departmentId(), body.day(), body.shiftId(), body.note());
        people.tell(people.find("WHERE e.archived_at IS NULL AND e.user_id IS NOT NULL AND (?::uuid IS NULL OR e.department_id = ?::uuid)", body.departmentId(), body.departmentId()).stream().map(People.Person::userId).toList(),
                "A shift is open on " + companies.get().date(body.day()), LINK, last);
    }

    private Swap lock(UUID id, String... states) {
        var swap = swaps("s.id = ?::uuid FOR UPDATE OF s", id).stream().findFirst().orElseThrow(Problem::notFound);
        if (!List.of(states).contains(swap.state()) || swap.day().isBefore(companies.get().today())) throw Problem.conflict("This has changed. Reload to see how it is now.");
        return swap;
    }

    @PostMapping("/{id}/take")
    @Transactional
    public void take(@PathVariable UUID id) {
        var me = people.me();
        var swap = lock(id, "OPEN");
        if (!near(swap, me) || me.id().equals(swap.giver())) throw Problem.notFound();
        var why = why(swap, me);
        if (why != null) throw Problem.conflict("You cannot take this. " + why);
        db.execute("UPDATE hr.swap SET state = 'TAKEN', taker_id = ?::uuid WHERE id = ?::uuid", me.id(), id);
        var managers = people.managersOf(swap.giver() == null ? me : people.get(swap.giver())).stream().filter(u -> !u.equals(me.userId())).toList();
        people.tell(managers.isEmpty() ? people.holders(Decisions.ANY) : managers.subList(0, 1), "Please approve: " + me.name() + " takes a shift on " + companies.get().date(swap.day()), LINK, id);
    }

    @PostMapping("/{id}/decide")
    @Transactional
    public void decide(@PathVariable UUID id, @RequestBody Decide body) {
        Actor.current().require(People.SELF);
        var swap = lock(id, "TAKEN");
        if (!may(swap)) throw Problem.notFound();
        // Always in the same order, so two answers never wait for each other.
        Stream.of(swap.giver(), swap.taker()).filter(Objects::nonNull).sorted().forEach(people::lock);
        var taker = people.get(swap.taker());
        if (body.yes()) {
            var why = why(swap, taker);
            if (why != null) throw Problem.conflict(taker.name() + ": " + why);
            if (swap.giver() != null) {
                var now = planning.book(List.of(swap.giver()), swap.day(), swap.day()).day(swap.giver(), swap.day()).shift();
                if (now == null || !now.id().equals(swap.shift())) throw Problem.conflict("The plan changed since. " + people.get(swap.giver()).name() + " does not have this shift any more.");
                planning.setRoster(swap.giver(), swap.day(), null, false);
            }
            planning.setRoster(swap.taker(), swap.day(), swap.shift(), false);
            db.execute("UPDATE hr.swap SET state = 'DONE' WHERE id = ?::uuid", id);
        } else db.execute("UPDATE hr.swap SET state = 'OPEN', taker_id = NULL WHERE id = ?::uuid", id);
        var both = new ArrayList<UUID>();
        both.add(taker.userId());
        if (swap.giver() != null) both.add(people.get(swap.giver()).userId());
        people.tell(both, "The shift on " + companies.get().date(swap.day()) + (body.yes() ? " goes to " + taker.name() : " does not go to " + taker.name()), LINK, id);
    }

    /** The giver keeps the shift after all, or the one who took it changes their mind. */
    @PostMapping("/{id}/drop")
    @Transactional
    public void drop(@PathVariable UUID id) {
        Actor.current().require(People.SELF);
        var swap = lock(id, "OPEN", "TAKEN");
        var me = people.findMe().map(People.Person::id).orElse(null);
        if (Actor.current().userId().equals(swap.madeBy())) db.execute("UPDATE hr.swap SET state = 'GONE' WHERE id = ?::uuid", id);
        else if (me != null && me.equals(swap.taker())) db.execute("UPDATE hr.swap SET state = 'OPEN', taker_id = NULL WHERE id = ?::uuid", id);
        else throw Problem.notFound();
    }
}
