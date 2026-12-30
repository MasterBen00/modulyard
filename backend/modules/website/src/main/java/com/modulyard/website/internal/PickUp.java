package com.modulyard.website.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.records.Draft;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** When customers can collect what they order, so that the kitchen or the counter is never asked for too much at once. */
@Component
class PickUp {

    /** @param day in words, such as Today */
    record Time(OffsetDateTime at, String day, String time) {}

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");

    private final DSLContext db;
    private final Company.Current companies;

    PickUp(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    static void check(Draft d) {
        if (!"COLLECT".equals(d.text("kind"))) d.set("times", false);
        if (!Boolean.TRUE.equals(d.get("times"))) return;
        d.setIfEmpty("stepMinutes", 15);
        d.setIfEmpty("leadMinutes", 30);
        d.setIfEmpty("daysAhead", 1);
        for (var f : List.of("opens", "closes")) if (d.text(f) == null || !d.text(f).matches("([01][0-9]|2[0-3]):[0-5][0-9]")) d.problem(f, "Enter a time such as 17:00.");
        if (!d.problems().containsKey("opens") && !d.problems().containsKey("closes") && d.text("opens").compareTo(d.text("closes")) >= 0) d.problem("closes", "This is before the first time.");
        between(d, "stepMinutes", 5, 480);
        between(d, "most", 1, 10_000);
        between(d, "leadMinutes", 0, 10_080);
        between(d, "daysAhead", 0, 30);
        if (d.get("closedOn") instanceof String[] days) {
            var known = Arrays.stream(days).map(PickUp::day).toList();
            if (known.contains(null)) d.problem("closedOn", "Write days of the week, such as Monday.");
            else if (known.size() >= 7) d.problem("closedOn", "Leave at least one day open.");
            else d.set("closedOn", known.stream().distinct().map(k -> k.getDisplayName(TextStyle.FULL, Locale.ENGLISH)).toArray(String[]::new));
        }
    }
    private static void between(Draft d, String field, int least, int most) { if (d.get(field) instanceof Integer n && (n < least || n > most)) d.problem(field, "Use " + least + " to " + most + "."); }
    private static DayOfWeek day(String text) { return Arrays.stream(DayOfWeek.values()).filter(d -> d.name().equalsIgnoreCase(text.strip())).findFirst().orElse(null); }

    /**
     * The times that are still free, or null when customers do not choose one here.
     *
     * @param lock while an order is placed, so the last place at a time goes to one customer
     */
    List<Time> free(UUID way, boolean lock) {
        var w = db.fetchOne("SELECT times, opens, closes, step_minutes, most, lead_minutes, days_ahead, closed_on FROM website.delivery_way WHERE id = ?::uuid" + (lock ? " FOR UPDATE" : ""), way);
        if (w == null || !w.get(0, Boolean.class)) return null;
        var company = companies.get();
        var zone = company.timeZone();
        var soonest = OffsetDateTime.now().plusMinutes(w.get(5, Integer.class)).toInstant();
        var closed = w.get(7) == null ? List.<DayOfWeek>of() : Arrays.stream(w.get(7, String[].class)).map(PickUp::day).toList();
        var taken = w.get(4) == null ? java.util.Map.<java.time.Instant, Integer>of()
                : db.fetch("SELECT collect_at, count(*)::int FROM website.store_order WHERE way_id = ?::uuid AND collect_at > now() - interval '1 hour' AND state NOT IN ('CANCELLED', 'EXPIRED') AND archived_at IS NULL GROUP BY 1", way).intoMap(r -> r.get(0, OffsetDateTime.class).toInstant(), r -> r.get(1, Integer.class));
        int first = LocalTime.parse(w.get(1, String.class)).toSecondOfDay() / 60, last = LocalTime.parse(w.get(2, String.class)).toSecondOfDay() / 60;
        var all = new ArrayList<Time>();
        for (int n = 0; n <= w.get(6, Integer.class); n++) {
            var day = company.today().plusDays(n);
            if (closed.contains(day.getDayOfWeek())) continue;
            var name = n == 0 ? "Today" : n == 1 ? "Tomorrow" : day.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ", " + company.date(day);
            for (int m = first; m <= last; m += w.get(3, Integer.class)) {
                var at = day.atTime(LocalTime.ofSecondOfDay(m * 60L)).atZone(zone).toInstant();
                if (at.isBefore(soonest) || w.get(4) != null && taken.getOrDefault(at, 0) >= w.get(4, Integer.class)) continue;
                all.add(new Time(at.atOffset(ZoneOffset.UTC), name, HOUR.format(LocalTime.ofSecondOfDay(m * 60L))));
            }
        }
        return all;
    }
}
