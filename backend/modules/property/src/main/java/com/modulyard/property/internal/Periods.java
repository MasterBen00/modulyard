package com.modulyard.property.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** The periods a lease is billed for. */
final class Periods {

    /** @param days in it, @param of the days of the whole period, more when the lease starts or ends inside it */
    record Period(LocalDate from, LocalDate to, long days, long of) {
        BigDecimal part(BigDecimal whole, int decimals) {
            return days == of ? whole : whole.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(of), decimals, RoundingMode.HALF_UP);
        }
    }

    private Periods() {}

    /** @param first the first day to bill; @param last the last day of the lease, or null; @param until only periods that start by then */
    static List<Period> of(LocalDate start, int months, boolean firstOfMonth, LocalDate first, LocalDate last, LocalDate until) {
        var anchor = firstOfMonth ? start.withDayOfMonth(1) : start;
        var found = new ArrayList<Period>();
        // Counted from the anchor each time, so a lease from the 31st comes back to the 31st after February.
        for (long k = Math.max(0, ChronoUnit.MONTHS.between(anchor, first) / months - 1); ; k++) {
            var from = anchor.plusMonths(k * months);
            var to = anchor.plusMonths((k + 1) * months).minusDays(1);
            if (last != null && from.isAfter(last)) break;
            var a = from.isBefore(first) ? first : from;
            var b = last != null && to.isAfter(last) ? last : to;
            if (a.isAfter(until)) break;
            if (!b.isBefore(a)) found.add(new Period(a, b, ChronoUnit.DAYS.between(a, b) + 1, ChronoUnit.DAYS.between(from, to) + 1));
        }
        return found;
    }
}
