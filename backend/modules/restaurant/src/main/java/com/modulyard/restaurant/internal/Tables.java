package com.modulyard.restaurant.internal;

import com.modulyard.platform.Company;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Which tables are free when, and which ones fit a party best. Everything about one day is read once. */
@Component
class Tables {

    /** @param walkIns kept for people without a reservation */
    record Table(UUID id, String name, String area, int seats, int least, boolean online, boolean walkIns, String about) {}
    /** One table, or several that are pushed together. */
    record Option(List<UUID> tables, String name, String area, int least, int seats, boolean online, boolean walkIns) {}
    record Turn(int people, int minutes) {}
    /** @param pace the most people that may sit down within one step, or null */
    record Service(UUID id, String name, LocalTime opens, LocalTime last, int step, int minutes, Integer pace, Integer goal, boolean online, List<Turn> turns) {
        /** The turn of the smallest listed party that is at least this large; the longest one for larger parties. */
        int stay(int people) {
            var fits = turns.stream().filter(t -> t.people() >= people).min(Comparator.comparingInt(Turn::people));
            return fits.map(Turn::minutes).orElseGet(() -> turns.isEmpty() ? minutes : Math.max(minutes, turns.stream().mapToInt(Turn::minutes).max().orElse(minutes)));
        }
        boolean at(LocalTime time) { return !time.isBefore(opens) && !time.isAfter(last); }
    }
    private record Taken(UUID table, UUID reservation, OffsetDateTime from, OffsetDateTime to) {}
    private record Coming(UUID reservation, OffsetDateTime at, int people) {}
    private record Shut(OffsetDateTime from, OffsetDateTime to) {}
    /** @param free how many choices of tables there are */
    record Slot(String time, UUID service, String serviceName, int free, String why) {}

    private final DSLContext db;
    private final Company.Current companies;

    Tables(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    static OffsetDateTime utc(ZonedDateTime at) { return at.toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC); }
    OffsetDateTime at(LocalDate date, String time) { return utc(date.atTime(LocalTime.parse(time)).atZone(companies.get().timeZone())); }

    List<Table> tables() {
        return db.resultQuery("""
                SELECT t.id, t.name, t.area, coalesce(t.seats, 4), coalesce(r.least, 1), coalesce(r.online, true), coalesce(r.walk_ins, false), r.about FROM pos.dining_table t
                  LEFT JOIN restaurant.table_rule r ON r.table_id = t.id AND r.archived_at IS NULL WHERE t.archived_at IS NULL ORDER BY t.area NULLS FIRST, t.place, t.name, t.id""")
                .fetch(r -> new Table(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, String.class)));
    }

    /** The services that run on this day, in the order of their time. */
    List<Service> services(LocalDate day) {
        Map<UUID, List<Turn>> turns = db.resultQuery("SELECT parent_id, people, minutes FROM restaurant.service_turn ORDER BY people").fetchGroups(r -> r.get(0, UUID.class), r -> new Turn(r.get(1, Integer.class), r.get(2, Integer.class)));
        return db.resultQuery("""
                SELECT s.id, s.name, s.opens, s.last_seating, s.step_minutes, s.minutes, s.pace, s.covers_goal, s.online FROM restaurant.service s WHERE s.archived_at IS NULL AND coalesce(s.from_day, ?::date) <= ?::date AND coalesce(s.to_day, ?::date) >= ?::date
                   AND (NOT EXISTS (SELECT 1 FROM restaurant.service_day d WHERE d.parent_id = s.id) OR EXISTS (SELECT 1 FROM restaurant.service_day d WHERE d.parent_id = s.id AND d.weekday = ?))
                   AND NOT EXISTS (SELECT 1 FROM restaurant.closed_day c WHERE c.archived_at IS NULL AND ?::date BETWEEN c.starts_on AND c.ends_on AND (c.service_id IS NULL OR c.service_id = s.id)) ORDER BY s.opens, s.name, s.id""", day, day, day, day, day.getDayOfWeek().name(), day)
                .fetch(r -> new Service(r.get(0, UUID.class), r.get(1, String.class), LocalTime.parse(r.get(2, String.class)), LocalTime.parse(r.get(3, String.class)), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, Boolean.class), turns.getOrDefault(r.get(0, UUID.class), List.of())));
    }

    /** Everything that decides what is free on one day, for one reservation that is left out of the count. */
    final class Day {
        final LocalDate date;
        final List<Service> services;
        final List<Option> options = new ArrayList<>();
        private final List<Taken> taken;
        private final List<Coming> coming;
        private final List<Shut> shut;
        private final ZoneId zone = companies.get().timeZone();

        private Day(LocalDate date, UUID without) {
            this.date = date;
            services = Tables.this.services(date);
            var all = tables();
            for (var t : all) options.add(new Option(List.of(t.id()), t.name(), t.area(), t.least(), t.seats(), t.online(), t.walkIns()));
            Map<UUID, List<UUID>> parts = db.resultQuery("SELECT parent_id, table_id FROM restaurant.table_group_part ORDER BY position").fetchGroups(r -> r.get(0, UUID.class), r -> r.get(1, UUID.class));
            for (var g : db.fetch("SELECT id, name, least, seats, online FROM restaurant.table_group WHERE archived_at IS NULL ORDER BY seats, name")) {
                var ids = parts.getOrDefault(g.get(0, UUID.class), List.of());
                var own = all.stream().filter(t -> ids.contains(t.id())).toList();
                if (own.size() < 2 || own.size() != Set.copyOf(ids).size()) continue;
                options.add(new Option(own.stream().map(Table::id).toList(), g.get(1, String.class), own.getFirst().area(), g.get(2, Integer.class), g.get(3, Integer.class), g.get(4, Boolean.class), own.stream().allMatch(Table::walkIns)));
            }
            var from = utc(date.atStartOfDay(zone));
            var to = utc(date.plusDays(2).atStartOfDay(zone));
            taken = db.resultQuery("SELECT table_id, reservation_id, lower(during), upper(during) FROM restaurant.taken WHERE during && tstzrange(?::timestamptz, ?::timestamptz) AND reservation_id IS DISTINCT FROM ?::uuid", from, to, without)
                    .fetch(r -> new Taken(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, OffsetDateTime.class), r.get(3, OffsetDateTime.class)));
            coming = db.resultQuery("SELECT id, starts_at, people FROM restaurant.reservation WHERE date = ?::date AND state IN ('BOOKED', 'CONFIRMED', 'SEATED', 'DONE') AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid", date, without)
                    .fetch(r -> new Coming(r.get(0, UUID.class), r.get(1, OffsetDateTime.class), r.get(2, Integer.class)));
            shut = db.resultQuery("SELECT date, time, minutes FROM restaurant.event WHERE closes AND kind = 'HERE' AND state = 'AGREED' AND archived_at IS NULL AND date BETWEEN ?::date - 2 AND ?::date + 1", date, date)
                    .fetch(r -> { var start = Tables.this.at(r.get(0, LocalDate.class), r.get(1, String.class)); return new Shut(start, start.plusMinutes(r.get(2, Integer.class))); });
        }

        Service service(String time) { var t = LocalTime.parse(time); return services.stream().filter(s -> s.at(t)).findFirst().orElse(null); }
        boolean shut(OffsetDateTime from, OffsetDateTime to) { return shut.stream().anyMatch(s -> s.from().isBefore(to) && s.to().isAfter(from)); }
        private boolean isFree(UUID table, OffsetDateTime from, OffsetDateTime to) { return taken.stream().noneMatch(t -> t.table().equals(table) && t.from().isBefore(to) && t.to().isAfter(from)); }

        /** Every choice of tables that fits, the best one first: the fewest empty seats, then one table before several. */
        List<Option> free(OffsetDateTime from, OffsetDateTime to, int people, String area, boolean online, boolean walkIn) {
            return options.stream().filter(o -> o.seats() >= people && o.least() <= people && (!online || o.online() && !o.walkIns()) && (walkIn || !o.walkIns()) && o.tables().stream().allMatch(t -> isFree(t, from, to)))
                    .sorted(Comparator.comparing((Option o) -> area != null && !area.isBlank() && !area.equalsIgnoreCase(o.area())).thenComparing(o -> walkIn && !o.walkIns()).thenComparingInt(o -> o.seats() - people).thenComparingInt(o -> o.tables().size()).thenComparing(Option::name)).toList();
        }

        /** Null while the kitchen can take so many more people around this time. */
        String pace(Service s, OffsetDateTime at, int people) {
            if (s == null || s.pace() == null) return null;
            int now = coming.stream().filter(c -> c.at().isAfter(at.minusMinutes(s.step())) && c.at().isBefore(at.plusMinutes(s.step()))).mapToInt(Coming::people).sum();
            return now + people <= s.pace() ? null : now >= s.pace() ? "No more people can start at this time." : "Only " + (s.pace() - now) + " more people can start at this time.";
        }

        List<Slot> slots(int people, String area, boolean online, OffsetDateTime earliest) {
            var all = new ArrayList<Slot>();
            for (var s : services) {
                if (online && !s.online()) continue;
                for (int m = s.opens().toSecondOfDay() / 60; m <= s.last().toSecondOfDay() / 60; m += s.step()) {
                    var time = LocalTime.of(m / 60, m % 60);
                    var from = utc(date.atTime(time).atZone(zone));
                    if (from.isBefore(earliest) || all.stream().anyMatch(x -> x.time().equals(time.toString()))) continue;
                    var to = from.plusMinutes(s.stay(people));
                    var why = shut(from, to) ? "Closed for a private event." : pace(s, from, people);
                    int free = why != null ? 0 : free(from, to, people, area, online, false).size();
                    all.add(new Slot(time.toString(), s.id(), s.name(), free, why != null ? why : free == 0 ? "No table is free." : null));
                }
            }
            return all;
        }
    }

    Day day(LocalDate date, UUID without) { return new Day(date, without); }
}
