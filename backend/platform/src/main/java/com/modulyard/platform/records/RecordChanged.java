package com.modulyard.platform.records;

import java.util.UUID;

/**
 * Sent after any record was added, changed, archived or restored. Listen with {@code @EventListener} to react in the same
 * transaction, so a Problem thrown there stops the change too.
 *
 * @param action the text shown in the record's history, such as "created", "changed" or "posted"
 */
public record RecordChanged(String type, UUID id, String action) {

    public boolean created() {
        return action.equals("created");
    }
}
