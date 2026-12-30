package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A first working week with the smallest yearly leave of the law, for India, the United Kingdom, the United States and the European Union. Bangladesh has its own. */
@Component
class CountryStart {

    static final LocalDate READ_ON = LocalDate.of(2026, 12, 30);
    private static final String CHECK = " Read on 30 December 2026. No lawyer has checked this.";
    private static final Set<String> EUROPEAN_UNION = Set.of("AT", "BE", "BG", "CY", "CZ", "DE", "DK", "EE", "GR", "ES", "FI", "FR", "HR", "HU", "IE", "IT", "LT", "LU", "LV", "MT", "NL", "PL", "PT", "RO", "SE", "SI", "SK");

    record Wish(LocalDate startsOn, String shiftStarts, String shiftEnds, Integer breakMinutes, List<DayOfWeek> workDays) {}
    /** @param law what it makes, in words, or null when this country has no start here */
    record About(String law, boolean done, LocalDate readOn) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;

    CountryStart(DSLContext db, Records records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    About about() {
        var country = companies.get().countryCode();
        var law = switch (country) {
            case "GB" -> "Yearly leave of 5.6 weeks, at most 28 days. Public holidays can be part of it (GOV.UK, Holiday entitlement).";
            case "IN" -> "One day of leave for every 20 days worked, for people who worked 180 days in the calendar year, and at most 30 days carried on (Occupational Safety, Health and Working Conditions Code 2020). Your state can have other rules.";
            case "US" -> "No leave, as no law of the whole country gives paid holidays or sick days (U.S. Department of Labor). Many states and towns do. Add your own kinds of leave.";
            default -> EUROPEAN_UNION.contains(country) ? "Yearly leave of 4 weeks, the least in the European Union (Directive 2003/88/EC, article 7). Many countries give more, so check yours and change it." : null;
        };
        return new About(law, db.fetchOne("SELECT 1 FROM hr.leave_type LIMIT 1") != null || db.fetchOne("SELECT 1 FROM hr.week_rule LIMIT 1") != null, READ_ON);
    }

    void start(Wish wish) {
        Actor.current().require(Settings.MANAGE);
        var about = about();
        if (about.law() == null) throw Problem.invalid("There is no start for your country yet. Add a shift, a week and your kinds of leave yourself.");
        if (about.done()) throw Problem.conflict("There are already kinds of leave or working weeks. Change those instead.");
        if (wish.startsOn() == null) throw Problem.invalidField("startsOn", "Choose the first day.");
        time("shiftStarts", wish.shiftStarts());
        time("shiftEnds", wish.shiftEnds());
        if (!LocalTime.parse(wish.shiftEnds()).isAfter(LocalTime.parse(wish.shiftStarts()))) throw Problem.invalidField("shiftEnds", "This must be after the start. Add shifts through the night under Shifts.");
        int pause = wish.breakMinutes() == null ? 0 : wish.breakMinutes();
        if (pause < 0 || pause > 240) throw Problem.invalidField("breakMinutes", "Use between 0 and 240.");
        var days = wish.workDays() == null ? List.<DayOfWeek>of() : wish.workDays().stream().distinct().sorted().toList();
        if (days.isEmpty()) throw Problem.invalidField("workDays", "Choose the days people work.");

        var shift = make(SHIFT, Map.of("name", "Whole day", "starts", wish.shiftStarts(), "ends", wish.shiftEnds(), "breakMinutes", pause));
        var week = make(WEEK, Map.of("name", "Usual week", "days", days.stream().map(d -> Map.of("weekday", d.name(), "shiftId", shift)).toList()));
        make(WEEK_RULE, Map.of("weekId", week, "startsOn", wish.startsOn()));

        var country = companies.get().countryCode();
        if (country.equals("US")) return;
        var leave = make(LEAVE_TYPE, Map.of("name", "Annual leave", "paid", true, "counts", "WORK_DAYS", "halfDays", true, "note", about.law() + CHECK));
        var rule = new HashMap<String, Object>(Map.of("leaveTypeId", leave, "startsOn", wish.startsOn(), "how", country.equals("IN") ? "WORKED" : "YEARLY"));
        if (country.equals("IN")) rule.putAll(Map.of("workedDays", 20, "carryOver", new BigDecimal(30)));
        else rule.putAll(Map.of("daysAYear", weeks(country, days.size()), "partYear", true));
        make(LEAVE_RULE, rule);
    }

    /** Weeks of leave as days, for people who work so many days a week. */
    static BigDecimal weeks(String country, int days) {
        return country.equals("GB") ? new BigDecimal("5.6").multiply(BigDecimal.valueOf(days)).min(new BigDecimal(28)).stripTrailingZeros() : BigDecimal.valueOf(4L * days);
    }

    private static void time(String field, String text) {
        if (text == null || !text.matches("([01]\\d|2[0-3]):[0-5]\\d")) throw Problem.invalidField(field, "Write the time like 09:00.");
    }

    /** The permission to change HR settings was checked. */
    private UUID make(String type, Map<String, Object> values) { return Actor.withModuleRights(() -> records.create(type, values)); }
}
