package com.modulyard.projects.internal;

import static com.modulyard.projects.Projects.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Hours that are written down on a phone, also where there is no connection. */
@RestController
@RequestMapping("/api/projects/phone")
class TimePhone {

    record Task(UUID id, String name) {}
    record Project(UUID id, String name, List<Task> tasks) {}
    /** @param key made by the phone, so the same hours never count twice */
    record Entry(UUID key, LocalDate date, UUID projectId, UUID taskId, BigDecimal hours, String note, String state) {}
    record Phone(String company, LocalDate today, List<Project> projects, List<Entry> entries) {}

    private final DSLContext db;
    private final Records records;
    private final ProjectTime time;
    private final Company.Current companies;

    TimePhone(DSLContext db, Records records, ProjectTime time, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.time = time;
        this.companies = companies;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Phone mine() {
        Actor.current().require(TIME + ".create");
        var me = Actor.current().userId();
        var today = companies.get().today();
        var mine = records.find(PROJECT, new Records.Query(null, List.of(), "name", false, 0, 500)).rows().stream().filter(p -> !Set.of("DONE", "CANCELLED").contains(p.text("state")))
                .filter(p -> db.fetchOne("SELECT 1 FROM projects.project p WHERE p.id = ?::uuid AND (p.manager_id = ?::uuid OR NOT EXISTS (SELECT 1 FROM projects.project_member m WHERE m.parent_id = p.id) OR EXISTS (SELECT 1 FROM projects.project_member m WHERE m.parent_id = p.id AND m.user_id = ?::uuid)) LIMIT 1", p.id(), me, me) != null).toList();
        var tasks = !Actor.current().can(TASK + ".view") ? Map.<UUID, List<Task>>of() : records.find(TASK, new Records.Query(null, List.of(), "name", false, 0, 1000)).rows().stream().filter(t -> !Set.of("DONE", "CANCELLED").contains(t.text("state")) && t.link("projectId") != null)
                .collect(Collectors.groupingBy(t -> t.link("projectId"), Collectors.mapping(t -> new Task(t.id(), t.text("name")), Collectors.toList())));
        return new Phone(companies.get().name(), today, mine.stream().map(p -> new Project(p.id(), p.text("name"), tasks.getOrDefault(p.id(), List.of()))).toList(),
                db.resultQuery("SELECT coalesce(phone_key, id), date, project_id, task_id, hours, note, state FROM projects.time_entry WHERE user_id = ?::uuid AND date > ?::date - 14 AND archived_at IS NULL AND state <> 'CORRECTED' ORDER BY date DESC, id DESC", me, today)
                        .fetch(r -> new Entry(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, BigDecimal.class), r.get(5, String.class), r.get(6, String.class))));
    }

    @PostMapping
    @Transactional
    public void add(@RequestBody Entry e) {
        Actor.current().require(TIME + ".create");
        var me = Actor.current().userId();
        if (e.key() == null || e.projectId() == null || e.hours() == null || e.date() == null) throw Problem.invalid("Choose a project, a day and the hours.");
        time.oneAtATime(me);
        if (db.fetchOne("SELECT 1 FROM projects.time_entry WHERE user_id = ?::uuid AND phone_key = ?::uuid LIMIT 1", me, e.key()) != null) return;
        var values = new HashMap<String, Object>(Map.of("projectId", e.projectId(), "date", e.date(), "hours", e.hours(), "userId", me));
        values.put("taskId", e.taskId());
        values.put("note", e.note() == null || e.note().isBlank() ? null : e.note().strip());
        var id = records.create(TIME, values);
        db.execute("UPDATE projects.time_entry SET phone_key = ?::uuid WHERE id = ?::uuid", e.key(), id);
    }
}
