package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;

import com.modulyard.contacts.Contacts;
import com.modulyard.learning.internal.Progress.Enrolment;
import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Who takes a course: adding people, stopping them, and moving them to a newer version. */
@Component
class Enrolments {

    /** @param how PERSON, ROLE, DEPARTMENT or POSITION; @param users and @param contacts only for PERSON; @param group the role, department or position */
    record Ask(String how, List<UUID> users, List<UUID> contacts, UUID group, LocalDate dueOn) {}
    /** @param problem why this person cannot be added, or null */
    record Candidate(UUID user, UUID contact, String name, String problem) {
        Who who() { return new Who(user, contact); }
    }
    record Added(int added, List<Candidate> skipped) {}
    record Moved(int moved, List<String> stayed) {}

    /** HR is optional. It is asked through the general records, so this module does not need it. */
    private static final String EMPLOYEE = "hr.employee";

    private final DSLContext db;
    private final Company.Current companies;
    private final Courses courses;
    private final Progress progress;
    private final Messages messages;
    private final History history;
    private final Access access;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<RecordType> types;

    Enrolments(DSLContext db, Company.Current companies, Courses courses, Progress progress, Messages messages, History history, Access access, ApplicationEventPublisher events, ObjectProvider<Records> records, ObjectProvider<RecordType> types) {
        this.db = db;
        this.companies = companies;
        this.courses = courses;
        this.progress = progress;
        this.messages = messages;
        this.history = history;
        this.access = access;
        this.events = events;
        this.records = records;
        this.types = types;
    }

    /** Whether the app has HR, this company uses it, and this person may see employees. */
    boolean hr() {
        return types.stream().anyMatch(t -> t.key().equals(EMPLOYEE)) && Actor.current().can(EMPLOYEE + ".view")
                && db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'hr' = ANY(modules_off) LIMIT 1") != null;
    }

    // ---- who

    List<Candidate> candidates(UUID course, Ask ask) {
        var found = new LinkedHashMap<Who, Candidate>();
        for (var c : switch (String.valueOf(ask.how())) {
            case "PERSON" -> people(ask);
            case "ROLE" -> role(ask.group());
            case "DEPARTMENT", "POSITION" -> employees(ask.how().equals("POSITION") ? "positionId" : "departmentId", ask.group(), null);
            default -> throw Problem.invalidField("how", "Choose how to add people.");
        }) if (c.user() == null && c.contact() == null) found.put(new Who(UUID.randomUUID(), null), c); else found.putIfAbsent(c.who(), c);
        if (found.size() > 5000) throw Problem.invalid("Add at most 5000 people at once.");
        return found.values().stream().map(c -> c.problem() == null && learning(course, c.who()) != null ? new Candidate(c.user(), c.contact(), c.name(), "Is already learning in this course.") : c).toList();
    }

    private List<Candidate> people(Ask ask) {
        var all = new ArrayList<Candidate>();
        var users = ask.users() == null ? List.<UUID>of() : ask.users();
        var contacts = ask.contacts() == null ? List.<UUID>of() : ask.contacts();
        if (users.isEmpty() && contacts.isEmpty()) throw Problem.invalidField("people", "Choose at least one person.");
        for (var u : users) {
            var row = db.fetchOne("SELECT u.name FROM platform.app_user u JOIN platform.membership m ON m.user_id = u.id WHERE u.id = ?::uuid AND m.company_id = platform.current_company() AND m.active", u);
            if (row == null) throw Problem.invalidField("people", "Choose people who work here.");
            all.add(new Candidate(u, null, row.get(0, String.class), null));
        }
        // With the person's own rights, so nobody is added whom they cannot see.
        for (var c : contacts) all.add(contact(records.getObject().get(Contacts.CONTACT, c)));
        return all;
    }

    private static Candidate contact(Rec c) { return new Candidate(null, c.id(), c.text("name"), c.archived() ? "Is archived." : c.yes("blocked") ? "Is blocked." : c.text("email") == null ? "Has no email address for the private link." : null); }

    List<Candidate> role(UUID role) {
        if (role == null) throw Problem.invalidField("group", "Choose a role.");
        return db.fetch("""
                SELECT u.id, u.name FROM platform.membership m JOIN platform.membership_role x ON x.membership_id = m.id JOIN platform.app_user u ON u.id = m.user_id
                 WHERE m.company_id = platform.current_company() AND m.active AND x.role_id = ?::uuid ORDER BY u.name, u.id""", role).map(r -> new Candidate(r.get(0, UUID.class), null, r.get(1, String.class), null));
    }

    /** @param since only people who came on this day or later, or null */
    List<Candidate> employees(String field, UUID group, LocalDate since) {
        if (!hr()) throw Problem.invalidField("how", "This works only with the HR module, for people who may see employees.");
        if (group == null) throw Problem.invalidField("group", field.equals("positionId") ? "Choose a position." : "Choose a department.");
        var all = new ArrayList<Candidate>();
        for (int page = 0; ; page++) {
            var query = Records.Query.all().where(field, "is", group.toString()).where("state", "not", "LEFT");
            var rows = records.getObject().find(EMPLOYEE, new Records.Query(null, query.filters(), "name", false, page, 200)).rows();
            for (var e : rows) if (since == null || e.date("joinedOn") != null && !e.date("joinedOn").isBefore(since)) all.add(employee(e));
            if (rows.size() < 200) return all;
        }
    }

    /** Somebody without a login learns through the link sent to their contact card. */
    private Candidate employee(Rec e) {
        var name = e.text("name");
        if (e.link("userId") != null && db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = platform.current_company() AND user_id = ?::uuid AND active LIMIT 1", e.link("userId")) != null) return new Candidate(e.link("userId"), null, name, null);
        var card = e.link("contactId") == null ? null : db.fetchOne("SELECT email FROM contacts.contact WHERE id = ?::uuid AND archived_at IS NULL AND NOT blocked", e.link("contactId"));
        return card == null || card.get(0) == null ? new Candidate(null, null, name, "Has no login, and no contact card with an email address.") : new Candidate(null, e.link("contactId"), name, null);
    }

    // ---- adding

    private UUID learning(UUID course, Who who) {
        var row = db.fetchOne("SELECT id FROM learning.enrolment WHERE course_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL AND user_id IS NOT DISTINCT FROM ?::uuid AND contact_id IS NOT DISTINCT FROM ?::uuid LIMIT 1", course, who.user(), who.contact());
        return row == null ? null : row.get(0, UUID.class);
    }

    Added add(UUID course, Ask ask) {
        Actor.current().require(ENROLMENT + ".create");
        access.edit(COURSE, course);
        if (ask.dueOn() != null && ask.dueOn().isBefore(companies.get().today())) throw Problem.invalidField("dueOn", "This day has already passed.");
        lockLive(course);
        int added = 0;
        var skipped = new ArrayList<Candidate>();
        for (var c : candidates(course, ask)) {
            if (c.problem() != null) {
                skipped.add(c);
                continue;
            }
            add(course, c.who(), c.name(), ask.how(), ask.dueOn(), true);
            added++;
        }
        return new Added(added, skipped);
    }

    /** One at a time for each course, so nobody is added twice by two clicks. */
    private void lockLive(UUID course) {
        var row = db.fetchOne("SELECT state FROM learning.course WHERE id = ?::uuid AND archived_at IS NULL FOR UPDATE", course);
        if (row == null) throw Problem.notFound();
        if (!row.get(0).equals("LIVE")) throw Problem.conflict(row.get(0).equals("DRAFT") ? "Publish this course first." : "This course is closed for new learners.");
    }

    /** Somebody adds themselves. @return the enrolment they have now, also when they had one already */
    UUID join(UUID course, Who who, String name, String how) { return join(course, who, name, how, null); }

    UUID join(UUID course, Who who, String name, String how, LocalDate due) {
        lockLive(course);
        var now = learning(course, who);
        return now != null ? now : add(course, who, name, how, due, true);
    }

    /** For somebody who paid. The email about it is left to the caller. */
    UUID bought(UUID course, Who who, String name) {
        lockLive(course);
        return add(course, who, name, "BOUGHT", null, false);
    }

    private UUID add(UUID course, Who who, String name, String how, LocalDate due, boolean tell) {
        return add(course, courses.newest(course).id(), who, name, how, due, tell);
    }

    /** The caller holds the course lock and has chosen the version that the requirement relies on. */
    UUID required(UUID course, UUID version, Candidate person, LocalDate due) {
        var current = db.fetchOne("""
                SELECT id FROM learning.enrolment WHERE course_id = ?::uuid AND version_id = ?::uuid AND user_id = ?::uuid
                  AND state = 'ACTIVE' AND archived_at IS NULL ORDER BY id LIMIT 1 FOR UPDATE
                """, course, version, person.user());
        if (current == null) return add(course, version, person.who(), person.name(), "REQUIRED", due, true);
        var id = current.get(0, UUID.class);
        db.execute("UPDATE learning.enrolment SET due_on = ?::date WHERE id = ?::uuid AND (due_on IS NULL OR due_on > ?::date)", due, id, due);
        return id;
    }

    private UUID add(UUID course, UUID version, Who who, String name, String how, LocalDate due, boolean tell) {
        var c = db.fetchSingle("SELECT name, days_to_finish, owner_id FROM learning.course WHERE id = ?::uuid", course);
        var id = db.fetchSingle("""
                INSERT INTO learning.enrolment (company_id, name, course_id, version_id, user_id, contact_id, learner, how, due_on, owner_id, created_by)
                VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?::date, ?::uuid, ?::uuid) RETURNING id""", Actor.current().requireCompany(), name + ", " + c.get(0, String.class), course, version, who.user(), who.contact(), name, how,
                due != null ? due : c.get(1) == null ? null : companies.get().today().plusDays(c.get(1, Integer.class)), c.get(2, UUID.class), Actor.current().userId()).get(0, UUID.class);
        history.add(ENROLMENT, id, "created");
        events.publishEvent(new RecordChanged(ENROLMENT, id, "created"));
        if (tell) messages.enrolled(progress.get(id));
        return id;
    }

    // ---- changing

    void check(Draft d) {
        if (d.isNew() || java.util.Objects.equals(d.before().get("dueOn"), d.get("dueOn")) || d.get("dueOn") == null) return;
        if (d.date("dueOn").isBefore(companies.get().today())) d.problem("dueOn", "This day has already passed.");
    }

    void stop(Rec e) {
        progress.lock(e.id());
        // Their places go to somebody else.
        db.execute("""
                WITH freed AS (DELETE FROM learning.session_place p USING learning.session s WHERE s.id = p.session_id AND p.enrolment_id = ?::uuid AND p.state = 'BOOKED' AND s.starts_at > now() RETURNING p.session_id)
                UPDATE learning.session SET taken = taken - 1 WHERE id IN (SELECT session_id FROM freed)""", e.id());
        records.getObject().set(ENROLMENT, e.id(), Map.of("state", "STOPPED"), "stopped");
    }

    void again(Rec e) {
        db.fetch("SELECT 1 FROM learning.course WHERE id = ?::uuid FOR UPDATE", e.link("courseId"));
        if (learning(e.link("courseId"), new Who(e.link("userId"), e.link("contactId"))) != null) throw Problem.conflict("This person is learning in this course again already.");
        records.getObject().set(ENROLMENT, e.id(), Map.of("state", "ACTIVE"), "started again");
        progress.recount(e.id());
    }

    void move(UUID enrolment) {
        var stays = move(progress.lock(enrolment));
        if (stays != null) throw Problem.conflict(stays);
    }

    /** Everybody who is still learning in an older version. Whoever has finished stays with the version they finished. */
    Moved moveAll(UUID course) {
        access.edit(COURSE, course);
        Actor.current().require(ENROLMENT + ".edit");
        int moved = 0;
        var stayed = new ArrayList<String>();
        for (var id : db.fetch("SELECT e.id FROM learning.enrolment e JOIN learning.course c ON c.id = e.course_id JOIN learning.course_version v ON v.id = e.version_id WHERE e.course_id = ?::uuid AND e.state = 'ACTIVE' AND e.archived_at IS NULL AND v.number < c.live_number ORDER BY e.id", course).getValues(0, UUID.class)) {
            var e = progress.lock(id);
            var stays = move(e);
            if (stays == null) moved++;
            else stayed.add(e.learner() + ": " + stays);
        }
        return new Moved(moved, stayed);
    }

    /** Lessons that are in both versions stay done. @return why somebody stays, or null when they were moved */
    private String move(Enrolment e) {
        if (!e.active()) return "Only somebody who is still learning can be moved.";
        var from = courses.version(e.version());
        var to = courses.newest(e.course());
        if (from.number() == to.number()) return "This is the newest version already.";
        if (db.fetchOne("SELECT 1 FROM learning.requirement_person WHERE enrolment_id = ?::uuid LIMIT 1", e.id()) != null)
            return "This enrolment belongs to a published requirement. Issue the new version separately.";
        if (db.fetchOne("SELECT 1 FROM learning.attempt WHERE enrolment_id = ?::uuid AND state = 'OPEN' LIMIT 1", e.id()) != null) return "A quiz is open right now. Try again when it is submitted.";
        db.execute("UPDATE learning.enrolment SET version_id = ?::uuid, updated_at = now() WHERE id = ?::uuid", to.id(), e.id());
        history.add(ENROLMENT, e.id(), "moved to version " + to.number(), Map.of("Version", new History.Change(from.number(), to.number())));
        progress.recount(e.id());
        return null;
    }

    /** One more try at a quiz for somebody who has none left. */
    void extra(UUID enrolment, UUID lesson) {
        access.edit(ENROLMENT, enrolment);
        var e = progress.lock(enrolment);
        if (!e.active()) throw Problem.conflict("Only somebody who is still learning can get another attempt.");
        var quiz = courses.version(e.version()).content().lesson(lesson);
        if (quiz.quiz() == null) throw Problem.notFound();
        if (quiz.quiz().attempts() == null) throw Problem.conflict("This quiz has no limit.");
        db.execute("UPDATE learning.enrolment SET extra = jsonb_set(extra, ARRAY[?::text], to_jsonb(coalesce((extra ->> ?::text)::int, 0) + 1)) WHERE id = ?::uuid", lesson, lesson, enrolment);
        history.add(ENROLMENT, enrolment, "another attempt given for " + quiz.title());
    }

    /** @param note what still has to be better, needed when it was not right */
    record Signed(boolean passed, String note) {}

    /** Somebody else watched the learner do it. */
    void sign(UUID enrolment, UUID lesson, Signed wish) {
        access.edit(ENROLMENT, enrolment);
        var e = progress.lock(enrolment);
        if (!e.active()) throw Problem.conflict("Only somebody who is still learning can be checked.");
        if (com.modulyard.platform.Actor.current().userId().equals(e.who().user())) throw Problem.notAllowed("Nobody can sign their own check.");
        var version = courses.version(e.version());
        var check = version.content().lesson(lesson);
        if (!check.kind().equals("PRACTICE")) throw Problem.notFound();
        var step = progress.standing(e, version).step(lesson);
        if (step.state().equals("DONE")) throw Problem.conflict("This was signed already.");
        if (step.locked() != null) throw Problem.conflict(step.locked());
        var note = wish.note() == null || wish.note().isBlank() ? null : wish.note().strip();
        if (!wish.passed() && note == null) throw Problem.invalidField("note", "Say what still has to be better.");
        if (note != null && note.length() > 2000) throw Problem.invalidField("note", "Use at most 2,000 characters.");
        db.execute("INSERT INTO learning.practice (company_id, enrolment_id, lesson, passed, note, signed_by) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?, ?, ?::uuid)", enrolment, lesson, wish.passed(), note, com.modulyard.platform.Actor.current().userId());
        history.add(ENROLMENT, enrolment, (wish.passed() ? "signed: " : "checked, not right yet: ") + check.title());
        if (wish.passed()) progress.done(e, lesson);
    }
}
