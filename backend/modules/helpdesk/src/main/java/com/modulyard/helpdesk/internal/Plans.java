package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Working hours and service targets: checks them, and reads what counts for a new ticket. */
@Component
class Plans {

    /** @param firstReply and solution in minutes, or null when nothing was promised */
    record Goal(String plan, Integer firstReply, Integer solution, WorkClock clock) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final SupportPlans support;

    Plans(DSLContext db, Company.Current companies, SupportPlans support) {
        this.support = support;
        this.db = db;
        this.companies = companies;
    }

    void checkHours(Draft d) {
        d.setIfEmpty("timeZone", companies.get().timeZone().getId());
        try {
            d.set("timeZone", ZoneId.of(d.text("timeZone")).getId());
        } catch (DateTimeException e) {
            d.problem("timeZone", "Write it like Asia/Dhaka or Europe/London.");
        }
        var days = d.lines("days");
        if (days.isEmpty()) d.problem("days", "Add at least one day.");
        var ends = new HashMap<Integer, String>();
        for (int i = 0; i < days.size(); i++) {
            var line = days.get(i);
            var opens = time(d, i, line, "opens");
            var closes = time(d, i, line, "closes");
            if (opens == null || closes == null || line.get("day") == null) continue;
            if (closes.compareTo(opens) <= 0) d.problem("days." + i + ".closes", "This must be later than the start. For work past midnight, end at 24:00 and add the rest to the next day.");
            for (int j = 0; j < i; j++) {
                var other = days.get(j);
                if (ends.containsKey(j) && line.get("day").equals(other.get("day")) && opens.compareTo(ends.get(j)) < 0 && closes.compareTo((String) other.get("opens")) > 0) d.problem("days." + i + ".opens", "This overlaps another line of the same day.");
            }
            ends.put(i, closes);
        }
        var seen = new HashSet<Object>();
        var holidays = d.lines("holidays");
        for (int i = 0; i < holidays.size(); i++) if (!seen.add(holidays.get(i).get("date"))) d.problem("holidays." + i + ".date", "This day is already in the list.");
    }

    private static String time(Draft d, int row, Map<String, Object> line, String field) {
        var text = (String) line.get(field);
        if (text == null) return null;
        if (text.matches("\\d:[0-5]\\d")) text = "0" + text;
        line.put(field, text);
        if (text.matches("([01]\\d|2[0-3]):[0-5]\\d") || (field.equals("closes") && text.equals("24:00"))) return text;
        d.problem("days." + row + "." + field, "Write the time like 09:00.");
        return null;
    }

    void checkTarget(Draft d) {
        var goals = d.lines("goals");
        if (goals.isEmpty()) d.problem("goals", "Add at least one priority.");
        var seen = new HashSet<Object>();
        for (int i = 0; i < goals.size(); i++) {
            if (!seen.add(goals.get(i).get("priority"))) d.problem("goals." + i + ".priority", "This priority is already in the list.");
            for (var name : new String[] {"firstReplyHours", "solutionHours"}) {
                var hours = (BigDecimal) goals.get(i).get(name);
                if (hours != null && (minutes(hours) < 1 || minutes(hours) > 60_000)) d.problem("goals." + i + "." + name, "Use between one minute (0.02) and 1,000 hours.");
            }
        }
    }

    private static int minutes(BigDecimal hours) { return (int) Math.min(Math.round(hours.doubleValue() * 60), Integer.MAX_VALUE); }

    /** What is promised today: the plan of the customer comes before the queue. Null when nothing is. */
    Goal goal(UUID queue, String priority, UUID contact) {
        var bought = support.target(contact);
        if (bought != null) {
            var own = goal(bought, priority);
            if (own != null) return own;
        }
        var usual = queue == null ? null : db.fetchOne("SELECT service_target_id FROM helpdesk.queue WHERE id = ?::uuid", queue);
        return usual == null || usual.get(0) == null ? null : goal(usual.get(0, UUID.class), priority);
    }

    private Goal goal(UUID target, String priority) {
        var row = db.fetchOne("""
                SELECT s.name, g.first_reply_hours, g.solution_hours, s.working_hours_id FROM helpdesk.service_target s JOIN helpdesk.service_goal g ON g.parent_id = s.id AND g.priority = ? WHERE s.id = ?::uuid""", priority, target);
        if (row == null) return null;
        var first = row.get(1, BigDecimal.class);
        var solution = row.get(2, BigDecimal.class);
        return new Goal(row.get(0, String.class), first == null ? null : minutes(first), solution == null ? null : minutes(solution), clock(row.get(3, UUID.class)));
    }

    private WorkClock clock(UUID hours) {
        var zone = db.fetchOne("SELECT time_zone FROM helpdesk.working_hours WHERE id = ?::uuid", hours);
        if (zone == null) throw Problem.notFound();
        return new WorkClock(zone.get(0, String.class),
                db.resultQuery("SELECT day, opens, closes FROM helpdesk.working_day WHERE parent_id = ?::uuid ORDER BY position", hours)
                        .fetch(r -> new WorkClock.Open(DayOfWeek.valueOf(r.get(0, String.class)), r.get(1, String.class), r.get(2, String.class))),
                db.resultQuery("SELECT date, title FROM helpdesk.holiday WHERE parent_id = ?::uuid AND date >= current_date - 30 ORDER BY date", hours)
                        .fetch(r -> new WorkClock.Holiday(r.get(0, LocalDate.class), r.get(1, String.class))));
    }
}
