package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.INPUT;
import static com.modulyard.payroll.Payroll.INPUT_KIND;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.PieceWork;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Makes one extra for each person who is paid by the piece. It always holds everything they earned since the day in the settings, less what
 * approved runs already paid, so pieces that were reported late are paid in the next run and nothing is paid twice.
 */
@Component
class Pieces {

    static final String KIND = "Piece pay";

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<PieceWork> work;
    private final Company.Current companies;

    Pieces(DSLContext db, ObjectProvider<Records> records, ObjectProvider<PieceWork> work, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.work = work;
        this.companies = companies;
    }

    /** @param from the first day that counts, or null when pieces are not paid by themselves */
    void collect(LocalDate from, LocalDate to) {
        var pieces = work.getIfAvailable();
        if (pieces == null || from == null || from.isAfter(to)) return;
        var earned = pieces.earned(from, to);
        var note = "From " + companies.get().date(from) + " to " + companies.get().date(to) + ", less what was paid before";
        Actor.withModuleRights(() -> {
            // Also people with an open extra and no pieces left, as a run may have been approved in between.
            for (var r : db.fetch("""
                    SELECT e.id, e.user_id, o.id, o.amount, o.date,
                           coalesce((SELECT sum(i.amount) FROM payroll.input i JOIN hr.employee x ON x.id = i.employee_id WHERE i.pieces AND i.run_id IS NOT NULL AND x.user_id = e.user_id), 0)
                      FROM hr.employee e LEFT JOIN payroll.input o ON o.employee_id = e.id AND o.pieces AND o.run_id IS NULL AND o.archived_at IS NULL
                     WHERE e.archived_at IS NULL AND e.user_id IS NOT NULL ORDER BY e.id""")) {
                var due = earned.getOrDefault(r.get(1, UUID.class), BigDecimal.ZERO).subtract(r.get(5, BigDecimal.class)).setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP);
                var open = r.get(2, UUID.class);
                if (due.signum() <= 0) {
                    if (open != null) records.getObject().archive(INPUT, open, true);
                } else if (open == null) {
                    var made = records.getObject().create(INPUT, Map.of("employeeId", r.get(0, UUID.class), "kindId", kind(), "date", to, "amount", due, "note", note));
                    db.execute("UPDATE payroll.input SET pieces = true WHERE id = ?::uuid", made);
                } else if (due.compareTo(r.get(3, BigDecimal.class)) != 0 || !to.equals(r.get(4, LocalDate.class))) {
                    records.getObject().set(INPUT, open, Map.of("amount", due, "date", to, "note", note), "counted again");
                }
            }
            return null;
        });
    }

    private UUID kind() {
        var found = db.fetchOne("SELECT id FROM payroll.input_kind WHERE name = ? AND what = 'EARNING' AND archived_at IS NULL ORDER BY id LIMIT 1", KIND);
        return found != null ? found.get(0, UUID.class) : records.getObject().make(INPUT_KIND, new HashMap<>(Map.of("name", KIND, "what", "EARNING", "taxable", true, "note", "Made by the pay run from the pieces that people finished")));
    }
}
