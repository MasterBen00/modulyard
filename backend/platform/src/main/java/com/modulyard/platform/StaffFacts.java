package com.modulyard.platform;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** What colleagues may know about each other, for the list of staff. A module that keeps staff supplies it. Never anything private. */
public interface StaffFacts {

    record Facts(String job, String team, String place, String phone, String email) {}

    /** By the person's login. */
    Map<UUID, Facts> all();

    /** The days somebody is on agreed leave. Never the reason. */
    default Map<UUID, Set<LocalDate>> away(LocalDate from, LocalDate to) { return Map.of(); }

    /** The names of the skills somebody has proof of on this day. Never how good they are. */
    default Map<UUID, List<String>> skills(LocalDate day) { return Map.of(); }
}
