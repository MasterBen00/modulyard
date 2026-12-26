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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * Starting settings from chapter 9 of the Bangladesh Labour Act 2006, read on 24 December 2026 with the changes up to the Bangladesh Labour
 * (Amendment) Act 2026. The sources are in docs/modules/07-hr-payroll.md. A professional must review them before anybody relies on them.
 */
@Component
class BangladeshStart {

    static final LocalDate READ_ON = LocalDate.of(2026, 12, 24);
    /** The day the amendment that these figures include was published. */
    private static final LocalDate SINCE = LocalDate.of(2026, 4, 10);
    private static final String CHECK = " Have a professional review this.";

    /** @param factory a factory or industry: one day off a week. Otherwise a shop or office: one and a half */
    record Wish(LocalDate startsOn, String shiftStarts, boolean factory, DayOfWeek dayOff, DayOfWeek halfDay) {}
    record About(boolean offered, boolean done, LocalDate readOn) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;

    BangladeshStart(DSLContext db, Records records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    About about() {
        return new About(companies.get().countryCode().equals("BD"), db.fetchOne("SELECT 1 FROM hr.leave_type LIMIT 1") != null || db.fetchOne("SELECT 1 FROM hr.week_rule LIMIT 1") != null, READ_ON);
    }

    void start(Wish wish) {
        Actor.current().require(Settings.MANAGE);
        var about = about();
        if (!about.offered()) throw Problem.invalid("These settings are for companies in Bangladesh.");
        if (about.done()) throw Problem.conflict("There are already kinds of leave or working weeks. Change those instead.");
        var on = wish.startsOn();
        if (on == null || on.isBefore(SINCE)) throw Problem.invalidField("startsOn", "Choose a day from " + companies.get().date(SINCE) + " on. These figures are the law since then.");
        if (wish.shiftStarts() == null || !wish.shiftStarts().matches("([01]\\d|2[0-3]):[0-5]\\d")) throw Problem.invalidField("shiftStarts", "Write the time like 09:00.");
        if (wish.dayOff() == null) throw Problem.invalidField("dayOff", "Choose the weekly day off. The law does not name one.");
        if (!wish.factory() && (wish.halfDay() == null || wish.halfDay() == wish.dayOff())) throw Problem.invalidField("halfDay", "Choose the half day off. A shop or office has one and a half days off a week.");

        var starts = LocalTime.parse(wish.shiftStarts());
        // Section 100: 8 hours a day. Section 101: a break of one hour when the work is longer than six.
        var full = make(SHIFT, "name", "Whole day", "starts", starts.toString(), "ends", starts.plusHours(9).toString(), "breakMinutes", 60);
        var half = wish.factory() ? null : make(SHIFT, "name", "Half day", "starts", starts.toString(), "ends", starts.plusHours(4).toString(), "breakMinutes", 0);
        var days = new ArrayList<Map<String, Object>>();
        for (var day : DayOfWeek.values()) if (day != wish.dayOff()) days.add(Map.of("weekday", day.name(), "shiftId", !wish.factory() && day == wish.halfDay() ? half : full));
        make(WEEK_RULE, "weekId", make(WEEK, "name", "Usual week", "days", days), "startsOn", on);

        var casual = make(LEAVE_TYPE, "name", "Casual leave", "paid", true, "counts", "WORK_DAYS", "halfDays", false, "note", "Labour Act 2006, section 115: 10 days in a calendar year with full wages, not carried over." + CHECK);
        rule(casual, on, "YEARLY", "daysAYear", 10, "carryOver", 0);
        var sick = make(LEAVE_TYPE, "name", "Sick leave", "paid", true, "counts", "WORK_DAYS", "halfDays", false, "note", "Labour Act 2006, section 116: 14 days in a calendar year with full wages, with a medical certificate, not carried over." + CHECK);
        rule(sick, on, "YEARLY", "daysAYear", 14, "carryOver", 0);
        var annual = make(LEAVE_TYPE, "name", "Annual leave", "paid", true, "counts", "ALL_DAYS", "halfDays", false,
                "note", "Labour Act 2006, section 117: after one year of service, 1 day for every 18 days worked in the 12 months before, up to a balance of " + (wish.factory() ? 40 : 60) + ". Holidays inside the leave count." + CHECK);
        rule(annual, on, "WORKED", "workedDays", 18, "most", wish.factory() ? 40 : 60);
        make(LEAVE_TYPE, "name", "Maternity leave", "paid", true, "counts", "ALL_DAYS", "halfDays", false, "note", "Labour Act 2006, chapter 4, as amended in 2026: 60 days before and 60 days after the birth. Who has a right to it is for you to check; then add the days in the leave ledger." + CHECK);
    }

    private void rule(UUID type, LocalDate on, String how, Object... more) {
        var values = new HashMap<String, Object>(Map.of("leaveTypeId", type, "startsOn", on, "how", how));
        for (int i = 0; i < more.length; i += 2) values.put((String) more[i], more[i + 1] instanceof Integer n && !more[i].equals("workedDays") ? BigDecimal.valueOf(n) : more[i + 1]);
        create(LEAVE_RULE, values);
    }

    private UUID make(String type, Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return create(type, values);
    }

    /** The permission to change HR settings was checked. */
    private UUID create(String type, Map<String, Object> values) { return Actor.withModuleRights(() -> records.create(type, values)); }
}
