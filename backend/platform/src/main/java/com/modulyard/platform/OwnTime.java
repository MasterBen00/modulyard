package com.modulyard.platform;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** What a person has to do at a certain time, for the calendar they use outside. Each module that has something gives one bean. Needs a transaction. */
public interface OwnTime {

    /** @param key stays the same when it moves, such as "booking 0198…"; @param title may be seen on their phone, so without names of customers unless the person's own work needs them */
    record Entry(String key, String title, OffsetDateTime from, OffsetDateTime to, String path) {}

    /** What the person must be allowed to see for this. */
    String permission();

    List<Entry> of(UUID person, OffsetDateTime from, OffsetDateTime to);
}
