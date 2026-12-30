package com.modulyard.manufacturing.internal;

import com.modulyard.platform.PieceWork;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The pay for bundles, for whoever makes the payslips. */
@Component
class PieceEarnings implements PieceWork {

    private final DSLContext db;

    PieceEarnings(DSLContext db) { this.db = db; }

    @Override public Map<UUID, BigDecimal> earned(LocalDate from, LocalDate to) {
        var all = new HashMap<UUID, BigDecimal>();
        for (var r : db.fetch("SELECT person_id, sum(pay) FROM manufacturing.bundle_work WHERE date BETWEEN ?::date AND ?::date GROUP BY person_id HAVING sum(pay) > 0", from, to)) all.put(r.get(0, UUID.class), r.get(1, BigDecimal.class));
        return all;
    }
}
