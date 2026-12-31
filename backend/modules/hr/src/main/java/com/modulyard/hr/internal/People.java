package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Employees, who manages whom, and the history of their jobs. */
@Component
class People {

    /** What everybody with a login needs to use their own part of HR. */
    static final String SELF = "hr.self.create";
    private static final List<String> PLACE = List.of("positionId", "departmentId", "branchId", "managerId");

    record Person(UUID id, String name, String code, UUID userId, UUID contactId, UUID managerId, UUID departmentId, UUID branchId, LocalDate joinedOn, LocalDate leftOn, String state) {
        boolean employedOn(LocalDate day) { return !day.isBefore(joinedOn) && (leftOn == null || !day.isAfter(leftOn)); }
    }

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Notifications notifications;
    private final ObjectProvider<com.modulyard.platform.Guests> guests;

    People(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Notifications notifications, ObjectProvider<com.modulyard.platform.Guests> guests) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.notifications = notifications;
        this.guests = guests;
    }

    // ---- finding people

    private static final String PERSON = "SELECT e.id, e.name, e.code, e.user_id, e.contact_id, e.manager_id, e.department_id, e.branch_id, e.joined_on, e.left_on, e.state FROM hr.employee e ";

    List<Person> find(String where, Object... values) {
        return db.resultQuery(PERSON + where, values).fetch(r -> new Person(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, UUID.class),
                r.get(6, UUID.class), r.get(7, UUID.class), r.get(8, LocalDate.class), r.get(9, LocalDate.class), r.get(10, String.class)));
    }

    Person get(UUID id) {
        return find("WHERE e.id = ?::uuid", id).stream().findFirst().orElseThrow(Problem::notFound);
    }

    /** Everything about one person's time and leave is changed one at a time, so two people at once cannot both use the last day. */
    Person lock(UUID id) {
        if (id == null) throw Problem.invalidField("employeeId", "Choose an employee.");
        return find("WHERE e.id = ?::uuid FOR UPDATE", id).stream().findFirst().orElseThrow(Problem::notFound);
    }

    Optional<Person> findMe() {
        return find("WHERE e.user_id = ?::uuid AND e.archived_at IS NULL", Actor.current().userId()).stream().findFirst();
    }

    /** The employee who is signed in. */
    Person me() {
        Actor.current().require(SELF);
        return findMe().orElseThrow(() -> Problem.invalid("Your login is not linked to an employee yet. Ask HR to choose it under \"Signs in as\"."));
    }

    /** Everybody below this person, at any level. */
    Set<UUID> team(UUID manager) {
        return Set.copyOf(db.fetch("""
                WITH RECURSIVE below AS (SELECT id FROM hr.employee WHERE manager_id = ?::uuid AND archived_at IS NULL
                      UNION SELECT e.id FROM hr.employee e JOIN below b ON e.manager_id = b.id WHERE e.archived_at IS NULL)
                SELECT id FROM below WHERE id <> ?::uuid""", manager, manager).getValues(0, UUID.class));
    }

    Set<UUID> myTeam() {
        return Actor.current().can(SELF) ? findMe().map(me -> team(me.id())).orElse(Set.of()) : Set.of();
    }

    /** Whether this permission covers everybody, and not only a part of the company. */
    static boolean all(String permission) { return Actor.current().scopeOf(permission).filter(s -> s == Scope.ALL).isPresent(); }

    /** The same limits as in lists: own, own team or own branch. */
    boolean reaches(String permission, Person person) {
        var scope = Actor.current().scopeOf(permission).orElse(null);
        if (scope == null || scope == Scope.ALL) return scope != null;
        if (person.userId() == null) return false;
        if (person.userId().equals(Actor.current().userId())) return true;
        if (scope == Scope.OWN) return false;
        var place = scope == Scope.TEAM ? "department_id" : "branch_id";
        return db.fetchOne("SELECT 1 FROM platform.membership o JOIN platform.membership me ON me.company_id = o.company_id AND me." + place + " = o." + place + " WHERE o.company_id = platform.current_company() AND me.user_id = ?::uuid AND o.user_id = ?::uuid LIMIT 1", Actor.current().userId(), person.userId()) != null;
    }

    /** The logins of the managers above somebody, nearest first. The person's own login is never one of them. */
    List<UUID> managersOf(Person person) {
        return db.fetch("""
                WITH RECURSIVE above AS (SELECT id, manager_id, user_id, 0 AS step FROM hr.employee WHERE id = ?::uuid
                      UNION ALL SELECT e.id, e.manager_id, e.user_id, a.step + 1 FROM hr.employee e JOIN above a ON e.id = a.manager_id WHERE a.step < 50)
                SELECT a.user_id FROM above a JOIN platform.membership m ON m.user_id = a.user_id AND m.company_id = platform.current_company() AND m.active
                 WHERE a.step > 0 AND a.user_id IS DISTINCT FROM ?::uuid ORDER BY a.step""", person.id(), person.userId()).getValues(0, UUID.class).stream().distinct().toList();
    }

    /** People whose role lets them do this, for messages when nobody in particular is responsible. */
    List<UUID> holders(String permission) {
        return db.fetch("""
                SELECT DISTINCT m.user_id FROM platform.membership m JOIN platform.membership_role x ON x.membership_id = m.id JOIN platform.role r ON r.id = x.role_id
                 WHERE m.company_id = platform.current_company() AND m.active AND (r.owner OR EXISTS (SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = ?))""", permission)
                .getValues(0, UUID.class);
    }

    void tell(Collection<UUID> people, String text, String type, UUID id) {
        notifications.send(Notifications.Kind.ALERT, people.stream().filter(Objects::nonNull).toList(), text, type, id);
    }

    // ---- the employee record

    void check(Draft draft) {
        draft.setIfEmpty("joinedOn", companies.get().today());
        if (draft.isNew()) draft.setIfEmpty("code", numbers.next("EMP", companies.get().today()));
        if (db.fetchOne("SELECT 1 FROM hr.employee WHERE lower(code) = lower(?) AND id IS DISTINCT FROM ?::uuid LIMIT 1", draft.text("code"), id(draft)) != null) draft.problem("code", "Somebody else has this staff number.");
        if (draft.get("userId") != null && db.fetchOne("SELECT 1 FROM hr.employee WHERE user_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", draft.get("userId"), id(draft)) != null) draft.problem("userId", "This login belongs to another employee.");
        if (draft.get("leftOn") != null && draft.date("leftOn").isBefore(draft.date("joinedOn"))) draft.problem("joinedOn", "This is after the last day.");
        checkManager(id(draft), draft);
        // Own, team and branch limits in roles look at the owner, so that is always the person this is about.
        draft.set("ownerId", draft.get("userId"));
        draft.set("state", state(draft.date("joinedOn"), draft.date("leftOn")));
    }

    /** Where somebody works on a day. Confirming and leaving do not move anybody. */
    private static final String LAST = "SELECT position_id, department_id, branch_id, manager_id, starts_on FROM hr.job WHERE employee_id = ?::uuid AND archived_at IS NULL AND kind NOT IN ('CONFIRMED', 'LEFT') AND starts_on <= ?::date ORDER BY starts_on DESC, id DESC LIMIT 1";

    private static UUID id(Draft draft) { return draft.isNew() ? null : draft.before().id(); }

    private String state(LocalDate joined, LocalDate left) {
        var today = companies.get().today();
        return left != null && left.isBefore(today) ? "LEFT" : joined.isAfter(today) ? "JOINING" : "ACTIVE";
    }

    private void checkManager(UUID employee, Draft draft) {
        var manager = draft.link("managerId");
        if (employee == null || manager == null) return;
        if (manager.equals(employee) || team(employee).contains(manager)) draft.problem("managerId", "This person works under them, so they cannot be the manager.");
    }

    /** Keeps the job history complete, whichever way a job was changed. */
    void saved(Rec employee) {
        var today = companies.get().today();
        var from = employee.date("joinedOn").isAfter(today) ? employee.date("joinedOn") : today;
        var joined = db.fetchOne("SELECT id FROM hr.job WHERE employee_id = ?::uuid AND kind = 'JOINED' AND starts_on <> ?::date LIMIT 1", employee.id(), employee.date("joinedOn"));
        if (joined != null) Actor.withModuleRights(() -> {
            records.getObject().set(JOB, joined.get(0, UUID.class), Map.of("startsOn", employee.date("joinedOn"), "name", employee.text("name") + ", " + companies.get().date(employee.date("joinedOn"))), "first day changed");
            return null;
        });
        var last = db.fetchOne(LAST, employee.id(), from);
        if (last == null) {
            job(employee, "JOINED", employee.date("joinedOn"), null);
            return;
        }
        boolean same = true;
        for (int i = 0; i < PLACE.size(); i++) same &= Objects.equals(last.get(i, UUID.class), employee.link(PLACE.get(i)));
        if (!same) job(employee, "CHANGE", from, "Changed on the employee's page");
    }

    private void job(Rec employee, String kind, LocalDate on, String note) {
        var values = new HashMap<String, Object>();
        values.put("employeeId", employee.id());
        values.put("kind", kind);
        values.put("startsOn", on);
        values.put("note", note);
        for (var field : PLACE) values.put(field, employee.get(field));
        Actor.withModuleRights(() -> records.getObject().make(JOB, values));
    }

    // ---- job changes

    void checkJob(Draft draft) {
        var person = lock(draft.link("employeeId"));
        draft.setIfEmpty("startsOn", companies.get().today());
        draft.setIfEmpty("kind", "CHANGE");
        if (!draft.isNew() && !draft.before().get("employeeId").equals(draft.get("employeeId"))) draft.problem("employeeId", "A line of history stays with its person.");
        if (draft.date("startsOn").isBefore(person.joinedOn())) draft.problem("startsOn", person.name() + " joined on " + companies.get().date(person.joinedOn()) + ".");
        checkManager(person.id(), draft);
        if (draft.isNew() && !draft.text("kind").equals("JOINED")) {
            // What is left empty stays as it was: as on the employee's own page, unless another change comes in between.
            var before = db.fetchOne(LAST, person.id(), draft.date("startsOn"));
            if (before != null && !draft.date("startsOn").isBefore(companies.get().today()) && !before.get(4, LocalDate.class).isAfter(companies.get().today()))
                before = db.fetchSingle("SELECT position_id, department_id, branch_id, manager_id FROM hr.employee WHERE id = ?::uuid", person.id());
            if (before != null) for (int i = 0; i < PLACE.size(); i++) draft.setIfEmpty(PLACE.get(i), before.get(i, UUID.class));
            var later = db.fetchOne("SELECT min(starts_on) FROM hr.job WHERE employee_id = ?::uuid AND archived_at IS NULL AND kind NOT IN ('CONFIRMED', 'LEFT') AND starts_on > ?::date", person.id(), draft.date("startsOn")).get(0, LocalDate.class);
            if (later != null && List.of("TRANSFER", "PROMOTION", "CHANGE").contains(draft.text("kind"))) draft.problem("startsOn", "There is already a change on " + companies.get().date(later) + ". Archive it first, or choose a later day.");
        }
        if (draft.isNew()) switch (draft.text("kind")) {
            case "JOINED" -> { if (db.fetchOne("SELECT 1 FROM hr.job WHERE employee_id = ?::uuid AND kind = 'JOINED' LIMIT 1", person.id()) != null) draft.problem("kind", "The first day is already in the history."); }
            case "LEFT" -> { if (!draft.date("startsOn").equals(person.leftOn())) draft.problem("kind", "Use \"Leaves the company\" on the employee's page."); }
            case "CAME_BACK" -> { if (person.leftOn() != null) draft.problem("kind", "Use \"Comes back\" on the employee's page."); }
            default -> {}
        }
        draft.set("name", person.name() + ", " + companies.get().date(draft.date("startsOn")));
        draft.set("ownerId", person.userId());
    }

    Optional<String> jobLocked(Rec job) {
        return job.date("startsOn").isAfter(companies.get().today()) ? Optional.empty() : Optional.of("This is history now. Add a new job change to correct it.");
    }

    void jobSaved(Rec job) { refresh(job.link("employeeId")); }

    /** Writes the job that holds today on the employee's own record, where lists and the chart look. */
    void refresh(UUID employee) {
        Actor.withModuleRights(() -> {
            var record = records.getObject().lock(EMPLOYEE, employee);
            var values = new HashMap<String, Object>();
            var state = state(record.date("joinedOn"), record.date("leftOn"));
            if (!state.equals(record.text("state"))) values.put("state", state);
            var last = db.fetchOne(LAST, employee, companies.get().today().isBefore(record.date("joinedOn")) ? record.date("joinedOn") : companies.get().today());
            if (last != null) for (int i = 0; i < PLACE.size(); i++) if (!Objects.equals(last.get(i, UUID.class), record.link(PLACE.get(i)))) values.put(PLACE.get(i), last.get(i, UUID.class));
            if (!values.isEmpty()) records.getObject().set(EMPLOYEE, employee, values, "job changed");
            return null;
        });
    }

    /** Each morning: changes that were planned for today begin. */
    void refreshAll(LocalDate today) {
        db.fetch("""
                SELECT e.id FROM hr.employee e LEFT JOIN LATERAL (SELECT * FROM hr.job j WHERE j.employee_id = e.id AND j.archived_at IS NULL AND j.kind NOT IN ('CONFIRMED', 'LEFT') AND j.starts_on <= greatest(?::date, e.joined_on) ORDER BY j.starts_on DESC, j.id DESC LIMIT 1) j ON true
                 WHERE e.archived_at IS NULL AND (e.state <> CASE WHEN e.left_on < ?::date THEN 'LEFT' WHEN e.joined_on > ?::date THEN 'JOINING' ELSE 'ACTIVE' END
                       OR (j.position_id, j.department_id, j.branch_id, j.manager_id) IS DISTINCT FROM (e.position_id, e.department_id, e.branch_id, e.manager_id)) ORDER BY e.id""", today, today, today)
                .getValues(0, UUID.class).forEach(this::refresh);
    }

    // ---- leaving and coming back

    void leaves(Person person, LocalDate on, String reason) {
        if (on == null) throw Problem.invalidField("on", "Choose the last day.");
        if (on.isBefore(person.joinedOn())) throw Problem.invalidField("on", "This is before the first day.");
        if (reason != null && reason.length() > 2000) throw Problem.invalidField("reason", "Use at most 2000 characters.");
        var values = new HashMap<String, Object>(Map.of("leftOn", on));
        values.put("leftNote", reason);
        values.put("state", state(person.joinedOn(), on));
        records.getObject().set(EMPLOYEE, person.id(), values, "last day set");
        for (var id : db.fetch("SELECT id FROM hr.contract WHERE employee_id = ?::uuid AND archived_at IS NULL AND starts_on <= ?::date AND (ends_on IS NULL OR ends_on > ?::date) ORDER BY id", person.id(), on, on).getValues(0, UUID.class))
            records.getObject().set(CONTRACT, id, Map.of("endsOn", on), "ended");
        if (person.leftOn() != null) db.execute("UPDATE hr.job SET archived_at = now() WHERE employee_id = ?::uuid AND kind = 'LEFT' AND starts_on = ?::date", person.id(), person.leftOn());
        job(records.getObject().get(EMPLOYEE, person.id()), "LEFT", on, reason);
    }

    void signInEnds(UUID person, boolean ends) {
        db.execute("UPDATE hr.employee SET sign_in_ends = ? WHERE id = ?::uuid", ends, person);
        if (ends) endSignIns();
    }

    /** Whoever left before today and still has an open sign-in. An owner of the company is never shut out by HR. The people who manage members decide that. */
    void endSignIns() {
        for (var r : db.fetch("""
                SELECT e.id, e.name, e.user_id, EXISTS (SELECT 1 FROM platform.membership_role x JOIN platform.role r ON r.id = x.role_id WHERE x.membership_id = m.id AND r.owner) FROM hr.employee e
                  JOIN platform.membership m ON m.user_id = e.user_id AND m.company_id = e.company_id AND m.active WHERE e.sign_in_ends AND e.archived_at IS NULL AND e.left_on < ?::date ORDER BY e.id""", companies.get().today())) {
            db.execute("UPDATE hr.employee SET sign_in_ends = false WHERE id = ?::uuid", r.get(0));
            if (r.get(3, Boolean.class)) notifications.remind(Notifications.Kind.ALERT, List.of(r.get(2, UUID.class)), r.get(1) + " left but is an owner of this company, so the sign-in still works. Change it under Settings, People.", EMPLOYEE, r.get(0, UUID.class));
            else guests.getObject().end(r.get(2, UUID.class));
        }
    }

    void comesBack(Person person, LocalDate on) {
        if (person.leftOn() == null) throw Problem.conflict("This person has not left.");
        if (on == null || !on.isAfter(person.leftOn())) throw Problem.invalidField("on", "Choose a day after the last one, " + companies.get().date(person.leftOn()) + ".");
        var values = new HashMap<String, Object>();
        values.put("leftOn", null);
        values.put("leftNote", null);
        values.put("state", state(on, null));
        db.execute("UPDATE hr.employee SET sign_in_ends = false WHERE id = ?::uuid", person.id());
        records.getObject().set(EMPLOYEE, person.id(), values, "came back");
        job(records.getObject().get(EMPLOYEE, person.id()), "CAME_BACK", on, null);
    }
}
