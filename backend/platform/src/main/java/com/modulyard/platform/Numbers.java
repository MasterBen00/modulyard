package com.modulyard.platform;

import com.modulyard.platform.internal.transfer.ImportCheck;
import java.time.LocalDate;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Document numbers without gaps, restarting each financial year. */
@Component
public class Numbers {

    private final DSLContext db;

    Numbers(DSLContext db) {
        this.db = db;
    }

    /**
     * Others wait for the same series until this transaction ends. If it fails, the number is used again,
     * so take a number as late as possible.
     *
     * @param kind such as "INV"
     * @return such as "INV-2026-0001", where the year is the one the financial year starts in
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(String kind, LocalDate date) {
        return next(kind, date, null);
    }

    /** @param branch used only when the company numbers this kind by branch */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(String kind, LocalDate date, UUID branch) {
        var company = Actor.current().requireCompany();
        var setting = db.fetchOne("SELECT prefix, digits, yearly, by_branch FROM platform.number_setting WHERE kind = ?", kind);
        var prefix = setting == null ? kind : setting.get(0, String.class);
        int digits = setting == null ? 4 : setting.get(1, Integer.class);
        boolean yearly = setting == null || setting.get(2, Boolean.class);
        var series = kind;
        if (branch != null && setting != null && setting.get(3, Boolean.class)) {
            var code = db.fetchSingle("SELECT code, name FROM platform.branch WHERE id = ?::uuid", branch);
            if (code.get(0) == null) throw Problem.invalid("Give the branch " + code.get(1, String.class) + " a code first. Its numbers start with it.");
            series += "/" + code.get(0, String.class);
            prefix += "-" + code.get(0, String.class);
        }
        int year = 0;
        if (yearly) {
            int firstMonth = db.fetchSingle("SELECT financial_year_month FROM platform.company WHERE id = ?::uuid", company).get(0, Integer.class);
            year = date.getMonthValue() >= firstMonth ? date.getYear() : date.getYear() - 1;
        }
        var sequence = new ImportCheck.Series(company, series, year);
        long number = db.fetchSingle("""
                INSERT INTO platform.number_sequence VALUES (?::uuid, ?, ?, ?)
                ON CONFLICT (company_id, kind, year) DO UPDATE SET last_number = greatest(platform.number_sequence.last_number + 1, excluded.last_number)
                RETURNING last_number""", company, series, year, ImportCheck.previous(sequence) + 1).get(0, Long.class);
        ImportCheck.took(sequence, number);
        return prefix + (yearly ? "-" + year : "") + "-" + ("%0" + digits + "d").formatted(number);
    }
}
