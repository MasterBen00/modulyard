package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.helpdesk.internal.WorkClock;
import com.modulyard.helpdesk.internal.WorkClock.Holiday;
import com.modulyard.helpdesk.internal.WorkClock.Open;
import com.modulyard.helpdesk.internal.WorkClock.Pause;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class HelpdeskClockTest {

    private static final String LONDON = "Europe/London", DHAKA = "Asia/Dhaka", NEW_YORK = "America/New_York";

    private static WorkClock office(String zone, Holiday... holidays) {
        return new WorkClock(zone, List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY).stream().map(d -> new Open(d, "09:00", "17:00")).toList(), List.of(holidays));
    }

    private static WorkClock always(String zone, String from, String to) {
        return new WorkClock(zone, Arrays.stream(DayOfWeek.values()).map(d -> new Open(d, from, to)).toList(), List.of());
    }

    private static Instant at(String zone, String local) { return LocalDateTime.parse(local).atZone(ZoneId.of(zone)).toInstant(); }
    private static Duration hours(double hours) { return Duration.ofMinutes(Math.round(hours * 60)); }

    @Test
    void timeOutsideWorkingHoursDoesNotCount() {
        var clock = office(DHAKA);
        // 2026-12-24 is a Thursday.
        assertThat(clock.until(at(DHAKA, "2026-12-24T10:00"), hours(4), List.of())).isEqualTo(at(DHAKA, "2026-12-24T14:00"));
        assertThat(clock.until(at(DHAKA, "2026-12-24T15:00"), hours(4), List.of())).isEqualTo(at(DHAKA, "2026-12-25T11:00"));
        assertThat(clock.until(at(DHAKA, "2026-12-25T16:00"), hours(4), List.of())).isEqualTo(at(DHAKA, "2026-12-28T12:00"));
        assertThat(clock.until(at(DHAKA, "2026-12-26T03:00"), hours(1), List.of())).isEqualTo(at(DHAKA, "2026-12-28T10:00"));
        // A full day ends when the day ends, not the next morning.
        assertThat(clock.until(at(DHAKA, "2026-12-24T09:00"), hours(8), List.of())).isEqualTo(at(DHAKA, "2026-12-24T17:00"));
        assertThat(clock.between(at(DHAKA, "2026-12-24T16:00"), at(DHAKA, "2026-12-28T09:30"), List.of())).isEqualTo(hours(9.5));
        assertThat(clock.between(at(DHAKA, "2026-12-26T00:00"), at(DHAKA, "2026-12-27T00:00"), List.of())).isZero();
    }

    @Test
    void holidaysAreSkippedAndNamed() {
        var clock = office(LONDON, new Holiday(LocalDate.parse("2026-12-25"), "Christmas Day"));
        var steps = clock.steps(at(LONDON, "2026-12-24T16:00"), hours(2), List.of());
        assertThat(steps.getLast().to()).isEqualTo(at(LONDON, "2026-12-28T10:00"));
        assertThat(steps).extracting(WorkClock.Step::holiday).containsExactly(null, "Christmas Day", null);
    }

    @Test
    void lunchBreaksAreWorkedAround() {
        var clock = new WorkClock(LONDON, List.of(new Open(DayOfWeek.THURSDAY, "13:00", "17:00"), new Open(DayOfWeek.THURSDAY, "09:00", "12:00")), List.of());
        assertThat(clock.until(at(LONDON, "2026-12-24T11:00"), hours(2), List.of())).isEqualTo(at(LONDON, "2026-12-24T14:00"));
    }

    @Test
    void waitingForTheCustomerMovesTheTarget() {
        var clock = office(DHAKA);
        var start = at(DHAKA, "2026-12-21T09:00");
        assertThat(clock.until(start, hours(4), List.of(new Pause(at(DHAKA, "2026-12-21T10:00"), at(DHAKA, "2026-12-21T12:00"))))).isEqualTo(at(DHAKA, "2026-12-21T15:00"));
        // A pause over night costs only the working hours inside it.
        assertThat(clock.until(start, hours(4), List.of(new Pause(at(DHAKA, "2026-12-21T12:00"), at(DHAKA, "2026-12-22T10:00"))))).isEqualTo(at(DHAKA, "2026-12-22T11:00"));
        // A pause that was over before the start changes nothing.
        assertThat(clock.until(start, hours(4), List.of(new Pause(at(DHAKA, "2026-12-18T10:00"), at(DHAKA, "2026-12-18T12:00"))))).isEqualTo(at(DHAKA, "2026-12-21T13:00"));
        assertThat(clock.between(start, at(DHAKA, "2026-12-21T16:00"), List.of(new Pause(at(DHAKA, "2026-12-21T10:00"), null)))).isEqualTo(hours(1));
    }

    @Test
    void theClockChangeInSpringMakesTheNightShorter() {
        var clock = always(LONDON, "00:00", "24:00");
        // On 29 March 2026 the clock goes from 01:00 to 02:00.
        assertThat(clock.between(at(LONDON, "2026-03-29T00:00"), at(LONDON, "2026-03-30T00:00"), List.of())).isEqualTo(hours(23));
        assertThat(clock.until(at(LONDON, "2026-03-29T00:30"), hours(1), List.of())).isEqualTo(at(LONDON, "2026-03-29T02:30"));
        // Hours that start inside the missing hour start when the clock changes.
        assertThat(always(LONDON, "01:30", "04:00").until(at(LONDON, "2026-03-29T00:00"), hours(1), List.of())).isEqualTo(at(LONDON, "2026-03-29T03:00"));
        assertThat(always(LONDON, "00:00", "01:30").between(at(LONDON, "2026-03-29T00:00"), at(LONDON, "2026-03-29T12:00"), List.of())).isEqualTo(hours(1));
    }

    @Test
    void theClockChangeInAutumnMakesTheNightLonger() {
        var clock = always(LONDON, "00:00", "24:00");
        assertThat(clock.between(at(LONDON, "2026-10-25T00:00"), at(LONDON, "2026-10-26T00:00"), List.of())).isEqualTo(hours(25));
        assertThat(always(NEW_YORK, "00:00", "04:00").between(at(NEW_YORK, "2026-11-01T00:00"), at(NEW_YORK, "2026-11-01T12:00"), List.of())).isEqualTo(hours(5));
    }

    /** Nine o'clock stays nine o'clock on the wall, whatever happens at the weekend. */
    @Test
    void officeHoursFollowTheWallClockAcrossAChange() {
        for (var days : List.of(List.of("2026-03-27", "2026-03-30"), List.of("2026-10-23", "2026-10-26"))) {
            assertThat(office(LONDON).until(at(LONDON, days.get(0) + "T16:00"), hours(2), List.of())).isEqualTo(at(LONDON, days.get(1) + "T10:00"));
        }
    }

    @Test
    void hoursThatAreNeverOpenAreReported() {
        assertThatThrownBy(() -> new WorkClock(DHAKA, List.of(), List.of()).until(Instant.parse("2026-01-01T00:00:00Z"), hours(1), List.of())).isInstanceOf(IllegalStateException.class);
    }

    /** Counting forward and counting back must agree for any start, length and pauses. */
    @Test
    void bothDirectionsAgree() {
        var random = new Random(9);
        for (int i = 0; i < 2000; i++) {
            var zone = List.of(LONDON, DHAKA, NEW_YORK, "Australia/Lord_Howe").get(random.nextInt(4));
            var clock = random.nextBoolean() ? office(zone, new Holiday(LocalDate.parse("2026-03-30"), "Off")) : always(zone, "00:00", "24:00");
            var start = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(random.nextInt(365 * 24 * 3600));
            var pauses = new ArrayList<Pause>();
            var from = start;
            for (int p = random.nextInt(3); p > 0; p--) {
                from = from.plusSeconds(1 + random.nextInt(100_000));
                var to = from.plusSeconds(random.nextInt(200_000));
                pauses.add(new Pause(from, to));
                from = to;
            }
            var work = Duration.ofMinutes(1 + random.nextInt(4000));
            var due = clock.until(start, work, pauses);
            assertThat(clock.between(start, due, pauses)).as("%s from %s with %s", zone, start, pauses).isEqualTo(work);
            assertThat(clock.between(start, due.minusSeconds(1), pauses)).isLessThan(work);
        }
    }
}
