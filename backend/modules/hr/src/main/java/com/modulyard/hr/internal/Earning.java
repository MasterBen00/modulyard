package com.modulyard.hr.internal;

import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * Earns leave and lets it expire, by dated rules. Every line has a key such as "YEAR 2027-01-01", so running it again adds nothing,
 * and days on which the app was off are caught up later.
 */
@Component
class Earning {

    private record Rule(UUID id, UUID type, LocalDate from, LocalDate to, String how, BigDecimal daysAYear, Integer workedDays, boolean partYear, int afterMonths, BigDecimal most, BigDecimal carryOver, Integer carryMonths) {
        boolean holds(LocalDate day) { return !day.isBefore(from) && (to == null || !day.isAfter(to)); }
    }

    private final DSLContext db;
    private final Company.Current companies;
    private final People people;
    private final Leave leave;
    private final Settings settings;

    Earning(DSLContext db, Company.Current companies, People people, Leave leave, Settings settings) {
        this.db = db;
        this.companies = companies;
        this.people = people;
        this.leave = leave;
        this.settings = settings;
    }

    void check(Draft draft) {
        var today = companies.get().today();
        draft.setIfEmpty("startsOn", today);
        draft.setIfEmpty("afterMonths", 0);
        Planning.between(draft, "afterMonths", 0, 120);
        Planning.between(draft, "workedDays", 1, 366);
        Planning.between(draft, "carryMonths", 1, 11);
        for (var field : List.of("daysAYear", "most")) if (draft.number(field) != null && draft.number(field).signum() <= 0) draft.problem(field, "Use a number above 0.");
        if (draft.number("daysAYear") != null && draft.number("daysAYear").compareTo(new BigDecimal(366)) > 0) draft.problem("daysAYear", "Use at most 366.");
        if (draft.number("carryOver") != null && draft.number("carryOver").signum() < 0) draft.problem("carryOver", "Use 0 or more.");
        if (draft.get("how") == null || draft.get("leaveTypeId") == null) return;
        boolean worked = draft.text("how").equals("WORKED");
        if (worked && draft.get("workedDays") == null) draft.problem("workedDays", "Enter how many days somebody works for one day of leave.");
        if (!worked && draft.get("daysAYear") == null) draft.problem("daysAYear", "Enter the days for a whole year.");
        draft.set(worked ? "daysAYear" : "workedDays", null);
        if (worked) draft.set("afterMonths", 0);
        var from = draft.date("startsOn");
        var to = draft.date("endsOn");
        if (to != null && to.isBefore(from)) draft.problem("endsOn", "This is before the first day.");
        if (from.isBefore(today.minusYears(5))) draft.problem("startsOn", "Start at most 5 years back, and add older days as an opening balance.");
        if (!draft.isNew() && used(draft.before().id())) {
            for (var field : List.of("leaveTypeId", "startsOn", "how", "daysAYear", "workedDays", "partYear", "afterMonths", "most", "carryOver", "carryMonths"))
                if (!same(draft.get(field), draft.before().get(field))) draft.problem(field, "Leave was already earned by this rule. Give it a last day, and add a new rule from the day after.");
            if (!Objects.equals(to, draft.before().date("endsOn")) && to != null && to.isBefore(today.minusDays(1))) draft.problem("endsOn", "Days that have passed stay as they were.");
        }
        if (db.fetchOne("SELECT 1 FROM hr.leave_rule WHERE leave_type_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND (?::date IS NULL OR starts_on <= ?::date) AND (ends_on IS NULL OR ends_on >= ?::date) LIMIT 1",
                draft.get("leaveTypeId"), draft.isNew() ? null : draft.before().id(), to, to, from) != null) draft.problem("startsOn", "Another rule for this kind of leave holds on some of these days. Give that one a last day first.");
        if (draft.problems().isEmpty()) draft.set("name", leave.type(draft.link("leaveTypeId")).name() + " from " + companies.get().date(from));
    }

    private static boolean same(Object a, Object b) { return a instanceof BigDecimal x && b instanceof BigDecimal y ? x.compareTo(y) == 0 : Objects.equals(a, b); }
    private boolean used(UUID rule) { return db.fetchOne("SELECT 1 FROM hr.leave_entry WHERE rule_id = ?::uuid LIMIT 1", rule) != null; }

    void archive(Rec rule) {
        if (used(rule.id())) throw Problem.conflict("Leave was already earned by this rule. Give it a last day instead.");
    }

    void run(LocalDate today) {
        if (db.fetchOne("SELECT 1 FROM hr.leave_rule WHERE archived_at IS NULL LIMIT 1") != null) people.find("WHERE e.archived_at IS NULL ORDER BY e.id").forEach(p -> run(p, today));
    }

    void run(Person someone, LocalDate today) {
        var rules = db.resultQuery("SELECT id, leave_type_id, starts_on, ends_on, how, days_a_year, worked_days, part_year, after_months, most, carry_over, carry_months FROM hr.leave_rule WHERE archived_at IS NULL AND starts_on <= ?::date ORDER BY leave_type_id, starts_on", today)
                .fetch(r -> new Rule(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, Integer.class), r.get(7, Boolean.class), r.get(8, Integer.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), r.get(11, Integer.class)));
        if (rules.isEmpty()) return;
        var person = people.lock(someone.id());
        int month = settings.get().leaveYearMonth();
        var known = new java.util.HashSet<>(db.fetch("SELECT leave_type_id::text || ' ' || key FROM hr.leave_entry WHERE employee_id = ?::uuid AND key IS NOT NULL", person.id()).getValues(0, String.class));
        record Step(LocalDate date, int order, UUID type, String key, Runnable work) {}
        var steps = new ArrayList<Step>();
        for (var rule : rules) {
            var last = rule.to() == null || rule.to().isAfter(today) ? today : rule.to();
            var begins = rule.from().isAfter(person.joinedOn()) ? rule.from() : person.joinedOn();
            var usable = person.joinedOn().plusMonths(rule.afterMonths());
            for (var year = Leave.yearStart(begins, month); !year.isAfter(last); year = year.plusYears(1)) {
                var start = year;
                if (rule.how().equals("YEARLY")) {
                    var base = start.isAfter(begins) ? start : begins;
                    var on = usable.isAfter(base) ? usable : base;
                    if (on.isBefore(start.plusYears(1))) steps.add(new Step(on, 1, rule.type(), "YEAR " + start, () -> earn(rules, person, rule, on, part(rule, base, start), "For the year from " + companies.get().date(start), "YEAR " + start)));
                }
            }
            // What a year leaves over goes by the rule that held on its last day, also when that rule ended there.
            for (var year = Leave.yearStart(begins, month).plusYears(1); !year.isAfter(today) && rule.holds(year.minusDays(1)); year = year.plusYears(1)) {
                var start = year;
                if (rule.carryOver() != null) steps.add(new Step(start, 2, rule.type(), "OVER " + start, () -> expire(person, rule, start.minusDays(1), balance(person, rule.type(), start).subtract(rule.carryOver()), "More than may be carried over", "OVER " + start)));
                if (rule.carryMonths() != null) {
                    var end = start.plusMonths(rule.carryMonths());
                    steps.add(new Step(end, 0, rule.type(), "CARRIED " + start, () -> expire(person, rule, end.minusDays(1), balance(person, rule.type(), start).subtract(taken(person, rule.type(), start, end)), "Carried over and not used in time", "CARRIED " + start)));
                }
            }
            if (rule.how().equals("MONTHLY")) for (var m = YearMonth.from(begins); !m.atEndOfMonth().isAfter(last); m = m.plusMonths(1)) {
                var it = m;
                var end = m.atEndOfMonth();
                if (!person.employedOn(end)) continue;
                var days = rule.daysAYear().divide(BigDecimal.valueOf(12), 10, RoundingMode.HALF_UP);
                if (rule.partYear() && begins.isAfter(m.atDay(1))) days = days.multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(begins, end) + 1)).divide(BigDecimal.valueOf(m.lengthOfMonth()), 10, RoundingMode.HALF_UP);
                var earned = days.setScale(2, RoundingMode.HALF_UP);
                var on = usable.isAfter(end) ? usable : end;
                steps.add(new Step(on, 1, rule.type(), "MONTH " + it, () -> earn(rules, person, rule, on, earned, "For " + it.getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + " " + it.getYear(), "MONTH " + it)));
            }
            if (rule.how().equals("WORKED")) for (int n = 1; !person.joinedOn().plusYears(n).isAfter(last); n++) {
                var on = person.joinedOn().plusYears(n);
                var since = person.joinedOn().plusYears(n - 1);
                if (!on.isBefore(rule.from())) steps.add(new Step(on, 1, rule.type(), "SERVICE " + on, () -> {
                    int worked = db.fetchSingle("SELECT count(DISTINCT day) FROM hr.attendance WHERE employee_id = ?::uuid AND archived_at IS NULL AND day >= ?::date AND day < ?::date", person.id(), since, on).get(0, Integer.class);
                    earn(rules, person, rule, on, BigDecimal.valueOf(worked).divide(BigDecimal.valueOf(rule.workedDays()), 2, RoundingMode.DOWN), "For " + worked + " days worked in 12 months", "SERVICE " + on);
                }));
            }
        }
        steps.stream().filter(s -> !s.date().isAfter(today) && person.employedOn(s.date())).sorted(Comparator.comparing(Step::date).thenComparing(Step::order)).filter(s -> known.add(s.type() + " " + s.key())).forEach(s -> s.work().run());
    }

    /** Somebody who starts in the middle of a year gets that part of it, in halves. */
    private static BigDecimal part(Rule rule, LocalDate base, LocalDate year) {
        if (!rule.partYear() || base.equals(year)) return rule.daysAYear();
        var end = year.plusYears(1);
        return rule.daysAYear().multiply(BigDecimal.valueOf(2 * ChronoUnit.DAYS.between(base, end))).divide(BigDecimal.valueOf(ChronoUnit.DAYS.between(year, end)), 0, RoundingMode.HALF_UP).divide(BigDecimal.valueOf(2));
    }

    /** The balance at the start of a day. */
    private BigDecimal balance(Person person, UUID type, LocalDate before) {
        return db.fetchSingle("SELECT coalesce(sum(CASE WHEN kind = 'EARNED' THEN days ELSE -days END), 0) FROM hr.leave_entry WHERE employee_id = ?::uuid AND leave_type_id = ?::uuid AND date < ?::date", person.id(), type, before).get(0, BigDecimal.class);
    }

    private BigDecimal taken(Person person, UUID type, LocalDate from, LocalDate before) {
        return db.fetchSingle("SELECT coalesce(sum(days), 0) FROM hr.leave_entry WHERE employee_id = ?::uuid AND leave_type_id = ?::uuid AND kind = 'USED' AND date >= ?::date AND date < ?::date", person.id(), type, from, before).get(0, BigDecimal.class);
    }

    private void earn(List<Rule> rules, Person person, Rule rule, LocalDate on, BigDecimal days, String text, String key) {
        var given = days;
        if (rule.most() != null) {
            var there = leave.balance(person.id(), rule.type());
            // What is about to expire on this day takes no room.
            for (var r : rules) if (key.equals("YEAR " + on) && r.type().equals(rule.type()) && r.carryOver() != null && r.holds(on.minusDays(1))) there = there.min(r.carryOver());
            given = days.min(rule.most().subtract(there).max(BigDecimal.ZERO));
        }
        leave.write(person, rule.type(), on, "EARNED", given, days, given.compareTo(days) < 0 ? text + ", up to the limit" : text, key, null, rule.id());
    }

    /** Never takes more than is left now, so days that were already used or promised do not expire as well. */
    private void expire(Person person, Rule rule, LocalDate on, BigDecimal days, String text, String key) {
        leave.write(person, rule.type(), on, "EXPIRED", days.min(leave.balance(person.id(), rule.type())).max(BigDecimal.ZERO), days, text, key, null, rule.id());
    }
}
