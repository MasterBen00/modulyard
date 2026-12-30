package com.modulyard.fieldservice.internal;

import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Parts for visits. With the stock module they leave the van, and come back when they are not used. Without it, they are only lines with a price. */
@Component
class Parts {

    /** @param free in the van now, or null without stock */
    record Part(UUID item, String name, BigDecimal wanted, BigDecimal taken, BigDecimal free) {}

    private final DSLContext db;
    private final ObjectProvider<Goods> goods;
    private final ItemLookup items;
    private final Company.Current companies;
    private final Settings settings;

    Parts(DSLContext db, ObjectProvider<Goods> goods, ItemLookup items, Company.Current companies, Settings settings) {
        this.db = db;
        this.goods = goods;
        this.items = items;
        this.companies = companies;
        this.settings = settings;
    }

    /** The stock module, or null when the app has none or the company turned it off. */
    Goods stock() {
        var g = goods.getIfAvailable();
        return g == null || db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND 'inventory' = ANY(modules_off) LIMIT 1") != null ? null : g;
    }
    /** The van of whoever goes, or the usual warehouse. */
    UUID place(Rec visit) {
        var van = visit.link("workerId") == null ? null : db.fetchSingle("SELECT warehouse_id FROM fieldservice.worker WHERE id = ?::uuid", visit.link("workerId")).get(0, UUID.class);
        return van != null ? van : settings.get().warehouseId();
    }
    static String plain(BigDecimal n) { return n == null ? "" : n.stripTrailingZeros().toPlainString(); }

    private Map<UUID, BigDecimal> taken(UUID visit) {
        var all = new LinkedHashMap<UUID, BigDecimal>();
        for (var r : db.fetch("SELECT item_id, sum(quantity) FROM fieldservice.taken WHERE visit_id = ?::uuid GROUP BY item_id HAVING sum(quantity) <> 0", visit)) all.put(r.get(0, UUID.class), r.get(1, BigDecimal.class));
        return all;
    }
    private Map<UUID, BigDecimal> wanted(Rec visit) {
        var all = new LinkedHashMap<UUID, BigDecimal>();
        if (!visit.is("state", "CANCELLED")) for (var l : visit.lines("lines")) if ("PART".equals(l.get("kind")) && l.get("itemId") instanceof UUID item && items.get(item).stocked()) all.merge(item, (BigDecimal) l.get("quantity"), BigDecimal::add);
        return all;
    }

    List<Part> of(Rec visit) {
        var stock = stock();
        var wanted = wanted(visit);
        var taken = taken(visit.id());
        var keys = new LinkedHashSet<>(wanted.keySet());
        keys.addAll(taken.keySet());
        var place = place(visit);
        return keys.stream().map(item -> new Part(item, items.get(item).name(), wanted.getOrDefault(item, BigDecimal.ZERO), taken.getOrDefault(item, BigDecimal.ZERO), stock == null ? null : stock.level(item, place).available())).toList();
    }

    /** Takes what the visit used from the van, and puts back what it did not. Stops when something is not there. */
    void sync(Rec visit) {
        var stock = stock();
        if (stock == null) return;
        db.execute("SELECT 1 FROM fieldservice.visit WHERE id = ?::uuid FOR UPDATE", visit.id());
        var wanted = wanted(visit);
        var taken = taken(visit.id());
        var place = place(visit);
        var out = new ArrayList<Goods.Line>();
        var missing = new ArrayList<String>();
        wanted.forEach((item, quantity) -> {
            var more = quantity.subtract(taken.getOrDefault(item, BigDecimal.ZERO));
            if (more.signum() <= 0) return;
            var free = stock.level(item, place).available().max(BigDecimal.ZERO);
            if (free.compareTo(more) < 0) missing.add(items.get(item).name() + " (" + plain(more) + " needed, " + plain(free) + " there)");
            out.add(new Goods.Line(item, null, more, null, lots(visit, item, true)));
        });
        if (!missing.isEmpty()) throw Problem.conflict("Not enough in the van: " + String.join(", ", missing) + ". Send some there, or change what was used.");
        move(stock, Goods.Way.DELIVER, visit, place, out);
        // Back to where each came from.
        var back = new LinkedHashMap<UUID, List<Goods.Line>>();
        taken.forEach((item, quantity) -> {
            var less = quantity.subtract(wanted.getOrDefault(item, BigDecimal.ZERO));
            if (less.signum() <= 0) return;
            var from = db.fetchSingle("SELECT warehouse_id FROM fieldservice.taken WHERE visit_id = ?::uuid AND item_id = ?::uuid AND quantity > 0 ORDER BY id DESC LIMIT 1", visit.id(), item).get(0, UUID.class);
            back.computeIfAbsent(from, k -> new ArrayList<>()).add(new Goods.Line(item, null, less, items.get(item).cost(), lots(visit, item, false)));
        });
        back.forEach((from, lines) -> move(stock, Goods.Way.CUSTOMER_RETURN, visit, from, lines));
    }

    /** The numbers written on the lines that are not taken yet, or those that were taken and are not on a line any more. */
    private List<String> lots(Rec visit, UUID item, boolean out) {
        var written = new ArrayList<String>();
        for (var l : visit.lines("lines")) if (item.equals(l.get("itemId"))) written.addAll(Visits.tags(l.get("lots")));
        var had = new ArrayList<String>();
        for (var r : db.fetch("SELECT quantity, lots FROM fieldservice.taken WHERE visit_id = ?::uuid AND item_id = ?::uuid ORDER BY id", visit.id(), item)) for (var n : r.get(1, String[].class)) if (r.get(0, BigDecimal.class).signum() > 0) had.add(n); else had.remove(n);
        var from = out ? written : had;
        from.removeAll(out ? had : written);
        return List.copyOf(from);
    }
    private void move(Goods stock, Goods.Way way, Rec visit, UUID place, List<Goods.Line> lines) {
        if (lines.isEmpty()) return;
        boolean out = way == Goods.Way.DELIVER;
        Actor.withModuleRights(() -> {
            var made = stock.start(new Goods.Order(way, visit.link("contactId"), companies.get().today(), place, visit.text("number"), (out ? "Parts for " : "Parts not used in ") + visit.text("number"), null, false, lines));
            stock.finish(made.type(), made.id());
            for (var l : lines) {
                var numbers = stock.tracked().containsKey(l.item()) ? stock.moved(made.id(), l.item()) : List.<String>of();
                db.execute("INSERT INTO fieldservice.taken (company_id, visit_id, item_id, quantity, lots, warehouse_id, document_type, document_id, user_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::text[], ?::uuid, ?, ?::uuid, ?::uuid)",
                        Actor.current().requireCompany(), visit.id(), l.item(), out ? l.quantity() : l.quantity().negate(), numbers.toArray(String[]::new), place, made.type(), made.id(), Actor.current().userId());
            }
            return null;
        });
    }
}
