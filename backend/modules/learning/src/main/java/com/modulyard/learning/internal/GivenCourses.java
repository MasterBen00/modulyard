package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.*;

import com.modulyard.platform.Problem;
import com.modulyard.platform.Training;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Courses that another module gives to people, such as after a failed inspection. */
@Component
class GivenCourses implements Training {

    private final DSLContext db;
    private final Enrolments enrolments;

    GivenCourses(DSLContext db, Enrolments enrolments) {
        this.db = db;
        this.enrolments = enrolments;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public String problem(UUID course) {
        if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND 'learning' = ANY(modules_off) LIMIT 1") != null) return "Learning is switched off in this company.";
        var row = db.fetchOne("SELECT state FROM learning.course WHERE id = ?::uuid AND archived_at IS NULL", course);
        return row == null ? "Choose a course from the list." : switch (row.get(0, String.class)) { case "LIVE" -> null; case "DRAFT" -> "Publish this course first."; default -> "This course is closed for new learners."; };
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID give(UUID course, UUID user, LocalDate dueOn, UUID given) {
        if (given != null && db.fetchOne("SELECT 1 FROM learning.enrolment WHERE id = ?::uuid AND course_id = ?::uuid AND user_id = ?::uuid AND state <> 'STOPPED' LIMIT 1", given, course, user) != null) return given;
        var name = db.fetchOne("SELECT u.name FROM platform.app_user u JOIN platform.membership m ON m.user_id = u.id AND m.active WHERE u.id = ?::uuid AND m.company_id = platform.current_company()", user);
        if (name == null) throw Problem.invalid("Choose someone who works here.");
        return enrolments.join(course, new Progress.Who(user, null), name.get(0, String.class), "PERSON", dueOn);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean finished(UUID enrolment) { return db.fetchOne("SELECT 1 FROM learning.enrolment WHERE id = ?::uuid AND state = 'DONE' LIMIT 1", enrolment) != null; }
}
