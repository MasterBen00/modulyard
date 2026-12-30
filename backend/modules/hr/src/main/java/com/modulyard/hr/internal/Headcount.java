package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.OPENING;
import static com.modulyard.hr.Hr.POSITION;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Planned headcount is shared by all branches for one position in one department. */
@RestController
class Headcount {
    static final String PLAN = "hr.headcount_plan";
    static final String APPROVE = "hr.opening.approve_headcount";
    private final DSLContext db;
    private final ObjectProvider<Records> records;

    record Figure(int limit, int workforce, int seatsCommitted) {}

    Headcount(DSLContext db, ObjectProvider<Records> records) {
        this.db = db;
        this.records = records;
    }

    @Bean
    RecordType hrHeadcountPlan() {
        return RecordType.forSetUp(PLAN, "Headcount plan", "Headcount plans", "hr.headcount_plan", "name",
                Field.text("name", "Name").asRequired().searchable(),
                Field.link("positionId", "Position", POSITION).asRequired(),
                Field.link("departmentId", "Department", "organisation.department").asRequired(),
                Field.of("seats", "Approved headcount", Field.Kind.WHOLE_NUMBER).asRequired())
                .beforeSave(d -> {
                    if (d.get("seats") instanceof Number n && (n.longValue() < 0 || n.longValue() > 100000))
                        d.problem("seats", "Enter between 0 and 100,000.");
                    if (d.before() != null) {
                        for (var field : java.util.List.of("positionId", "departmentId")) {
                            if (!Objects.equals(d.get(field), d.before().get(field))) d.problem(field, "Set up a separate plan for a different position or department.");
                        }
                    }
                });
    }

    @GetMapping("/api/hr/headcount/{id}")
    @Transactional(readOnly = true)
    Figure view(@PathVariable UUID id) {
        var plan = records.getObject().get(PLAN, id);
        return figures(plan.link("positionId"), plan.link("departmentId"), ((Number) plan.get("seats")).intValue(), null);
    }

    boolean controlled(Rec opening) {
        return limit(opening.link("positionId"), opening.link("departmentId"), false) != null;
    }

    void checkOpening(Draft draft) {
        var before = draft.before();
        if (before == null) return;
        var planned = before.get("approvedAt") != null || before.is("state", "OPEN")
                && (controlled(before) || limit(draft.link("positionId"), draft.link("departmentId"), false) != null);
        if (!planned) return;
        for (var field : java.util.List.of("positionId", "departmentId", "places")) {
            if (!Objects.equals(before.get(field), draft.get(field))) draft.problem(field, "Close or withdraw this requisition before changing its staffing.");
        }
    }

    void approve(Rec opening) {
        var limit = limit(opening.link("positionId"), opening.link("departmentId"), true);
        if (limit == null) throw Problem.conflict("Set up a headcount plan for this position and department first.");
        var author = db.fetchSingle("SELECT created_by FROM hr.opening WHERE id = ?::uuid", opening.id()).get(0, UUID.class);
        if (Actor.current().userId().equals(author)) throw Problem.notAllowed("Another person must approve this requisition.");
        capacity(opening, limit);
        records.getObject().set(OPENING, opening.id(), Map.of("approvedAt", OffsetDateTime.now(ZoneOffset.UTC),
                "approvedById", Actor.current().userId()), "headcount approved");
    }

    void beforeOpen(Rec opening) {
        var limit = limit(opening.link("positionId"), opening.link("departmentId"), true);
        if (limit == null) return;
        if (opening.get("approvedAt") == null) throw Problem.conflict("Approve this requisition against the headcount plan first.");
        capacity(opening, limit);
    }

    void beforeHire(Rec opening, Rec offer) {
        var limit = limit(opening.link("positionId"), opening.link("departmentId"), true);
        if (limit == null) return;
        if (!opening.is("state", "OPEN") || opening.get("approvedAt") == null || remaining(opening) == 0)
            throw Problem.conflict("An open, approved requisition with an unfilled place is required.");
        if (offer.link("positionId") != null && !offer.link("positionId").equals(opening.link("positionId")))
            throw Problem.conflict("The accepted offer must match the approved position.");
        if (figures(opening.link("positionId"), opening.link("departmentId"), limit, opening.id()).workforce() >= limit)
            throw Problem.conflict("The position is at its approved headcount.");
    }

    void close(Rec opening, String action) {
        var changes = new HashMap<String, Object>();
        changes.put("state", "CLOSED");
        changes.put("approvedAt", null);
        changes.put("approvedById", null);
        records.getObject().set(OPENING, opening.id(), changes, action);
    }

    private void capacity(Rec opening, int limit) {
        var figures = figures(opening.link("positionId"), opening.link("departmentId"), limit, opening.id());
        if (figures.workforce() + figures.seatsCommitted() + remaining(opening) > limit)
            throw Problem.conflict("The headcount plan has insufficient uncommitted places.");
    }

    private int remaining(Rec opening) {
        var hired = db.fetchSingle("SELECT count(*)::int FROM hr.applicant WHERE opening_id = ?::uuid AND state = 'HIRED'", opening.id()).get(0, Integer.class);
        return Math.max(0, ((Number) opening.get("places")).intValue() - hired);
    }

    private Integer limit(UUID position, UUID department, boolean lock) {
        var row = db.fetchOne("""
                SELECT seats FROM hr.headcount_plan WHERE position_id = ?::uuid AND department_id = ?::uuid AND archived_at IS NULL
                """ + (lock ? " FOR UPDATE" : ""), position, department);
        return row == null ? null : row.get(0, Integer.class);
    }

    private Figure figures(UUID position, UUID department, int limit, UUID excluding) {
        var row = db.fetchSingle("""
                SELECT (SELECT count(*)::int FROM hr.employee WHERE position_id = ?::uuid AND department_id = ?::uuid
                        AND state <> 'LEFT' AND archived_at IS NULL),
                       (SELECT coalesce(sum(greatest(0, o.places - (SELECT count(*) FROM hr.applicant a WHERE a.opening_id = o.id
                            AND a.state = 'HIRED'))), 0)::int FROM hr.opening o
                        WHERE o.position_id = ?::uuid AND o.department_id = ?::uuid AND o.archived_at IS NULL
                          AND (o.state = 'OPEN' OR o.approved_at IS NOT NULL) AND o.id IS DISTINCT FROM ?::uuid)
                """, position, department, position, department, excluding);
        return new Figure(limit, row.get(0, Integer.class), row.get(1, Integer.class));
    }
}
