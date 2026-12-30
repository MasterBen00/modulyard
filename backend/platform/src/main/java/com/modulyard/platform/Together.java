package com.modulyard.platform;

import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;

/** Comments and tasks on any record, for modules that add them for somebody. Each stops with "not found" when the person may not see the record. */
public interface Together {

    void comment(String recordType, UUID recordId, String text, Collection<UUID> mentions);

    /** @param assignee who does it, or null for the person themselves; @param dueOn may be null */
    void task(String recordType, UUID recordId, String title, UUID assignee, LocalDate dueOn);

    /** Adds the task once while a follow-up with this key is open. */
    void followUp(String recordType, UUID recordId, String key, String title, UUID assignee, LocalDate dueOn);
}
