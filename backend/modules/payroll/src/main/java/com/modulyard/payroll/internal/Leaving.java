package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.INPUT;
import static com.modulyard.payroll.Payroll.INPUT_KIND;
import static com.modulyard.payroll.Payroll.LEAVING_RULE;

import com.modulyard.hr.Hr;
import com.modulyard.hr.WorkRecords;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The final settlement: what somebody still gets or owes when they leave. It is paid as extra lines of their last pay run. */
@Component
class Leaving {

    static final List<String> COMPANY_ENDS = List.of("ENDED", "REDUNDANT");
    private static final String LEAVE = "Unused leave", BENEFIT = "Leaving pay", NOTICE_PAID = "Notice paid out", NOTICE_OWED = "Notice not given";
    private static final BigDecimal MONTH = BigDecimal.valueOf(30), WEEK = BigDecimal.valueOf(7);

    /**
     * Everything but the reason may be empty: then it is worked out.
     *
     * @param noticeMissing days of the notice that nobody kept; @param wageDay one day of the whole wage; @param basicDay one day of the pay that counts for leaving pay and notice
     */
    record Wish(String reason, BigDecimal noticeMissing, BigDecimal leaveDays, BigDecimal wageDay, BigDecimal basicDay, LocalDate date) {}
    record Line(String kind, String title, boolean adds, BigDecimal days, BigDecimal day, BigDecimal amount, String how) {}
    record Answer(String name, LocalDate joinedOn, LocalDate leftOn, String reason, String rule, String source, int years, int months, int noticeDays, BigDecimal noticeMissing, BigDecimal leaveDays, BigDecimal wageDay, BigDecimal basicDay,
            List<WorkRecords.Leave> leave, List<Line> lines, BigDecimal total, BigDecimal loans, LocalDate date, boolean added) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final WorkRecords work;
    private final Rules rules;
    private final Company.Current companies;

    Leaving(DSLContext db, ObjectProvider<Records> records, WorkRecords work, Rules rules, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.work = work;
        this.rules = rules;
        this.companies = companies;
    }

    void check(Draft draft) {
        for (var name : List.of("noticeMonth", "noticeOther")) {
            draft.setIfEmpty(name, 0);
            if (draft.get(name) instanceof Integer n && (n < 0 || n > 730)) draft.problem(name, "Use between 0 and 730.");
        }
        draft.setIfEmpty("leastYears", BigDecimal.ZERO);
        years(draft, "leastYears", draft.number("leastYears"));
        var bands = draft.lines("bands");
        for (int i = 0; i < bands.size(); i++) {
            years(draft, "bands." + i + ".years", (BigDecimal) bands.get(i).get("years"));
            var days = (BigDecimal) bands.get(i).get("days");
            if (days != null && (days.signum() < 0 || days.compareTo(BigDecimal.valueOf(365)) > 0)) draft.problem("bands." + i + ".days", "Use between 0 and 365.");
        }
        if (draft.get("reason") != null && draft.get("startsOn") != null && db.fetchOne("SELECT 1 FROM payroll.leaving_rule WHERE archived_at IS NULL AND reason = ? AND starts_on = ?::date AND id IS DISTINCT FROM ?::uuid LIMIT 1", draft.text("reason"), draft.get("startsOn"), draft.isNew() ? null : draft.before().id()) != null)
            draft.problem("startsOn", "Another rule for this reason starts on the same day.");
    }

    private static void years(Draft draft, String field, BigDecimal n) { if (n != null && (n.signum() < 0 || n.compareTo(BigDecimal.valueOf(60)) > 0)) draft.problem(field, "Use between 0 and 60."); }

    Answer work(UUID employee, Wish wish) {
        Actor.current().require(INPUT + ".create");
        Actor.current().require(Hr.SEE_SALARY);
        for (var n : new BigDecimal[] {wish.noticeMissing(), wish.leaveDays(), wish.wageDay(), wish.basicDay()}) if (n != null && (n.signum() < 0 || n.precision() - n.scale() > 12)) throw Problem.invalid("Use 0 or more everywhere.");
        var last = db.resultQuery("SELECT left_on FROM hr.employee WHERE id = ?::uuid AND archived_at IS NULL", employee).fetchOptional().orElseThrow(Problem::notFound).get(0, LocalDate.class);
        if (last == null) throw Problem.conflict("Set their last day first: open the employee and use \"Leaves the company\".");
        var period = work.of(employee, last, last, "Final settlement");
        var end = last.plusDays(1);
        var service = Period.between(period.joinedOn(), end);
        var rule = wish.reason() == null ? null : db.resultQuery("SELECT id FROM payroll.leaving_rule WHERE reason = ? AND starts_on <= ?::date AND archived_at IS NULL ORDER BY starts_on DESC LIMIT 1", wish.reason(), last)
                .fetchOne(r -> Actor.withModuleRights(() -> records.getObject().get(LEAVING_RULE, r.get(0, UUID.class))));

        var contract = period.contracts().isEmpty() ? null : period.contracts().getLast();
        var monthly = contract == null || contract.wageKind().equals("MONTHLY");
        var rates = rules.book().rates(last);
        var wageDay = wish.wageDay() != null ? wish.wageDay() : contract == null || contract.amount() == null ? BigDecimal.ZERO : switch (contract.wageKind()) {
            case "MONTHLY" -> contract.amount().divide(MONTH, 2, RoundingMode.HALF_UP);
            case "WEEKLY" -> contract.amount().divide(WEEK, 2, RoundingMode.HALF_UP);
            case "HOURLY" -> contract.amount().multiply(rates.containsKey("day_hours") ? rates.get("day_hours").value() : BigDecimal.valueOf(8)).setScale(2, RoundingMode.HALF_UP);
            default -> contract.amount();
        };
        var basicDay = wish.basicDay() != null ? wish.basicDay() : rates.containsKey("basic_percent") ? wageDay.multiply(rates.get("basic_percent").value()).movePointLeft(2).setScale(2, RoundingMode.HALF_UP) : wageDay;

        var leave = work.leaveLeft(employee, last).stream().filter(l -> l.paid() && l.days().signum() > 0).toList();
        var type = rule == null ? null : rule.link("leaveTypeId");
        var leaveDays = wish.leaveDays() != null ? wish.leaveDays() : leave.stream().filter(l -> l.leaveTypeId().equals(type)).map(WorkRecords.Leave::days).findFirst().orElse(BigDecimal.ZERO);
        var longEnough = rule != null && reached(period.joinedOn(), end, rule.number("leastYears"), false);
        int notice = rule == null || !longEnough ? 0 : (Integer) rule.get(monthly ? "noticeMonth" : "noticeOther");
        var missing = wish.noticeMissing() != null ? wish.noticeMissing() : BigDecimal.ZERO;

        int decimals = Company.decimals(companies.get().currencyCode());
        var lines = new ArrayList<Line>();
        line(lines, LEAVE, "Unused leave", true, leaveDays, wageDay, decimals, "");
        if (longEnough) {
            int counted = service.getYears() + (rule.yes("halfCounts") && (service.getMonths() > 6 || service.getMonths() == 6 && service.getDays() > 0) ? 1 : 0);
            var each = rule.lines("bands").stream().filter(b -> reached(period.joinedOn(), end, (BigDecimal) b.get("years"), Boolean.TRUE.equals(b.get("longer")))).max(Comparator.comparing(b -> (BigDecimal) b.get("years"))).map(b -> (BigDecimal) b.get("days")).orElse(BigDecimal.ZERO);
            line(lines, BENEFIT, "Leaving pay", true, each.multiply(BigDecimal.valueOf(counted)), basicDay, decimals, counted + (counted == 1 ? " year" : " years") + " at " + each.stripTrailingZeros().toPlainString() + " days, ");
        }
        if ("RESIGNED".equals(wish.reason())) line(lines, NOTICE_OWED, "Notice they did not give", false, missing, basicDay, decimals, "");
        else if (COMPANY_ENDS.contains(wish.reason())) line(lines, NOTICE_PAID, "Notice the company did not give", true, missing, basicDay, decimals, "");
        var total = lines.stream().map(l -> l.adds() ? l.amount() : l.amount().negate()).reduce(BigDecimal.ZERO, BigDecimal::add);
        var loans = db.fetchSingle("SELECT coalesce(sum(balance), 0) FROM payroll.loan WHERE employee_id = ?::uuid AND state = 'OPEN' AND archived_at IS NULL", employee).get(0, BigDecimal.class);
        var done = db.fetchSingle("SELECT max(p.ends_on) FROM payroll.payslip p JOIN payroll.run r ON r.id = p.run_id WHERE p.employee_id = ?::uuid AND r.state <> 'DRAFT' AND r.pays <> 'EXTRA'", employee).get(0, LocalDate.class);
        var date = wish.date() != null ? wish.date() : done == null || done.isBefore(last) ? last : done.plusDays(1);
        boolean added = db.fetchOne("SELECT 1 FROM payroll.input i JOIN payroll.input_kind k ON k.id = i.kind_id WHERE i.employee_id = ?::uuid AND i.archived_at IS NULL AND i.date >= ?::date AND k.name IN (?, ?, ?, ?) LIMIT 1", employee, last, LEAVE, BENEFIT, NOTICE_PAID, NOTICE_OWED) != null;
        return new Answer(period.name(), period.joinedOn(), last, wish.reason(), rule == null ? null : rule.text("name"), rule == null ? null : rule.text("source"), service.getYears(), service.getMonths(), notice, missing, leaveDays, wageDay, basicDay, leave, lines, total, loans, date, added);
    }

    private static boolean reached(LocalDate joined, LocalDate end, BigDecimal years, boolean longer) {
        var day = joined.plusMonths(years.multiply(BigDecimal.valueOf(12)).setScale(0, RoundingMode.CEILING).longValue());
        return longer ? day.isBefore(end) : !day.isAfter(end);
    }

    private static void line(List<Line> lines, String kind, String title, boolean adds, BigDecimal days, BigDecimal day, int decimals, String before) {
        var amount = days.multiply(day).setScale(decimals, RoundingMode.HALF_UP);
        if (amount.signum() > 0) lines.add(new Line(kind, title, adds, days, day, amount, before + days.stripTrailingZeros().toPlainString() + " days at " + day.stripTrailingZeros().toPlainString()));
    }

    /** From now on these are ordinary extras: the run that holds the day pays them, and until then they can be changed. */
    Answer add(UUID employee, Wish wish) {
        records.getObject().lock(Hr.EMPLOYEE, employee);
        var answer = work(employee, wish);
        if (answer.added()) throw Problem.conflict("A settlement was added already. Change it under \"Extra pay and deductions\".");
        if (answer.lines().isEmpty()) throw Problem.invalid("There is nothing to pay or to take off.");
        if (answer.date().isBefore(answer.leftOn())) throw Problem.invalidField("date", "This is before their last day.");
        for (var line : answer.lines()) records.getObject().create(INPUT, Map.of("employeeId", employee, "kindId", kind(line), "date", answer.date(), "amount", line.amount(), "note", line.title() + ": " + line.how()));
        return work(employee, wish);
    }

    private UUID kind(Line line) {
        var found = db.fetchOne("SELECT id FROM payroll.input_kind WHERE name = ? AND archived_at IS NULL ORDER BY id LIMIT 1", line.kind());
        if (found != null) return found.get(0, UUID.class);
        return Actor.withModuleRights(() -> records.getObject().make(INPUT_KIND, new HashMap<>(Map.of("name", line.kind(), "what", line.adds() ? "EARNING" : "DEDUCTION", "taxable", line.adds(), "note", "For final settlements"))));
    }
}
