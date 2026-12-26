package com.modulyard.platform;

import java.time.LocalDate;
import java.util.UUID;

/** Gives courses to people. There only when the learning module is in the app. Checks no permission. Runs in the transaction of the caller. */
public interface Training {

    /** The record type of a course. */
    String COURSE = "learning.course";
    /** Who may give a course to somebody. */
    String MAY_GIVE = "learning.enrolment.create";

    /** Why nobody can start this course now, or null. */
    String problem(UUID course);

    /**
     * Somebody who is taking the course already goes on with that.
     * @param given what an earlier call gave, or null. It stays when it is for the same course and person
     * @return the enrolment
     */
    UUID give(UUID course, UUID user, LocalDate dueOn, UUID given);

    boolean finished(UUID enrolment);
}
