package com.modulyard.delivery.internal;

import com.modulyard.platform.Company;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The company's own areas: which address is in which, what a delivery there costs, and when there is room. */
@Component
class Areas {

    record Window(String weekday, String starts, String ends, Integer capacity) {}
    /** @param amount null when no rule fits; @param why how it was reached, for people */
    record Charge(BigDecimal amount, String why) {}

    private final DSLContext db;
    private final Company.Current companies;

    Areas(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    /** The area with the longest place name or postcode that is in the address as a whole word. */
    UUID match(String address) {
        UUID best = null;
        int length = 0;
        for (var r : db.fetch("SELECT a.id, p.place FROM delivery.area a CROSS JOIN LATERAL unnest(a.places) AS p(place) WHERE a.archived_at IS NULL ORDER BY a.name, a.id")) {
            var place = r.get(1, String.class);
            if (place.length() > length && Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(place) + "(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(address).find()) {
                best = r.get(0, UUID.class);
                length = place.length();
            }
        }
        return best;
    }

    Charge charge(UUID area, BigDecimal weight, BigDecimal goodsValue) {
        if (area == null) return new Charge(null, "There is no area for this address, so no charge was worked out.");
        var company = companies.get();
        var a = db.fetchSingle("SELECT name, free_from FROM delivery.area WHERE id = ?::uuid", area);
        var name = a.get(0, String.class);
        var free = a.get(1, BigDecimal.class);
        if (free != null && goodsValue != null && goodsValue.compareTo(free) >= 0) return new Charge(BigDecimal.ZERO, "Free in " + name + ", as the goods are worth " + company.money(free) + " or more.");
        for (var r : db.fetch("SELECT up_to_kg, charge FROM delivery.area_charge WHERE parent_id = ?::uuid ORDER BY up_to_kg NULLS LAST, position", area)) {
            var most = r.get(0, BigDecimal.class);
            if (most != null && weight != null && weight.compareTo(most) > 0) continue;
            return new Charge(r.get(1, BigDecimal.class), name + (most == null ? "" : ", up to " + company.number(most) + " kg") + ": " + company.money(r.get(1, BigDecimal.class)) + (most != null && weight == null ? ". The weight is not known, so the lightest charge was taken." : "."));
        }
        return new Charge(null, name + " has no charge" + (weight == null ? "" : " for " + company.number(weight) + " kg") + " yet. Add one to the area.");
    }

    List<Window> windows(UUID area, LocalDate date) {
        return db.resultQuery("SELECT weekday, starts, ends, capacity FROM delivery.area_window WHERE parent_id = ?::uuid AND (weekday IS NULL OR weekday = ?) ORDER BY starts, ends", area, date.getDayOfWeek().name())
                .fetch(r -> new Window(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class)));
    }

    /** Where a job does not fit its area on this day. It can still be planned; people decide. */
    List<String> warnings(UUID area, LocalDate date, String from, String to) {
        var found = new ArrayList<String>();
        if (area == null) return found;
        var a = db.fetchSingle("SELECT name, daily_capacity, EXISTS (SELECT 1 FROM delivery.area_window w WHERE w.parent_id = x.id) FROM delivery.area x WHERE id = ?::uuid", area);
        var name = a.get(0, String.class);
        var windows = windows(area, date);
        if (a.get(2, Boolean.class) && windows.isEmpty()) found.add("There are no deliveries in " + name + " on a " + date.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ".");
        var most = a.get(1, Integer.class);
        if (most != null && count(area, date, null, null) > most) found.add(name + " is full on this day: " + count(area, date, null, null) + " jobs for " + most + " places.");
        var window = windows.stream().filter(w -> w.starts().equals(from) && w.ends().equals(to)).findFirst().orElse(null);
        if (window != null && window.capacity() != null && count(area, date, from, to) > window.capacity()) found.add("The time " + from + " to " + to + " is full in " + name + ": " + count(area, date, from, to) + " jobs for " + window.capacity() + " places.");
        if (window == null && !windows.isEmpty() && (from != null || to != null)) found.add("This is not one of the times of " + name + ": " + String.join(", ", windows.stream().map(w -> w.starts() + " to " + w.ends()).distinct().toList()) + ".");
        return found;
    }

    /** The times with room on this day, empty when any time is fine, or null when there is no room at all. */
    List<String> free(UUID area, LocalDate date, UUID job) {
        if (area == null) return List.of();
        var a = db.fetchSingle("SELECT daily_capacity, EXISTS (SELECT 1 FROM delivery.area_window w WHERE w.parent_id = x.id) FROM delivery.area x WHERE id = ?::uuid", area);
        // A job that is on this day already takes its own place.
        var own = db.fetchOne("SELECT window_from, window_to FROM delivery.job WHERE id = ?::uuid AND date = ?::date", job, date);
        if (a.get(0, Integer.class) != null && count(area, date, null, null) - (own == null ? 0 : 1) >= a.get(0, Integer.class)) return null;
        var windows = windows(area, date).stream().filter(w -> w.capacity() == null || count(area, date, w.starts(), w.ends()) - (own != null && w.starts().equals(own.get(0)) && w.ends().equals(own.get(1)) ? 1 : 0) < w.capacity())
                .map(w -> w.starts() + " to " + w.ends()).distinct().toList();
        return windows.isEmpty() && a.get(1, Boolean.class) ? null : windows;
    }

    private int count(UUID area, LocalDate date, String from, String to) {
        return db.fetchSingle("SELECT count(*)::integer FROM delivery.job WHERE area_id = ?::uuid AND date = ?::date AND state <> 'CANCELLED' AND archived_at IS NULL AND (?::text IS NULL OR (window_from = ? AND window_to = ?))", area, date, from, from, to).get(0, Integer.class);
    }
}
