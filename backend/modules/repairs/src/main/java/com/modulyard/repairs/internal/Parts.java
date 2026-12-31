package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.JOB;

import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Parts for repairs. With the stock module they leave the warehouse, and come back when they are not used. Without it, they are only lines with a price. */
@Component
class Parts {

    /** @param free in the warehouse now, or null without stock; @param nextOn when more is expected */
    record Part(UUID item, String name, BigDecimal wanted, BigDecimal taken, BigDecimal free, LocalDate nextOn) {}
    record For(UUID id, String number, BigDecimal quantity) {}
    record Short(UUID item, String name, BigDecimal needed, BigDecimal free, BigDecimal incoming, LocalDate nextOn, List<For> jobs) {}

    /** These are being worked on, or will be soon. */
    static final String OPEN = "('AGREED', 'PARTS', 'WORKING', 'TESTING')";
    /** Lines that count: not refused, and not offered as an extra that nobody chose yet. */
    static final String COUNTS = "l.answer <> 'NO' AND NOT (l.optional AND l.answer = 'OPEN')";

    private final DSLContext db;
    private final ObjectProvider<Goods> goods;
    private final ItemLookup items;
    private final Company.Current companies;
    private final Settings settings;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Notifications> notifications;

    Parts(DSLContext db, ObjectProvider<Goods> goods, ItemLookup items, Company.Current companies, Settings settings, ObjectProvider<Records> records, ObjectProvider<Notifications> notifications) {
        this.db = db;
        this.goods = goods;
        this.items = items;
        this.companies = companies;
        this.settings = settings;
        this.records = records;
        this.notifications = notifications;
    }

    /** The stock module, or null when the app has none or the company turned it off. */
    Goods stock() {
        var g = goods.getIfAvailable();
        return g == null || db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND 'inventory' = ANY(modules_off) LIMIT 1") != null ? null : g;
    }
    static boolean counts(Map<String, Object> line) { return !"NO".equals(line.get("answer")) && !(Boolean.TRUE.equals(line.get("optional")) && !"YES".equals(line.get("answer"))); }

    private Map<UUID, BigDecimal> taken(UUID job) {
        var all = new LinkedHashMap<UUID, BigDecimal>();
        for (var r : db.fetch("SELECT item_id, sum(quantity) FROM repairs.taken WHERE job_id = ?::uuid GROUP BY item_id HAVING sum(quantity) <> 0", job)) all.put(r.get(0, UUID.class), r.get(1, BigDecimal.class));
        return all;
    }
    private Map<UUID, BigDecimal> wanted(Rec job) {
        var all = new LinkedHashMap<UUID, BigDecimal>();
        if (!job.is("state", "CANCELLED")) for (var l : job.lines("lines")) if ("PART".equals(l.get("kind")) && l.get("itemId") instanceof UUID item && counts(l) && items.get(item).stocked()) all.merge(item, (BigDecimal) l.get("quantity"), BigDecimal::add);
        return all;
    }

    List<Part> of(Rec job) {
        var stock = stock();
        var wanted = wanted(job);
        var taken = taken(job.id());
        var keys = new java.util.LinkedHashSet<>(wanted.keySet());
        keys.addAll(taken.keySet());
        var place = settings.get().warehouseId();
        var all = new ArrayList<Part>();
        for (var item : keys) {
            var level = stock == null ? null : stock.level(item, place);
            all.add(new Part(item, items.get(item).name(), wanted.getOrDefault(item, BigDecimal.ZERO), taken.getOrDefault(item, BigDecimal.ZERO), level == null ? null : level.available(), level == null ? null : level.nextOn()));
        }
        return all;
    }

    /**
     * Takes what the repair needs from the stock and puts back what it does not need any more.
     * @param all stop when something is missing, instead of taking what is there; @return whether everything is here now
     */
    boolean sync(Rec job, boolean all) {
        var stock = stock();
        if (stock == null) return true;
        db.execute("SELECT 1 FROM repairs.job WHERE id = ?::uuid FOR UPDATE", job.id());
        var wanted = wanted(job);
        var taken = taken(job.id());
        var place = settings.get().warehouseId();
        List<Goods.Line> out = new ArrayList<>(), back = new ArrayList<>();
        var missing = new ArrayList<String>();
        for (var w : wanted.entrySet()) {
            var more = w.getValue().subtract(taken.getOrDefault(w.getKey(), BigDecimal.ZERO));
            if (more.signum() <= 0) continue;
            var free = stock.level(w.getKey(), place).available().max(BigDecimal.ZERO);
            if (free.compareTo(more) < 0) missing.add(items.get(w.getKey()).name() + " (" + plain(more) + " needed, " + plain(free) + " there)");
            var take = more.min(free);
            if (take.signum() > 0) out.add(new Goods.Line(w.getKey(), null, take, null, lots(job, w.getKey(), true)));
        }
        if (all && !missing.isEmpty()) throw Problem.conflict("Not enough in stock: " + String.join(", ", missing) + ".");
        for (var t : taken.entrySet()) {
            var less = t.getValue().subtract(wanted.getOrDefault(t.getKey(), BigDecimal.ZERO));
            if (less.signum() > 0) back.add(new Goods.Line(t.getKey(), null, less, items.get(t.getKey()).cost(), lots(job, t.getKey(), false)));
        }
        move(stock, Goods.Way.DELIVER, job, place, out);
        move(stock, Goods.Way.CUSTOMER_RETURN, job, place, back);
        return missing.isEmpty();
    }
    static String plain(BigDecimal n) { return n == null ? "" : n.stripTrailingZeros().toPlainString(); }

    /** The numbers written on the lines that are not taken yet, or those that were taken and are not on a line any more. */
    private List<String> lots(Rec job, UUID item, boolean out) {
        var written = new ArrayList<String>();
        for (var l : job.lines("lines")) if (item.equals(l.get("itemId")) && counts(l)) written.addAll(Bench.tags(l.get("lots")));
        var had = new ArrayList<String>();
        for (var r : db.fetch("SELECT quantity, lots FROM repairs.taken WHERE job_id = ?::uuid AND item_id = ?::uuid ORDER BY id", job.id(), item)) for (var n : r.get(1, String[].class)) if (r.get(0, BigDecimal.class).signum() > 0) had.add(n); else had.remove(n);
        var from = out ? written : had;
        from.removeAll(out ? had : written);
        return List.copyOf(from);
    }

    private void move(Goods stock, Goods.Way way, Rec job, UUID place, List<Goods.Line> lines) {
        if (lines.isEmpty()) return;
        boolean out = way == Goods.Way.DELIVER;
        Actor.withModuleRights(() -> {
            var made = stock.start(new Goods.Order(way, job.link("contactId"), companies.get().today(), place, job.text("number"), (out ? "Parts for " : "Parts not used in ") + job.text("number"), null, false, lines));
            stock.finish(made.type(), made.id());
            for (var l : lines) {
                var numbers = stock.tracked().containsKey(l.item()) ? stock.moved(made.id(), l.item()) : List.<String>of();
                db.execute("INSERT INTO repairs.taken (company_id, job_id, item_id, quantity, lots, warehouse_id, document_type, document_id, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::text[], ?::uuid, ?, ?::uuid, ?::uuid)",
                        Actor.current().requireCompany(), job.id(), l.item(), out ? l.quantity() : l.quantity().negate(), numbers.toArray(String[]::new), place, made.type(), made.id(), Actor.current().userId());
            }
            return null;
        });
    }

    /** What all open repairs still need, and is not in the warehouse. */
    List<Short> missing() {
        var stock = stock();
        var needs = new LinkedHashMap<UUID, List<For>>();
        for (var r : db.fetch("SELECT l.item_id, j.id, j.number, sum(l.quantity) - coalesce((SELECT sum(t.quantity) FROM repairs.taken t WHERE t.job_id = j.id AND t.item_id = l.item_id), 0) FROM repairs.job j JOIN repairs.job_line l ON l.parent_id = j.id JOIN catalogue.item i ON i.id = l.item_id WHERE j.state IN " + OPEN
                + " AND j.archived_at IS NULL AND l.kind = 'PART' AND i.kind = 'GOODS' AND " + COUNTS + " GROUP BY l.item_id, i.name, j.id, j.number, j.promised_at ORDER BY i.name, j.promised_at NULLS LAST, j.number"))
            if (r.get(3, BigDecimal.class).signum() > 0) needs.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(new For(r.get(1, UUID.class), r.get(2, String.class), r.get(3, BigDecimal.class)));
        var place = settings.get().warehouseId();
        var all = new ArrayList<Short>();
        var levels = stock == null ? java.util.Map.<UUID, Goods.Level>of() : stock.levels(needs.keySet(), place);
        needs.forEach((item, jobs) -> {
            var needed = jobs.stream().map(For::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            var level = levels.get(item);
            if (level == null || level.available().compareTo(needed) < 0) all.add(new Short(item, items.get(item).name(), needed, level == null ? null : level.available(), level == null ? null : level.incoming(), level == null ? null : level.nextOn(), jobs));
        });
        return all;
    }

    /** Whether a repair that waits for parts could go on now. */
    boolean here(Rec job) { return of(job).stream().allMatch(p -> p.free() == null || p.wanted().subtract(p.taken()).compareTo(p.free()) <= 0); }

    /** Parts came in: whoever waits for them hears about it. */
    @EventListener
    void arrived(Goods.Done done) {
        if (done.cancelled() || !done.type().equals("inventory.receipt") || done.lines().isEmpty()) return;
        for (var r : db.fetch("SELECT DISTINCT j.id, j.technician_id FROM repairs.job j JOIN repairs.job_line l ON l.parent_id = j.id WHERE j.state = 'PARTS' AND j.archived_at IS NULL AND l.kind = 'PART' AND l.item_id = ANY(?::uuid[])", (Object) done.lines().stream().map(Goods.DoneLine::item).toArray(UUID[]::new))) {
            var job = Actor.withModuleRights(() -> records.getObject().get(JOB, r.get(0, UUID.class)));
            if (r.get(1) != null && here(job)) notifications.getObject().send(Notifications.Kind.ALERT, List.of(r.get(1, UUID.class)), "The parts for " + job.text("number") + " are here.", JOB, job.id());
        }
    }
}
