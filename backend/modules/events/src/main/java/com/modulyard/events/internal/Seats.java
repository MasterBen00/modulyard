package com.modulyard.events.internal;

import com.modulyard.platform.records.Draft;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** The places of a hall. A seat is called by its row and number, such as C7, or 3-7 where rows have numbers. */
@Component
class Seats {

    /** @param rows the names of the seats that exist, row by row, with null where there is none; empty where people sit or stand freely */
    record Area(String name, int places, List<List<String>> rows, Set<String> wheelchair) {
        boolean seated() { return !rows.isEmpty(); }
        List<String> all() { return rows.stream().flatMap(List::stream).filter(java.util.Objects::nonNull).toList(); }
    }

    private final DSLContext db;

    Seats(DSLContext db) { this.db = db; }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static String blank(String text) { return text == null || text.isBlank() ? null : text.strip(); }

    static String row(int index, boolean letters) {
        if (!letters) return String.valueOf(index + 1);
        return index < 26 ? String.valueOf((char) ('A' + index)) : row(index / 26 - 1, true) + (char) ('A' + index % 26);
    }
    static String seat(int row, int number, boolean letters) { return row(row, letters) + (letters ? "" : "-") + number; }
    static Set<String> names(String text) { return text == null ? Set.of() : Arrays.stream(text.toUpperCase(Locale.ROOT).split("[\\s,;]+")).filter(s -> !s.isEmpty()).collect(Collectors.toSet()); }

    private static Area area(String name, String kind, Integer places, Integer rows, Integer seats, boolean letters, String missing, String wheelchair) {
        if (!"SEATS".equals(kind)) return new Area(name, places == null ? 0 : places, List.of(), Set.of());
        var gone = names(missing);
        var all = new ArrayList<List<String>>();
        int count = 0;
        for (int r = 0; r < rows; r++) {
            var line = new ArrayList<String>();
            for (int s = 1; s <= seats; s++) {
                var seat = seat(r, s, letters);
                line.add(gone.contains(seat) ? null : seat);
                if (!gone.contains(seat)) count++;
            }
            all.add(line);
        }
        return new Area(name, count, all, names(wheelchair));
    }

    /** By the name of the area in small letters, in the order of the hall. */
    Map<String, Area> of(UUID hall) {
        var all = new LinkedHashMap<String, Area>();
        if (hall != null) db.fetch("SELECT name, kind, places, seat_rows, seats, letters, missing, wheelchair FROM events.hall_area WHERE parent_id = ?::uuid ORDER BY position", hall)
                .forEach(r -> all.put(r.get(0, String.class).toLowerCase(Locale.ROOT), area(r.get(0, String.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Boolean.class), r.get(6, String.class), r.get(7, String.class))));
        return all;
    }

    /** Seats side by side in the row that is nearest to the front, or else the free ones that are nearest. Wheelchair places are never given like this. */
    static List<String> best(Area area, Set<String> taken, int count) {
        for (var row : area.rows()) {
            var run = new ArrayList<String>();
            for (var seat : row) {
                if (seat == null || taken.contains(seat) || area.wheelchair().contains(seat)) run.clear();
                else run.add(seat);
                if (run.size() == count) return run;
            }
        }
        return area.all().stream().filter(s -> !taken.contains(s) && !area.wheelchair().contains(s)).limit(count).toList();
    }

    void check(Draft d) {
        var seen = new HashSet<String>();
        for (var line : d.lines("areas")) {
            var name = blank((String) line.get("name"));
            if (name == null) continue;
            line.put("name", name);
            if (!seen.add(name.toLowerCase(Locale.ROOT))) d.problem("areas", "There are two areas called " + name + ".");
            boolean seated = "SEATS".equals(line.get("kind"));
            line.put("letters", !Boolean.FALSE.equals(line.get("letters")));
            if (seated) {
                if (!(line.get("seatRows") instanceof Integer r) || r < 1 || r > 100 || !(line.get("seats") instanceof Integer s) || s < 1 || s > 100) d.problem("areas", name + ": enter 1 to 100 rows, and 1 to 100 seats in a row.");
                else {
                    var all = new HashSet<>(area(name, "SEATS", null, r, s, !Boolean.FALSE.equals(line.get("letters")), null, null).all());
                    for (var field : List.of("missing", "wheelchair")) for (var seat : names((String) line.get(field))) if (!all.contains(seat)) d.problem("areas", name + " has no seat " + seat + ". Seats are called like " + all.stream().sorted().findFirst().orElse("A1") + ".");
                    if (names((String) line.get("missing")).size() >= all.size()) d.problem("areas", name + " has no seat left.");
                    line.put("places", all.size() - names((String) line.get("missing")).size());
                }
            } else {
                if (!(line.get("places") instanceof Integer n) || n < 1) d.problem("areas", name + ": how many people fit in?");
                for (var field : List.of("seatRows", "seats", "missing", "wheelchair")) line.put(field, null);
            }
        }
        if (d.isNew()) return;
        // People hold a ticket for a seat, so it has to stay.
        var areas = new HashMap<String, Area>();
        for (var line : d.lines("areas")) if (line.get("name") != null && (!"SEATS".equals(line.get("kind")) || line.get("seatRows") instanceof Integer && line.get("seats") instanceof Integer))
            areas.put(((String) line.get("name")).toLowerCase(Locale.ROOT), area((String) line.get("name"), (String) line.get("kind"), (Integer) line.get("places"), (Integer) line.get("seatRows"), (Integer) line.get("seats"), !Boolean.FALSE.equals(line.get("letters")), (String) line.get("missing"), null));
        for (var t : db.fetch("SELECT DISTINCT t.area, t.seat FROM events.ticket t JOIN events.event e ON e.id = t.event_id WHERE e.hall_id = ?::uuid AND t.state <> 'CANCELLED' AND t.area IS NOT NULL AND e.ends_at > now()", d.before().id())) {
            var area = areas.get(t.get(0, String.class).toLowerCase(Locale.ROOT));
            var seat = t.get(1, String.class);
            if (area == null || (seat != null) != area.seated() || seat != null && !area.all().contains(seat)) {
                d.problem("areas", "Somebody has a ticket for " + t.get(0) + (seat == null ? "" : ", " + seat) + ", so it has to stay.");
                return;
            }
        }
    }
}
