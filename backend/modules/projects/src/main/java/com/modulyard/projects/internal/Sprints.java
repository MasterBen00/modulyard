package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Short stretches of work, the backlog behind them, and how fast the work burns down. A task without points counts as one. */
@Configuration
class Sprints {

    record Card(UUID id, int version, String name, String state, String priority, Integer points, LocalDate dueOn, List<String> people) {}
    record One(UUID id, String name, String goal, LocalDate startsOn, LocalDate endsOn, String state, int points, int done, List<Card> tasks) {}
    /** @param left null for a day that is still to come */
    record Day(LocalDate day, Integer left) {}
    record Burn(String name, int total, List<Day> days) {}
    record Past(UUID id, String name, int planned, int done, int left) {}
    /** @param speed points done in one sprint, over the last three */
    record Board(String name, List<One> sprints, List<Card> backlog, Burn burn, List<Past> past, Integer speed, boolean more) {}

    private static final int MOST = 300;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;

    Sprints(DSLContext db, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    @Bean
    RecordType projectSprint() {
        return new RecordType(SPRINT, "Sprint", "Sprints", "projects.sprint", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("projectId", "Project", PROJECT).asRequired(), Field.of("goal", "Goal", Kind.LONG_TEXT).hiddenInList(),
                Field.of("startsOn", "Starts", Kind.DATE).startingWith("TODAY"), Field.of("endsOn", "Ends. Empty: two weeks", Kind.DATE), Field.choice("state", "State", "PLANNED", "Planned", "RUNNING", "Running", "DONE", "Finished").asReadOnly(),
                Field.of("plannedPoints", "Points at the start", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("donePoints", "Points done", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("leftPoints", "Points left over", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList())
                .sortedBy("-startsOn").beforeSave(this::check).lockedWhen(r -> r.is("state", "DONE") ? Optional.of("This sprint is finished.") : Optional.empty()).beforeArchive(this::archive)
                .action(new Action("start", "Start", SPRINT + ".edit", false, r -> r.is("state", "PLANNED"), this::start))
                .action(new Action("finish", "Finish. Open tasks move on", SPRINT + ".edit", true, r -> r.is("state", "RUNNING"), this::finish));
    }

    private void check(Draft d) {
        d.setIfEmpty("state", "PLANNED");
        d.setIfEmpty("startsOn", companies.get().today());
        d.setIfEmpty("endsOn", d.date("startsOn").plusDays(13));
        if (d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the start.");
        else if (d.date("endsOn").isAfter(d.date("startsOn").plusDays(92))) d.problem("endsOn", "A sprint has at most three months.");
        if (d.before() != null && !Objects.equals(d.before().get("projectId"), d.get("projectId"))) d.problem("projectId", "A sprint stays in its project.");
    }
    private void archive(Rec r) {
        if (r.is("state", "RUNNING")) throw Problem.conflict("Finish this sprint first.");
        if (r.is("state", "PLANNED")) move(r.id(), null);
    }

    /** Called when a task is saved. */
    static void checkTask(DSLContext db, Draft task) {
        if (task.get("points") instanceof Integer n && (n < 0 || n > 1000)) task.problem("points", "Use between 0 and 1,000.");
        var sprint = task.link("sprintId");
        if (sprint == null) return;
        if (task.before() != null && sprint.equals(task.before().get("sprintId"))) {
            // Opened again after its sprint ended: it is work to plan once more.
            if (!"DONE".equals(task.get("state")) && db.fetchOne("SELECT 1 FROM projects.sprint WHERE id = ?::uuid AND state = 'DONE' LIMIT 1", sprint) != null) task.set("sprintId", null);
            return;
        }
        var r = db.fetchOne("SELECT project_id, state, archived_at IS NOT NULL FROM projects.sprint WHERE id = ?::uuid", sprint);
        if (r == null) return;
        if (!r.get(0, UUID.class).equals(task.link("projectId"))) task.problem("sprintId", "Choose a sprint of the same project.");
        else if ("DONE".equals(r.get(1)) || r.get(2, Boolean.class)) task.problem("sprintId", "This sprint is finished.");
    }

    private int points(UUID sprint, String more) {
        return db.fetchSingle("SELECT coalesce(sum(coalesce(points, 1)), 0)::integer FROM projects.task WHERE sprint_id = ?::uuid AND archived_at IS NULL " + more, sprint).get(0, Integer.class);
    }
    private void start(Rec r) {
        var other = db.fetchOne("SELECT name FROM projects.sprint WHERE project_id = ?::uuid AND state = 'RUNNING' LIMIT 1", r.link("projectId"));
        if (other != null) throw Problem.conflict("Finish \"" + other.get(0) + "\" first. A project has one running sprint.");
        records.getObject().set(SPRINT, r.id(), Map.of("state", "RUNNING", "plannedPoints", points(r.id(), "")), "started");
    }
    private void finish(Rec r) {
        int done = points(r.id(), "AND state = 'DONE'"), left = points(r.id(), "AND state <> 'DONE'");
        var next = db.fetchOne("SELECT id FROM projects.sprint WHERE project_id = ?::uuid AND state = 'PLANNED' AND archived_at IS NULL ORDER BY starts_on, id LIMIT 1", r.link("projectId"));
        move(r.id(), next == null ? null : next.get(0, UUID.class));
        records.getObject().set(SPRINT, r.id(), Map.of("state", "DONE", "donePoints", done, "leftPoints", left), "finished");
    }
    /** Open tasks go to another sprint, or back to the backlog. */
    private void move(UUID from, UUID to) {
        var values = new HashMap<String, Object>();
        values.put("sprintId", to);
        for (var id : db.fetch("SELECT id FROM projects.task WHERE sprint_id = ?::uuid AND state <> 'DONE' AND archived_at IS NULL ORDER BY id", from).getValues(0, UUID.class)) records.getObject().set(TASK, id, values, to == null ? "moved to the backlog" : "moved to the next sprint");
    }

    // ---- the page

    Board board(UUID project) {
        var name = records.getObject().get(PROJECT, project).text("name");
        Actor.current().require(TASK + ".view");
        Actor.current().require(SPRINT + ".view");
        var sprints = new ArrayList<One>();
        boolean more = false;
        for (var s : records.getObject().find(SPRINT, new Records.Query(null, List.of(is("projectId", project)), "startsOn", false, 0, 200)).rows()) {
            if (s.is("state", "DONE")) continue;
            var found = tasks(is("projectId", project), is("sprintId", s.id()));
            more |= found.total() > MOST;
            sprints.add(new One(s.id(), s.text("name"), s.text("goal"), s.date("startsOn"), s.date("endsOn"), s.text("state"), points(s.id(), ""), points(s.id(), "AND state = 'DONE'"), cards(found.rows())));
        }
        sprints.sort(java.util.Comparator.comparing((One o) -> !o.state().equals("RUNNING")));
        var backlog = new ArrayList<Rec>();
        for (var state : List.of("TODO", "DOING", "CHECKING")) {
            var found = tasks(is("projectId", project), is("sprintId", null), is("state", state));
            more |= found.total() > MOST;
            backlog.addAll(found.rows());
        }
        var past = db.resultQuery("SELECT id, name, planned_points, done_points, left_points FROM projects.sprint WHERE project_id = ?::uuid AND state = 'DONE' AND archived_at IS NULL ORDER BY ends_on DESC, id DESC LIMIT 6", project)
                .fetch(r -> new Past(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, Integer.class)));
        var speed = past.isEmpty() ? null : (Integer) (int) Math.round(past.stream().limit(3).mapToInt(Past::done).average().orElse(0));
        return new Board(name, sprints, cards(backlog), burn(project), past, speed, more);
    }
    private static Records.Filter is(String field, Object value) { return new Records.Filter(field, "is", value); }
    private Records.Page tasks(Records.Filter... filters) { return records.getObject().find(TASK, new Records.Query(null, List.of(filters), "dueOn", false, 0, MOST)); }

    private List<Card> cards(List<Rec> tasks) {
        var ids = tasks.stream().map(Rec::id).toArray(UUID[]::new);
        var people = db.fetch("SELECT p.parent_id, u.name FROM projects.task_person p JOIN platform.app_user u ON u.id = p.user_id WHERE p.parent_id = ANY(?::uuid[]) ORDER BY p.position", (Object) ids).intoGroups(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
        var order = List.of("URGENT", "HIGH", "NORMAL", "LOW");
        return tasks.stream().sorted(java.util.Comparator.comparing((Rec t) -> t.is("state", "DONE")).thenComparing(t -> order.indexOf(t.text("priority"))))
                .map(t -> new Card(t.id(), t.version(), t.text("name"), t.text("state"), t.text("priority"), (Integer) t.get("points"), t.date("dueOn"), people.getOrDefault(t.id(), List.of()))).toList();
    }

    /** What was left at the end of each day of the running sprint, or else of the last one. */
    private Burn burn(UUID project) {
        var s = db.fetchOne("SELECT id, name, starts_on, ends_on, state, coalesce(left_points, 0) FROM projects.sprint WHERE project_id = ?::uuid AND state <> 'PLANNED' AND archived_at IS NULL ORDER BY state = 'RUNNING' DESC, ends_on DESC, id DESC LIMIT 1", project);
        if (s == null) return null;
        var done = db.fetch("SELECT done_on, sum(coalesce(points, 1))::integer FROM projects.task WHERE sprint_id = ?::uuid AND archived_at IS NULL AND state = 'DONE' GROUP BY 1", s.get(0, UUID.class)).intoMap(r -> r.get(0, LocalDate.class), r -> r.get(1, Integer.class));
        int open = "DONE".equals(s.get(4)) ? s.get(5, Integer.class) : points(s.get(0, UUID.class), "AND state <> 'DONE'");
        int total = open + done.values().stream().mapToInt(Integer::intValue).sum();
        var today = companies.get().today();
        var days = new ArrayList<Day>();
        for (var day = s.get(2, LocalDate.class); !day.isAfter(s.get(3, LocalDate.class)); day = day.plusDays(1)) {
            var end = day;
            days.add(new Day(day, day.isAfter(today) ? null : total - done.entrySet().stream().filter(e -> !e.getKey().isAfter(end)).mapToInt(Map.Entry::getValue).sum()));
        }
        return new Burn(s.get(1, String.class), total, days);
    }
}
