package com.modulyard.delivery.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** Clock times such as 09:30 are the company's own; moments are kept in UTC. */
final class Clock {

    private Clock() {}

    static boolean isTime(String text) { return text != null && text.matches("([01][0-9]|2[0-3]):[0-5][0-9]"); }

    static Instant at(LocalDate date, String time, ZoneId zone) { return date.atTime(LocalTime.parse(time)).atZone(zone).toInstant(); }

    static OffsetDateTime utc(Instant moment) { return moment == null ? null : moment.atOffset(ZoneOffset.UTC); }

    static Instant instant(OffsetDateTime moment) { return moment == null ? null : moment.toInstant(); }

    static String time(Instant moment, ZoneId zone) { return moment.atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm")); }

    static long minutes(Instant from, Instant to) { return Math.round((to.toEpochMilli() - from.toEpochMilli()) / 60_000.0); }

    /** The moment from which a job is late: the end of its time window, or of its day. */
    static Instant due(LocalDate date, String windowTo, ZoneId zone) { return windowTo == null ? date.plusDays(1).atStartOfDay(zone).toInstant() : at(date, windowTo, zone); }

    /** "between 09:00 and 12:00", or nothing without a window. */
    static String window(String from, String to) { return from != null && to != null ? "between " + from + " and " + to : from != null ? "after " + from : to != null ? "before " + to : ""; }
}
