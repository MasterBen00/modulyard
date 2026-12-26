package com.modulyard.helpdesk.internal;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Counts working time: opening hours, holidays, pauses and clock changes. It knows no database and no "now".
 * Each running target keeps its own copy, so changing the hours later does not move what was promised.
 */
public record WorkClock(String zone, List<Open> open, List<Holiday> holidays) {

    /** @param from such as "09:00"; @param to such as "17:30", or "24:00" for midnight */
    public record Open(DayOfWeek day, String from, String to) {}
    public record Holiday(LocalDate date, String title) {}
    /** @param to null while it still goes on */
    public record Pause(Instant from, Instant to) {}
    /** One stretch that counted. For a holiday nothing counted, and it lasts the hours that would have been open. */
    public record Step(Instant from, Instant to, String holiday) {
        /** Exact. Cutting each stretch to whole seconds would lose one at every midnight. */
        Duration length() { return holiday == null ? Duration.between(from, to) : Duration.ZERO; }
        long seconds() { return length().toSeconds(); }
    }

    private static final int TEN_YEARS = 3660;

    /** When this much work is done. */
    public Instant until(Instant start, Duration work, List<Pause> pauses) {
        return steps(start, work, pauses).getLast().to();
    }

    /** The working time between two moments, without the pauses. */
    public Duration between(Instant start, Instant end, List<Pause> pauses) {
        return sum(walk(start, end, null, pauses));
    }

    /** What counted on the way to the target, with the holidays that were skipped. The last one ends when the work is done. */
    public List<Step> steps(Instant start, Duration work, List<Pause> pauses) {
        var steps = walk(start, null, work, pauses);
        if (sum(steps).compareTo(work) < 0) throw new IllegalStateException("These working hours never reach the target");
        return steps;
    }

    public List<Step> steps(Instant start, Instant end, List<Pause> pauses) {
        return walk(start, end, null, pauses);
    }

    private static Duration sum(List<Step> steps) { return steps.stream().map(Step::length).reduce(Duration.ZERO, Duration::plus); }

    private List<Step> walk(Instant start, Instant end, Duration left, List<Pause> pauses) {
        var steps = new ArrayList<Step>();
        var date = start.atZone(ZoneId.of(zone)).toLocalDate();
        for (int i = 0; i < TEN_YEARS; i++, date = date.plusDays(1)) {
            var holiday = holiday(date);
            for (var hours : openOn(date)) {
                var from = later(hours.from(), start);
                var to = end == null || hours.to().isBefore(end) ? hours.to() : end;
                if (end != null && !hours.from().isBefore(end)) return steps;
                if (!to.isAfter(from)) continue;
                if (holiday != null) {
                    steps.add(new Step(from, to, holiday));
                    continue;
                }
                for (var part : without(new Step(from, to, null), pauses)) {
                    if (left != null && part.length().compareTo(left) >= 0) {
                        steps.add(new Step(part.from(), part.from().plus(left), null));
                        return steps;
                    }
                    steps.add(part);
                    if (left != null) left = left.minus(part.length());
                }
            }
            if (end != null && !at(date.plusDays(1), "00:00").isBefore(end)) return steps;
        }
        return steps;
    }

    private String holiday(LocalDate date) {
        return holidays.stream().filter(h -> h.date().equals(date)).map(Holiday::title).findFirst().orElse(null);
    }

    private List<Step> openOn(LocalDate date) {
        return open.stream().filter(o -> o.day() == date.getDayOfWeek()).sorted(Comparator.comparing(Open::from))
                .map(o -> new Step(at(date, o.from()), at(date, o.to()), null)).filter(s -> s.to().isAfter(s.from())).toList();
    }

    /** A time that the clock change skips means the moment of the change. One that comes twice means the first. */
    private Instant at(LocalDate date, String time) {
        var id = ZoneId.of(zone);
        var local = time.equals("24:00") ? date.plusDays(1).atStartOfDay() : date.atTime(LocalTime.parse(time));
        var change = id.getRules().getTransition(local);
        return change != null && change.isGap() ? change.getInstant() : local.atZone(id).toInstant();
    }

    private static List<Step> without(Step hours, List<Pause> pauses) {
        var parts = new ArrayList<Step>();
        var from = hours.from();
        for (var pause : pauses.stream().sorted(Comparator.comparing(Pause::from)).toList()) {
            if (pause.to() != null && !pause.to().isAfter(from)) continue;
            if (!pause.from().isBefore(hours.to())) break;
            if (pause.from().isAfter(from)) parts.add(new Step(from, pause.from(), null));
            if (pause.to() == null) return parts;
            from = later(from, pause.to());
        }
        if (hours.to().isAfter(from)) parts.add(new Step(from, hours.to(), null));
        return parts;
    }

    private static Instant later(Instant a, Instant b) { return a.isAfter(b) ? a : b; }
}
