package com.modulyard.inventory.internal;

import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only place that changes stock. Each change writes a movement, updates what is where, works out the cost and, at the end
 * of the document, posts one journal entry. All work on an item waits for the item's own row, so nothing is counted twice.
 */
@Component
public class StockBook {

    /** Where the other half of the journal entry goes. */
    enum Side { RECEIVED, SOLD, LOSS, OPENING, WORK, LANDED }

    record Settings(boolean fifo, boolean allowNegative) {}
    /** Everything one document does. Finish it with {@link #finish}. */
    static final class Work {
        final String type;
        final UUID id;
        final String number;
        final LocalDate date;
        final UUID contact;
        final Settings settings;
        final int decimals;
        final Map<Side, BigDecimal> sides = new LinkedHashMap<>();
        private Work(String type, UUID id, String number, LocalDate date, UUID contact, Settings settings, int decimals) {
            this.type = type;
            this.id = id;
            this.number = number;
            this.date = date;
            this.contact = contact;
            this.settings = settings;
            this.decimals = decimals;
        }
    }
    record Row(UUID id, UUID item, UUID location, UUID lot, UUID owner, BigDecimal quantity, BigDecimal reserved, String lotNumber, LocalDate expiresOn) {
        BigDecimal free() { return quantity.subtract(reserved); }
    }

    private final DSLContext db;
    private final Ledger ledger;
    private final ItemLookup items;
    private final Company.Current companies;

    StockBook(DSLContext db, Ledger ledger, ItemLookup items, Company.Current companies) {
        this.db = db;
        this.ledger = ledger;
        this.items = items;
        this.companies = companies;
    }

    Settings settings() {
        var row = db.fetchOne("SELECT cost_method, allow_negative FROM inventory.settings");
        return row == null ? new Settings(false, false) : new Settings(row.get(0, String.class).equals("FIFO"), row.get(1, Boolean.class));
    }

    /** Starts a document's work and waits for others working on the same items. */
    @Transactional(propagation = Propagation.MANDATORY)
    Work start(String type, UUID id, String number, LocalDate date, UUID contact, Collection<UUID> itemIds) {
        var company = companies.get();
        if (date.isAfter(company.today())) throw Problem.invalidField("date", "This day has not come yet.");
        if (hasBooks()) ledger.checkOpen(date);
        lock(itemIds);
        return new Work(type, id, number, date, contact, settings(), Company.decimals(company.currencyCode()));
    }

    /** Always in the same order, so two documents never wait for each other. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lock(Collection<UUID> itemIds) {
        var ids = itemIds.stream().distinct().sorted().toArray(UUID[]::new);
        db.execute("INSERT INTO inventory.item_value (company_id, item_id) SELECT ?::uuid, id FROM unnest(?::uuid[]) AS id ORDER BY id ON CONFLICT DO NOTHING", Actor.current().requireCompany(), ids);
        db.fetch("SELECT 1 FROM inventory.item_value WHERE item_id = ANY(?::uuid[]) ORDER BY item_id FOR UPDATE", (Object) ids);
    }

    private record Worth(BigDecimal quantity, BigDecimal value, BigDecimal lastCost) {}

    private Worth worth(UUID item) {
        return db.resultQuery("SELECT quantity, value, last_cost FROM inventory.item_value WHERE item_id = ?::uuid", item).fetchSingle(r -> new Worth(r.get(0, BigDecimal.class), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class)));
    }

    /** What one costs now: the average, else the last known, else what the item says. */
    BigDecimal unitCost(UUID item) {
        var w = worth(item);
        if (w.quantity().signum() > 0) return w.value().divide(w.quantity(), 10, RoundingMode.HALF_UP);
        if (w.lastCost().signum() > 0) return w.lastCost();
        var own = items.get(item).cost();
        return own == null ? BigDecimal.ZERO : own;
    }

    /** @param value what all of it cost, or null to use today's cost; @return what it cost */
    BigDecimal in(Work work, UUID item, UUID location, UUID lot, boolean serial, UUID owner, BigDecimal quantity, BigDecimal value, Side side, String reason) {
        var change = BigDecimal.ZERO.setScale(work.decimals);
        var fresh = BigDecimal.ZERO;
        if (owner == null) {
            if (value == null) value = quantity.multiply(unitCost(item));
            value = value.setScale(work.decimals, RoundingMode.HALF_UP);
            var w = worth(item);
            // Goods that left before they arrived were valued with a guess. The difference to the real cost goes to the cost of sales.
            var late = w.quantity().signum() < 0 ? w.quantity().negate().min(quantity) : BigDecimal.ZERO;
            fresh = quantity.subtract(late);
            var kept = fresh.signum() == 0 ? BigDecimal.ZERO : late.signum() == 0 ? value : value.multiply(fresh).divide(quantity, work.decimals, RoundingMode.HALF_UP);
            var guessed = late.signum() == 0 ? BigDecimal.ZERO : late.compareTo(w.quantity().negate()) == 0 ? w.value().negate() : w.value().negate().multiply(late).divide(w.quantity().negate(), work.decimals, RoundingMode.HALF_UP);
            change = kept.add(guessed);
            add(work, side, value.negate());
            add(work, Side.SOLD, value.subtract(change));
            db.execute("UPDATE inventory.item_value SET quantity = quantity + ?, value = value + ?, last_cost = CASE WHEN ? > 0 THEN ? ELSE last_cost END WHERE item_id = ?::uuid",
                    quantity, change, value, value.divide(quantity, 10, RoundingMode.HALF_UP), item);
            var move = move(work, item, null, location, lot, null, quantity, change, reason);
            if (fresh.signum() > 0) db.execute("INSERT INTO inventory.cost_layer (company_id, item_id, move_id, date, quantity, value) VALUES (?::uuid, ?::uuid, ?::uuid, ?::date, ?, ?)", company(), item, move, work.date, fresh, kept);
        } else move(work, item, null, location, lot, owner, quantity, change, reason);
        put(item, location, lot, serial, owner, quantity);
        return value == null || owner != null ? BigDecimal.ZERO : value;
    }

    /** Takes goods from one row of stock. Release what was reserved first. */
    BigDecimal out(Work work, Row row, BigDecimal quantity, Side side, String reason) {
        take(row, quantity);
        return leave(work, row.item(), row.location(), row.lot(), row.owner(), quantity, side, reason);
    }

    /** Takes goods that are not in the books yet. Only when the company allows it. */
    BigDecimal outBelowZero(Work work, UUID item, UUID location, BigDecimal quantity, Side side, String reason) {
        put(item, location, null, false, null, quantity.negate());
        return leave(work, item, location, null, null, quantity, side, reason);
    }

    private BigDecimal leave(Work work, UUID item, UUID location, UUID lot, UUID owner, BigDecimal quantity, Side side, String reason) {
        var value = BigDecimal.ZERO.setScale(work.decimals);
        if (owner == null) {
            var w = worth(item);
            var here = w.quantity().max(BigDecimal.ZERO).min(quantity);
            var layers = useLayers(item, here, work.decimals);
            if (here.signum() > 0) value = work.settings.fifo() ? layers : here.compareTo(w.quantity()) == 0 ? w.value() : w.value().multiply(here).divide(w.quantity(), work.decimals, RoundingMode.HALF_UP);
            if (here.compareTo(w.quantity()) == 0) value = w.value().max(BigDecimal.ZERO);
            var missing = quantity.subtract(here);
            if (missing.signum() > 0) value = value.add(missing.multiply(w.quantity().signum() > 0 ? w.value().divide(w.quantity(), 10, RoundingMode.HALF_UP) : unitCost(item)).setScale(work.decimals, RoundingMode.HALF_UP));
            db.execute("UPDATE inventory.item_value SET quantity = quantity - ?, value = value - ? WHERE item_id = ?::uuid", quantity, value, item);
            add(work, side, value);
        }
        move(work, item, location, null, lot, owner, quantity, value.negate(), reason);
        return value;
    }

    private BigDecimal useLayers(UUID item, BigDecimal quantity, int decimals) {
        var used = BigDecimal.ZERO.setScale(decimals);
        for (var layer : db.fetch("SELECT id, quantity, value FROM inventory.cost_layer WHERE item_id = ?::uuid AND quantity > 0 ORDER BY id", item)) {
            if (quantity.signum() == 0) break;
            var here = layer.get(1, BigDecimal.class);
            var part = here.min(quantity);
            var value = part.compareTo(here) == 0 ? layer.get(2, BigDecimal.class) : layer.get(2, BigDecimal.class).multiply(part).divide(here, decimals, RoundingMode.HALF_UP);
            db.execute("UPDATE inventory.cost_layer SET quantity = quantity - ?, value = value - ? WHERE id = ?::uuid", part, value, layer.get(0));
            quantity = quantity.subtract(part);
            used = used.add(value);
        }
        return used;
    }

    void correct(Work work, UUID item, BigDecimal made, BigDecimal amount) { correct(work, work.id, item, made, amount, Side.WORK); }

    /**
     * Changes the value of goods a document brought in, as far as they are still here. The rest goes to the cost of sales.
     * @param source the document that brought them in; @param made how much came in with it; @param side where the money comes from
     */
    void correct(Work work, UUID source, UUID item, BigDecimal made, BigDecimal amount, Side side) {
        var layers = db.fetch("SELECT l.id, l.quantity, l.value, m.to_id FROM inventory.cost_layer l JOIN inventory.move m ON m.id = l.move_id WHERE m.source_id = ?::uuid AND l.item_id = ?::uuid AND l.quantity > 0 ORDER BY l.id", source, item);
        var rest = amount.setScale(work.decimals, RoundingMode.HALF_UP);
        var goods = made;
        var here = BigDecimal.ZERO.setScale(work.decimals);
        var worth = worth(item);
        for (var layer : layers) {
            var part = layer.get(1, BigDecimal.class).min(goods);
            if (part.signum() <= 0) break;
            var change = rest.multiply(part).divide(goods, work.decimals, RoundingMode.HALF_UP).max(layer.get(2, BigDecimal.class).negate()).max(worth.value().add(here).negate());
            db.execute("UPDATE inventory.cost_layer SET value = value + ? WHERE id = ?::uuid", change, layer.get(0));
            rest = rest.subtract(change);
            goods = goods.subtract(part);
            here = here.add(change);
        }
        add(work, side, amount.negate());
        add(work, Side.SOLD, amount.subtract(here));
        if (here.signum() == 0) return;
        db.execute("UPDATE inventory.item_value SET value = value + ?, last_cost = greatest(last_cost + ?, 0) WHERE item_id = ?::uuid", here, amount.divide(made, 10, RoundingMode.HALF_UP), item);
        move(work, item, null, layers.getFirst().get(3, UUID.class), null, null, BigDecimal.ZERO, here, "Cost corrected");
    }

    void shift(Work work, Row row, UUID to, BigDecimal quantity, String reason) {
        take(row, quantity);
        put(row.item(), to, row.lot(), row.lot() != null && serial(row.item()), row.owner(), quantity);
        move(work, row.item(), row.location(), to, row.lot(), row.owner(), quantity, BigDecimal.ZERO, reason);
    }

    private void take(Row row, BigDecimal quantity) {
        if (db.execute("UPDATE inventory.stock SET quantity = quantity - ? WHERE id = ?::uuid AND quantity - reserved >= ?", quantity, row.id(), quantity) == 0) {
            throw Problem.conflict("There is not enough free stock of " + items.get(row.item()).name() + ".");
        }
    }

    private void put(UUID item, UUID location, UUID lot, boolean serial, UUID owner, BigDecimal quantity) {
        // The item is locked, so nobody can bring the same serial number in between this look and the change.
        if (serial && db.fetchSingle("SELECT EXISTS (SELECT 1 FROM inventory.stock WHERE lot_id = ?::uuid AND quantity > 0)", lot).get(0, Boolean.class)) {
            throw Problem.conflict("Serial number " + db.fetchSingle("SELECT number FROM inventory.lot WHERE id = ?::uuid", lot).get(0) + " of " + items.get(item).name() + " is already in stock.");
        }
        db.execute("""
                INSERT INTO inventory.stock (company_id, item_id, location_id, lot_id, owner_contact_id, serial, quantity) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?)
                ON CONFLICT (company_id, item_id, location_id, lot_id, owner_contact_id) DO UPDATE SET quantity = stock.quantity + excluded.quantity, serial = excluded.serial, since = CASE WHEN stock.quantity <= 0 THEN now() ELSE stock.since END
                """, company(), item, location, lot, owner, serial, quantity);
    }

    private UUID move(Work work, UUID item, UUID from, UUID to, UUID lot, UUID owner, BigDecimal quantity, BigDecimal value, String reason) {
        return db.fetchSingle("""
                INSERT INTO inventory.move (company_id, item_id, from_id, to_id, lot_id, owner_contact_id, quantity, value, date, reason, contact_id, source_type, source_id, source_number)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?::date, ?, ?::uuid, ?, ?::uuid, ?) RETURNING id
                """, company(), item, from, to, lot, owner, quantity, value, work.date, reason, work.contact, work.type, work.id, work.number).get(0, UUID.class);
    }

    private static UUID company() {
        return Actor.current().requireCompany();
    }

    private static void add(Work work, Side side, BigDecimal amount) {
        work.sides.merge(side, amount, BigDecimal::add);
    }

    boolean serial(UUID item) {
        return tracking(item).equals("SERIAL");
    }

    String tracking(UUID item) {
        var row = db.fetchOne("SELECT tracking FROM inventory.item_rule WHERE item_id = ?::uuid", item);
        return row == null ? "NONE" : row.get(0, String.class);
    }

    /**
     * Free and promised stock of an item, in the order it should leave.
     * @param withExpired also what must not go to a customer: expired, held and recalled batches
     * @param place a warehouse, or one location in it
     */
    List<Row> rows(UUID item, UUID place, boolean withExpired) {
        return db.resultQuery("""
                SELECT s.id, s.item_id, s.location_id, s.lot_id, s.owner_contact_id, s.quantity, s.reserved, b.number, b.expires_on
                  FROM inventory.stock s JOIN inventory.location p ON p.id = s.location_id LEFT JOIN inventory.lot b ON b.id = s.lot_id LEFT JOIN inventory.item_rule r ON r.item_id = s.item_id
                 WHERE s.item_id = ?::uuid AND ?::uuid IN (p.warehouse_id, p.id) AND (p.kind = 'STORAGE' OR p.id = ?::uuid) AND s.quantity > 0 AND (? OR (b.expires_on IS NULL OR b.expires_on >= ?::date) AND coalesce(b.state, 'FINE') = 'FINE')
                 ORDER BY s.owner_contact_id IS NOT NULL, CASE WHEN r.issue_first = 'EXPIRING' THEN b.expires_on END NULLS LAST, s.since, s.id
                """, item, place, place, withExpired, companies.get().today()).fetch(r -> new Row(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, UUID.class),
                r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, String.class), r.get(8, LocalDate.class)));
    }

    boolean hasBooks() { return ledger.find("SALES").isPresent(); }

    /** Posts the journal entry, when the company does its accounting here. */
    void finish(Work work, String description) {
        if (!hasBooks()) return;
        var lines = new ArrayList<Ledger.Line>();
        var stock = BigDecimal.ZERO;
        for (var side : work.sides.entrySet()) {
            stock = stock.subtract(side.getValue());
            lines.add(Ledger.Line.of(account(side.getKey()), side.getValue()));
        }
        boolean first = ledger.find("STOCK").isEmpty();
        var account = stockAccount();
        if (first) {
            // Goods were counted before the books began. From here on both always agree.
            var before = db.fetchSingle("SELECT coalesce(sum(value), 0) FROM inventory.item_value").get(0, BigDecimal.class).subtract(stock);
            ledger.post(new Ledger.Posting(work.date, "OPENING", "Stock that was already here", null, List.of(Ledger.Line.of(account, before), Ledger.Line.of(ledger.account("OPENING"), before.negate())), List.of()));
        }
        lines.add(Ledger.Line.of(account, stock));
        if (lines.stream().allMatch(l -> l.amount().signum() == 0)) return;
        ledger.post(new Ledger.Posting(work.date, "STOCK", description, new Ledger.Source(work.type, work.id, work.number), lines, List.of()));
    }

    UUID stockAccount() {
        return ledger.accountOrAdd("STOCK", "1300", "Stock", "CURRENT_ASSET");
    }

    UUID account(Side side) {
        return switch (side) {
            case RECEIVED -> ledger.accountOrAdd("STOCK_RECEIVED", "2210", "Goods received, not billed yet", "CURRENT_LIABILITY");
            case SOLD -> ledger.accountOrAdd("COST_OF_GOODS", "5010", "Cost of goods sold", "COST_OF_SALES");
            case LOSS -> ledger.accountOrAdd("STOCK_LOSS", "5900", "Stock losses and differences", "COST_OF_SALES");
            case OPENING -> ledger.account("OPENING");
            case LANDED -> ledger.accountOrAdd("FREIGHT_TO_SHARE", "1360", "Freight and duty to share", "CURRENT_ASSET");
            case WORK -> ledger.accountOrAdd("WORK_IN_PROGRESS", "1350", "Work in progress", "CURRENT_ASSET");
        };
    }
}
