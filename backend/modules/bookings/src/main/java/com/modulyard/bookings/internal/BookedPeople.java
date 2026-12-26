package com.modulyard.bookings.internal;

import com.modulyard.platform.Busy;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** People who have a booking or give a class have no time for a meeting. */
@Component
class BookedPeople implements Busy {

    private final DSLContext db;

    BookedPeople(DSLContext db) { this.db = db; }

    @Override
    public List<Span> between(Collection<UUID> people, OffsetDateTime from, OffsetDateTime to) {
        return db.resultQuery("SELECT r.user_id, t.starts_at, t.ends_at FROM bookings.taken t JOIN bookings.resource r ON r.id = t.resource_id WHERE r.user_id = ANY(?::uuid[]) AND t.starts_at < ?::timestamptz AND t.ends_at > ?::timestamptz", (Object) people.toArray(UUID[]::new), to, from)
                .fetch(r -> new Span(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, OffsetDateTime.class)));
    }
}
