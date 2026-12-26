package com.modulyard.inventory.internal;

import static com.modulyard.inventory.Inventory.DELIVERY;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Fetches the reserved goods of several deliveries in one walk. Two people can share a delivery when each takes one zone. */
@Configuration
class PickRounds {

    static final String PICK = "inventory.round.pick";
    private static final int MOST = 30;
    /** The chosen zone and every place inside it. */
    private static final String ZONE = "WITH RECURSIVE zone AS (SELECT id FROM inventory.location WHERE id = ?::uuid UNION ALL SELECT l.id FROM inventory.location l JOIN zone z ON l.parent_id = z.id) ";
    /** Reserved goods that nobody fetches yet. */
    private static final String FREE = """
             FROM inventory.reservation r JOIN inventory.delivery d ON d.id = r.delivery_id JOIN inventory.stock s ON s.id = r.stock_id
            WHERE d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL AND d.warehouse_id = ?::uuid AND (?::uuid IS NULL OR s.location_id IN (SELECT id FROM zone))
              AND NOT EXISTS (SELECT 1 FROM inventory.pick_step p JOIN inventory.pick_round w ON w.id = p.round_id WHERE p.line_id = r.line_id AND p.stock_id = r.stock_id AND (w.state = 'OPEN' OR (w.state = 'DONE' AND p.got > 0)))
            """;

    @Bean NumberSeries pickRoundNumbers() { return new NumberSeries("PICK", "Picking rounds"); }

    @RestController
    @RequestMapping("/api/inventory/rounds")
    static class Web {

        /** @param places where the goods lie, so the page can suggest deliveries that lie close together */
        record Waiting(UUID id, String order, String contact, LocalDate date, boolean urgent, int steps, List<UUID> places) {}
        record Round(UUID id, String number, String warehouse, String zone, String madeBy, OffsetDateTime madeAt, int steps, int done) {}
        record Overview(List<Round> open, List<Waiting> waiting) {}
        record Start(UUID warehouse, UUID zone, List<UUID> deliveries) {}
        record Made(UUID id) {}
        record Basket(int number, UUID delivery, String order, String contact) {}
        record Part(int basket, BigDecimal quantity, BigDecimal got) {}
        /** @param got null until someone was there */
        record Step(UUID location, String place, UUID item, String name, String code, UUID lot, String lotNumber, String unit, BigDecimal quantity, BigDecimal got, List<Part> parts) {}
        record One(UUID id, String number, String state, String warehouse, String zone, List<Basket> baskets, List<Step> steps) {}
        record Got(UUID location, UUID item, UUID lot, BigDecimal quantity) {}
        /** @param skipped deliveries that were delivered or cancelled in the meantime */
        record Ended(int ready, int missing, int skipped) {}

        private final DSLContext db;
        private final Records records;
        private final Numbers numbers;
        private final Company.Current companies;
        private final History history;

        Web(DSLContext db, Records records, Numbers numbers, Company.Current companies, History history) {
            this.db = db;
            this.records = records;
            this.numbers = numbers;
            this.companies = companies;
            this.history = history;
        }

        @GetMapping
        @Transactional(readOnly = true)
        public Overview overview(@RequestParam(required = false) UUID warehouse, @RequestParam(required = false) UUID zone) {
            Actor.current().require(PICK);
            var open = db.fetch("""
                    SELECT w.id, w.number, h.name, z.name, u.name, w.made_at, (SELECT count(DISTINCT (location_id, item_id, lot_id)) FROM inventory.pick_step p WHERE p.round_id = w.id), (SELECT count(DISTINCT (location_id, item_id, lot_id)) FROM inventory.pick_step p WHERE p.round_id = w.id AND p.got IS NOT NULL)
                      FROM inventory.pick_round w JOIN inventory.warehouse h ON h.id = w.warehouse_id LEFT JOIN inventory.location z ON z.id = w.zone_id LEFT JOIN platform.app_user u ON u.id = w.made_by WHERE w.state = 'OPEN' ORDER BY w.made_at LIMIT 100""")
                    .map(r -> new Round(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, OffsetDateTime.class), r.get(6, Integer.class), r.get(7, Integer.class)));
            if (warehouse == null) return new Overview(open, List.of());
            var waiting = db.fetch(ZONE + "SELECT d.id, d.order_number, (SELECT name FROM contacts.contact c WHERE c.id = d.contact_id), coalesce(d.expected_on, d.date) AS day, d.urgent, count(*), array_agg(DISTINCT s.location_id)" + FREE + " GROUP BY d.id ORDER BY d.urgent DESC, day, d.id LIMIT 200", zone, warehouse, zone)
                    .map(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class), r.get(4, Boolean.class), r.get(5, Integer.class), List.of(r.get(6, UUID[].class))));
            return new Overview(open, waiting);
        }

        @PostMapping
        @Transactional
        public Made start(@RequestBody Start ask) {
            var actor = Actor.current();
            actor.require(PICK);
            var chosen = ask.deliveries() == null ? List.<UUID>of() : ask.deliveries().stream().filter(java.util.Objects::nonNull).distinct().toList();
            if (ask.warehouse() == null || chosen.isEmpty()) throw Problem.invalid("Choose at least one delivery.");
            if (chosen.size() > MOST) throw Problem.invalid("Choose at most " + MOST + " deliveries for one round.");
            // Two people may start at the same moment; the second one waits here and then finds nothing left.
            var locked = db.fetch("SELECT id FROM inventory.delivery WHERE id = ANY(?::uuid[]) AND warehouse_id = ?::uuid ORDER BY id FOR UPDATE", (Object) chosen.toArray(UUID[]::new), ask.warehouse()).size();
            if (locked != chosen.size()) throw Problem.notFound();
            var id = db.fetchSingle("INSERT INTO inventory.pick_round (company_id, number, warehouse_id, zone_id, made_by) VALUES (?::uuid, ?, ?::uuid, ?::uuid, ?::uuid) RETURNING id",
                    actor.requireCompany(), numbers.next("PICK", companies.get().today()), ask.warehouse(), ask.zone(), actor.userId()).get(0, UUID.class);
            int basket = 0;
            for (var delivery : chosen) {
                int made = db.execute(ZONE + "INSERT INTO inventory.pick_step (company_id, round_id, delivery_id, line_id, stock_id, location_id, item_id, lot_id, basket, quantity) SELECT d.company_id, ?::uuid, d.id, r.line_id, s.id, s.location_id, s.item_id, s.lot_id, ?::int, sum(r.quantity)"
                        + FREE + " AND d.id = ?::uuid GROUP BY d.company_id, d.id, r.line_id, s.id", ask.zone(), id, basket + 1, ask.warehouse(), ask.zone(), delivery);
                if (made > 0) basket++;
            }
            if (basket == 0) throw Problem.conflict("Somebody else fetches these goods already. Reload to see what is left.");
            return new Made(id);
        }

        private org.jooq.Record round(UUID id, boolean lock) {
            Actor.current().require(PICK);
            var row = db.fetchOne("SELECT w.number, w.state, h.name, z.name FROM inventory.pick_round w JOIN inventory.warehouse h ON h.id = w.warehouse_id LEFT JOIN inventory.location z ON z.id = w.zone_id WHERE w.id = ?::uuid" + (lock ? " FOR UPDATE OF w" : ""), id);
            if (row == null) throw Problem.notFound();
            if (lock && !row.get(1, String.class).equals("OPEN")) throw Problem.conflict("This round is finished.");
            return row;
        }

        @GetMapping("/{id}")
        @Transactional(readOnly = true)
        public One one(@PathVariable UUID id) {
            var w = round(id, false);
            var baskets = db.fetch("SELECT DISTINCT p.basket, d.id, d.order_number, c.name FROM inventory.pick_step p JOIN inventory.delivery d ON d.id = p.delivery_id LEFT JOIN contacts.contact c ON c.id = d.contact_id WHERE p.round_id = ?::uuid ORDER BY 1", id)
                    .map(r -> new Basket(r.get(0, Integer.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class)));
            var steps = new LinkedHashMap<List<Object>, Step>();
            for (var r : db.fetch("""
                    SELECT p.location_id, l.name, p.item_id, i.name, i.code, p.lot_id, b.number, u.symbol, p.basket, sum(p.quantity), sum(p.got) FROM inventory.pick_step p JOIN inventory.location l ON l.id = p.location_id JOIN catalogue.item i ON i.id = p.item_id
                      JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN inventory.lot b ON b.id = p.lot_id WHERE p.round_id = ?::uuid GROUP BY 1, 2, 3, 4, 5, 6, 7, 8, 9 ORDER BY l.name, i.name, b.number, p.basket""", id)) {
                var key = java.util.Arrays.<Object>asList(r.get(0), r.get(2), r.get(5));
                var before = steps.get(key);
                BigDecimal quantity = r.get(9, BigDecimal.class), got = r.get(10, BigDecimal.class);
                var parts = new ArrayList<>(before == null ? List.<Part>of() : before.parts());
                parts.add(new Part(r.get(8, Integer.class), quantity, got));
                steps.put(key, new Step(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, String.class), r.get(5, UUID.class), r.get(6, String.class), r.get(7, String.class),
                        before == null ? quantity : before.quantity().add(quantity), before == null || got == null ? got : before.got().add(got), parts));
            }
            return new One(id, w.get(0, String.class), w.get(1, String.class), w.get(2, String.class), w.get(3, String.class), baskets, List.copyOf(steps.values()));
        }

        /** What was taken at one place. When it is not enough, the first baskets are filled first. */
        @PostMapping("/{id}/got")
        @Transactional
        public One got(@PathVariable UUID id, @RequestBody Got g) {
            round(id, true);
            var rows = db.fetch("SELECT id, quantity FROM inventory.pick_step WHERE round_id = ?::uuid AND location_id = ?::uuid AND item_id = ?::uuid AND lot_id IS NOT DISTINCT FROM ?::uuid ORDER BY basket, id", id, g.location(), g.item(), g.lot());
            if (rows.isEmpty()) throw Problem.notFound();
            var left = g.quantity();
            if (left != null) {
                var most = rows.stream().map(r -> r.get(1, BigDecimal.class)).reduce(BigDecimal.ZERO, BigDecimal::add);
                int decimals = db.fetchSingle("SELECT u.decimals FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", g.item()).get(0, Integer.class);
                if (left.signum() < 0 || left.compareTo(most) > 0) throw Problem.invalidField("quantity", "Enter a number from 0 to " + companies.get().number(most) + ".");
                if (left.stripTrailingZeros().scale() > decimals) throw Problem.invalidField("quantity", decimals == 0 ? "Enter a whole number." : "Enter at most " + decimals + " digits after the point.");
            }
            for (var r : rows) {
                var here = left == null ? null : left.min(r.get(1, BigDecimal.class));
                db.execute("UPDATE inventory.pick_step SET got = ?::numeric WHERE id = ?::uuid", here, r.get(0));
                if (left != null) left = left.subtract(here);
            }
            return one(id);
        }

        /** Writes what was fetched on the deliveries. What was not on the shelf is no longer kept there. */
        @PostMapping("/{id}/finish")
        @Transactional
        public Ended finish(@PathVariable UUID id) {
            var number = round(id, true).get(0, String.class);
            if (db.fetchOne("SELECT 1 FROM inventory.pick_step WHERE round_id = ?::uuid AND got IS NULL LIMIT 1", id) != null) throw Problem.conflict("Some goods are not fetched yet. Enter 0 for what is not there.");
            int ready = 0, missing = 0, skipped = 0;
            for (var delivery : db.fetch("SELECT DISTINCT delivery_id FROM inventory.pick_step WHERE round_id = ?::uuid ORDER BY 1", id).map(r -> r.get(0, UUID.class))) {
                var doc = Actor.withModuleRights(() -> records.lock(DELIVERY, delivery));
                if (!List.of("WAITING", "READY").contains(doc.text("state")) || doc.archived()) {
                    skipped++;
                    continue;
                }
                var got = new HashMap<UUID, BigDecimal>();
                boolean less = false;
                for (var s : db.fetch("SELECT line_id, stock_id, quantity, got FROM inventory.pick_step WHERE round_id = ?::uuid AND delivery_id = ?::uuid ORDER BY id", id, delivery)) {
                    BigDecimal wanted = s.get(2, BigDecimal.class), here = s.get(3, BigDecimal.class);
                    got.merge(s.get(0, UUID.class), here, BigDecimal::add);
                    if (here.compareTo(wanted) >= 0) continue;
                    less = true;
                    giveUp(s.get(0, UUID.class), s.get(1, UUID.class), wanted.subtract(here));
                }
                var lines = new ArrayList<Map<String, Object>>();
                for (var l : doc.lines("lines")) {
                    var line = new HashMap<>(l);
                    line.keySet().removeIf(k -> k.endsWith("Label"));
                    var before = l.get("picked") == null ? BigDecimal.ZERO : (BigDecimal) l.get("picked");
                    var more = got.getOrDefault((UUID) l.get("id"), BigDecimal.ZERO);
                    if (more.signum() > 0) {
                        var unit = db.fetchSingle("SELECT inventory.in_own_unit(?::uuid, ?::uuid, 1), (SELECT decimals FROM catalogue.unit WHERE id = ?::uuid)", l.get("itemId"), l.get("unitId"), l.get("unitId"));
                        before = before.add(more.divide(unit.get(0, BigDecimal.class), unit.get(1, Integer.class), RoundingMode.DOWN)).min((BigDecimal) l.get("quantity"));
                    }
                    // Empty means "all of it", so a line that nobody fetched must say 0.
                    line.put("picked", before);
                    lines.add(line);
                }
                Actor.withModuleRights(() -> { records.change(DELIVERY, delivery, doc.version(), Map.of("lines", lines)); return null; });
                history.add(DELIVERY, delivery, "goods fetched in round " + number + (less ? ", some were not there" : ""));
                if (less) missing++;
                else ready++;
            }
            db.execute("UPDATE inventory.pick_round SET state = 'DONE', ended_at = now() WHERE id = ?::uuid", id);
            return new Ended(ready, missing, skipped);
        }

        private void giveUp(UUID line, UUID stock, BigDecimal amount) {
            for (var r : db.fetch("SELECT id, quantity FROM inventory.reservation WHERE line_id = ?::uuid AND stock_id = ?::uuid ORDER BY id DESC FOR UPDATE", line, stock)) {
                var here = amount.min(r.get(1, BigDecimal.class));
                if (here.signum() == 0) return;
                if (here.compareTo(r.get(1, BigDecimal.class)) == 0) db.execute("DELETE FROM inventory.reservation WHERE id = ?::uuid", r.get(0));
                else db.execute("UPDATE inventory.reservation SET quantity = quantity - ? WHERE id = ?::uuid", here, r.get(0));
                db.execute("UPDATE inventory.stock SET reserved = reserved - ? WHERE id = ?::uuid", here, stock);
                amount = amount.subtract(here);
            }
        }

        @PostMapping("/{id}/cancel")
        @Transactional
        public void cancel(@PathVariable UUID id) {
            round(id, true);
            db.execute("UPDATE inventory.pick_round SET state = 'CANCELLED', ended_at = now() WHERE id = ?::uuid", id);
        }
    }
}
