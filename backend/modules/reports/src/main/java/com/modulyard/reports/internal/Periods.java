package com.modulyard.reports.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.insight.Figure.Period;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Turns "this month" into days, and finds the days to compare them with. */
final class Periods {

    private Periods() {}

    /** @param months how far back the period before is, or 0 when it is counted in days */
    record Span(LocalDate from, LocalDate to, int months, int days) {

        Period period() { return new Period(from, to); }

        /** The period just before. A month that is not over is compared with the same number of days of the month before. */
        Span before() { return months > 0 ? back(months) : new Span(from.minusDays(days), to.minusDays(days), 0, days); }
        Span yearBefore() { return back(12); }

        private Span back(int n) {
            return new Span(from.minusMonths(n), whole(to) ? to.plusDays(1).minusMonths(n).minusDays(1) : to.minusMonths(n), n, 0);
        }

        private static boolean whole(LocalDate day) { return day.plusDays(1).getDayOfMonth() == 1; }

        /** Moves a day of the earlier period to its partner in this one. */
        LocalDate forward(LocalDate day) { return months > 0 ? day.plusMonths(months) : day.plusDays(days); }
    }

    /** @param from and to only for CUSTOM */
    static Span of(String preset, LocalDate from, LocalDate to, Company company) {
        var today = company.today();
        var month = today.withDayOfMonth(1);
        var year = company.yearStart(today);
        var quarter = year.plusMonths(ChronoUnit.MONTHS.between(year, month) / 3 * 3);
        return switch (preset == null ? "THIS_MONTH" : preset) {
            case "TODAY" -> days(today, today);
            case "YESTERDAY" -> days(today.minusDays(1), today.minusDays(1));
            case "LAST_7" -> days(today.minusDays(6), today);
            case "LAST_30" -> days(today.minusDays(29), today);
            case "THIS_MONTH" -> new Span(month, today, 1, 0);
            case "LAST_MONTH" -> new Span(month.minusMonths(1), month.minusDays(1), 1, 0);
            case "THIS_QUARTER" -> new Span(quarter, today, 3, 0);
            case "LAST_QUARTER" -> new Span(quarter.minusMonths(3), quarter.minusDays(1), 3, 0);
            case "LAST_12" -> new Span(month.minusMonths(11), today, 12, 0);
            case "THIS_YEAR" -> new Span(year, today, 12, 0);
            case "LAST_YEAR" -> new Span(year.minusYears(1), year.minusDays(1), 12, 0);
            case "CUSTOM" -> {
                if (from == null || to == null) throw Problem.invalid("Choose the first and the last day.");
                if (to.isBefore(from)) throw Problem.invalid("The last day is before the first.");
                if (ChronoUnit.DAYS.between(from, to) > 366 * 20) throw Problem.invalid("Choose at most 20 years.");
                boolean whole = from.getDayOfMonth() == 1 && Span.whole(to);
                yield whole ? new Span(from, to, (int) ChronoUnit.MONTHS.between(from, to.plusDays(1)), 0) : days(from, to);
            }
            default -> throw Problem.invalid("This period is not known: " + preset);
        };
    }

    private static Span days(LocalDate from, LocalDate to) { return new Span(from, to, 0, (int) ChronoUnit.DAYS.between(from, to) + 1); }

    static LocalDate start(String step, LocalDate day) {
        return switch (step) {
            case "WEEK" -> day.minusDays(day.getDayOfWeek().getValue() - 1);
            case "MONTH" -> day.withDayOfMonth(1);
            case "QUARTER" -> day.withDayOfMonth(1).withMonth((day.getMonthValue() - 1) / 3 * 3 + 1);
            case "YEAR" -> day.withDayOfYear(1);
            default -> day;
        };
    }

    static LocalDate next(String step, LocalDate start) {
        return switch (step) {
            case "WEEK" -> start.plusWeeks(1);
            case "MONTH" -> start.plusMonths(1);
            case "QUARTER" -> start.plusMonths(3);
            case "YEAR" -> start.plusYears(1);
            default -> start.plusDays(1);
        };
    }
}
