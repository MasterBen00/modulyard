package com.modulyard.hotel.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Which rooms are free. Rooms are sold by their type and given out later, so one bad night does not block a long stay. */
@Component
class Stock {

    /** @param room the type of the given room counts, else the type that was sold */
    record Room(UUID id, String name, UUID type, String typeName, String floor, String clean, boolean stepFree, boolean smoking, String note) {}

    private final DSLContext db;

    Stock(DSLContext db) { this.db = db; }

    /** Two people who sell the last room at the same moment go one after the other. */
    void lock() { db.execute("SELECT pg_advisory_xact_lock(hashtextextended('hotel rooms ' || platform.current_company()::text, 0))"); }

    List<Room> rooms() {
        return db.resultQuery("SELECT r.id, r.name, r.type_id, t.name, r.floor, r.clean, r.step_free, r.smoking, r.note FROM hotel.room r JOIN hotel.room_type t ON t.id = r.type_id WHERE r.archived_at IS NULL ORDER BY t.place, t.name, length(r.name), r.name")
                .fetch(r -> new Room(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, Boolean.class), r.get(7, Boolean.class), r.get(8, String.class)));
    }

    /** For each type and each night how many rooms are left; below zero when too many are sold. @param except a reservation that does not count; @param group rooms kept for this group are free for its own guests */
    Map<UUID, int[]> left(LocalDate from, LocalDate to, UUID except, UUID group) {
        int nights = (int) java.time.temporal.ChronoUnit.DAYS.between(from, to);
        var all = new LinkedHashMap<UUID, int[]>();
        db.fetch("""
                WITH days AS (SELECT d::date AS day FROM generate_series(?::date, ?::date - 1, interval '1 day') d),
                     sold AS (SELECT coalesce(m.type_id, r.type_id) AS type_id, r.group_id, r.type_id AS wanted, r.arrival, r.departure FROM hotel.reservation r LEFT JOIN hotel.room m ON m.id = r.room_id
                               WHERE r.state IN ('OFFER', 'BOOKED', 'IN_HOUSE') AND r.archived_at IS NULL AND r.arrival < ?::date AND r.departure > ?::date AND r.id IS DISTINCT FROM ?::uuid)
                SELECT t.id, d.day - ?::date,
                       (SELECT count(*) FROM hotel.room m WHERE m.type_id = t.id AND m.archived_at IS NULL)
                       - (SELECT count(DISTINCT m.id) FROM hotel.block b JOIN hotel.room m ON m.id = b.room_id WHERE m.type_id = t.id AND m.archived_at IS NULL AND b.archived_at IS NULL AND d.day BETWEEN b.first_day AND b.last_day)
                       - (SELECT count(*) FROM sold s WHERE s.type_id = t.id AND d.day >= s.arrival AND d.day < s.departure)
                       - (SELECT coalesce(sum(greatest(x.rooms - (SELECT count(*) FROM sold s WHERE s.group_id = g.id AND s.wanted = t.id AND d.day >= s.arrival AND d.day < s.departure), 0)), 0)
                            FROM (SELECT parent_id, sum(rooms)::int AS rooms FROM hotel.group_rooms WHERE type_id = t.id GROUP BY parent_id) x JOIN hotel.stay_group g ON g.id = x.parent_id
                           WHERE g.state IN ('OPEN', 'SURE') AND g.archived_at IS NULL AND (g.release_on IS NULL OR g.release_on > current_date) AND d.day >= g.arrival AND d.day < g.departure AND g.id IS DISTINCT FROM ?::uuid)
                  FROM hotel.room_type t CROSS JOIN days d WHERE t.archived_at IS NULL ORDER BY t.place, t.name, d.day""", from, to, to, from, except, from, group)
                .forEach(r -> all.computeIfAbsent(r.get(0, UUID.class), k -> new int[nights])[r.get(1, Integer.class)] = r.get(2, Integer.class));
        return all;
    }
    static int least(int[] left) { return left == null || left.length == 0 ? 0 : java.util.Arrays.stream(left).min().orElse(0); }

    /** Rooms that nobody has on any of these nights. */
    List<Room> free(LocalDate from, LocalDate to, UUID except) {
        var taken = db.fetch("SELECT room_id FROM hotel.taken WHERE during && daterange(?::date, ?::date) AND reservation_id IS DISTINCT FROM ?::uuid", from, to, except).getValues(0, UUID.class);
        return rooms().stream().filter(r -> !taken.contains(r.id())).toList();
    }

    void give(UUID reservation, UUID block) { db.execute("DELETE FROM hotel.taken WHERE " + (block == null ? "reservation_id" : "block_id") + " = ?::uuid", block == null ? reservation : block); }

    /** Writes that the room has somebody. The database refuses a room that is not free. */
    void take(UUID room, UUID reservation, UUID block, LocalDate from, LocalDate to) {
        var others = db.fetch("""
                SELECT m.name || ' is taken by ' || coalesce(r.number || ' from ' || r.arrival || ' to ' || r.departure, b.name || ' from ' || b.first_day || ' to ' || b.last_day) FROM hotel.taken k JOIN hotel.room m ON m.id = k.room_id LEFT JOIN hotel.reservation r ON r.id = k.reservation_id LEFT JOIN hotel.block b ON b.id = k.block_id
                 WHERE k.room_id = ?::uuid AND k.during && daterange(?::date, ?::date) AND k.reservation_id IS DISTINCT FROM ?::uuid AND k.block_id IS DISTINCT FROM ?::uuid LIMIT 3""", room, from, to, reservation, block).getValues(0, String.class);
        if (!others.isEmpty()) throw Problem.conflict("Room " + String.join(". ", others) + ".");
        try {
            db.execute("INSERT INTO hotel.taken (company_id, room_id, reservation_id, block_id, during) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, daterange(?::date, ?::date))", Actor.current().requireCompany(), room, reservation, block, from, to);
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof SQLException s && "23P01".equals(s.getSQLState())) throw Problem.conflict("Somebody else just took this room. Choose another one.");
            throw e;
        }
    }

    Map<UUID, String> names(String table) {
        var all = new HashMap<UUID, String>();
        db.fetch("SELECT id, name FROM hotel." + table).forEach(r -> all.put(r.get(0, UUID.class), r.get(1, String.class)));
        return all;
    }
}
