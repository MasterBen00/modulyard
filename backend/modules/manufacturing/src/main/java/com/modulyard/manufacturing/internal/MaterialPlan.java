package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.ORDER;

import com.modulyard.catalogue.Buying;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Looks day by day at everything one warehouse needs and gets, down through every level of the material lists:
 * what to make and buy, how much, and when to start.
 */
@Component
class MaterialPlan {

    /** A working day of one place, to turn minutes into days. */
    private static final BigDecimal DAY = BigDecimal.valueOf(480);
    private static final int MOST = 2000;

    /** @param why the order it belongs to */
    private record Move(LocalDate day, BigDecimal quantity, String why) {}
    private record Rule(BigDecimal atLeast, BigDecimal fillTo, UUID supplier) {}

    /** @param startOn when to begin or to order; @param late that day has passed; @param unknown nobody wrote down how long the supplier takes */
    record Row(UUID item, String name, String unit, boolean make, BigDecimal quantity, LocalDate neededOn, LocalDate startOn, boolean late, boolean unknown, UUID supplier, String supplierName, List<String> reasons) {}
    /** Something that is on its way already, but too late. */
    record Hurry(UUID item, String name, String unit, BigDecimal quantity, String what, LocalDate comesOn, LocalDate neededOn) {}
    record Plan(LocalDate today, LocalDate until, List<Row> rows, List<Hurry> hurry, boolean mayBuy,
                List<FactoryMaterials.Suggestion> transfers, List<FactoryMaterials.Incoming> incoming, List<FactoryMaterials.Balance> unavailable) {}
    record Chosen(UUID item, boolean make, BigDecimal quantity, LocalDate neededOn, LocalDate startOn, UUID supplier, String reasons) {}
    record Made(int make, int buy) {}

    private final DSLContext db;
    private final MaterialLists lists;
    private final ObjectProvider<Buying> buying;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final FactoryMaterials recovery;

    MaterialPlan(DSLContext db, MaterialLists lists, ObjectProvider<Buying> buying, ObjectProvider<Records> records, Company.Current companies, FactoryMaterials recovery) {
        this.db = db;
        this.lists = lists;
        this.buying = buying;
        this.records = records;
        this.companies = companies;
        this.recovery = recovery;
    }

    /** @param days how far to look; @param together needs within this many days are met at once */
    Plan plan(UUID warehouse, int days, int together) {
        if (days < 1 || days > 365) throw Problem.invalidField("days", "Use between 1 and 365.");
        if (together < 1 || together > 90) throw Problem.invalidField("together", "Use between 1 and 90.");
        if (db.fetchOne("SELECT 1 FROM inventory.warehouse WHERE id = ?::uuid AND archived_at IS NULL LIMIT 1", warehouse) == null) throw Problem.notFound();
        var today = companies.get().today();
        var until = today.plusDays(days);
        var needs = needs(warehouse, today);
        var coming = coming(warehouse, today);
        var balances = recovery.balances(warehouse, today).stream().collect(java.util.stream.Collectors.toMap(FactoryMaterials.Balance::item, b -> b));
        var transfers = recovery.incoming(warehouse, today, true);
        for (var transfer : transfers) {
            var arrival = transfer.arrivesOn().isBefore(today) ? today : transfer.arrivesOn();
            coming.computeIfAbsent(transfer.item(), k -> new ArrayList<>()).add(new Move(arrival, transfer.quantity(),
                    transfer.state().equals("SENT") ? transfer.number() : "Draft stock transfer"));
        }
        var rules = new HashMap<UUID, Rule>();
        for (var r : db.fetch("SELECT item_id, at_least, fill_to, supplier_id FROM inventory.reorder_rule WHERE warehouse_id = ?::uuid AND archived_at IS NULL", warehouse)) rules.put(r.get(0, UUID.class), new Rule(r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, UUID.class)));
        var materials = new HashMap<UUID, Set<UUID>>();
        for (var r : db.fetch("SELECT DISTINCT m.item_id, l.item_id FROM manufacturing.material_list m JOIN manufacturing.material_line l ON l.parent_id = m.id WHERE m.state = 'ACTIVE' AND m.archived_at IS NULL")) materials.computeIfAbsent(r.get(0, UUID.class), k -> new LinkedHashSet<>()).add(r.get(1, UUID.class));

        var started = new HashSet<>(needs.keySet());
        started.addAll(rules.keySet());
        var rows = new ArrayList<Row>();
        var hurry = new ArrayList<Hurry>();
        // A product comes before what it is made of, so that all needs of a material are known when its turn comes.
        for (var item : inOrder(started, materials)) {
            var info = db.fetchSingle("SELECT i.name, u.symbol, coalesce(u.decimals, 0), i.archived_at IS NOT NULL FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", item);
            if (info.get(3, Boolean.class)) continue;
            var rule = rules.getOrDefault(item, new Rule(BigDecimal.ZERO, BigDecimal.ZERO, null));
            var asked = needs.getOrDefault(item, List.of());
            if (asked.isEmpty() && rule.atLeast().signum() == 0) continue;
            var balance = balances.get(item);
            one(item, info.get(0, String.class), info.get(1, String.class), info.get(2, Integer.class), warehouse, today, until, together, rule, asked,
                    coming.getOrDefault(item, List.of()), needs, rows, hurry, balance == null ? BigDecimal.ZERO : balance.usable());
            if (rows.size() > MOST) throw Problem.conflict("This plan is too long. Look at fewer days, or put more needs together.");
        }
        rows.sort(Comparator.comparing(Row::startOn).thenComparing(Row::name));
        return new Plan(today, until, rows, hurry, buying.getIfAvailable() != null, recovery.suggestions(warehouse, today, rows),
                transfers.stream().filter(t -> !t.arrivesOn().isAfter(until)).toList(), balances.values().stream()
                        .filter(b -> needs.containsKey(b.item()) || rules.containsKey(b.item()))
                        .filter(b -> b.held().signum() > 0 || b.expired().signum() > 0)
                        .sorted(Comparator.comparing(FactoryMaterials.Balance::name).thenComparing(FactoryMaterials.Balance::item)).toList());
    }

    private void one(UUID item, String name, String unit, int digits, UUID warehouse, LocalDate today, LocalDate until, int together, Rule rule, List<Move> asked, List<Move> comes, Map<UUID, List<Move>> needs, List<Row> rows, List<Hurry> hurry, BigDecimal level) {
        var out = asked.stream().filter(m -> !m.day().isAfter(until)).sorted(Comparator.comparing(Move::day)).toList();
        var in = new ArrayList<>(comes.stream().sorted(Comparator.comparing(Move::day)).toList());
        // Drafts have no sure day. Whoever places them sees the day they are needed, so they count as in time.
        var drafted = buying.getIfAvailable() == null ? BigDecimal.ZERO : buying.getObject().drafted(item, warehouse);
        level = level.add(drafted);
        var days = new LinkedHashSet<LocalDate>();
        days.add(today);
        out.forEach(m -> days.add(m.day()));
        int next = 0;
        for (var day : days) {
            while (!in.isEmpty() && !in.getFirst().day().isAfter(day)) level = level.add(in.removeFirst().quantity());
            for (; next < out.size() && !out.get(next).day().isAfter(day); next++) level = level.subtract(out.get(next).quantity());
            while (level.compareTo(rule.atLeast()) < 0 && !in.isEmpty()) {
                var late = in.removeFirst();
                hurry.add(new Hurry(item, name, unit, late.quantity(), late.why(), late.day(), day));
                level = level.add(late.quantity());
            }
            if (level.compareTo(rule.atLeast()) >= 0) continue;
            // Everything that is needed soon after comes with it.
            var last = day.plusDays(together - 1L);
            var soon = out.subList(next, out.size()).stream().filter(m -> !m.day().isAfter(last)).toList();
            var then = soon.stream().map(Move::quantity).reduce(level, BigDecimal::subtract);
            var quantity = rule.atLeast().max(rule.fillTo()).subtract(then).setScale(digits, RoundingMode.CEILING);
            var reasons = new LinkedHashSet<String>();
            out.stream().filter(m -> !m.day().isBefore(day) || day.equals(today)).filter(m -> !m.day().isAfter(last)).forEach(m -> reasons.add(m.why()));
            if (rule.atLeast().signum() > 0) reasons.add("the lowest amount");
            rows.add(row(item, name, unit, warehouse, quantity, day, today, rule, reasons, needs));
            level = level.add(quantity);
        }
    }

    private Row row(UUID item, String name, String unit, UUID warehouse, BigDecimal quantity, LocalDate day, LocalDate today, Rule rule, Collection<String> reasons, Map<UUID, List<Move>> needs) {
        var why = reasons.stream().limit(20).toList();
        var list = lists.listFor(item, day);
        if (list.isEmpty()) {
            var source = buying.getIfAvailable() == null ? java.util.Optional.<Buying.Source>empty() : buying.getObject().source(item, rule.supplier(), quantity, today);
            var takes = source.map(Buying.Source::days).orElse(null);
            var start = day.minusDays(takes == null ? 0 : takes);
            return new Row(item, name, unit, false, quantity, day, start.isBefore(today) ? today : start, start.isBefore(today), takes == null, source.map(Buying.Source::supplier).orElse(rule.supplier()), source.map(Buying.Source::name).orElse(null), why);
        }
        var minutes = lists.steps(list.get()).stream().map(s -> s.minutes(quantity)).reduce(BigDecimal.ZERO, BigDecimal::add);
        var start = day.minusDays(minutes.divide(DAY, 0, RoundingMode.CEILING).longValue());
        var from = start.isBefore(today) ? today : start;
        for (var need : lists.needs(list.get(), quantity)) needs.computeIfAbsent(need.item(), k -> new ArrayList<>()).add(new Move(from, need.quantity(), why.isEmpty() ? name : name + " for " + String.join(", ", why.stream().limit(3).toList())));
        return new Row(item, name, unit, true, quantity, day, from, start.isBefore(today), false, null, null, why);
    }

    private static List<UUID> inOrder(Set<UUID> start, Map<UUID, Set<UUID>> materials) {
        var done = new LinkedHashSet<UUID>();
        for (var item : start) visit(item, materials, done);
        return new ArrayList<>(done).reversed();
    }

    /** Lists never form a circle; that is checked when they are saved. */
    private static void visit(UUID item, Map<UUID, Set<UUID>> materials, Set<UUID> done) {
        if (done.contains(item)) return;
        for (var inner : materials.getOrDefault(item, Set.of())) visit(inner, materials, done);
        done.add(item);
    }

    private Map<UUID, List<Move>> needs(UUID warehouse, LocalDate today) {
        return moves(today, """
                SELECT l.item_id, coalesce(d.expected_on, d.date), inventory.in_own_unit(l.item_id, l.unit_id, l.quantity), coalesce(d.order_number, nullif(d.number, 'Draft'), (SELECT c.name FROM contacts.contact c WHERE c.id = d.contact_id), 'Draft') FROM inventory.delivery d JOIN inventory.delivery_line l ON l.parent_id = d.id
                 WHERE d.warehouse_id = ?::uuid AND d.state IN ('WAITING', 'READY') AND d.archived_at IS NULL
                UNION ALL SELECT m.item_id, o.starts_on, m.quantity - m.used, o.number FROM manufacturing.production_order o JOIN manufacturing.order_material m ON m.parent_id = o.id
                 WHERE o.warehouse_id = ?::uuid AND m.quantity > m.used AND o.state IN ('PLANNED', 'RELEASED', 'DOING') AND o.archived_at IS NULL
                UNION ALL SELECT l.item_id, t.date, inventory.in_own_unit(l.item_id, l.unit_id, l.quantity), 'Stock transfer'
                  FROM inventory.transfer t JOIN inventory.location f ON f.id = t.from_id JOIN inventory.location p ON p.id = t.to_id
                  JOIN inventory.transfer_line l ON l.parent_id = t.id
                 WHERE f.warehouse_id = ?::uuid AND p.warehouse_id <> f.warehouse_id AND t.state = 'WAITING' AND t.archived_at IS NULL
                """, warehouse, warehouse, warehouse);
    }

    private Map<UUID, List<Move>> coming(UUID warehouse, LocalDate today) {
        return moves(today, """
                SELECT l.item_id, coalesce(r.expected_on, r.date), inventory.in_own_unit(l.item_id, l.unit_id, l.quantity), coalesce(r.order_number, nullif(r.number, 'Draft'), (SELECT c.name FROM contacts.contact c WHERE c.id = r.contact_id), 'Draft') FROM inventory.receipt r JOIN inventory.receipt_line l ON l.parent_id = r.id WHERE r.warehouse_id = ?::uuid AND r.state = 'WAITING' AND r.archived_at IS NULL
                UNION ALL SELECT o.item_id, o.due_on, o.quantity - o.made - o.scrapped, o.number FROM manufacturing.production_order o WHERE o.warehouse_id = ?::uuid AND o.kind = 'MAKE' AND o.quantity > o.made + o.scrapped AND o.state IN ('PLANNED', 'RELEASED', 'DOING') AND o.archived_at IS NULL""", warehouse, warehouse);
    }

    /** What should have happened before today counts for today. */
    private Map<UUID, List<Move>> moves(LocalDate today, String sql, Object... params) {
        var found = new HashMap<UUID, List<Move>>();
        for (var r : db.fetch(sql, params)) {
            var day = r.get(1, LocalDate.class);
            found.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(new Move(day.isBefore(today) ? today : day, r.get(2, BigDecimal.class), r.get(3, String.class)));
        }
        return found;
    }

    /** Production orders to release, and draft purchase orders to place. */
    Made carryOut(UUID warehouse, List<Chosen> chosen) {
        if (chosen == null || chosen.isEmpty()) throw Problem.invalid("Choose at least one row.");
        if (chosen.size() > 200) throw Problem.invalid("Choose at most 200 rows at once.");
        var today = companies.get().today();
        if (warehouse == null) throw Problem.invalid("Choose a warehouse.");
        for (var c : chosen) {
            if (c.item() == null) throw Problem.invalid("Choose an item in each row.");
            if (c.quantity() == null || c.quantity().signum() <= 0) throw Problem.invalid("Each amount must be more than zero.");
        }
        int made = 0;
        for (var c : chosen) {
            if (!c.make()) continue;
            var due = c.neededOn() == null || c.neededOn().isBefore(today) ? today : c.neededOn();
            var start = c.startOn() == null || c.startOn().isBefore(today) ? today : c.startOn().isAfter(due) ? due : c.startOn();
            for (var part : lists.batches(c.item(), c.quantity(), start)) {
            var values = new HashMap<String, Object>(Map.of("itemId", c.item(), "warehouseId", warehouse, "quantity", part, "startsOn", start, "dueOn", due));
            values.put("orderNumber", c.reasons() != null && c.reasons().length() > 200 ? c.reasons().substring(0, 200) : c.reasons());
            records.getObject().create(ORDER, values);
            made++;
            }
        }
        var buy = chosen.stream().filter(c -> !c.make()).map(c -> new Buying.Ask(c.item(), warehouse, c.supplier(), c.quantity(), c.neededOn() == null ? today : c.neededOn())).toList();
        if (buy.isEmpty()) return new Made(made, 0);
        if (buying.getIfAvailable() == null) throw Problem.conflict("This app has no purchasing.");
        return new Made(made, buying.getObject().order(buy).size());
    }
}
