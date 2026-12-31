package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Published role audiences and the evidence tied to their original enrolments. */
@RestController
@RequestMapping("/api/m/learning")
class Requirements {
    static final String VIEW = "learning.requirements.view";
    static final String ISSUE = "learning.requirements.issue";
    static final String EXEMPT = "learning.requirements.exempt";

    record Role(UUID id, String name) {}
    record Id(UUID id) {}
    record Publish(UUID role, int version, LocalDate due, Integer renewDays) {}
    record Exemption(String reason) {}
    record Published(UUID id, String role, int version, LocalDate issued, LocalDate due, Integer renewDays,
                     int outstanding, int complete, int exempt) {}
    record Register(List<Role> roles, List<Published> issues) {}
    record Evidence(UUID user, String name, UUID enrolment, String state, LocalDate completed, LocalDate renewal,
                    String reason, String exemptBy, LocalDate exemptOn) {}
    record Mine(UUID issue, String course, int version, LocalDate due, UUID enrolment, String state, LocalDate renewal) {}

    private static final String STATUS = """
            CASE WHEN p.exempt_on IS NOT NULL THEN 'EXEMPT'
                 WHEN e.state = 'DONE' AND r.renew_days IS NOT NULL AND e.completed_on + r.renew_days <= ?::date THEN 'RENEWAL_DUE'
                 WHEN e.state = 'DONE' THEN 'COMPLETE'
                 WHEN r.due_on < ?::date THEN 'OVERDUE' ELSE 'OUTSTANDING' END
            """;

    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Enrolments enrolments;
    private final Access access;

    Requirements(DSLContext db, Company.Current companies, Records records, Enrolments enrolments, Access access) {
        this.db = db;
        this.companies = companies;
        this.records = records;
        this.enrolments = enrolments;
        this.access = access;
    }

    @GetMapping("/courses/{course}/requirements")
    @Transactional(readOnly = true)
    Register register(@PathVariable UUID course) {
        Actor.current().require(VIEW);
        access.see(COURSE, course);
        var roles = Actor.current().can(ISSUE) ? db.fetch("""
                SELECT id, name FROM platform.role WHERE company_id = platform.current_company() ORDER BY name, id
                """).map(r -> new Role(r.get(0, UUID.class), r.get(1, String.class))) : List.<Role>of();
        var issues = db.fetch("""
                SELECT r.id, r.role_name, v.number, r.issued_on, r.due_on, r.renew_days,
                       count(*) FILTER (WHERE e.state <> 'DONE' AND p.exempt_on IS NULL)::int,
                       count(*) FILTER (WHERE e.state = 'DONE' AND p.exempt_on IS NULL)::int,
                       count(*) FILTER (WHERE p.exempt_on IS NOT NULL)::int
                  FROM learning.requirement r JOIN learning.course_version v ON v.id = r.version_id
                  LEFT JOIN learning.requirement_person p ON p.requirement_id = r.id LEFT JOIN learning.enrolment e ON e.id = p.enrolment_id
                 WHERE r.course_id = ?::uuid GROUP BY r.id, v.number ORDER BY r.issued_on DESC, r.id DESC
                """, course).map(r -> new Published(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class),
                r.get(3, LocalDate.class), r.get(4, LocalDate.class), r.get(5, Integer.class), r.get(6, Integer.class),
                r.get(7, Integer.class), r.get(8, Integer.class)));
        return new Register(roles, issues);
    }

    @PostMapping("/courses/{course}/requirements")
    @Transactional
    Id publish(@PathVariable UUID course, @RequestBody Publish ask) {
        Actor.current().require(ISSUE);
        Actor.current().require(ENROLMENT + ".create");
        access.edit(COURSE, course);
        var c = records.lock(COURSE, course);
        if (!c.is("state", "LIVE")) throw Problem.conflict("Publish the course before issuing its requirement.");
        var version = db.fetchOne("SELECT id FROM learning.course_version WHERE course_id = ?::uuid AND number = ?", course, ask.version());
        if (version == null) throw Problem.invalidField("version", "Choose a published course version.");
        var versionId = version.get(0, UUID.class);
        var existing = db.fetchOne("""
                SELECT id, renew_days FROM learning.requirement
                 WHERE course_id = ?::uuid AND version_id = ?::uuid AND role_id = ?::uuid AND due_on = ?::date
                """, course, versionId, ask.role(), ask.due());
        if (existing != null) {
            if (!Objects.equals(existing.get(1, Integer.class), ask.renewDays()))
                throw Problem.conflict("A requirement with that version, role and deadline was already issued.");
            return new Id(existing.get(0, UUID.class));
        }
        var role = db.fetchOne("SELECT name FROM platform.role WHERE company_id = platform.current_company() AND id = ?::uuid", ask.role());
        if (role == null) throw Problem.invalidField("role", "Choose a role in this company.");
        var today = companies.get().today();
        if (ask.due() == null || ask.due().isBefore(today) || ask.due().isAfter(today.plusYears(10)))
            throw Problem.invalidField("due", "Choose a deadline from today within the next ten years.");
        if (ask.renewDays() != null && (ask.renewDays() < 1 || ask.renewDays() > 3650))
            throw Problem.invalidField("renewDays", "Enter a renewal interval between 1 and 3650 days.");
        var people = enrolments.role(ask.role());
        if (people.isEmpty() || people.size() > 5000) throw Problem.invalidField("role", "Choose a role with between 1 and 5000 active members.");
        var id = db.fetchSingle("""
                INSERT INTO learning.requirement (company_id, course_id, version_id, role_id, role_name, issued_on, due_on, renew_days, issued_by)
                VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?, ?::date, ?::date, ?, ?::uuid) RETURNING id
                """, course, versionId, ask.role(), role.get(0, String.class), today, ask.due(), ask.renewDays(), Actor.current().userId()).get(0, UUID.class);
        for (var person : people) {
            var enrolment = enrolments.required(course, versionId, person, ask.due());
            db.execute("""
                    INSERT INTO learning.requirement_person (company_id, requirement_id, user_id, enrolment_id)
                    VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid)
                    """, id, person.user(), enrolment);
        }
        return new Id(id);
    }

    @GetMapping("/courses/{course}/requirements/{issue}")
    @Transactional(readOnly = true)
    List<Evidence> evidence(@PathVariable UUID course, @PathVariable UUID issue) {
        Actor.current().require(VIEW);
        access.see(COURSE, course);
        findIssue(course, issue);
        var today = companies.get().today();
        return db.fetch("""
                SELECT p.user_id, e.learner, e.id, %s AS state, e.completed_on, e.completed_on + r.renew_days,
                       p.exempt_reason, a.name, p.exempt_on
                  FROM learning.requirement r JOIN learning.requirement_person p ON p.requirement_id = r.id
                  JOIN learning.enrolment e ON e.id = p.enrolment_id LEFT JOIN platform.app_user a ON a.id = p.exempt_by
                 WHERE r.id = ?::uuid ORDER BY e.learner, p.user_id
                """.formatted(STATUS), today, today, issue).map(r -> new Evidence(r.get(0, UUID.class), r.get(1, String.class),
                r.get(2, UUID.class), r.get(3, String.class), r.get(4, LocalDate.class), r.get(5, LocalDate.class),
                r.get(6, String.class), r.get(7, String.class), r.get(8, LocalDate.class)));
    }

    @PostMapping("/courses/{course}/requirements/{issue}/people/{person}/exempt")
    @Transactional
    void exempt(@PathVariable UUID course, @PathVariable UUID issue, @PathVariable UUID person, @RequestBody Exemption body) {
        Actor.current().require(EXEMPT);
        access.edit(COURSE, course);
        if (person.equals(Actor.current().userId())) throw Problem.notAllowed("Another trainer must approve your exemption.");
        findIssue(course, issue);
        if (body.reason() == null || body.reason().isBlank() || body.reason().strip().length() > 1000)
            throw Problem.invalidField("reason", "Enter a reason of up to 1000 characters.");
        var row = db.fetchOne("""
                SELECT p.exempt_reason, e.state FROM learning.requirement_person p
                  JOIN learning.enrolment e ON e.id = p.enrolment_id
                 WHERE p.requirement_id = ?::uuid AND p.user_id = ?::uuid FOR UPDATE OF p, e
                """, issue, person);
        if (row == null) throw Problem.notFound();
        var reason = body.reason().strip();
        if (reason.equals(row.get(0, String.class))) return;
        if (row.get(0) != null || "DONE".equals(row.get(1, String.class)))
            throw Problem.conflict("An exemption or completion was already recorded for this requirement.");
        db.execute("""
                UPDATE learning.requirement_person SET exempt_reason = ?, exempt_by = ?::uuid, exempt_on = ?::date
                 WHERE requirement_id = ?::uuid AND user_id = ?::uuid
                """, reason, Actor.current().userId(), companies.get().today(), issue, person);
    }

    @GetMapping("/my/requirements")
    @Transactional(readOnly = true)
    List<Mine> mine() {
        Actor.current().require(LearningTypes.LEARN);
        var today = companies.get().today();
        return db.fetch("""
                SELECT r.id, c.name, v.number, r.due_on, e.id, %s AS state, e.completed_on + r.renew_days
                  FROM learning.requirement_person p JOIN learning.requirement r ON r.id = p.requirement_id
                  JOIN learning.enrolment e ON e.id = p.enrolment_id JOIN learning.course c ON c.id = r.course_id
                  JOIN learning.course_version v ON v.id = r.version_id
                 WHERE p.user_id = ?::uuid ORDER BY r.due_on DESC, r.id DESC
                """.formatted(STATUS), today, today, Actor.current().userId()).map(Requirements::mine);
    }

    private static Mine mine(Record r) {
        return new Mine(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, LocalDate.class),
                r.get(4, UUID.class), r.get(5, String.class), r.get(6, LocalDate.class));
    }

    private void findIssue(UUID course, UUID issue) {
        if (db.fetchOne("SELECT 1 FROM learning.requirement WHERE id = ?::uuid AND course_id = ?::uuid LIMIT 1", issue, course) == null) throw Problem.notFound();
    }
}
