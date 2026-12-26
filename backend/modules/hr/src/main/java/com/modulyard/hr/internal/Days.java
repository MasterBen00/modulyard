package com.modulyard.hr.internal;

import com.modulyard.hr.WorkRecords.Day;
import com.modulyard.hr.WorkRecords.Totals;
import com.modulyard.hr.internal.Clock.Session;
import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Puts plan, attendance and leave together into the figures of each day. What each one means is written at {@link Day}. */
@Component
class Days {

    record Off(String part, boolean paid) {}
    private record Key(UUID employee, LocalDate day) {}

    private final DSLContext db;
    private final Planning planning;

    Days(DSLContext db, Planning planning) {
        this.db = db;
        this.planning = planning;
    }

    Map<UUID, List<Day>> of(List<Person> people, LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) throw Problem.invalidField("to", "Choose a last day that is not before the first.");
        if (from.plusDays(400).isBefore(to)) throw Problem.invalidField("to", "Choose at most 400 days.");
        var ids = people.stream().map(Person::id).toArray(UUID[]::new);
        var book = planning.book(List.of(ids), from, to);
        var sessions = new HashMap<Key, List<Session>>();
        db.fetch("SELECT employee_id, id, day, started_at, ended_at, source FROM hr.attendance WHERE archived_at IS NULL AND employee_id = ANY(?::uuid[]) AND day BETWEEN ?::date AND ?::date ORDER BY coalesce(started_at, ended_at)", ids, from, to)
                .forEach(r -> sessions.computeIfAbsent(new Key(r.get(0, UUID.class), r.get(2, LocalDate.class)), k -> new ArrayList<>())
                        .add(new Session(r.get(1, UUID.class), r.get(2, LocalDate.class), Clock.instant(r.get(3, OffsetDateTime.class)), Clock.instant(r.get(4, OffsetDateTime.class)), r.get(5, String.class))));
        var leave = new HashMap<Key, List<Off>>();
        db.fetch("""
                SELECT r.employee_id, d.day, d.part, t.paid FROM hr.leave_day d JOIN hr.leave_request r ON r.id = d.request_id JOIN hr.leave_type t ON t.id = r.leave_type_id
                 WHERE r.state = 'APPROVED' AND r.employee_id = ANY(?::uuid[]) AND d.day BETWEEN ?::date AND ?::date""", ids, from, to)
                .forEach(r -> leave.computeIfAbsent(new Key(r.get(0, UUID.class), r.get(1, LocalDate.class)), k -> new ArrayList<>()).add(new Off(r.get(2, String.class), r.get(3, Boolean.class))));
        var now = Instant.now();
        var result = new HashMap<UUID, List<Day>>();
        for (var person : people) {
            var days = new ArrayList<Day>();
            for (var day = from; !day.isAfter(to); day = day.plusDays(1)) {
                var key = new Key(person.id(), day);
                if (book.employed(person, day)) days.add(figure(book.day(person.id(), day), sessions.getOrDefault(key, List.of()), leave.getOrDefault(key, List.of()), now));
            }
            result.put(person.id(), days);
        }
        return result;
    }

    private static int minutes(Instant from, Instant to) { return from.isBefore(to) ? (int) Duration.between(from, to).toMinutes() : 0; }

    static Day figure(Planning.Plan plan, List<Session> sessions, List<Off> leave, Instant now) {
        var paid = leave.stream().filter(Off::paid).map(Days::size).reduce(BigDecimal.ZERO, BigDecimal::add);
        var unpaid = leave.stream().filter(l -> !l.paid()).map(Days::size).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean firstOff = leave.stream().anyMatch(l -> !l.part().equals("SECOND")), secondOff = leave.stream().anyMatch(l -> !l.part().equals("FIRST"));
        boolean allOff = firstOff && secondOff, halfOff = firstOff != secondOff;
        boolean incomplete = sessions.stream().anyMatch(s -> s.from() == null || s.to() == null);
        var shift = plan.shift();
        int present = 0, gaps = 0, planned = 0, expected = 0, late = 0, early = 0, pause = 0;
        var absent = BigDecimal.ZERO;
        Instant starts = null, ends = null;
        if (shift != null) {
            starts = shift.startsAt(plan.date(), plan.zone());
            ends = shift.endsAt(plan.date(), plan.zone());
            planned = shift.minutes(plan.date(), plan.zone()) - shift.breakMinutes();
            expected = allOff ? 0 : halfOff ? planned / 2 : planned;
            var midday = starts.plus(Duration.between(starts, ends).dividedBy(2));
            if (halfOff && firstOff) starts = midday;
            if (halfOff && secondOff) ends = midday;
        }
        Instant left = null;
        for (var s : sessions) {
            if (s.from() == null || s.to() == null) continue;
            var from = starts != null && !shift.countEarly() && s.from().isBefore(starts) ? starts : s.from();
            present += minutes(from, s.to());
            if (left != null) gaps += minutes(left, s.from());
            left = s.to();
        }
        if (shift != null) {
            int half = minutes(starts, ends) / 2;
            pause = Math.max(0, Math.min((halfOff ? shift.breakMinutes() / 2 : shift.breakMinutes()) - gaps, present - half));
            if (!allOff && !sessions.isEmpty()) {
                var first = sessions.getFirst().from();
                var last = sessions.getLast().to();
                if (first != null) late = beyond(minutes(starts, first.isAfter(ends) ? ends : first), shift.graceMinutes());
                if (last != null) early = beyond(minutes(last.isBefore(starts) ? starts : last, ends), shift.graceMinutes());
            }
            if (sessions.isEmpty() && !allOff && now.isAfter(ends)) absent = halfOff ? Leave.HALF : BigDecimal.ONE;
        }
        int worked = present - pause;
        int over = plan.planned() || plan.holiday() != null ? worked - expected : 0;
        if (over <= 0 || shift != null && over < shift.overtimeAfter()) over = 0;
        return new Day(plan.date(), shift == null ? null : shift.name(), planned, expected, present, worked, late, early, over, plan.dayOff(), plan.holiday(), paid, unpaid, absent, incomplete);
    }

    private static int beyond(int minutes, int free) { return minutes > free ? minutes : 0; }
    private static BigDecimal size(Off off) { return off.part().equals("FULL") ? BigDecimal.ONE : Leave.HALF; }

    static Totals add(List<Day> days) {
        return new Totals((int) days.stream().filter(d -> d.shift() != null).count(), (int) days.stream().filter(d -> d.presentMinutes() > 0).count(), days.stream().mapToInt(Day::plannedMinutes).sum(), days.stream().mapToInt(Day::expectedMinutes).sum(),
                days.stream().mapToInt(Day::workedMinutes).sum(), days.stream().mapToInt(Day::lateMinutes).sum(), days.stream().mapToInt(Day::earlyMinutes).sum(), days.stream().mapToInt(Day::overtimeMinutes).sum(),
                days.stream().filter(Day::dayOff).mapToInt(Day::workedMinutes).sum(), days.stream().filter(d -> d.holiday() != null).mapToInt(Day::workedMinutes).sum(),
                (int) days.stream().filter(Day::dayOff).count(), (int) days.stream().filter(d -> d.holiday() != null).count(), sum(days, Day::paidLeave), sum(days, Day::unpaidLeave), sum(days, Day::absent), (int) days.stream().filter(Day::incomplete).count());
    }

    private static BigDecimal sum(List<Day> days, java.util.function.Function<Day, BigDecimal> what) { return days.stream().map(what).reduce(BigDecimal.ZERO, BigDecimal::add); }
}
