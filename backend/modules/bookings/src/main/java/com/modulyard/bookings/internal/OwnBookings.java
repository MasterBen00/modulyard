package com.modulyard.bookings.internal;

import com.modulyard.platform.OwnTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The appointments and classes of one person, for their own calendar outside. Nothing about customers goes there. */
@Component
class OwnBookings implements OwnTime {

    private final DSLContext db;

    OwnBookings(DSLContext db) { this.db = db; }

    @Override public String permission() { return "bookings.booking.view"; }

    @Override
    public List<Entry> of(UUID person, OffsetDateTime from, OffsetDateTime to) {
        return db.resultQuery("""
                SELECT 'booking ' || b.id, v.name, b.starts_at, b.ends_at, '/r/bookings.booking/' || b.id FROM bookings.booking b JOIN bookings.service v ON v.id = b.service_id
                 WHERE b.session_id IS NULL AND b.state IN ('BOOKED', 'ARRIVED') AND b.archived_at IS NULL AND b.ends_at > ?::timestamptz AND b.starts_at < ?::timestamptz
                   AND EXISTS (SELECT 1 FROM bookings.booking_resource a JOIN bookings.resource r ON r.id = a.resource_id WHERE a.parent_id = b.id AND r.user_id = ?::uuid AND r.archived_at IS NULL)
                UNION ALL
                SELECT 'class ' || s.id, s.name, s.starts_at, s.ends_at, '/r/bookings.session/' || s.id FROM bookings.session s
                 WHERE s.state = 'PLANNED' AND s.archived_at IS NULL AND s.ends_at > ?::timestamptz AND s.starts_at < ?::timestamptz
                   AND EXISTS (SELECT 1 FROM bookings.session_resource a JOIN bookings.resource r ON r.id = a.resource_id WHERE a.parent_id = s.id AND r.user_id = ?::uuid AND r.archived_at IS NULL)
                ORDER BY 3, 1 LIMIT 1000""", from, to, person, from, to, person)
                .fetch(r -> new Entry(r.get(0, String.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, OffsetDateTime.class), r.get(4, String.class)));
    }
}
