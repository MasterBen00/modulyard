package com.modulyard;

import com.modulyard.platform.Today;
import java.time.LocalDate;
import java.util.function.Consumer;

/** Many days of a company, for modules without books. On each day that is visited the morning work is done first. */
final class Mornings {

    private Mornings() {}

    /** The morning work of today. The weekly look at the figures of every other company in this database is left out, as it takes long and is tested elsewhere. */
    static void of(IntegrationTest.Browser owner) {
        owner.daily();
        IntegrationTest.everything().sql("DELETE FROM platform.job WHERE kind = 'reports.unusual' AND status = 'waiting'").update();
    }

    /** @param every how many days lie between two visits; the first day of a month and the last day of all are always visited */
    static void live(IntegrationTest.Browser owner, LocalDate from, LocalDate until, int every, Consumer<LocalDate> work) {
        int n = 0;
        for (var day = from; !day.isAfter(until); day = day.plusDays(1)) {
            if (n++ % every != 0 && day.getDayOfMonth() != 1 && !day.equals(until)) continue;
            try (var ignored = Today.pretend(day)) {
                of(owner);
                work.accept(day);
            } catch (Throwable e) {
                throw new AssertionError("On " + day + ": " + e.getMessage(), e);
            }
        }
    }
}
