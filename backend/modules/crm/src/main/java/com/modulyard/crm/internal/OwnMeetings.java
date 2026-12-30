package com.modulyard.crm.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.OwnTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Planned calls and meetings of one person, for their own calendar outside. */
@Component
class OwnMeetings implements OwnTime {

    private final DSLContext db;
    private final Company.Current companies;

    OwnMeetings(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Override public String permission() { return "crm.activity.view"; }

    @Override
    public List<Entry> of(UUID person, OffsetDateTime from, OffsetDateTime to) {
        return db.resultQuery("""
                SELECT * FROM (
                    SELECT 'activity ' || a.id, CASE a.kind WHEN 'CALL' THEN 'Call: ' ELSE '' END || a.name, (a.date + a.time::time) AT TIME ZONE ? AS starts, (a.date + a.time::time) AT TIME ZONE ? + coalesce(a.minutes, 30) * interval '1 minute' AS ends, '/r/crm.activity/' || a.id
                      FROM crm.activity a WHERE a.owner_id = ?::uuid AND a.archived_at IS NULL AND NOT a.done AND a.kind IN ('CALL', 'MEETING') AND a.time IS NOT NULL AND a.date BETWEEN ?::date - 1 AND ?::date + 1
                ) q WHERE ends > ?::timestamptz AND starts < ?::timestamptz ORDER BY starts, 1 LIMIT 1000""", companies.get().timeZone().getId(), companies.get().timeZone().getId(), person, from.toLocalDate(), to.toLocalDate(), from, to)
                .fetch(r -> new Entry(r.get(0, String.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, OffsetDateTime.class), r.get(4, String.class)));
    }
}
