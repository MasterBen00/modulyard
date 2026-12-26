package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.Records;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Who should work when: shifts, weeks, rosters, holidays and time zones. */
@Component
class Planning {

    record Shift(UUID id, String name, LocalTime starts, LocalTime ends, int breakMinutes, int graceMinutes, int overtimeAfter, boolean countEarly) {
        Instant startsAt(LocalDate day, ZoneId zone) { return day.atTime(starts).atZone(zone).toInstant(); }
        /** An end that is not after the start is on the next day. */
        Instant endsAt(LocalDate day, ZoneId zone) { return (ends.isAfter(starts) ? day : day.plusDays(1)).atTime(ends).atZone(zone).toInstant(); }
        int minutes(LocalDate day, ZoneId zone) { return (int) Duration.between(startsAt(day, zone), endsAt(day, zone)).toMinutes(); }
    }

    /**
     * @param shift null when there is no work
     * @param planned false when no week or roster says anything about this day
     * @param rostered set for this person and day by hand
     */
    record Plan(LocalDate date, ZoneId zone, Shift shift, boolean planned, boolean rostered, String holiday, UUID departmentId, UUID branchId) {
        boolean dayOff() { return planned && shift == null && holiday == null; }
    }

    private record Rule(UUID week, LocalDate from, LocalDate to, UUID employee, UUID department, UUID branch) {
        int rank() { return employee != null ? 3 : department != null ? 2 : branch != null ? 1 : 0; }
        boolean fits(LocalDate day, UUID e, UUID d, UUID b) {
            return !day.isBefore(from) && (to == null || !day.isAfter(to)) && (employee == null || employee.equals(e)) && (department == null || department.equals(d)) && (branch == null || branch.equals(b));
        }
    }
    private record Place(LocalDate from, UUID department, UUID branch) {}
    private record Holiday(LocalDate date, String name, UUID branch) {}
    private record Gap(LocalDate after, LocalDate until) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final People people;
    private final ObjectProvider<Leave> leave;

    Planning(DSLContext db, ObjectProvider<Records> records, Company.Current companies, People people, ObjectProvider<Leave> leave) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.people = people;
        this.leave = leave;
    }

    /** Everything that decides the days of some people in a period, read once. */
    final class Book {
        private final ZoneId home = companies.get().timeZone();
        private final Map<UUID, Shift> shifts = new HashMap<>();
        private final Map<UUID, Map<String, UUID>> weeks = new HashMap<>();
        private final Map<UUID, ZoneId> zones = new HashMap<>();
        private final List<Rule> rules;
        private final List<Holiday> holidays;
        private final Map<UUID, List<Place>> places = new HashMap<>();
        private final Map<UUID, List<Gap>> gaps = new HashMap<>();
        private final Map<UUID, Map<LocalDate, Optional<UUID>>> rosters = new HashMap<>();

        private Book(Collection<UUID> employees, LocalDate from, LocalDate to) {
            var ids = employees.toArray(UUID[]::new);
            for (var s : shifts()) shifts.put(s.id(), s);
            db.fetch("SELECT parent_id, weekday, shift_id FROM hr.week_day").forEach(r -> weeks.computeIfAbsent(r.get(0, UUID.class), w -> new HashMap<>()).put(r.get(1, String.class), r.get(2, UUID.class)));
            db.fetch("SELECT branch_id, time_zone FROM hr.branch_time WHERE archived_at IS NULL").forEach(r -> zones.put(r.get(0, UUID.class), ZoneId.of(r.get(1, String.class))));
            rules = db.resultQuery("SELECT week_id, starts_on, ends_on, employee_id, department_id, branch_id FROM hr.week_rule WHERE archived_at IS NULL AND starts_on <= ?::date AND (ends_on IS NULL OR ends_on >= ?::date)", to, from)
                    .fetch(r -> new Rule(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, LocalDate.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, UUID.class))).stream()
                    // The one made for fewer people counts; of two of those, the one that began later.
                    .sorted(java.util.Comparator.comparingInt(Rule::rank).thenComparing(Rule::from).reversed()).toList();
            holidays = db.resultQuery("SELECT date, name, branch_id FROM hr.holiday WHERE archived_at IS NULL AND date BETWEEN ?::date AND ?::date ORDER BY id", from, to).fetch(r -> new Holiday(r.get(0, LocalDate.class), r.get(1, String.class), r.get(2, UUID.class)));
            var left = new HashMap<UUID, LocalDate>();
            db.fetch("SELECT employee_id, starts_on, department_id, branch_id, kind FROM hr.job WHERE archived_at IS NULL AND employee_id = ANY(?::uuid[]) ORDER BY starts_on, id", (Object) ids).forEach(r -> {
                var who = r.get(0, UUID.class);
                var on = r.get(1, LocalDate.class);
                if (r.get(4).equals("LEFT")) left.put(who, on);
                else if (r.get(4).equals("CAME_BACK") && left.containsKey(who)) gaps.computeIfAbsent(who, e -> new ArrayList<>()).add(new Gap(left.remove(who), on));
                if (!r.get(4).equals("LEFT") && !r.get(4).equals("CONFIRMED")) places.computeIfAbsent(who, e -> new ArrayList<>()).addFirst(new Place(on, r.get(2, UUID.class), r.get(3, UUID.class)));
            });
            db.fetch("SELECT employee_id, day, shift_id FROM hr.roster WHERE archived_at IS NULL AND employee_id = ANY(?::uuid[]) AND day BETWEEN ?::date AND ?::date", ids, from, to)
                    .forEach(r -> rosters.computeIfAbsent(r.get(0, UUID.class), e -> new HashMap<>()).put(r.get(1, LocalDate.class), Optional.ofNullable(r.get(2, UUID.class))));
        }

        private Place place(UUID employee, LocalDate day) {
            var all = places.getOrDefault(employee, List.of());
            return all.stream().filter(p -> !p.from().isAfter(day)).findFirst().orElseGet(() -> all.isEmpty() ? new Place(day, null, null) : all.getLast());
        }

        ZoneId zone(UUID employee, LocalDate day) {
            var branch = place(employee, day).branch();
            return branch == null ? home : zones.getOrDefault(branch, home);
        }

        boolean employed(Person person, LocalDate day) {
            return person.employedOn(day) && gaps.getOrDefault(person.id(), List.of()).stream().noneMatch(g -> day.isAfter(g.after()) && day.isBefore(g.until()));
        }

        Plan day(UUID employee, LocalDate day) {
            var place = place(employee, day);
            var holiday = holidays.stream().filter(h -> h.date().equals(day) && (h.branch() == null || h.branch().equals(place.branch()))).map(Holiday::name).findFirst().orElse(null);
            var zone = zone(employee, day);
            var roster = rosters.getOrDefault(employee, Map.of()).get(day);
            if (roster != null) return new Plan(day, zone, roster.map(shifts::get).orElse(null), true, true, holiday, place.department(), place.branch());
            var rule = rules.stream().filter(r -> r.fits(day, employee, place.department(), place.branch())).findFirst();
            var shift = holiday == null ? rule.map(r -> weeks.getOrDefault(r.week(), Map.of()).get(day.getDayOfWeek().name())).map(shifts::get).orElse(null) : null;
            return new Plan(day, zone, shift, rule.isPresent(), false, holiday, place.department(), place.branch());
        }
    }

    Book book(Collection<UUID> employees, LocalDate from, LocalDate to) { return new Book(employees, from, to); }

    List<Shift> shifts() {
        return db.resultQuery("SELECT id, name, starts, ends, break_minutes, grace_minutes, overtime_after, count_early FROM hr.shift ORDER BY starts, name").fetch(r -> new Shift(r.get(0, UUID.class), r.get(1, String.class), LocalTime.parse(r.get(2, String.class)),
                LocalTime.parse(r.get(3, String.class)), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, Boolean.class)));
    }

    // ---- rules of the records

    /** "9:00" becomes "09:00". Something else becomes a problem beside the field. */
    static void time(Draft draft, String field) {
        if (draft.get(field) == null) return;
        var time = draft.text(field).matches("\\d:\\d\\d") ? "0" + draft.text(field) : draft.text(field);
        if (time.matches("([01]\\d|2[0-3]):[0-5]\\d")) draft.set(field, time);
        else draft.problem(field, "Write the time like 09:00 or 17:30.");
    }

    static void between(Draft draft, String field, int least, int most) {
        var value = (Integer) draft.get(field);
        if (value != null && (value < least || value > most)) draft.problem(field, "Use between " + least + " and " + most + ".");
    }

    void checkShift(Draft draft) {
        time(draft, "starts");
        time(draft, "ends");
        for (var field : List.of("breakMinutes", "graceMinutes", "overtimeAfter")) draft.setIfEmpty(field, 0);
        between(draft, "breakMinutes", 0, 600);
        between(draft, "graceMinutes", 0, 240);
        between(draft, "overtimeAfter", 0, 600);
        if (draft.get("starts") == null || draft.get("ends") == null || !draft.problems().isEmpty()) return;
        var from = LocalTime.parse(draft.text("starts"));
        var to = LocalTime.parse(draft.text("ends"));
        if (from.equals(to)) draft.problem("ends", "This is the same as the start.");
        long length = Math.floorMod(Duration.between(from, to).toMinutes(), 1440L);
        if ((Integer) draft.get("breakMinutes") >= length && length > 0) draft.problem("breakMinutes", "The break is longer than the shift.");
        if (draft.isNew()) return;
        boolean changed = List.of("starts", "ends", "breakMinutes", "graceMinutes", "overtimeAfter", "countEarly").stream().anyMatch(f -> !Objects.equals(draft.get(f), draft.before().get(f)));
        if (changed && used(draft.before().id())) draft.problem("starts", "People already worked in this shift, so its times stay. Make a new shift and use it from a day on.");
    }

    /** Whether a shift was in use on a day before today. Its past must not change. */
    private boolean used(UUID id) {
        var today = companies.get().today();
        return db.fetchOne("""
                SELECT 1 FROM hr.shift s WHERE s.id = ?::uuid
                 AND (EXISTS (SELECT 1 FROM hr.roster r WHERE r.shift_id = s.id AND r.archived_at IS NULL AND r.day < ?::date)
                   OR EXISTS (SELECT 1 FROM hr.week_day d JOIN hr.week_rule r ON r.week_id = d.parent_id WHERE d.shift_id = s.id AND r.archived_at IS NULL AND r.starts_on < ?::date)) LIMIT 1""", id, today, today) != null;
    }

    void checkWeek(Draft draft) {
        var days = draft.lines("days");
        var seen = new HashSet<Object>();
        for (int i = 0; i < days.size(); i++) if (days.get(i).get("weekday") != null && !seen.add(days.get(i).get("weekday"))) draft.problem("days." + i + ".weekday", "This day is here twice.");
        if (days.isEmpty()) draft.problem("days", "Add the working days. A day that is not here is a day off.");
        if (draft.isNew()) return;
        java.util.function.Function<List<Map<String, Object>>, Map<Object, Object>> plan = lines -> { var all = new HashMap<Object, Object>(); lines.forEach(l -> all.put(l.get("weekday"), l.get("shiftId"))); return all; };
        if (plan.apply(days).equals(plan.apply(draft.before().lines("days")))) return;
        if (db.fetchOne("SELECT 1 FROM hr.week_rule WHERE week_id = ?::uuid AND archived_at IS NULL AND starts_on < ?::date LIMIT 1", draft.before().id(), companies.get().today()) != null)
            draft.problem("days", "People already worked by this week. Make a new week and use it from a day on.");
    }

    void checkRule(Draft draft) {
        var today = companies.get().today();
        draft.setIfEmpty("startsOn", today);
        int groups = 0;
        for (var field : List.of("employeeId", "departmentId", "branchId")) if (draft.get(field) != null && ++groups > 1) draft.problem(field, "Choose one: an employee, a department or a branch. Leave all empty for everybody.");
        if (draft.get("endsOn") != null && draft.date("endsOn").isBefore(draft.date("startsOn"))) draft.problem("endsOn", "This is before the first day.");
        if (!draft.isNew() && draft.before().date("startsOn").isBefore(today)) {
            for (var field : List.of("startsOn", "weekId", "employeeId", "departmentId", "branchId")) if (!Objects.equals(draft.get(field), draft.before().get(field))) draft.problem(field, "This already began. Give it a last day, and add a new one after it.");
            var before = draft.before().date("endsOn");
            var after = draft.date("endsOn");
            if (!Objects.equals(before, after) && (before != null && before.isBefore(today) || after != null && after.isBefore(today.minusDays(1)))) draft.problem("endsOn", "Days that have passed stay as they were.");
        }
        if (!draft.problems().isEmpty() || draft.get("weekId") == null) return;
        var week = db.fetchOne("SELECT name FROM hr.week WHERE id = ?::uuid", draft.get("weekId"));
        var whom = draft.get("employeeId") != null ? people.get(draft.link("employeeId")).name() : draft.get("departmentId") != null ? name("platform.department", draft.link("departmentId")) : draft.get("branchId") != null ? name("platform.branch", draft.link("branchId")) : "Everybody";
        if (week != null) draft.set("name", whom + ": " + week.get(0) + " from " + companies.get().date(draft.date("startsOn")));
    }

    private String name(String table, UUID id) {
        var row = db.fetchOne("SELECT name FROM " + table + " WHERE id = ?::uuid", id);
        return row == null ? "" : row.get(0, String.class);
    }

    void ruleSaved(Rec rule) { leave.getObject().recount(rule.date("startsOn"), rule.date("endsOn"), rule.link("employeeId")); }

    void archiveRule(Rec rule) {
        if (rule.date("startsOn").isBefore(companies.get().today())) throw Problem.conflict("This already began, so the past needs it. Give it a last day instead.");
    }

    void holidaySaved(Rec holiday) { leave.getObject().recount(holiday.date("date"), holiday.date("date"), null); }

    /** Archiving is not saving, and it changes the days just as much. */
    @EventListener
    void archived(RecordChanged change) {
        if (!List.of(HOLIDAY, ROSTER, WEEK_RULE).contains(change.type()) || !List.of("archived", "restored").contains(change.action())) return;
        var record = Actor.withModuleRights(() -> records.getObject().get(change.type(), change.id()));
        switch (change.type()) {
            case HOLIDAY -> holidaySaved(record);
            case ROSTER -> rosterSaved(record);
            default -> ruleSaved(record);
        }
    }

    void checkHoliday(Draft draft) {
        if (draft.get("date") != null && draft.problems().isEmpty() && db.fetchOne("SELECT 1 FROM hr.holiday WHERE date = ?::date AND branch_id IS NOT DISTINCT FROM ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1",
                draft.get("date"), draft.get("branchId"), draft.isNew() ? null : draft.before().id()) != null) draft.problem("date", "There is already a holiday on this day.");
    }

    void checkBranchTime(Draft draft) {
        if (draft.get("branchId") != null) {
            draft.set("name", name("platform.branch", draft.link("branchId")));
            if (db.fetchOne("SELECT 1 FROM hr.branch_time WHERE branch_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", draft.get("branchId"), draft.isNew() ? null : draft.before().id()) != null) draft.problem("branchId", "This branch already has a time zone. Change that one.");
        }
        if (draft.get("timeZone") != null && !ZoneId.getAvailableZoneIds().contains(draft.text("timeZone"))) draft.problem("timeZone", "Write it like Asia/Dhaka or Europe/London.");
    }

    // ---- the roster

    void checkRoster(Draft draft) {
        var person = people.lock(draft.link("employeeId"));
        if (draft.get("day") == null) return;
        if (db.fetchOne("SELECT 1 FROM hr.roster WHERE employee_id = ?::uuid AND day = ?::date AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", person.id(), draft.get("day"), draft.isNew() ? null : draft.before().id()) != null) draft.problem("day", person.name() + " already has a line for this day. Change that one.");
        if (!person.employedOn(draft.date("day"))) draft.problem("day", person.name() + " does not work here on that day.");
        draft.set("name", person.name() + ", " + companies.get().date(draft.date("day")));
        draft.set("ownerId", person.userId());
    }

    void rosterSaved(Rec line) { leave.getObject().recount(line.date("day"), line.date("day"), line.link("employeeId")); }

    /** @param clear back to the person's usual week */
    void setRoster(UUID employee, LocalDate day, UUID shift, boolean clear) {
        if (day == null) throw Problem.invalidField("day", "Choose a day.");
        people.lock(employee);
        var store = records.getObject();
        var line = db.fetchOne("SELECT id FROM hr.roster WHERE employee_id = ?::uuid AND day = ?::date AND archived_at IS NULL", employee, day);
        Actor.withModuleRights(() -> {
            var values = new HashMap<String, Object>();
            values.put("shiftId", shift);
            if (clear && line != null) store.archive(ROSTER, line.get(0, UUID.class), true);
            else if (!clear && line != null) store.change(ROSTER, line.get(0, UUID.class), store.get(ROSTER, line.get(0, UUID.class)).version(), values);
            else if (!clear) {
                values.putAll(Map.of("employeeId", employee, "day", day));
                store.make(ROSTER, values);
            }
            return null;
        });
    }
}
