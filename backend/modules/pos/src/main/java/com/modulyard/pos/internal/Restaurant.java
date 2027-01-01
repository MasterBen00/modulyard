package com.modulyard.pos.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Orders of guests who are still eating. They are kept here and not on a till, so every device in the room sees the same. */
@Component
class Restaurant {

    record Table(UUID id, String name, String area, Integer seats, String shape, BigDecimal left, BigDecimal top) {}
    /** @param left where it stands, in percent of the room, or null to take it out of the drawing */
    record Stand(UUID id, BigDecimal left, BigDecimal top) {}
    /** @param quantity what is still to pay; @param sent how much of that the kitchen knows */
    record Line(UUID key, UUID itemId, String name, BigDecimal quantity, BigDecimal sent, Integer course, Integer guest, String note, JsonNode line) {}
    record Order(UUID id, UUID tableId, String name, int guests, int version, String note, String openedBy, OffsetDateTime openedAt, int cooking, int ready, List<Line> lines) {}
    record Room(List<Table> tables, List<Order> orders) {}
    record Opening(UUID tableId, String name, Integer guests, UUID cashierId) {}
    /** @param send null keeps the order without telling the kitchen, 0 sends all, another number sends that course */
    record Change(int version, Integer guests, String note, List<Line> lines, Integer send) {}
    record Dish(UUID id, String name, BigDecimal quantity, Integer guest, String note, boolean done) {}
    record Ticket(UUID id, UUID stationId, String station, String order, int guests, Integer course, String state, OffsetDateTime sentAt, OffsetDateTime readyAt, String openedBy, String note, List<Dish> dishes) {}
    record Station(UUID id, String name) {}
    record Kitchen(List<Station> stations, List<Ticket> tickets) {}

    private final DSLContext db;
    private final PosRules rules;
    private final JsonMapper json;

    Restaurant(DSLContext db, PosRules rules, JsonMapper json) {
        this.db = db;
        this.rules = rules;
        this.json = json;
    }

    private static UUID company() { return Actor.current().requireCompany(); }

    Room room() {
        return new Room(db.resultQuery("SELECT id, name, area, seats, shape, left_at, top_at FROM pos.dining_table WHERE archived_at IS NULL ORDER BY area NULLS FIRST, place, name")
                .fetch(r -> new Table(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class))), orders(null));
    }

    /** Keeps the drawing of the room. */
    void arrange(List<Stand> stands) {
        if (stands == null || stands.size() > 1000) throw Problem.invalid("Send at most 1,000 tables.");
        for (var s : stands) {
            if (s.id() == null || (s.left() == null) != (s.top() == null)) throw Problem.invalid("Each table needs both numbers.");
            for (var n : new BigDecimal[] {s.left(), s.top()}) if (n != null && (n.signum() < 0 || n.compareTo(BigDecimal.valueOf(100)) > 0)) throw Problem.invalid("A table must stand inside the room.");
            db.execute("UPDATE pos.dining_table SET left_at = ?, top_at = ?, updated_at = now(), version = version + 1 WHERE id = ?::uuid AND archived_at IS NULL", s.left(), s.top(), s.id());
        }
    }

    private List<Order> orders(UUID only) {
        var lines = db.fetch("SELECT l.order_id, l.line_key, l.item_id, l.name, l.quantity - l.paid, greatest(l.sent - l.paid, 0), l.course, l.guest, l.note, l.line::text FROM pos.guest_line l JOIN pos.guest_order o ON o.id = l.order_id WHERE o.state = 'OPEN' AND l.quantity > l.paid AND (?::uuid IS NULL OR o.id = ?::uuid) ORDER BY l.position", only, only)
                .intoGroups(r -> r.get(0, UUID.class), r -> new Line(r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, Integer.class), r.get(7, Integer.class), r.get(8, String.class), json.readTree(r.get(9, String.class))));
        return db.resultQuery("""
                SELECT o.id, o.table_id, o.name, o.guests, o.version, o.note, c.name, o.opened_at, (SELECT count(*) FROM pos.kitchen_ticket t WHERE t.order_id = o.id AND t.state = 'COOKING'), (SELECT count(*) FROM pos.kitchen_ticket t WHERE t.order_id = o.id AND t.state = 'READY')
                  FROM pos.guest_order o JOIN pos.cashier c ON c.id = o.opened_by_id WHERE o.state = 'OPEN' AND (?::uuid IS NULL OR o.id = ?::uuid) ORDER BY o.opened_at""", only, only)
                .fetch(r -> new Order(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, Integer.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, String.class), r.get(7, OffsetDateTime.class), r.get(8, Integer.class), r.get(9, Integer.class), lines.getOrDefault(r.get(0, UUID.class), List.of())));
    }

    Order order(UUID id) {
        var found = orders(id);
        if (found.isEmpty()) throw Problem.conflict("This order is finished. Go back to the tables.");
        return found.getFirst();
    }

    /** Opens a table, or gives the order that somebody else opened there a moment ago. */
    Order open(Opening o) {
        var cashier = rules.cashier(o.cashierId());
        int guests = o.guests() == null ? 1 : o.guests();
        if (guests < 1 || guests > 1000) throw Problem.invalidField("guests", "Enter how many people there are.");
        String name = o.name() == null ? "" : o.name().strip();
        if (o.tableId() != null) name = table(o.tableId());
        if (name.isEmpty() || name.length() > 100) throw Problem.invalidField("name", "Enter a name, up to 100 letters.");
        var made = db.fetchOne("INSERT INTO pos.guest_order (company_id, table_id, name, guests, opened_by_id) VALUES (?::uuid, ?::uuid, ?, ?, ?::uuid) ON CONFLICT (company_id, table_id) WHERE state = 'OPEN' DO NOTHING RETURNING id", company(), o.tableId(), name, guests, cashier.id());
        return order(made != null ? made.get(0, UUID.class) : db.fetchSingle("SELECT id FROM pos.guest_order WHERE table_id = ?::uuid AND state = 'OPEN'", o.tableId()).get(0, UUID.class));
    }

    private String table(UUID id) {
        var found = db.fetchOne("SELECT name FROM pos.dining_table WHERE id = ?::uuid AND archived_at IS NULL", id);
        if (found == null) throw Problem.invalidField("tableId", "Choose a table.");
        return found.get(0, String.class);
    }

    private int lock(UUID id) {
        var row = db.fetchOne("SELECT version FROM pos.guest_order WHERE id = ?::uuid AND state = 'OPEN' FOR UPDATE", id);
        if (row == null) throw Problem.conflict("This order is finished. Go back to the tables.");
        return row.get(0, Integer.class);
    }

    private void lock(UUID id, int version) {
        if (lock(id) != version) throw Problem.conflict("Somebody else changed this order. Open the table again to see it.");
    }

    private void changed(UUID id) { db.execute("UPDATE pos.guest_order SET version = version + 1 WHERE id = ?::uuid", id); }

    Order change(UUID id, Change c) {
        lock(id, c.version());
        if (c.guests() != null && (c.guests() < 1 || c.guests() > 1000)) throw Problem.invalidField("guests", "Enter how many people there are.");
        if (c.lines() == null || c.lines().size() > 500) throw Problem.invalid("An order has up to 500 lines.");
        db.execute("UPDATE pos.guest_order SET guests = coalesce(?::integer, guests), note = ? WHERE id = ?::uuid", c.guests(), c.note() == null || c.note().isBlank() ? null : c.note().strip(), id);
        var keys = new HashSet<UUID>();
        int position = 0;
        for (var l : c.lines()) {
            if (l.key() == null || !keys.add(l.key()) || l.itemId() == null || l.name() == null || l.name().isBlank() || l.quantity() == null || l.quantity().signum() <= 0 || l.line() == null || l.line().toString().length() > 10_000) throw Problem.invalid("Every item needs a name and a quantity above zero.");
            if (l.course() != null && (l.course() < 1 || l.course() > 9) || l.guest() != null && (l.guest() < 1 || l.guest() > 1000)) throw Problem.invalid("This course or guest is not possible.");
            if (db.fetchOne("SELECT 1 FROM catalogue.item WHERE id = ?::uuid LIMIT 1", l.itemId()) == null) throw Problem.invalid("This item is not there.");
            var before = db.fetchOne("SELECT item_id FROM pos.guest_line WHERE order_id = ?::uuid AND line_key = ?::uuid", id, l.key());
            if (before != null && !before.get(0, UUID.class).equals(l.itemId())) throw Problem.invalid("A line keeps its item. Add another line instead.");
            db.execute("""
                    INSERT INTO pos.guest_line (company_id, order_id, line_key, position, item_id, name, quantity, course, guest, note, line) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::uuid, ?, ?, ?::integer, ?::integer, ?, ?::jsonb)
                    ON CONFLICT (company_id, order_id, line_key) DO UPDATE SET position = excluded.position, name = excluded.name, quantity = guest_line.paid + excluded.quantity, course = excluded.course, guest = excluded.guest, note = excluded.note, line = excluded.line""",
                    company(), id, l.key(), ++position, l.itemId(), l.name().strip(), l.quantity(), l.course(), l.guest(), l.note() == null || l.note().isBlank() ? null : l.note().strip(), l.line().toString());
        }
        db.execute("UPDATE pos.guest_line SET quantity = paid WHERE order_id = ?::uuid AND NOT line_key = ANY(?::uuid[])", id, keys.toArray(UUID[]::new));
        tell(id, c.send());
        changed(id);
        return order(id);
    }

    /** Tells the kitchen what is new. What was taken off goes at once, so that nobody cooks it for nothing. */
    private void tell(UUID order, Integer send) {
        var news = db.fetch("""
                SELECT l.id, l.item_id, l.name, l.quantity - l.sent, CASE WHEN l.quantity > l.sent THEN l.course END, l.guest, l.note FROM pos.guest_line l
                 WHERE l.order_id = ?::uuid AND (l.quantity < l.sent OR l.quantity > l.sent AND ?::integer IS NOT NULL AND (?::integer = 0 OR l.course = ?::integer)) ORDER BY l.course NULLS FIRST, l.position""", order, send, send, send);
        boolean stations = db.fetchOne("SELECT 1 FROM pos.station WHERE archived_at IS NULL LIMIT 1") != null;
        var tickets = new LinkedHashMap<List<Object>, UUID>();
        int position = 0;
        for (var n : news) {
            db.execute("UPDATE pos.guest_line SET sent = quantity WHERE id = ?::uuid", n.get(0));
            var station = stations ? station(n.get(1, UUID.class)) : null;
            // Drinks from the fridge need nobody in the kitchen.
            if (stations && station == null) continue;
            var key = java.util.Arrays.asList((Object) station, n.get(4));
            var ticket = tickets.get(key);
            if (ticket == null) tickets.put(key, ticket = db.fetchSingle("INSERT INTO pos.kitchen_ticket (company_id, order_id, station_id, course) VALUES (?::uuid, ?::uuid, ?::uuid, ?::integer) RETURNING id", company(), order, station, n.get(4)).get(0, UUID.class));
            db.execute("INSERT INTO pos.kitchen_line (company_id, ticket_id, position, item_id, name, quantity, guest, note) VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?, ?, ?::integer, ?)", company(), ticket, ++position, n.get(1), n.get(2), n.get(3), n.get(5), n.get(6));
        }
    }

    /** The station of the closest category that has one. */
    private UUID station(UUID item) {
        var found = db.fetchOne("""
                WITH RECURSIVE up AS (SELECT c.id, c.parent_id, 1 AS step FROM catalogue.category c JOIN catalogue.item i ON i.category_id = c.id WHERE i.id = ?::uuid
                                      UNION ALL SELECT c.id, c.parent_id, up.step + 1 FROM catalogue.category c JOIN up ON c.id = up.parent_id WHERE up.step < 20)
                SELECT id FROM (SELECT s.id, up.step FROM up JOIN pos.station_category k ON k.category_id = up.id JOIN pos.station s ON s.id = k.parent_id WHERE s.archived_at IS NULL
                                UNION ALL SELECT id, 100 FROM pos.station WHERE rest AND archived_at IS NULL) x ORDER BY step, id LIMIT 1""", item);
        return found == null ? null : found.get(0, UUID.class);
    }

    Order move(UUID id, int version, UUID table) {
        lock(id, version);
        var name = table(table);
        if (db.fetchOne("SELECT 1 FROM pos.guest_order WHERE table_id = ?::uuid AND state = 'OPEN' AND id <> ?::uuid LIMIT 1", table, id) != null) throw Problem.conflict(name + " is taken.");
        db.execute("UPDATE pos.guest_order SET table_id = ?::uuid, name = ? WHERE id = ?::uuid", table, name, id);
        changed(id);
        return order(id);
    }

    /** The guests left without paying the rest. What the kitchen made is a loss, so a manager has to know. */
    void clear(UUID id, int version, UUID cashier, UUID shift, UUID approval) {
        lock(id, version);
        var who = rules.cashier(cashier);
        UUID by = who.id();
        if (!who.manager() && db.fetchOne("SELECT 1 FROM pos.guest_line WHERE order_id = ?::uuid AND sent > paid LIMIT 1", id) != null) {
            by = rules.use(approval, shift);
            if (by == null) throw Problem.notAllowed("The kitchen got this order already. A manager must approve this first.");
        }
        db.execute("UPDATE pos.guest_line SET quantity = paid WHERE order_id = ?::uuid", id);
        tell(id, null);
        close(id, "CLEARED", by);
    }

    private void close(UUID id, String state, UUID by) {
        db.execute("UPDATE pos.guest_order SET state = ?, closed_at = now(), version = version + 1, cleared_by_id = ?::uuid WHERE id = ?::uuid", state, by, id);
        db.execute("UPDATE pos.kitchen_ticket SET state = 'SERVED', served_at = now() WHERE order_id = ?::uuid AND state = 'READY'", id);
    }

    /** Takes what is paid now off the order, so that two devices cannot both sell it. @param check gets what a person should look at */
    void pay(Tills.Sold sold, List<String> check) {
        if (sold.guestOrderId() == null) return;
        var order = db.fetchOne("SELECT name, state FROM pos.guest_order WHERE id = ?::uuid FOR UPDATE", sold.guestOrderId());
        if (order == null) throw Problem.invalid("This table order is not there.");
        if (!order.get(1).equals("OPEN")) {
            if (!sold.offline()) throw Problem.conflict("This order is finished. Go back to the tables.");
            check.add("The order of " + order.get(0) + " was finished already when this sale arrived.");
            return;
        }
        var asked = new LinkedHashMap<UUID, BigDecimal>();
        for (var l : sold.lines()) {
            if (l.returnsLine() != null) throw Problem.invalid("Take things back on a bill of their own.");
            if (l.tableLine() != null && l.quantity() != null) asked.merge(l.tableLine(), l.quantity(), BigDecimal::add);
        }
        for (var a : asked.entrySet()) {
            var line = db.fetchOne("SELECT quantity - paid, name FROM pos.guest_line WHERE order_id = ?::uuid AND line_key = ?::uuid", sold.guestOrderId(), a.getKey());
            var left = line == null ? BigDecimal.ZERO : line.get(0, BigDecimal.class);
            if (a.getValue().compareTo(left) > 0) {
                if (!sold.offline()) throw Problem.conflict((line == null ? "A dish" : line.get(1)) + " was changed or paid on another device. Open the table again.");
                if (line != null) check.add(line.get(1) + " was paid more often than " + order.get(0) + " ordered it.");
            }
            db.execute("UPDATE pos.guest_line SET paid = paid + ? WHERE order_id = ?::uuid AND line_key = ?::uuid", a.getValue().min(left), sold.guestOrderId(), a.getKey());
        }
        if (db.fetchOne("SELECT 1 FROM pos.guest_line WHERE order_id = ?::uuid AND quantity > paid LIMIT 1", sold.guestOrderId()) == null) close(sold.guestOrderId(), "PAID", null);
        else changed(sold.guestOrderId());
    }

    // ---- the kitchen

    Kitchen kitchen(UUID station) {
        var dishes = db.fetch("SELECT l.ticket_id, l.id, l.name, l.quantity, l.guest, l.note, l.done FROM pos.kitchen_line l JOIN pos.kitchen_ticket t ON t.id = l.ticket_id WHERE t.state <> 'SERVED' ORDER BY l.position")
                .intoGroups(r -> r.get(0, UUID.class), r -> new Dish(r.get(1, UUID.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, Boolean.class)));
        return new Kitchen(db.resultQuery("SELECT id, name FROM pos.station WHERE archived_at IS NULL ORDER BY name").fetch(r -> new Station(r.get(0, UUID.class), r.get(1, String.class))),
                db.resultQuery("""
                        SELECT t.id, t.station_id, s.name, o.name, o.guests, t.course, t.state, t.sent_at, t.ready_at, c.name, o.note FROM pos.kitchen_ticket t JOIN pos.guest_order o ON o.id = t.order_id JOIN pos.cashier c ON c.id = o.opened_by_id LEFT JOIN pos.station s ON s.id = t.station_id
                         WHERE t.state <> 'SERVED' AND (?::uuid IS NULL OR t.station_id = ?::uuid) ORDER BY t.sent_at, t.id LIMIT 200""", station, station)
                        .fetch(r -> new Ticket(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class), r.get(4, Integer.class), r.get(5, Integer.class), r.get(6, String.class), r.get(7, OffsetDateTime.class), r.get(8, OffsetDateTime.class), r.get(9, String.class), r.get(10, String.class),
                                dishes.getOrDefault(r.get(0, UUID.class), new ArrayList<>()))));
    }

    void dish(UUID id, boolean done) {
        if (db.execute("UPDATE pos.kitchen_line SET done = ? WHERE id = ?::uuid", done, id) == 0) throw Problem.notFound();
    }

    void ticket(UUID id, String state) {
        if (state == null || !List.of("COOKING", "READY", "SERVED").contains(state)) throw Problem.invalid("This is not possible.");
        if (db.execute("""
                UPDATE pos.kitchen_ticket SET state = ?, ready_at = CASE ? WHEN 'COOKING' THEN NULL ELSE coalesce(ready_at, now()) END, served_at = CASE ? WHEN 'SERVED' THEN coalesce(served_at, now()) END WHERE id = ?::uuid""", state, state, state, id) == 0) throw Problem.notFound();
    }

    /** Somebody carried everything that was ready to the table. */
    void served(UUID order) {
        if (db.fetchOne("SELECT 1 FROM pos.guest_order WHERE id = ?::uuid LIMIT 1", order) == null) throw Problem.notFound();
        db.execute("UPDATE pos.kitchen_ticket SET state = 'SERVED', served_at = now() WHERE order_id = ?::uuid AND state = 'READY'", order);
    }
}
