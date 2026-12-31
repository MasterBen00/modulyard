package com.modulyard.manufacturing.internal;

import static com.modulyard.manufacturing.Manufacturing.CHECK;
import static com.modulyard.manufacturing.Manufacturing.ORDER;

import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.inventory.Workshop;
import com.modulyard.inventory.Workshop.Doc;
import com.modulyard.inventory.Workshop.Moved;
import com.modulyard.inventory.Workshop.Need;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production orders from plan to finished goods. Whatever is put into an order, materials and work, stands on the account for work
 * in progress until it leaves as products or as scrap. Every change waits for the order's own row first, then for the items.
 */
@Component
class Production {

    record Job(UUID id, String name, int step, UUID centre, String state, BigDecimal good, BigDecimal scrapped, BigDecimal setupMinutes, BigDecimal runMinutes, BigDecimal share) {}
    record Material(UUID id, UUID item, BigDecimal quantity, BigDecimal used, int step, String taken) {
        BigDecimal open() { return quantity.subtract(used).max(BigDecimal.ZERO); }
    }
    /** @param lots new batch or serial numbers for the products */
    record Report(BigDecimal good, BigDecimal scrap, UUID reason, String note, List<String> lots) {}
    record Take(UUID material, UUID item, BigDecimal quantity, List<String> lots) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final MaterialLists lists;
    private final Workshop workshop;
    private final ItemLookup items;
    private final Numbers numbers;
    private final Company.Current companies;
    private final Ledger ledger;
    private final History history;

    private final ByProducts byProducts;

    Production(DSLContext db, ObjectProvider<Records> records, MaterialLists lists, Workshop workshop, ItemLookup items, Numbers numbers, Company.Current companies, Ledger ledger, History history, ByProducts byProducts) {
        this.byProducts = byProducts;
        this.db = db;
        this.records = records;
        this.lists = lists;
        this.workshop = workshop;
        this.items = items;
        this.numbers = numbers;
        this.companies = companies;
        this.ledger = ledger;
        this.history = history;
    }

    private static UUID company() { return Actor.current().requireCompany(); }
    private static UUID person() { return Actor.current().userId(); }
    private int decimals() { return Company.decimals(companies.get().currencyCode()); }
    private Doc doc(Rec order) { return new Doc(ORDER, order.id(), order.text("number"), companies.get().today()); }
    private static BigDecimal nothing(BigDecimal n) { return n == null ? BigDecimal.ZERO : n; }

    // ---- planning

    void check(Draft draft) {
        var today = companies.get().today();
        draft.setIfEmpty("kind", "MAKE");
        draft.setIfEmpty("state", "PLANNED");
        draft.setIfEmpty("startsOn", today);
        if (draft.get("dueOn") == null) draft.set("dueOn", draft.get("startsOn"));
        if (draft.date("dueOn").isBefore(draft.date("startsOn"))) draft.problem("dueOn", "This is before the start.");
        if (draft.get("warehouseId") == null) {
            var first = db.fetchOne("SELECT id FROM inventory.warehouse WHERE archived_at IS NULL ORDER BY id LIMIT 1");
            if (first == null) draft.problem("warehouseId", "Add a warehouse first.");
            else draft.set("warehouseId", first.get(0));
        }
        var item = draft.link("itemId");
        if (item == null || draft.number("quantity") == null) return;
        if (!items.get(item).stocked()) draft.problem("itemId", "Only goods can be made. This item is not counted in stock.");
        lists.wrongAmount(item, draft.number("quantity")).ifPresent(p -> draft.problem("quantity", p));
        if (draft.get("lot") != null && !workshop.tracking(item).equals("BATCH")) draft.problem("lot", "Only items with batches need this.");
        if ("MAKE".equals(draft.text("kind"))) chooseList(draft, item);
        var lines = draft.lines("materials");
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (line.get("step") == null) line.put("step", 1);
            if (line.get("taken") == null) line.put("taken", "AUTO");
            line.put("used", BigDecimal.ZERO);
            if (line.get("itemId") == null) continue;
            var material = (UUID) line.get("itemId");
            if (material.equals(item) && "MAKE".equals(draft.text("kind"))) draft.problem("materials." + i + ".itemId", "A product cannot be made of itself.");
            if (!items.get(material).stocked()) draft.problem("materials." + i + ".itemId", "This item is not counted in stock.");
            else if (line.get("quantity") != null) {
                int at = i;
                lists.wrongAmount(material, (BigDecimal) line.get("quantity")).ifPresent(p -> draft.problem("materials." + at + ".quantity", p));
            }
        }
        if (draft.isNew() && draft.problems().isEmpty()) draft.set("number", numbers.next("MO", today, branchOf(draft.link("warehouseId"))));
    }

    private void chooseList(Draft draft, UUID item) {
        var list = draft.link("listId");
        var before = draft.before();
        boolean other = before == null || !before.get("itemId").equals(item);
        if (list == null || other && before != null && list.equals(before.get("listId"))) list = lists.listFor(item, draft.date("startsOn")).orElse(null);
        if (list == null) {
            draft.problem("itemId", "No material list of this product is in use on the first day. Add one, then press \"Take into use\".");
            return;
        }
        var row = db.fetchOne("SELECT item_id, state FROM manufacturing.material_list WHERE id = ?::uuid", list);
        if (row == null || !row.get(0, UUID.class).equals(item)) draft.problem("listId", "Choose a list of this product.");
        else if (row.get(1, String.class).equals("DRAFT")) draft.problem("listId", "This list is still a draft. Take it into use first.");
        if (lists.onlyRules(list)) draft.problem("itemId", "This product has variants with their own materials. Choose one of them.");
        var batch = lists.batch(list);
        if (batch.most() != null && draft.number("quantity").compareTo(batch.most()) > 0) draft.problem("quantity", "One batch holds at most " + companies.get().number(batch.most()) + ". Make more orders, or plan it under What to make, which splits it.");
        if (batch.least() != null && draft.number("quantity").compareTo(batch.least()) < 0) draft.problem("quantity", "The smallest batch is " + companies.get().number(batch.least()) + ".");
        draft.set("listId", list);
        if (!draft.problems().isEmpty()) return;
        if (other || !list.equals(before.get("listId")) || before.number("quantity").compareTo(draft.number("quantity")) != 0 || draft.lines("materials").isEmpty()) {
            var lines = new ArrayList<Map<String, Object>>();
            for (var need : lists.needs(list, draft.number("quantity"))) lines.add(new LinkedHashMap<>(Map.of("itemId", need.item(), "quantity", need.quantity(), "used", BigDecimal.ZERO, "step", need.step(), "taken", need.taken())));
            draft.set("materials", lines);
        }
    }

    private UUID branchOf(UUID warehouse) { return db.fetchSingle("SELECT branch_id FROM inventory.warehouse WHERE id = ?::uuid", warehouse).get(0, UUID.class); }

    /** Copies the steps, so later changes to the list do not touch this order, and keeps the materials. */
    void release(Rec order) {
        var steps = lists.steps(order.link("listId"));
        var materials = materials(order.id());
        workshop.lock(materials.stream().map(Material::item).toList());
        var shares = lists.shares(plan(order, order.number("quantity"), steps, materials));
        for (var s : steps) {
            db.execute("INSERT INTO manufacturing.work_order (company_id, created_by, name, order_id, step, centre_id, state, setup_minutes, run_minutes, instructions, share, supplier_id, price, days, piece_rate) VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?, ?::uuid, ?, ?, ?, ?, ?, ?::uuid, ?, ?, ?)",
                    company(), person(), order.text("number") + ", " + s.name(), order.id(), s.step(), s.centre(), s.step() == 1 ? "READY" : "WAITING", s.setupMinutes(), s.runMinutes(), s.instructions(), shares.get(s.step()).min(BigDecimal.ONE), s.supplier(), s.supplier() == null ? null : s.price(), s.supplier() == null ? null : s.days(), s.pieceRate());
        }
        records.getObject().set(ORDER, order.id(), Map.of("state", "RELEASED"), "released");
        reserve(order);
    }

    /**
     * More or fewer than planned, also while people work on it. What was made and used stays as it was; only what is still to come changes.
     */
    void resize(Rec order, BigDecimal quantity) {
        if (!order.is("kind", "MAKE")) throw Problem.conflict("An order that repairs pieces is for exactly those pieces.");
        if (quantity == null || quantity.signum() <= 0) throw Problem.invalidField("quantity", "Enter an amount above zero.");
        lists.wrongAmount(order.link("itemId"), quantity).ifPresent(p -> { throw Problem.invalidField("quantity", p); });
        var before = order.number("quantity");
        if (quantity.compareTo(before) == 0) throw Problem.invalidField("quantity", "This is what is planned already.");
        var list = order.link("listId");
        var batch = lists.batch(list);
        if (batch.most() != null && quantity.compareTo(batch.most()) > 0) throw Problem.invalidField("quantity", "One batch holds at most " + companies.get().number(batch.most()) + ". Make another order for the rest.");
        var least = begun(order);
        if (quantity.compareTo(least) < 0) throw Problem.invalidField("quantity", companies.get().number(least) + " were made or begun already, so it cannot be fewer.");

        var old = materials(order.id());
        workshop.lock(old.stream().map(Material::item).toList());
        // A line that somebody changed keeps its own proportion. The others follow the list, which also knows the waste.
        var planned = lists.needs(list, before);
        var next = lists.needs(list, quantity);
        for (var m : old) {
            if (m.quantity().signum() == 0) continue;
            int same = -1;
            for (int i = 0; i < planned.size() && same < 0; i++) if (planned.get(i).item().equals(m.item()) && planned.get(i).step() == m.step() && planned.get(i).quantity().compareTo(m.quantity()) == 0) same = i;
            var needed = same >= 0 ? next.get(same).quantity() : m.quantity().multiply(quantity).divide(before, 10, RoundingMode.HALF_UP).setScale(Math.max(lists.digits(m.item()), 0), RoundingMode.CEILING);
            db.execute("UPDATE manufacturing.order_material SET quantity = ? WHERE id = ?::uuid", needed, m.id());
        }
        plan(order, quantity, lists.steps(list), materials(order.id()));
        records.getObject().set(ORDER, order.id(), Map.of("quantity", quantity), "quantity changed from " + companies.get().number(before) + " to " + companies.get().number(quantity));
        var now = records.getObject().get(ORDER, order.id());
        // Everything it kept goes back first. What it needs no more is then there for the orders that wait.
        workshop.release(order.id(), order.link("warehouseId"));
        reserve(now);
        reserveWaiting(order.link("warehouseId"), old.stream().map(Material::item).distinct().toList());
        refresh(now);
    }

    /** Pieces that the first step has had in its hands, or that are cut into bundles, or away at another company. */
    private BigDecimal begun(Rec order) {
        var jobs = jobs(order.id());
        if (jobs.isEmpty()) return order.number("made").add(order.number("scrapped"));
        var first = jobs.getFirst();
        var done = first.good().add(first.scrapped());
        var bundles = db.fetchSingle("SELECT coalesce(sum(b.quantity), 0), coalesce(sum((SELECT sum(w.good + w.lost) FROM manufacturing.bundle_work w WHERE w.bundle_id = b.id AND w.work_id = ?::uuid)), 0) FROM manufacturing.bundle b WHERE b.order_id = ?::uuid", first.id(), order.id());
        var away = db.fetchSingle("SELECT coalesce(sum(quantity - good - lost), 0) FROM manufacturing.outside WHERE work_id = ?::uuid AND state = 'SENT'", first.id()).get(0, BigDecimal.class);
        return done.add(away).max(bundles.get(0, BigDecimal.class).add(done.subtract(bundles.get(1, BigDecimal.class)).max(BigDecimal.ZERO)));
    }

    /** Writes down what so many should cost. @return the cost after each step */
    private List<BigDecimal> plan(Rec order, BigDecimal quantity, List<MaterialLists.Step> steps, List<Material> materials) {
        int decimals = decimals();
        var overhead = lists.settings().overhead();
        var after = new ArrayList<BigDecimal>();
        BigDecimal goods = BigDecimal.ZERO, work = BigDecimal.ZERO, outside = BigDecimal.ZERO;
        for (int step = 1; step <= Math.max(steps.size(), 1); step++) {
            for (var m : materials) if (Math.min(m.step(), Math.max(steps.size(), 1)) == step) goods = goods.add(workshop.unitCost(m.item()).multiply(m.quantity()));
            if (steps.isEmpty()) break;
            var s = steps.get(step - 1);
            var minutes = s.minutes(quantity);
            work = work.add(s.labour(quantity, decimals)).add(MaterialLists.money(minutes, s.machineRate(), decimals));
            outside = outside.add(s.outside(quantity, decimals));
            after.add(goods.add(work).add(outside).add(MaterialLists.percent(work, overhead, decimals)));
        }
        db.execute("UPDATE manufacturing.production_order SET planned_materials = ?, planned_work = ?, planned_overhead = ? WHERE id = ?::uuid", goods.setScale(decimals, RoundingMode.HALF_UP).subtract(byProducts.worth(order.link("listId"), quantity, decimals)).max(BigDecimal.ZERO), work, MaterialLists.percent(work, overhead, decimals), order.id());
        return after;
    }

    /** Keeps what is free for this order. */
    void reserve(Rec order) {
        var needs = materials(order.id()).stream().filter(m -> m.open().signum() > 0).map(m -> new Need(m.id(), m.item(), m.open(), List.of())).toList();
        if (!needs.isEmpty()) workshop.reserve(doc(order), order.link("warehouseId"), needs);
    }

    /** New stock goes to the orders that wait for it: urgent ones first, then the ones due first. Call it when these items are locked already. */
    void reserveWaiting(UUID warehouse, Collection<UUID> arrived) {
        var ids = arrived.toArray(UUID[]::new);
        for (var o : db.fetch("""
                SELECT o.id, o.number FROM manufacturing.production_order o WHERE o.state IN ('RELEASED', 'DOING') AND o.warehouse_id = ?::uuid AND EXISTS (SELECT 1 FROM manufacturing.order_material m WHERE m.parent_id = o.id AND m.item_id = ANY(?::uuid[])
                       AND m.quantity - m.used > (SELECT coalesce(sum(r.quantity), 0) FROM inventory.reservation r WHERE r.line_id = m.id))
                 ORDER BY o.urgent DESC, o.due_on, o.id LIMIT 200 FOR UPDATE OF o SKIP LOCKED""", warehouse, ids)) {
            var needs = materials(o.get(0, UUID.class)).stream().filter(m -> arrived.contains(m.item()) && m.open().signum() > 0).map(m -> new Need(m.id(), m.item(), m.open(), List.of())).toList();
            workshop.reserve(new Doc(ORDER, o.get(0, UUID.class), o.get(1, String.class), companies.get().today()), warehouse, needs);
        }
    }

    void cancel(Rec order) {
        if (db.fetchOne("SELECT 1 FROM manufacturing.issue WHERE order_id = ?::uuid UNION ALL SELECT 1 FROM manufacturing.work_cost WHERE order_id = ?::uuid UNION ALL SELECT 1 FROM manufacturing.outside WHERE order_id = ?::uuid UNION ALL SELECT 1 FROM manufacturing.output WHERE order_id = ?::uuid UNION ALL SELECT 1 FROM manufacturing.by_product WHERE order_id = ?::uuid UNION ALL SELECT 1 FROM manufacturing.work_time t JOIN manufacturing.work_order w ON w.id = t.work_order_id WHERE w.order_id = ?::uuid LIMIT 1", order.id(), order.id(), order.id(), order.id(), order.id(), order.id()) != null) {
            throw Problem.conflict("Work on this order has started. Put materials back that you do not need, then finish the order with what was made.");
        }
        workshop.release(order.id(), order.link("warehouseId"));
        db.execute("UPDATE manufacturing.work_order SET state = 'CANCELLED' WHERE order_id = ?::uuid", order.id());
        records.getObject().set(ORDER, order.id(), Map.of("state", "CANCELLED"), "cancelled");
    }

    // ---- reading

    List<Material> materials(UUID order) {
        return db.fetch("SELECT id, item_id, quantity, used, step, taken FROM manufacturing.order_material WHERE parent_id = ?::uuid ORDER BY position", order)
                .map(r -> new Material(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, Integer.class), r.get(5, String.class)));
    }

    List<Job> jobs(UUID order) {
        return db.fetch("SELECT id, name, step, centre_id, state, good, scrapped, setup_minutes, run_minutes, share FROM manufacturing.work_order WHERE order_id = ?::uuid ORDER BY step", order)
                .map(r -> new Job(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, UUID.class), r.get(4, String.class), r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class)));
    }

    private BigDecimal beingChecked(UUID job) {
        return db.fetchSingle("SELECT coalesce(sum(quantity), 0) FROM manufacturing.quality_check WHERE work_order_id = ?::uuid AND state = 'WAITING'", job).get(0, BigDecimal.class);
    }

    /** How many pieces this step can still work on now. */
    BigDecimal left(Rec order, List<Job> jobs, Job job) {
        if (job == null) return order.number("quantity").subtract(order.number("made")).subtract(order.number("scrapped"));
        var before = job.step() == 1 ? null : jobs.get(job.step() - 2);
        return (before == null ? order.number("quantity") : before.good().subtract(beingChecked(before.id()))).subtract(job.good()).subtract(job.scrapped());
    }

    /** @return the locked order, ready to be worked on */
    Rec working(UUID id) {
        var order = Actor.withModuleRights(() -> records.getObject().lock(ORDER, id));
        if (!List.of("RELEASED", "DOING").contains(order.text("state"))) throw Problem.conflict(order.is("state", "PLANNED") ? "Release this order first." : "This order is closed.");
        return order;
    }

    private void started(Rec order) {
        if (order.is("state", "RELEASED")) Actor.withModuleRights(() -> {
            records.getObject().set(ORDER, order.id(), Map.of("state", "DOING"), "started");
            return null;
        });
    }

    // ---- time

    /** The person starts or goes on. */
    void start(Rec order, UUID work) {
        var jobs = jobs(order.id());
        var job = find(jobs, work);
        if (left(order, jobs, job).signum() <= 0) throw Problem.conflict(job.state().equals("DONE") ? "This step is done." : "The step before this one has to hand over something first.");
        var other = db.fetchOne("SELECT w.name, w.id FROM manufacturing.work_time t JOIN manufacturing.work_order w ON w.id = t.work_order_id WHERE t.user_id = ?::uuid AND t.ended_at IS NULL", person());
        if (other != null && other.get(1, UUID.class).equals(work)) return;
        if (other != null) throw Problem.conflict("You are still working on " + other.get(0) + ". Pause that first.");
        if (db.fetchOne("""
                SELECT 1 FROM manufacturing.work_order w WHERE w.id = ?::uuid AND EXISTS (SELECT 1 FROM manufacturing.operator p WHERE p.parent_id = w.centre_id)
                   AND NOT EXISTS (SELECT 1 FROM manufacturing.operator p WHERE p.parent_id = w.centre_id AND p.person_id = ?::uuid AND (p.until_on IS NULL OR p.until_on >= ?::date)) LIMIT 1""", work, person(), companies.get().today()) != null)
            throw Problem.conflict("You are not on the list of people who may work at this work centre.");
        db.execute("INSERT INTO manufacturing.work_time (company_id, work_order_id, user_id, started_at) VALUES (?::uuid, ?::uuid, ?::uuid, now())", company(), work, person());
        db.execute("UPDATE manufacturing.work_order SET state = 'DOING' WHERE id = ?::uuid", work);
        started(order);
    }

    private static Job find(List<Job> jobs, UUID work) { return jobs.stream().filter(j -> j.id().equals(work)).findFirst().orElseThrow(Problem::notFound); }

    /** @param person who stops, or null for everyone */
    void pause(Rec order, UUID work, UUID person) {
        for (var t : db.fetch("SELECT id, user_id FROM manufacturing.work_time WHERE work_order_id = ?::uuid AND ended_at IS NULL AND (?::uuid IS NULL OR user_id = ?::uuid) ORDER BY id FOR UPDATE", work, person, person)) {
            var minutes = db.fetchSingle("UPDATE manufacturing.work_time SET ended_at = now() WHERE id = ?::uuid RETURNING round((extract(epoch FROM ended_at - started_at) / 60)::numeric, 2)", t.get(0)).get(0, BigDecimal.class);
            charge(order, work, t.get(1, UUID.class), minutes);
        }
        db.execute("UPDATE manufacturing.work_order SET state = 'PAUSED' WHERE id = ?::uuid AND state = 'DOING' AND NOT EXISTS (SELECT 1 FROM manufacturing.work_time WHERE work_order_id = ?::uuid AND ended_at IS NULL)", work, work);
    }

    /** Time that somebody forgot to start. */
    void addTime(Rec order, UUID work, BigDecimal minutes) {
        find(jobs(order.id()), work);
        if (minutes == null || minutes.signum() <= 0 || minutes.compareTo(BigDecimal.valueOf(1440)) > 0) throw Problem.invalidField("minutes", "Use between 1 and 1,440 minutes.");
        minutes = minutes.setScale(2, RoundingMode.HALF_UP);
        db.execute("INSERT INTO manufacturing.work_time (company_id, work_order_id, user_id, started_at, ended_at) VALUES (?::uuid, ?::uuid, ?::uuid, now() - ? * interval '1 minute', now())", company(), work, person(), minutes);
        charge(order, work, person(), minutes);
        started(order);
    }

    /** Every person's minutes cost labour. The machine runs once, however many people stand around it. */
    private void charge(Rec order, UUID work, UUID person, BigDecimal minutes) {
        // The minutes stay as a record; the pay for the pieces is the cost.
        if (db.fetchSingle("SELECT piece_rate FROM manufacturing.work_order WHERE id = ?::uuid", work).get(0) != null) return;
        var ran = db.fetchSingle("SELECT round((coalesce(sum(extract(epoch FROM upper(r) - lower(r))), 0) / 60)::numeric, 2) FROM (SELECT unnest(range_agg(tstzrange(started_at, ended_at))) AS r FROM manufacturing.work_time WHERE work_order_id = ?::uuid AND ended_at IS NOT NULL) x", work).get(0, BigDecimal.class);
        var charged = db.fetchSingle("SELECT coalesce(sum(minutes), 0) FROM manufacturing.work_cost WHERE work_order_id = ?::uuid AND kind = 'MACHINE'", work).get(0, BigDecimal.class);
        charge(order, work, person, minutes, ran.subtract(charged).max(BigDecimal.ZERO), false);
    }

    private void charge(Rec order, UUID work, UUID person, BigDecimal labourMinutes, BigDecimal machineMinutes, boolean planned) {
        var rates = db.fetchSingle("SELECT coalesce(c.labour_rate, 0), coalesce(c.machine_rate, 0) FROM manufacturing.work_order w LEFT JOIN manufacturing.work_centre c ON c.id = w.centre_id WHERE w.id = ?::uuid", work);
        var labour = cost(order, work, "LABOUR", person, labourMinutes, rates.get(0, BigDecimal.class), MaterialLists.money(labourMinutes, rates.get(0, BigDecimal.class), decimals()), planned);
        var machine = cost(order, work, "MACHINE", person, machineMinutes, rates.get(1, BigDecimal.class), MaterialLists.money(machineMinutes, rates.get(1, BigDecimal.class), decimals()), planned);
        var percent = lists.settings().overhead();
        var overhead = cost(order, work, "OVERHEAD", person, null, percent, MaterialLists.percent(labour.add(machine), percent, decimals()), planned);
        post(order, "Work on " + order.text("number"), "PRODUCTION_WORK", labour.add(machine).add(overhead).negate());
    }

    /** Work that is paid by the piece costs its pay, and the machine the minutes that were planned. */
    private void byThePiece(Rec order, Job job, BigDecimal good, BigDecimal bad) {
        var rate = db.fetchSingle("SELECT piece_rate FROM manufacturing.work_order WHERE id = ?::uuid", job.id()).get(0, BigDecimal.class);
        if (rate == null) return;
        var machineRate = db.fetchSingle("SELECT coalesce((SELECT machine_rate FROM manufacturing.work_centre WHERE id = ?::uuid), 0)", job.centre()).get(0, BigDecimal.class);
        var minutes = job.runMinutes().multiply(good.add(bad)).setScale(2, RoundingMode.HALF_UP);
        var labour = cost(order, job.id(), "LABOUR", person(), null, rate, rate.multiply(good).setScale(decimals(), RoundingMode.HALF_UP), false);
        var machine = cost(order, job.id(), "MACHINE", person(), minutes, machineRate, MaterialLists.money(minutes, machineRate, decimals()), true);
        var percent = lists.settings().overhead();
        var overhead = cost(order, job.id(), "OVERHEAD", person(), null, percent, MaterialLists.percent(labour.add(machine), percent, decimals()), false);
        post(order, "Work on " + order.text("number"), "PRODUCTION_WORK", labour.add(machine).add(overhead).negate());
    }

    private BigDecimal cost(Rec order, UUID work, String kind, UUID person, BigDecimal minutes, BigDecimal rate, BigDecimal amount, boolean planned) {
        if (minutes == null ? amount.signum() == 0 : minutes.signum() == 0) return BigDecimal.ZERO;
        db.execute("INSERT INTO manufacturing.work_cost (company_id, order_id, work_order_id, kind, user_id, minutes, rate, amount, planned, date) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::uuid, ?, ?, ?, ?, ?::date)", company(), order.id(), work, kind, person, minutes, rate, amount, planned, companies.get().today());
        return amount;
    }

    /** @param amount what goes to the other account. The opposite goes to work in progress. */
    private void post(Rec order, String text, String role, BigDecimal amount) {
        var work = workshop.workAccount();
        if (work == null || amount.signum() == 0) return;
        var other = role.equals("PRODUCTION_WORK") ? ledger.accountOrAdd(role, "5920", "Work put into products", "COST_OF_SALES") : ledger.accountOrAdd(role, "5910", "Scrap in production", "COST_OF_SALES");
        ledger.post(new Ledger.Posting(companies.get().today(), "STOCK", text, new Ledger.Source(ORDER, order.id(), order.text("number")), List.of(Ledger.Line.of(other, amount), Ledger.Line.of(work, amount.negate())), List.of()));
    }

    // ---- materials

    void take(Rec order, List<Take> takes) {
        var today = doc(order);
        var known = new HashMap<UUID, Material>();
        for (var m : materials(order.id())) known.put(m.id(), m);
        workshop.lock(takes.stream().map(t -> t.material() != null && known.containsKey(t.material()) ? known.get(t.material()).item() : t.item()).filter(java.util.Objects::nonNull).toList());
        var needs = new ArrayList<Need>();
        for (int i = 0; i < takes.size(); i++) {
            var t = takes.get(i);
            if (t.quantity() == null || t.quantity().signum() == 0) continue;
            var item = t.item();
            if (t.material() != null) {
                if (!known.containsKey(t.material())) throw Problem.notFound();
                item = known.get(t.material()).item();
            } else if (item == null) throw Problem.invalidField("lines." + i + ".item", "Choose an item.");
            else if (!items.get(item).stocked()) throw Problem.invalidField("lines." + i + ".item", "This item is not counted in stock.");
            int at = i;
            lists.wrongAmount(item, t.quantity()).ifPresent(p -> { throw Problem.invalidField("lines." + at + ".quantity", p); });
            var line = t.material() != null ? t.material() : db.fetchSingle("INSERT INTO manufacturing.order_material (company_id, parent_id, position, item_id, quantity, step, taken) SELECT ?::uuid, ?::uuid, coalesce(max(position), -1) + 1, ?::uuid, 0, 1, 'HAND' FROM manufacturing.order_material WHERE parent_id = ?::uuid RETURNING id",
                    company(), order.id(), item, order.id()).get(0, UUID.class);
            needs.add(new Need(line, item, t.quantity(), t.lots() == null ? List.of() : t.lots()));
        }
        if (needs.isEmpty()) throw Problem.invalid("Enter how much was taken.");
        use(order, today, needs, null);
        history.add(ORDER, order.id(), "materials taken");
        started(order);
    }

    /** Stops when another company does this step, as then only its own paper says what happened. */
    void here(UUID work) {
        if (db.fetchOne("SELECT 1 FROM manufacturing.work_order WHERE id = ?::uuid AND supplier_id IS NOT NULL LIMIT 1", work) != null) throw Problem.conflict("Another company does this step. Send the pieces there from the production order.");
    }

    /**
     * Takes the materials of a step that go to another company together with the pieces.
     * @param through how many pieces are done or there after this
     * @return what went along, in words
     */
    List<String> along(Rec order, Job job, int steps, BigDecimal through) {
        var all = materials(order.id());
        workshop.lock(all.stream().map(Material::item).toList());
        var needs = new ArrayList<Need>();
        for (var m : all) if (Math.min(m.step(), steps) == job.step()) {
            var should = should(m, order.number("quantity"), through);
            if (should.compareTo(m.used()) > 0) needs.add(new Need(m.id(), m.item(), should.subtract(m.used()), List.of()));
        }
        var words = new ArrayList<String>();
        if (!needs.isEmpty()) for (var used : workshop.use(doc(order), order.link("warehouseId"), needs)) {
            issue(order, used, null, false);
            words.add(db.fetchSingle("SELECT i.name || ': ' || trim_scale(?::numeric) || ' ' || u.symbol FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.id = ?::uuid", used.quantity(), used.item()).get(0, String.class) + (used.lotNumber() == null ? "" : ", " + used.lotNumber()));
        }
        state(job, "DOING");
        started(order);
        return words;
    }

    private BigDecimal should(Material m, BigDecimal quantity, BigDecimal through) {
        return through.compareTo(quantity) >= 0 ? m.quantity() : m.quantity().multiply(through).divide(quantity, 10, RoundingMode.HALF_UP).setScale(Math.max(lists.digits(m.item()), 0), RoundingMode.CEILING).min(m.quantity());
    }

    private void use(Rec order, Doc doc, List<Need> needs, UUID output) {
        for (var used : workshop.use(doc, order.link("warehouseId"), needs)) issue(order, used, output, false);
    }

    private void issue(Rec order, Moved moved, UUID output, boolean back) {
        var quantity = back ? moved.quantity().negate() : moved.quantity();
        db.execute("INSERT INTO manufacturing.issue (company_id, order_id, material_id, output_id, item_id, lot_id, lot_number, owner_contact_id, quantity, value, date, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?::uuid, ?, ?, ?::date, ?::uuid)",
                company(), order.id(), moved.line(), output, moved.item(), moved.lot(), moved.lotNumber(), moved.owner(), quantity, back ? moved.value().negate() : moved.value(), companies.get().today(), person());
        db.execute("UPDATE manufacturing.order_material SET used = used + ? WHERE id = ?::uuid", quantity, moved.line());
    }

    /** Puts back what was taken for this line and not needed, at what it cost. */
    void giveBack(Rec order, UUID material, BigDecimal quantity, List<String> lots) {
        var line = materials(order.id()).stream().filter(m -> m.id().equals(material)).findFirst().orElseThrow(Problem::notFound);
        lists.wrongAmount(line.item(), quantity).ifPresent(p -> { throw Problem.invalidField("quantity", p); });
        var goods = new ArrayList<Moved>();
        var left = quantity;
        for (var r : db.fetch("SELECT lot_id, lot_number, owner_contact_id, sum(quantity), sum(value) FROM manufacturing.issue WHERE material_id = ?::uuid GROUP BY lot_id, lot_number, owner_contact_id HAVING sum(quantity) > 0 ORDER BY max(at) DESC, lot_number", material)) {
            var number = r.get(1, String.class);
            if (left.signum() == 0 || lots != null && !lots.isEmpty() && lots.stream().noneMatch(l -> l.equalsIgnoreCase(number))) continue;
            var here = r.get(3, BigDecimal.class).min(left);
            goods.add(new Moved(material, line.item(), r.get(0, UUID.class), number, r.get(2, UUID.class), here, here.compareTo(r.get(3, BigDecimal.class)) == 0 ? r.get(4, BigDecimal.class) : r.get(4, BigDecimal.class).multiply(here).divide(r.get(3, BigDecimal.class), decimals(), RoundingMode.HALF_UP)));
            left = left.subtract(here);
        }
        if (left.signum() > 0) throw Problem.invalidField("quantity", "Only " + companies.get().number(quantity.subtract(left)) + " of this can come back.");
        workshop.giveBack(doc(order), order.link("warehouseId"), goods);
        for (var g : goods) issue(order, g, null, true);
        history.add(ORDER, order.id(), "materials put back");
    }

    // ---- what was made

    /** @param work the step, or null for an order without steps */
    void report(Rec order, UUID work, Report what) {
        var jobs = jobs(order.id());
        if (work == null && !jobs.isEmpty()) throw Problem.invalid("Report this at a step.");
        var job = work == null ? null : find(jobs, work);
        var good = nothing(what.good());
        var bad = nothing(what.scrap());
        var item = order.link("itemId");
        if (good.signum() < 0 || bad.signum() < 0 || good.add(bad).signum() == 0) throw Problem.invalidField("good", "Enter how many are good, or how many went wrong.");
        if (good.signum() > 0) lists.wrongAmount(item, good).ifPresent(p -> { throw Problem.invalidField("good", p); });
        if (bad.signum() > 0) lists.wrongAmount(item, bad).ifPresent(p -> { throw Problem.invalidField("scrap", p); });
        if (bad.signum() > 0 && what.reason() == null && (what.note() == null || what.note().isBlank())) throw Problem.invalidField("reason", "Say what went wrong.");
        var left = left(order, jobs, job);
        if (good.add(bad).compareTo(left) > 0) throw Problem.invalidField("good", left.signum() <= 0 ? "Nothing is waiting here." : "Only " + companies.get().number(left) + " are waiting here.");
        started(order);
        boolean last = job == null || job.step() == jobs.size();
        if (job != null) byThePiece(order, job, good, bad);
        if (job != null) db.execute("UPDATE manufacturing.work_order SET good = good + ?, scrapped = scrapped + ? WHERE id = ?::uuid", good, bad, job.id());

        // Which materials belong to these pieces.
        int step = job == null ? 1 : job.step();
        var through = job == null ? order.number("made").add(order.number("scrapped")).add(good).add(bad) : job.good().add(job.scrapped()).add(good).add(bad);
        var needs = new ArrayList<Need>();
        var all = materials(order.id());
        workshop.lock(java.util.stream.Stream.concat(all.stream().map(Material::item), java.util.stream.Stream.of(item)).toList());
        for (var m : all) {
            if (!m.taken().equals("AUTO") || Math.min(m.step(), Math.max(jobs.size(), 1)) != step) continue;
            var should = should(m, order.number("quantity"), through);
            if (should.compareTo(m.used()) > 0) needs.add(new Need(m.id(), m.item(), should.subtract(m.used()), List.of()));
        }
        UUID output = null;
        if (last && good.signum() > 0) output = db.fetchSingle("SELECT uuidv7()").get(0, UUID.class);
        // The materials of a piece that went wrong are not in a product, so then the link would say too much.
        var taken = needs.isEmpty() ? List.<Moved>of() : workshop.use(doc(order), order.link("warehouseId"), needs);
        if (bad.signum() > 0) scrap(order, job, bad, job == null ? BigDecimal.ONE : job.share(), what.reason(), what.note(), taken);
        else if (output == null) for (var t : taken) issue(order, t, null, false);
        if (output != null) {
            var exact = bad.signum() == 0 ? taken : List.<Moved>of();
            finished(order, output, good, what.lots() == null ? List.of() : what.lots(), exact);
        } else if (good.signum() > 0 && job != null) {
            for (var plan : db.fetch("SELECT id FROM manufacturing.quality_plan WHERE item_id = ?::uuid AND moment = 'STEP' AND step = ? AND archived_at IS NULL ORDER BY id LIMIT 1", item, job.step())) {
                askForCheck("STEP", plan.get(0, UUID.class), item, order.link("warehouseId"), good, List.of(), job.name(), order.id(), job.id());
            }
        }
        refresh(order);
    }

    /** Something else came out too. It never takes more value along than was put into the order. */
    void byProduct(Rec order, ByProducts.Got got) {
        var item = got.item();
        if (item.equals(order.link("itemId"))) throw Problem.invalidField("item", "This is the product itself. Report it as made.");
        if (!items.get(item).stocked()) throw Problem.invalidField("item", "This item is not counted in stock.");
        if (got.quantity() == null || got.quantity().signum() <= 0) throw Problem.invalidField("quantity", "Enter an amount above zero.");
        lists.wrongAmount(item, got.quantity()).ifPresent(p -> { throw Problem.invalidField("quantity", p); });
        var lots = got.lots() == null ? List.<String>of() : got.lots().stream().filter(l -> l != null && !l.isBlank()).map(String::strip).toList();
        workshop.lock(List.of(item));
        started(order);
        var each = byProducts.value(order.link("listId"), item);
        var worth = (each == null ? workshop.unitCost(item) : each).multiply(got.quantity()).setScale(decimals(), RoundingMode.HALF_UP);
        var there = unfinished(order.id());
        // Otherwise it would go to stock as worth nothing, only because it was written down too early.
        if (worth.signum() > 0 && there.signum() <= 0 && db.fetchOne("SELECT 1 FROM manufacturing.issue WHERE order_id = ?::uuid LIMIT 1", order.id()) == null) throw Problem.conflict("Report some of the work first, so that its materials are counted.");
        var value = worth.min(there).max(BigDecimal.ZERO);
        var made = workshop.make(doc(order), order.link("warehouseId"), item, got.quantity(), lots, null, value, false);
        db.execute("INSERT INTO manufacturing.by_product (company_id, order_id, item_id, quantity, value, lots, date, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?::text[], ?::date, ?::uuid)", company(), order.id(), item, got.quantity(), value,
                made.stream().map(Moved::lotNumber).filter(java.util.Objects::nonNull).toArray(String[]::new), companies.get().today(), person());
        reserveWaiting(order.link("warehouseId"), List.of(item));
    }

    private BigDecimal unfinished(UUID order) {
        return db.fetchSingle("SELECT unfinished FROM manufacturing.order_cost WHERE order_id = ?::uuid", order).get(0, BigDecimal.class);
    }

    /** What a piece should cost. Until the order is finished, products and scrap leave at this. */
    private BigDecimal planned(Rec order, BigDecimal quantity) {
        var each = db.fetchSingle("SELECT (planned_materials + planned_work + planned_overhead) / quantity FROM manufacturing.production_order WHERE id = ?::uuid", order.id()).get(0, BigDecimal.class);
        return each.multiply(quantity).setScale(decimals(), RoundingMode.HALF_UP).min(unfinished(order.id())).max(BigDecimal.ZERO);
    }

    void scrap(Rec order, Job job, BigDecimal quantity, BigDecimal share, UUID reason, String note, List<Moved> taken) {
        for (var t : taken) issue(order, t, null, false);
        var value = planned(order, quantity.multiply(share));
        scrapRow(order.id(), job == null ? null : job.id(), quantity, share, value, reason, note);
        db.execute("UPDATE manufacturing.production_order SET scrapped = scrapped + ? WHERE id = ?::uuid", quantity, order.id());
        post(order, "Scrap of " + order.text("number"), "PRODUCTION_SCRAP", value);
    }

    private void scrapRow(UUID order, UUID job, BigDecimal quantity, BigDecimal share, BigDecimal value, UUID reason, String note) {
        db.execute("INSERT INTO manufacturing.scrap (company_id, order_id, work_order_id, quantity, share, value, reason_id, note, date, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?::uuid, ?, ?::date, ?::uuid)", company(), order, job, quantity, share, value, reason, note, companies.get().today(), person());
    }

    private LocalDate bestBefore(Rec order) {
        if (order.get("expiresOn") != null || order.get("listId") == null) return order.date("expiresOn");
        var days = lists.batch(order.link("listId")).keepsDays();
        return days == null ? null : companies.get().today().plusDays(days);
    }

    private void finished(Rec order, UUID output, BigDecimal quantity, List<String> given, List<Moved> taken) {
        var item = order.link("itemId");
        var warehouse = order.link("warehouseId");
        var lots = given.stream().filter(l -> l != null && !l.isBlank()).map(String::strip).toList();
        if (lots.stream().map(l -> l.toLowerCase(java.util.Locale.ROOT)).distinct().count() < lots.size()) throw Problem.invalidField("lots", "Every number can be used once.");
        if (lots.isEmpty() && workshop.tracking(item).equals("BATCH") && order.get("lot") != null) lots = List.of(order.text("lot"));
        // The output has to be there before materials can point to it. Its value follows when they are counted.
        db.execute("INSERT INTO manufacturing.output (id, company_id, order_id, quantity, value, date, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, 0, ?::date, ?::uuid)", output, company(), order.id(), quantity, companies.get().today(), person());
        for (var t : taken) issue(order, t, output, false);
        var value = planned(order, quantity);
        var plan = db.fetchOne("SELECT id FROM manufacturing.quality_plan WHERE item_id = ?::uuid AND archived_at IS NULL AND (moment = 'END' OR moment = 'STEP' AND step = (SELECT max(step) FROM manufacturing.work_order WHERE order_id = ?::uuid)) ORDER BY moment = 'END' DESC, id LIMIT 1", item, order.id());
        var made = workshop.make(doc(order), warehouse, item, quantity, lots, bestBefore(order), value, plan != null);
        var numbers = made.stream().map(Moved::lotNumber).filter(java.util.Objects::nonNull).toArray(String[]::new);
        db.execute("UPDATE manufacturing.output SET value = ?, lots = ?::text[] WHERE id = ?::uuid", value, numbers, output);
        db.execute("UPDATE manufacturing.production_order SET made = made + ? WHERE id = ?::uuid", quantity, order.id());
        if (plan != null) askForCheck("END", plan.get(0, UUID.class), item, warehouse, quantity, List.of(numbers), order.text("number"), order.id(), null);
        else reserveWaiting(warehouse, List.of(item));
        history.add(ORDER, order.id(), "made " + companies.get().number(quantity));
    }

    UUID askForCheck(String moment, UUID plan, UUID item, UUID warehouse, BigDecimal quantity, List<String> lots, String source, UUID order, UUID work) {
        return Actor.withModuleRights(() -> {
            var values = new HashMap<String, Object>(Map.of("moment", moment, "itemId", item, "warehouseId", warehouse, "quantity", quantity, "source", source));
            values.put("planId", plan);
            values.put("orderId", order);
            values.put("workOrderId", work);
            var id = records.getObject().make(CHECK, values);
            db.execute("UPDATE manufacturing.quality_check SET lots = ?::text[] WHERE id = ?::uuid", lots.toArray(String[]::new), id);
            return id;
        });
    }

    /** Works out which steps can go on, and closes those that are done. */
    void refresh(Rec order) {
        boolean before = true;
        for (int step = 1; ; step++) {
            var jobs = jobs(order.id());
            if (step > jobs.size()) return;
            var job = jobs.get(step - 1);
            var left = left(order, jobs, job);
            boolean checking = step > 1 && beingChecked(jobs.get(step - 2).id()).signum() > 0;
            if (left.signum() > 0) {
                if (List.of("WAITING", "DONE").contains(job.state())) state(job, "READY");
                before = false;
            } else if (before && !checking) {
                pause(order, job.id(), null);
                plannedTime(order, job);
                state(job, "DONE");
            } else {
                before = false;
                if (!job.state().equals("DOING")) state(job, "WAITING");
            }
        }
    }

    private void state(Job job, String state) { if (!job.state().equals(state)) db.execute("UPDATE manufacturing.work_order SET state = ?, version = version + 1, updated_at = now() WHERE id = ?::uuid", state, job.id()); }

    private void plannedTime(Rec order, Job job) {
        var done = job.good().add(job.scrapped());
        if (done.signum() == 0 || db.fetchSingle("SELECT piece_rate FROM manufacturing.work_order WHERE id = ?::uuid", job.id()).get(0) != null || !lists.settings().plannedTime() || db.fetchOne("SELECT 1 FROM manufacturing.work_time WHERE work_order_id = ?::uuid UNION ALL SELECT 1 FROM manufacturing.work_cost WHERE work_order_id = ?::uuid AND NOT planned AND kind <> 'OVERHEAD' LIMIT 1", job.id(), job.id()) != null) return;
        // A step that was done can go on when the order grows. Then only the pieces since then are added.
        var charged = db.fetchSingle("SELECT coalesce(sum(minutes), 0) FROM manufacturing.work_cost WHERE work_order_id = ?::uuid AND kind = 'LABOUR'", job.id()).get(0, BigDecimal.class);
        var minutes = job.setupMinutes().add(job.runMinutes().multiply(done)).setScale(2, RoundingMode.HALF_UP).subtract(charged);
        if (minutes.signum() <= 0) return;
        charge(order, job.id(), null, minutes, minutes, true);
    }

    /**
     * Closes the order. Now the real cost of everything is known, so what left at the planned cost is corrected. All that was put in is
     * then either in the products or in the scrap, and nothing stays unfinished.
     */
    void finish(Rec order) {
        if (db.fetchOne("SELECT 1 FROM manufacturing.quality_check WHERE order_id = ?::uuid AND moment = 'STEP' AND state = 'WAITING' LIMIT 1", order.id()) != null) throw Problem.conflict("Some pieces still wait for a quality check. Decide about them first.");
        if (db.fetchOne("SELECT 1 FROM manufacturing.outside WHERE order_id = ?::uuid AND state = 'SENT' LIMIT 1", order.id()) != null) throw Problem.conflict("Some pieces are still with another company. Write down first what became of them.");
        var item = order.link("itemId");
        workshop.lock(java.util.stream.Stream.concat(materials(order.id()).stream().map(Material::item), java.util.stream.Stream.of(item)).toList());
        for (var job : jobs(order.id())) {
            pause(order, job.id(), null);
            plannedTime(order, job);
            state(job, "DONE");
        }
        workshop.release(order.id(), order.link("warehouseId"));
        var sums = db.fetchSingle("SELECT materials + labour + machine + overhead + outside, finished, scrap FROM manufacturing.order_cost WHERE order_id = ?::uuid", order.id());
        var putIn = sums.get(0, BigDecimal.class);
        var made = db.fetchSingle("SELECT made FROM manufacturing.production_order WHERE id = ?::uuid", order.id()).get(0, BigDecimal.class);
        var wrong = db.fetchSingle("SELECT coalesce(sum(quantity * share), 0) FROM manufacturing.scrap WHERE order_id = ?::uuid", order.id()).get(0, BigDecimal.class);
        var scrapCost = made.signum() == 0 ? putIn : putIn.multiply(wrong).divide(made.add(wrong), decimals(), RoundingMode.HALF_UP);
        var moreScrap = scrapCost.subtract(sums.get(2, BigDecimal.class));
        var moreGoods = putIn.subtract(scrapCost).subtract(sums.get(1, BigDecimal.class));
        if (moreScrap.signum() != 0) {
            scrapRow(order.id(), null, BigDecimal.ZERO, BigDecimal.ZERO, moreScrap, null, made.signum() == 0 && wrong.signum() == 0 ? "Nothing was made" : "Real cost");
            post(order, "Scrap of " + order.text("number"), "PRODUCTION_SCRAP", moreScrap);
        }
        if (moreGoods.signum() != 0) {
            db.execute("INSERT INTO manufacturing.output (company_id, order_id, quantity, value, date, user_id) VALUES (?::uuid, ?::uuid, 0, ?, ?::date, ?::uuid)", company(), order.id(), moreGoods, companies.get().today(), person());
            workshop.correctCost(doc(order), item, made, moreGoods);
        }
        records.getObject().set(ORDER, order.id(), Map.of("state", "DONE", "doneOn", companies.get().today()), "finished");
    }

    // ---- rework

    /** Starts an order for goods that waited for a check and can be made better. */
    @Transactional(propagation = Propagation.MANDATORY)
    UUID rework(Rec check, BigDecimal quantity, List<String> lots, String note) {
        return Actor.withModuleRights(() -> {
            var item = check.link("itemId");
            var values = new HashMap<String, Object>(Map.of("kind", "REWORK", "itemId", item, "quantity", quantity, "warehouseId", check.link("warehouseId"), "orderNumber", check.text("number"), "materials", List.of(Map.of("itemId", item, "quantity", quantity, "step", 1, "taken", "HAND"))));
            values.put("note", note);
            var id = records.getObject().make(ORDER, values);
            var order = records.getObject().lock(ORDER, id);
            var centre = db.fetchOne("SELECT centre_id FROM manufacturing.work_order WHERE order_id = ?::uuid ORDER BY step DESC LIMIT 1", check.link("orderId"));
            db.execute("INSERT INTO manufacturing.work_order (company_id, created_by, name, order_id, step, centre_id, state, setup_minutes, run_minutes, instructions, share) VALUES (?::uuid, ?::uuid, ?, ?::uuid, 1, ?::uuid, 'READY', 0, 0, ?, 1)", company(), person(), order.text("number") + ", rework", id, centre == null ? null : centre.get(0), note);
            var used = workshop.rework(doc(order), check.link("warehouseId"), materials(id).getFirst().id(), item, quantity, lots);
            for (var u : used) issue(order, u, null, false);
            db.execute("UPDATE manufacturing.production_order SET planned_materials = ? WHERE id = ?::uuid", used.stream().map(Moved::value).reduce(BigDecimal.ZERO, BigDecimal::add), id);
            records.getObject().set(ORDER, id, Map.of("state", "RELEASED"), "released");
            return id;
        });
    }

}
