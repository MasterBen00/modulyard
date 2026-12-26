package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SkillBook;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Courses that teach what somebody's position needs. Works with a module that keeps skills, and stays away without one. */
@RestController
class SkillGaps {

    /** @param state empty when the person never took it, or ACTIVE while they learn */
    record Way(UUID course, String name, int level, String state) {}
    record Gap(UUID user, String person, String position, UUID skill, String skillName, Integer level, int needed, List<Way> courses) {}
    /** @param on whether skills are kept at all */
    record Gaps(boolean on, List<Gap> gaps) {}

    private final DSLContext db;
    private final ObjectProvider<SkillBook> books;
    private final Company.Current companies;

    SkillGaps(DSLContext db, ObjectProvider<SkillBook> books, Company.Current companies) {
        this.db = db;
        this.books = books;
        this.companies = companies;
    }

    /** The field on a course, or null. */
    static Field teaches(ObjectProvider<SkillBook> books) {
        var book = books.getIfAvailable();
        return book == null ? null : Field.lines("teaches", "Skills after this course", "learning.course_skill", Field.link("skillId", "Skill", book.type()).asRequired(), Field.of("level", "Level, 1 to 5", Kind.WHOLE_NUMBER).startingWith("3").asRequired());
    }

    static void check(Draft d) {
        var seen = new HashSet<Object>();
        var lines = d.lines("teaches");
        for (int i = 0; lines != null && i < lines.size(); i++) {
            if (lines.get(i).get("level") instanceof Number n && (n.intValue() < 1 || n.intValue() > 5)) d.problem("teaches." + i + ".level", "Enter 1 to 5.");
            if (lines.get(i).get("skillId") != null && !seen.add(lines.get(i).get("skillId"))) d.problem("teaches." + i + ".skillId", "This is here twice.");
        }
    }

    void finished(UUID course, String name, UUID user, LocalDate on) {
        var book = books.getIfAvailable();
        if (book == null || user == null) return;
        for (var s : db.fetch("SELECT skill_id, level FROM learning.course_skill WHERE parent_id = ?::uuid ORDER BY position", course)) book.learned(user, s.get(0, UUID.class), s.get(1, Integer.class), on, "Course " + name);
    }

    @GetMapping("/api/m/learning/skill-gaps")
    @Transactional(readOnly = true)
    public Gaps gaps() {
        // Who misses what is about people, so it takes the right to see how all learners do.
        Actor.current().require(LearningTypes.REPORTS);
        Actor.current().require(ENROLMENT + ".create");
        Actor.current().require(COURSE + ".view");
        var book = books.getIfAvailable();
        if (book == null) return new Gaps(false, List.of());
        return new Gaps(true, book.gaps(companies.get().today()).stream().map(g -> new Gap(g.user(), g.person(), g.position(), g.skill(), g.skillName(), g.level(), g.needed(), db.resultQuery("""
                SELECT c.id, c.name, s.level, (SELECT max(e.state) FROM learning.enrolment e WHERE e.course_id = c.id AND e.user_id = ?::uuid AND e.state = 'ACTIVE' AND e.archived_at IS NULL) FROM learning.course_skill s JOIN learning.course c ON c.id = s.parent_id
                 WHERE s.skill_id = ?::uuid AND s.level > ? AND c.state = 'LIVE' AND c.archived_at IS NULL ORDER BY s.level < ?, s.level, c.name, c.id""", g.user(), g.skill(), g.level() == null ? 0 : g.level(), g.needed())
                .fetch(r -> new Way(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, String.class))))).toList());
    }
}
