package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;

import com.modulyard.learning.internal.Enrolments.Candidate;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Gives courses by themselves: to people who are new or got another role, and again before a certificate ends. */
@Component
class Rules {

    static final String RULE = "learning.rule", PATH = "learning.path";

    private final DSLContext db;
    private final Company.Current companies;
    private final Enrolments enrolments;
    private final Access access;
    private final ObjectProvider<Records> records;

    Rules(DSLContext db, Company.Current companies, Enrolments enrolments, Access access, ObjectProvider<Records> records) {
        this.db = db;
        this.companies = companies;
        this.enrolments = enrolments;
        this.access = access;
        this.records = records;
    }

    void check(Draft d) {
        var who = d.text("who");
        if ((d.link("courseId") == null) == (d.link("pathId") == null)) d.problem("courseId", "Choose a course or a learning path, one of them.");
        else if (d.link("courseId") != null) access.edit(COURSE, d.link("courseId"));
        else for (var course : courses(d.link("pathId"))) access.edit(COURSE, course);
        if (d.get("renewBefore") == null) d.set("renewBefore", 30);
        for (var one : new String[][] {{"ROLE", "roleId", "Choose a role."}, {"DEPARTMENT", "departmentId", "Choose a department."}, {"POSITION", "position", "Write the position."}}) {
            if (!one[0].equals(who)) d.set(one[1], null);
            else if (d.get(one[1]) == null) d.problem(one[1], one[2]);
        }
        boolean hr = "DEPARTMENT".equals(who) || "POSITION".equals(who);
        // The rule runs with every right, so whoever writes it must be allowed to see these people.
        if (hr && !enrolments.hr()) d.problem("who", "This works only with the HR module, for people who may see employees.");
        else if ("POSITION".equals(who) && d.text("position") != null && position(d.text("position")) == null) d.problem("position", "There is no such position in HR.");
    }

    void checkPath(Draft d) {
        var seen = new java.util.HashSet<Object>();
        var lines = d.lines("courses");
        if (lines.isEmpty()) d.problem("courses", "Add the courses in the order people take them.");
        for (int i = 0; i < lines.size(); i++) if (lines.get(i).get("courseId") != null && !seen.add(String.valueOf(lines.get(i).get("courseId")))) d.problem("courses." + i + ".courseId", "This course is there twice.");
    }

    private List<UUID> courses(UUID path) { return db.fetch("SELECT course_id FROM learning.path_course WHERE parent_id = ?::uuid ORDER BY position", path).getValues(0, UUID.class); }

    private boolean open(UUID course) { return db.fetchOne("SELECT 1 FROM learning.course WHERE id = ?::uuid AND state = 'LIVE' AND archived_at IS NULL LIMIT 1", course) != null; }

    private UUID position(String name) {
        return records.getObject().find("hr.position", Records.Query.all().where("name", "is", name.strip())).rows().stream().findFirst().map(Rec::id).orElse(null);
    }

    /** Every morning, as the system. */
    void morning() {
        if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND 'learning' = ANY(modules_off) LIMIT 1") != null) return;
        for (var id : db.fetch("""
                SELECT r.id FROM learning.rule r LEFT JOIN learning.course c ON c.id = r.course_id LEFT JOIN learning.path p ON p.id = r.path_id
                 WHERE r.active AND r.archived_at IS NULL AND (c.state = 'LIVE' AND c.archived_at IS NULL OR p.id IS NOT NULL AND p.archived_at IS NULL) ORDER BY r.course_id, r.id""").getValues(0, UUID.class))
            run(records.getObject().get(RULE, id));
    }

    void now(Rec rule) {
        if (!open(rule.link("courseId") != null ? rule.link("courseId") : courses(rule.link("pathId")).getFirst())) throw Problem.conflict("This course is not open. Publish it first.");
        Actor.current().require(ENROLMENT + ".create");
        run(rule);
    }

    private void run(Rec rule) {
        var today = companies.get().today();
        // On a path the next course comes when the one before it is finished. One that is not open yet holds the people there.
        var steps = rule.link("courseId") != null ? List.of(rule.link("courseId")) : courses(rule.link("pathId"));
        for (var c : people(rule)) if (c.problem() == null) for (var course : steps) if (!give(rule, c, course, today)) break;
    }

    /** @return true when this person finished the course and nothing has to be done again */
    private boolean give(Rec rule, Candidate c, UUID course, LocalDate today) {
        var last = db.fetchOne("""
                SELECT e.state, (SELECT max(k.expires_on) FROM learning.certificate k WHERE k.course_id = e.course_id AND k.state = 'VALID' AND k.user_id IS NOT DISTINCT FROM e.user_id AND k.contact_id IS NOT DISTINCT FROM e.contact_id)
                  FROM learning.enrolment e WHERE e.course_id = ?::uuid AND e.user_id IS NOT DISTINCT FROM ?::uuid AND e.contact_id IS NOT DISTINCT FROM ?::uuid ORDER BY e.id DESC LIMIT 1""", course, c.user(), c.contact());
        LocalDate due = rule.get("days") == null ? null : today.plusDays(((Number) rule.get("days")).longValue());
        if (last != null) {
            // Somebody who was stopped stays stopped, and whoever finished comes back only when a certificate ends.
            var ends = last.get(1, LocalDate.class);
            if (!last.get(0).equals("DONE")) return false;
            if (ends == null || ends.isAfter(today.plusDays(((Number) rule.get("renewBefore")).longValue()))) return true;
            due = ends.isAfter(today) ? ends : due;
        }
        if (open(course)) enrolments.join(course, c.who(), c.name(), "RULE", due);
        return false;
    }

    private List<Candidate> people(Rec rule) {
        var since = rule.date("since");
        return switch (rule.text("who")) {
            case "DEPARTMENT" -> enrolments.hr() ? enrolments.employees("departmentId", rule.link("departmentId"), since) : List.of();
            case "POSITION" -> {
                var position = enrolments.hr() ? position(rule.text("position")) : null;
                yield position == null ? List.of() : enrolments.employees("positionId", position, since);
            }
            default -> db.fetch("""
                    SELECT u.id, u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND m.active AND (?::date IS NULL OR (m.created_at AT TIME ZONE ?)::date >= ?::date)
                       AND (?::uuid IS NULL OR EXISTS (SELECT 1 FROM platform.membership_role x WHERE x.membership_id = m.id AND x.role_id = ?::uuid)) ORDER BY u.id""", since, companies.get().timeZone().getId(), since, rule.link("roleId"), rule.link("roleId"))
                    .map(r -> new Candidate(r.get(0, UUID.class), null, r.get(1, String.class), null));
        };
    }
}
