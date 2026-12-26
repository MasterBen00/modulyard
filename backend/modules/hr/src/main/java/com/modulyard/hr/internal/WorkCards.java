package com.modulyard.hr.internal;

import com.modulyard.platform.StaffFacts;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Only what is on somebody's business card: no private phone, address or pay. */
@Component
class WorkCards implements StaffFacts {

    private final DSLContext db;

    WorkCards(DSLContext db) { this.db = db; }

    @Override
    public Map<UUID, Facts> all() {
        var found = new HashMap<UUID, Facts>();
        db.fetch("""
                SELECT e.user_id, p.name, d.name, b.name, e.work_phone, e.work_email FROM hr.employee e LEFT JOIN hr.position p ON p.id = e.position_id LEFT JOIN platform.department d ON d.id = e.department_id LEFT JOIN platform.branch b ON b.id = e.branch_id
                 WHERE e.user_id IS NOT NULL AND e.state = 'ACTIVE' AND e.archived_at IS NULL""")
                .forEach(r -> found.put(r.get(0, UUID.class), new Facts(r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class))));
        return found;
    }

    @Override
    public Map<UUID, Set<LocalDate>> away(LocalDate from, LocalDate to) {
        var found = new HashMap<UUID, Set<LocalDate>>();
        // A half day still leaves the other half for work.
        db.fetch("SELECT e.user_id, l.starts_on, l.ends_on, l.starts_midday, l.ends_midday FROM hr.leave_request l JOIN hr.employee e ON e.id = l.employee_id WHERE e.user_id IS NOT NULL AND e.archived_at IS NULL AND l.state = 'APPROVED' AND l.archived_at IS NULL AND l.starts_on <= ?::date AND l.ends_on >= ?::date", to, from).forEach(r -> {
            var first = r.get(3, Boolean.class) ? r.get(1, LocalDate.class).plusDays(1) : r.get(1, LocalDate.class);
            var last = r.get(4, Boolean.class) ? r.get(2, LocalDate.class).minusDays(1) : r.get(2, LocalDate.class);
            for (var day = first.isBefore(from) ? from : first; !day.isAfter(last) && !day.isAfter(to); day = day.plusDays(1)) found.computeIfAbsent(r.get(0, UUID.class), x -> new HashSet<>()).add(day);
        });
        return found;
    }

    @Override
    public Map<UUID, List<String>> skills(LocalDate day) {
        return db.fetch("SELECT e.user_id, s.name FROM hr.skill_held h JOIN hr.employee e ON e.id = h.employee_id JOIN hr.skill s ON s.id = h.skill_id WHERE e.user_id IS NOT NULL AND e.archived_at IS NULL AND h.archived_at IS NULL AND (h.expires_on IS NULL OR h.expires_on >= ?::date)", day)
                .intoGroups(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
    }
}
