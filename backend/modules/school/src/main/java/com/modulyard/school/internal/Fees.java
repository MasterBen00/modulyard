package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Puts the fees on the bill of each student, once for each month, term or year. */
@Component
class Fees {

    private final DSLContext db;
    private final RunningBills bills;
    private final Settings settings;
    private final ObjectProvider<Records> records;

    Fees(DSLContext db, RunningBills bills, Settings settings, ObjectProvider<Records> records, Company.Current companies) {
        this.db = db;
        this.bills = bills;
        this.settings = settings;
        this.records = records;
    }

    private record Due(String key, String text, LocalDate on) {}

    /** What is owed of one fee until today. */
    private List<Due> due(String every, String text, LocalDate first, LocalDate last, LocalDate from, LocalDate today, int day, UUID year, boolean firstYear) {
        var all = new ArrayList<Due>();
        var end = last.isBefore(today) ? last : today;
        switch (every) {
            case "MONTH" -> { for (var m = YearMonth.from(from); !m.atDay(1).isAfter(end); m = m.plusMonths(1)) { var on = m.atDay(day); if (on.isAfter(today)) break; if (on.isBefore(from)) on = from; if (!on.isAfter(today)) all.add(new Due(m.toString(), text + ", " + m.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)), on)); } }
            case "TERM" -> { for (var t : db.fetch("SELECT name, first_day, last_day FROM school.term WHERE parent_id = ?::uuid AND last_day >= ?::date AND first_day <= ?::date ORDER BY position", year, from, end)) all.add(new Due(t.get(1).toString(), text + ", " + t.get(0), t.get(1, LocalDate.class).isBefore(from) ? from : t.get(1, LocalDate.class))); }
            case "YEAR" -> { if (!from.isAfter(today)) all.add(new Due("year", text, from)); }
            default -> { if (firstYear && !from.isAfter(today)) all.add(new Due("once", text, from)); }
        }
        return all;
    }

    /** @return how many new charges there are. Nothing is charged twice, so it can run at any time. */
    int charge(UUID only, LocalDate today) {
        var s = settings.get();
        int n = 0;
        for (var e : db.fetch("""
                SELECT e.id, e.payer_id, e.fee_plan_id, e.starts_on, coalesce(e.ends_on, y.last_day), y.first_day, y.last_day, e.year_id, coalesce(e.percent, 0), e.percent_why,
                       NOT EXISTS (SELECT 1 FROM school.enrolment b JOIN school.year z ON z.id = b.year_id WHERE b.student_id = e.student_id AND b.archived_at IS NULL AND z.first_day < y.first_day),
                       (SELECT count(*) FROM school.enrolment o JOIN school.student a ON a.id = o.student_id WHERE o.payer_id = e.payer_id AND o.year_id = e.year_id AND o.state = 'ACTIVE' AND o.archived_at IS NULL AND (coalesce(a.born, 'infinity'), a.id) < (coalesce(s.born, 'infinity'), s.id))
                  FROM school.enrolment e JOIN school.student s ON s.id = e.student_id JOIN school.year y ON y.id = e.year_id
                 WHERE e.archived_at IS NULL AND e.payer_id IS NOT NULL AND e.fee_plan_id IS NOT NULL AND (?::uuid IS NULL AND e.state = 'ACTIVE' AND y.first_day <= ?::date AND y.last_day >= ?::date - 31 OR e.id = ?::uuid) ORDER BY e.id""", only, today, today, only)) {
            var id = e.get(0, UUID.class);
            int elder = e.get(11, Integer.class);
            var family = elder == 0 ? BigDecimal.ZERO : elder == 1 ? s.secondChild() : s.thirdChild();
            var own = e.get(8, BigDecimal.class);
            // The better one of the two counts, not both.
            var less = own.max(family);
            var from = e.get(3, LocalDate.class).isBefore(e.get(5, LocalDate.class)) ? e.get(5, LocalDate.class) : e.get(3, LocalDate.class);
            bills.open(ENROLMENT, id, e.get(1, UUID.class), db.fetchSingle("SELECT reference FROM accounting.running_bill WHERE record_type = 'school.enrolment' AND record_id = ?::uuid", id).get(0, String.class), null);
            int before = n;
            for (var f : db.fetch("SELECT text, amount, every, item_id, less FROM school.fee_line WHERE parent_id = ?::uuid ORDER BY position", e.get(2))) {
                var part = f.get(4, Boolean.class) ? less : BigDecimal.ZERO;
                var amount = f.get(1, BigDecimal.class).multiply(BigDecimal.valueOf(100).subtract(part)).movePointLeft(2);
                var words = part.signum() == 0 ? "" : " (" + part.stripTrailingZeros().toPlainString() + "% less" + (own.compareTo(family) >= 0 ? e.get(9) == null ? "" : ", " + e.get(9) : ", brother or sister here") + ")";
                for (var d : due(f.get(2, String.class), f.get(0, String.class), e.get(5, LocalDate.class), e.get(4, LocalDate.class), from, today, s.chargeDay(), e.get(7, UUID.class), e.get(10, Boolean.class)))
                    if (bills.charge(ENROLMENT, id, Charge.of("fee:" + f.get(0, String.class).strip().toLowerCase() + ":" + d.key(), d.text() + words, d.on(), amount).item(f.get(3, UUID.class)))) n++;
            }
            if (n > before && s.autoInvoice()) invoice(id);
        }
        return n;
    }

    private void invoice(UUID enrolment) {
        Actor.withModuleRights(() -> {
            var made = bills.invoice(ENROLMENT, records.getObject().get(ENROLMENT, enrolment));
            records.getObject().act(Accounting.INVOICE, made, "post");
            return null;
        });
    }

    void daily(LocalDate today) { if (settings.get().autoCharge()) charge(null, today); }
}
