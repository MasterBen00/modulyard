package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The rules of time entries and rates: who may enter time, approval, corrections, and which rate counts. */
@Component
class ProjectTime {

    static final BigDecimal DAY = BigDecimal.valueOf(24);

    /** @param rate for one hour when nothing more exact fits; @param costRate the same for what an hour costs us */
    record Settings(BigDecimal rate, BigDecimal costRate, BigDecimal weekHours, boolean approveOwn) {}
    /** @param from in words, such as "Priya, Website" */
    record Found(BigDecimal amount, String from) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Notifications notifications;
    private final ProjectPlans plans;

    ProjectTime(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Notifications notifications, ProjectPlans plans) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.notifications = notifications;
        this.plans = plans;
    }

    Settings settings() {
        var row = db.fetchOne("SELECT rate, cost_rate, week_hours, approve_own FROM projects.settings");
        return row == null ? new Settings(null, null, BigDecimal.valueOf(40), false) : new Settings(row.get(0, BigDecimal.class), row.get(1, BigDecimal.class), row.get(2, BigDecimal.class), row.get(3, Boolean.class));
    }

    // ---- entering time

    void checkTime(Draft draft) {
        var actor = Actor.current();
        var company = companies.get();
        var before = draft.before();
        draft.setIfEmpty("state", "DRAFT");
        draft.setIfEmpty("date", company.today());
        draft.setIfEmpty("userId", actor.userId());
        var person = draft.link("userId");
        if (person == null || draft.get("projectId") == null) return;
        boolean samePerson = before != null && person.equals(before.get("userId"));
        if (!samePerson && !person.equals(actor.userId()) && !actor.can(ProjectsTypes.APPROVE)) draft.problem("userId", "You can only enter your own time.");
        // Who may see and change this follows the person who worked.
        draft.set("ownerId", person);
        if (draft.date("date").isAfter(company.today())) draft.problem("date", "Enter time after it was worked.");
        var project = plans.project(draft.link("projectId"));
        if (draft.get("correctsId") != null) {
            // A mistake can still be corrected after the project closed, so that is not checked here.
            var original = plans.recordOf(TIME, draft.link("correctsId"));
            for (var name : List.of("userId", "projectId")) if (!original.get(name).equals(draft.get(name))) draft.problem(name, "A correction stays with the same person and project. Set the hours to 0 here and enter them there.");
        } else if (before == null || !project.id().equals(before.get("projectId")) || !samePerson) checkProject(draft, project, person);
        if (draft.get("taskId") != null) {
            var task = plans.task(draft.link("taskId"));
            if (!project.id().equals(task.get("projectId"))) draft.problem("taskId", "Choose a task of this project.");
            if (task.yes("notBillable")) draft.set("notBillable", true);
        }
        var hours = draft.number("hours");
        if (hours != null) {
            if (hours.signum() < 0) draft.problem("hours", "This cannot be below zero.");
            else if (hours.signum() == 0 && draft.get("correctsId") == null) draft.problem("hours", "This must be more than zero.");
            else if (hours.stripTrailingZeros().scale() > 2) draft.problem("hours", "Use at most two decimals. A quarter of an hour is 0.25.");
            else checkDay(draft, person, hours);
        }
        draft.set("name", db.fetchOptional("SELECT name FROM platform.app_user WHERE id = ?::uuid", person).map(r -> r.get(0, String.class)).orElse("Someone") + ", " + company.date(draft.date("date")));
    }

    private void checkProject(Draft draft, Rec project, UUID person) {
        if (project.archived() || List.of("DONE", "CANCELLED").contains(project.text("state"))) draft.problem("projectId", "This project is closed.");
        var members = project.lines("members");
        if (!members.isEmpty() && !person.equals(project.get("managerId")) && members.stream().noneMatch(m -> person.equals(m.get("userId")))) {
            draft.problem("projectId", person.equals(Actor.current().userId()) ? "You are not a member of this project. Ask its manager to add you." : "This person is not a member of the project.");
        }
    }

    /** Nobody works more than 24 hours a day, also not in two windows at once. */
    private void checkDay(Draft draft, UUID person, BigDecimal hours) {
        oneAtATime(person);
        var other = db.fetchSingle("SELECT coalesce(sum(hours), 0) FROM projects.time_entry WHERE user_id = ?::uuid AND date = ?::date AND archived_at IS NULL AND state <> 'CORRECTED' AND id IS DISTINCT FROM ?::uuid AND id IS DISTINCT FROM ?::uuid",
                person, draft.get("date"), draft.isNew() ? null : draft.before().id(), draft.get("correctsId")).get(0, BigDecimal.class);
        if (other.add(hours).compareTo(DAY) > 0) draft.problem("hours", "That makes more than 24 hours on " + companies.get().date(draft.date("date")) + ".");
    }

    void oneAtATime(UUID person) {
        db.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "projects.time " + Actor.current().requireCompany() + person);
    }

    // ---- approval

    void send(Rec time) {
        if (time.get("correctsId") != null) checkStillOpen(time);
        records.getObject().set(TIME, time.id(), Map.of("state", "SENT"), "sent for approval");
        tellManager(time);
    }

    private void tellManager(Rec time) {
        notifications.send(Notifications.Kind.TASK, List.of(plans.project(time.link("projectId")).link("managerId")), "Time waits for approval: " + time.text("name"), TIME, time.id());
    }

    void approve(Rec time) {
        var me = Actor.current();
        if (!me.everything() && time.get("userId").equals(me.userId()) && !settings().approveOwn()) throw Problem.notAllowed("Someone else has to approve your time.");
        var store = records.getObject();
        // Billing locks the project too, so an hour cannot be billed while it is being replaced.
        var project = Actor.withModuleRights(() -> store.lock(PROJECT, time.link("projectId")));
        var original = time.get("correctsId") == null ? null : checkStillOpen(time);
        var rate = keep(original, time, "rate", "rateFrom");
        var cost = keep(original, time, "costRate", "costFrom");
        if (rate == null) rate = find(time, project, "rate");
        if (cost == null) cost = find(time, project, "cost_rate");
        if (rate == null && project.get("billing").equals("TIME") && !time.yes("notBillable") && time.number("hours").signum() > 0) {
            throw Problem.invalid("There is no price per hour for " + time.labels().get("userId") + " on " + project.get("name") + ". Add one under Rates, or in the project settings.");
        }
        if (original != null) {
            // An archived draft may still hold the old hours. It must not be posted with them any more.
            ProjectBilling.release(db, original.link("projectId"));
            store.set(TIME, original.id(), Map.of("state", "CORRECTED"), "replaced by a correction");
        }
        var values = new HashMap<String, Object>(Map.of("state", "APPROVED", "approvedOn", companies.get().today()));
        values.put("approverId", me.userId());
        if (rate != null) { values.put("rate", rate.amount()); values.put("rateFrom", rate.from()); }
        if (cost != null) { values.put("costRate", cost.amount()); values.put("costFrom", cost.from()); }
        store.set(TIME, time.id(), values, "approved");
        notifications.send(Notifications.Kind.ALERT, List.of(time.link("userId")), "Your time was approved: " + time.text("name"), TIME, time.id());
    }

    /** A correction of the hours alone keeps the rate that was agreed. Other work gets the rate of its own day. */
    private static Found keep(Rec original, Rec time, String rate, String from) {
        if (original == null || original.get(rate) == null || !Stream.of("userId", "projectId", "taskId", "date").allMatch(f -> Objects.equals(original.get(f), time.get(f)))) return null;
        return new Found(original.number(rate), original.text(from));
    }

    void sendBack(Rec time, String reason) {
        records.getObject().set(TIME, time.id(), Map.of("state", "DRAFT"), "sent back" + (reason == null || reason.isBlank() ? "" : ": " + reason.strip()));
        notifications.send(Notifications.Kind.TASK, List.of(time.link("userId")), "Your time was sent back: " + time.text("name") + (reason == null || reason.isBlank() ? "" : ". " + reason.strip()), TIME, time.id());
    }

    void takeBack(Rec time) {
        records.getObject().set(TIME, time.id(), Map.of("state", "DRAFT"), "taken back");
    }

    // ---- corrections

    /** The approved entry stays as it is until the correction is approved, and then steps aside. */
    UUID correct(UUID id, Map<String, Object> changes) {
        var store = records.getObject();
        var original = store.lock(TIME, id);
        var me = Actor.current();
        if (!original.get("userId").equals(me.userId()) && !me.can(ProjectsTypes.APPROVE)) throw Problem.notAllowed("You can only correct your own time.");
        if (!original.text("state").equals("APPROVED")) throw Problem.conflict("Only approved time needs a correction.");
        checkNotBilled(id);
        if (db.fetchOne("SELECT 1 FROM projects.time_entry WHERE corrects_id = ?::uuid AND archived_at IS NULL LIMIT 1", id) != null) throw Problem.conflict("A correction of this is already being made.");
        var values = new HashMap<String, Object>();
        for (var name : List.of("userId", "date", "projectId", "taskId", "hours", "notBillable", "note")) values.put(name, changes.containsKey(name) ? changes.get(name) : original.get(name));
        values.put("correctsId", id);
        values.put("state", "SENT");
        // Through the usual rules, but as the module: the link to the original is not a field people can type into.
        me.require(TIME + ".create");
        var made = Actor.withModuleRights(() -> store.make(TIME, values));
        tellManager(plans.recordOf(TIME, made));
        return made;
    }

    private Rec checkStillOpen(Rec correction) {
        var original = Actor.withModuleRights(() -> records.getObject().lock(TIME, correction.link("correctsId")));
        if (!original.text("state").equals("APPROVED")) throw Problem.conflict("Another correction was made since. Archive this one.");
        checkNotBilled(original.id());
        return original;
    }

    private void checkNotBilled(UUID time) {
        ProjectBilling.invoiceOfHour(db, time).ifPresent(invoice -> { throw Problem.conflict("This time is on " + invoice + ". Credit that invoice first, or archive it while it is a draft."); });
    }

    // ---- rates

    void checkRate(Draft draft) {
        var names = Stream.of("userId", "roleId", "projectId", "taskId").filter(f -> draft.get(f) != null).toList();
        if (names.isEmpty()) draft.problem("userId", "Choose a person, role, project or task. The rate for everything else is in the project settings.");
        if (draft.get("rate") == null && draft.get("costRate") == null) draft.problem("rate", "Enter a price, a cost, or both.");
        ProjectPlans.notBelowZero(draft, "rate");
        ProjectPlans.notBelowZero(draft, "costRate");
        if (draft.get("startsOn") != null && draft.get("endsOn") != null && draft.date("endsOn").isBefore(draft.date("startsOn"))) draft.problem("endsOn", "This is before the start.");
        if (draft.get("taskId") != null) {
            var project = plans.task(draft.link("taskId")).get("projectId");
            draft.setIfEmpty("projectId", project);
            if (!project.equals(draft.get("projectId"))) draft.problem("taskId", "Choose a task of this project.");
        }
        var parts = new LinkedHashSet<String>();
        name(parts, "platform.app_user", draft.get("userId"));
        name(parts, "projects.project_role", draft.get("roleId"));
        name(parts, "projects.task", draft.get("taskId"));
        name(parts, "projects.project", draft.get("projectId"));
        draft.set("name", parts.isEmpty() ? "Rate" : String.join(", ", parts));
    }

    private void name(LinkedHashSet<String> parts, String table, Object id) {
        if (id != null) db.fetchOptional("SELECT name FROM " + table + " WHERE id = ?::uuid", id).ifPresent(r -> parts.add(r.get(0, String.class)));
    }

    /** The most exact rate wins: task, then project, then person, then role, then the company's own. */
    private Found find(Rec time, Rec project, String column) {
        var role = project.lines("members").stream().filter(m -> time.get("userId").equals(m.get("userId"))).map(m -> m.get("roleId")).filter(Objects::nonNull).findFirst().orElse(null);
        var row = db.fetchOne("SELECT " + column + ", name FROM projects.rate WHERE archived_at IS NULL AND " + column + " " + """
                 IS NOT NULL AND (task_id IS NULL OR task_id = ?::uuid) AND (project_id IS NULL OR project_id = ?::uuid) AND (user_id IS NULL OR user_id = ?::uuid) AND (role_id IS NULL OR role_id = ?::uuid)
                   AND coalesce(starts_on, '-infinity') <= ?::date AND coalesce(ends_on, 'infinity') >= ?::date
                 ORDER BY (task_id IS NOT NULL) DESC, (project_id IS NOT NULL) DESC, (user_id IS NOT NULL) DESC, (role_id IS NOT NULL) DESC, starts_on DESC NULLS LAST, id DESC LIMIT 1""",
                time.get("taskId"), project.id(), time.get("userId"), role, time.get("date"), time.get("date"));
        if (row != null) return new Found(row.get(0, BigDecimal.class), row.get(1, String.class));
        var usual = column.equals("rate") ? settings().rate() : settings().costRate();
        return usual == null ? null : new Found(usual, "Company rate");
    }

    // ---- the week of one person

    /** @param id the entry, when it is the only one of that day; @param open true when it can be changed in the sheet */
    record Cell(LocalDate date, BigDecimal hours, UUID id, String state, boolean open) {}
    record Line(UUID project, String projectName, UUID task, String taskName, boolean notBillable, List<Cell> days) {}
    /** @param before what was worked on the week before, to start with the same lines */
    record Week(LocalDate from, LocalDate today, List<Line> lines, List<Line> before) {}

    Week week(LocalDate from) { return new Week(from, companies.get().today(), lines(from), lines(from.minusWeeks(1))); }

    private record Key(UUID project, String projectName, UUID task, String taskName, boolean notBillable) {}
    private record One(LocalDate date, UUID id, BigDecimal hours, String state) {}

    private List<Line> lines(LocalDate from) {
        var found = db.resultQuery("""
                SELECT p.id, p.name, k.id, k.name, t.not_billable, t.date, t.id, t.hours, t.state FROM projects.time_entry t JOIN projects.project p ON p.id = t.project_id LEFT JOIN projects.task k ON k.id = t.task_id
                 WHERE t.owner_id = ?::uuid AND t.date BETWEEN ?::date AND ?::date AND t.archived_at IS NULL AND t.state <> 'CORRECTED'
                   AND NOT (t.corrects_id IS NOT NULL AND t.state <> 'APPROVED') ORDER BY p.name, p.id, k.name NULLS FIRST, k.id, t.not_billable, t.id""", Actor.current().userId(), from, from.plusDays(6))
                .stream().collect(Collectors.groupingBy(r -> new Key(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, Boolean.class)), java.util.LinkedHashMap::new,
                        Collectors.mapping(r -> new One(r.get(5, LocalDate.class), r.get(6, UUID.class), r.get(7, BigDecimal.class), r.get(8, String.class)), Collectors.toList())));
        return found.entrySet().stream().map(e -> new Line(e.getKey().project(), e.getKey().projectName(), e.getKey().task(), e.getKey().taskName(), e.getKey().notBillable(),
                from.datesUntil(from.plusDays(7)).map(day -> cell(day, e.getValue().stream().filter(o -> o.date().equals(day)).toList())).toList())).toList();
    }

    private static Cell cell(LocalDate day, List<One> entries) {
        if (entries.isEmpty()) return new Cell(day, null, null, null, true);
        var states = entries.stream().map(One::state).distinct().toList();
        return new Cell(day, entries.stream().map(One::hours).reduce(BigDecimal.ZERO, BigDecimal::add), entries.size() == 1 ? entries.getFirst().id() : null, states.contains("DRAFT") ? "DRAFT" : states.contains("SENT") ? "SENT" : "APPROVED",
                entries.size() == 1 && states.equals(List.of("DRAFT")));
    }

    /** @param hours empty or 0 to clear the day */
    record Change(LocalDate date, UUID project, UUID task, boolean notBillable, BigDecimal hours) {}

    void change(Change change) {
        var me = Actor.current();
        me.require(TIME + ".create");
        if (change.date() == null || change.project() == null) throw Problem.invalid("Choose a project and a day.");
        oneAtATime(me.userId());
        var cell = lines(change.date()).stream().filter(l -> l.project().equals(change.project()) && Objects.equals(l.task(), change.task()) && l.notBillable() == change.notBillable()).findFirst().map(l -> l.days().getFirst()).orElse(cell(change.date(), List.of()));
        var hours = change.hours() == null ? BigDecimal.ZERO : change.hours();
        if (hours.compareTo(cell.hours() == null ? BigDecimal.ZERO : cell.hours()) == 0) return;
        if (!cell.open()) throw Problem.conflict(cell.id() == null ? "This day has more than one entry. Open them to change them." : "This was sent already. Take it back or correct it.");
        var store = records.getObject();
        var values = new HashMap<String, Object>(Map.of("date", change.date(), "projectId", change.project(), "hours", hours, "notBillable", change.notBillable()));
        values.put("taskId", change.task());
        if (cell.id() == null) store.create(TIME, values);
        else Actor.withModuleRights(() -> {
            if (hours.signum() == 0) store.archive(TIME, cell.id(), true);
            else store.change(TIME, cell.id(), store.get(TIME, cell.id()).version(), Map.of("hours", hours));
            return null;
        });
    }

    int sendWeek(LocalDate from) {
        Actor.current().require(TIME + ".create");
        var ids = db.fetch("SELECT id FROM projects.time_entry WHERE owner_id = ?::uuid AND date BETWEEN ?::date AND ?::date AND archived_at IS NULL AND state = 'DRAFT' ORDER BY id FOR UPDATE", Actor.current().userId(), from, from.plusDays(6)).getValues(0, UUID.class);
        if (ids.isEmpty()) throw Problem.invalid("There is nothing to send in this week.");
        var managers = new HashMap<UUID, UUID>();
        for (var id : ids) {
            var time = plans.recordOf(TIME, id);
            if (time.get("correctsId") != null) checkStillOpen(time);
            records.getObject().set(TIME, id, Map.of("state", "SENT"), "sent for approval");
            managers.putIfAbsent(plans.project(time.link("projectId")).link("managerId"), id);
        }
        // One message for the whole week, not one for each entry.
        var who = db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", Actor.current().userId()).get(0, String.class);
        managers.forEach((manager, first) -> notifications.send(Notifications.Kind.TASK, List.of(manager), who + " sent the week of " + companies.get().date(from) + " for approval", TIME, first));
        return ids.size();
    }

    // ---- the timer

    record Timer(UUID project, String projectName, UUID task, String taskName, String note, java.time.OffsetDateTime startedAt) {}

    Timer timer() {
        return db.fetchOptional("SELECT p.id, p.name, k.id, k.name, t.note, t.started_at FROM projects.timer t JOIN projects.project p ON p.id = t.project_id LEFT JOIN projects.task k ON k.id = t.task_id WHERE t.user_id = ?::uuid", Actor.current().userId())
                .map(r -> new Timer(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, java.time.OffsetDateTime.class))).orElse(null);
    }

    void start(UUID project, UUID task, String note) {
        var me = Actor.current();
        me.require(TIME + ".create");
        if (project == null) throw Problem.invalidField("projectId", "Choose a project first.");
        var draft = new Draft(null, new HashMap<>(Map.of("projectId", project)));
        checkProject(draft, plans.project(project), me.userId());
        if (task != null && !project.equals(plans.task(task).get("projectId"))) draft.problem("taskId", "Choose a task of this project.");
        if (!draft.problems().isEmpty()) throw Problem.invalidFields(draft.problems());
        if (db.execute("INSERT INTO projects.timer (company_id, user_id, project_id, task_id, note) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT DO NOTHING", me.requireCompany(), me.userId(), project, task, note == null || note.isBlank() ? null : note.strip()) == 0) {
            throw Problem.conflict("Your timer is already running. Stop it first.");
        }
    }

    /** @param hours what was really worked, or null to use the time that passed */
    UUID stop(BigDecimal hours, String note) {
        var me = Actor.current();
        var row = db.fetchOne("DELETE FROM projects.timer WHERE user_id = ?::uuid RETURNING project_id, task_id, note, started_at, extract(epoch FROM now() - started_at)::numeric", me.userId());
        if (row == null) throw Problem.conflict("Your timer is not running.");
        var passed = row.get(4, BigDecimal.class).divide(BigDecimal.valueOf(3600), 2, java.math.RoundingMode.HALF_UP).max(new BigDecimal("0.01"));
        if (hours == null && passed.compareTo(DAY) > 0) throw Problem.invalidField("hours", "The timer ran for " + companies.get().number(passed) + " hours. Enter the hours you really worked.");
        var values = new HashMap<String, Object>(Map.of("projectId", row.get(0, UUID.class), "hours", hours == null ? passed : hours, "date", row.get(3, java.time.OffsetDateTime.class).atZoneSameInstant(companies.get().timeZone()).toLocalDate()));
        values.put("taskId", row.get(1, UUID.class));
        values.put("note", note == null || note.isBlank() ? row.get(2, String.class) : note);
        return records.getObject().create(TIME, values);
    }

    void discard() { db.execute("DELETE FROM projects.timer WHERE user_id = ?::uuid", Actor.current().userId()); }
}
