package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.SALE;

import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Takes sold goods out of stock, and puts returned ones back. The customer already left with them, so a sale is saved first and never
 * depends on this. What cannot be moved, such as an item the books say we do not have, waits with the reason and is tried again.
 */
@Component
class SaleGoods {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Goods> goods;
    private final ItemLookup items;
    private final PosRules rules;
    private final Recipes recipes;
    private final TransactionTemplate transaction;
    private final com.modulyard.platform.Company.Current companies;
    private final Jobs jobs;

    SaleGoods(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Goods> goods, ItemLookup items, PosRules rules, Recipes recipes, TransactionTemplate transaction, com.modulyard.platform.Company.Current companies, Jobs jobs) {
        this.jobs = jobs;
        this.companies = companies;
        this.db = db;
        this.records = records;
        this.goods = goods;
        this.items = items;
        this.rules = rules;
        this.recipes = recipes;
        this.transaction = transaction;
    }

    boolean counted(UUID item) { return counted(item, false); }

    private boolean counted(UUID item, boolean back) {
        if (goods.getIfAvailable() == null) return false;
        var info = items.get(item);
        return info.stocked() || !parts(info, BigDecimal.ONE, back).isEmpty();
    }

    /** Checks the batch or serial numbers of a line. @param returned the sale line it comes back from, or null */
    List<String> lots(ItemLookup.Info item, UUID unit, BigDecimal quantity, List<String> given, UUID returned, UUID warehouse) {
        var lots = given == null ? List.<String>of() : given.stream().filter(java.util.Objects::nonNull).map(String::strip).filter(l -> !l.isEmpty() && l.length() <= 100).distinct().toList();
        if (goods.getIfAvailable() == null) return List.of();
        var way = goods.getObject().tracked().get(item.id());
        if (way == null) return List.of();
        var many = quantity.abs().multiply(items.pack(item, unit).quantity());
        if (way.equals("SERIAL") && many.compareTo(BigDecimal.valueOf(lots.size())) != 0) throw Problem.invalid("Enter " + (many.compareTo(BigDecimal.ONE) == 0 ? "the serial number" : many.stripTrailingZeros().toPlainString() + " serial numbers") + " of " + item.name() + ".");
        if (way.equals("BATCH") && lots.size() > 1) throw Problem.invalid("Use one line for each batch of " + item.name() + ".");
        if (returned != null) {
            if (lots.isEmpty()) throw Problem.invalid("Enter the batch of " + item.name() + " that comes back.");
            var sold = db.fetchSingle("SELECT lots FROM pos.sale_line WHERE id = ?::uuid", returned).get(0, String[].class);
            if (sold != null) for (var lot : lots) if (java.util.Arrays.stream(sold).noneMatch(lot::equalsIgnoreCase)) throw Problem.invalid(item.name() + " " + lot + " was not sold on this receipt.");
            return lots;
        }
        for (var lot : lots) {
            var here = goods.getObject().numbered(item.id(), lot, warehouse);
            if (here.isEmpty()) throw Problem.invalid(item.name() + " " + lot + " is not in stock here.");
            if (here.getFirst().held()) throw Problem.invalid(item.name() + " " + lot + " is held back and must not be sold.");
            if (here.getFirst().expiresOn() != null && here.getFirst().expiresOn().isBefore(companies.get().today())) throw Problem.invalid(item.name() + " " + lot + " is past its date and must not be sold.");
            if (here.getFirst().free().compareTo(way.equals("SERIAL") ? BigDecimal.ONE : many) < 0) throw Problem.invalid("Only " + here.getFirst().free().stripTrailingZeros().toPlainString() + " of " + item.name() + " " + lot + " are free here.");
        }
        return lots;
    }

    private record Part(UUID item, UUID unit, BigDecimal quantity) {}

    /** A bundle leaves as what is in it, and something with a recipe as its ingredients. Ingredients never come back. */
    private List<Part> parts(ItemLookup.Info item, BigDecimal quantity, boolean back) {
        var all = new ArrayList<Part>();
        if (item.kind().equals("BUNDLE")) all.addAll(inside(item, quantity));
        if (back) return all;
        var made = item.kind().equals("BUNDLE") ? db.fetch("SELECT p.item_id, p.quantity FROM catalogue.bundle_part p JOIN catalogue.item i ON i.id = p.item_id WHERE p.parent_id = ?::uuid AND i.kind <> 'GOODS' ORDER BY p.position", item.id()) : null;
        if (made == null) recipes.of(item.id(), quantity).forEach(p -> all.add(new Part(p.item(), null, p.quantity())));
        else for (var m : made) recipes.of(m.get(0, UUID.class), m.get(1, BigDecimal.class).multiply(quantity)).forEach(p -> all.add(new Part(p.item(), null, p.quantity())));
        return all;
    }

    private List<Part> inside(ItemLookup.Info item, BigDecimal quantity) {
        return db.resultQuery("SELECT p.item_id, p.quantity FROM catalogue.bundle_part p JOIN catalogue.item i ON i.id = p.item_id WHERE p.parent_id = ?::uuid AND i.kind = 'GOODS' ORDER BY p.position", item.id())
                .fetch(r -> new Part(r.get(0, UUID.class), null, r.get(1, BigDecimal.class).multiply(quantity)));
    }

    private record Line(UUID id, UUID item, UUID unit, BigDecimal quantity, boolean damaged, UUID returns, List<String> lots) {}

    private List<Line> waiting(UUID sale) {
        return db.resultQuery("SELECT id, item_id, unit_id, quantity, damaged, returns_id, lots FROM pos.sale_line WHERE parent_id = ?::uuid AND NOT moved ORDER BY position", sale)
                .fetch(r -> new Line(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, BigDecimal.class), r.get(4, Boolean.class), r.get(5, UUID.class), r.get(6) == null ? List.<String>of() : List.of(r.get(6, String[].class)))).stream().filter(l -> counted(l.item(), l.quantity().signum() < 0)).toList();
    }

    /** Must run outside a transaction, after the sale is saved. */
    void move(UUID sale) {
        try {
            for (int time = 1; ; time++) {
                try {
                    transaction.executeWithoutResult(t -> all(sale, null));
                    break;
                } catch (org.springframework.dao.PessimisticLockingFailureException busy) {
                    // Somebody else moved the same goods and the database let them go first.
                    if (time == 4) throw busy;
                }
            }
        } catch (Problem together) {
            // One item in the way must not keep the others back.
            var problems = new ArrayList<String>();
            for (var line : transaction.execute(t -> waiting(sale))) {
                try {
                    transaction.executeWithoutResult(t -> all(sale, line.id()));
                } catch (Problem alone) {
                    problems.add(transaction.execute(t -> items.get(line.item()).name()) + ": " + (alone.fields().keySet().stream().anyMatch(f -> f.endsWith(".picked")) ? "Stock does not know of enough of it." : alone.fields().isEmpty() ? alone.getMessage() : String.join(" ", alone.fields().values())));
                }
            }
            if (!problems.isEmpty()) transaction.executeWithoutResult(t -> db.execute("UPDATE pos.sale SET goods_problem = ? WHERE id = ?::uuid AND goods = 'WAITING'", String.join(" ", problems), sale));
        }
    }

    private void all(UUID id, UUID only) {
        var sale = db.fetchOne("SELECT s.number, s.contact_id, t.warehouse_id, s.return_of_id, o.number FROM pos.sale s JOIN pos.till t ON t.id = s.till_id LEFT JOIN pos.sale o ON o.id = s.return_of_id WHERE s.id = ?::uuid AND s.goods = 'WAITING' FOR UPDATE OF s", id);
        if (sale == null) return;
        // The same order as a return at a till: first the lines it is about, then stock and books. So two never wait for each other.
        db.execute("SELECT 1 FROM pos.sale_line WHERE id IN (SELECT returns_id FROM pos.sale_line WHERE parent_id = ?::uuid) ORDER BY id FOR KEY SHARE", id);
        var contact = sale.get(1) != null ? sale.get(1, UUID.class) : rules.walkIn();
        var warehouse = sale.get(2, UUID.class);
        var number = sale.get(0, String.class);
        var lines = waiting(id);
        var chosen = only == null ? lines : lines.stream().filter(l -> l.id().equals(only)).toList();
        goods.getObject().hold(chosen.stream().flatMap(l -> moving(l).stream()).map(Goods.Line::item).toList());
        run(Goods.Way.DELIVER, chosen.stream().filter(l -> l.quantity().signum() > 0).toList(), contact, warehouse, number, null);
        var back = chosen.stream().filter(l -> l.quantity().signum() < 0).toList();
        run(Goods.Way.CUSTOMER_RETURN, back, contact, warehouse, number, sale.get(4, String.class));
        var damaged = back.stream().filter(Line::damaged).flatMap(l -> moving(l).stream()).toList();
        if (!damaged.isEmpty()) goods.getObject().writeOff(warehouse, "Returned damaged with " + number, damaged);
        for (var line : chosen) db.execute("UPDATE pos.sale_line SET moved = true WHERE id = ?::uuid", line.id());
        if (chosen.size() == lines.size()) db.execute("UPDATE pos.sale SET goods = 'DONE', goods_problem = NULL WHERE id = ?::uuid", id);
    }

    private List<Goods.Line> moving(Line line) {
        var item = items.get(line.item());
        var quantity = line.quantity().abs();
        BigDecimal cost = null;
        if (line.returns() != null) cost = db.fetchSingle("SELECT cost / quantity FROM pos.sale_line WHERE id = ?::uuid", line.returns()).get(0, BigDecimal.class);
        if (item.stocked()) return List.of(new Goods.Line(item.id(), line.unit(), quantity, cost != null ? cost : item.cost() == null ? null : item.cost().multiply(items.pack(item, line.unit()).quantity()), line.lots()));
        return parts(item, quantity, line.quantity().signum() < 0).stream().map(p -> new Goods.Line(p.item(), p.unit(), p.quantity(), items.get(p.item()).cost())).toList();
    }

    private void run(Goods.Way way, List<Line> lines, UUID contact, UUID warehouse, String number, String reference) {
        if (lines.isEmpty()) return;
        var all = new ArrayList<Goods.Line>();
        var of = new ArrayList<UUID>();
        for (var line : lines) for (var part : moving(line)) {
            all.add(part);
            of.add(line.id());
        }
        var started = goods.getObject().start(new Goods.Order(way, contact, null, warehouse, number, reference, null, false, all));
        for (int i = 0; i < of.size(); i++) db.execute("INSERT INTO pos.goods_link (company_id, document_line_id, sale_line_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), started.lines().get(i), of.get(i));
        goods.getObject().finish(started.type(), started.id());
        // What left without anybody naming it, so that it can come back later.
        var tracked = goods.getObject().tracked();
        for (var line : lines) if (line.lots().isEmpty() && tracked.containsKey(line.item())) db.execute("UPDATE pos.sale_line SET lots = nullif(?::text[], '{}') WHERE id = ?::uuid", goods.getObject().moved(started.id(), line.item()).toArray(String[]::new), line.id());
    }

    /** Reserves goods for a customer who collects them later. @return null when nothing of it is counted */
    Goods.Started putAside(UUID contact, UUID warehouse, String number, java.time.LocalDate until, List<Layaways.Line> lines) {
        var all = lines.stream().filter(l -> counted(l.itemId())).flatMap(l -> moving(new Line(null, l.itemId(), l.unitId(), l.quantity(), false, null, List.of())).stream()).toList();
        return all.isEmpty() ? null : goods.getObject().start(new Goods.Order(Goods.Way.DELIVER, contact, until, warehouse, number, "Kept at the till", null, false, all));
    }

    /** What the goods of a line cost, once they moved. Less than zero for goods that came back. */
    @EventListener
    void moved(Goods.Done done) {
        for (var line : done.lines()) if (line.value() != null) {
            db.execute("UPDATE pos.sale_line l SET cost = coalesce(l.cost, 0) + ? * sign(l.quantity) * ? FROM pos.goods_link k WHERE k.document_line_id = ?::uuid AND l.id = k.sale_line_id", line.value(), done.cancelled() ? -1 : 1, line.line());
        }
    }

    // ---- what people do about it

    void again(Rec sale) {
        all(sale.id(), null);
    }

    void byHand(Rec sale) {
        records.getObject().set(SALE, sale.id(), Map.of("goods", "DONE"), "stock corrected by hand");
    }

    void checked(Rec sale) {
        var none = new HashMap<String, Object>();
        none.put("toCheck", null);
        records.getObject().set(SALE, sale.id(), none, "checked: " + sale.text("toCheck"));
    }

    record Waiting(UUID sale) {}

    /** Belongs to the sale itself: the server may stop before the goods are moved, and then this does it. Usually nothing is left to do by then. */
    void later(UUID sale) {
        Actor.withModuleRights(() -> {
            if (db.fetchOne("SELECT 1 FROM pos.sale WHERE id = ?::uuid AND goods = 'WAITING' LIMIT 1", sale) != null) jobs.addAt(Again.KIND, new Waiting(sale), java.time.OffsetDateTime.now().plusMinutes(2));
            return null;
        });
    }

    /**
     * Goods may have arrived since. Each sale is tried on its own, so one in trouble keeps nobody waiting. One whose goods are still not there is only
     * tried on Mondays, in case something else changed.
     */
    @Component
    static class Morning implements Daily {
        private final DSLContext db;
        private final Jobs jobs;
        private final ObjectProvider<Goods> goods;
        Morning(DSLContext db, Jobs jobs, ObjectProvider<Goods> goods) { this.db = db; this.jobs = jobs; this.goods = goods; }
        @Override public void run(LocalDate today) {
            var here = new java.util.HashSet<UUID>();
            if (goods.getIfAvailable() != null) goods.getObject().available(db.fetch("SELECT DISTINCT l.item_id FROM pos.sale_line l JOIN pos.sale s ON s.id = l.parent_id WHERE s.goods = 'WAITING' AND NOT l.moved").getValues(0, UUID.class), null)
                    .forEach((item, free) -> { if (free.signum() > 0) here.add(item); });
            for (var id : db.fetch("""
                    SELECT s.id FROM pos.sale s WHERE s.goods = 'WAITING' AND (? OR EXISTS (SELECT 1 FROM pos.sale_line l JOIN catalogue.item i ON i.id = l.item_id
                         WHERE l.parent_id = s.id AND NOT l.moved AND (l.item_id = ANY(?::uuid[]) OR l.quantity < 0 OR i.kind <> 'GOODS'))) ORDER BY s.sold_at LIMIT 1000""",
                    today.getDayOfWeek() == java.time.DayOfWeek.MONDAY, here.toArray(UUID[]::new)).getValues(0, UUID.class)) jobs.add(Again.KIND, new Waiting(id));
        }
    }

    @Component
    static class Again implements Jobs.Handler<Waiting> {
        static final String KIND = "long.pos-goods";
        private final SaleGoods goods;
        Again(SaleGoods goods) { this.goods = goods; }
        @Override public String kind() { return KIND; }
        @Override public Class<Waiting> payloadType() { return Waiting.class; }
        @Override public void run(Waiting job) { Actor.withModuleRights(() -> { goods.move(job.sale()); return null; }); }
    }
}
