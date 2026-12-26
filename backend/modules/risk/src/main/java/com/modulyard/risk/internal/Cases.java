package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Incidents from the report to the cause, and the actions that put things right. Whoever did an action never confirms it alone. */
@Component
class Cases {

    static final String HANDLE = "risk.incidents.handle", CONFIRM = "risk.actions.confirm";
    static final List<String> SOURCES = List.of("incidentId", "findingId", "inspectionId", "riskId", "requirementId");
    private static final Map<String, String> SEVERITY = Map.of("SMALL", "Small", "MEDIUM", "Medium", "SERIOUS", "Serious", "VERY_SERIOUS", "Very serious");

    record Line(UUID id, String number, String title, String state, String assignee, LocalDate dueOn, boolean late) {}
    record ActionView(boolean canFinish, boolean canConfirm, boolean canCancel, String waiting) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final People people;
    private final Settings settings;
    private final Access access;
    private final Proofs proofs;
    private final CourseGiver courses;

    Cases(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, People people, Settings settings, Access access, Proofs proofs, CourseGiver courses) {
        this.proofs = proofs;
        this.courses = courses;
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.people = people;
        this.settings = settings;
        this.access = access;
    }

    // ---- incidents

    void checkIncident(Draft d) {
        d.setIfEmpty("happenedAt", OffsetDateTime.now());
        if (((OffsetDateTime) d.get("happenedAt")).isAfter(OffsetDateTime.now().plusMinutes(5))) d.problem("happenedAt", "This has not happened yet.");
        if (d.get("toldOn") != null && d.date("toldOn").isAfter(companies.get().today())) d.problem("toldOn", "This day is still to come.");
        var people = d.lines("people");
        for (int i = 0; i < people.size(); i++) if (people.get(i).get("daysAway") instanceof Integer n && n < 0) d.problem("people." + i + ".daysAway", "This cannot be below zero.");
        if (!people.isEmpty()) d.set("hurt", true);
        if (d.isNew()) d.set("state", "NEW");
        if (d.get("assigneeId") != null && "NEW".equals(d.text("state"))) d.set("state", "INVESTIGATING");
        if (d.isNew() && d.problems().isEmpty() && d.get("title") != null) d.set("number", numbers.next("INC", companies.get().today()));
    }

    void savedIncident(Rec r) {
        var alert = settings.get().alertUserId();
        if (people.first(r.id(), "REPORTED", LocalDate.EPOCH)) people.tell(alert == null ? people.holders(HANDLE) : List.of(alert), SEVERITY.get(r.text("severity")) + ": " + r.text("title") + (r.get("place") == null ? "" : ", " + r.text("place")), INCIDENT, r.id());
        if (r.get("assigneeId") != null && r.is("state", "INVESTIGATING") && people.first(r.id(), "GIVEN " + r.get("assigneeId"), LocalDate.EPOCH)) people.tell(List.of(r.link("assigneeId")), "Find out what happened: " + r.text("number") + ", " + r.text("title"), INCIDENT, r.id());
    }

    void take(Rec r) { records.getObject().set(INCIDENT, r.id(), Map.of("state", "INVESTIGATING", "assigneeId", Proofs.me()), "investigation started"); }

    void close(Rec r) {
        if (r.get("cause") == null) throw Problem.invalid("Write down the cause first. Without it the same can happen again.");
        var open = db.fetchOne("SELECT number FROM risk.action WHERE incident_id = ?::uuid AND state IN ('OPEN', 'DONE') AND archived_at IS NULL ORDER BY number LIMIT 1", r.id());
        if (open != null) throw Problem.conflict("Action " + open.get(0) + " is not confirmed yet.");
        records.getObject().set(INCIDENT, r.id(), Map.of("state", "CLOSED", "closedAt", OffsetDateTime.now(), "closedById", Proofs.me()), "closed");
        if (r.get("ownerId") != null) people.tell(List.of(r.link("ownerId")), r.text("number") + ", " + r.text("title") + " was investigated and closed", INCIDENT, r.id());
    }

    void reopen(Rec r) { records.getObject().set(INCIDENT, r.id(), Duties.with("state", r.get("assigneeId") == null ? "NEW" : "INVESTIGATING", "closedAt", null, "closedById", null), "opened again"); }

    // ---- actions

    void checkAction(Draft d) {
        d.setIfEmpty("priority", "NORMAL");
        d.setIfEmpty("kind", "CORRECT");
        var sources = SOURCES.stream().filter(s -> d.get(s) != null).toList();
        if (sources.size() > 1) d.problem(sources.get(1), "Choose one reason only.");
        courses.check(d);
        if (d.isNew()) d.set("state", "OPEN");
        if (d.get("assigneeId") != null) d.set("ownerId", d.get("assigneeId"));
        if (d.isNew() && d.get("incidentId") != null && db.fetchOne("SELECT 1 FROM risk.incident WHERE id = ?::uuid AND state = 'CLOSED' FOR SHARE", d.link("incidentId")) != null) d.problem("incidentId", "This is closed. Open it again first.");
        if (d.isNew() && d.problems().isEmpty() && d.get("title") != null) d.set("number", numbers.next("ACT", companies.get().today()));
    }

    void savedAction(Rec r) {
        if (r.is("state", "OPEN") && r.get("assigneeId") != null && people.first(r.id(), "GIVEN " + r.get("assigneeId"), LocalDate.EPOCH))
            people.tell(List.of(r.link("assigneeId")), "Action for you: " + r.text("title") + ", due " + companies.get().date(r.date("dueOn")), ACTION, r.id());
        if (r.is("state", "OPEN") && r.get("assigneeId") != null) courses.give(r);
    }

    private static boolean did(Rec r, UUID me) { return me != null && (me.equals(r.link("doneById")) || me.equals(r.link("assigneeId"))); }

    ActionView view(Rec r) {
        var actor = Actor.current();
        boolean done = r.is("state", "DONE"), may = actor.can(CONFIRM) && !r.archived();
        var on = r.date("checkOn");
        return new ActionView(r.is("state", "OPEN") && actor.can(ACTION + ".edit") && !r.archived(), done && may && !did(r, actor.userId()), r.is("state", "OPEN") && may,
                !done ? r.is("state", "OPEN") ? missing(r) : null : did(r, actor.userId()) ? "Someone else has to see whether it worked. You did it, so you cannot confirm it." : on != null && on.isAfter(companies.get().today()) ? "Look on " + companies.get().date(on) + " whether it worked." : "Look whether it worked.");
    }

    /** What has to be there before this can be done, or null. */
    private String missing(Rec r) {
        if (courses.waiting(r)) return "The course has to be finished first.";
        return r.yes("proofNeeded") && !proofs.has(ACTION, r.id()) ? "Add the proof first, such as a photo, a receipt or a signed paper." : null;
    }

    /** @param r locked; @param checkOn the day to see whether it worked, or null for now */
    void finish(Rec r, String result, LocalDate checkOn) {
        access.edit(ACTION, r);
        if (!r.is("state", "OPEN")) throw Problem.conflict("This action is not open any more.");
        if (result == null || result.isBlank()) throw Problem.invalidField("result", "Say what was done.");
        if (missing(r) != null) throw Problem.conflict(missing(r));
        var today = companies.get().today();
        if (checkOn != null && checkOn.isBefore(today)) throw Problem.invalidField("checkOn", "This day is over already.");
        var me = Proofs.me();
        records.getObject().set(ACTION, r.id(), Duties.with("state", "DONE", "doneById", me, "doneAt", OffsetDateTime.now(), "result", result.strip(), "checkOn", checkOn == null ? today : checkOn), "done");
        if (checkOn == null || !checkOn.isAfter(today)) askToConfirm(r.id(), r.text("title"), me, r.link("assigneeId"), today);
    }

    private void askToConfirm(UUID id, String title, UUID doer, UUID assignee, LocalDate day) {
        if (people.first(id, "CONFIRM", day)) people.remind(people.holders(CONFIRM).stream().filter(p -> !p.equals(doer) && !p.equals(assignee)).toList(), "See whether this worked: " + title, ACTION, id);
    }

    /** @param r locked */
    void confirm(Rec r, boolean worked, String note) {
        Actor.current().require(CONFIRM);
        if (!r.is("state", "DONE")) throw Problem.conflict("This action is not waiting to be confirmed.");
        var me = Proofs.me();
        if (did(r, me)) throw Problem.notAllowed("Someone else has to confirm this. Whoever did it cannot be the only one to say that it worked.");
        if (note == null || note.isBlank()) throw Problem.invalidField("note", "Say how you know.");
        if (worked) records.getObject().set(ACTION, r.id(), Map.of("state", "CLOSED", "checkedById", me, "checkedAt", OffsetDateTime.now(), "checkNote", note.strip()), "confirmed");
        else {
            // The history keeps what was tried and who said that it did not work.
            records.getObject().set(ACTION, r.id(), Duties.with("state", "OPEN", "doneById", null, "doneAt", null, "checkOn", null, "checkNote", note.strip(), "timesFailed", (Integer) r.get("timesFailed") + 1), "did not work");
            if (r.get("assigneeId") != null) people.tell(List.of(r.link("assigneeId")), "It did not work yet: " + r.text("title") + ". " + note.strip(), ACTION, r.id());
        }
    }

    void cancel(Rec r, String reason) {
        Actor.current().require(CONFIRM);
        if (!r.is("state", "OPEN")) throw Problem.conflict("This action is not open any more.");
        if (reason == null || reason.isBlank()) throw Problem.invalidField("note", "Say why it is not needed.");
        records.getObject().set(ACTION, r.id(), Map.of("state", "CANCELLED", "checkNote", reason.strip()), "cancelled");
        if (r.get("assigneeId") != null) people.tell(List.of(r.link("assigneeId")), "You do not have to do this any more: " + r.text("title"), ACTION, r.id());
    }

    /** The actions of one incident, finding, inspection, risk or requirement. */
    List<Line> of(String type, UUID id) {
        var column = switch (type) { case INCIDENT -> "incident_id"; case FINDING -> "finding_id"; case INSPECTION -> "inspection_id"; case RISK -> "risk_id"; case REQUIREMENT -> "requirement_id"; default -> throw Problem.notFound(); };
        var today = companies.get().today();
        return db.resultQuery("SELECT a.id, a.number, a.title, a.state, u.name, a.due_on FROM risk.action a LEFT JOIN platform.app_user u ON u.id = a.assignee_id WHERE a." + column + " = ?::uuid AND a.archived_at IS NULL ORDER BY a.number", id)
                .fetch(r -> new Line(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(3).equals("OPEN") && r.get(5, LocalDate.class).isBefore(today)));
    }

    void daily(LocalDate today) {
        for (var r : db.fetch("SELECT id, title, assignee_id, due_on FROM risk.action WHERE state = 'OPEN' AND archived_at IS NULL AND assignee_id IS NOT NULL AND due_on <= ?::date + 3 ORDER BY id", today)) {
            var due = r.get(3, LocalDate.class);
            if (people.first(r.get(0, UUID.class), due.isBefore(today) ? "LATE" : "SOON", due)) people.remind(List.of(r.get(2, UUID.class)), r.get(1) + (due.isBefore(today) ? " was due on " : " is due on ") + companies.get().date(due), ACTION, r.get(0, UUID.class));
        }
        for (var r : db.fetch("SELECT id, title, done_by_id, assignee_id, check_on FROM risk.action WHERE state = 'DONE' AND archived_at IS NULL AND check_on <= ?::date ORDER BY id", today))
            askToConfirm(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, LocalDate.class));
    }
}
