package com.modulyard.hr.internal;

import com.modulyard.platform.Busy;
import com.modulyard.platform.Company;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Holidays of the branch where somebody works. */
@Component
class HolidaysOff implements Busy {

    private final DSLContext db;
    private final Company.Current companies;

    HolidaysOff(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    @Override public boolean general() { return true; }

    @Override
    public List<Span> between(Collection<UUID> people, OffsetDateTime from, OffsetDateTime to) {
        var zone = companies.get().timeZone().getId();
        return db.resultQuery("""
                SELECT * FROM (
                    SELECT e.user_id, h.date::timestamp AT TIME ZONE ? AS a, (h.date + 1)::timestamp AT TIME ZONE ? AS b FROM hr.holiday h JOIN hr.employee e ON h.branch_id IS NULL OR h.branch_id = e.branch_id
                     WHERE e.user_id = ANY(?::uuid[]) AND h.archived_at IS NULL
                ) q WHERE a < ?::timestamptz AND b > ?::timestamptz""", zone, zone, people.toArray(UUID[]::new), to, from).fetch(r -> new Span(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, OffsetDateTime.class)));
    }
}
