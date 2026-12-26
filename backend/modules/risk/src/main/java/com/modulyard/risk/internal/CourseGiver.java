package com.modulyard.risk.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Training;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The course somebody has to take before their action counts as done. Without the learning module there are none. */
@Component
class CourseGiver {

    private final DSLContext db;
    private final ObjectProvider<Training> training;

    CourseGiver(DSLContext db, ObjectProvider<Training> training) {
        this.db = db;
        this.training = training;
    }

    private Training here() { return training.getIfAvailable(); }

    UUID of(Draft d) { return here() == null ? null : d.link("courseId"); }

    void check(Draft d) {
        var course = of(d);
        if (course == null || d.before() != null && Objects.equals(course, d.before().get("courseId"))) return;
        if (!Actor.current().can(Training.MAY_GIVE)) d.problem("courseId", "Your role cannot give courses to people.");
        else if (here().problem(course) != null) d.problem("courseId", here().problem(course));
    }

    /** The course, or null when nobody can start it now. */
    UUID open(UUID course) { return course == null || here() == null || here().problem(course) != null ? null : course; }

    private UUID given(Rec action) { return db.fetchSingle("SELECT enrolment_id FROM risk.action WHERE id = ?::uuid", action.id()).get(0, UUID.class); }

    /** Gives the course of an open action to the person who does it. Saving again changes nothing. */
    void give(Rec action) {
        if (here() == null) return;
        var before = given(action);
        var course = action.link("courseId");
        var now = course == null ? null : before == null && open(course) == null ? null : here().give(course, action.link("assigneeId"), action.date("dueOn"), before);
        if (!Objects.equals(before, now)) db.execute("UPDATE risk.action SET enrolment_id = ?::uuid WHERE id = ?::uuid", now, action.id());
    }

    /** Whether the course of this action is still to be finished. */
    boolean waiting(Rec action) {
        if (here() == null || action.get("courseId") == null) return false;
        var given = given(action);
        return given != null && !here().finished(given);
    }
}
