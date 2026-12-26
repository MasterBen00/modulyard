package com.modulyard.platform;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** What people can do and what their work needs, for modules that help them learn it. Only there with a module that keeps skills. */
public interface SkillBook {

    /** @param level what they have now, or null without it or when the proof ran out; @param needed what their position needs */
    record Gap(UUID user, String person, String position, UUID skill, String skillName, Integer level, int needed) {}

    /** The record type of a skill. */
    String type();

    /** Only of people who can sign in. */
    List<Gap> gaps(LocalDate on);

    /** Never lowers a level. Does nothing for a user without a place in the book. */
    void learned(UUID user, UUID skill, int level, LocalDate on, String proof);
}
