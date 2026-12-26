package com.modulyard.platform;

import java.time.LocalDate;
import java.time.ZoneId;

/** Which day it is. Tests can pretend it is another one. */
public final class Today {

    private static volatile LocalDate pretended;

    private Today() {}

    public static LocalDate in(ZoneId zone) {
        var day = pretended;
        return day == null ? LocalDate.now(zone) : day;
    }

    /** For tests only: makes it this day everywhere, until the result is closed. Sign-ins and jobs keep the real time. */
    public static AutoCloseable pretend(LocalDate day) {
        pretended = day;
        return () -> pretended = null;
    }
}
