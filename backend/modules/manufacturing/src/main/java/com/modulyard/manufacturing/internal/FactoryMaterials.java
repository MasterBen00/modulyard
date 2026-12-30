package com.modulyard.manufacturing.internal;

import com.modulyard.inventory.Inventory;
import com.modulyard.manufacturing.Manufacturing;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Warehouse recovery options and the dated inventory movements which feed the production schedule. */
@Component
class FactoryMaterials {
    record Choice(UUID from, String warehouse, String location, BigDecimal quantity, LocalDate arrivesOn) {}
    record Suggestion(UUID item, LocalDate neededOn, List<Choice> choices) {}
    record Transfer(UUID requestId, UUID warehouse, UUID item, UUID from, BigDecimal quantity, LocalDate neededOn,
                    LocalDate expectedOn, int days, int together) {}
    record Incoming(UUID warehouse, UUID item, LocalDate arrivesOn, BigDecimal quantity, String number, UUID id, String state, String name) {}
    record Balance(UUID warehouse, UUID item, String name, BigDecimal usable, BigDecimal free, BigDecimal held, BigDecimal expired) {}
    private record Source(UUID from, String warehouse, String location, BigDecimal free) {}
    private record Claim(UUID source, UUID item) {}

    private final DSLContext db;
    private final Company.Current companies;

    FactoryMaterials(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    static boolean mayTransfer() {
        var actor = Actor.current();
        return actor.scopeOf(Inventory.TRANSFER + ".create").orElse(null) == Scope.ALL
                && actor.scopeOf(Inventory.WAREHOUSE + ".view").orElse(null) == Scope.ALL
                && actor.scopeOf(Inventory.LOCATION + ".view").orElse(null) == Scope.ALL;
    }

    /** Physical hold locations and held or recalled lots at storage never count as usable. */
    List<Balance> balances(UUID warehouse, LocalDate today) {
        return db.resultQuery("""
                WITH counted AS (
                    SELECT p.warehouse_id, s.item_id, i.name, s.quantity, s.reserved,
                           p.kind = 'HOLD' OR coalesce(b.state, 'FINE') <> 'FINE' AS held,
                           b.expires_on < ?::date AS expired
                      FROM inventory.stock s JOIN inventory.location p ON p.id = s.location_id
                      JOIN catalogue.item i ON i.id = s.item_id LEFT JOIN inventory.lot b ON b.id = s.lot_id
                     WHERE p.kind IN ('STORAGE','HOLD') AND (?::uuid IS NULL OR p.warehouse_id = ?::uuid)
                )
                SELECT warehouse_id, item_id, name,
                       coalesce(sum(quantity) FILTER (WHERE NOT held AND expired IS NOT TRUE), 0),
                       coalesce(sum(quantity - reserved) FILTER (WHERE NOT held AND expired IS NOT TRUE), 0),
                       coalesce(sum(quantity) FILTER (WHERE held), 0),
                       coalesce(sum(quantity) FILTER (WHERE NOT held AND expired), 0)
                  FROM counted GROUP BY warehouse_id, item_id, name
                """, today, warehouse, warehouse)
                .fetch(r -> new Balance(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class),
                        r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class)));
    }

    /** Amount held for this particular line that the floor could use today. */
    static final String RESERVED = """
            SELECT coalesce(sum(r.quantity), 0) FROM inventory.reservation r
              JOIN inventory.stock s ON s.id = r.stock_id JOIN inventory.location p ON p.id = s.location_id
              LEFT JOIN inventory.lot b ON b.id = s.lot_id
             WHERE r.line_id = %s AND p.kind = 'STORAGE' AND coalesce(b.state, 'FINE') = 'FINE'
               AND (b.expires_on IS NULL OR b.expires_on >= ?::date)
            """;


    List<Suggestion> suggestions(UUID warehouse, LocalDate today, List<MaterialPlan.Row> rows) {
        if (!mayTransfer()) return List.of();
        var sources = new HashMap<UUID, List<Source>>();
        var assigned = new HashMap<Claim, BigDecimal>();
        var output = new ArrayList<Suggestion>();
        for (var row : rows.stream().sorted(java.util.Comparator.comparing(MaterialPlan.Row::neededOn).thenComparing(MaterialPlan.Row::item)).toList()) {
            var left = row.quantity();
            var options = new ArrayList<Choice>();
            for (var source : sources.computeIfAbsent(row.item(), item -> sources(warehouse, item, today))) {
                var key = new Claim(source.from(), row.item());
                var quantity = source.free().subtract(assigned.getOrDefault(key, BigDecimal.ZERO)).min(left);
                if (quantity.signum() <= 0) continue;
                options.add(new Choice(source.from(), source.warehouse(), source.location(), quantity, today.plusDays(1)));
                assigned.merge(key, quantity, BigDecimal::add);
                left = left.subtract(quantity);
                if (left.signum() == 0) break;
            }
            if (!options.isEmpty()) output.add(new Suggestion(row.item(), row.neededOn(), List.copyOf(options)));
        }
        return output;
    }

    private List<Source> sources(UUID destination, UUID item, LocalDate today) {
        return db.resultQuery("""
                WITH places AS (
                    SELECT p.id, p.warehouse_id, p.name AS place, w.name AS warehouse,
                           sum(CASE WHEN coalesce(b.state, 'FINE') = 'FINE' AND (b.expires_on IS NULL OR b.expires_on >= ?::date)
                                    AND s.owner_contact_id IS NULL THEN s.quantity - s.reserved ELSE 0 END)
                           - coalesce((SELECT sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity))
                               FROM inventory.transfer t JOIN inventory.transfer_line l ON l.parent_id = t.id
                                WHERE t.from_id = p.id AND t.state = 'WAITING' AND t.archived_at IS NULL AND l.item_id = ?::uuid), 0) AS free
                      FROM inventory.stock s JOIN inventory.location p ON p.id = s.location_id
                      JOIN inventory.warehouse w ON w.id = p.warehouse_id LEFT JOIN inventory.lot b ON b.id = s.lot_id
                     WHERE s.item_id = ?::uuid AND p.kind = 'STORAGE' AND p.archived_at IS NULL AND w.archived_at IS NULL AND w.id <> ?::uuid
                     GROUP BY p.id, w.name
                ), budgets AS (
                    SELECT p.warehouse_id, sum(p.free) - coalesce(max(rr.at_least), 0)
                       - coalesce((SELECT sum(greatest(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity) -
                                   coalesce((SELECT sum(r.quantity) FROM inventory.reservation r WHERE r.line_id = l.id), 0), 0))
                             FROM inventory.delivery d JOIN inventory.delivery_line l ON l.parent_id = d.id
                            WHERE d.warehouse_id = p.warehouse_id AND d.state IN ('WAITING','READY') AND d.archived_at IS NULL AND l.item_id = ?::uuid), 0)
                       - coalesce((SELECT sum(greatest(m.quantity - m.used -
                                  coalesce((SELECT sum(r.quantity) FROM inventory.reservation r WHERE r.line_id = m.id AND r.holder_id = o.id), 0), 0))
                             FROM manufacturing.production_order o JOIN manufacturing.order_material m ON m.parent_id = o.id
                            WHERE o.warehouse_id = p.warehouse_id AND o.state IN ('PLANNED','RELEASED','DOING') AND o.archived_at IS NULL AND m.item_id = ?::uuid), 0) AS surplus
                      FROM places p LEFT JOIN inventory.reorder_rule rr ON rr.warehouse_id = p.warehouse_id AND rr.item_id = ?::uuid AND rr.archived_at IS NULL
                     GROUP BY p.warehouse_id
                ), ranked AS (
                    SELECT p.*, b.surplus - coalesce(sum(p.free) OVER (
                        PARTITION BY p.warehouse_id ORDER BY p.free DESC, p.id ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING), 0) headroom
                      FROM places p JOIN budgets b ON b.warehouse_id = p.warehouse_id WHERE p.free > 0
                )
                SELECT id, warehouse, place, least(free, headroom) FROM ranked WHERE headroom > 0 ORDER BY warehouse, free DESC, id
                """, today.plusDays(1), item, item, destination, item, item, item)
                .fetch(r -> new Source(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, BigDecimal.class)));
    }

    /** Drafts only reduce duplicate purchasing advice. Only dispatched transfers are dated supply for the floor forecast. */
    List<Incoming> incoming(UUID warehouse, LocalDate today, boolean drafts) {
        return db.resultQuery("""
                SELECT p.warehouse_id, x.item_id, t.expected_on, x.quantity, t.number, t.id, t.state, i.name
                  FROM inventory.transfer t JOIN inventory.location p ON p.id = t.to_id
                  JOIN inventory.location f ON f.id = t.from_id
                  JOIN LATERAL (
                       SELECT l.item_id, sum(inventory.in_own_unit(l.item_id, l.unit_id, l.quantity)) AS quantity
                         FROM inventory.transfer_line l WHERE l.parent_id = t.id AND t.state = 'WAITING' GROUP BY l.item_id
                       UNION ALL
                       SELECT m.item_id, sum(m.quantity)
                         FROM inventory.move m LEFT JOIN inventory.lot b ON b.id = m.lot_id
                        WHERE m.source_id = t.id AND m.source_type = 'inventory.transfer' AND m.reason = 'Sent' AND t.state = 'SENT'
                          AND coalesce(b.state, 'FINE') = 'FINE' AND (b.expires_on IS NULL OR b.expires_on >= greatest(?::date, t.expected_on))
                          AND m.owner_contact_id IS NULL GROUP BY m.item_id
                  ) x ON true JOIN catalogue.item i ON i.id = x.item_id
                 WHERE t.archived_at IS NULL AND t.expected_on IS NOT NULL AND f.warehouse_id <> p.warehouse_id
                   AND (t.state = 'SENT' OR ? AND t.state = 'WAITING')
                   AND (?::uuid IS NULL OR p.warehouse_id = ?::uuid)
                 ORDER BY t.expected_on, t.id
                """, today, drafts, warehouse, warehouse)
                .fetch(r -> new Incoming(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class),
                        r.get(4, String.class), r.get(5, UUID.class), r.get(6, String.class), r.get(7, String.class)));
    }

    UUID draft(Transfer ask, MaterialPlan planning, Records records) {
        Actor.current().require(Manufacturing.ORDER + ".create");
        if (!mayTransfer()) throw Problem.notAllowed("Creating a material transfer needs company-wide warehouse and transfer access.");
        if (ask.requestId() == null || ask.item() == null || ask.warehouse() == null || ask.from() == null || ask.neededOn() == null
                || ask.expectedOn() == null || ask.quantity() == null || ask.quantity().signum() <= 0)
            throw Problem.invalid("Choose a dated shortage, a source and a positive quantity.");
        var company = Actor.current().requireCompany();
        db.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", company + " material request " + ask.requestId());
        var old = db.fetchOne("""
                SELECT transfer_id, warehouse_id, item_id, from_id, quantity, needed_on, expected_on
                  FROM manufacturing.transfer_request WHERE request_id = ?::uuid
                """, ask.requestId());
        if (old != null) {
            if (!ask.warehouse().equals(old.get(1, UUID.class)) || !ask.item().equals(old.get(2, UUID.class)) || !ask.from().equals(old.get(3, UUID.class))
                    || ask.quantity().compareTo(old.get(4, BigDecimal.class)) != 0
                    || !ask.neededOn().equals(old.get(5, LocalDate.class)) || !ask.expectedOn().equals(old.get(6, LocalDate.class)))
                throw Problem.conflict("This transfer request already saved different details.");
            return old.get(0, UUID.class);
        }
        var today = companies.get().today();
        if (ask.expectedOn().isBefore(today) || ask.expectedOn().isAfter(today.plusDays(365)))
            throw Problem.invalidField("expectedOn", "Choose an arrival from today through the next year.");
        db.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", company + " material source " + ask.item());
        var plan = planning.plan(ask.warehouse(), ask.days(), ask.together());
        var fits = plan.transfers().stream().filter(s -> s.item().equals(ask.item()) && s.neededOn().equals(ask.neededOn()))
                .flatMap(s -> s.choices().stream()).anyMatch(c -> c.from().equals(ask.from()) && c.quantity().compareTo(ask.quantity()) >= 0);
        if (!fits || sources(ask.warehouse(), ask.item(), ask.expectedOn().minusDays(1)).stream()
                .noneMatch(s -> s.from().equals(ask.from()) && s.free().compareTo(ask.quantity()) >= 0))
            throw Problem.conflict("This shortage or the usable source stock changed. Refresh the material plan.");
        var to = db.fetchOne("SELECT id FROM inventory.location WHERE warehouse_id = ?::uuid AND is_main AND kind = 'STORAGE' AND archived_at IS NULL", ask.warehouse());
        if (to == null) throw Problem.conflict("The destination warehouse needs a main storage location.");
        var transfer = records.create(Inventory.TRANSFER, Map.of("fromId", ask.from(), "toId", to.get(0, UUID.class), "date", today,
                "expectedOn", ask.expectedOn(), "reference", "Material plan " + ask.neededOn(), "usableOnly", true,
                "lines", List.of(Map.of("itemId", ask.item(), "quantity", ask.quantity()))));
        db.execute("""
                INSERT INTO manufacturing.transfer_request (company_id, request_id, transfer_id, warehouse_id, item_id, from_id, quantity, needed_on, expected_on)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?::date, ?::date)
                """, company, ask.requestId(), transfer, ask.warehouse(), ask.item(), ask.from(), ask.quantity(), ask.neededOn(), ask.expectedOn());
        return transfer;
    }

    @RestController
    static class Web {
        record Made(UUID id) {}
        private final FactoryMaterials recovery;
        private final MaterialPlan planning;
        private final Records records;

        Web(FactoryMaterials recovery, MaterialPlan planning, Records records) {
            this.recovery = recovery;
            this.planning = planning;
            this.records = records;
        }

        @PostMapping("/api/manufacturing/plan/transfers")
        @Transactional
        public Made transfer(@RequestBody Transfer ask) {
            return new Made(recovery.draft(ask, planning, records));
        }
    }
}
