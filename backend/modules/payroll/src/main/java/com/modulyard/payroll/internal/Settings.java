package com.modulyard.payroll.internal;

import com.modulyard.accounting.Accounting;
import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
class Settings {

    static final String MANAGE = "payroll.settings.manage";

    /**
     * @param unusualPercent warn when net pay differs more than this from the last pay
     * @param attendanceFrom the first day on which attendance counts. Days before it, or all days when empty, count as worked as planned
     * @param dailyPays whether daily wages are in the MONTH or the WEEK run; the same for hourlyPays
     * @param loanPercent the most that loans take from what is left after other deductions, in percent
     * @param loanLeaves loans leave the person at least this much
     * @param lookBack how many months back a run looks for corrections
     * @param payDays days after the period in which wages must be paid
     * @param smallestGroup a department with fewer people has no line of its own in the books, so nobody's pay can be read there
     * @param wageAccountId where wage costs go; empty for the usual account
     * @param festivalMost how many festival bonuses a person gets in a calendar year, or null when nobody counts
     * @param piecesFrom pay for pieces made from this day on gets on the payslip by itself, or null when it does not
     */
    record View(BigDecimal unusualPercent, LocalDate attendanceFrom, String dailyPays, String hourlyPays, BigDecimal loanPercent, BigDecimal loanLeaves, int lookBack, boolean withClaims, int payDays, int smallestGroup, UUID wageAccountId, Integer festivalMost, LocalDate piecesFrom) {
        /** Which kind of run pays a contract with this kind of wage. */
        String paysFor(String wageKind) {
            return switch (wageKind) { case "MONTHLY" -> "MONTH"; case "WEEKLY" -> "WEEK"; case "DAILY" -> dailyPays; default -> hourlyPays; };
        }
    }

    private static final View FIRST = new View(new BigDecimal(20), null, "MONTH", "MONTH", new BigDecimal(50), BigDecimal.ZERO, 3, true, 7, 2, null, null, null);

    private final DSLContext db;
    private final History history;
    private final ObjectProvider<Records> records;

    Settings(DSLContext db, History history, ObjectProvider<Records> records) {
        this.db = db;
        this.history = history;
        this.records = records;
    }

    View get() {
        return db.resultQuery("SELECT unusual_percent, attendance_from, daily_pays, hourly_pays, loan_percent, loan_leaves, look_back, with_claims, pay_days, smallest_group, wage_account_id, festival_most, pieces_from FROM payroll.setting")
                .fetchOptional(r -> new View(r.get(0, BigDecimal.class), r.get(1, LocalDate.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, Integer.class), r.get(7, Boolean.class), r.get(8, Integer.class), r.get(9, Integer.class), r.get(10, UUID.class), r.get(11, Integer.class), r.get(12, LocalDate.class))).orElse(FIRST);
    }

    void set(View next) {
        Actor.current().require(MANAGE);
        var problems = new LinkedHashMap<String, String>();
        var before = get();
        if (next.unusualPercent() == null || next.unusualPercent().signum() <= 0 || next.unusualPercent().compareTo(new BigDecimal(1000)) > 0) problems.put("unusualPercent", "Use more than 0 and at most 1000.");
        if (next.loanPercent() == null || next.loanPercent().signum() < 0 || next.loanPercent().compareTo(new BigDecimal(100)) > 0) problems.put("loanPercent", "Use between 0 and 100.");
        if (next.loanLeaves() == null || next.loanLeaves().signum() < 0 || next.loanLeaves().precision() - next.loanLeaves().scale() > 12) problems.put("loanLeaves", "Enter an amount, or 0.");
        if (next.lookBack() < 0 || next.lookBack() > 12) problems.put("lookBack", "Use between 0 and 12.");
        if (next.payDays() < 0 || next.payDays() > 60) problems.put("payDays", "Use between 0 and 60.");
        if (next.smallestGroup() < 1 || next.smallestGroup() > 50) problems.put("smallestGroup", "Use between 1 and 50.");
        if (next.festivalMost() != null && (next.festivalMost() < 1 || next.festivalMost() > 12)) problems.put("festivalMost", "Use between 1 and 12, or leave it empty.");
        boolean approved = db.fetchOne("SELECT 1 FROM payroll.run WHERE state IN ('APPROVED', 'PAID') LIMIT 1") != null;
        var ways = List.of("MONTH", "WEEK");
        if (!ways.contains(String.valueOf(next.dailyPays()))) problems.put("dailyPays", "Choose one from the list.");
        else if (approved && !next.dailyPays().equals(before.dailyPays())) problems.put("dailyPays", "A pay run was already approved this way, so this stays. Otherwise days could be paid twice.");
        if (!ways.contains(String.valueOf(next.hourlyPays()))) problems.put("hourlyPays", "Choose one from the list.");
        else if (approved && !next.hourlyPays().equals(before.hourlyPays())) problems.put("hourlyPays", "A pay run was already approved this way, so this stays. Otherwise hours could be paid twice.");
        if (next.wageAccountId() != null && !Actor.withModuleRights(() -> records.getObject().get(Accounting.ACCOUNT, next.wageAccountId())).is("kind", "EXPENSE")) problems.put("wageAccountId", "Choose an account for expenses.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        var company = Actor.current().requireCompany();
        db.execute("""
                INSERT INTO payroll.setting (company_id, unusual_percent, attendance_from, daily_pays, hourly_pays, loan_percent, loan_leaves, look_back, with_claims, pay_days, smallest_group, wage_account_id, festival_most, pieces_from)
                VALUES (?::uuid, ?, ?::date, ?, ?, ?, ?, ?, ?, ?, ?, ?::uuid, ?::integer, ?::date) ON CONFLICT (company_id) DO UPDATE SET unusual_percent = excluded.unusual_percent, attendance_from = excluded.attendance_from,
                  daily_pays = excluded.daily_pays, hourly_pays = excluded.hourly_pays, loan_percent = excluded.loan_percent, loan_leaves = excluded.loan_leaves, look_back = excluded.look_back,
                  with_claims = excluded.with_claims, pay_days = excluded.pay_days, smallest_group = excluded.smallest_group, wage_account_id = excluded.wage_account_id, festival_most = excluded.festival_most, pieces_from = excluded.pieces_from""",
                company, next.unusualPercent(), next.attendanceFrom(), next.dailyPays(), next.hourlyPays(), next.loanPercent(), next.loanLeaves(), next.lookBack(), next.withClaims(), next.payDays(), next.smallestGroup(), next.wageAccountId(), next.festivalMost(), next.piecesFrom());
        history.add("company", company, "payroll settings changed", Map.of("Payroll settings", new History.Change(before.toString(), next.toString())));
    }
}
