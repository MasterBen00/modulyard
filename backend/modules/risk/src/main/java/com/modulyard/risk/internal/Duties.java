package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Work that comes back. Every time it is due is a task, which stays until it is done or excused. Locks go from the duty to the task to its inspection. */
@Component
class Duties {

    static final String EXCUSE = "risk.duties.excuse";
    private static final List<String> TIMES = List.of("every", "everyUnit", "startOn", "countFrom");

    record View(boolean canFinish, boolean canExcuse, String waiting, UUID inspectionId, String inspection, String inspectionState, boolean canInspect) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final People people;
    private final Proofs proofs;
    private final Access access;

    Duties(DSLContext db, ObjectProvider<Records> records, Company.Current companies, People people, Proofs proofs, Access access) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
        this.proofs = proofs;
        this.access = access;
    }

    /** The n-th time after the start. Counted from the start each time, so the last day of a month does not move. */
    static LocalDate time(LocalDate start, int every, String unit, long n) {
        long k = every * n;
        return switch (unit) { case "DAY" -> start.plusDays(k); case "WEEK" -> start.plusWeeks(k); case "MONTH" -> start.plusMonths(k); default -> start.plusYears(k); };
    }

    /** The first time on or after a day. */
    static LocalDate from(LocalDate start, int every, String unit, LocalDate day) {
        if (!start.isBefore(day)) return start;
        var step = switch (unit) { case "DAY" -> ChronoUnit.DAYS; case "WEEK" -> ChronoUnit.WEEKS; case "MONTH" -> ChronoUnit.MONTHS; default -> ChronoUnit.YEARS; };
        long n = step.between(start, day) / every;
        while (time(start, every, unit, n).isBefore(day)) n++;
        return time(start, every, unit, n);
    }

    void check(Draft d) {
        d.setIfEmpty("countFrom", "FIXED");
        d.setIfEmpty("daysBefore", 0);
        var every = (Integer) d.get("every");
        int ahead = (Integer) d.get("daysBefore");
        if (every != null && (every < 1 || every > 1000)) d.problem("every", "Enter between 1 and 1000.");
        if (ahead < 0 || ahead > 365) d.problem("daysBefore", "Enter between 0 and 365.");
        if (every == null || d.get("everyUnit") == null || d.get("startOn") == null || d.get("assigneeId") == null || !d.problems().isEmpty()) return;
        if (!d.isNew() && TIMES.stream().allMatch(f -> d.get(f).equals(d.before().get(f)))) return;
        var today = companies.get().today();
        var last = d.isNew() ? null : db.fetchSingle("SELECT max(due_on) FROM risk.task WHERE duty_id = ?::uuid", d.before().id()).get(0, LocalDate.class);
        d.set("nextOn", from(d.date("startOn"), every, d.text("everyUnit"), last != null && !last.isBefore(today) ? last.plusDays(1) : today));
    }

    void saved(Rec duty) { if (!duty.archived()) makeDue(companies.get().today(), duty.id()); }

    void archive(Rec duty) {
        if (db.fetchOne("SELECT 1 FROM risk.task WHERE duty_id = ?::uuid AND state = 'OPEN' LIMIT 1", duty.id()) != null) throw Problem.conflict("Finish or excuse its open tasks first, so nothing that was due disappears.");
    }

    /** Makes a task for each time that is due. Running it again, or twice at once, makes no more. @param only one duty, or null for all */
    void makeDue(LocalDate today, UUID only) {
        for (var row : db.fetch("SELECT id, name, assignee_id, every, every_unit, start_on, next_on, days_before, count_from, proof_needed, instructions, checklist_id FROM risk.duty WHERE archived_at IS NULL AND (?::uuid IS NULL OR id = ?::uuid) AND next_on - days_before <= ?::date ORDER BY id FOR UPDATE", only, only, today)) {
            var id = row.get(0, UUID.class);
            var next = row.get(6, LocalDate.class);
            boolean fixed = row.get(8, String.class).equals("FIXED");
            if (!fixed && db.fetchOne("SELECT 1 FROM risk.task WHERE duty_id = ?::uuid AND state = 'OPEN' LIMIT 1", id) != null) continue;
            var until = today.plusDays(row.get(7, Integer.class));
            while (!next.isAfter(until)) {
                var values = new HashMap<String, Object>(Map.of("name", row.get(1), "dutyId", id, "dueOn", next, "state", "OPEN", "proofNeeded", row.get(9), "assigneeId", row.get(2), "ownerId", row.get(2)));
                values.put("instructions", row.get(10));
                var due = next;
                Actor.withModuleRights(() -> {
                    var task = records.getObject().make(TASK, values);
                    if (row.get(11) != null) records.getObject().make(INSPECTION, new HashMap<>(Map.of("name", row.get(1), "checklistId", row.get(11), "dueOn", due, "assigneeId", row.get(2), "taskId", task)));
                    return task;
                });
                if (!fixed) break;
                next = from(row.get(5, LocalDate.class), row.get(3, Integer.class), row.get(4, String.class), next.plusDays(1));
            }
            db.execute("UPDATE risk.duty SET next_on = ?::date WHERE id = ?::uuid", next, id);
        }
    }

    void checkTask(Draft d) {
        if (d.get("assigneeId") != null) d.set("ownerId", d.get("assigneeId"));
    }

    void savedTask(Rec t) {
        if (!t.is("state", "OPEN") || t.get("assigneeId") == null) return;
        if (people.first(t.id(), "GIVEN " + t.get("assigneeId"), LocalDate.EPOCH)) people.tell(List.of(t.link("assigneeId")), "Due on " + companies.get().date(t.date("dueOn")) + ": " + t.text("name"), TASK, t.id());
    }

    private org.jooq.Record inspection(UUID task) {
        return db.fetchOne("SELECT id, number, state, assignee_id FROM risk.inspection WHERE task_id = ?::uuid AND state <> 'CANCELLED'", task);
    }

    View view(Rec t) {
        var i = inspection(t.id());
        boolean open = t.is("state", "OPEN") && !t.archived();
        return new View(open && Actor.current().can(TASK + ".edit"), open && Actor.current().can(EXCUSE), open ? waiting(t, i) : null, i == null ? null : i.get(0, UUID.class), i == null ? null : i.get(1, String.class), i == null ? null : i.get(2, String.class),
                i != null && i.get(2).equals("OPEN") && Actor.current().can(INSPECTION + ".edit"));
    }

    private String waiting(Rec t, org.jooq.Record inspection) {
        if (inspection != null) return inspection.get(2).equals("OPEN") ? "It is done when the inspection " + inspection.get(1) + " is finished." : null;
        return t.yes("proofNeeded") && !proofs.has(TASK, t.id()) ? "Add the proof first, such as a photo, a receipt or a signed paper." : null;
    }

    /** @param t locked */
    void finish(Rec t, String result) {
        access.edit(TASK, t);
        if (!t.is("state", "OPEN")) throw Problem.conflict("This is closed already.");
        var waiting = waiting(t, inspection(t.id()));
        if (waiting != null) throw Problem.invalid(waiting);
        done(t, result);
    }

    /** Also used when the inspection of a task is finished. */
    void done(Rec t, String result) {
        records.getObject().set(TASK, t.id(), with("state", "DONE", "doneById", Proofs.me(), "doneAt", OffsetDateTime.now(), "result", result == null || result.isBlank() ? null : result.strip()), "done");
        count(t);
    }

    void excuse(Rec t, String reason) {
        Actor.current().require(EXCUSE);
        if (!t.is("state", "OPEN")) throw Problem.conflict("This is closed already.");
        if (reason == null || reason.isBlank()) throw Problem.invalidField("reason", "Say why it does not have to be done this time.");
        records.getObject().set(TASK, t.id(), with("state", "EXCUSED", "excusedById", Proofs.me(), "excuse", reason.strip()), "excused");
        db.execute("UPDATE risk.inspection SET state = 'CANCELLED', version = version + 1, updated_at = now() WHERE task_id = ?::uuid AND state = 'OPEN'", t.id());
        count(t);
        if (t.get("assigneeId") != null) people.tell(List.of(t.link("assigneeId")), "You do not have to do this: " + t.text("name") + ", due " + companies.get().date(t.date("dueOn")), TASK, t.id());
    }

    /** Duties that count from the day they were done get their next day only now. */
    private void count(Rec t) {
        var today = companies.get().today();
        for (var d : db.fetch("SELECT id, every, every_unit FROM risk.duty WHERE id = ?::uuid AND count_from = 'DONE' AND archived_at IS NULL", t.link("dutyId"))) {
            var next = time(today, d.get(1, Integer.class), d.get(2, String.class), 1);
            db.execute("UPDATE risk.duty SET next_on = CASE WHEN ?::date > ?::date THEN ?::date ELSE ?::date + 1 END WHERE id = ?::uuid", next, t.date("dueOn"), next, t.date("dueOn"), d.get(0));
        }
    }

    void again(Rec t) {
        if (t.is("state", "EXCUSED")) Actor.current().require(EXCUSE);
        var i = inspection(t.id());
        if (i != null && i.get(2).equals("DONE")) throw Problem.conflict("Its inspection is finished, and stays as it was.");
        records.getObject().set(TASK, t.id(), with("state", "OPEN", "doneById", null, "doneAt", null, "excusedById", null, "excuse", null), "opened again");
        // The inspection was cancelled together with the excuse, and comes back with it.
        db.execute("UPDATE risk.inspection SET state = 'OPEN', version = version + 1, updated_at = now() WHERE id = (SELECT id FROM risk.inspection WHERE task_id = ?::uuid AND state = 'CANCELLED' ORDER BY id DESC LIMIT 1) AND ?", t.id(), i == null);
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
}
