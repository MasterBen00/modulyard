package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.SKILL;
import static com.modulyard.hr.Hr.SKILL_HELD;

import com.modulyard.platform.Actor;
import com.modulyard.platform.SkillBook;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;

@Service
class LearnedSkills implements SkillBook {

    private final DSLContext db;
    private final org.springframework.beans.factory.ObjectProvider<Records> records;

    LearnedSkills(DSLContext db, org.springframework.beans.factory.ObjectProvider<Records> records) {
        this.db = db;
        this.records = records;
    }

    @Override
    public String type() { return SKILL; }

    @Override
    public List<Gap> gaps(LocalDate on) {
        return db.resultQuery("""
                SELECT e.user_id, e.name, p.name, s.id, s.name, CASE WHEN h.expires_on < ?::date THEN NULL ELSE h.level END, n.level FROM hr.employee e JOIN hr.position p ON p.id = e.position_id JOIN hr.position_skill n ON n.parent_id = p.id JOIN hr.skill s ON s.id = n.skill_id
                  LEFT JOIN hr.skill_held h ON h.employee_id = e.id AND h.skill_id = s.id AND h.archived_at IS NULL
                 WHERE e.user_id IS NOT NULL AND e.archived_at IS NULL AND e.joined_on <= ?::date AND coalesce(e.left_on >= ?::date, true) AND (h.id IS NULL OR h.level < n.level OR h.expires_on < ?::date) ORDER BY e.name, s.name, e.id""", on, on, on, on)
                .fetch(r -> new Gap(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, Integer.class)));
    }

    @Override
    public void learned(UUID user, UUID skill, int level, LocalDate on, String proof) {
        var person = db.fetchOne("SELECT id FROM hr.employee WHERE user_id = ?::uuid AND archived_at IS NULL", user);
        if (person == null || db.fetchOne("SELECT 1 FROM hr.skill WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", skill) == null) return;
        var held = db.fetchOne("SELECT id, level FROM hr.skill_held WHERE employee_id = ?::uuid AND skill_id = ?::uuid AND archived_at IS NULL", person.get(0), skill);
        Actor.withModuleRights(() -> {
            var values = new HashMap<String, Object>(Map.of("checkedOn", on, "proof", proof));
            if (held == null) {
                values.putAll(Map.of("employeeId", person.get(0), "skillId", skill, "level", level));
                return records.getObject().make(SKILL_HELD, values);
            }
            // A course for beginners is no fresh proof of what an expert can do.
            if (level < held.get(1, Integer.class)) return null;
            values.put("level", level);
            records.getObject().set(SKILL_HELD, held.get(0, UUID.class), values, "learned in a course");
            return null;
        });
    }
}
