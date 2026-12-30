package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Compare individually tracked units and take a fresh availability decision within the booking transaction. */
@RestController
@RequestMapping("/api/rental/contracts/{id}/recovery")
class Recovery {
    static final String PLAN = "rental.recovery.plan";

    enum Kind { LOCAL, TRANSFER, SUBSTITUTE, SUPPLIER }
    record Choice(Kind kind, UUID unit, int version) {}
    record Option(Kind kind, UUID unit, String unitName, UUID item, String itemName, UUID source, String sourceName,
                  UUID supplierHire, LocalDate transferOn, BigDecimal rent, BigDecimal directCost, BigDecimal afterDirectCost) {}
    record Comparison(int version, UUID item, String itemName, LocalDate from, LocalDate until, List<Option> options) {}
    record Move(UUID id, String unit, String destination, LocalDate on, boolean arrived) {}
    private record Candidate(UUID unit, String name, UUID item, UUID place, UUID supplierHire, BigDecimal supplierCost) {}

    private final DSLContext db;
    private final Records records;
    private final Contracts contracts;
    private final Items items;
    private final Access access;
    private final Company.Current companies;

    Recovery(DSLContext db, Records records, Contracts contracts, Items items, Access access, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.contracts = contracts;
        this.items = items;
        this.access = access;
        this.companies = companies;
    }

    @GetMapping
    @Transactional(readOnly = true)
    Comparison compare(@PathVariable UUID id) {
        Actor.current().require(PLAN);
        var quote = records.get(CONTRACT, id);
        access.edit(CONTRACT, quote);
        return compare(quote);
    }

    @GetMapping("/moves")
    @Transactional(readOnly = true)
    List<Move> moves(@PathVariable UUID id) {
        records.get(CONTRACT, id);
        return db.fetch("""
                SELECT b.id, u.name, p.name, b.starts_on, b.state = 'ENDED'
                  FROM rental.recovery_move m
                  JOIN rental.block b ON b.company_id = m.company_id AND b.id = m.block_id
                  JOIN rental.unit u ON u.company_id = m.company_id AND u.id = m.unit_id
                  JOIN platform.branch p ON p.company_id = m.company_id AND p.id = m.to_branch_id
                 WHERE m.contract_id = ?::uuid ORDER BY b.starts_on, b.id
                """, id).map(r -> new Move(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class),
                r.get(3, LocalDate.class), Boolean.TRUE.equals(r.get(4, Boolean.class))));
    }

    @PostMapping
    @Transactional
    void use(@PathVariable UUID id, @RequestBody Choice choice) {
        Actor.current().require(PLAN);
        var quote = records.lock(CONTRACT, id);
        access.edit(CONTRACT, quote);
        if (!quote.is("state", "QUOTE") || quote.version() != choice.version())
            throw Problem.conflict("The quote changed. Open it again before choosing a unit.");
        var option = compare(quote).options().stream()
                .filter(o -> o.kind() == choice.kind() && o.unit().equals(choice.unit())).findFirst()
                .orElseThrow(() -> Problem.conflict("That option is no longer available. Check the choices again."));
        var hire = contracts.hires(id).getFirst();
        if (option.kind() == Kind.SUBSTITUTE) {
            var values = new HashMap<String, Object>();
            values.put("lines", List.of(Map.of("itemId", option.item(), "unitId", option.unit(), "quantity", 1)));
            values.put("deposit", null);
            records.change(CONTRACT, id, quote.version(), values);
            return;
        }
        // Book and move together. The exclusion constraint covers racing reservations and branch moves.
        db.fetch("SELECT 1 FROM rental.item WHERE id = ?::uuid FOR NO KEY UPDATE", hire.item());
        if (option.kind() == Kind.TRANSFER) {
            var destination = quote.link("branchId");
            var block = records.create(BLOCK, Map.of("name", "Branch transfer for " + quote.text("number"),
                    "itemId", hire.item(), "unitId", option.unit(), "startsOn", option.transferOn(),
                    "endsOn", option.transferOn(), "toBranchId", destination));
            db.execute("""
                    INSERT INTO rental.recovery_move (company_id, block_id, contract_id, unit_id, from_branch_id, to_branch_id)
                    VALUES (platform.current_company(), ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid)
                    """, block, id, option.unit(), option.source(), destination);
        }
        db.execute("UPDATE rental.contract_line SET unit_id = ?::uuid WHERE id = ?::uuid", option.unit(), hire.line());
        db.execute("UPDATE rental.hire SET unit_id = ?::uuid WHERE id = ?::uuid", option.unit(), hire.id());
        contracts.reserve(quote);
    }

    private Comparison compare(Rec quote) {
        var hires = contracts.hires(quote.id());
        if (!quote.is("state", "QUOTE") || hires.size() != 1)
            return new Comparison(quote.version(), null, null, null, null, List.of());
        var hire = hires.getFirst();
        var original = items.get(hire.item());
        if (!original.unit() || original.archived() || hire.quantity() != 1 || hire.terms().free())
            return new Comparison(quote.version(), null, null, null, null, List.of());
        var zone = companies.get().timeZone();
        var from = hire.from().withZoneSameInstant(zone).toLocalDate();
        var until = hire.to().plusMinutes(hire.terms().prepare()).withZoneSameInstant(zone).toLocalDate();
        var transferOn = from.minusDays(1);
        var start = Contracts.utc(hire.from());
        var destination = quote.link("branchId");
        boolean canTransfer = destination != null && !transferOn.isBefore(companies.get().today());
        var moveStart = canTransfer ? transferOn.atStartOfDay(zone).toOffsetDateTime() : start;
        var candidates = db.fetch("""
                SELECT u.id, u.name, u.item_id, rental.unit_place(u.id, ?::timestamptz, ?::uuid),
                       s.id, s.cost / s.quantity
                  FROM rental.unit u
                  JOIN rental.item i ON i.company_id = u.company_id AND i.id = u.item_id
                  JOIN rental.item original ON original.company_id = i.company_id AND original.id = ?::uuid
                  LEFT JOIN rental.hired_in s ON s.company_id = u.company_id AND u.id = ANY(s.units)
                 WHERE u.state = 'READY' AND u.archived_at IS NULL AND i.archived_at IS NULL
                   AND (s.id IS NULL OR (s.state = 'AGREED' AND s.archived_at IS NULL))
                   AND (i.id = original.id OR (i.kind = 'UNIT' AND s.id IS NULL
                        AND lower(nullif(trim(i.recovery_group), '')) = lower(nullif(trim(original.recovery_group), ''))
                        AND NOT EXISTS (SELECT 1 FROM rental.item_part p WHERE p.parent_id = i.id AND p.included)))
                   AND NOT EXISTS (SELECT 1 FROM rental.taken t WHERE t.unit_id = u.id
                         AND t.during && tstzrange(?::timestamptz, ?::timestamptz))
                 ORDER BY u.name, u.id
                """, moveStart, quote.id(), original.id(), start, Contracts.utc(hire.to()))
                .map(r -> new Candidate(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class),
                        r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, BigDecimal.class)));
        var options = new ArrayList<Option>();
        var alternatives = new HashMap<UUID, Terms>();
        for (var candidate : candidates) {
            boolean substitute = !candidate.item().equals(original.id());
            var terms = substitute
                    ? alternatives.computeIfAbsent(candidate.item(), k -> items.terms(items.get(k), false))
                    : hire.terms();
            var blocks = terms.blocks(hire.from(), hire.to());
            if (blocks == null) continue;
            var end = Contracts.utc(hire.to().plusMinutes(terms.prepare()));
            var rent = contracts.round(Pricing.total(blocks));
            if (available(candidate.unit(), start, end)
                    && items.fits(candidate.unit(), start, end, destination, Contracts.end(quote), quote.id())) {
                var kind = substitute ? Kind.SUBSTITUTE : candidate.supplierHire() == null ? Kind.LOCAL : Kind.SUPPLIER;
                var cost = kind == Kind.SUPPLIER ? candidate.supplierCost() : BigDecimal.ZERO;
                options.add(option(kind, candidate, terms.item(), null, rent, cost));
            } else if (canTransfer && !substitute && candidate.supplierHire() == null && candidate.place() != null
                    && !Objects.equals(candidate.place(), destination) && available(candidate.unit(), moveStart, end)
                    && nextFits(candidate.unit(), end, Contracts.end(quote))) {
                options.add(option(Kind.TRANSFER, candidate, terms.item(), transferOn, rent, transferCost(candidate.place(), destination)));
            }
        }
        options.sort(java.util.Comparator.comparing(Option::kind).thenComparing(Option::unitName).thenComparing(Option::unit));
        return new Comparison(quote.version(), original.id(), original.name(), from, until, options);
    }

    private Option option(Kind kind, Candidate c, String name, LocalDate on, BigDecimal rent, BigDecimal cost) {
        var directCost = cost == null ? null : contracts.round(cost);
        return new Option(kind, c.unit(), c.name(), c.item(), name, c.place(), items.branch(c.place()), c.supplierHire(), on,
                rent, directCost, directCost == null ? null : rent.subtract(directCost));
    }

    private boolean available(UUID unit, OffsetDateTime from, OffsetDateTime until) {
        return db.fetchOne("""
                SELECT 1 FROM rental.taken WHERE unit_id = ?::uuid AND during && tstzrange(?::timestamptz, ?::timestamptz) LIMIT 1
                """, unit, from, until) == null;
    }

    private boolean nextFits(UUID unit, OffsetDateTime end, UUID branch) {
        var next = db.fetchOne("""
                SELECT starts_in FROM rental.unit_move WHERE unit_id = ?::uuid AND lower(during) >= ?::timestamptz
                 ORDER BY lower(during) LIMIT 1
                """, unit, end);
        return next == null || next.get(0) == null || branch.equals(next.get(0, UUID.class));
    }

    private BigDecimal transferCost(UUID source, UUID destination) {
        var route = db.fetchOne("""
                SELECT transfer_cost FROM rental.route WHERE archived_at IS NULL
                   AND ((from_id = ?::uuid AND to_id = ?::uuid) OR (both_ways AND from_id = ?::uuid AND to_id = ?::uuid))
                 ORDER BY (from_id = ?::uuid) DESC, id LIMIT 1
                """, source, destination, destination, source, source);
        return route == null ? null : route.get(0, BigDecimal.class);
    }
}
