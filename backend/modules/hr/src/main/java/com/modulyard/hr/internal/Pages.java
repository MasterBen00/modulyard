package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.hr.WorkRecords.Day;
import com.modulyard.hr.WorkRecords.Totals;
import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What the pages of HR show. A person sees themselves, a manager sees their team, and the rest needs a permission. */
@Component
class Pages {

    record Named(UUID id, String name) {}
    record MyBenefit(UUID id, String name, String provider, String memberNo, LocalDate from, LocalDate until, String about, List<String> family) {}
    record Request(String type, UUID id, UUID employeeId, String employee, String title, String state, String about, BigDecimal days, BigDecimal amount, String currency, OffsetDateTime at) {}
    record Session(UUID id, String from, String to, String source) {}
    record DayView(Day figures, List<Session> sessions) {}
    record Time(List<DayView> days, Totals totals) {}
    record Job(LocalDate startsOn, String kind, String position, String department, String branch, String manager) {}
    record Terms(UUID id, LocalDate startsOn, LocalDate endsOn, String kind, String wageKind, LocalDate probationEndsOn, LocalDate confirmedOn) {}
    record Paper(UUID id, String name, String kind, LocalDate expiresOn) {}
    record Me(UUID id, String name, String code, String position, String department, String branch, String manager, LocalDate joinedOn, OffsetDateTime clockedInAt, List<Leave.Balance> balances, List<Job> jobs, List<Terms> contracts, List<Paper> documents,
            List<Checklists.Step> steps, List<Request> requests, boolean team) {}
    record Node(UUID id, String name, String position, String department, UUID managerId, String email, String phone) {}
    record Away(LocalDate day, String part, String type, String state) {}
    record Row(UUID id, String name, String department, List<Away> away) {}
    record Holiday(LocalDate date, String name, UUID branchId) {}
    record Calendar(List<Row> people, List<Holiday> holidays, List<Named> departments, int awayLimit) {}
    record Slot(LocalDate day, UUID shiftId, String shift, String from, String to, boolean rostered, boolean planned, String holiday, String away, boolean employed) {}
    record RosterRow(UUID id, String name, String department, boolean mayChange, List<Slot> days) {}
    record Roster(List<RosterRow> people, List<Planning.Shift> shifts, List<Named> departments) {}
    record TeamDay(UUID id, String name, String department, Day figures, List<Session> sessions, Boolean in) {}
    record Team(List<TeamDay> people, List<Request> waiting) {}
    record Detail(Map<String, Object> values, Map<String, String> labels, boolean own, boolean mayDecide, boolean mayTakeBack, List<Leave.Away> conflicts, List<Leave.Balance> balances, List<Claims.Receipt> receipts, List<Session> before) {}

    private final DSLContext db;
    private final People people;
    private final Planning planning;
    private final Days days;
    private final Leave leave;
    private final Clock clock;
    private final Claims claims;
    private final Checklists checklists;
    private final Decisions decisions;
    private final Settings settings;
    private final Company.Current companies;
    private final Records records;

    Pages(DSLContext db, People people, Planning planning, Days days, Leave leave, Clock clock, Claims claims, Checklists checklists, Decisions decisions, Settings settings, Company.Current companies, Records records) {
        this.db = db;
        this.people = people;
        this.planning = planning;
        this.days = days;
        this.leave = leave;
        this.clock = clock;
        this.claims = claims;
        this.checklists = checklists;
        this.decisions = decisions;
        this.settings = settings;
        this.companies = companies;
        this.records = records;
    }

    /** Stops unless this is the person, somebody of their team, or somebody HR lets them see. */
    Person visible(UUID employee, String permission) {
        var person = people.get(employee);
        if (own(person)) return person;
        if (people.reaches(permission, person)) return person;
        if (!people.myTeam().contains(employee)) throw Problem.notFound();
        return person;
    }

    private static boolean own(Person person) { return person.userId() != null && person.userId().equals(Actor.current().userId()) && Actor.current().can(People.SELF); }

    // ---- my own page

    Me me() {
        var me = people.me();
        var open = clock.open(me.id(), Instant.now());
        var names = db.fetchSingle("SELECT p.name, d.name, b.name, m.name FROM hr.employee e LEFT JOIN hr.position p ON p.id = e.position_id LEFT JOIN platform.department d ON d.id = e.department_id LEFT JOIN platform.branch b ON b.id = e.branch_id LEFT JOIN hr.employee m ON m.id = e.manager_id WHERE e.id = ?::uuid", me.id());
        return new Me(me.id(), me.name(), me.code(), names.get(0, String.class), names.get(1, String.class), names.get(2, String.class), names.get(3, String.class), me.joinedOn(), open == null ? null : open.from().atOffset(java.time.ZoneOffset.UTC), leave.balances(me.id(), null), jobs(me.id()), terms(me.id()),
                db.resultQuery("SELECT id, name, kind, expires_on FROM hr.document WHERE employee_id = ?::uuid AND archived_at IS NULL ORDER BY name", me.id()).fetch(r -> new Paper(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class))),
                checklists.of(null, me.userId()), requests("r.employee_id = ?::uuid", me.id()), !people.team(me.id()).isEmpty());
    }

    List<Job> jobs(UUID employee) {
        return db.resultQuery("SELECT j.starts_on, j.kind, p.name, d.name, b.name, m.name FROM hr.job j LEFT JOIN hr.position p ON p.id = j.position_id LEFT JOIN platform.department d ON d.id = j.department_id LEFT JOIN platform.branch b ON b.id = j.branch_id LEFT JOIN hr.employee m ON m.id = j.manager_id WHERE j.employee_id = ?::uuid AND j.archived_at IS NULL ORDER BY j.starts_on DESC, j.id DESC", employee)
                .fetch(r -> new Job(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class)));
    }

    List<Terms> terms(UUID employee) {
        return db.resultQuery("SELECT id, starts_on, ends_on, kind, wage_kind, probation_ends_on, confirmed_on FROM hr.contract WHERE employee_id = ?::uuid AND archived_at IS NULL ORDER BY starts_on DESC", employee)
                .fetch(r -> new Terms(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, LocalDate.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, LocalDate.class)));
    }

    private List<Session> sessions(UUID employee, LocalDate from, LocalDate to, Map<LocalDate, List<Session>> into) {
        var all = new ArrayList<Session>();
        db.fetch("SELECT id, from_time, to_time, source, day FROM hr.attendance WHERE employee_id = ?::uuid AND archived_at IS NULL AND day BETWEEN ?::date AND ?::date ORDER BY coalesce(started_at, ended_at)", employee, from, to).forEach(r -> {
            var session = new Session(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class));
            all.add(session);
            into.computeIfAbsent(r.get(4, LocalDate.class), d -> new ArrayList<>()).add(session);
        });
        return all;
    }

    Time time(UUID employee, LocalDate from, LocalDate to) {
        var person = visible(employee, ATTENDANCE + ".view");
        var figures = days.of(List.of(person), from, to).get(employee);
        var sessions = new HashMap<LocalDate, List<Session>>();
        sessions(employee, from, to, sessions);
        return new Time(figures.stream().map(d -> new DayView(d, sessions.getOrDefault(d.date(), List.of()))).toList(), Days.add(figures));
    }

    List<Leave.Balance> balances(UUID employee, LocalDate on) { return leave.balances(visible(employee, LEAVE_ENTRY + ".view").id(), on); }

    // ---- requests

    private List<Request> requests(String where, Object value) {
        return db.resultQuery("""
                SELECT r.type, r.id, e.id, e.name, r.title, r.state, r.about, r.days, r.amount, r.currency, r.created_at FROM (
                    SELECT 'hr.leave_request' AS type, l.id, l.employee_id, t.name AS title, l.state, concat_ws(' to ', to_char(l.starts_on, 'YYYY-MM-DD'), to_char(nullif(l.ends_on, l.starts_on), 'YYYY-MM-DD')) AS about, l.days, NULL::numeric AS amount, NULL AS currency, l.manager_ok, l.created_at FROM hr.leave_request l JOIN hr.leave_type t ON t.id = l.leave_type_id WHERE l.archived_at IS NULL
                    UNION ALL SELECT 'hr.correction', id, employee_id, 'Attendance correction', state, to_char(day, 'YYYY-MM-DD'), NULL, NULL, NULL, manager_ok, created_at FROM hr.correction WHERE archived_at IS NULL
                    UNION ALL SELECT 'hr.claim', id, employee_id, name, state, number, NULL, total, currency, manager_ok, created_at FROM hr.claim WHERE archived_at IS NULL) r
                  JOIN hr.employee e ON e.id = r.employee_id WHERE\s""" + where + " ORDER BY (r.state = 'WAITING') DESC, r.created_at DESC LIMIT 200", value)
                .fetch(r -> new Request(r.get(0, String.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, String.class), r.get(10, OffsetDateTime.class)));
    }

    /** One request, for the person, their managers, HR, and whoever an approval rule asks. */
    Detail request(String type, UUID id) {
        if (!Decisions.TYPES.contains(type)) throw Problem.notFound();
        var request = decisions.read(type, id);
        var person = people.get(request.link("employeeId"));
        boolean own = own(person), may = decisions.may(person);
        boolean asked = db.fetchOne("SELECT 1 FROM platform.approval WHERE record_type = ? AND record_id = ?::uuid AND approver_id = ?::uuid LIMIT 1", type, id, Actor.current().userId()) != null;
        if (!own && !may && !asked) request = records.get(type, id);
        boolean waiting = request.text("state").equals("WAITING");
        var away = type.equals(LEAVE_REQUEST) ? leave.conflicts(person, request.date("startsOn"), request.date("endsOn")) : List.<Leave.Away>of();
        var balances = type.equals(LEAVE_REQUEST) ? balance(person.id(), request) : List.<Leave.Balance>of();
        var before = new ArrayList<Session>();
        if (type.equals(CORRECTION)) before.addAll(sessions(person.id(), request.date("day"), request.date("day"), new HashMap<>()));
        boolean back = waiting && (own || may && !type.equals(CLAIM)) || type.equals(LEAVE_REQUEST) && request.text("state").equals("APPROVED") && (may || own && request.date("startsOn").isAfter(companies.get().today()));
        return new Detail(request.values(), request.labels(), own, waiting && may && !request.yes("managerOk"), back && !type.equals(CORRECTION), away, balances, type.equals(CLAIM) ? claims.receipts(id) : List.of(), before);
    }

    private List<Leave.Balance> balance(UUID person, Rec request) {
        return leave.balances(person, null).stream().filter(b -> b.typeId().equals(request.link("leaveTypeId"))).toList();
    }

    // ---- everybody

    List<Node> chart() {
        Actor.current().require(People.SELF);
        return db.resultQuery("SELECT e.id, e.name, p.name, d.name, e.manager_id, e.work_email, e.work_phone FROM hr.employee e LEFT JOIN hr.position p ON p.id = e.position_id LEFT JOIN platform.department d ON d.id = e.department_id WHERE e.archived_at IS NULL AND e.state = 'ACTIVE' ORDER BY e.name, e.id")
                .fetch(r -> new Node(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class), r.get(5, String.class), r.get(6, String.class)));
    }

    private List<Named> departments() { return db.resultQuery("SELECT id, name FROM platform.department WHERE archived_at IS NULL ORDER BY name").fetch(r -> new Named(r.get(0, UUID.class), r.get(1, String.class))); }
    private String department(Person person, List<Named> all) { return all.stream().filter(d -> d.id().equals(person.departmentId())).map(Named::name).findFirst().orElse(null); }

    private static void range(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || from.plusDays(62).isBefore(to)) throw Problem.invalidField("to", "Choose between 1 and 62 days.");
    }

    /** Colleagues see that somebody is away. Why, and what still waits, only managers and HR see. */
    Calendar calendar(LocalDate from, LocalDate to, UUID department) {
        Actor.current().require(People.SELF);
        range(from, to);
        var team = people.myTeam();
        boolean all = People.all(LEAVE_REQUEST + ".view");
        var departments = departments();
        var away = new HashMap<UUID, List<Away>>();
        db.fetch("SELECT r.employee_id, d.day, d.part, t.name, r.state, e.user_id FROM hr.leave_day d JOIN hr.leave_request r ON r.id = d.request_id JOIN hr.leave_type t ON t.id = r.leave_type_id JOIN hr.employee e ON e.id = r.employee_id WHERE r.state IN ('WAITING', 'APPROVED') AND d.day BETWEEN ?::date AND ?::date ORDER BY d.day", from, to).forEach(r -> {
            boolean near = all || team.contains(r.get(0, UUID.class)) || Actor.current().userId().equals(r.get(5));
            if (near || r.get(4).equals("APPROVED")) away.computeIfAbsent(r.get(0, UUID.class), e -> new ArrayList<>()).add(new Away(r.get(1, LocalDate.class), r.get(2, String.class), near ? r.get(3, String.class) : null, r.get(4, String.class)));
        });
        var rows = working(from, to, department).stream().map(p -> new Row(p.id(), p.name(), department(p, departments), away.getOrDefault(p.id(), List.of()))).toList();
        return new Calendar(rows, db.resultQuery("SELECT date, name, branch_id FROM hr.holiday WHERE archived_at IS NULL AND date BETWEEN ?::date AND ?::date ORDER BY date", from, to).fetch(r -> new Holiday(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, UUID.class))), departments, settings.get().awayLimit());
    }

    private List<Person> working(LocalDate from, LocalDate to, UUID department) {
        return people.find("WHERE e.archived_at IS NULL AND e.joined_on <= ?::date AND (e.left_on IS NULL OR e.left_on >= ?::date) AND (?::uuid IS NULL OR e.department_id = ?::uuid) ORDER BY e.name, e.id", to, from, department, department);
    }

    Roster roster(LocalDate from, LocalDate to, UUID department) {
        range(from, to);
        boolean all = People.all(ROSTER + ".view"), edit = People.all(ROSTER + ".edit");
        var team = people.myTeam();
        // Somebody without a team sees the own days.
        var self = !all && team.isEmpty() ? people.findMe().map(Person::id).orElse(null) : null;
        if (!all && team.isEmpty() && self == null) Actor.current().require(ROSTER + ".view");
        var shown = working(from, to, department).stream().filter(p -> all || team.contains(p.id()) || p.id().equals(self)).toList();
        var book = planning.book(shown.stream().map(Person::id).toList(), from, to);
        var departments = departments();
        var away = db.fetch("SELECT r.employee_id, d.day, d.part FROM hr.leave_day d JOIN hr.leave_request r ON r.id = d.request_id WHERE r.state = 'APPROVED' AND d.day BETWEEN ?::date AND ?::date", from, to).stream()
                .collect(Collectors.toMap(r -> r.get(0) + " " + r.get(1), r -> r.get(2, String.class), (a, b) -> "FULL"));
        var rows = shown.stream().map(p -> {
            var slots = from.datesUntil(to.plusDays(1)).map(day -> {
                var plan = book.day(p.id(), day);
                var shift = plan.shift();
                return new Slot(day, shift == null ? null : shift.id(), shift == null ? null : shift.name(), shift == null ? null : shift.starts().toString(), shift == null ? null : shift.ends().toString(), plan.rostered(), plan.planned(), plan.holiday(), away.get(p.id() + " " + day), book.employed(p, day));
            }).toList();
            return new RosterRow(p.id(), p.name(), department(p, departments), edit || team.contains(p.id()), slots);
        }).toList();
        return new Roster(rows, planning.shifts(), departments);
    }

    /** HR changes any day. A manager plans the team's days from today on. */
    void setRoster(UUID employee, LocalDate day, UUID shift, boolean clear) {
        if (!People.all(ROSTER + ".edit")) {
            if (!people.myTeam().contains(employee)) throw Problem.notFound();
            if (day != null && day.isBefore(companies.get().today())) throw Problem.notAllowed("Only HR changes days that have passed.");
        }
        planning.setRoster(employee, day, shift, clear);
    }

    /** What waits for the person who is acting, and how the team is on one day. */
    Team team(LocalDate day) {
        boolean all = People.all(ATTENDANCE + ".view"), any = Actor.current().can(Decisions.ANY);
        Set<UUID> team = people.myTeam();
        var on = day == null ? companies.get().today() : day;
        var shown = working(on, on, null).stream().filter(p -> all || team.contains(p.id())).toList();
        var figures = days.of(shown, on, on);
        var departments = departments();
        var now = Instant.now();
        var rows = shown.stream().filter(p -> !figures.get(p.id()).isEmpty()).map(p -> new TeamDay(p.id(), p.name(), department(p, departments), figures.get(p.id()).getFirst(), sessions(p.id(), on, on, new HashMap<>()), clock.open(p.id(), now) != null)).toList();
        var mine = people.findMe().map(Person::id).orElse(null);
        var waiting = any ? requests("r.state = 'WAITING' AND NOT r.manager_ok AND r.employee_id IS DISTINCT FROM ?::uuid", mine) : requests("r.state = 'WAITING' AND NOT r.manager_ok AND r.employee_id = ANY(?::uuid[])", team.toArray(UUID[]::new));
        return new Team(rows, waiting);
    }

    /** What this person has now or gets later. */
    List<MyBenefit> benefits(UUID employee) {
        return db.fetch("""
                SELECT h.id, b.name, b.provider, h.member_no, h.starts_on, h.ends_on, b.about, ARRAY(SELECT f.person FROM hr.benefit_family f WHERE f.parent_id = h.id ORDER BY f.position)
                  FROM hr.benefit_holder h JOIN hr.benefit b ON b.id = h.benefit_id WHERE h.employee_id = ?::uuid AND h.archived_at IS NULL AND (h.ends_on IS NULL OR h.ends_on >= current_date) ORDER BY b.name, h.id""", employee)
                .map(r -> new MyBenefit(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, LocalDate.class), r.get(6, String.class), List.of(r.get(7, String[].class))));
    }
}
