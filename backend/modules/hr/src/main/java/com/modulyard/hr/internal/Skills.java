package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.EMPLOYEE;
import static com.modulyard.hr.Hr.SKILL;
import static com.modulyard.hr.Hr.SKILL_HELD;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.reports.Report;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What people can do, and what their position needs. */
@Configuration
class Skills {

    static final Field LEVEL = Field.of("level", "Level, 1 to 5", Kind.WHOLE_NUMBER).startingWith("3").asRequired();

    private final DSLContext db;

    Skills(DSLContext db) { this.db = db; }

    @Bean
    RecordType hrSkill() {
        return RecordType.forSetUp(SKILL, "Skill", "Skills", "hr.skill", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("months", "Proof holds for months. Empty: for good", Kind.WHOLE_NUMBER), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> Planning.between(d, "months", 1, 600));
    }

    @Bean
    RecordType hrSkillHeld(People people, Company.Current companies) {
        return new RecordType(SKILL_HELD, "Skill of a person", "Skills of people", "hr.skill_held", "name", Field.text("name", "Name").asReadOnly().searchable().hiddenInList(), Field.link("employeeId", "Employee", EMPLOYEE).asRequired(), Field.link("skillId", "Skill", SKILL).asRequired(), LEVEL,
                Field.of("checkedOn", "Checked on", Kind.DATE).startingWith("TODAY"), Field.of("expiresOn", "Holds until", Kind.DATE), Field.of("remindDays", "Remind days before", Kind.WHOLE_NUMBER).startingWith("30").hiddenInList(),
                Field.text("proof", "Certificate number or other proof").searchable().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("expiresOn").beforeSave(d -> check(d, people, companies));
    }

    private void check(Draft d, People people, Company.Current companies) {
        d.setIfEmpty("remindDays", 30);
        d.setIfEmpty("checkedOn", companies.get().today());
        Planning.between(d, "remindDays", 0, 365);
        Planning.between(d, "level", 1, 5);
        if (d.get("employeeId") == null || d.get("skillId") == null) return;
        var person = people.get(d.link("employeeId"));
        d.set("ownerId", person.userId());
        var skill = db.fetchSingle("SELECT name, months FROM hr.skill WHERE id = ?::uuid", d.get("skillId"));
        d.set("name", skill.get(0) + ", " + person.name());
        // Checked again without a new last day: it holds as long as this skill usually does.
        boolean again = d.isNew() || (!d.date("checkedOn").equals(d.before().date("checkedOn")) && java.util.Objects.equals(d.get("expiresOn"), d.before().get("expiresOn")));
        if (skill.get(1) != null && again && (d.get("expiresOn") == null || !d.isNew())) d.set("expiresOn", d.date("checkedOn").plusMonths(skill.get(1, Integer.class)));
        if (d.date("expiresOn") != null && d.date("expiresOn").isBefore(d.date("checkedOn"))) d.problem("expiresOn", "This is before it was checked.");
        if (db.fetchOne("SELECT 1 FROM hr.skill_held WHERE archived_at IS NULL AND employee_id = ?::uuid AND skill_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.get("employeeId"), d.get("skillId"), d.isNew() ? null : d.before().id()) != null)
            d.problem("skillId", "This person has it already. Change that one.");
    }

    @Bean
    Report hrSkillGaps() {
        return new Report("hr.skill_gaps", "Skills that are missing", "What positions need, and the people in them who do not have it, have too low a level, or whose proof ran out.", HrTypes.REPORTS,
                List.of(Field.of("on", "On", Kind.DATE), Field.link("department", "Department", "organisation.department")), a -> {
            var on = a.date("on");
            var sheet = sheet(text("Employee"), text("Position"), text("Skill"), text("Needed"), text("Now"), date("Proof held until"));
            for (var r : db.fetch("""
                    SELECT e.id, e.name, p.name, s.name, n.level, h.level, h.expires_on FROM hr.employee e JOIN hr.position p ON p.id = e.position_id JOIN hr.position_skill n ON n.parent_id = p.id JOIN hr.skill s ON s.id = n.skill_id
                      LEFT JOIN hr.skill_held h ON h.employee_id = e.id AND h.skill_id = s.id AND h.archived_at IS NULL
                     WHERE e.archived_at IS NULL AND e.joined_on <= ?::date AND coalesce(e.left_on >= ?::date, true) AND (?::uuid IS NULL OR e.department_id = ?::uuid)
                       AND (h.id IS NULL OR h.level < n.level OR h.expires_on < ?::date) ORDER BY e.name, s.name""", on, on, a.link("department"), a.link("department"), on))
                sheet.row(0, "/r/" + EMPLOYEE + "/" + r.get(0, UUID.class), Arrays.asList(r.get(1), r.get(2), r.get(3), "Level " + r.get(4), r.get(5) == null ? "Does not have it" : "Level " + r.get(5), r.get(6, java.time.LocalDate.class)));
            return sheet.note("Set what a position needs on the position itself.").done();
        });
    }
}
