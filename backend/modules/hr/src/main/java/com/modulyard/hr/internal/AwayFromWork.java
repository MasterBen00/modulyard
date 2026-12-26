package com.modulyard.hr.internal;

import com.modulyard.platform.Busy;
import com.modulyard.platform.Company;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Approved leave and holidays. */
@Component
class AwayFromWork implements Busy {

    private final DSLContext db;
    private final Company.Current companies;

    AwayFromWork(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Override
    public List<Span> between(Collection<UUID> people, OffsetDateTime from, OffsetDateTime to) {
        var zone = companies.get().timeZone().getId();
        Object ids = people.toArray(UUID[]::new);
        return db.resultQuery("""
                SELECT * FROM (
                    SELECT e.user_id, (r.starts_on + CASE WHEN r.starts_midday THEN time '12:00' ELSE time '00:00' END) AT TIME ZONE ? AS a, (r.ends_on + CASE WHEN r.ends_midday THEN time '12:00' ELSE time '24:00' END) AT TIME ZONE ? AS b
                      FROM hr.leave_request r JOIN hr.employee e ON e.id = r.employee_id WHERE e.user_id = ANY(?::uuid[]) AND r.state = 'APPROVED' AND r.archived_at IS NULL
                    UNION ALL
                    SELECT e.user_id, h.date::timestamp AT TIME ZONE ?, (h.date + 1)::timestamp AT TIME ZONE ? FROM hr.holiday h JOIN hr.employee e ON h.branch_id IS NULL OR h.branch_id = e.branch_id WHERE e.user_id = ANY(?::uuid[]) AND h.archived_at IS NULL
                ) q WHERE a < ?::timestamptz AND b > ?::timestamptz""", zone, zone, ids, zone, zone, ids, to, from).fetch(r -> new Span(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, OffsetDateTime.class)));
    }
}
