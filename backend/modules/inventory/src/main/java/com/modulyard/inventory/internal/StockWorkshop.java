package com.modulyard.inventory.internal;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.inventory.Workshop;
import com.modulyard.inventory.internal.StockBook.Row;
import com.modulyard.inventory.internal.StockBook.Side;
import com.modulyard.inventory.internal.StockBook.Work;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(propagation = Propagation.MANDATORY)
class StockWorkshop implements Workshop {

    private final DSLContext db;
    private final StockBook book;
    private final StockDocuments documents;
    private final ItemLookup items;
    private final Company.Current companies;

    StockWorkshop(DSLContext db, StockBook book, StockDocuments documents, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.book = book;
        this.documents = documents;
        this.items = items;
        this.companies = companies;
    }

    @Override public void lock(Collection<UUID> itemIds) { book.lock(itemIds); }
    @Override public String tracking(UUID item) { return book.tracking(item); }
    @Override public BigDecimal unitCost(UUID item) {
        book.lock(List.of(item));
        return book.unitCost(item);
    }
    @Override public UUID workAccount() { return book.hasBooks() ? book.account(Side.WORK) : null; }

    private Work start(Doc doc, Collection<UUID> itemIds) { return book.start(doc.type(), doc.id(), doc.number(), doc.date(), null, itemIds); }

    private static List<UUID> itemsOf(List<Need> needs) { return needs.stream().map(Need::item).distinct().toList(); }

    @Override
    public Map<UUID, BigDecimal> reserve(Doc holder, UUID warehouse, List<Need> needs) {
        book.lock(itemsOf(needs));
        var missing = new HashMap<UUID, BigDecimal>();
        for (var need : needs) {
            var left = need.quantity().subtract(db.fetchSingle("SELECT coalesce(sum(quantity), 0) FROM inventory.reservation WHERE line_id = ?::uuid", need.line()).get(0, BigDecimal.class)).max(BigDecimal.ZERO);
            for (var part : documents.choose(need.item(), warehouse, left, need.lots(), false)) {
                db.execute("UPDATE inventory.stock SET reserved = reserved + ? WHERE id = ?::uuid", part.quantity(), part.row().id());
                db.execute("""
                        INSERT INTO inventory.reservation (company_id, holder_type, holder_id, holder_number, line_id, stock_id, quantity) VALUES (?::uuid, ?, ?::uuid, ?, ?::uuid, ?::uuid, ?)
                        ON CONFLICT (company_id, line_id, stock_id) DO UPDATE SET quantity = reservation.quantity + excluded.quantity
                        """, Actor.current().requireCompany(), holder.type(), holder.id(), holder.number(), need.line(), part.row().id(), part.quantity());
                left = left.subtract(part.quantity());
            }
            missing.put(need.line(), left);
        }
        return missing;
    }

    @Override
    public void release(UUID holder, UUID warehouse) {
        var held = db.fetch("SELECT DISTINCT s.item_id FROM inventory.reservation r JOIN inventory.stock s ON s.id = r.stock_id WHERE r.holder_id = ?::uuid", holder).getValues(0, UUID.class);
        if (held.isEmpty()) return;
        book.lock(held);
        db.execute("UPDATE inventory.stock s SET reserved = s.reserved - r.quantity FROM (SELECT stock_id, sum(quantity) AS quantity FROM inventory.reservation WHERE holder_id = ?::uuid GROUP BY stock_id) r WHERE s.id = r.stock_id", holder);
        db.execute("DELETE FROM inventory.reservation WHERE holder_id = ?::uuid", holder);
        documents.reserveWaiting(warehouse, held);
    }

    @Override
    public List<Moved> use(Doc doc, UUID warehouse, List<Need> needs) {
        var work = start(doc, itemsOf(needs));
        var used = new ArrayList<Moved>();
        for (var need : needs) {
            var left = need.quantity();
            for (var held : db.fetch("SELECT r.id, r.quantity, r.stock_id, s.location_id, s.lot_id, s.owner_contact_id, b.number FROM inventory.reservation r JOIN inventory.stock s ON s.id = r.stock_id LEFT JOIN inventory.lot b ON b.id = s.lot_id WHERE r.line_id = ?::uuid ORDER BY r.id", need.line())) {
                var number = held.get(6, String.class);
                if (left.signum() == 0 || !need.lots().isEmpty() && need.lots().stream().noneMatch(l -> l.equalsIgnoreCase(number))) continue;
                var here = held.get(1, BigDecimal.class).min(left);
                db.execute("UPDATE inventory.reservation SET quantity = quantity - ? WHERE id = ?::uuid AND quantity > ?", here, held.get(0), here);
                if (here.compareTo(held.get(1, BigDecimal.class)) == 0) db.execute("DELETE FROM inventory.reservation WHERE id = ?::uuid", held.get(0));
                db.execute("UPDATE inventory.stock SET reserved = reserved - ? WHERE id = ?::uuid", here, held.get(2));
                used.add(out(work, need.line(), new Row(held.get(2, UUID.class), need.item(), held.get(3, UUID.class), held.get(4, UUID.class), held.get(5, UUID.class), null, null, number, null), here, Side.WORK, "Used in production"));
                left = left.subtract(here);
            }
            for (var part : documents.choose(need.item(), warehouse, left, need.lots(), false)) {
                used.add(out(work, need.line(), part.row(), part.quantity(), Side.WORK, "Used in production"));
                left = left.subtract(part.quantity());
            }
            if (left.signum() == 0) continue;
            if (!work.settings.allowNegative() || !book.tracking(need.item()).equals("NONE")) throw notEnough(need.item(), left);
            used.add(new Moved(need.line(), need.item(), null, null, null, left, book.outBelowZero(work, need.item(), documents.mainPlace(warehouse), left, Side.WORK, "Used in production")));
        }
        book.finish(work, "Materials for " + doc.number());
        return used;
    }

    private Problem notEnough(UUID item, BigDecimal missing) {
        return Problem.conflict(companies.get().number(missing) + " of " + items.get(item).name() + " are missing, kept for something else, or waiting for a check.");
    }

    private Moved out(Work work, UUID line, Row row, BigDecimal quantity, Side side, String reason) {
        return new Moved(line, row.item(), row.lot(), row.lotNumber(), row.owner(), quantity, book.out(work, row, quantity, side, reason));
    }

    @Override
    public void giveBack(Doc doc, UUID warehouse, List<Moved> goods) {
        var back = goods.stream().map(Moved::item).distinct().toList();
        var work = start(doc, back);
        for (var g : goods) book.in(work, g.item(), documents.mainPlace(warehouse), g.lot(), g.lot() != null && book.serial(g.item()), g.owner(), g.quantity(), g.value(), Side.WORK, "Not needed in production");
        book.finish(work, "Materials back from " + doc.number());
        documents.reserveWaiting(warehouse, back);
    }

    @Override
    public List<Moved> make(Doc doc, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots, LocalDate expiresOn, BigDecimal value, boolean hold) {
        var work = start(doc, List.of(item));
        var place = hold ? holdPlace(warehouse) : documents.mainPlace(warehouse);
        var made = new ArrayList<Moved>();
        switch (book.tracking(item)) {
            case "SERIAL" -> {
                if (BigDecimal.valueOf(lots.size()).compareTo(quantity) != 0) throw Problem.invalidField("lots", "Give " + companies.get().number(quantity) + " different serial numbers. There are " + lots.size() + ".");
                var left = value;
                for (int n = 0; n < lots.size(); n++) {
                    // The last one takes what rounding left over.
                    var part = left.divide(BigDecimal.valueOf(lots.size() - n), work.decimals, RoundingMode.HALF_UP);
                    left = left.subtract(part);
                    var lot = documents.lot(item, lots.get(n), expiresOn);
                    made.add(new Moved(null, item, lot, lots.get(n), null, BigDecimal.ONE, book.in(work, item, place, lot, true, null, BigDecimal.ONE, part, Side.WORK, "Made")));
                }
            }
            case "BATCH" -> {
                if (lots.size() > 1) throw Problem.invalidField("lots", "Give one batch number.");
                var number = lots.isEmpty() ? doc.number() : lots.getFirst();
                var lot = documents.lot(item, number, expiresOn);
                made.add(new Moved(null, item, lot, number, null, quantity, book.in(work, item, place, lot, false, null, quantity, value, Side.WORK, "Made")));
            }
            default -> made.add(new Moved(null, item, null, null, null, quantity, book.in(work, item, place, null, false, null, quantity, value, Side.WORK, "Made")));
        }
        book.finish(work, "Made with " + doc.number());
        if (!hold) documents.reserveWaiting(warehouse, List.of(item));
        return made;
    }

    // ---- goods that wait for a check

    private UUID holdPlace(UUID warehouse) {
        db.execute("INSERT INTO inventory.location (company_id, warehouse_id, label, name, kind) SELECT company_id, id, 'Waiting for a check', name || ' / Waiting for a check', 'HOLD' FROM inventory.warehouse WHERE id = ?::uuid ON CONFLICT DO NOTHING", warehouse);
        return db.fetchSingle("SELECT id FROM inventory.location WHERE warehouse_id = ?::uuid AND kind = 'HOLD'", warehouse).get(0, UUID.class);
    }

    @Override
    public List<Moved> holdReceived(Doc receipt, UUID item) {
        var work = start(receipt, List.of(item));
        var held = new ArrayList<Moved>();
        for (var r : db.fetch("""
                SELECT s.id, s.location_id, s.lot_id, s.owner_contact_id, least(sum(m.quantity), s.quantity - s.reserved), b.number, p.warehouse_id FROM inventory.move m JOIN inventory.location p ON p.id = m.to_id
                  JOIN inventory.stock s ON s.item_id = m.item_id AND s.location_id = m.to_id AND s.lot_id IS NOT DISTINCT FROM m.lot_id AND s.owner_contact_id IS NOT DISTINCT FROM m.owner_contact_id LEFT JOIN inventory.lot b ON b.id = s.lot_id
                 WHERE m.source_id = ?::uuid AND m.item_id = ?::uuid AND m.from_id IS NULL GROUP BY s.id, b.number, p.warehouse_id ORDER BY s.id""", receipt.id(), item)) {
            var quantity = r.get(4, BigDecimal.class);
            if (quantity.signum() <= 0) continue;
            book.shift(work, new Row(r.get(0, UUID.class), item, r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, UUID.class), null, null, null, null), holdPlace(r.get(6, UUID.class)), quantity, "Waits for a check");
            held.add(new Moved(null, item, r.get(2, UUID.class), r.get(5, String.class), r.get(3, UUID.class), quantity, BigDecimal.ZERO));
        }
        return held;
    }

    @Override
    public List<Moved> hold(Doc doc, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots) {
        var work = start(doc, List.of(item));
        var parts = documents.choose(item, warehouse, quantity, lots, true);
        var found = parts.stream().map(StockDocuments.Part::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (found.compareTo(quantity) < 0) throw notEnough(item, quantity.subtract(found));
        return parts.stream().map(part -> {
            book.shift(work, part.row(), holdPlace(warehouse), part.quantity(), "Waits for a check");
            return new Moved(null, item, part.row().lot(), part.row().lotNumber(), part.row().owner(), part.quantity(), BigDecimal.ZERO);
        }).toList();
    }

    @Override
    public void correctCost(Doc doc, UUID item, BigDecimal made, BigDecimal amount) {
        var work = start(doc, List.of(item));
        book.correct(work, item, made, amount);
        book.finish(work, "Real cost of " + doc.number());
    }

    private List<StockDocuments.Part> held(UUID warehouse, UUID item, BigDecimal quantity, List<String> lots) {
        var parts = documents.choose(item, holdPlace(warehouse), quantity, lots, true);
        var found = parts.stream().map(StockDocuments.Part::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (found.compareTo(quantity) < 0) throw Problem.conflict(companies.get().number(quantity.subtract(found)) + " of " + items.get(item).name() + " do not wait for a check any more.");
        return parts;
    }

    @Override
    public void accept(Doc doc, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots) {
        var work = start(doc, List.of(item));
        for (var part : held(warehouse, item, quantity, lots)) book.shift(work, part.row(), documents.mainPlace(warehouse), part.quantity(), "Accepted");
        documents.reserveWaiting(warehouse, List.of(item));
    }

    @Override
    public void scrap(Doc doc, UUID warehouse, UUID item, BigDecimal quantity, List<String> lots) {
        var work = start(doc, List.of(item));
        for (var part : held(warehouse, item, quantity, lots)) out(work, null, part.row(), part.quantity(), Side.LOSS, "Thrown away after a check");
        book.finish(work, "Thrown away after check " + doc.number());
    }

    @Override
    public List<Moved> rework(Doc doc, UUID warehouse, UUID line, UUID item, BigDecimal quantity, List<String> lots) {
        var work = start(doc, List.of(item));
        var used = held(warehouse, item, quantity, lots).stream().map(part -> out(work, line, part.row(), part.quantity(), Side.WORK, "Made better")).toList();
        book.finish(work, "Goods to make better with " + doc.number());
        return used;
    }
}
