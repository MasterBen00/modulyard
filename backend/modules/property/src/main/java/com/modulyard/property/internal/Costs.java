package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.property.internal.Charges.Step;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Costs that a building shares: who pays how much, by which rule, and why. */
@Component
class Costs {

    static final String APPROVE = "property.costs.approve";

    record Part(UUID unit, String name, UUID contact, String person, UUID lease, BigDecimal weight, BigDecimal amount, boolean owner) {}
    /** @param measure what the weights mean, such as "m²"; @param all the sum of the weights */
    record Division(String rule, String measure, BigDecimal all, List<Part> parts, boolean done) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Charges charges;
    private final Numbers numbers;
    private final Company.Current companies;

    Costs(DSLContext db, ObjectProvider<Records> records, Charges charges, Numbers numbers, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.charges = charges;
        this.numbers = numbers;
        this.companies = companies;
    }

    void check(Draft d) {
        if (d.number("amount") != null && d.number("amount").signum() <= 0) d.problem("amount", "Enter an amount above zero.");
        else if (d.number("amount") != null && d.number("amount").stripTrailingZeros().scale() > decimals()) d.problem("amount", "This has too many decimals.");
        if (d.date("fromDate") != null && d.date("toDate") != null && d.date("toDate").isBefore(d.date("fromDate"))) d.problem("toDate", "Choose a day on or after the first.");
        if (d.link("buildingId") != null && db.fetchOne("SELECT 1 FROM property.building WHERE id = ?::uuid AND property_id = ?::uuid", d.link("buildingId"), d.link("propertyId")) == null) d.problem("buildingId", "This belongs to another property.");
        if (d.link("billId") != null) {
            var bill = db.fetchSingle("SELECT total, (SELECT coalesce(sum(amount), 0) FROM property.cost WHERE bill_id = b.id AND state <> 'CANCELLED' AND id IS DISTINCT FROM ?::uuid) FROM accounting.bill b WHERE id = ?::uuid", d.before() == null ? null : d.before().id(), d.link("billId"));
            if (d.number("amount") != null && d.number("amount").add(bill.get(1, BigDecimal.class)).compareTo(bill.get(0, BigDecimal.class)) > 0) d.problem("amount", "This is more than the bill of the supplier" + (bill.get(1, BigDecimal.class).signum() > 0 ? ", with what is shared of it already." : "."));
        }
        if (d.isNew()) {
            d.set("state", "DRAFT");
            if (d.problems().isEmpty()) d.set("number", numbers.next("SHARE", companies.get().today()));
        }
    }

    void approve(Rec r) {
        if (r.text("receipt") == null && r.link("billId") == null && db.fetchOne("SELECT 1 FROM property.picture WHERE cost_id = ?::uuid LIMIT 1", r.id()) == null) throw Problem.conflict("Add a photo of the receipt, its number, or the bill of the supplier first.");
        divide(r);
        records.getObject().set(COST, r.id(), Map.of("state", "APPROVED", "approvedBy", Actor.current().userId(), "approvedAt", OffsetDateTime.now()), "approved");
    }
    void reopen(Rec r) {
        if (r.is("state", "SHARED")) takeBack(r);
        var values = new HashMap<String, Object>(Map.of("state", "DRAFT"));
        values.put("approvedBy", null);
        values.put("approvedAt", null);
        records.getObject().set(COST, r.id(), values, "opened again");
    }
    void cancel(Rec r) { records.getObject().set(COST, r.id(), Map.of("state", "CANCELLED"), "cancelled"); }

    private int round(UUID cost) { return db.fetchSingle("SELECT coalesce(max(round), 0) FROM property.cost_share WHERE cost_id = ?::uuid", cost).get(0, Integer.class); }
    private int decimals() { return Company.decimals(companies.get().currencyCode()); }

    private void takeBack(Rec r) {
        db.fetch("SELECT charge_id FROM property.cost_share WHERE cost_id = ?::uuid AND round = ? ORDER BY id", r.id(), round(r.id())).getValues(0, UUID.class).forEach(c -> charges.undo(c, "The cost " + r.text("number") + " was opened again"));
    }

    /** Charges everyone their part. */
    void share(Rec r) {
        var d = divide(r);
        int round = round(r.id()) + 1;
        for (var p : d.parts()) {
            var steps = List.of(new Step(r.text("name") + ", all together", r.number("amount")), new Step(d.rule() + ": " + p.weight().stripTrailingZeros().toPlainString() + " of " + d.all().stripTrailingZeros().toPlainString() + " " + d.measure(), p.amount()));
            var charge = charges.add(new Charges.New(r.link("propertyId"), p.unit(), p.lease(), p.contact(), "SHARED", r.text("name"), r.date("fromDate"), r.date("toDate"), p.amount(), steps, null, null, null, r.id(), false));
            db.execute("INSERT INTO property.cost_share (company_id, cost_id, unit_id, contact_id, charge_id, weight, amount, round) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?)", Actor.current().requireCompany(), r.id(), p.unit(), p.contact(), charge, p.weight(), p.amount(), round);
        }
        records.getObject().set(COST, r.id(), Map.of("state", "SHARED"), "shared among " + d.parts().size());
    }

    /** The division as it was charged, or how it would be now. */
    Division view(Rec r) {
        if (!r.is("state", "SHARED")) return divide(r);
        var rule = rule(r.link("ruleId"));
        var parts = db.resultQuery("""
                SELECT s.unit_id, u.name, s.contact_id, c.name, g.lease_id, s.weight, s.amount FROM property.cost_share s JOIN property.unit u ON u.id = s.unit_id JOIN contacts.contact c ON c.id = s.contact_id JOIN property.charge g ON g.id = s.charge_id
                 WHERE s.cost_id = ?::uuid AND s.round = ? ORDER BY s.id""", r.id(), round(r.id()))
                .fetch(p -> new Part(p.get(0, UUID.class), p.get(1, String.class), p.get(2, UUID.class), p.get(3, String.class), p.get(4, UUID.class), p.get(5, BigDecimal.class), p.get(6, BigDecimal.class), p.get(4) == null));
        return new Division(rule.name(), rule.measure(), parts.stream().map(Part::weight).reduce(BigDecimal.ZERO, BigDecimal::add), parts, true);
    }

    private record Rule(String name, String by, String meter, boolean empty) {
        String measure() {
            return switch (by) { case "SIZE" -> "m²"; case "PERSON" -> "people"; case "METER" -> "used"; default -> "parts"; };
        }
    }
    private Rule rule(UUID id) { return db.resultQuery("SELECT name, by, meter_kind, empty_pays FROM property.rule WHERE id = ?::uuid", id).fetchSingle(r -> new Rule(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class))); }

    private Division divide(Rec r) {
        var rule = rule(r.link("ruleId"));
        LocalDate from = r.date("fromDate"), to = r.date("toDate");
        // The beds of a room pay the part of the room together, each as much as the others, or by who lives there.
        // A unit pays by its weight. Parking, stores and shared areas pay only when the rule names them.
        var units = db.fetch("""
                SELECT u.id, u.name, CASE WHEN property.divided(u.id) THEN 0 WHEN w.weight IS NOT NULL THEN w.weight / n.beds WHEN h.kind NOT IN ('HOME', 'SHOP', 'OFFICE') THEN 0
                         ELSE CASE ? WHEN 'UNIT' THEN 1::numeric / n.beds WHEN 'SIZE' THEN h.size / n.beds
                              WHEN 'PERSON' THEN (SELECT coalesce(sum(p.people), 0) FROM property.resident p WHERE p.unit_id = u.id AND p.role <> 'STAFF' AND p.archived_at IS NULL AND p.starts_on <= ?::date AND (p.ends_on IS NULL OR p.ends_on >= ?::date))
                              ELSE (SELECT coalesce(sum(g.used), 0) / n.beds FROM property.meter m JOIN property.tariff t ON t.id = m.tariff_id JOIN property.reading g ON g.meter_id = m.id WHERE m.unit_id = h.id AND t.kind = ? AND g.archived_at IS NULL AND g.date BETWEEN ?::date AND ?::date) END END,
                       l.id, l.contact_id, c.name, l.pays_shared
                  FROM property.unit u JOIN property.unit h ON h.id = coalesce(u.room_id, u.id) CROSS JOIN LATERAL (SELECT greatest(count(*), 1) AS beds FROM property.unit b WHERE b.room_id = h.id AND b.archived_at IS NULL) n
                  LEFT JOIN property.rule_weight w ON w.unit_id = h.id AND w.parent_id = ?::uuid
                  LEFT JOIN LATERAL (SELECT x.id, x.contact_id, x.pays_shared FROM property.lease x WHERE x.unit_id = u.id AND x.state IN ('ACTIVE', 'NOTICE', 'ENDED') AND daterange(x.starts_on, coalesce(x.last_on, x.ends_on), '[]') && daterange(?::date, ?::date, '[]') ORDER BY x.starts_on DESC LIMIT 1) l ON true
                  LEFT JOIN contacts.contact c ON c.id = l.contact_id
                 WHERE u.property_id = ?::uuid AND (?::uuid IS NULL OR u.building_id = ?::uuid) AND u.archived_at IS NULL ORDER BY u.name, u.id""",
                rule.by(), to, to, rule.meter(), from, to, r.link("ruleId"), from, to, r.link("propertyId"), r.link("buildingId"), r.link("buildingId"));
        var unknown = units.stream().filter(u -> u.get(2) == null).map(u -> u.get(1, String.class)).toList();
        if (!unknown.isEmpty()) throw Problem.conflict("The size is missing for " + String.join(", ", unknown.subList(0, Math.min(5, unknown.size()))) + ".");
        var paying = units.stream().filter(u -> u.get(2, BigDecimal.class).signum() > 0 && (rule.empty() || u.get(3) != null)).toList();
        if (paying.isEmpty()) throw Problem.conflict(rule.by().equals("METER") ? "There are no meter readings in these days." : rule.by().equals("PERSON") ? "Nobody lives here on the last of these days." : "No unit pays by this rule.");
        var amounts = Split.of(r.number("amount"), paying.stream().map(u -> u.get(2, BigDecimal.class)).toList(), decimals());
        var parts = new ArrayList<Part>();
        for (int i = 0; i < paying.size(); i++) {
            var u = paying.get(i);
            if (u.get(3) != null && u.get(6, Boolean.class)) {
                parts.add(new Part(u.get(0, UUID.class), u.get(1, String.class), u.get(4, UUID.class), u.get(5, String.class), u.get(3, UUID.class), u.get(2, BigDecimal.class), amounts.get(i), false));
                continue;
            }
            var owners = db.fetch("SELECT o.contact_id, c.name, o.share FROM property.unit_owner o JOIN contacts.contact c ON c.id = o.contact_id WHERE o.parent_id = (SELECT coalesce(room_id, id) FROM property.unit WHERE id = ?::uuid) ORDER BY o.position", u.get(0, UUID.class));
            if (owners.isEmpty()) throw Problem.conflict(u.get(1) + " has no tenant who pays, and no owner. Add the owner to the unit, or leave it out of the rule with a 0.");
            var each = Split.of(amounts.get(i), owners.getValues(2, BigDecimal.class), decimals());
            for (int o = 0; o < owners.size(); o++) parts.add(new Part(u.get(0, UUID.class), u.get(1, String.class), owners.get(o).get(0, UUID.class), owners.get(o).get(1, String.class), null,
                    u.get(2, BigDecimal.class).multiply(owners.get(o).get(2, BigDecimal.class)).movePointLeft(2), each.get(o), true));
        }
        return new Division(rule.name(), rule.measure(), parts.stream().map(Part::weight).reduce(BigDecimal.ZERO, BigDecimal::add), parts, false);
    }
}
