package com.modulyard.bookings.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class StaffCalendar {
    record Feed(OffsetDateTime madeAt) {}
    record Address(String address) {}

    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'");
    private final DSLContext db;
    private final History history;
    private final String webUrl;

    StaffCalendar(DSLContext db, History history, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.history = history;
        this.webUrl = webUrl;
    }

    Feed mine() {
        var person = Actor.current();
        person.require("bookings.booking.view");
        var feed = db.fetchOne("SELECT made_at FROM bookings.calendar_feed WHERE user_id = ?::uuid", person.userId());
        return new Feed(feed == null ? null : feed.get(0, OffsetDateTime.class));
    }

    Address make() {
        var person = Actor.current();
        person.require("bookings.booking.view");
        var token = Tokens.make();
        db.execute("""
                INSERT INTO bookings.calendar_feed (company_id, user_id, token_hash)
                VALUES (?::uuid, ?::uuid, ?) ON CONFLICT (company_id, user_id)
                DO UPDATE SET token_hash = excluded.token_hash, made_at = now()""",
                person.requireCompany(), person.userId(), Tokens.hash(token));
        history.add("member", person.userId(), "made a booking calendar address");
        return new Address(webUrl + "/api/open/bookings/calendar/" + token + ".ics");
    }

    Feed revoke() {
        var person = Actor.current();
        person.requireCompany();
        if (db.execute("DELETE FROM bookings.calendar_feed WHERE user_id = ?::uuid", person.userId()) > 0)
            history.add("member", person.userId(), "removed the booking calendar address");
        return new Feed(null);
    }

    String file(String token) {
        var feed = db.fetchOne("""
                SELECT f.user_id FROM bookings.calendar_feed f
                 JOIN platform.membership m ON m.company_id = f.company_id AND m.user_id = f.user_id AND m.active
                 WHERE f.token_hash = ? AND EXISTS (
                    SELECT 1 FROM platform.membership_role x JOIN platform.role r ON r.id = x.role_id
                     WHERE x.membership_id = m.id AND (r.owner OR EXISTS (
                        SELECT 1 FROM platform.role_permission p WHERE p.role_id = r.id AND p.permission = 'bookings.booking.view'))
                 )""", Tokens.hash(token));
        if (feed == null) throw Problem.notFound();
        var person = feed.get(0, UUID.class);
        var out = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Modulyard//Bookings//EN\r\nCALSCALE:GREGORIAN\r\nX-WR-CALNAME:Modulyard bookings\r\n");
        // Use assigned resources, so another employee's appointment and all customer details stay in the app.
        db.resultQuery("""
                SELECT b.id, b.starts_at, b.ends_at, b.updated_at, b.version
                  FROM bookings.booking b
                 WHERE b.session_id IS NULL AND b.state IN ('BOOKED', 'ARRIVED', 'DONE') AND b.archived_at IS NULL
                   AND b.starts_at >= now() - interval '30 days' AND EXISTS (
                       SELECT 1 FROM bookings.booking_resource a JOIN bookings.resource r ON r.id = a.resource_id
                        WHERE a.parent_id = b.id AND r.user_id = ?::uuid AND r.archived_at IS NULL)
                UNION ALL
                SELECT s.id, s.starts_at, s.ends_at, s.updated_at, s.version
                  FROM bookings.session s
                 WHERE s.state = 'PLANNED' AND s.archived_at IS NULL AND s.starts_at >= now() - interval '30 days'
                   AND EXISTS (SELECT 1 FROM bookings.session_resource a JOIN bookings.resource r ON r.id = a.resource_id
                                WHERE a.parent_id = s.id AND r.user_id = ?::uuid AND r.archived_at IS NULL)
                ORDER BY 2, 1 LIMIT 3000
                """, person, person).forEach(r -> out.append("BEGIN:VEVENT\r\nUID:").append(r.get(0)).append("@modulyard\r\nDTSTART:")
                .append(stamp(r.get(1, OffsetDateTime.class))).append("\r\nDTEND:").append(stamp(r.get(2, OffsetDateTime.class)))
                .append("\r\nDTSTAMP:").append(stamp(r.get(3, OffsetDateTime.class))).append("\r\nSEQUENCE:").append(r.get(4))
                .append("\r\nSUMMARY:Appointment\r\nEND:VEVENT\r\n"));
        return out.append("END:VCALENDAR\r\n").toString();
    }

    private static String stamp(OffsetDateTime time) {
        return time.withOffsetSameInstant(ZoneOffset.UTC).format(UTC);
    }
}
