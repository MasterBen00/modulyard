package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

@RestController
@RequestMapping("/api/projects")
class ProjectsController {

    record Made(UUID id) {}
    record Many(int count) {}
    record Running(ProjectTime.Timer timer) {}
    record Start(UUID projectId, UUID taskId, String note) {}
    record Stop(BigDecimal hours, String note) {}
    record Chosen(List<UUID> ids, String reason) {}
    record Sent(LocalDate from) {}
    /** @param mine true when this person may say how far the task is */
    record Small(UUID id, String name, String state, LocalDate dueOn, boolean late) {}
    record Around(boolean mine, List<Small> parts, List<Small> waitsFor, List<Small> holdsUp, BigDecimal hours) {}
    /** @param done the ids of the ticked checklist lines, or null to leave them */
    record Progress(int version, String state, List<UUID> done) {}
    record Bar(UUID id, String name, UUID partOf, String state, LocalDate startsOn, LocalDate dueOn, boolean milestone, boolean late, List<String> people, List<UUID> waitsFor) {}
    record Timeline(String name, LocalDate today, LocalDate startsOn, LocalDate endsOn, List<Bar> tasks, long total) {}

    private final DSLContext db;
    private final Records records;
    private final ProjectTime time;
    private final ProjectBilling billing;
    private final ProjectMoney money;
    private final History history;
    private final com.modulyard.platform.Company.Current companies;

    private final PrepaidHours prepaid;
    private final Sprints sprints;
    private final TeamPlan team;

    ProjectsController(DSLContext db, Records records, ProjectTime time, ProjectBilling billing, ProjectMoney money, History history, com.modulyard.platform.Company.Current companies, PrepaidHours prepaid, Sprints sprints, TeamPlan team) {
        this.sprints = sprints;
        this.team = team;
        this.prepaid = prepaid;
        this.db = db;
        this.records = records;
        this.time = time;
        this.billing = billing;
        this.money = money;
        this.history = history;
        this.companies = companies;
    }

    // ---- settings

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public ProjectTime.Settings settings() {
        Actor.current().require(ProjectsTypes.SETTINGS);
        return time.settings();
    }

    @PutMapping("/settings")
    @Transactional
    public void change(@RequestBody ProjectTime.Settings next) {
        var actor = Actor.current();
        actor.require(ProjectsTypes.SETTINGS);
        if (next.rate() != null && next.rate().signum() < 0) throw Problem.invalidField("rate", "This cannot be below zero.");
        if (next.costRate() != null && next.costRate().signum() < 0) throw Problem.invalidField("costRate", "This cannot be below zero.");
        if (next.weekHours() == null || next.weekHours().signum() <= 0 || next.weekHours().compareTo(BigDecimal.valueOf(168)) > 0) throw Problem.invalidField("weekHours", "Use between 1 and 168.");
        db.execute("INSERT INTO projects.settings (company_id, rate, cost_rate, week_hours, approve_own) VALUES (?::uuid, ?, ?, ?, ?) ON CONFLICT (company_id) DO UPDATE SET rate = excluded.rate, cost_rate = excluded.cost_rate, week_hours = excluded.week_hours, approve_own = excluded.approve_own",
                actor.requireCompany(), next.rate(), next.costRate(), next.weekHours(), next.approveOwn());
        history.add("company", actor.companyId(), "changed project settings");
    }

    // ---- time

    @GetMapping("/week")
    @Transactional(readOnly = true)
    public ProjectTime.Week week(@RequestParam LocalDate from) {
        Actor.current().require(TIME + ".create");
        return time.week(from);
    }

    @PutMapping("/week")
    @Transactional
    public void change(@RequestBody ProjectTime.Change change) { time.change(change); }

    @PostMapping("/week/send")
    @Transactional
    public Many send(@RequestBody Sent week) {
        if (week.from() == null) throw Problem.invalid("Choose a week first.");
        return new Many(time.sendWeek(week.from()));
    }

    @GetMapping("/timer")
    @Transactional(readOnly = true)
    public Running timer() {
        Actor.current().require(TIME + ".create");
        return new Running(time.timer());
    }

    @PostMapping("/timer")
    @Transactional
    public void start(@RequestBody Start start) { time.start(start.projectId(), start.taskId(), start.note()); }

    @PostMapping("/timer/stop")
    @Transactional
    public Made stop(@RequestBody Stop stop) { return new Made(time.stop(stop.hours(), stop.note())); }

    @DeleteMapping("/timer")
    @Transactional
    public void discard() { time.discard(); }

    /** All or nothing. */
    @PostMapping("/time/approve")
    @Transactional
    public Many approve(@RequestBody Chosen chosen) {
        var ids = ids(chosen);
        ids.forEach(id -> records.act(TIME, id, "approve"));
        return new Many(ids.size());
    }

    @PostMapping("/time/return")
    @Transactional
    public Many sendBack(@RequestBody Chosen chosen) {
        Actor.current().require(ProjectsTypes.APPROVE);
        var ids = ids(chosen);
        for (var id : ids) {
            var entry = records.lock(TIME, id);
            if (entry.archived() || !entry.text("state").equals("SENT")) throw Problem.conflict("This is no longer possible. Reload to see what changed.");
            time.sendBack(entry, chosen.reason());
        }
        return new Many(ids.size());
    }

    private static List<UUID> ids(Chosen chosen) {
        if (chosen.ids() == null || chosen.ids().isEmpty() || chosen.ids().size() > 500) throw Problem.invalid("Choose between 1 and 500 entries.");
        return chosen.ids().stream().distinct().sorted().toList();
    }

    @PostMapping("/time/{id}/correct")
    @Transactional
    public Made correct(@PathVariable UUID id, @RequestBody Map<String, Object> changes) { return new Made(time.correct(id, changes)); }

    // ---- tasks

    @GetMapping("/tasks/{id}")
    @Transactional(readOnly = true)
    public Around around(@PathVariable UUID id) {
        var task = records.get(TASK, id);
        return new Around(mine(task), small("part_of_id = ?::uuid", id), small("id IN (SELECT task_id FROM projects.task_wait WHERE parent_id = ?::uuid)", id), small("id IN (SELECT parent_id FROM projects.task_wait WHERE task_id = ?::uuid)", id),
                db.fetchSingle("SELECT coalesce(sum(hours), 0) FROM projects.time_entry WHERE task_id = ?::uuid AND archived_at IS NULL AND state <> 'CORRECTED' AND (state = 'APPROVED' OR corrects_id IS NULL)", id).get(0, BigDecimal.class));
    }

    private List<Small> small(String where, UUID id) {
        var today = companies.get().today();
        return db.resultQuery("SELECT id, name, state, due_on FROM projects.task WHERE archived_at IS NULL AND " + where + " ORDER BY due_on NULLS LAST, id LIMIT 200", id).fetch(r -> new Small(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), late(r.get(2, String.class), r.get(3, LocalDate.class), today)));
    }

    private static boolean late(String state, LocalDate due, LocalDate today) { return !state.equals("DONE") && due != null && due.isBefore(today); }

    private boolean mine(Rec task) {
        var me = Actor.current().userId();
        return me != null && (task.lines("people").stream().anyMatch(p -> me.equals(p.get("userId"))) || me.equals(Actor.withModuleRights(() -> records.get(PROJECT, task.link("projectId"))).get("managerId")));
    }

    /** People on a task can say how far it is, even when they may not change the rest of it. */
    @PutMapping("/tasks/{id}")
    @Transactional
    public void progress(@PathVariable UUID id, @RequestBody Progress progress) {
        var task = records.get(TASK, id);
        var values = new HashMap<String, Object>();
        if (progress.state() != null) values.put("state", progress.state());
        if (progress.done() != null) values.put("checklist", task.lines("checklist").stream().map(l -> Map.of("id", l.get("id"), "text", l.get("text"), "done", progress.done().contains(l.get("id")))).toList());
        if (mine(task)) Actor.withModuleRights(() -> { records.change(TASK, id, progress.version(), values); return null; });
        else records.change(TASK, id, progress.version(), values);
    }

    @GetMapping("/{id}/sprints")
    @Transactional(readOnly = true)
    public Sprints.Board sprints(@PathVariable UUID id) { return sprints.board(id); }

    /** Who has room in the weeks from this day on. */
    @GetMapping("/team")
    @Transactional(readOnly = true)
    public TeamPlan.Plan team(@org.springframework.web.bind.annotation.RequestParam(required = false) LocalDate from) { return team.plan(from); }

    @GetMapping("/{id}/timeline")
    @Transactional(readOnly = true)
    public Timeline timeline(@PathVariable UUID id) {
        var project = records.get(PROJECT, id);
        var today = companies.get().today();
        var found = records.find(TASK, new Records.Query(null, List.of(new Records.Filter("projectId", "is", id)), "startsOn", false, 0, 500));
        var ids = found.rows().stream().map(Rec::id).toArray(UUID[]::new);
        var waits = db.fetch("SELECT parent_id, task_id FROM projects.task_wait WHERE parent_id = ANY(?::uuid[]) AND task_id = ANY(?::uuid[])", ids, ids).intoGroups(r -> r.get(0, UUID.class), r -> r.get(1, UUID.class));
        var people = db.fetch("SELECT p.parent_id, u.name FROM projects.task_person p JOIN platform.app_user u ON u.id = p.user_id WHERE p.parent_id = ANY(?::uuid[]) ORDER BY p.position", (Object) ids).intoGroups(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
        var bars = new ArrayList<Bar>();
        for (var t : found.rows()) bars.add(new Bar(t.id(), t.text("name"), t.link("partOfId"), t.text("state"), t.date("startsOn"), t.date("dueOn"), t.yes("milestone"), late(t.text("state"), t.date("dueOn"), today), people.getOrDefault(t.id(), List.of()), waits.getOrDefault(t.id(), List.of())));
        return new Timeline(project.text("name"), today, project.date("startsOn"), project.date("endsOn"), bars, found.total());
    }

    // ---- money

    @GetMapping("/{id}/money")
    @Transactional(readOnly = true)
    public ProjectMoney.Figures money(@PathVariable UUID id) {
        Actor.current().require(ProjectsTypes.MONEY);
        records.get(PROJECT, id);
        return money.figures(id).getFirst();
    }

    @GetMapping("/{id}/bill")
    @Transactional(readOnly = true)
    public ProjectBilling.Ready ready(@PathVariable UUID id, @RequestParam(required = false) LocalDate until) {
        Actor.current().require(ProjectsTypes.BILL);
        records.get(PROJECT, id);
        return billing.ready(id, until);
    }

    @PostMapping("/{id}/bill")
    @Transactional
    public Made bill(@PathVariable UUID id, @RequestBody ProjectBilling.Ask ask) { return new Made(billing.bill(id, ask)); }

    @GetMapping("/{id}/prepaid")
    @Transactional(readOnly = true)
    public PrepaidHours.State prepaid(@PathVariable UUID id) {
        Actor.current().require(ProjectsTypes.MONEY);
        records.get(PROJECT, id);
        return prepaid.state(id);
    }

    @PostMapping("/{id}/prepaid/extra")
    @Transactional
    public Made billExtra(@PathVariable UUID id) { return new Made(prepaid.billExtra(id)); }
}
