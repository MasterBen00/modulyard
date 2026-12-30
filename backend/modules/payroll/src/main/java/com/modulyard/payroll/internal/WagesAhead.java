package com.modulyard.payroll.internal;

import com.modulyard.hr.Hr;
import com.modulyard.platform.CashAhead;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Approved pay that is not paid yet, and after it the same amount again each month or week. */
@Component
class WagesAhead implements CashAhead {

    private final DSLContext db;

    WagesAhead(DSLContext db) { this.db = db; }

    @Override public String title() { return "Wages"; }
    @Override public String permission() { return Hr.SEE_SALARY; }

    @Override
    public List<Expected> until(LocalDate today, LocalDate last) {
        var found = new ArrayList<Expected>();
        for (var r : db.fetch("SELECT pay_on, net FROM payroll.run WHERE state = 'APPROVED' AND archived_at IS NULL AND pay_on <= ?::date", last)) add(found, r.get(0, LocalDate.class), r.get(1, BigDecimal.class), today);
        // The newest period of each kind says what the next ones will cost. Several runs of one period belong together.
        for (var r : db.fetch("""
                SELECT pays, max(pay_on), sum(net) FROM payroll.run r WHERE pays <> 'EXTRA' AND state IN ('APPROVED', 'PAID') AND archived_at IS NULL
                   AND ends_on = (SELECT max(ends_on) FROM payroll.run x WHERE x.pays = r.pays AND x.state IN ('APPROVED', 'PAID') AND x.archived_at IS NULL) GROUP BY pays""")) {
            var day = r.get(1, LocalDate.class);
            boolean month = r.get(0, String.class).equals("MONTH");
            for (int i = 1; ; i++) {
                var next = month ? day.plusMonths(i) : day.plusWeeks(i);
                if (next.isAfter(last)) break;
                // Older ones were paid outside the app, or nobody is paid any more.
                if (!next.isBefore(today)) add(found, next, r.get(2, BigDecimal.class), today);
            }
        }
        return found;
    }

    private static void add(List<Expected> found, LocalDate day, BigDecimal net, LocalDate today) { if (net.signum() > 0) found.add(new Expected(day.isBefore(today) ? today : day, net.negate())); }
}
