package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.LIST;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.inventory.Workshop;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What products are made of. Works out which edition counts on a day, how much of each material is needed, and what it should cost. */
@Component
class MaterialLists {

    static final BigDecimal HOUR = BigDecimal.valueOf(60);

    /** @param quantity in the item's own unit, waste included */
    record Need(UUID item, BigDecimal quantity, int step, String taken) {}
    record Step(int step, String name, UUID centre, String centreName, BigDecimal setupMinutes, BigDecimal runMinutes, String instructions, BigDecimal labourRate, BigDecimal machineRate, UUID supplier, String supplierName, BigDecimal price, int days, BigDecimal pieceRate) {
        /** By the piece where that is agreed, otherwise by the hour. */
        BigDecimal labour(BigDecimal quantity, int decimals) { return pieceRate == null ? MaterialLists.money(minutes(quantity), labourRate, decimals) : pieceRate.multiply(quantity).setScale(decimals, RoundingMode.HALF_UP); }
        BigDecimal outside(BigDecimal quantity, int decimals) { return supplier == null ? BigDecimal.ZERO : price.multiply(quantity).setScale(decimals, RoundingMode.HALF_UP); }
        BigDecimal minutes(BigDecimal quantity) { return setupMinutes.add(runMinutes.multiply(quantity)).setScale(2, RoundingMode.HALF_UP); }
    }
    /** @param changesNeeded a new version of a list needs an approved engineering change */
    record Settings(BigDecimal overhead, boolean plannedTime, boolean changesNeeded, List<Integer> daysOff) {}

    private final VariantLists variants;
    private final DSLContext db;
    private final ItemLookup items;
    private final Workshop workshop;
    private final Company.Current companies;
    private final ObjectProvider<Records> records;

    private final ByProducts byProducts;

    MaterialLists(DSLContext db, ItemLookup items, Workshop workshop, Company.Current companies, ObjectProvider<Records> records, ByProducts byProducts, VariantLists variants) {
        this.byProducts = byProducts;
        this.variants = variants;
        this.db = db;
        this.items = items;
        this.workshop = workshop;
        this.companies = companies;
        this.records = records;
    }

    Settings settings() {
        var row = db.fetchOne("SELECT overhead, planned_time, changes_needed, days_off FROM manufacturing.settings");
        return row == null ? new Settings(BigDecimal.ZERO, true, false, List.of(6, 7)) : new Settings(row.get(0, BigDecimal.class), row.get(1, Boolean.class), row.get(2, Boolean.class), List.of(row.get(3, Integer[].class)));
    }

    int digits(UUID item) {
        var found = db.fetchOne("SELECT coalesce(u.decimals, 0) FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", item);
        if (found == null) throw Problem.invalid("Choose an item from the list.");
        return found.get(0, Integer.class);
    }

    /** Checks an amount in the item's own unit and says what is wrong with it. */
    Optional<String> wrongAmount(UUID item, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) return Optional.of("Enter an amount above zero.");
        int digits = workshop.tracking(item).equals("SERIAL") ? 0 : digits(item);
        if (amount.stripTrailingZeros().scale() > digits) return Optional.of(digits == 0 ? "This is counted in whole numbers." : "Use at most " + digits + " digits after the point.");
        return Optional.empty();
    }

    // ---- rules

    void check(Draft draft) {
        var item = draft.link("itemId");
        draft.setIfEmpty("state", "DRAFT");
        draft.setIfEmpty("makes", BigDecimal.ONE);
        if (item == null) return;
        // Two people who change lists at the same moment could close a circle that neither of them sees.
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('manufacturing.lists ' || ?, 0))", Actor.current().requireCompany().toString());
        var info = items.get(item);
        if (!info.stocked()) draft.problem("itemId", "Only goods can be made. This item is not counted in stock.");
        if (!draft.isNew() && !draft.before().get("itemId").equals(item)) draft.problem("itemId", "A list stays with its product. Make a new list for another one.");
        if (draft.get("edition") == null) draft.set("edition", db.fetchSingle("SELECT coalesce(max(edition), 0) + 1 FROM manufacturing.material_list WHERE item_id = ?::uuid", item).get(0, Integer.class));
        draft.set("name", info.name() + ", version " + draft.get("edition"));
        wrongAmount(item, draft.number("makes")).ifPresent(p -> draft.problem("makes", p));
        if (draft.get("startsOn") != null && draft.get("endsOn") != null && draft.date("endsOn").isBefore(draft.date("startsOn"))) draft.problem("endsOn", "This is before the first day.");
        for (var name : List.of("batchLeast", "batchMost")) if (draft.number(name) != null) wrongAmount(item, draft.number(name)).ifPresent(p -> draft.problem(name, p));
        if (draft.number("batchLeast") != null && draft.number("batchMost") != null && draft.number("batchLeast").compareTo(draft.number("batchMost")) > 0) draft.problem("batchMost", "This is less than the smallest batch.");
        if (draft.get("keepsDays") != null && (((Number) draft.get("keepsDays")).intValue() < 1 || ((Number) draft.get("keepsDays")).intValue() > 36500)) draft.problem("keepsDays", "Enter one day or more.");
        var lines = draft.lines("lines");
        if (lines.isEmpty()) draft.problem("lines", "Add at least one material.");
        int steps = draft.lines("steps").size();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var place = "lines." + i + ".";
            line.putIfAbsent("taken", "AUTO");
            if (line.get("taken") == null) line.put("taken", "AUTO");
            var material = (UUID) line.get("itemId");
            if (material == null) continue;
            var of = items.get(material);
            if (!of.stocked()) draft.problem(place + "itemId", "This item is not counted in stock. Add work as a step instead.");
            if (line.get("unitId") == null) line.put("unitId", of.unit());
            try {
                items.pack(of, (UUID) line.get("unitId"));
            } catch (Problem wrongUnit) {
                draft.problem(place + "unitId", wrongUnit.getMessage());
            }
            if (line.get("quantity") != null && ((BigDecimal) line.get("quantity")).signum() <= 0) draft.problem(place + "quantity", "Enter an amount above zero.");
            var waste = (BigDecimal) line.get("waste");
            if (waste != null && (waste.signum() < 0 || waste.compareTo(BigDecimal.valueOf(1000)) > 0)) draft.problem(place + "waste", "Use between 0 and 1000.");
            var step = (Number) line.get("step");
            if (step != null && (step.intValue() < 1 || step.intValue() > Math.max(steps, 1))) draft.problem(place + "step", steps == 0 ? "This list has no steps, so leave it empty." : "Use a step from 1 to " + steps + ".");
            var circle = circle(item, material, draft.isNew() ? null : draft.before().id());
            if (circle != null) draft.problem(place + "itemId", circle);
        }
        for (int i = 0; i < steps; i++) {
            var step = draft.lines("steps").get(i);
            for (var name : List.of("setupMinutes", "runMinutes")) {
                if (step.get(name) == null) step.put(name, BigDecimal.ZERO);
                else if (((BigDecimal) step.get(name)).signum() < 0) draft.problem("steps." + i + "." + name, "This cannot be below zero.");
            }
            if (step.get("price") != null && ((BigDecimal) step.get("price")).signum() < 0) draft.problem("steps." + i + ".price", "This cannot be below zero.");
            if (step.get("pieceRate") != null && ((BigDecimal) step.get("pieceRate")).signum() < 0) draft.problem("steps." + i + ".pieceRate", "This cannot be below zero.");
            if (step.get("supplierId") == null) {
                if (step.get("price") != null) draft.problem("steps." + i + ".supplierId", "Choose who does this for that price.");
                continue;
            }
            if (step.get("days") != null && (((Number) step.get("days")).intValue() < 0 || ((Number) step.get("days")).intValue() > 365)) draft.problem("steps." + i + ".days", "Use between 0 and 365.");
            // Another company has its own machines and hours. We only pay its price.
            step.put("centreId", null);
            step.put("pieceRate", null);
            step.put("setupMinutes", BigDecimal.ZERO);
            step.put("runMinutes", BigDecimal.ZERO);
            if (step.get("price") == null) step.put("price", BigDecimal.ZERO);
        }
    }

    /** Why this material cannot be in the product, or null when it can. Drafts and later editions count too. */
    private String circle(UUID product, UUID material, UUID self) {
        if (material.equals(product)) return "A product cannot be made of itself.";
        var found = db.fetchOne("""
                WITH RECURSIVE inside AS (SELECT ?::uuid AS item UNION SELECT l.item_id FROM inside JOIN manufacturing.material_list m ON m.item_id = inside.item AND m.state <> 'OLD' AND m.id IS DISTINCT FROM ?::uuid JOIN manufacturing.material_line l ON l.parent_id = m.id)
                SELECT 1 FROM inside WHERE item = ?::uuid""", material, self, product);
        return found == null ? null : items.get(material).name() + " is itself made with " + items.get(product).name() + ", so this would never end.";
    }

    /** A person takes it into use. The first version never needs a change. */
    void use(Rec list) {
        if (((Integer) list.get("edition")) > 1 && settings().changesNeeded()) throw Problem.conflict("A new version needs an approved engineering change here. Make one for this version.");
        takeIntoUse(list);
    }

    void takeIntoUse(Rec list) {
        var from = list.date("startsOn") == null ? companies.get().today() : list.date("startsOn");
        // What was in use until now ends the day before. One that would never have been used is out.
        for (var id : db.fetch("SELECT id FROM manufacturing.material_list WHERE item_id = ?::uuid AND state = 'ACTIVE' AND id <> ?::uuid AND (ends_on IS NULL OR ends_on >= ?::date) ORDER BY id FOR UPDATE", list.get("itemId"), list.id(), from).getValues(0, UUID.class)) {
            var old = records.getObject().lock(LIST, id);
            if (old.date("startsOn") != null && !old.date("startsOn").isBefore(from)) records.getObject().set(LIST, id, Map.of("state", "OLD"), "replaced");
            else records.getObject().set(LIST, id, Map.of("endsOn", from.minusDays(1)), "replaced");
        }
        records.getObject().set(LIST, list.id(), Map.of("state", "ACTIVE", "startsOn", from), "taken into use");
        forVariants(records.getObject().get(LIST, list.id()), false);
    }

    private int forVariants(Rec list, boolean onlyNew) {
        var made = variants.make(list, onlyNew);
        for (var id : made) takeIntoUse(records.getObject().lock(LIST, id));
        return made.size();
    }

    /** For variants that were added after the list was taken into use. */
    void newVariants(Rec list) {
        if (forVariants(list, true) == 0) throw Problem.conflict("Every variant has a list already, or this product has no variants.");
    }

    void stop(Rec list) {
        records.getObject().set(LIST, list.id(), Map.of("state", "OLD"), "taken out of use");
        for (var id : variants.madeFrom(list.id())) records.getObject().set(LIST, id, Map.of("state", "OLD"), "taken out of use");
    }

    UUID nextEdition(Rec list) {
        var open = db.fetchOne("SELECT edition FROM manufacturing.material_list WHERE item_id = ?::uuid AND state = 'DRAFT' AND archived_at IS NULL LIMIT 1", list.get("itemId"));
        if (open != null) throw Problem.conflict("Version " + open.get(0) + " is still a draft. Change that one, or archive it first.");
        var values = new HashMap<String, Object>(Map.of("itemId", list.get("itemId"), "makes", list.get("makes")));
        for (var name : List.of("note", "batchLeast", "batchMost", "keepsDays")) values.put(name, list.get(name));
        for (var part : List.of("lines", "byProducts", "steps")) values.put(part, list.lines(part).stream().map(l -> {
            var copy = new HashMap<>(l);
            copy.remove("id");
            return copy;
        }).toList());
        return records.getObject().create(LIST, values);
    }

    // ---- what a list says

    /** Whether each variant has its own list from this one, so that this one is never made itself. */
    boolean onlyRules(UUID list) { return variants.hasRules(list); }

    Optional<UUID> listFor(UUID item, LocalDate day) {
        return Optional.ofNullable(db.fetchOne("SELECT id FROM manufacturing.material_list WHERE item_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL AND (starts_on IS NULL OR starts_on <= ?::date) AND (ends_on IS NULL OR ends_on >= ?::date) ORDER BY edition DESC LIMIT 1", item, day, day)).map(r -> r.get(0, UUID.class));
    }

    /** How large one order may be. */
    record Batch(BigDecimal least, BigDecimal most, Integer keepsDays) {}

    Batch batch(UUID list) { return db.fetchSingle("SELECT batch_least, batch_most, keeps_days FROM manufacturing.material_list WHERE id = ?::uuid", list).map(r -> new Batch(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class), r.get(2, Integer.class))); }

    /** Cuts an amount into batches of about the same size, and makes a small rest large enough. */
    List<BigDecimal> batches(UUID item, BigDecimal quantity, LocalDate day) {
        var list = listFor(item, day);
        if (list.isEmpty()) return List.of(quantity);
        var batch = batch(list.get());
        var least = batch.least() == null ? BigDecimal.ZERO : batch.least();
        if (batch.most() == null || quantity.compareTo(batch.most()) <= 0) return List.of(quantity.max(least));
        int many = quantity.divide(batch.most(), 0, RoundingMode.CEILING).intValueExact();
        if (many > 200) throw Problem.conflict("This makes more than 200 batches. Plan less at once.");
        var each = quantity.divide(BigDecimal.valueOf(many), digits(item), RoundingMode.CEILING).min(batch.most());
        var all = new ArrayList<BigDecimal>();
        for (var left = quantity; left.signum() > 0; left = left.subtract(each)) all.add(left.min(each).max(least));
        return all;
    }

    List<Need> needs(UUID list, BigDecimal quantity) {
        return db.fetch("""
                SELECT l.item_id, inventory.in_own_unit(l.item_id, l.unit_id, l.quantity) * (1 + coalesce(l.waste, 0) / 100), m.makes, coalesce(u.decimals, 0), least(coalesce(l.step, 1), greatest((SELECT count(*) FROM manufacturing.material_step s WHERE s.parent_id = m.id), 1)), l.taken
                  FROM manufacturing.material_line l JOIN manufacturing.material_list m ON m.id = l.parent_id JOIN catalogue.item i ON i.id = l.item_id JOIN catalogue.unit u ON u.id = i.unit_id WHERE m.id = ?::uuid ORDER BY l.position""", list)
                .map(r -> new Need(r.get(0, UUID.class), r.get(1, BigDecimal.class).multiply(quantity).divide(r.get(2, BigDecimal.class), 10, RoundingMode.HALF_UP).setScale(r.get(3, Integer.class), RoundingMode.CEILING), r.get(4, Integer.class), r.get(5, String.class)));
    }

    /** The steps, with the running minutes for one piece. */
    List<Step> steps(UUID list) {
        return db.fetch("""
                SELECT row_number() OVER (ORDER BY s.position), s.name, s.centre_id, c.name, s.setup_minutes, s.run_minutes / m.makes, s.instructions, coalesce(c.labour_rate, 0), coalesce(c.machine_rate, 0), s.supplier_id, p.name, coalesce(s.price, 0), coalesce(s.days, 0), s.piece_rate
                  FROM manufacturing.material_step s LEFT JOIN contacts.contact p ON p.id = s.supplier_id JOIN manufacturing.material_list m ON m.id = s.parent_id LEFT JOIN manufacturing.work_centre c ON c.id = s.centre_id WHERE m.id = ?::uuid ORDER BY s.position""", list)
                .map(r -> new Step(r.get(0, Integer.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class), r.get(6, String.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, UUID.class), r.get(10, String.class), r.get(11, BigDecimal.class), r.get(12, Integer.class), r.get(13, BigDecimal.class)));
    }

    // ---- what it should cost

    /** @param made whether we make this ourselves, with its own parts below it */
    record Part(int depth, UUID item, String name, String unit, BigDecimal quantity, BigDecimal unitCost, BigDecimal cost, boolean made) {}
    record Work(String name, String centre, BigDecimal minutes, BigDecimal labour, BigDecimal machine) {}
    record Cost(BigDecimal quantity, List<Part> parts, List<Work> work, BigDecimal materials, BigDecimal labour, BigDecimal machine, BigDecimal overhead, BigDecimal byProducts, BigDecimal total, BigDecimal each) {}

    /** Today's cost of every material on every level, for one run of this many. */
    @Transactional
    Cost cost(UUID list, BigDecimal quantity) {
        var today = companies.get().today();
        int decimals = Company.decimals(companies.get().currencyCode());
        var parts = new ArrayList<Part>();
        var known = new HashMap<UUID, BigDecimal>();
        var materials = BigDecimal.ZERO;
        for (var need : needs(list, quantity)) materials = materials.add(add(parts, need, 0, today, known, decimals));
        var work = new ArrayList<Work>();
        var labour = BigDecimal.ZERO;
        var machine = BigDecimal.ZERO;
        var outside = BigDecimal.ZERO;
        for (var s : steps(list)) {
            var minutes = s.minutes(quantity);
            var there = s.outside(quantity, decimals);
            outside = outside.add(there);
            var w = new Work(s.name(), s.supplier() == null ? s.centreName() : s.supplierName(), minutes, s.labour(quantity, decimals).add(there), money(minutes, s.machineRate(), decimals));
            work.add(w);
            labour = labour.add(w.labour());
            machine = machine.add(w.machine());
        }
        var overhead = percent(labour.subtract(outside).add(machine), settings().overhead(), decimals);
        // By-products never make a product cost less than nothing.
        var beside = byProducts.worth(list, quantity, decimals).min(materials);
        var total = materials.add(labour).add(machine).add(overhead).subtract(beside);
        return new Cost(quantity, parts, work, materials, labour, machine, overhead, beside, total, total.divide(quantity, Math.max(decimals, 2), RoundingMode.HALF_UP));
    }

    static BigDecimal money(BigDecimal minutes, BigDecimal rate, int decimals) { return minutes.multiply(rate).divide(HOUR, decimals, RoundingMode.HALF_UP); }
    static BigDecimal percent(BigDecimal of, BigDecimal percent, int decimals) { return of.multiply(percent).divide(BigDecimal.valueOf(100), decimals, RoundingMode.HALF_UP); }

    private BigDecimal add(List<Part> parts, Need need, int depth, LocalDate today, Map<UUID, BigDecimal> known, int decimals) {
        if (parts.size() >= 2000) throw Problem.invalid("This list has more than 2,000 parts on all levels. Look at the lists of its parts one by one.");
        var item = items.get(need.item());
        var own = known.computeIfAbsent(need.item(), workshop::unitCost);
        var cost = own.multiply(need.quantity()).setScale(decimals, RoundingMode.HALF_UP);
        var below = listFor(need.item(), today);
        parts.add(new Part(depth, need.item(), item.name(), db.fetchSingle("SELECT symbol FROM catalogue.unit WHERE id = ?::uuid", item.unit()).get(0, String.class), need.quantity(), own, cost, below.isPresent()));
        if (below.isPresent()) for (var inner : needs(below.get(), need.quantity())) add(parts, inner, depth + 1, today, known, decimals);
        return cost;
    }

    /** What one piece holds after each step, as a part of its whole planned cost. */
    Map<Integer, BigDecimal> shares(List<BigDecimal> costAfterStep) {
        var shares = new LinkedHashMap<Integer, BigDecimal>();
        var total = costAfterStep.isEmpty() ? BigDecimal.ZERO : costAfterStep.getLast();
        for (int i = 0; i < costAfterStep.size(); i++) {
            shares.put(i + 1, total.signum() == 0 ? BigDecimal.valueOf(i + 1).divide(BigDecimal.valueOf(costAfterStep.size()), 10, RoundingMode.HALF_UP) : costAfterStep.get(i).divide(total, 10, RoundingMode.HALF_UP));
        }
        return shares;
    }
}
