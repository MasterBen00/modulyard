package com.modulyard.property.internal;

import static com.modulyard.property.Property.BUILDING;
import static java.math.BigDecimal.ZERO;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** Records a reviewable monthly reconciliation. The approval is an authorization for a later payout. */
@RestController
@RequestMapping("/api/property/buildings/{id}/close")
class BuildingClose {
    static final String VIEW = "property.close.view";
    static final String PREPARE = "property.close.prepare";
    static final String APPROVE = "property.close.approve";

    record Rent(UUID invoice, String number, UUID unit, String name, BigDecimal billed, BigDecimal collected, BigDecimal unpaid) {}
    record Deposit(UUID lease, String number, BigDecimal opening, BigDecimal received, BigDecimal returned, BigDecimal kept, BigDecimal closing) {}
    record Cost(UUID id, String name, BigDecimal split) {}
    record Payout(UUID owner, String name, BigDecimal collected, BigDecimal repairs, BigDecimal fee, BigDecimal payable) {}
    record Snapshot(List<Rent> rent, List<Deposit> deposits, List<Cost> costs, List<Payout> payouts) {}
    record Close(LocalDate month, BigDecimal feePercent, Snapshot snapshot, boolean canPrepare, boolean canApprove,
                 String preparedBy, OffsetDateTime preparedAt, String approvedBy, OffsetDateTime approvedAt) {}
    record Preparation(LocalDate month, BigDecimal feePercent) {}
    record Approval(LocalDate month, OffsetDateTime preparedAt) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final JsonMapper json;

    BuildingClose(DSLContext db, Records records, Company.Current companies, JsonMapper json) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.json = json;
    }

    @GetMapping
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Close view(@PathVariable UUID id, @RequestParam(required = false) LocalDate month,
               @RequestParam(defaultValue = "0") BigDecimal feePercent) {
        Actor.current().require(VIEW);
        var building = records.get(BUILDING, id);
        var from = month == null ? companies.get().today().withDayOfMonth(1).minusMonths(1) : checked(month);
        return close(id, from, rate(feePercent), building.archived());
    }

    @PostMapping
    @Transactional
    Close prepare(@PathVariable UUID id, @RequestBody Preparation input) {
        Actor.current().require(VIEW);
        Actor.current().require(PREPARE);
        lockBuilding(id);
        var month = completed(input.month());
        var fee = rate(input.feePercent());
        var snapshot = json.writeValueAsString(snapshot(id, month, fee));
        db.execute("""
                INSERT INTO property.building_close (company_id, building_id, month, fee_percent, snapshot, prepared_by)
                VALUES (platform.current_company(), ?::uuid, ?::date, ?, ?::jsonb, ?::uuid)
                ON CONFLICT (company_id, building_id, month) DO UPDATE
                   SET fee_percent = excluded.fee_percent, snapshot = excluded.snapshot, prepared_by = excluded.prepared_by, prepared_at = clock_timestamp()
                 WHERE building_close.approved_at IS NULL
                   AND (building_close.fee_percent, building_close.snapshot, building_close.prepared_by)
                       IS DISTINCT FROM (excluded.fee_percent, excluded.snapshot, excluded.prepared_by)
                """, id, month, fee, snapshot, Actor.current().userId());
        return close(id, month, fee, false);
    }

    @PostMapping("/approve")
    @Transactional
    Close approve(@PathVariable UUID id, @RequestBody Approval input) {
        Actor.current().require(VIEW);
        Actor.current().require(APPROVE);
        lockBuilding(id);
        var month = completed(input.month());
        var row = saved(id, month);
        if (row == null) throw Problem.conflict("Prepare the building close before approving it.");
        var preparedAt = row.get("prepared_at", OffsetDateTime.class);
        if (input.preparedAt() == null || !preparedAt.isEqual(input.preparedAt()))
            throw Problem.conflict("This close was prepared again. Review the new figures before approving.");
        var actor = Actor.current().userId();
        if (actor.equals(row.get("prepared_by", UUID.class)))
            throw Problem.conflict("Another person must approve this close.");
        var fee = row.get("fee_percent", BigDecimal.class);
        if (row.get("approved_at") == null) {
            var snapshot = json.writeValueAsString(snapshot(id, month, fee));
            int updated = db.execute("""
                    UPDATE property.building_close SET approved_by = ?::uuid, approved_at = clock_timestamp()
                     WHERE building_id = ?::uuid AND month = ?::date AND snapshot = ?::jsonb AND approved_at IS NULL
                    """, actor, id, month, snapshot);
            if (updated == 0) throw Problem.conflict("The source figures changed. Ask for a fresh close before approving.");
        }
        return close(id, month, fee, false);
    }

    private void lockBuilding(UUID id) {
        if (records.lock(BUILDING, id).archived()) throw Problem.conflict("Restore this building before closing a month.");
    }

    private Record saved(UUID id, LocalDate month) {
        return db.fetchOne("""
                SELECT c.*, c.snapshot::text AS snapshot_text, p.name AS preparer, a.name AS approver FROM property.building_close c
                  JOIN platform.app_user p ON p.id = c.prepared_by LEFT JOIN platform.app_user a ON a.id = c.approved_by
                 WHERE c.building_id = ?::uuid AND c.month = ?::date
                """, id, month);
    }

    private Close close(UUID id, LocalDate month, BigDecimal fee, boolean archived) {
        var row = saved(id, month);
        var canPrepare = !archived && !month.plusMonths(1).isAfter(companies.get().today()) && Actor.current().can(PREPARE);
        if (row == null) return new Close(month, fee, snapshot(id, month, fee), canPrepare, false, null, null, null, null);
        var approvedAt = row.get("approved_at", OffsetDateTime.class);
        return new Close(month, row.get("fee_percent", BigDecimal.class), json.readValue(row.get("snapshot_text", String.class), Snapshot.class),
                canPrepare && approvedAt == null, !archived && approvedAt == null && Actor.current().can(APPROVE)
                && !Actor.current().userId().equals(row.get("prepared_by", UUID.class)),
                row.get("preparer", String.class), row.get("prepared_at", OffsetDateTime.class), row.get("approver", String.class), approvedAt);
    }

    private LocalDate checked(LocalDate month) {
        if (month == null || month.getDayOfMonth() != 1 || month.getYear() < 1900 || month.isAfter(companies.get().today()))
            throw Problem.invalidField("month", "Choose a month up to the current month.");
        return month;
    }

    private LocalDate completed(LocalDate month) {
        if (checked(month).plusMonths(1).isAfter(companies.get().today()))
            throw Problem.invalidField("month", "Close the month after it ends.");
        return month;
    }

    private static BigDecimal rate(BigDecimal fee) {
        if (fee == null || fee.signum() < 0 || fee.compareTo(BigDecimal.valueOf(100)) > 0 || fee.stripTrailingZeros().scale() > 4)
            throw Problem.invalidField("feePercent", "Use a percentage between 0 and 100 with up to four decimal places.");
        return fee;
    }

    private Snapshot snapshot(UUID id, LocalDate from, BigDecimal fee) {
        var next = from.plusMonths(1);
        var rent = rent(id, from, next);
        var deposits = db.fetch("""
                SELECT l.id, l.number,
                       coalesce(sum(CASE WHEN d.kind = 'RECEIVED' THEN d.amount ELSE -d.amount END) FILTER (WHERE d.date < ?::date), 0),
                       coalesce(sum(d.amount) FILTER (WHERE d.date >= ?::date AND d.kind = 'RECEIVED'), 0),
                       coalesce(sum(d.amount) FILTER (WHERE d.date >= ?::date AND d.kind = 'RETURNED'), 0),
                       coalesce(sum(d.amount) FILTER (WHERE d.date >= ?::date AND d.kind = 'KEPT'), 0),
                       coalesce(sum(CASE WHEN d.kind = 'RECEIVED' THEN d.amount ELSE -d.amount END), 0)
                  FROM property.deposit_entry d JOIN property.lease l ON l.id = d.lease_id JOIN property.unit u ON u.id = l.unit_id
                  LEFT JOIN property.unit room ON room.id = u.room_id
                 WHERE coalesce(u.building_id, room.building_id) = ?::uuid AND d.date < ?::date
                 GROUP BY l.id ORDER BY l.number, l.id
                """, from, from, from, from, id, next).map(r -> new Deposit(r.get(0, UUID.class), r.get(1, String.class), money(r, 2),
                money(r, 3), money(r, 4), money(r, 5), money(r, 6)));
        var costs = db.fetch("""
                SELECT c.id, c.name, sum(s.amount) FROM property.cost_share s JOIN property.cost c ON c.id = s.cost_id
                  JOIN property.unit u ON u.id = s.unit_id LEFT JOIN property.unit room ON room.id = u.room_id
                 WHERE coalesce(u.building_id, room.building_id) = ?::uuid AND c.state = 'SHARED'
                   AND c.to_date >= ?::date AND c.to_date < ?::date
                   AND s.round = (SELECT max(active.round) FROM property.cost_share active WHERE active.cost_id = s.cost_id)
                 GROUP BY c.id ORDER BY c.name, c.id
                """, id, from, next).map(r -> new Cost(r.get(0, UUID.class), r.get(1, String.class), money(r, 2)));
        return new Snapshot(rent, deposits, costs, payouts(id, from, next, fee, rent));
    }

    /** Allocate mixed invoice settlements to the rent lines by their share of the gross invoice. */
    private List<Rent> rent(UUID building, LocalDate from, LocalDate next) {
        return db.fetch("""
                WITH rents AS (
                    SELECT i.id, i.number, i.date, i.kind, i.total, u.id AS unit_id, u.name, sum(g.amount) AS rent
                      FROM property.charge g JOIN accounting.invoice i ON i.id = g.invoice_id
                      JOIN property.unit u ON u.id = g.unit_id LEFT JOIN property.unit room ON room.id = u.room_id
                     WHERE coalesce(u.building_id, room.building_id) = ?::uuid AND g.kind = 'RENT'
                       AND i.state IN ('OPEN', 'PAID') AND i.date < ?::date
                     GROUP BY i.id, u.id
                )
                SELECT r.id, r.number, r.unit_id, r.name, CASE WHEN r.date >= ?::date THEN r.rent ELSE 0 END AS billed,
                       CASE WHEN r.kind <> 'CREDIT' AND r.total > 0 THEN
                           greatest(0, r.rent) * coalesce(a.cash, 0) / r.total ELSE 0 END AS collected,
                       CASE WHEN r.kind <> 'CREDIT' AND r.total > 0 THEN
                           greatest(0, r.rent) * greatest(0, r.total - coalesce(a.settled, 0)) / r.total ELSE 0 END AS unpaid
                  FROM rents r LEFT JOIN LATERAL (
                      SELECT sum(s.amount) AS settled,
                             sum(s.amount) FILTER (WHERE s.date >= ?::date AND p.source_type = 'accounting.receipt') AS cash
                        FROM accounting.open_item o JOIN accounting.settlement s ON s.owed_id = o.id
                        JOIN accounting.open_item p ON p.id = s.paid_id
                       WHERE o.source_id = r.id AND s.undone_at IS NULL AND s.date < ?::date
                  ) a ON true
                 WHERE r.date >= ?::date OR coalesce(a.cash, 0) > 0 OR r.total > coalesce(a.settled, 0) AND r.kind <> 'CREDIT'
                 ORDER BY r.date, r.id, r.unit_id
                """, building, next, from, from, next, from).map(r -> new Rent(r.get(0, UUID.class), r.get(1, String.class),
                r.get(2, UUID.class), r.get(3, String.class), money(r, 4), money(r, 5), money(r, 6)));
    }

    private List<Payout> payouts(UUID building, LocalDate from, LocalDate next, BigDecimal fee, List<Rent> rents) {
        var collected = new java.util.HashMap<UUID, BigDecimal>();
        for (var rent : rents) collected.merge(rent.unit(), rent.collected(), BigDecimal::add);
        var owners = db.fetch("""
                SELECT o.contact_id, c.name, u.id, o.share, coalesce(r.cost, 0)
                  FROM property.unit u LEFT JOIN property.unit room ON room.id = u.room_id
                  JOIN property.unit_owner o ON o.parent_id = u.id
                  JOIN contacts.contact c ON c.id = o.contact_id
                  LEFT JOIN LATERAL (SELECT sum(cost) AS cost FROM property.repair
                     WHERE unit_id = u.id AND state = 'DONE' AND archived_at IS NULL AND done_on >= ?::date AND done_on < ?::date) r ON true
                 WHERE coalesce(u.building_id, room.building_id) = ?::uuid AND (o.since IS NULL OR o.since < ?::date)
                 ORDER BY c.name, c.id, u.id, o.id
                """, from, next, building, next);
        var totals = new java.util.LinkedHashMap<UUID, Payout>();
        for (var owner : owners) {
            var contact = owner.get(0, UUID.class);
            var total = totals.getOrDefault(contact, new Payout(contact, owner.get(1, String.class), ZERO, ZERO, ZERO, ZERO));
            var share = owner.get(3, BigDecimal.class).movePointLeft(2);
            var cash = total.collected().add(collected.getOrDefault(owner.get(2, UUID.class), ZERO).multiply(share));
            var repairs = total.repairs().add(owner.get(4, BigDecimal.class).multiply(share));
            totals.put(contact, new Payout(contact, total.name(), cash, repairs, ZERO, ZERO));
        }
        return totals.values().stream().filter(p -> p.collected().signum() != 0 || p.repairs().signum() != 0).map(p -> {
            var cash = money(p.collected());
            var repairs = money(p.repairs());
            var commission = money(cash.multiply(fee.movePointLeft(2)));
            return new Payout(p.owner(), p.name(), cash, repairs, commission, cash.subtract(repairs).subtract(commission));
        }).toList();
    }

    private BigDecimal money(Record row, int column) { return money(row.get(column, BigDecimal.class)); }
    private BigDecimal money(BigDecimal value) { return value.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }
}
