package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.ROUND;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Which rooms are free, who waits for one, and the rounds through the house. */
@Component
class Rooms {

    record House(UUID id, String name, String address, boolean online) {}
    /** @param state FREE, TAKEN, HELD, LATE, LEAVING, OUT or COMING when it is free today and rented for later */
    record Place(UUID id, UUID floor, String name, String kind, String size, BigDecimal area, BigDecimal price, BigDecimal deposit, List<String> features, int row, int column, String state, UUID contract, String number, String customer, LocalDate until, LocalDate from) {}
    record Floor(UUID id, String name) {}
    record Plan(List<House> houses, UUID house, LocalDate day, List<Floor> floors, List<Place> rooms) {}
    record Offer(UUID room, String size, String kind, BigDecimal price, BigDecimal deposit, BigDecimal area, List<String> features, int free) {}
    record Wait(UUID houseId, String size, String name, String email, String phone) {}

    private final DSLContext db;
    private final StorageContracts contracts;
    private final History history;

    Rooms(DSLContext db, StorageContracts contracts, History history) {
        this.db = db;
        this.contracts = contracts;
        this.history = history;
    }

    List<House> houses(boolean onlineOnly) {
        return db.fetch("SELECT id, name, address, online FROM storerooms.house WHERE archived_at IS NULL AND (online OR NOT ?) ORDER BY name", onlineOnly).map(r -> new House(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class)));
    }

    Plan plan(UUID house, LocalDate day) {
        var houses = houses(false);
        var chosen = house != null && houses.stream().anyMatch(h -> h.id().equals(house)) ? house : houses.isEmpty() ? null : houses.getFirst().id();
        var on = day == null ? contracts.today() : day;
        var floors = db.fetch("SELECT id, name FROM storerooms.floor WHERE house_id = ?::uuid AND archived_at IS NULL ORDER BY name", chosen).map(r -> new Floor(r.get(0, UUID.class), r.get(1, String.class)));
        var rooms = db.fetch("""
                SELECT r.id, r.floor_id, r.name, r.kind, r.size, r.area, r.price, r.deposit, r.features, r.grid_row, r.grid_column,
                       CASE WHEN c.id IS NULL AND r.out_of_use THEN 'OUT' WHEN c.id IS NULL AND n.from_on IS NOT NULL THEN 'COMING' WHEN c.id IS NULL THEN 'FREE' WHEN c.state = 'HELD' THEN 'HELD' WHEN """ + " " + LatePayers.BLOCKED + """
                        THEN 'LATE' WHEN s.until_on IS NOT NULL THEN 'LEAVING' ELSE 'TAKEN' END,
                       c.id, c.name, k.name, s.until_on, n.from_on
                  FROM storerooms.room r JOIN storerooms.floor f ON f.id = r.floor_id
                  LEFT JOIN storerooms.stay s ON s.room_id = r.id AND s.live AND daterange(s.from_on, s.until_on, '[)') @> ?::date
                  LEFT JOIN storerooms.contract c ON c.id = s.contract_id LEFT JOIN contacts.contact k ON k.id = c.contact_id
                  LEFT JOIN LATERAL (SELECT min(x.from_on) AS from_on FROM storerooms.stay x WHERE x.room_id = r.id AND x.live AND x.from_on > ?::date) n ON true
                 WHERE f.house_id = ?::uuid AND r.archived_at IS NULL AND f.archived_at IS NULL ORDER BY r.grid_row, r.grid_column, r.name""", on, on, chosen)
                .map(r -> new Place(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), List.of(r.get(8, String[].class)),
                        r.get(9, Integer.class), r.get(10, Integer.class), r.get(11, String.class), r.get(12, UUID.class), r.get(13, String.class), r.get(14, String.class), r.get(15, LocalDate.class), r.get(16, LocalDate.class)));
        return new Plan(houses, chosen, on, floors, rooms);
    }

    /** What visitors can rent from this day on. Rooms that are the same in everything are one offer. */
    List<Offer> offers(UUID house, LocalDate from) {
        return db.fetch("""
                SELECT (array_agg(r.id ORDER BY r.name))[1], r.size, r.kind, r.price, r.deposit, r.area, r.features, count(*)::int FROM storerooms.room r JOIN storerooms.floor f ON f.id = r.floor_id
                 WHERE f.house_id = ?::uuid AND NOT r.out_of_use AND r.archived_at IS NULL AND f.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM storerooms.stay s WHERE s.room_id = r.id AND s.live AND daterange(s.from_on, s.until_on, '[)') && daterange(?::date, NULL, '[)'))
                 GROUP BY r.size, r.kind, r.price, r.deposit, r.area, r.features ORDER BY r.price, r.area""", house, from)
                .map(r -> new Offer(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), List.of(r.get(6, String[].class)), r.get(7, Integer.class)));
    }

    // ---- the waiting list

    UUID wait(Wait w) {
        Visitors.check(w.name(), w.email());
        contracts.house(w.houseId());
        if (!List.of("SMALL", "MEDIUM", "LARGE").contains(w.size() == null ? "" : w.size())) throw Problem.invalidField("size", "Choose a size.");
        var email = Visitors.text(w.email(), 200);
        var old = db.fetchOne("SELECT id FROM storerooms.waiting WHERE house_id = ?::uuid AND size = ? AND lower(email) = lower(?) AND archived_at IS NULL LIMIT 1", w.houseId(), w.size(), email);
        if (old != null) return old.get(0, UUID.class);
        return db.fetchSingle("INSERT INTO storerooms.waiting (company_id, name, house_id, size, email, phone) VALUES (?::uuid, ?, ?::uuid, ?, ?, ?) RETURNING id", contracts.company(), Visitors.text(w.name(), 200), w.houseId(), w.size(), email, StorageContracts.optional(w.phone(), 40)).get(0, UUID.class);
    }

    /** First come, first asked. As many people are asked as rooms are free. After two days it is the turn of the next. */
    void offer() {
        db.execute("UPDATE storerooms.waiting SET archived_at = now() WHERE archived_at IS NULL AND offered_at < now() - interval '2 days'");
        for (var w : db.fetch("""
                SELECT w.id, w.email, w.size, h.name, h.online FROM (SELECT x.*, row_number() OVER (PARTITION BY x.house_id, x.size ORDER BY x.asked_at, x.id) AS place FROM storerooms.waiting x WHERE x.archived_at IS NULL) w JOIN storerooms.house h ON h.id = w.house_id AND h.archived_at IS NULL
                 WHERE w.offered_at IS NULL AND w.place <= (SELECT count(*) FROM storerooms.room r JOIN storerooms.floor f ON f.id = r.floor_id
                        WHERE f.house_id = w.house_id AND r.size = w.size AND NOT r.out_of_use AND r.archived_at IS NULL AND f.archived_at IS NULL AND NOT EXISTS (SELECT 1 FROM storerooms.stay s WHERE s.room_id = r.id AND s.live AND daterange(s.from_on, s.until_on, '[)') && daterange(?::date, NULL, '[)')))""", contracts.today())) {
            db.execute("UPDATE storerooms.waiting SET offered_at = now(), updated_at = now(), version = version + 1 WHERE id = ?::uuid", w.get(0));
            contracts.mail(w.get(1, String.class), "A room is free", "A " + w.get(2, String.class).toLowerCase(java.util.Locale.ROOT) + " room is free in " + w.get(3) + ". You are the next on the list, for two days.\n\n" + (w.get(4, Boolean.class) ? "Rent it here:\n" + contracts.bookingPage() : "Please call us or come by."));
        }
    }

    // ---- rounds

    int round(UUID floor, String name, LocalDate due, String note) {
        if (due == null) throw Problem.invalidField("dueOn", "Choose a day.");
        var me = Actor.current().userId();
        int n = db.execute("INSERT INTO storerooms.round (company_id, name, room_id, due_on, note, owner_id, created_by) SELECT ?::uuid, ? || ', ' || r.name, r.id, ?::date, ?, ?::uuid, ?::uuid FROM storerooms.room r WHERE r.floor_id = ?::uuid AND r.archived_at IS NULL",
                contracts.company(), StorageContracts.required(name, "name", 150), due, StorageContracts.optional(note, 2000), me, me, floor);
        if (n == 0) throw Problem.invalidField("floorId", "Choose a floor with rooms.");
        return n;
    }

    void done(UUID round, String note) {
        if (db.execute("UPDATE storerooms.round SET done_on = ?::date, note = CASE WHEN ?::text IS NULL THEN note ELSE concat_ws(E'\\n', note, ?::text) END, updated_at = now(), version = version + 1 WHERE id = ?::uuid AND done_on IS NULL AND archived_at IS NULL", contracts.today(), StorageContracts.optional(note, 1000), StorageContracts.optional(note, 1000), round) == 0)
            throw Problem.conflict("This was done already.");
        history.add(ROUND, round, "done");
    }
}
